package com.codily.payhook.data.sync

import android.content.Context
import android.util.Log
import androidx.hilt.work.HiltWorker
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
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
 * Schedules background retries for pending Firebase RTDB transaction syncs once
 * network connectivity is available.
 */
object FirebaseSyncScheduler {
    private const val TAG = "FirebaseSyncScheduler"
    const val UNIQUE_SYNC_WORK = "payhook_firebase_sync"

    fun enqueuePendingSync(context: Context, publishEnabled: Boolean) {
        if (!publishEnabled) return
        val appContext = context.applicationContext
        try {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = OneTimeWorkRequestBuilder<FirebaseSyncWorker>()
                .setConstraints(constraints)
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30, TimeUnit.SECONDS)
                .build()
            WorkManager.getInstance(appContext).enqueueUniqueWork(
                UNIQUE_SYNC_WORK,
                ExistingWorkPolicy.KEEP,
                request,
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
) : CoroutineWorker(appContext, params) {

    companion object {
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

    override suspend fun doWork(): Result {
        val publishEnabled = preferencesRepository.isSharedFeedPublishEnabled()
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
}
