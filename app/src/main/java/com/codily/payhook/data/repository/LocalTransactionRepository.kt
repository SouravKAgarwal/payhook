package com.codily.payhook.data.repository

import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStats
import com.codily.payhook.domain.transaction.TransactionRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class LocalTransactionRepository @Inject constructor(
    private val transactionDao: TransactionDao,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
) : TransactionRepository {

    private val _dataChangedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val dataChangedFlow: Flow<Unit> = _dataChangedFlow.asSharedFlow()

    override fun notifyDataChanged() {
        _dataChangedFlow.tryEmit(Unit)
    }

    override suspend fun getAllTransactions(limit: Int): List<TransactionRecord> =
        withContext(ioDispatcher) {
            transactionDao.getAllTransactions(limit)
        }

    override suspend fun getTransactionsPage(
        limit: Int,
        beforeTimestamp: Long?,
        beforeId: String?,
    ): List<TransactionRecord> =
        withContext(ioDispatcher) {
            transactionDao.getTransactionsPage(limit = limit, beforeTimestamp = beforeTimestamp, beforeId = beforeId)
        }

    override suspend fun getStats(): TransactionStats =
        withContext(ioDispatcher) {
            transactionDao.getStats()
        }

    override suspend fun pruneOldTransactions(retentionDays: Int) {
        withContext(ioDispatcher) {
            transactionDao.pruneOldTransactions(retentionDays = retentionDays)
        }
    }

    override suspend fun deleteTransaction(id: String) {
        withContext(ioDispatcher) {
            transactionDao.deleteById(id)
        }
        notifyDataChanged()
    }

    override suspend fun getPendingSyncBatch(limit: Int): List<TransactionRecord> =
        withContext(ioDispatcher) {
            transactionDao.getPendingSyncBatch(limit = limit)
        }

    override suspend fun markSynced(id: String, firebaseKey: String?) {
        withContext(ioDispatcher) {
            transactionDao.markSynced(id = id, firebaseKey = firebaseKey)
        }
    }

    override suspend fun markSyncedBatch(updates: List<Pair<String, String?>>) {
        if (updates.isEmpty()) return
        withContext(ioDispatcher) {
            transactionDao.markSyncedBatch(updates)
        }
    }

    override suspend fun markSyncFailed(id: String) {
        withContext(ioDispatcher) {
            transactionDao.markSyncFailed(id = id)
        }
    }

    override suspend fun markSyncFailedBatch(ids: List<String>) {
        if (ids.isEmpty()) return
        withContext(ioDispatcher) {
            transactionDao.markSyncFailedBatch(ids)
        }
    }

    override suspend fun clearAll() {
        withContext(ioDispatcher) {
            transactionDao.clearAll()
        }
        notifyDataChanged()
    }

    override suspend fun updateDeviceNameForDeviceId(deviceId: String, newName: String) {
        withContext(ioDispatcher) {
            transactionDao.updateDeviceNameForDeviceId(deviceId, newName)
        }
        notifyDataChanged()
    }
}
