package com.codily.payhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class Phase2ReliabilityTest {

    @Test
    fun `extractAmountMinor preserves exact decimal paise without Double drift`() {
        assertEquals(50000L, TransactionParser.extractAmountMinor("Received Rs. 500.00 from Rahul"))
        assertEquals(12550L, TransactionParser.extractAmountMinor("Credited INR 125.50 via UPI"))
        assertEquals(105L, TransactionParser.extractAmountMinor("Paid Rs 1.05"))
        assertNull(TransactionParser.extractAmountMinor("No payment amount here"))
    }

    @Test
    fun `transactionRecord keeps capture and sync status independent`() {
        val rec = TransactionRecord(
            id = "tx-100",
            amountMinor = 12550L,
            senderName = "Rahul",
            sourceApp = "Paytm for Business",
            upiReference = "REF123456",
            utr = null,
            transactionTimestamp = 1_700_000_000_000L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_PENDING,
        )
        assertEquals(125.50, rec.amount ?: 0.0, 0.0001)
        assertEquals("REF123456", rec.upiRefNumber)
        assertEquals(TransactionQueueDb.CAPTURE_CAPTURED, rec.captureStatus)
        assertEquals(TransactionQueueDb.SYNC_PENDING, rec.syncStatus)
    }
}
