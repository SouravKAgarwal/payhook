package com.codily.payhook.data.capture

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.LatencyMetric
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import com.codily.payhook.data.sync.OutboxSyncManager
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.seconds

/**
 * Coordinates low-latency local SQLite persistence + outbox queuing, immediate local alerts/TTS,
 * asynchronous post-capture enrichment, and shared bounded-concurrency cloud publishing.
 */
@Singleton
class PaymentCaptureCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transactionDao: TransactionDao,
    private val transactionRepository: TransactionRepository,
    private val outboxSyncManager: OutboxSyncManager,
    private val authRepository: AuthRepository,
    private val preferencesRepository: PreferencesRepository,
    private val alertNotifier: PaymentAlertNotifier,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    companion object {
        private const val TAG = "PaymentCapture"
        private const val LOG_CATEGORY_CAPTURE = "CAPTURE"
        private const val WAKELOCK_TAG = "PayHook:CaptureSync"
        private const val WAKELOCK_TIMEOUT_MS = 8_000L
        private val BOUNDED_PUBLISH_AWAIT_TIMEOUT = 5.seconds
    }

    data class CaptureOutcome(
        val enqueueResult: TransactionDao.EnqueueResult,
        val record: TransactionRecord,
        val isNewInsert: Boolean,
        val queuedForSync: Boolean,
        val monotonicReceivedNanos: Long? = null,
    )

    fun capture(transaction: TransactionData) {
        appScope.launch(ioDispatcher) {
            captureFromIo(transaction)
        }
    }

    /**
     * Critical fast path: commits transaction + outbox atomically, alerts locally on new inserts,
     * and wakes the concurrent outbox publisher without blocking on remote network ACK.
     */
    fun captureFromIo(transaction: TransactionData): CaptureOutcome? {
        val outcome = persistLocalFromIo(transaction) ?: return null
        dispatchAlertsAndSignalOutbox(outcome)
        return outcome
    }

    /**
     * Used by [com.codily.payhook.SmsReceiver] inside `goAsync()` so local persistence completes
     * and immediate outbox delivery is attempted within a bounded window before handing off to WorkManager.
     */
    suspend fun captureAndSyncFromIo(transaction: TransactionData) {
        val wakeLock = acquireShortWakeLock()
        try {
            val outcome = persistLocalFromIo(transaction) ?: return
            if (outcome.isNewInsert) {
                appScope.launch(ioDispatcher) {
                    alertNotifier.onLocalPaymentCaptured(outcome.record)
                }
            }
            if (!outcome.queuedForSync) return

            val isAuthorizedDevice = authRepository.isOwnerAuthenticated() ||
                preferencesRepository.isPairedRelayDevice()
            val hasOwnerUid = !authRepository.getActiveEcosystemOwnerUid().isNullOrBlank()
            if (!isAuthorizedDevice || !hasOwnerUid) {
                FirebaseSyncScheduler.enqueuePendingSync(
                    context = context,
                    publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                    replacePending = false,
                )
                return
            }

            val drainResult = withTimeoutOrNull(BOUNDED_PUBLISH_AWAIT_TIMEOUT) {
                outboxSyncManager.drainSync(callerTag = "sms")
            }
            if (drainResult == null) {
                FirebaseSyncScheduler.enqueuePendingSync(
                    context = context,
                    publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                    replacePending = false,
                )
            }
        } finally {
            releaseWakeLockSafely(wakeLock)
        }
    }

    /**
     * Applies background SMS UTR/sender enrichment onto an existing transaction by stable ID.
     * Never triggers a second payment notification or TTS announcement.
     */
    fun applyAsyncEnrichment(
        recordId: String,
        utr: String,
        smsSenderName: String?,
    ): Boolean {
        val publishEnabled = preferencesRepository.isSharedFeedPublishEnabled()
        val enriched = try {
            transactionDao.applyAsyncEnrichment(
                recordId = recordId,
                utr = utr,
                smsSenderName = smsSenderName,
                enqueueOutbox = publishEnabled,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Async enrichment failed for $recordId", e)
            null
        } ?: return false

        PipelineMetrics.recordStage(PipelineStage.DEDUP_DECISION, "ASYNC_ENRICHED")
        transactionRepository.notifyDataChanged()
        if (enriched.outboxEvent != null) {
            PipelineMetrics.recordStage(PipelineStage.OUTBOX_QUEUED)
            outboxSyncManager.signalImmediateSync()
        }
        return true
    }

    private fun persistLocalFromIo(transaction: TransactionData): CaptureOutcome? {
        if (!preferencesRepository.isOnboardingComplete()) return null
        val uid = authRepository.currentUserUid() ?: return null
        val email = authRepository.currentUserEmail() ?: return null
        val deviceName = transaction.deviceName?.takeIf { it.isNotBlank() }
            ?: preferencesRepository.getDeviceName()
        val deviceId = transaction.deviceId?.takeIf { it.isNotBlank() }
            ?: preferencesRepository.getDeviceId()
        val stamped = transaction.copy(
            capturedByUid = uid,
            capturedByEmail = email,
            deviceName = deviceName,
            deviceId = deviceId,
        )

        val publishEnabled = preferencesRepository.isSharedFeedPublishEnabled()
        val initialSyncStatus = if (publishEnabled) {
            TransactionStatus.SYNC_PENDING
        } else {
            TransactionStatus.SYNC_LOCAL_ONLY
        }

        val persistResult = try {
            transactionDao.captureAndEnqueueOutbox(
                transaction = stamped,
                initialSyncStatus = initialSyncStatus,
                enqueueOutbox = publishEnabled,
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to persist transaction", e)
            PayHookDiagnosticsLogger.log(
                severity = DiagnosticSeverity.ERROR,
                category = LOG_CATEGORY_CAPTURE,
                message = "Local SQLite capture failed: ${SecurityRedactor.sanitizeThrowableMessage(e)}",
            )
            return null
        }

        val result = persistResult.outcome
        val record = persistResult.record
        val isNewInsert = result is TransactionDao.EnqueueResult.Inserted
        val dedupLabel = when (result) {
            is TransactionDao.EnqueueResult.Inserted -> "INSERTED"
            is TransactionDao.EnqueueResult.Enriched -> "ENRICHED"
            is TransactionDao.EnqueueResult.Deduplicated -> "DEDUPLICATED"
            is TransactionDao.EnqueueResult.UnmatchedInserted -> "UNMATCHED"
        }

        PipelineMetrics.recordStage(PipelineStage.DEDUP_DECISION, dedupLabel)
        if (result !is TransactionDao.EnqueueResult.Deduplicated) {
            PipelineMetrics.recordStage(PipelineStage.LOCAL_COMMITTED)
            transaction.monotonicReceivedNanos?.let { startNanos ->
                PipelineMetrics.recordDurationNanos(
                    LatencyMetric.CAPTURE_TO_LOCAL_COMMIT,
                    PipelineMetrics.monotonicNanos() - startNanos,
                )
                if (persistResult.outboxEvent != null) {
                    PipelineMetrics.markCaptureStart(record.id, startNanos)
                }
            }
            transactionRepository.notifyDataChanged()
        }

        PayHookDiagnosticsLogger.log(
            severity = DiagnosticSeverity.DEBUG,
            category = LOG_CATEGORY_CAPTURE,
            message = "Processed $dedupLabel from ${stamped.sourceApp}",
            correlationId = record.id,
        )

        val queuedForSync = persistResult.outboxEvent != null
        if (queuedForSync) {
            PipelineMetrics.recordStage(PipelineStage.OUTBOX_QUEUED)
        }

        return CaptureOutcome(
            enqueueResult = result,
            record = record,
            isNewInsert = isNewInsert,
            queuedForSync = queuedForSync,
            monotonicReceivedNanos = transaction.monotonicReceivedNanos,
        )
    }

    private fun dispatchAlertsAndSignalOutbox(outcome: CaptureOutcome) {
        if (outcome.isNewInsert) {
            appScope.launch(ioDispatcher) {
                alertNotifier.onLocalPaymentCaptured(outcome.record, outcome.monotonicReceivedNanos)
            }
        }
        if (!outcome.queuedForSync) return

        val isAuthorizedDevice = authRepository.isOwnerAuthenticated() ||
            preferencesRepository.isPairedRelayDevice()
        val hasOwnerUid = !authRepository.getActiveEcosystemOwnerUid().isNullOrBlank()
        if (!isAuthorizedDevice || !hasOwnerUid) {
            FirebaseSyncScheduler.enqueuePendingSync(
                context = context,
                publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                replacePending = false,
            )
            return
        }
        outboxSyncManager.signalImmediateSync()
    }

    private fun acquireShortWakeLock(): PowerManager.WakeLock? {
        return try {
            val pm = context.getSystemService(PowerManager::class.java) ?: return null
            pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKELOCK_TAG).apply {
                setReferenceCounted(false)
                acquire(WAKELOCK_TIMEOUT_MS)
            }
        } catch (e: Exception) {
            Log.d(TAG, "WakeLock skipped: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun releaseWakeLockSafely(wakeLock: PowerManager.WakeLock?) {
        if (wakeLock == null) return
        try {
            if (wakeLock.isHeld) {
                wakeLock.release()
            }
        } catch (_: Exception) {
        }
    }
}
