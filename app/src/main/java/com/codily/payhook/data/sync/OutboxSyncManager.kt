package com.codily.payhook.data.sync

import android.content.Context
import android.util.Log
import com.codily.payhook.core.common.NetworkMonitor
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.LatencyMetric
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.repository.FirebaseSharedTransactionRepository
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.model.ClaimedOutboxWork
import com.codily.payhook.domain.model.OutboxErrorCategory
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.UUID
import java.util.concurrent.ThreadLocalRandom
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.milliseconds

/**
 * Shared bounded-concurrency outbox publisher used by both immediate post-commit delivery
 * and [FirebaseSyncWorker] recovery. Guarantees atomic SQLite claim/lease ownership, crash
 * recovery, payload version fencing, exponential backoff with jitter, and permanent failure
 * isolation so one failing payment never stalls others.
 */
@Singleton
class OutboxSyncManager @Inject constructor(
    @ApplicationContext context: Context,
    private val transactionDao: TransactionDao,
    private val transactionRepository: TransactionRepository,
    private val sharedTransactionRepository: SharedTransactionRepository,
    private val authRepository: AuthRepository,
    private val preferencesRepository: PreferencesRepository,
    private val firebaseClients: FirebaseClients,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    companion object {
        private const val TAG = "OutboxSyncManager"
        private const val LOG_CATEGORY_SYNC = "SYNC"
        const val MAX_CONCURRENT_PUBLISHES = 4
        const val DEFAULT_LEASE_DURATION_MS = 30_000L
        const val DEFAULT_ATTEMPT_TIMEOUT_MS = 12_000L
        const val BASE_RETRY_BACKOFF_MS = 1_500L
        const val MAX_RETRY_BACKOFF_MS = 300_000L
        const val MAX_NON_NETWORK_RETRIES = 12

        internal fun computeBackoffWithJitterMs(
            retryCount: Int,
            jitterUnit: Double = ThreadLocalRandom.current().nextDouble(),
        ): Long {
            val expShift = retryCount.coerceIn(0, 8)
            val base = (BASE_RETRY_BACKOFF_MS shl expShift).coerceAtMost(MAX_RETRY_BACKOFF_MS)
            val jitterFactor = 0.75 + (jitterUnit.coerceIn(0.0, 1.0) * 0.5)
            return (base.toDouble() * jitterFactor).toLong().coerceAtLeast(500L)
        }

        internal fun classifyFailure(
            error: Throwable?,
            timedOut: Boolean,
        ): Pair<String, Boolean> {
            if (timedOut) {
                return OutboxErrorCategory.TIMEOUT to false
            }
            if (error == null) {
                return OutboxErrorCategory.TRANSIENT to false
            }
            if (FirebaseSharedTransactionRepository.isPermissionDeniedError(error)) {
                return OutboxErrorCategory.PERMISSION_DENIED to true
            }
            if (error is IllegalArgumentException) {
                return OutboxErrorCategory.VALIDATION to true
            }
            if (error is IllegalStateException) {
                val msg = error.message.orEmpty()
                if (msg.contains("not authorized", ignoreCase = true) ||
                    msg.contains("unavailable", ignoreCase = true) &&
                    msg.contains("ecosystem", ignoreCase = true)
                ) {
                    return OutboxErrorCategory.UNAUTHORIZED to false
                }
                if (msg.contains("authentication", ignoreCase = true)) {
                    return OutboxErrorCategory.AUTH_PENDING to false
                }
            }
            if (error is IOException ||
                error.message.orEmpty().contains("network", ignoreCase = true) ||
                error.message.orEmpty().contains("offline", ignoreCase = true) ||
                error.message.orEmpty().contains("disconnected", ignoreCase = true)
            ) {
                return OutboxErrorCategory.NETWORK to false
            }
            return OutboxErrorCategory.TRANSIENT to false
        }
    }

    private val appContext = context.applicationContext
    private val processId = UUID.randomUUID().toString().replace("-", "").take(10)
    private val processPrefix = "proc:$processId:"
    private val claimSeq = AtomicLong(0L)
    private val drainRunning = AtomicBoolean(false)
    private val wakeRequested = AtomicBoolean(false)

    internal var nowMillisProvider: () -> Long = System::currentTimeMillis
    internal var attemptTimeoutMs: Long = DEFAULT_ATTEMPT_TIMEOUT_MS
    internal var networkCheckOverride: (() -> Boolean)? = null

    private enum class PublishAttemptOutcome {
        SYNCED,
        FAILED_TRANSIENT,
        FAILED_PERMANENT,
    }

    sealed interface DrainOutcome {
        data object Complete : DrainOutcome
        data class RetryNeeded(val nextAttemptAtMillis: Long?) : DrainOutcome
    }

    /**
     * Signals the immediate publisher to wake up and drain ready outbox work asynchronously.
     * The database remains the durable source of truth even if signals coalesce or miss.
     */
    fun signalImmediateSync() {
        wakeRequested.set(true)
        if (drainRunning.compareAndSet(false, true)) {
            appScope.launch(ioDispatcher) {
                runDrainLoop()
            }
        }
    }

    /**
     * Resets network-related backoffs and immediately wakes the publisher upon connectivity recovery.
     */
    fun onNetworkAvailable() {
        appScope.launch(ioDispatcher) {
            val ownerUid = authRepository.getActiveEcosystemOwnerUid() ?: return@launch
            val accountUid = authRepository.currentUserUid() ?: return@launch
            val storeDao = transactionDao.forOwner(ownerUid)
            val reset = storeDao.resetTransientBackoffForOnlineRetry(accountUid, nowMillisProvider())
            if ((reset > 0) || storeDao.hasPendingOrRetryableOutboxWork(accountUid)) {
                signalImmediateSync()
            }
        }
    }

    suspend fun syncAllLocal() = withContext(ioDispatcher) {
        val uid = checkNotNull(authRepository.getActiveEcosystemOwnerUid()) { "Sign in before syncing" }
        check(preferencesRepository.isSharedFeedPublishEnabled()) { "Enable publishing before syncing" }
        transactionDao.forOwner(uid).enqueueAllSyncableToOutbox(
            accountUid = checkNotNull(authRepository.currentUserUid()) { "Sign in before syncing" },
            includeLocalOnly = true,
            includePermanentFailures = true,
        )
        transactionRepository.notifyDataChanged()
        signalImmediateSync()
    }

    /**
     * Suspends and drains ready outbox records immediately (used by [FirebaseSyncWorker] and tests).
     */
    suspend fun drainSync(
        callerTag: String = "imm",
        maxEventsToDrain: Int = Int.MAX_VALUE,
    ): DrainOutcome {
        if (!preferencesRepository.isSharedFeedPublishEnabled()) {
            return DrainOutcome.Complete
        }
        val ownerUid = authRepository.getActiveEcosystemOwnerUid() ?: return DrainOutcome.RetryNeeded(null)
        val storeDao = transactionDao.forOwner(ownerUid)
        val now = nowMillisProvider()
        storeDao.recoverAbandonedOutboxLeases(processPrefix, now)

        val authorized = ensureAuthorizedForPublish()
        val accountUid = authRepository.currentUserUid() ?: return DrainOutcome.RetryNeeded(null)
        if (!authorized) {
            val hasWork = storeDao.hasPendingOrRetryableOutboxWork(accountUid)
            if (hasWork) {
                FirebaseSyncScheduler.enqueuePendingSync(
                    context = appContext,
                    publishEnabled = true,
                    replacePending = false,
                )
                return DrainOutcome.RetryNeeded(null)
            }
            return DrainOutcome.Complete
        }

        if (!isNetworkAvailable()) {
            if (storeDao.hasPendingOrRetryableOutboxWork(accountUid)) {
                FirebaseSyncScheduler.enqueuePendingSync(
                    context = appContext,
                    publishEnabled = true,
                    replacePending = false,
                )
                return DrainOutcome.RetryNeeded(null)
            }
            return DrainOutcome.Complete
        }

        firebaseClients.ensureOnline()

        val processedCount = AtomicInteger(0)
        val uiDirty = AtomicBoolean(false)
        val anyTransientFailure = AtomicBoolean(false)

        coroutineScope {
            val workerCount = MAX_CONCURRENT_PUBLISHES
            repeat(workerCount) { workerIdx ->
                launch(ioDispatcher) {
                    val leaseOwner = "$processPrefix$callerTag:$workerIdx:${claimSeq.incrementAndGet()}"
                    while (authRepository.getActiveEcosystemOwnerUid() == ownerUid && authRepository.currentUserUid() == accountUid) {
                        val claimedTotal = processedCount.get()
                        if (claimedTotal >= maxEventsToDrain) break

                        val batch = storeDao.claimOutboxBatch(
                            accountUid = accountUid,
                            maxCount = 1,
                            leaseOwner = leaseOwner,
                            currentProcessPrefix = processPrefix,
                            leaseDurationMs = DEFAULT_LEASE_DURATION_MS,
                            nowMillis = nowMillisProvider(),
                        )
                        if (batch.isEmpty()) break
                        processedCount.incrementAndGet()

                        val work = batch[0]
                        when (publishSingleClaimed(work, leaseOwner, storeDao, ownerUid)) {
                            PublishAttemptOutcome.SYNCED -> uiDirty.set(true)
                            PublishAttemptOutcome.FAILED_TRANSIENT -> {
                                anyTransientFailure.set(true)
                                uiDirty.set(true)
                            }
                            PublishAttemptOutcome.FAILED_PERMANENT -> uiDirty.set(true)
                        }
                    }
                }
            }
        }

        if (uiDirty.get()) {
            transactionRepository.notifyDataChanged()
        }

        val hasMoreWork = storeDao.hasPendingOrRetryableOutboxWork(accountUid)
        return if (hasMoreWork || anyTransientFailure.get()) {
            val nextAt = storeDao.nextScheduledOutboxAttemptAt(accountUid)
            val delayMs = nextAt?.let { (it - nowMillisProvider()).coerceAtLeast(0L) } ?: 0L
            FirebaseSyncScheduler.enqueuePendingSync(
                context = appContext,
                publishEnabled = true,
                replacePending = false,
                initialDelayMs = delayMs,
            )
            DrainOutcome.RetryNeeded(nextAt)
        } else {
            DrainOutcome.Complete
        }
    }

    private suspend fun runDrainLoop() {
        try {
            while (wakeRequested.getAndSet(false)) {
                drainSync(callerTag = "imm")
            }
        } finally {
            drainRunning.set(false)
            if (wakeRequested.get() && drainRunning.compareAndSet(false, true)) {
                appScope.launch(ioDispatcher) {
                    runDrainLoop()
                }
            }
        }
    }

    private suspend fun publishSingleClaimed(
        work: ClaimedOutboxWork,
        leaseOwner: String,
        storeDao: TransactionDao,
        ownerUid: String,
    ): PublishAttemptOutcome {
        val outbox = work.outbox
        val record = work.record.copy(ownerUid = ownerUid)
        val startNanos = PipelineMetrics.monotonicNanos()
        PipelineMetrics.recordStage(PipelineStage.PUBLISH_STARTED)
        if (record.createdAt > 0L) {
            val approxCommitToPublishMs = (nowMillisProvider() - outbox.updatedAt).coerceAtLeast(0L)
            PipelineMetrics.recordDurationMs(
                LatencyMetric.LOCAL_COMMIT_TO_PUBLISH_START,
                approxCommitToPublishMs.toDouble(),
            )
        }

        var timedOut = false
        val result: Result<String>? = withTimeoutOrNull(attemptTimeoutMs.milliseconds) {
            suspendCancellableCoroutine { cont ->
                val resumed = AtomicBoolean(false)
                sharedTransactionRepository.publishTransaction(
                    record = record,
                    firebaseKey = outbox.firebaseKey,
                ) { publishResult ->
                    if (resumed.compareAndSet(false, true) && cont.isActive) {
                        cont.resume(publishResult)
                    }
                }
            }
        }
        if (result == null) {
            timedOut = true
        }

        val finishNanos = PipelineMetrics.monotonicNanos()
        val elapsedNanos = finishNanos - startNanos
        val finishNow = nowMillisProvider()

        if ((result != null) && result.isSuccess) {
            val syncedKey = result.getOrNull() ?: outbox.firebaseKey
            PipelineMetrics.recordStage(PipelineStage.FIREBASE_ACKED)
            PipelineMetrics.recordDurationNanos(LatencyMetric.PUBLISH_START_TO_ACK, elapsedNanos)
            PipelineMetrics.recordCaptureToAck(record.id, finishNanos)
            val fullySynced = storeDao.completeOutboxSuccess(
                eventId = outbox.eventId,
                leaseOwner = leaseOwner,
                publishedVersion = outbox.payloadVersion,
                firebaseKey = syncedKey,
                nowMillis = finishNow,
            )
            if (!fullySynced) {
                // Transaction was enriched while in-flight; trigger immediate follow-up publish.
                wakeRequested.set(true)
            }
            PayHookDiagnosticsLogger.log(
                severity = DiagnosticSeverity.INFO,
                category = LOG_CATEGORY_SYNC,
                message = "Synced payment to shared feed",
                correlationId = record.id,
            )
            return PublishAttemptOutcome.SYNCED
        }

        val error = result?.exceptionOrNull()
        val (rawCategory, isRulePermanent) = classifyFailure(error, timedOut)
        val nextRetry = outbox.retryCount + 1
        val isPermanent = isRulePermanent ||
            ((rawCategory != OutboxErrorCategory.NETWORK) &&
                (rawCategory != OutboxErrorCategory.AUTH_PENDING) &&
                (nextRetry >= MAX_NON_NETWORK_RETRIES))

        val effectiveCategory = if (!isRulePermanent && isPermanent) {
            "RETRIES_EXHAUSTED"
        } else {
            rawCategory
        }
        val backoffMs = if (isPermanent) Long.MAX_VALUE else computeBackoffWithJitterMs(outbox.retryCount)
        val nextAttemptAt = if (isPermanent) Long.MAX_VALUE else (finishNow + backoffMs)

        storeDao.completeOutboxFailure(
            eventId = outbox.eventId,
            leaseOwner = leaseOwner,
            permanent = isPermanent,
            errorCategory = effectiveCategory,
            nextAttemptAt = nextAttemptAt,
            nowMillis = finishNow,
        )
        if (isPermanent) {
            PipelineMetrics.clearCaptureStart(record.id)
        }

        PipelineMetrics.recordStage(PipelineStage.FIREBASE_FAILED, effectiveCategory)
        Log.w(
            TAG,
            "Publish failed for ${record.id} (cat=$effectiveCategory, permanent=$isPermanent): " +
                SecurityRedactor.sanitizeThrowableMessage(error),
        )
        PayHookDiagnosticsLogger.log(
            severity = if (isPermanent) DiagnosticSeverity.ERROR else DiagnosticSeverity.WARNING,
            category = LOG_CATEGORY_SYNC,
            message = "Outbox failure ($effectiveCategory, retry=$nextRetry)",
            correlationId = record.id,
        )
        return if (isPermanent) {
            PublishAttemptOutcome.FAILED_PERMANENT
        } else {
            PublishAttemptOutcome.FAILED_TRANSIENT
        }
    }

    private suspend fun ensureAuthorizedForPublish(): Boolean {
        if (preferencesRepository.isPairedRelayDevice() &&
            authRepository.currentUserUid().isNullOrBlank()
        ) {
            authRepository.awaitViewerSignedIn()
        }
        val isAuthorizedDevice = authRepository.isOwnerAuthenticated() ||
            preferencesRepository.isPairedRelayDevice()
        val hasOwnerUid = !authRepository.getActiveEcosystemOwnerUid().isNullOrBlank()
        return isAuthorizedDevice && hasOwnerUid
    }

    private fun isNetworkAvailable(): Boolean {
        networkCheckOverride?.let { return it() }
        return NetworkMonitor.isNetworkAvailable(appContext)
    }
}
