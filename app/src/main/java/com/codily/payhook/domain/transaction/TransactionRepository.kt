package com.codily.payhook.domain.transaction

import com.codily.payhook.TransactionRecord
import com.codily.payhook.TransactionStats
import kotlinx.coroutines.flow.Flow

/**
 * Abstracts local transaction persistence and query operations.
 */
interface TransactionRepository {
    val dataChangedFlow: Flow<Unit>

    suspend fun getAllTransactions(limit: Int = 200): List<TransactionRecord>

    suspend fun getTransactionsPage(
        limit: Int = 100,
        beforeTimestamp: Long? = null,
        beforeId: String? = null,
    ): List<TransactionRecord>

    suspend fun getStats(): TransactionStats

    suspend fun pruneOldTransactions(retentionDays: Int = 30)

    suspend fun deleteTransaction(id: String)

    suspend fun getPendingSyncBatch(limit: Int = 50): List<TransactionRecord>

    suspend fun markSynced(id: String, firebaseKey: String?)

    suspend fun markSyncFailed(id: String)

    suspend fun clearAll()

    suspend fun updateDeviceNameForDeviceId(deviceId: String, newName: String)
}
