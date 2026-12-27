package com.codily.payhook.data

import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.repository.FirebaseSharedTransactionRepository
import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.testing.FakeAuthRepository
import com.codily.payhook.testing.FakePreferencesRepository
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class FirebaseSharedTransactionRepositoryTest {

    @Test
    fun `projectListFromEvents maintains isolated state for each collector`() = runTest {
        val repo = FirebaseSharedTransactionRepository(
            firebaseClients = mockk<FirebaseClients>(relaxed = true),
            authRepository = FakeAuthRepository(),
            preferencesRepository = FakePreferencesRepository(),
            computeDispatcher = StandardTestDispatcher(testScheduler),
        )
        val itemA = SharedTransactionItem(
            key = "key_a",
            amount = 100.0,
            senderName = "Alice",
            sourceApp = "Paytm",
            upiRefNumber = "111222333444",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 1_000L,
        )
        val itemB = SharedTransactionItem(
            key = "key_b",
            amount = 200.0,
            senderName = "Bob",
            sourceApp = "Paytm",
            upiRefNumber = "555666777888",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 2_000L,
        )

        var collectionCount = 0
        val statefulUpstreamFlow = repo.projectListFromEvents(
            flow {
                collectionCount++
                if (collectionCount == 1) {
                    emit(RemoteFeedEvent.Added(itemA))
                } else {
                    emit(RemoteFeedEvent.Added(itemB))
                }
            },
        )

        assertEquals(listOf("key_a"), statefulUpstreamFlow.toList().last().map { it.key })
        assertEquals(listOf("key_b"), statefulUpstreamFlow.toList().last().map { it.key })
    }
}
