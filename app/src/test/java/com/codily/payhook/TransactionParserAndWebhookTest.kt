package com.codily.payhook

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
            postTimeMillis = 1_796_072_400_500L,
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

        val (sourceApp, amount, senderName, upiRefNumber, _, title, rawMessage) = SmsUtrMatcher.mergePaytmWithSms(paytmNotif, smsDetails!!)
        assertEquals("Paytm for Business", sourceApp)
        assertEquals(900.0, amount!!, 0.001)
        assertEquals("SUBASH DAS", senderName)
        assertEquals("629717080596", upiRefNumber)
        assertEquals("Payment Received", title)
        assertEquals("You have received Rs. 900.00", rawMessage)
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

    @Test
    fun `cleanSenderName trims collapses spaces and strips trailing stop words and punctuation`() {
        assertEquals("NABAJIT SARMA", cleanSenderName("NABAJIT SARMA thru"))
        assertEquals("Mr Md Inamuddni", cleanSenderName("Mr Md Inamuddni thru"))
        assertEquals("NABAJIT SARMA", cleanSenderName("  NABAJIT   SARMA   THRU  UPI  - : . , / | "))
        assertEquals("Ananya Sen", cleanSenderName("Ananya Sen - via. thru/"))
        assertEquals("Rahul Sharma", cleanSenderName("Rahul Sharma through by from on to for upi ref utr"))
        assertEquals("Mr. A. K. Verma", cleanSenderName("Mr. A. K. Verma"))
        assertEquals("", cleanSenderName(null))
        assertEquals("", cleanSenderName("   "))
    }

    @Test
    fun `paytm and bank sms extraction stops before trailing connector keywords`() {
        val paytmThru = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "Received Rs. 500.00 from NABAJIT SARMA thru UPI Ref 412345678901",
            postTimeMillis = 1_796_072_400_000L
        )
        assertEquals("NABAJIT SARMA", paytmThru?.senderName)

        val paytmThruEnd = TransactionParser.parse(
            packageName = "net.one97.paytm",
            title = "Payment Received",
            text = "Received ₹750 from Mr Md Inamuddni thru",
            postTimeMillis = 1_796_072_400_000L
        )
        assertEquals("Mr Md Inamuddni", paytmThruEnd?.senderName)

        val paytmPaidThru = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "NABAJIT SARMA thru UPI paid ₹900.00",
            postTimeMillis = 1_796_072_400_000L
        )
        assertEquals("NABAJIT SARMA", paytmPaidThru?.senderName)

        val smsCases = listOf(
            "Your A/c *9070 is credited with Rs.900.00 on 24-10-26 by Mr Md Inamuddni thru IMPS. RRN 629717080596." to "Mr Md Inamuddni",
            "Your A/c *9070 is credited by Rs.500.00 on 24-10-26 from NABAJIT SARMA through NEFT Ref 629717080596." to "NABAJIT SARMA",
            "Rs.600.00 credited to A/c X1234 via UPI by Priya Nair AT 10:30 AM UTR 629717080596" to "Priya Nair",
            "Rs.700.00 credited to A/c X1234 from Amit Roy ON 01-12-26 IMPS 629717080596" to "Amit Roy",
            "Rs.800.00 credited to A/c X1234 by Suman Paul BY NEFT Ref 629717080596" to "Suman Paul",
            "Rs.850.00 credited to A/c X1234 by Kiran Das FROM SBI UTR 629717080596" to "Kiran Das",
            "Rs.950.00 credited to A/c X1234 by Neha Gupta Ref 629717080596" to "Neha Gupta",
            "Rs.990.00 credited to A/c X1234 by Ravi Kumar UTR 629717080596" to "Ravi Kumar",
            "Rs.450.00 credited to A/c X1234 by Deepa Joshi imps 629717080596" to "Deepa Joshi",
            "Rs.460.00 credited to A/c X1234 by Vivek Singh neft 629717080596" to "Vivek Singh"
        )

        for ((sms, expectedSender) in smsCases) {
            val parsed = TransactionParser.parseCreditSms(sms, 1_796_072_400_000L)
            assertNotNull("Expected SMS to parse: $sms", parsed)
            assertEquals("Unexpected sender for: $sms", expectedSender, parsed!!.senderName)
        }
    }

    @Test
    fun `mergePaytmWithSms cleans trailing stop words from sender`() {
        val paytmTx = TransactionData(
            sourceApp = "Paytm for Business",
            amount = 900.0,
            senderName = "NABAJIT SARMA thru",
            upiRefNumber = null,
            transactionDateIso = "2026-12-02T15:00:00Z",
            title = "Payment Received",
            rawMessage = "Received Rs. 900.00 from NABAJIT SARMA thru"
        )
        val smsDetails = SmsUtrMatcher.SmsMatchDetails(
            utr = "629717080596",
            senderName = "NABAJIT SARMA thru"
        )

        val merged = SmsUtrMatcher.mergePaytmWithSms(paytmTx, smsDetails)
        assertEquals("NABAJIT SARMA", merged.senderName)
        assertEquals("629717080596", merged.upiRefNumber)
        assertTrue(SmsUtrMatcher.areSendersCompatible("NABAJIT SARMA thru", "NABAJIT SARMA"))
    }

    @Test
    fun `chooseCleanerSenderName prefers fuller real name over generic or vpa`() {
        assertEquals("Ananya Sen", SmsUtrMatcher.chooseCleanerSenderName("Unknown", "Ananya Sen"))
        assertEquals("Ananya Sen", SmsUtrMatcher.chooseCleanerSenderName("Paytm User", "Ananya Sen"))
        assertEquals("Ananya Sen", SmsUtrMatcher.chooseCleanerSenderName("Ananya S", "Ananya Sen"))
        assertEquals("Ananya Sen", SmsUtrMatcher.chooseCleanerSenderName("ananya@okaxis", "Ananya Sen"))
        assertTrue(SmsUtrMatcher.areSendersCompatible("Ananya S", "Ananya Sen"))
        assertTrue(SmsUtrMatcher.areSendersCompatible("Paytm User", "SUBASH DAS"))
        assertFalse(SmsUtrMatcher.areSendersCompatible("Ananya Sen", "Rohan Verma"))
    }

    @Test
    fun `parses multi-upi app incoming notifications and rejects outgoing payments`() {
        val phonePeBiz = TransactionParser.parse(
            packageName = TransactionParser.PKG_PHONEPE_BUSINESS,
            title = "Payment Received",
            text = "Payment of ₹500.00 received from Rahul Sharma",
            postTimeMillis = 1_796_072_400_000L
        )
        assertNotNull(phonePeBiz)
        assertEquals("PhonePe Business", phonePeBiz!!.sourceApp)
        assertEquals(500.0, phonePeBiz.amount!!, 0.001)
        assertEquals("Rahul Sharma", phonePeBiz.senderName)

        val gpay = TransactionParser.parse(
            packageName = TransactionParser.PKG_GPAY,
            title = "Google Pay",
            text = "Ananya Sen paid you ₹1,850.00",
            postTimeMillis = 1_796_072_400_000L
        )
        assertNotNull(gpay)
        assertEquals("Google Pay", gpay!!.sourceApp)
        assertEquals(1850.0, gpay.amount!!, 0.001)
        assertEquals("Ananya Sen", gpay.senderName)

        val gpayBiz = TransactionParser.parse(
            packageName = TransactionParser.PKG_GPAY_BUSINESS,
            title = "Payment received",
            text = "Received ₹450.00 from Priya Nair",
            postTimeMillis = 1_796_072_400_000L
        )
        assertNotNull(gpayBiz)
        assertEquals("Google Pay for Business", gpayBiz!!.sourceApp)
        assertEquals(450.0, gpayBiz.amount!!, 0.001)
        assertEquals("Priya Nair", gpayBiz.senderName)

        val bharatPe = TransactionParser.parse(
            packageName = TransactionParser.PKG_BHARATPE,
            title = "BharatPe Payment",
            text = "Received ₹200 from Amit Kumar via BharatPe",
            postTimeMillis = 1_796_072_400_000L
        )
        assertNotNull(bharatPe)
        assertEquals("BharatPe", bharatPe!!.sourceApp)
        assertEquals(200.0, bharatPe.amount!!, 0.001)
        assertEquals("Amit Kumar", bharatPe.senderName)

        val bhim = TransactionParser.parse(
            packageName = TransactionParser.PKG_BHIM,
            title = "BHIM",
            text = "Received Rs. 1000.00 from Ravi Kumar | UPI Ref No: 412345678901",
            postTimeMillis = 1_796_072_400_000L
        )
        assertNotNull(bhim)
        assertEquals("BHIM", bhim!!.sourceApp)
        assertEquals(1000.0, bhim.amount!!, 0.001)
        assertEquals("412345678901", bhim.upiRefNumber)

        // Outgoing payments must be ignored
        assertNull(
            TransactionParser.parse(
                packageName = TransactionParser.PKG_GPAY,
                title = "Payment Sent",
                text = "You paid ₹500 to Zomato",
                postTimeMillis = 1_796_072_400_000L
            )
        )
        assertNull(
            TransactionParser.parse(
                packageName = TransactionParser.PKG_PHONEPE,
                title = "Money Sent",
                text = "Paid ₹500 to Swiggy",
                postTimeMillis = 1_796_072_400_000L
            )
        )
        assertNull(
            TransactionParser.parse(
                packageName = TransactionParser.PKG_PAYTM,
                title = "Payment",
                text = "Paid to Zomato ₹250.00",
                postTimeMillis = 1_796_072_400_000L
            )
        )
    }

    @Test
    fun `sms anti-spoof allows dlt bank headers and rejects personal numbers`() {
        assertTrue(SmsUtrMatcher.isAllowedSmsSender("AD-HDFCBK"))
        assertTrue(SmsUtrMatcher.isAllowedSmsSender("VK-SBIUPI"))
        assertTrue(SmsUtrMatcher.isAllowedSmsSender("AX-AXISBK-S"))
        assertTrue(SmsUtrMatcher.isAllowedSmsSender("HDFCBK"))

        assertFalse(SmsUtrMatcher.isAllowedSmsSender("+919876543210"))
        assertFalse(SmsUtrMatcher.isAllowedSmsSender("9876543210"))
        assertFalse(SmsUtrMatcher.isAllowedSmsSender("09876543210"))
        assertFalse(SmsUtrMatcher.isAllowedSmsSender(""))
        assertFalse(SmsUtrMatcher.isAllowedSmsSender(null))
    }

    @Test
    fun `config qr parser supports json deep link and bare https url`() {
        val jsonCfg = ConfigQrParser.parse(
            """{"url":"https://shop.example.com/api/webhooks/paytm","secret":"sec_123","heartbeat_url":"https://shop.example.com/api/webhooks/health"}"""
        )
        assertNotNull(jsonCfg)
        assertEquals("https://shop.example.com/api/webhooks/paytm", jsonCfg!!.url)
        assertEquals("sec_123", jsonCfg.secret)
        assertEquals("https://shop.example.com/api/webhooks/health", jsonCfg.heartbeatUrl)

        val altJsonCfg = ConfigQrParser.parse(
            """{"webhook_url":"https://api.example.com/hook","webhook_secret":"top-secret"}"""
        )
        assertNotNull(altJsonCfg)
        assertEquals("https://api.example.com/hook", altJsonCfg!!.url)
        assertEquals("top-secret", altJsonCfg.secret)

        val uriCfg = ConfigQrParser.parse(
            "payhook://config?url=https%3A%2F%2Fpay.example.com%2Fhook&secret=abc%2B123&heartbeat_url=https%3A%2F%2Fpay.example.com%2Fhealth"
        )
        assertNotNull(uriCfg)
        assertEquals("https://pay.example.com/hook", uriCfg!!.url)
        assertEquals("abc+123", uriCfg.secret)
        assertEquals("https://pay.example.com/health", uriCfg.heartbeatUrl)

        val bareCfg = ConfigQrParser.parse("https://example.com/api/webhooks/paytm")
        assertNotNull(bareCfg)
        assertEquals("https://example.com/api/webhooks/paytm", bareCfg!!.url)
        assertNull(bareCfg.secret)

        assertNull(ConfigQrParser.parse("http://insecure.example.com/webhook"))
        assertNull(ConfigQrParser.parse("""{"url":"http://insecure.example.com"}"""))
        assertNull(ConfigQrParser.parse("not a config"))
        assertNull(ConfigQrParser.parse(null))
    }

    @Test
    fun `transaction data preserves receiving device metadata`() {
        val tx = TransactionData(
            sourceApp = "Paytm for Business",
            amount = 850.0,
            senderName = "Ananya Sharma",
            upiRefNumber = "434219881044",
            transactionDateIso = "2026-12-10T10:42:00Z",
            title = "Payment Received",
            rawMessage = "Received Rs. 850.00",
            deviceName = "Counter Tab 1",
            deviceId = "DEV-COUNTER1"
        )
        assertEquals("Counter Tab 1", tx.deviceName)
        assertEquals("DEV-COUNTER1", tx.deviceId)
    }

    @Test
    fun `transaction filter supports unified device modes and search queries`() {
        val records = listOf(
            TransactionRecord(
                id = 1,
                sourceApp = "Paytm for Business",
                amount = 1850.0,
                senderName = "Ananya Sen",
                upiRefNumber = "412345678901",
                status = TransactionQueueDb.STATUS_SENT,
                createdAt = 1_700_000_000_000L,
                payloadJson = "{}",
                matchedOrder = "AUR-1042",
                deviceName = "Owner Pixel 8",
                deviceId = "DEV-OWNER"
            ),
            TransactionRecord(
                id = 2,
                sourceApp = TransactionParser.SOURCE_SMS,
                amount = 900.0,
                senderName = "SUBASH DAS",
                upiRefNumber = "629717080596",
                status = TransactionQueueDb.STATUS_PENDING,
                createdAt = 1_700_000_010_000L,
                payloadJson = "{}",
                deviceName = "Counter Tab 1",
                deviceId = "DEV-COUNTER"
            ),
            TransactionRecord(
                id = 3,
                sourceApp = "Google Pay",
                amount = 450.0,
                senderName = "Priya Nair",
                upiRefNumber = null,
                status = TransactionQueueDb.STATUS_FAILED,
                createdAt = 1_700_000_020_000L,
                payloadJson = "{}",
                deviceName = "Owner Pixel 8",
                deviceId = "DEV-OWNER"
            )
        )

        assertEquals(3, TransactionFilter.apply(records, TransactionFilterMode.ALL, "").size)
        assertEquals(
            listOf(1L, 3L),
            TransactionFilter.apply(records, TransactionFilterMode.THIS_DEVICE, "", "DEV-OWNER").map { it.id }
        )
        assertEquals(listOf(1L), TransactionFilter.apply(records, TransactionFilterMode.SENT, "").map { it.id })
        assertEquals(listOf(1L), TransactionFilter.apply(records, TransactionFilterMode.MATCHED, "").map { it.id })
        assertEquals(listOf(2L), TransactionFilter.apply(records, TransactionFilterMode.PENDING, "").map { it.id })
        assertEquals(listOf(3L), TransactionFilter.apply(records, TransactionFilterMode.FAILED, "").map { it.id })

        assertEquals(listOf(1L), TransactionFilter.apply(records, TransactionFilterMode.ALL, "AUR-1042").map { it.id })
        assertEquals(listOf(2L), TransactionFilter.apply(records, TransactionFilterMode.ALL, "629717080596").map { it.id })
        assertEquals(listOf(2L), TransactionFilter.apply(records, TransactionFilterMode.ALL, "Counter Tab").map { it.id })
        assertEquals(listOf(3L), TransactionFilter.apply(records, TransactionFilterMode.ALL, "450").map { it.id })
        assertEquals(listOf(1L), TransactionFilter.apply(records, TransactionFilterMode.ALL, "ananya").map { it.id })
    }

    @Test
    fun `transaction log exporter formats csv json and neutralizes formula injection`() {
        val records = listOf(
            TransactionRecord(
                id = 7,
                sourceApp = "Paytm for Business",
                amount = 1850.0,
                senderName = "=CMD|'/C calc'!A0",
                upiRefNumber = "412345678901",
                status = TransactionQueueDb.STATUS_SENT,
                createdAt = 1_700_000_000_000L,
                payloadJson = "{}",
                matchedOrder = "AUR-1042",
                retryCount = 1,
                lastError = "Timeout, retried \"once\"",
                deviceName = "Owner Pixel 8",
                deviceId = "DEV-OWNER"
            )
        )

        val csv = TransactionLogExporter.toCsv(records)
        assertTrue(csv.startsWith("id,created_at_iso,source_app,amount,currency,sender_name,upi_ref_number,status,matched_order,retry_count,last_error,device_name"))
        assertTrue(csv.contains("'=CMD|'/C calc'!A0"))
        assertTrue(csv.contains("\"Timeout, retried \"\"once\"\"\""))
        assertTrue(csv.contains("1850.00"))
        assertTrue(csv.contains("Owner Pixel 8"))

        val json = TransactionLogExporter.toJsonArrayString(records)
        assertTrue(json.startsWith("["))
        assertTrue(json.endsWith("]"))
        assertTrue(json.contains("\"id\":7"))
        assertTrue(json.contains("\"upi_ref_number\":\"412345678901\""))
        assertTrue(json.contains("\"matched_order\":\"AUR-1042\""))
        assertTrue(json.contains("\"last_error\":\"Timeout, retried \\\"once\\\"\""))
        assertTrue(json.contains("\"device_name\":\"Owner Pixel 8\""))
    }

    @Test
    fun `ecosystem capabilities isolate owner, relay, viewer, and unpaired roles`() {
        val owner = SharedTransactionsSync.resolveCapabilities(
            isOwnerSignedIn = true,
            pairedRole = "",
            pairedOwnerUid = ""
        )
        assertTrue(owner.canListen)
        assertTrue(owner.canConfigureWebhooks)
        assertTrue(owner.canPublishToEcosystem)
        assertTrue(owner.canViewEcosystem)
        assertTrue(owner.canManageDevices)

        val relay = SharedTransactionsSync.resolveCapabilities(
            isOwnerSignedIn = false,
            pairedRole = "RELAY",
            pairedOwnerUid = "owner_uid_1"
        )
        assertTrue(relay.canListen)
        assertFalse(relay.canConfigureWebhooks)
        assertTrue(relay.canPublishToEcosystem)
        assertTrue(relay.canViewEcosystem)
        assertFalse(relay.canManageDevices)

        val viewer = SharedTransactionsSync.resolveCapabilities(
            isOwnerSignedIn = false,
            pairedRole = "VIEWER",
            pairedOwnerUid = "owner_uid_1"
        )
        assertFalse(viewer.canListen)
        assertFalse(viewer.canConfigureWebhooks)
        assertFalse(viewer.canPublishToEcosystem)
        assertTrue(viewer.canViewEcosystem)
        assertFalse(viewer.canManageDevices)

        val unpaired = SharedTransactionsSync.resolveCapabilities(
            isOwnerSignedIn = false,
            pairedRole = "",
            pairedOwnerUid = ""
        )
        assertTrue(unpaired.canListen)
        assertTrue(unpaired.canConfigureWebhooks)
        assertFalse(unpaired.canPublishToEcosystem)
        assertFalse(unpaired.canViewEcosystem)
        assertFalse(unpaired.canManageDevices)
    }

    @Test
    fun `app lock enforces cold start and 1 minute background grace period`() {
        // Lock disabled -> never locks
        assertFalse(
            MainActivity.shouldRelockAfterBackground(
                lockEnabled = false,
                isUnlockedThisSession = false,
                lastBackgroundedElapsedMs = 0L,
                nowElapsedMs = 100_000L
            )
        )

        // Cold start (lock enabled, not unlocked yet) -> locks immediately
        assertTrue(
            MainActivity.shouldRelockAfterBackground(
                lockEnabled = true,
                isUnlockedThisSession = false,
                lastBackgroundedElapsedMs = 0L,
                nowElapsedMs = 10_000L
            )
        )

        // Returned within < 60s -> stays unlocked
        assertFalse(
            MainActivity.shouldRelockAfterBackground(
                lockEnabled = true,
                isUnlockedThisSession = true,
                lastBackgroundedElapsedMs = 100_000L,
                nowElapsedMs = 159_999L
            )
        )

        // Returned at >= 60s -> relocks
        assertTrue(
            MainActivity.shouldRelockAfterBackground(
                lockEnabled = true,
                isUnlockedThisSession = true,
                lastBackgroundedElapsedMs = 100_000L,
                nowElapsedMs = 160_000L
            )
        )

        // Unlocked and never backgrounded -> stays unlocked
        assertFalse(
            MainActivity.shouldRelockAfterBackground(
                lockEnabled = true,
                isUnlockedThisSession = true,
                lastBackgroundedElapsedMs = 0L,
                nowElapsedMs = 500_000L
            )
        )
    }

    @Test
    fun `app update manager validates apk url, sha256, version comparison, and mandatory threshold`() {
        val validSha = "a".repeat(64)
        val validUrl = "https://github.com/codily/payhook/releases/download/v1.2.000/payhook-v1.2.000.apk"

        assertTrue(AppUpdateManager.isValidApkUrl(validUrl))
        assertFalse(AppUpdateManager.isValidApkUrl("http://github.com/codily/payhook/app.apk"))
        assertFalse(AppUpdateManager.isValidApkUrl("https://user:pass@github.com/app.apk"))
        assertFalse(AppUpdateManager.isValidApkUrl("not-a-url"))

        assertTrue(AppUpdateManager.isValidSha256(validSha))
        assertTrue(AppUpdateManager.isValidSha256("0123456789abcdef".repeat(4)))
        assertFalse(AppUpdateManager.isValidSha256("abc"))
        assertFalse(AppUpdateManager.isValidSha256("z".repeat(64)))

        val newer = AppUpdateInfo(
            latestVersionCode = 2L,
            latestVersionName = "1.2.000",
            minSupportedVersionCode = 1L,
            apkUrl = validUrl,
            sha256 = validSha,
            releaseNotes = "New release"
        )
        assertTrue(AppUpdateManager.isUpdateAvailable(installedVersionCode = 1L, remote = newer))
        assertFalse(AppUpdateManager.isUpdateAvailable(installedVersionCode = 2L, remote = newer))
        assertFalse(AppUpdateManager.isUpdateAvailable(installedVersionCode = 3L, remote = newer))
        assertFalse(AppUpdateManager.isMandatoryUpdate(installedVersionCode = 1L, remote = newer))

        val forced = newer.copy(minSupportedVersionCode = 2L)
        assertTrue(AppUpdateManager.isMandatoryUpdate(installedVersionCode = 1L, remote = forced))
        assertFalse(AppUpdateManager.isMandatoryUpdate(installedVersionCode = 2L, remote = forced))

        val badHash = newer.copy(sha256 = "invalid")
        assertFalse(AppUpdateManager.isUpdateAvailable(installedVersionCode = 1L, remote = badHash))
    }
}
