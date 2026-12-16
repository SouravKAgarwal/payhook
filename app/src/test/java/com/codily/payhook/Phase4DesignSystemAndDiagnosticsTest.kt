package com.codily.payhook

import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4DesignSystemAndDiagnosticsTest {

    @Test
    fun `themeHelper normalizes modes safely with system fallback`() {
        assertEquals(ThemeHelper.MODE_LIGHT, ThemeHelper.normalizeMode("LIGHT"))
        assertEquals(ThemeHelper.MODE_DARK, ThemeHelper.normalizeMode(" dark "))
        assertEquals(ThemeHelper.MODE_SYSTEM, ThemeHelper.normalizeMode("system"))
        assertEquals(ThemeHelper.MODE_SYSTEM, ThemeHelper.normalizeMode(null))
        assertEquals(ThemeHelper.MODE_SYSTEM, ThemeHelper.normalizeMode("unknown"))
    }

    @Test
    fun `diagnosticsLogger sanitizes secrets, enforces ring buffer limit, and tracks timestamps`() {
        PayHookDiagnosticsLogger.clear()

        PayHookDiagnosticsLogger.log(
            severity = DiagnosticSeverity.INFO,
            category = "CAPTURE",
            message = "Captured alert for https://secret.example.com/hook?token=abc Bearer super_secret_token",
            correlationId = "tx_10",
            timestampMillis = 1_700_000_001_000L,
        )
        PayHookDiagnosticsLogger.log(
            severity = DiagnosticSeverity.INFO,
            category = "DELIVERY",
            message = "Delivered webhook whsec_live_1234567890",
            correlationId = "tx_10",
            timestampMillis = 1_700_000_002_000L,
        )

        val recent = PayHookDiagnosticsLogger.getRecentEvents()
        assertEquals(2, recent.size)
        assertFalse(recent[1].message.contains("token=abc"))
        assertFalse(recent[1].message.contains("super_secret_token"))
        assertFalse(recent[0].message.contains("whsec_live_1234567890"))
        assertNotNull(PayHookDiagnosticsLogger.lastCaptureAtMillis)
        assertNotNull(PayHookDiagnosticsLogger.lastDeliveryAtMillis)

        repeat(100) { i ->
            PayHookDiagnosticsLogger.log(
                severity = DiagnosticSeverity.DEBUG,
                category = "SYSTEM",
                message = "Event $i",
                timestampMillis = 1_700_000_100_000L + i,
            )
        }
        assertTrue(PayHookDiagnosticsLogger.getRecentEvents().size <= 80)
        PayHookDiagnosticsLogger.clear()
        assertEquals(0, PayHookDiagnosticsLogger.getRecentEvents().size)
    }

    @Test
    fun `transactionMerger filter supports capture and sync status filters and source search`() {
        val synced = DisplayTransaction(
            stableId = "loc_1",
            amount = 500.0,
            senderName = "Ananya Sen",
            sourceApp = "Paytm for Business",
            upiRefNumber = "412345678901",
            status = TransactionQueueDb.CAPTURE_ENRICHED,
            createdAt = 1_700_000_010_000L,
            deviceName = "Owner Phone",
            deviceId = "DEV-OWNER",
            isLocal = true,
            amountMinor = 500_00L,
            captureStatus = TransactionQueueDb.CAPTURE_ENRICHED,
            syncStatus = TransactionQueueDb.SYNC_SYNCED,
        )
        val pending = synced.copy(
            stableId = "loc_2",
            sourceApp = "PhonePe Business",
            status = TransactionQueueDb.CAPTURE_CAPTURED,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_PENDING,
        )
        val unmatched = synced.copy(
            stableId = "loc_3",
            sourceApp = "SMS",
            status = TransactionQueueDb.CAPTURE_UNMATCHED,
            captureStatus = TransactionQueueDb.CAPTURE_UNMATCHED,
            syncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY,
        )

        val all = listOf(synced, pending, unmatched)
        assertEquals(listOf("loc_1"), TransactionMerger.filter(all, false, "", "DEV-OWNER", TransactionQueueDb.SYNC_SYNCED).map { it.stableId })
        assertEquals(listOf("loc_2"), TransactionMerger.filter(all, false, "", "DEV-OWNER", TransactionQueueDb.SYNC_PENDING).map { it.stableId })
        assertEquals(listOf("loc_3"), TransactionMerger.filter(all, false, "", "DEV-OWNER", TransactionQueueDb.CAPTURE_UNMATCHED).map { it.stableId })
        assertEquals(listOf("loc_2"), TransactionMerger.filter(all, false, "phonepe", "DEV-OWNER").map { it.stableId })
    }
}
