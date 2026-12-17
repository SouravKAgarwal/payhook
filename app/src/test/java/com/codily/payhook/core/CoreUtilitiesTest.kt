package com.codily.payhook.core

import com.codily.payhook.core.common.BoundedTtlCache
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.core.sharing.TransactionLogExporter
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.pairing.PairingTokenCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class CoreUtilitiesTest {

    @Before
    fun setUp() {
        PayHookDiagnosticsLogger.clear()
    }

    @Test
    fun `bounded ttl cache deduplicates within window and evicts expired and oldest entries`() {
        var clock = 1_000L
        val cache = BoundedTtlCache<String>(
            maxEntries = 3,
            ttlMillis = 500L,
            nowProvider = { clock },
        )

        assertTrue(cache.putIfAbsentOrExpired("k1"))
        assertFalse(cache.putIfAbsentOrExpired("k1"))

        clock = 1_600L
        assertTrue(cache.putIfAbsentOrExpired("k1"))

        clock = 2_000L
        assertTrue(cache.putIfAbsentOrExpired("k2"))
        clock = 2_100L
        assertTrue(cache.putIfAbsentOrExpired("k3"))
        clock = 2_200L
        assertTrue(cache.putIfAbsentOrExpired("k4"))

        // Oldest keys were pruned when reaching capacity while fresh key stays active.
        assertFalse(cache.putIfAbsentOrExpired("k4"))
        assertTrue(cache.putIfAbsentOrExpired("k1"))
    }

    @Test
    fun `formatters handle minor units dates and pairing tokens consistently`() {
        assertEquals("1,250.50", Formatters.formatAmount(1250.5))
        assertEquals("99.05", Formatters.formatAmountMinor(9905L))
        assertEquals("15 Nov 2026", Formatters.formatDateHeader(LocalDate.of(2026, 11, 15)))
        val refToday = LocalDate.of(2026, 12, 17)
        assertEquals("Today", Formatters.formatRelativeDate(refToday, refToday))
        assertEquals("Yesterday", Formatters.formatRelativeDate(refToday.minusDays(1), refToday))
        assertEquals("15 Nov 2026", Formatters.formatRelativeDate(LocalDate.of(2026, 11, 15), refToday))

        val utc = ZoneId.of("UTC")
        assertEquals(LocalDate.of(2026, 11, 15), Formatters.toLocalDate(1794744000_000L, utc))
        assertEquals(
            "Today",
            Formatters.formatRelativeDate(1794744000_000L, zone = utc, today = LocalDate.of(2026, 11, 15)),
        )

        val token = PairingTokenCodec.generatePairingToken()
        assertNotNull(Formatters.normalizePairingToken(token.lowercase().replace("-", " ")))
        assertNull(Formatters.normalizePairingToken("PHK-SHORT"))
        assertNull(Formatters.normalizePairingToken("https://evil.example/pair?token=$token"))

        val formatted = Formatters.formatPairingTokenForDisplay(token)
        assertTrue(formatted.startsWith("PHK-"))
        assertTrue(formatted.count { it == '-' } >= 6)
    }

    @Test
    fun `security redactor sanitizes urls secrets bearer tokens and pairing codes`() {
        val raw = "Failed GET https://user:pw@hook.example.com/v1/notify?token=abc Bearer secret-jwt " +
            "whsec_topsecret123 code=PHK-ABCD1234EFGH5678IJKL90MNOP"
        val redacted = SecurityRedactor.redactSensitiveData(raw, maxLength = 240)

        assertFalse(redacted.contains("user:pw"))
        assertFalse(redacted.contains("secret-jwt"))
        assertFalse(redacted.contains("whsec_topsecret123"))
        assertFalse(redacted.contains("ABCD1234"))
        assertTrue(redacted.contains("https://hook.example.com/***"))
        assertTrue(redacted.contains("Bearer [REDACTED]"))
        assertTrue(redacted.contains("[REDACTED_SECRET]"))
        assertTrue(redacted.contains("PHK-***"))

        val throwableMsg = SecurityRedactor.sanitizeThrowableMessage(
            IllegalStateException("Error hitting https://api.test.io/private/path"),
        )
        assertFalse(throwableMsg.contains("/private/path"))
    }

    @Test
    fun `diagnostics logger bounds events redacts messages and tracks category timestamps`() {
        repeat(95) { index ->
            PayHookDiagnosticsLogger.log(
                severity = DiagnosticSeverity.INFO,
                category = "CAPTURE",
                message = "Captured #$index whsec_secret$index",
                correlationId = "tx-$index",
                timestampMillis = 10_000L + index,
            )
        }

        val events = PayHookDiagnosticsLogger.getRecentEvents()
        assertEquals(80, events.size)
        assertTrue(events.first().message.contains("[REDACTED_SECRET]"))
        assertFalse(events.first().message.contains("whsec_secret"))
        assertEquals(10_094L, PayHookDiagnosticsLogger.lastCaptureAtMillis)

        PayHookDiagnosticsLogger.log(
            severity = DiagnosticSeverity.INFO,
            category = "SYNC",
            message = "Synced 1 tx",
            timestampMillis = 55_000L,
        )
        assertEquals(55_000L, PayHookDiagnosticsLogger.lastSyncAtMillis)
    }

    @Test
    fun `transaction log exporter neutralizes csv formulas and escapes json`() {
        val records = listOf(
            TransactionRecord(
                id = "tx_1",
                amountMinor = 25075L,
                senderName = "=CMD|'/C calc'!A0",
                sourceApp = "Paytm",
                utr = " \t+SUM(A1:A2)",
                upiReference = null,
                transactionTimestamp = 1_765_000_000_000L,
                captureStatus = TransactionStatus.CAPTURE_CAPTURED,
                syncStatus = TransactionStatus.SYNC_SYNCED,
                deviceName = "Counter \"A\"\nLine2",
            ),
        )

        val csv = TransactionLogExporter.toCsv(records)
        assertTrue(csv.contains("'=CMD|'/C calc'!A0"))
        assertTrue(csv.contains("' \t+SUM(A1:A2)"))
        assertTrue(csv.contains("\"Counter \"\"A\"\"\nLine2\""))

        val json = TransactionLogExporter.toJsonArrayString(records)
        assertTrue(json.contains("\"amount\":250.75"))
        assertTrue(json.contains("\\\"A\\\"\\nLine2"))
    }
}
