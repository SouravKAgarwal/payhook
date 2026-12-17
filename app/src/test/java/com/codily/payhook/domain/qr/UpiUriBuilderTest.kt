package com.codily.payhook.domain.qr

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UpiUriBuilderTest {

    @Test
    fun `validateAndBuild rejects invalid inputs and enforces npci amount constraints`() {
        val badVpa = UpiUriBuilder.validateAndBuild("not-a-vpa", "Store", "100", null)
        assertFalse(badVpa.isValid)
        assertNotNull(badVpa.errors.upiIdError)

        val overLimit = UpiUriBuilder.validateAndBuild("store@okicici", "Store", "100000.01", null)
        assertFalse(overLimit.isValid)
        assertNotNull(overLimit.errors.amountError)

        val threeDecimals = UpiUriBuilder.validateAndBuild("store@okicici", "Store", "10.125", null)
        assertFalse(threeDecimals.isValid)
        assertNotNull(threeDecimals.errors.amountError)

        val valid = UpiUriBuilder.validateAndBuild("store@okicici", "My Store", "250.5", "Order 42")
        assertTrue(valid.isValid)
        assertEquals("250.50", valid.formattedAmount)
        assertEquals(25_050L, valid.request?.amountMinor)
        assertTrue(valid.uri.orEmpty().contains("am=250.50"))
        assertTrue(valid.uri.orEmpty().contains("mam=0.01"))
        assertTrue(valid.uri.orEmpty().contains("cu=INR"))

        val openAmount = UpiUriBuilder.validateAndBuild("store@okicici", "My Store", null, null)
        assertTrue(openAmount.isValid)
        assertFalse(openAmount.uri.orEmpty().contains("&am="))
        assertNull(UpiUriBuilder.parseUpiUri(openAmount.uri)?.formattedAmount)
        assertTrue(openAmount.uri.orEmpty().contains("mam=0.01"))
    }

    @Test
    fun `signed uploaded qr preserves extra params and strips signature only when modified`() {
        val signedQr = "upi://pay?pa=merchant@ybl&pn=Fresh%20Mart&mc=5411&orgid=123456&am=100.00&sign=SIGXYZ"
        val parsed = UpiUriBuilder.parseUpiUri(signedQr)
        assertNotNull(parsed)
        assertTrue(parsed?.hasSignature == true)
        assertEquals("100.00", parsed?.formattedAmount)

        val unchanged = UpiUriBuilder.validateAndBuild(
            rawUpiId = "merchant@ybl",
            rawPayeeName = "Fresh Mart",
            rawAmount = "100.00",
            rawNote = "",
            baseUpiUri = signedQr,
        )
        assertTrue(unchanged.isValid)
        assertEquals(signedQr, unchanged.uri)
        assertTrue(unchanged.request?.isSignedQr == true)

        val editedAmount = UpiUriBuilder.validateAndBuild(
            rawUpiId = "merchant@ybl",
            rawPayeeName = "Fresh Mart",
            rawAmount = "250",
            rawNote = "",
            baseUpiUri = signedQr,
        )
        assertTrue(editedAmount.isValid)
        assertTrue(editedAmount.uri.orEmpty().contains("mc=5411"))
        assertTrue(editedAmount.uri.orEmpty().contains("orgid=123456"))
        assertTrue(editedAmount.uri.orEmpty().contains("am=250.00"))
        assertTrue(editedAmount.uri.orEmpty().contains("mam=0.01"))
        assertFalse(editedAmount.uri.orEmpty().contains("sign="))
        assertEquals(false, editedAmount.request?.isSignedQr)

        val unsignedBase = "upi://pay?pa=merchant@ybl&pn=Fresh%20Mart&mc=5411&am=100.00"
        val rebuiltUnsigned = UpiUriBuilder.validateAndBuild(
            rawUpiId = "merchant@ybl",
            rawPayeeName = "Fresh Mart",
            rawAmount = "100.00",
            rawNote = "",
            baseUpiUri = unsignedBase,
        )
        assertTrue(rebuiltUnsigned.isValid)
        assertTrue(rebuiltUnsigned.uri.orEmpty().contains("mam=0.01"))
        assertTrue(rebuiltUnsigned.uri.orEmpty().contains("mc=5411"))
    }

    @Test
    fun `parseUpiUri ignores non upi schemes`() {
        assertNull(UpiUriBuilder.parseUpiUri("https://example.com?pa=a@b"))
        assertNull(UpiUriBuilder.parseUpiUri("upi://pay?pn=MissingPa"))
    }
}
