package com.codily.payhook.domain.synchronization

import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

/**
 * Synchronizes captured transactions and real-time alert notifications across paired
 * ecosystem devices in Firebase Realtime Database.
 */
interface SharedTransactionRepository {
    fun buildTransactionKey(record: TransactionRecord): String

    fun publishIfEnabled(
        record: TransactionRecord,
        onResult: ((Result<String>) -> Unit)? = null,
    )

    fun pushLiveAlertIfEnabled(
        record: TransactionRecord,
        onResult: ((Result<String>) -> Unit)? = null,
    ) {
        onResult?.invoke(Result.success(buildTransactionKey(record)))
    }

    fun publishBatch(
        records: List<TransactionRecord>,
        onResult: (Result<Int>) -> Unit,
    )

    fun deleteTransactions(
        keys: Collection<String>,
        onResult: (Result<Unit>) -> Unit,
    )

    fun clearSharedFeed(onResult: (Result<Unit>) -> Unit)

    fun observeSharedTransactions(): Flow<List<SharedTransactionItem>>

    fun observeLiveAlerts(): Flow<List<SharedTransactionItem>> = emptyFlow()
}
