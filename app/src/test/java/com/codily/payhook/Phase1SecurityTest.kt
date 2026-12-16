package com.codily.payhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase1SecurityTest {

    @Test
    fun `security redactor masks urls, credentials, and pairing tokens`() {
        val raw = "Failed calling https://user:pass@shop.example.com/hooks/paytm?token=secret123 with Bearer abc.def.ghi and whsec_live123 and PHK-ABCD-EFGH-JKLM"
        val redacted = SecurityRedactor.redactSensitiveData(raw)

        assertTrue(redacted.contains("https://shop.example.com/***"))
        assertFalse(redacted.contains("user:pass"))
        assertFalse(redacted.contains("secret123"))
        assertFalse(redacted.contains("abc.def.ghi"))
        assertFalse(redacted.contains("whsec_live123"))
        assertFalse(redacted.contains("ABCD-EFGH-JKLM"))
        assertTrue(redacted.contains("PHK-***"))
        assertTrue(redacted.contains("Bearer [REDACTED]"))
        assertTrue(redacted.contains("[REDACTED_SECRET]"))
    }

    @Test
    fun `pairing token formatting and qr uri round-trip preserve 130-bit token`() {
        val raw = "PHK-ABCDEFGHJKLMNPQRSTUVWXYZ23"
        val formatted = Formatters.formatPairingTokenForDisplay(raw)
        assertEquals("PHK-ABCD-EFGH-JKLM-NPQR-STUV-WXYZ-23", formatted)

        val uri = PairingQrHelper.buildPairingUri(formatted)
        assertEquals("payhook://pair?token=$raw", uri)
        assertEquals(raw, PairingQrHelper.parsePairingCode(uri))
    }
}
