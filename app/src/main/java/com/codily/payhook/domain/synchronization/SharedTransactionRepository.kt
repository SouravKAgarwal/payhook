package com.codily.payhook.domain.synchronization

import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.RemoteTransactionPage
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * Synchronizes captured transactions across paired ecosystem devices in Firebase Realtime Database.
 */
interface SharedTransactionRepository {
    fun buildTransactionKey(record: TransactionRecord): String

    fun publishIfEnabled(
        record: TransactionRecord,
        onResult: ((Result<String>) -> Unit)? = null,
    )

    /**
     * Publishes [record] idempotently under [firebaseKey] to the ecosystem `transactions` node.
     */
    fun publishTransaction(
        record: TransactionRecord,
        firebaseKey: String,
        onResult: (Result<String>) -> Unit,
    ) {
        publishIfEnabled(record) { txResult ->
            onResult(txResult)
        }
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

    fun observeSharedTransactionEvents(): Flow<RemoteFeedEvent> =
        observeSharedTransactions().map { RemoteFeedEvent.SnapshotLoaded(it) }

    suspend fun fetchOlderTransactions(
        beforeCreatedAt: Long,
        beforeKey: String,
        limit: Int = 100,
    ): Result<RemoteTransactionPage> =
        Result.success(RemoteTransactionPage(items = emptyList(), hasMore = false))
}
