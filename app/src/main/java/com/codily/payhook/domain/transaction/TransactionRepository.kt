package com.codily.payhook.domain.transaction

import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionRetentionPolicy
import com.codily.payhook.domain.model.TransactionStats
import kotlinx.coroutines.flow.Flow

/**
 * Abstracts local transaction persistence and query operations.
 */
interface TransactionRepository {
    val dataChangedFlow: Flow<Unit>

    fun notifyDataChanged()

    suspend fun getAllTransactions(limit: Int = 200): List<TransactionRecord>

    suspend fun getTransactionsPage(
        limit: Int = 100,
        beforeTimestamp: Long? = null,
        beforeId: String? = null,
    ): List<TransactionRecord>

    suspend fun getStats(): TransactionStats

    suspend fun pruneOldTransactions(retentionDays: Int = TransactionRetentionPolicy.DEFAULT_DAYS)

    suspend fun deleteTransaction(id: String)

    suspend fun getPendingSyncBatch(limit: Int = 50): List<TransactionRecord>

    suspend fun markSynced(id: String, firebaseKey: String?)

    suspend fun markSyncedBatch(updates: List<Pair<String, String?>>)

    suspend fun markSyncFailed(id: String)

    suspend fun markSyncFailedBatch(ids: List<String>)

    suspend fun clearAll()

    suspend fun updateDeviceNameForDeviceId(deviceId: String, newName: String)
}
