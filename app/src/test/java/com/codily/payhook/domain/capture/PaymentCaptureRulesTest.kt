package com.codily.payhook.domain.capture

import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PaymentCaptureRulesTest {
    @Test
    fun mergerSeparatesAccountsOnSamePhoneAndExcludesEmailFromSearch() {
        val local = TransactionRecord(
            id = "local_1", amountMinor = 12_000L, senderName = "Customer", sourceApp = "SMS",
            transactionTimestamp = 1_000L, deviceId = "dev-1", deviceName = "Counter 1",
            capturedByUid = "team1", capturedByEmail = "xyz@example.test",
        )
        val otherShared = SharedTransactionItem(
            key = "shared_other", amount = 120.0, senderName = "Customer", sourceApp = "SMS",
            upiRefNumber = null, status = "SYNCED", createdAt = 1_500L, deviceId = "dev-1",
            deviceName = "Counter 1", capturedByUid = "team2", capturedByEmail = "abc@example.test",
        )
        val rows = TransactionMerger.merge(listOf(local), listOf(otherShared), "dev-1")
        assertEquals(2, rows.size)
        assertEquals(2, TransactionMerger.filter(rows, false, "", "dev-1", deviceIdFilter = "dev-1").size)
        assertTrue(TransactionMerger.filter(rows, false, "ABC@", "dev-1").isEmpty())
    }


    @Test
    fun `parser handles major indian upi notification formats and rejects debits or promos`() {
        val paytm = TransactionParser.parse(
            packageName = TransactionParser.PKG_PAYTM,
            title = "Payment Received",
            text = "Received ₹1,250.50 from Rahul Sharma. UTR: 412345678901",
            postTimeMillis = 1_765_000_000_000L,
        )
        assertNotNull(paytm)
        assertEquals("Paytm", paytm?.sourceApp)
        assertEquals(125_050L, paytm?.resolvedAmountMinor())
        assertEquals("Rahul Sharma", paytm?.senderName)
        assertEquals("412345678901", paytm?.upiRefNumber)

        val gpay = TransactionParser.parse(
            packageName = TransactionParser.PKG_GPAY_BUSINESS,
            title = "Ananya Verma paid ₹499",
            text = "UPI Ref No 987654321012",
            postTimeMillis = 1_765_000_005_000L,
        )
        assertNotNull(gpay)
        assertEquals("Google Pay for Business", gpay?.sourceApp)
        assertEquals(49_900L, gpay?.resolvedAmountMinor())
        assertEquals("Ananya Verma", gpay?.senderName)
        assertEquals("987654321012", gpay?.upiRefNumber)

        val debit = TransactionParser.parse(
            packageName = TransactionParser.PKG_PHONEPE,
            title = "Debited ₹500",
            text = "You paid ₹500.00 to Coffee Shop. UTR: 123456789012",
            postTimeMillis = 1_765_000_010_000L,
        )
        assertNull(debit)

        val outgoingAtMerchant = TransactionParser.parse(
            packageName = TransactionParser.PKG_GPAY,
            title = "Google Pay",
            text = "Paid ₹500.00 at Starbucks",
            postTimeMillis = 1_765_000_011_000L,
        )
        assertNull(outgoingAtMerchant)

        val failedPayment = TransactionParser.parse(
            packageName = TransactionParser.PKG_PAYTM,
            title = "Payment failed",
            text = "Payment of ₹500 from Rahul failed",
            postTimeMillis = 1_765_000_012_000L,
        )
        assertNull(failedPayment)

        val pendingPayment = TransactionParser.parse(
            packageName = TransactionParser.PKG_PHONEPE,
            title = "Payment pending",
            text = "Pending ₹500 from Rahul",
            postTimeMillis = 1_765_000_013_000L,
        )
        assertNull(pendingPayment)

        val promo = TransactionParser.parse(
            packageName = TransactionParser.PKG_PAYTM,
            title = "Win ₹1000 cashback!",
            text = "You received scratch reward offer on prepaid recharge",
            postTimeMillis = 1_765_000_015_000L,
        )
        assertNull(promo)
    }

    @Test
    fun `parser extracts bank credit sms and ignores debit sms`() {
        val creditSms = TransactionParser.parseCreditSms(
            body = "Rs. 750.00 credited to A/c X1234 via UPI from Kiran Patel on 15-11-26. Ref No 555666777888",
            timestampMillis = 1_765_000_100_000L,
        )
        assertNotNull(creditSms)
        assertEquals(TransactionParser.SOURCE_SMS, creditSms?.sourceApp)
        assertEquals(75_000L, creditSms?.resolvedAmountMinor())
        assertEquals("555666777888", creditSms?.upiRefNumber)
        assertEquals("Kiran Patel", creditSms?.senderName)

        val debitSms = TransactionParser.parseCreditSms(
            body = "INR 500.00 debited from your account on 15-11-26. UTR: 999888777666",
            timestampMillis = 1_765_000_120_000L,
        )
        assertNull(debitSms)
    }

    @Test
    fun `sms matcher rules enforce dlt sender anti spoofing and choose cleanest sender`() {
        assertTrue(SmsMatcherRules.isAllowedSmsSender("AD-HDFCBK-S"))
        assertTrue(SmsMatcherRules.isAllowedSmsSender("VK-SBIUPI"))
        assertFalse(SmsMatcherRules.isAllowedSmsSender("+919876543210"))
        assertFalse(SmsMatcherRules.isAllowedSmsSender("9876543210"))

        assertEquals(
            "Priya Nair",
            SmsMatcherRules.chooseCleanerSenderName("priya@okicici", "Priya Nair"),
        )
        assertEquals(
            "Vikram Mehta",
            SmsMatcherRules.chooseCleanerSenderName("Paytm User", "Vikram Mehta"),
        )
        assertTrue(SmsMatcherRules.areSendersCompatible("Rahul", "RAHUL SHARMA"))
        assertFalse(SmsMatcherRules.areSendersCompatible("Amit Kumar", "Neha Gupta"))

        val notif = TransactionData(
            sourceApp = "Paytm",
            amount = 750.0,
            senderName = "Kiran",
            upiRefNumber = null,
            transactionDateIso = "2026-11-15T10:00:00Z",
            title = "Received ₹750",
            rawMessage = "Received ₹750 from Kiran",
            amountMinor = 75_000L,
            transactionTimestampMillis = 1_765_000_000_000L,
        )
        val matched = SmsMatcherRules.matchSmsCandidateDetails(
            txAmount = notif.amount,
            txSender = notif.senderName,
            smsBody = "INR 750.00 credited from Kiran Patel UPI Ref 111222333444",
        )
        assertNotNull(matched)
        val merged = SmsMatcherRules.mergeNotificationWithSms(notif, matched!!)
        assertEquals("111222333444", merged.upiRefNumber)
        assertEquals("Kiran Patel", merged.senderName)
    }

    @Test
    fun `transaction merger deduplicates local and shared records and applies filters`() {
        val local = listOf(
            TransactionRecord(
                id = "tx_1",
                amountMinor = 50_000L,
                senderName = "Suresh Kumar",
                sourceApp = "Paytm",
                utr = "123456789012",
                transactionTimestamp = 2_000L,
                captureStatus = TransactionStatus.CAPTURE_ENRICHED,
                syncStatus = TransactionStatus.SYNC_SYNCED,
                deviceName = "Main Phone",
                deviceId = "dev-1",
                firebaseKey = "tx_2000_dev-1_tx_1",
            ),
        )
        val shared = listOf(
            SharedTransactionItem(
                key = "tx_2000_dev-1_tx_1",
                amount = 500.0,
                senderName = "Suresh Kumar",
                sourceApp = "Paytm",
                upiRefNumber = "123456789012",
                status = TransactionStatus.CAPTURE_ENRICHED,
                createdAt = 2_000L,
                deviceName = "Main Phone",
                deviceId = "dev-1",
            ),
            SharedTransactionItem(
                key = "tx_5000_dev-2_tx_2",
                amount = 900.0,
                senderName = "Meera Joshi",
                sourceApp = "PhonePe",
                upiRefNumber = "222333444555",
                status = TransactionStatus.CAPTURE_CAPTURED,
                createdAt = 5_000L,
                deviceName = "Counter 2",
                deviceId = "dev-2",
            ),
        )

        val merged = TransactionMerger.merge(local, shared, currentDeviceId = "dev-1")
        assertEquals(2, merged.size)
        assertEquals("shared_tx_5000_dev-2_tx_2", merged[0].stableId)
        assertEquals("local_tx_1", merged[1].stableId)

        val thisDeviceOnly = TransactionMerger.filter(
            items = merged,
            thisDeviceOnly = true,
            query = "",
            currentDeviceId = "dev-1",
        )
        assertEquals(1, thisDeviceOnly.size)

        val byDeviceName = TransactionMerger.filter(
            items = merged,
            thisDeviceOnly = false,
            query = "900",
            currentDeviceId = "dev-1",
            deviceNameFilter = "Counter 2",
            minTimestampMillis = 3_000L,
        )
        assertEquals(listOf("shared_tx_5000_dev-2_tx_2"), byDeviceName.map { it.stableId })

        val byRenamedDeviceId = TransactionMerger.filter(
            items = merged,
            thisDeviceOnly = false,
            query = "",
            currentDeviceId = "dev-1",
            deviceIdFilter = "dev-2",
            deviceNameFilter = "Billing Desk",
            deviceNamesById = mapOf("dev-2" to "Billing Desk"),
        )
        assertEquals(listOf("shared_tx_5000_dev-2_tx_2"), byRenamedDeviceId.map { it.stableId })

        val utrLessLocal = TransactionRecord(
            id = "tx_local_no_utr",
            amountMinor = 32_500L,
            senderName = "Ankit",
            sourceApp = "Paytm",
            utr = null,
            transactionTimestamp = 10_000L,
            deviceName = "Main Phone",
            deviceId = "dev-1",
        )
        val sameDeviceSharedDuplicate = SharedTransactionItem(
            key = "remote_key_diff_id",
            amount = 325.0,
            senderName = "Ankit Verma",
            sourceApp = "Paytm",
            upiRefNumber = "777888111222",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 12_000L,
            deviceName = "Main Phone",
            deviceId = "dev-1",
        )
        val otherDeviceSameAmount = sameDeviceSharedDuplicate.copy(
            key = "remote_other_dev",
            upiRefNumber = "777888111333",
            deviceId = "dev-2",
            deviceName = "Counter 2",
        )
        val fingerprintMerged = TransactionMerger.merge(
            localRecords = listOf(utrLessLocal),
            sharedItems = listOf(sameDeviceSharedDuplicate, otherDeviceSameAmount),
            currentDeviceId = "dev-1",
        )
        assertEquals(listOf("shared_remote_other_dev", "local_tx_local_no_utr"), fingerprintMerged.map { it.stableId })
    }
}
