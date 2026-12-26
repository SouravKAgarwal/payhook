package com.codily.payhook.data.sync

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkRequest
import androidx.work.WorkerParameters
import com.codily.payhook.R
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import java.util.concurrent.TimeUnit

/**
 * Schedules expedited background retries for pending Firebase RTDB outbox events once
 * network connectivity is available.
 */
object FirebaseSyncScheduler {
    private const val TAG = "FirebaseSyncScheduler"
    const val UNIQUE_SYNC_WORK = "payhook_firebase_sync"

    internal fun buildSyncRequest(initialDelayMs: Long = 0L): OneTimeWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val builder = OneTimeWorkRequestBuilder<FirebaseSyncWorker>()
            .setConstraints(constraints)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS,
            )
        if (initialDelayMs > 0L) {
            builder.setInitialDelay(initialDelayMs, TimeUnit.MILLISECONDS)
        } else {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
        }
        return builder.build()
    }

    fun enqueuePendingSync(
        context: Context,
        publishEnabled: Boolean,
        replacePending: Boolean = false,
        initialDelayMs: Long = 0L,
    ) {
        if (!publishEnabled) return
        val appContext = context.applicationContext
        try {
            val policy = if (replacePending) {
                ExistingWorkPolicy.REPLACE
            } else {
                ExistingWorkPolicy.KEEP
            }
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                UNIQUE_SYNC_WORK,
                policy,
                buildSyncRequest(initialDelayMs = initialDelayMs),
            )
        } catch (e: Exception) {
            // WorkManager may be uninitialized in JVM unit test contexts.
            Log.d(TAG, "Skipping WorkManager enqueue: ${e.javaClass.simpleName}")
        }
    }
}

/**
 * WorkManager recovery entry point delegating to the shared [OutboxSyncManager] publisher.
 */
@HiltWorker
class FirebaseSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val outboxSyncManager: OutboxSyncManager,
    private val authRepository: AuthRepository,
    private val preferencesRepository: PreferencesRepository,
    private val firebaseClients: FirebaseClients,
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val SYNC_CHANNEL_ID = "payhook_keepalive"
        private const val SYNC_NOTIF_ID = 1002

        internal suspend fun executeWorkerSync(
            preferencesRepository: PreferencesRepository,
            authRepository: AuthRepository,
            outboxSyncManager: OutboxSyncManager,
            firebaseClients: FirebaseClients? = null,
        ): Result {
            firebaseClients?.ensureOnline()
            val publishEnabled = preferencesRepository.isSharedFeedPublishEnabled()
            if (!publishEnabled) {
                return Result.success()
            }
            if (preferencesRepository.isPairedRelayDevice() &&
                authRepository.currentUserUid().isNullOrBlank()
            ) {
                authRepository.awaitViewerSignedIn()
            }
            val isAuthorizedDevice = authRepository.isOwnerAuthenticated() ||
                preferencesRepository.isPairedRelayDevice()
            val hasOwnerUid = !authRepository.getActiveEcosystemOwnerUid().isNullOrBlank()
            if (!isAuthorizedDevice || !hasOwnerUid) {
                return Result.failure()
            }

            return when (outboxSyncManager.drainSync(callerTag = "wrk")) {
                OutboxSyncManager.DrainOutcome.Complete -> Result.success()
                is OutboxSyncManager.DrainOutcome.RetryNeeded -> Result.retry()
            }
        }
    }

    override suspend fun getForegroundInfo(): ForegroundInfo {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if ((manager != null) && (manager.getNotificationChannel(SYNC_CHANNEL_ID) == null)) {
            val channel = NotificationChannel(
                SYNC_CHANNEL_ID,
                applicationContext.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                setShowBadge(false)
            }
            manager.createNotificationChannel(channel)
        }
        val notification = NotificationCompat.Builder(applicationContext, SYNC_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(applicationContext.getString(R.string.notif_service_title))
            .setContentText(applicationContext.getString(R.string.notif_service_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
        return ForegroundInfo(SYNC_NOTIF_ID, notification)
    }

    override suspend fun doWork(): Result {
        return executeWorkerSync(
            preferencesRepository = preferencesRepository,
            authRepository = authRepository,
            outboxSyncManager = outboxSyncManager,
            firebaseClients = firebaseClients,
        )
    }
}
