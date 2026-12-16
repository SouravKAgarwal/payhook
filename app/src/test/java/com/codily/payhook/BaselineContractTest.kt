package com.codily.payhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 0 baseline contract tests capturing existing behavior across parsers,
 * matchers, security validators, merger/filter logic, and formatters before
 * refactoring begins.
 */
class BaselineContractTest {

    @Test
    fun `mapSourceAppName maps all supported payment packages and falls back for unknown`() {
        assertEquals("Paytm", TransactionParser.mapSourceAppName(TransactionParser.PKG_PAYTM))
        assertEquals("Paytm for Business", TransactionParser.mapSourceAppName(TransactionParser.PKG_PAYTM_BUSINESS))
        assertEquals("PhonePe", TransactionParser.mapSourceAppName(TransactionParser.PKG_PHONEPE))
        assertEquals("PhonePe Business", TransactionParser.mapSourceAppName(TransactionParser.PKG_PHONEPE_BUSINESS))
        assertEquals("Google Pay", TransactionParser.mapSourceAppName(TransactionParser.PKG_GPAY))
        assertEquals("Google Pay for Business", TransactionParser.mapSourceAppName(TransactionParser.PKG_GPAY_BUSINESS))
        assertEquals("BharatPe", TransactionParser.mapSourceAppName(TransactionParser.PKG_BHARATPE))
        assertEquals("BharatPe", TransactionParser.mapSourceAppName(TransactionParser.PKG_BHARATPE_MERCHANT))
        assertEquals("BHIM", TransactionParser.mapSourceAppName(TransactionParser.PKG_BHIM))
        assertEquals("com.example.unknown", TransactionParser.mapSourceAppName("com.example.unknown"))
    }

    @Test
    fun `extractAmount handles Indian comma formatting, currency prefixes, and rejects zero or missing`() {
        assertEquals(125000.50, TransactionParser.extractAmount("Received ₹1,25,000.50 from Raj")!!, 0.001)
        assertEquals(99.0, TransactionParser.extractAmount("Credited INR 99")!!, 0.001)
        assertEquals(50.25, TransactionParser.extractAmount("Received Rs50.25")!!, 0.001)
        assertNull(TransactionParser.extractAmount("Received ₹0.00 from Raj"))
        assertNull(TransactionParser.extractAmount("Received 500 from Raj"))
    }

    @Test
    fun `extractUtr supports labeled references, UPI slash format, and standalone 12 digits`() {
        assertEquals("412345678901", TransactionParser.extractUtr("Txn ID: 412345678901"))
        assertEquals("AB123456789012", TransactionParser.extractUtr("Ref No #AB123456789012"))
        assertEquals("629717080596", TransactionParser.extractUtr("Credited via UPI/629717080596/payment"))
        assertEquals("998877665544", TransactionParser.extractUtr("Payment ref 998877665544 settled"))
        assertNull(TransactionParser.extractUtr("Short ref 12345678901"))
    }

    @Test
    fun `parse rejects all debit and outgoing phrasing and handles consumer PhonePe`() {
        val phonePe = TransactionParser.parse(
            packageName = TransactionParser.PKG_PHONEPE,
            title = "Money Received",
            text = "Received ₹750 from Kiran Verma",
            postTimeMillis = 1_700_000_000_000L
        )
        assertNotNull(phonePe)
        assertEquals("PhonePe", phonePe!!.sourceApp)
        assertEquals(750.0, phonePe.amount!!, 0.001)
        assertEquals("Kiran Verma", phonePe.senderName)

        val debitTexts = listOf(
            "Rs. 500 debited from your account",
            "INR 1000 withdrawn at ATM",
            "Rs. 250 spent on card",
            "Rs. 50 charged as fee",
            "Rs. 100 deducted from wallet",
            "You have sent Rs. 300 to Merchant",
            "Sent Rs. 200.00 to Amit"
        )
        for (body in debitTexts) {
            assertNull(
                "Expected rejection for: $body",
                TransactionParser.parse(TransactionParser.PKG_PAYTM, "Alert", body, 1_700_000_000_000L)
            )
        }
    }

    @Test
    fun `parseCreditSms requires credit keyword, utr, and amount`() {
        val deposited = TransactionParser.parseCreditSms(
            "INR 1,500.00 deposited to A/c XX1234 by Neha Roy. UTR 412345678901",
            1_700_000_000_000L
        )
        assertNotNull(deposited)
        assertEquals(1500.0, deposited!!.amount!!, 0.001)
        assertEquals("Neha Roy", deposited.senderName)
        assertEquals("412345678901", deposited.upiRefNumber)

        assertNull(TransactionParser.parseCreditSms("Your A/c is credited with Rs. 500.00", 1_700_000_000_000L))
        assertNull(TransactionParser.parseCreditSms("Your A/c is credited. UTR 412345678901", 1_700_000_000_000L))
        assertNull(TransactionParser.parseCreditSms("   ", 1_700_000_000_000L))
    }

    @Test
    fun `sms matcher generic sender and vpa compatibility rules hold`() {
        assertTrue(SmsUtrMatcher.isGenericSender(null))
        assertTrue(SmsUtrMatcher.isGenericSender("Paytm User"))
        assertTrue(SmsUtrMatcher.isGenericSender("123456"))
        assertFalse(SmsUtrMatcher.isGenericSender("Ananya Sen"))

        assertNull(SmsUtrMatcher.cleanNonGenericSenderName("Unknown"))
        assertEquals("Ananya Sen", SmsUtrMatcher.cleanNonGenericSenderName("Ananya Sen thru"))

        val vpaVsName = SmsUtrMatcher.chooseCleanerSenderName("rahul@okicici", "RAHUL SHARMA")
        assertEquals("RAHUL SHARMA", vpaVsName)

        val details = SmsUtrMatcher.matchSmsCandidateDetails(
            txAmount = 500.0,
            txSender = "Paytm User",
            smsBody = "Rs. 500.00 credited to A/c X1111 by Amitabh Roy. UTR 412345678901"
        )
        assertNotNull(details)
        assertEquals("412345678901", details!!.utr)
        assertEquals("Amitabh Roy", details.senderName)
    }

    @Test
    fun `transaction merger handles empty inputs, null deviceIds, and case-insensitive utr dedup`() {
        assertTrue(TransactionMerger.merge(emptyList(), emptyList(), "DEV-1").isEmpty())

        val local = listOf(
            TransactionRecord(
                id = "1",
                amountMinor = 100_00L,
                senderName = "Test Sender",
                sourceApp = "Paytm",
                utr = "ABC123456789",
                transactionTimestamp = 1_700_000_000_000L,
                captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
                syncStatus = TransactionQueueDb.SYNC_SYNCED,
                deviceName = null,
                deviceId = null,
            )
        )
        val sharedSameUtrLower = listOf(
            SharedTransactionItem(
                key = "tx_remote_dup",
                amount = 100.0,
                senderName = "Test Sender",
                sourceApp = "Paytm",
                upiRefNumber = "abc123456789",
                status = TransactionQueueDb.SYNC_SYNCED,
                createdAt = 1_700_000_050_000L,
                deviceName = "Other Phone",
                deviceId = "DEV-2",
            )
        )

        val merged = TransactionMerger.merge(local, sharedSameUtrLower, "DEV-1")
        assertEquals(1, merged.size)
        assertEquals("DEV-1", merged[0].deviceId)
        assertTrue(merged[0].isLocal)
    }

    @Test
    fun `transaction filter handles null amounts and this-device fallback`() {
        val noAmount = TransactionRecord(
            id = "5",
            amountMinor = 0L,
            senderName = "Unknown",
            sourceApp = "Paytm",
            utr = null,
            transactionTimestamp = 1_700_000_000_000L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY,
            deviceId = null,
        )

        assertEquals(1, TransactionFilter.apply(listOf(noAmount), TransactionFilterMode.THIS_DEVICE, "", "DEV-1").size)
        assertEquals(0, TransactionFilter.apply(listOf(noAmount), TransactionFilterMode.SYNCED, "").size)
        assertEquals(0, TransactionFilter.apply(listOf(noAmount), TransactionFilterMode.ENRICHED, "").size)
        assertEquals(1, TransactionFilter.apply(listOf(noAmount), TransactionFilterMode.ALL, "unknown").size)
    }

    @Test
    fun `formatters handle amount formatting and pairing token bounds`() {
        assertEquals("125,000.50", Formatters.formatAmount(125000.5))
        assertEquals("0.00", Formatters.formatAmount(0.0))
        val valid26 = "PHK-ABCDEFGHJKLMNPQRSTUVWXYZ23"
        val valid40 = "PHK-" + "A".repeat(40)
        val tooLong41 = "PHK-" + "A".repeat(41)
        assertEquals(valid26, Formatters.normalizePairingCode(valid26))
        assertEquals(valid40, Formatters.normalizePairingCode(valid40))
        assertNull(Formatters.normalizePairingCode("PHK-1234567890"))
        assertNull(Formatters.normalizePairingCode(tooLong41))
        assertNull(Formatters.normalizePairingCode("payhook://pair?token=$valid26"))
    }
}
