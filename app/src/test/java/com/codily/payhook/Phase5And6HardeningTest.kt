package com.codily.payhook

import com.codily.payhook.data.repository.LocalTransactionRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class Phase5And6HardeningTest {

    @Test
    fun `localTransactionRepository delegates cursor pagination to TransactionQueueDb`() = runTest {
        val db = mockk<TransactionQueueDb>(relaxed = true)
        val expected = listOf(
            TransactionRecord(
                id = "tx-9",
                amountMinor = 100_00L,
                senderName = "Test",
                sourceApp = "Paytm",
                utr = "412345678901",
                transactionTimestamp = 1_700_000_000_000L,
                captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
                syncStatus = TransactionQueueDb.SYNC_SYNCED,
            )
        )
        every {
            db.getTransactionsPage(limit = 50, beforeTimestamp = 1_700_000_001_000L, beforeId = "tx-10")
        } returns expected

        val repo = LocalTransactionRepository(db)
        val actual = repo.getTransactionsPage(
            limit = 50,
            beforeTimestamp = 1_700_000_001_000L,
            beforeId = "tx-10",
        )
        assertEquals(expected, actual)
        verify(exactly = 1) {
            db.getTransactionsPage(limit = 50, beforeTimestamp = 1_700_000_001_000L, beforeId = "tx-10")
        }
    }
}
