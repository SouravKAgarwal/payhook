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
            postTimeMillis = 1_796_072_400_000L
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
}
