package com.codily.paymentwebhook

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {
    @Test
    fun useAppContext() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.codily.paymentwebhook", appContext.packageName)
    }

    @Test
    fun transactionDataSerializesExpectedJsonFields() {
        val tx = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "Received Rs. 1850.00 from Ananya Sen via UPI | UPI Ref No: 412345678901",
            postTimeMillis = 1_796_072_400_000L,
        )!!

        val json = JSONObject(tx.toJson())
        assertEquals("Paytm for Business", json.getString("source_app"))
        assertEquals(1850.0, json.getDouble("amount"), 0.001)
        assertEquals("INR", json.getString("currency"))
        assertEquals("Ananya Sen", json.getString("sender_name"))
        assertEquals("412345678901", json.getString("upi_ref_number"))
        assertEquals("Payment Received", json.getString("notification_title"))
    }

    @Test
    fun parsesAutoMatchedOrderNumber() {
        val order = WebhookSender.parseMatchedOrder("""{"ok":true,"autoMatched":{"orderNumber":"AUR-1042"}}""")
        assertEquals("AUR-1042", order)
        assertNull(WebhookSender.parseMatchedOrder("""{"ok":true,"autoMatched":null}"""))
    }

    @Test
    fun enqueueOrMergeCombinesSmsAndIncompletePaytmIntoSingleRecord() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val paytmIncomplete = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "You have received Rs. 900.00",
            postTimeMillis = System.currentTimeMillis()
        )!!
        val smsComplete = TransactionParser.parseCreditSms(
            "Your A/c *9070 is credited with Rs.900.00 on 24-10-26 by SUBASH DAS. RRN 629717080596.",
            System.currentTimeMillis()
        )!!

        val r1 = db.enqueueOrMerge(paytmIncomplete)
        assertTrue(r1 is TransactionQueueDb.EnqueueResult.Inserted)

        val r2 = db.enqueueOrMerge(smsComplete)
        assertTrue(r2 is TransactionQueueDb.EnqueueResult.MergedPending)

        val all = db.getAllTransactions()
        assertEquals(1, all.size)
        assertEquals("Paytm for Business", all[0].sourceApp)
        assertEquals("SUBASH DAS", all[0].senderName)
        assertEquals("629717080596", all[0].upiRefNumber)
        assertEquals(900.0, all[0].amount!!, 0.001)
        db.clearAll()
    }

    @Test
    fun lateSmsUpdatesSentPaytmRowInPlaceAndDeduplicatesExactUtr() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val t0 = System.currentTimeMillis()
        val paytmNoUtr = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "You have received Rs. 900.00",
            postTimeMillis = t0
        )!!

        val first = db.enqueueOrMerge(paytmNoUtr, nowMillis = t0)
        assertTrue(first is TransactionQueueDb.EnqueueResult.Inserted)
        val rowId = (first as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markSent(rowId)

        // Late SMS arrives 25s later (>18s buffer)
        val lateSms = TransactionParser.parseCreditSms(
            "Your A/c *9070 is credited with Rs.900.00 on 24-10-26 by SUBASH DAS. RRN 629717080596.",
            t0 + 25_000L
        )!!
        val merged = db.enqueueOrMerge(lateSms, nowMillis = t0 + 25_000L)
        assertTrue(merged is TransactionQueueDb.EnqueueResult.MergedPending)
        assertEquals(rowId, (merged as TransactionQueueDb.EnqueueResult.MergedPending).id)

        val rowsAfterMerge = db.getAllTransactions()
        assertEquals(1, rowsAfterMerge.size)
        assertEquals("Paytm for Business", rowsAfterMerge[0].sourceApp)
        assertEquals("SUBASH DAS", rowsAfterMerge[0].senderName)
        assertEquals("629717080596", rowsAfterMerge[0].upiRefNumber)
        assertEquals(TransactionQueueDb.STATUS_PENDING, rowsAfterMerge[0].status)

        // Strict UTR deduplication even well after 180s
        db.markSent(rowId)
        val duplicateLater = db.enqueueOrMerge(lateSms, nowMillis = t0 + 600_000L)
        assertTrue(duplicateLater is TransactionQueueDb.EnqueueResult.DeduplicatedSent)
        assertEquals(1, db.getAllTransactions().size)
        db.clearAll()
    }

    @Test
    fun smsFirstDropsDuplicatePaytmWithoutUtrAndEnrichesSender() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val t0 = System.currentTimeMillis()
        val smsShortSender = TransactionData(
            sourceApp = TransactionParser.SOURCE_SMS,
            amount = 1850.0,
            senderName = "Ananya S",
            upiRefNumber = "412345678901",
            transactionDateIso = "2026-12-02T15:00:00Z",
            title = "Payment Credited (SMS)",
            rawMessage = "Rs. 1850.00 credited by Ananya S RRN 412345678901"
        )
        val inserted = db.enqueueOrMerge(smsShortSender, nowMillis = t0)
        assertTrue(inserted is TransactionQueueDb.EnqueueResult.Inserted)

        val paytmNoUtr = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "Received Rs. 1850.00 from Ananya Sen via UPI",
            postTimeMillis = t0 + 5_000L
        )!!
        val matched = db.findAndEnrichRecentSmsMatch(
            paytmNoUtr,
            windowMs = 120_000L,
            nowMillis = t0 + 5_000L
        )
        assertTrue(matched)

        val all = db.getAllTransactions()
        assertEquals(1, all.size)
        assertEquals("Ananya Sen", all[0].senderName)
        assertEquals("412345678901", all[0].upiRefNumber)
        db.clearAll()
    }

    @Test
    fun pruneOldSentTransactionsDeletesOnlyOldSentRows() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val now = 2_000_000_000_000L
        val fifteenDaysAgo = now - (15L * 24L * 60L * 60L * 1000L)
        val fiveDaysAgo = now - (5L * 24L * 60L * 60L * 1000L)

        val oldSentTx = TransactionData("Paytm", 100.0, "Old Sent", "111111111111", "2026-01-01T00:00:00Z", "Payment", "msg1")
        val oldPendingTx = TransactionData("Paytm", 200.0, "Old Pending", "222222222222", "2026-01-01T00:00:00Z", "Payment", "msg2")
        val oldFailedTx = TransactionData("Paytm", 300.0, "Old Failed", "333333333333", "2026-01-01T00:00:00Z", "Payment", "msg3")
        val recentSentTx = TransactionData("Paytm", 400.0, "Recent Sent", "444444444444", "2026-01-10T00:00:00Z", "Payment", "msg4")

        val oldSentId = (db.enqueueOrMerge(oldSentTx, nowMillis = fifteenDaysAgo) as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markSent(oldSentId)

        db.enqueueOrMerge(oldPendingTx, nowMillis = fifteenDaysAgo)

        val oldFailedId = (db.enqueueOrMerge(oldFailedTx, nowMillis = fifteenDaysAgo) as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markFailed(oldFailedId, "HTTP 500")

        val recentSentId = (db.enqueueOrMerge(recentSentTx, nowMillis = fiveDaysAgo) as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markSent(recentSentId)

        val deleted = db.pruneOldSentTransactions(retentionDays = 14, nowMillis = now)
        assertEquals(1, deleted)

        val remainingIds = db.getAllTransactions().asSequence().map { (_, _, _, _, upiRefNumber) -> upiRefNumber }.toSet()
        assertEquals(setOf("222222222222", "333333333333", "444444444444"), remainingIds)
        db.clearAll()
    }
}
