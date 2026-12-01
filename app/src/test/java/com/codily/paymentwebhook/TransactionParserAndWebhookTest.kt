package com.codily.paymentwebhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TransactionParserAndWebhookTest {

    @Test
    fun `parses valid paytm for business notification matching webhook schema`() {
        val tx = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "Received Rs. 1850.00 from Ananya Sen via UPI | UPI Ref No: 412345678901",
            postTimeMillis = 1_796_072_400_500L
        )

        assertNotNull(tx)
        assertEquals("Paytm for Business", tx!!.sourceApp)
        assertEquals(1850.0, tx.amount!!, 0.001)
        assertEquals("Ananya Sen", tx.senderName)
        assertEquals("412345678901", tx.upiRefNumber)
        assertEquals("Payment Received", tx.title)
        assertTrue(tx.transactionDateIso.endsWith("Z"))
        assertFalse(tx.transactionDateIso.contains("."))
    }

    @Test
    fun `parses valid consumer paytm received notification`() {
        val tx = TransactionParser.parse(
            packageName = "net.one97.paytm",
            title = "Payment Received",
            text = "Received ₹1,250.50 from Rahul Sharma via Paytm UPI Ref 319812345678",
            postTimeMillis = 1_700_000_000_000L
        )

        assertNotNull(tx)
        assertEquals("Paytm", tx!!.sourceApp)
        assertEquals(1250.50, tx.amount!!, 0.001)
        assertEquals("Rahul Sharma", tx.senderName)
        assertEquals("319812345678", tx.upiRefNumber)
        assertEquals("2023-11-14T22:13:20Z", tx.transactionDateIso)
    }

    @Test
    fun `parses sender before verb when notification uses paid phrasing`() {
        val tx = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "SUBASH DAS paid ₹900.00",
            postTimeMillis = 1_796_072_400_000L
        )

        assertNotNull(tx)
        assertEquals(900.0, tx!!.amount!!, 0.001)
        assertEquals("SUBASH DAS", tx.senderName)
    }

    @Test
    fun `parses bank credit sms with rrn and sender cleanly`() {
        val sms = "Your A/c *9070 is credited with Rs.900.00 on 24-10-26 by SUBASH DAS. RRN 629717080596."
        val tx = TransactionParser.parseCreditSms(sms, 1_796_072_400_000L)

        assertNotNull(tx)
        assertEquals("SMS", tx!!.sourceApp)
        assertEquals(900.0, tx.amount!!, 0.001)
        assertEquals("SUBASH DAS", tx.senderName)
        assertEquals("629717080596", tx.upiRefNumber)
        assertEquals("Payment Credited (SMS)", tx.title)
        assertEquals(sms, tx.rawMessage)

        val debitSms = "Your A/c *9070 is debited with Rs.900.00 on 24-10-26 to SUBASH DAS. RRN 629717080596."
        assertNull(TransactionParser.parseCreditSms(debitSms, 1_796_072_400_000L))
    }

    @Test
    fun `merges sender and utr from sms into paytm notification when paytm omits both`() {
        val paytmNotif = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "You have received Rs. 900.00",
            postTimeMillis = 1_796_072_400_000L
        )!!
        assertNull(paytmNotif.senderName)
        assertNull(paytmNotif.upiRefNumber)

        val sms = "Your A/c *9070 is credited with Rs.900.00 on 24-10-26 by SUBASH DAS. RRN 629717080596."
        val smsDetails = SmsUtrMatcher.matchSmsCandidateDetails(
            paytmNotif.amount,
            paytmNotif.senderName,
            sms
        )
        assertNotNull(smsDetails)

        val merged = SmsUtrMatcher.mergePaytmWithSms(paytmNotif, smsDetails!!)
        assertEquals("Paytm for Business", merged.sourceApp)
        assertEquals(900.0, merged.amount!!, 0.001)
        assertEquals("SUBASH DAS", merged.senderName)
        assertEquals("629717080596", merged.upiRefNumber)
        assertEquals("Payment Received", merged.title)
        assertEquals("You have received Rs. 900.00", merged.rawMessage)
    }

    @Test
    fun `does not match sms when amount or explicit sender differs`() {
        val diffAmountSms = "Rs.1851.00 credited to A/c X1234 by Ananya Sen (UPI Ref no 412345678901)."
        assertNull(SmsUtrMatcher.matchSmsCandidate(1850.0, "Ananya Sen", diffAmountSms))

        val diffSenderSms = "Rs.1850.00 credited to A/c X1234 by Rohan Verma (UPI Ref no 412345678901)."
        assertNull(SmsUtrMatcher.matchSmsCandidate(1850.0, "Ananya Sen", diffSenderSms))
    }

    @Test
    fun `ignores prepaid promotional notification`() {
        val tx = TransactionParser.parse(
            packageName = "net.one97.paytm",
            title = "Prepaid Recharge Offer",
            text = "Prepaid recharge now and win up to ₹500 cashback offer!",
            postTimeMillis = 1_700_000_000_000L
        )

        assertNull(tx)
    }

    @Test
    fun `ignores scratch card promo even if it mentions received`() {
        val tx = TransactionParser.parse(
            packageName = "net.one97.paytm",
            title = "Reward Unlocked",
            text = "You have received a scratch card! Win up to ₹100.",
            postTimeMillis = 1_700_000_000_000L
        )

        assertNull(tx)
    }

    @Test
    fun `validates https webhook urls strictly`() {
        assertTrue(WebhookSender.isValidWebhookUrl("https://yourdomain.com/api/webhooks/paytm"))
        assertFalse(WebhookSender.isValidWebhookUrl("http://yourdomain.com/api/webhooks/paytm"))
        assertFalse(WebhookSender.isValidWebhookUrl("https://"))
        assertFalse(WebhookSender.isValidWebhookUrl("https://user:pass@example.com/webhook"))
        assertFalse(WebhookSender.isValidWebhookUrl("not-a-url"))
    }

    @Test
    fun `computes deterministic hmac sha256 signature`() {
        val sig1 = WebhookSender.computeHmacSha256("1700000000.{}", "my-secret")
        val sig2 = WebhookSender.computeHmacSha256("1700000000.{}", "my-secret")
        assertEquals(64, sig1.length)
        assertEquals(sig1, sig2)
    }
}
