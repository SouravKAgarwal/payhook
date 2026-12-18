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
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.assisted.Assisted
import dagger.assisted.AssistedInject
import kotlinx.coroutines.suspendCancellableCoroutine
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume

/**
 * Schedules expedited background retries for pending Firebase RTDB transaction syncs once
 * network connectivity is available.
 */
object FirebaseSyncScheduler {
    private const val TAG = "FirebaseSyncScheduler"
    const val UNIQUE_SYNC_WORK = "payhook_firebase_sync"

    internal fun buildSyncRequest(): OneTimeWorkRequest {
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        return OneTimeWorkRequestBuilder<FirebaseSyncWorker>()
            .setConstraints(constraints)
            .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
            .setBackoffCriteria(
                BackoffPolicy.EXPONENTIAL,
                WorkRequest.MIN_BACKOFF_MILLIS,
                TimeUnit.MILLISECONDS,
            )
            .build()
    }

    fun enqueuePendingSync(
        context: Context,
        publishEnabled: Boolean,
        replacePending: Boolean = false,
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
                buildSyncRequest(),
            )
        } catch (e: Exception) {
            // WorkManager may be uninitialized in JVM unit test contexts.
            Log.d(TAG, "Skipping WorkManager enqueue: ${e.javaClass.simpleName}")
        }
    }
}

/**
 * Flushes locally queued (SYNC_PENDING / SYNC_FAILED) transactions to Firebase RTDB
 * after offline capture, transient errors, or device restarts.
 */
@HiltWorker
class FirebaseSyncWorker @AssistedInject constructor(
    @Assisted appContext: Context,
    @Assisted params: WorkerParameters,
    private val transactionRepository: TransactionRepository,
    private val sharedTransactionRepository: SharedTransactionRepository,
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
            transactionRepository: TransactionRepository,
            sharedTransactionRepository: SharedTransactionRepository,
            firebaseClients: FirebaseClients? = null,
        ): Result {
            firebaseClients?.ensureOnline()
            val publishEnabled = preferencesRepository.isSharedFeedPublishEnabled()
            if (publishEnabled &&
                preferencesRepository.isPairedRelayDevice() &&
                authRepository.currentUserUid().isNullOrBlank()
            ) {
                authRepository.awaitViewerSignedIn()
            }
            val isAuthorizedDevice = authRepository.isOwnerAuthenticated() ||
                preferencesRepository.isPairedRelayDevice()
            val hasOwnerUid = !authRepository.getActiveEcosystemOwnerUid().isNullOrBlank()
            return syncPendingBatch(
                publishEnabled = publishEnabled,
                isAuthorizedDevice = isAuthorizedDevice,
                hasOwnerUid = hasOwnerUid,
                transactionRepository = transactionRepository,
                sharedTransactionRepository = sharedTransactionRepository,
            )
        }

        internal suspend fun syncPendingBatch(
            publishEnabled: Boolean,
            isAuthorizedDevice: Boolean,
            hasOwnerUid: Boolean,
            transactionRepository: TransactionRepository,
            sharedTransactionRepository: SharedTransactionRepository,
            onSynced: () -> Unit = { transactionRepository.notifyDataChanged() },
        ): Result {
            if (!publishEnabled) {
                return Result.success()
            }
            val pending = transactionRepository.getPendingSyncBatch(limit = 50)
            if (pending.isEmpty()) {
                return Result.success()
            }
            if (!isAuthorizedDevice || !hasOwnerUid) {
                return Result.failure()
            }

            val publishResult = suspendCancellableCoroutine { cont ->
                sharedTransactionRepository.publishBatch(pending) { result ->
                    if (cont.isActive) {
                        cont.resume(result)
                    }
                }
            }

            return if (publishResult.isSuccess) {
                val updates = pending.map { record ->
                    record.id to sharedTransactionRepository.buildTransactionKey(record)
                }
                transactionRepository.markSyncedBatch(updates)
                onSynced()
                Result.success()
            } else {
                val pendingIds = ArrayList<String>(pending.size)
                for (item in pending) {
                    if (item.syncStatus == TransactionStatus.SYNC_PENDING) {
                        pendingIds.add(item.id)
                    }
                }
                if (pendingIds.isNotEmpty()) {
                    transactionRepository.markSyncFailedBatch(pendingIds)
                }
                Result.retry()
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
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            firebaseClients = firebaseClients,
        )
    }
}
