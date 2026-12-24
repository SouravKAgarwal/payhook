package com.codily.payhook.data.capture

import android.content.Context
import android.os.PowerManager
import android.util.Log
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.seconds
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates durable local SQLite persistence and parallel execution of local alerts/TTS,
 * Firebase RTDB transaction sync, and ecosystem live_alerts push notifications.
 */
@Singleton
class PaymentCaptureCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val transactionDao: TransactionDao,
    private val transactionRepository: TransactionRepository,
    private val sharedTransactionRepository: SharedTransactionRepository,
    private val authRepository: AuthRepository,
    private val preferencesRepository: PreferencesRepository,
    private val alertNotifier: PaymentAlertNotifier,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    companion object {
        private const val TAG = "PaymentCapture"
        private const val LOG_CATEGORY_CAPTURE = "CAPTURE"
        private const val LOG_CATEGORY_SYNC = "SYNC"
        private const val WAKELOCK_TAG = "PayHook:CaptureSync"
        private const val WAKELOCK_TIMEOUT_MS = 10_000L
        private val PUBLISH_AWAIT_TIMEOUT = 5.seconds
    }

    private data class CaptureOutcome(
        val record: TransactionRecord,
        val isNewInsert: Boolean,
        val syncEligibleRecord: TransactionRecord?,
    )

    fun capture(transaction: TransactionData) {
        appScope.launch(ioDispatcher) {
            captureAndSyncFromIo(transaction)
        }
    }

    fun captureFromIo(transaction: TransactionData) {
        val outcome = persistLocalFromIo(transaction) ?: return
        appScope.launch(ioDispatcher) {
            dispatchParallelAlertsAndSync(outcome, awaitCompletion = false)
        }
    }

    suspend fun captureAndSyncFromIo(transaction: TransactionData) {
        val wakeLock = acquireShortWakeLock()
        try {
            val outcome = persistLocalFromIo(transaction) ?: return
            dispatchParallelAlertsAndSync(outcome, awaitCompletion = true)
        } finally {
            releaseWakeLockSafely(wakeLock)
        }
    }

    private fun persistLocalFromIo(transaction: TransactionData): CaptureOutcome? {
        val deviceName = transaction.deviceName?.takeIf { it.isNotBlank() }
            ?: preferencesRepository.getDeviceName()
        val deviceId = transaction.deviceId?.takeIf { it.isNotBlank() }
            ?: preferencesRepository.getDeviceId()
        val stamped = transaction.copy(
            deviceName = deviceName,
            deviceId = deviceId,
        )

        val publishEnabled = preferencesRepository.isSharedFeedPublishEnabled()
        val initialSyncStatus = if (publishEnabled) {
            TransactionStatus.SYNC_PENDING
        } else {
            TransactionStatus.SYNC_LOCAL_ONLY
        }

        val result = try {
            transactionDao.enqueueOrMerge(
                transaction = stamped,
                initialSyncStatus = initialSyncStatus,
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

        val recordId = when (result) {
            is TransactionDao.EnqueueResult.Inserted -> result.id
            is TransactionDao.EnqueueResult.Enriched -> result.id
            is TransactionDao.EnqueueResult.Deduplicated -> result.id
            is TransactionDao.EnqueueResult.UnmatchedInserted -> result.id
        }

        val record = try {
            transactionDao.getTransactionById(recordId)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to load captured transaction $recordId", e)
            null
        }

        if ((result !is TransactionDao.EnqueueResult.Deduplicated) || (record == null)) {
            transactionRepository.notifyDataChanged()
        }

        PayHookDiagnosticsLogger.log(
            severity = DiagnosticSeverity.DEBUG,
            category = LOG_CATEGORY_CAPTURE,
            message = "Processed ${result.javaClass.simpleName} from ${stamped.sourceApp}",
            correlationId = recordId,
        )

        if (record == null) return null
        val isNewInsert = result is TransactionDao.EnqueueResult.Inserted
        val canSync = publishEnabled &&
            (record.amountMinor > 0L) &&
            (record.captureStatus != TransactionStatus.CAPTURE_UNMATCHED) &&
            (record.captureStatus != TransactionStatus.CAPTURE_IGNORED) &&
            ((result !is TransactionDao.EnqueueResult.Deduplicated) || (record.syncStatus != TransactionStatus.SYNC_SYNCED))

        return CaptureOutcome(
            record = record,
            isNewInsert = isNewInsert,
            syncEligibleRecord = if (canSync) record else null,
        )
    }

    private suspend fun dispatchParallelAlertsAndSync(
        outcome: CaptureOutcome,
        awaitCompletion: Boolean,
    ) = coroutineScope {
        if (outcome.isNewInsert) {
            launch {
                alertNotifier.onLocalPaymentCaptured(outcome.record)
            }
        }

        val recordToSync = outcome.syncEligibleRecord ?: return@coroutineScope
        val isAuthorizedDevice = authRepository.isOwnerAuthenticated() ||
            preferencesRepository.isPairedRelayDevice()
        val hasOwnerUid = !authRepository.getActiveEcosystemOwnerUid().isNullOrBlank()
        if (!isAuthorizedDevice || !hasOwnerUid) {
            FirebaseSyncScheduler.enqueuePendingSync(
                context = context,
                publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                replacePending = true,
            )
            return@coroutineScope
        }

        // Launch Firebase DB write and ecosystem live_alerts push concurrently without blocking each other.
        val dbDeferred: Deferred<Result<String>> = async { startSyncRecord(recordToSync).await() }
        val alertDeferred: Deferred<Result<String>>? = if (outcome.isNewInsert) {
            async { startLiveAlertPush(recordToSync).await() }
        } else {
            null
        }

        if (awaitCompletion) {
            val result = withTimeoutOrNull(PUBLISH_AWAIT_TIMEOUT) {
                val dbResult = dbDeferred.await()
                alertDeferred?.await()
                dbResult
            }
            if (result == null) {
                FirebaseSyncScheduler.enqueuePendingSync(
                    context = context,
                    publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                    replacePending = true,
                )
            }
        }
    }

    private fun startSyncRecord(record: TransactionRecord): CompletableDeferred<Result<String>> {
        val completion = CompletableDeferred<Result<String>>()
        sharedTransactionRepository.publishIfEnabled(record) { publishResult ->
            appScope.launch(ioDispatcher) {
                try {
                    val key = publishResult.getOrNull()
                    if (publishResult.isSuccess) {
                        transactionDao.markSynced(record.id, key)
                        PayHookDiagnosticsLogger.log(
                            severity = DiagnosticSeverity.INFO,
                            category = LOG_CATEGORY_SYNC,
                            message = "Synced payment to shared feed",
                            correlationId = record.id,
                        )
                        transactionRepository.notifyDataChanged()
                    } else {
                        val err = publishResult.exceptionOrNull()
                        Log.w(TAG, "Immediate RTDB publish failed for ${record.id}: ${err?.message}")
                        transactionDao.markSyncFailed(record.id)
                        FirebaseSyncScheduler.enqueuePendingSync(
                            context = context,
                            publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                            replacePending = true,
                        )
                        transactionRepository.notifyDataChanged()
                    }
                } finally {
                    completion.complete(publishResult)
                }
            }
        }
        return completion
    }

    private fun startLiveAlertPush(record: TransactionRecord): CompletableDeferred<Result<String>> {
        val completion = CompletableDeferred<Result<String>>()
        sharedTransactionRepository.pushLiveAlertIfEnabled(record) { alertResult ->
            alertResult.onFailure { err ->
                Log.w(TAG, "Live alert push failed for ${record.id}: ${err.message}")
            }
            completion.complete(alertResult)
        }
        return completion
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
