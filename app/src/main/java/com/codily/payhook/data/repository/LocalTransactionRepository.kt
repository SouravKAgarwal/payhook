package com.codily.payhook.data.repository

import com.codily.payhook.PaymentCaptureManager
import com.codily.payhook.TransactionQueueDb
import com.codily.payhook.TransactionRecord
import com.codily.payhook.TransactionStats
import com.codily.payhook.domain.transaction.TransactionRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalTransactionRepository @Inject constructor(
    private val db: TransactionQueueDb,
) : TransactionRepository {

    override val dataChangedFlow: Flow<Unit> = PaymentCaptureManager.dataChangedFlow

    override suspend fun getAllTransactions(limit: Int): List<TransactionRecord> =
        withContext(Dispatchers.IO) {
            db.getAllTransactions(limit)
        }

    override suspend fun getTransactionsPage(
        limit: Int,
        beforeTimestamp: Long?,
        beforeId: String?,
    ): List<TransactionRecord> =
        withContext(Dispatchers.IO) {
            db.getTransactionsPage(limit = limit, beforeTimestamp = beforeTimestamp, beforeId = beforeId)
        }

    override suspend fun getStats(): TransactionStats =
        withContext(Dispatchers.IO) {
            db.getStats()
        }

    override suspend fun pruneOldTransactions(retentionDays: Int) {
        withContext(Dispatchers.IO) {
            db.pruneOldTransactions(retentionDays = retentionDays)
        }
    }

    override suspend fun deleteTransaction(id: String) {
        withContext(Dispatchers.IO) {
            db.deleteById(id)
        }
        PaymentCaptureManager.notifyDataChanged()
    }

    override suspend fun getPendingSyncBatch(limit: Int): List<TransactionRecord> =
        withContext(Dispatchers.IO) {
            db.getPendingSyncBatch(limit = limit)
        }

    override suspend fun markSynced(id: String, firebaseKey: String?) {
        withContext(Dispatchers.IO) {
            db.markSynced(id = id, firebaseKey = firebaseKey)
        }
    }

    override suspend fun markSyncFailed(id: String) {
        withContext(Dispatchers.IO) {
            db.markSyncFailed(id = id)
        }
    }

    override suspend fun clearAll() {
        withContext(Dispatchers.IO) {
            db.clearAll()
        }
        PaymentCaptureManager.notifyDataChanged()
    }

    override suspend fun updateDeviceNameForDeviceId(deviceId: String, newName: String) {
        withContext(Dispatchers.IO) {
            db.updateDeviceNameForDeviceId(deviceId, newName)
        }
        PaymentCaptureManager.notifyDataChanged()
    }
}
