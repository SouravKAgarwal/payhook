package com.codily.payhook.domain.qr

import java.math.BigDecimal
import java.math.RoundingMode
import java.net.URLDecoder
import java.net.URLEncoder

/**
 * Parses and constructs NPCI-compliant `upi://pay` URIs with exact [BigDecimal] validation.
 * Preserves official merchant QR parameters (`mc`, `mode`, `orgid`, `purpose`, `sign`, etc.)
 * whenever an uploaded or scanned base UPI URI is provided.
 */
object UpiUriBuilder {

    const val MAX_PAYEE_NAME_LENGTH = 80
    const val MAX_NOTE_LENGTH = 50
    const val MIN_EDITABLE_AMOUNT = "0.01"
    val MAX_UPI_AMOUNT_INR = BigDecimal("100000.00")

    private val VPA_REGEX = Regex("""^[A-Za-z0-9._-]{2,256}@[A-Za-z0-9.-]{2,64}$""")
    private val AMOUNT_INPUT_REGEX = Regex("""^[+-]?\d+(\.\d+)?$""")
    private val INVISIBLE_CHARS_REGEX = Regex("""[\u200B-\u200D\uFEFF\u00A0]""")

    fun sanitizeInput(raw: String?): String {
        return raw?.replace(INVISIBLE_CHARS_REGEX, "")?.trim().orEmpty()
    }

    /**
     * Parses a raw `upi://pay?...` payload decoded from an uploaded/scanned QR or pasted link.
     * Returns null if the payload is not a UPI payment URI or lacks a valid `pa` VPA.
     */
    fun parseUpiUri(raw: String?): ParsedUpiUri? {
        val cleaned = sanitizeInput(raw)
        if (!cleaned.startsWith("upi://pay", ignoreCase = true)) return null
        val qIndex = cleaned.indexOf('?')
        if ((qIndex < 0) || (qIndex == cleaned.lastIndex)) return null
        val query = cleaned.substring(qIndex + 1)
        val params = linkedMapOf<String, String>()
        for (pair in query.split('&')) {
            if (pair.isBlank()) continue
            val eq = pair.indexOf('=')
            val key = if (eq >= 0) decodeParam(pair.substring(0, eq)).trim() else decodeParam(pair).trim()
            val value = if (eq >= 0) sanitizeInput(decodeParam(pair.substring(eq + 1))) else ""
            if (key.isNotEmpty() && !params.containsKey(key)) {
                params[key] = value
            }
        }
        val pa = findParamIgnoreCase(params, "pa")?.let { sanitizeInput(it) }
        if (pa.isNullOrEmpty() || pa.any { it.isWhitespace() } || !VPA_REGEX.matches(pa)) {
            return null
        }
        val pn = findParamIgnoreCase(params, "pn")?.takeIf { it.isNotEmpty() }
        val tn = findParamIgnoreCase(params, "tn")?.takeIf { it.isNotEmpty() }
        val rawAm = findParamIgnoreCase(params, "am")
        val normalizedAm = rawAm?.let { amtStr ->
            try {
                val dec = BigDecimal(amtStr)
                if ((dec > BigDecimal.ZERO) && (dec.scale() <= 2) && (dec <= MAX_UPI_AMOUNT_INR)) {
                    dec.setScale(2, RoundingMode.UNNECESSARY).toPlainString()
                } else {
                    null
                }
            } catch (_: Exception) {
                null
            }
        }
        val hasSignature = params.keys.any { it.equals("sign", ignoreCase = true) }
        return ParsedUpiUri(
            rawUri = cleaned,
            upiId = pa,
            payeeName = pn,
            note = tn,
            formattedAmount = normalizedAm,
            hasSignature = hasSignature,
            params = params,
        )
    }

    fun validateMerchantProfile(
        rawUpiId: String?,
        rawPayeeName: String?,
        rawDefaultNote: String? = null,
    ): QrValidationErrors {
        val cleanedUpiInput = sanitizeInput(rawUpiId)
        val parsedFromInput = if (cleanedUpiInput.startsWith("upi://pay", ignoreCase = true)) {
            parseUpiUri(cleanedUpiInput)
        } else {
            null
        }
        val vpa = parsedFromInput?.upiId ?: cleanedUpiInput
        val payee = sanitizeInput(rawPayeeName).ifEmpty { parsedFromInput?.payeeName.orEmpty() }
        val note = sanitizeInput(rawDefaultNote)
        return validateNormalizedMerchantProfile(vpa, payee, note)
    }

    private fun validateNormalizedMerchantProfile(
        vpa: String,
        payee: String,
        note: String,
    ): QrValidationErrors {
        val vpaError = when {
            vpa.isEmpty() -> "Enter a valid UPI ID (e.g. merchant@okicici)"
            vpa.any { it.isWhitespace() } || !VPA_REGEX.matches(vpa) ->
                "Invalid UPI ID format (expected name@handle)"
            else -> null
        }
        val nameError = when {
            payee.isEmpty() -> "Enter the payee or banking name"
            payee.length > MAX_PAYEE_NAME_LENGTH -> "Payee name must be $MAX_PAYEE_NAME_LENGTH characters or less"
            else -> null
        }
        val noteError = if (note.length > MAX_NOTE_LENGTH) {
            "Note must be $MAX_NOTE_LENGTH characters or less"
        } else {
            null
        }
        return QrValidationErrors(
            upiIdError = vpaError,
            payeeNameError = nameError,
            noteError = noteError,
        )
    }

    fun validateAndBuild(
        rawUpiId: String?,
        rawPayeeName: String?,
        rawAmount: String?,
        rawNote: String?,
        baseUpiUri: String? = null,
    ): UpiUriBuildResult {
        val cleanedUpiInput = sanitizeInput(rawUpiId)
        val parsedBase = baseUpiUri?.let { parseUpiUri(it) }
            ?: if (cleanedUpiInput.startsWith("upi://pay", ignoreCase = true)) {
                parseUpiUri(cleanedUpiInput)
            } else {
                null
            }

        val vpa = if (cleanedUpiInput.startsWith("upi://pay", ignoreCase = true) && (parsedBase != null)) {
            parsedBase.upiId
        } else {
            cleanedUpiInput
        }
        val payee = sanitizeInput(rawPayeeName)
        val note = sanitizeInput(rawNote)
        val profileErrors = validateNormalizedMerchantProfile(vpa, payee, note)

        var amountMinor: Long? = null
        var formattedAmount: String? = null
        var amountError: String? = null

        val cleanedAmt = sanitizeInput(rawAmount)
        if (cleanedAmt.isNotEmpty()) {
            if (!AMOUNT_INPUT_REGEX.matches(cleanedAmt)) {
                amountError = "Enter a valid amount (e.g. 500 or 125.50)"
            } else {
                val decimal = try {
                    BigDecimal(cleanedAmt)
                } catch (_: Exception) {
                    null
                }
                when {
                    decimal == null -> amountError = "Enter a valid amount"
                    decimal <= BigDecimal.ZERO -> amountError = "Amount must be greater than ₹0"
                    decimal.scale() > 2 -> amountError = "Maximum 2 decimal places allowed"
                    decimal > MAX_UPI_AMOUNT_INR -> amountError = "Maximum ₹1,00,000.00 per UPI QR"
                    else -> {
                        val normalized = decimal.setScale(2, RoundingMode.UNNECESSARY)
                        formattedAmount = normalized.toPlainString()
                        amountMinor = normalized.movePointRight(2).toLong()
                    }
                }
            }
        }

        val combinedErrors = profileErrors.copy(amountError = amountError)
        if (combinedErrors.hasErrors) {
            return UpiUriBuildResult(
                isValid = false,
                uri = null,
                request = null,
                formattedAmount = null,
                errors = combinedErrors,
            )
        }

        val matchingBase = parsedBase?.takeIf { parsed -> parsed.upiId == vpa }
        val sourceType = if (matchingBase != null) QrSourceType.UPLOADED else QrSourceType.GENERATED

        val (uri, effectiveSigned) = if (matchingBase != null) {
            buildFromBaseUri(
                base = matchingBase,
                payeeOverride = payee,
                formattedAmount = formattedAmount,
                noteOverride = note.takeIf { it.isNotEmpty() },
            )
        } else {
            val generated = buildGeneratedUriString(
                upiId = vpa,
                payeeName = payee,
                formattedAmount = formattedAmount,
                note = note.takeIf { it.isNotEmpty() },
            )
            generated to false
        }

        val request = UpiPaymentRequest(
            upiId = vpa,
            payeeName = payee,
            amountMinor = amountMinor,
            note = note.takeIf { it.isNotEmpty() },
            currency = "INR",
            baseUpiUri = matchingBase?.rawUri,
            isSignedQr = effectiveSigned,
            sourceType = sourceType,
        )

        return UpiUriBuildResult(
            isValid = true,
            uri = uri,
            request = request,
            formattedAmount = formattedAmount,
            errors = QrValidationErrors(),
        )
    }

    private fun buildFromBaseUri(
        base: ParsedUpiUri,
        payeeOverride: String,
        formattedAmount: String?,
        noteOverride: String?,
    ): Pair<String, Boolean> {
        val baseAmount = base.formattedAmount
        val baseNote = base.note.orEmpty()
        val desiredNote = noteOverride.orEmpty()
        val samePayee = base.payeeName.isNullOrBlank() || (base.payeeName == payeeOverride)
        val sameAmount = formattedAmount == baseAmount
        val sameNote = desiredNote == baseNote
        val hasTargetMam = findParamIgnoreCase(base.params, "mam")?.trim() == MIN_EDITABLE_AMOUNT

        // Preserve signed uploaded payloads when unchanged so their NPCI signatures remain valid.
        if (samePayee && sameAmount && sameNote && (base.hasSignature || hasTargetMam)) {
            return base.rawUri to base.hasSignature
        }

        val ordered = linkedMapOf<String, String>()
        for ((k, v) in base.params) {
            if (k.equals("sign", ignoreCase = true)) continue
            if (k.equals("am", ignoreCase = true) ||
                k.equals("mam", ignoreCase = true) ||
                k.equals("tn", ignoreCase = true) ||
                k.equals("pn", ignoreCase = true)
            ) {
                continue
            }
            ordered[k] = v
        }
        ordered["pn"] = payeeOverride
        if (!formattedAmount.isNullOrEmpty()) {
            ordered["am"] = formattedAmount
        }
        ordered["mam"] = MIN_EDITABLE_AMOUNT
        if (ordered.keys.none { it.equals("cu", ignoreCase = true) }) {
            ordered["cu"] = "INR"
        }
        if (!noteOverride.isNullOrBlank()) {
            ordered["tn"] = noteOverride
        }

        val sb = StringBuilder("upi://pay?")
        var first = true
        for ((k, v) in ordered) {
            if (!first) sb.append('&')
            first = false
            val encodedVal = when {
                k.equals("pa", ignoreCase = true) -> encodeVpaPreservingAt(v)
                k.equals("am", ignoreCase = true) ||
                    k.equals("mam", ignoreCase = true) ||
                    k.equals("cu", ignoreCase = true) -> v
                else -> percentEncode(v)
            }
            sb.append(k).append('=').append(encodedVal)
        }
        return sb.toString() to false
    }

    private fun buildGeneratedUriString(
        upiId: String,
        payeeName: String,
        formattedAmount: String?,
        note: String?,
    ): String {
        val sb = StringBuilder("upi://pay?")
        sb.append("pa=").append(encodeVpaPreservingAt(upiId))
        sb.append("&pn=").append(percentEncode(payeeName))
        if (!formattedAmount.isNullOrEmpty()) {
            sb.append("&am=").append(formattedAmount)
        }
        sb.append("&mam=").append(MIN_EDITABLE_AMOUNT)
        sb.append("&cu=INR")
        note?.takeIf { it.isNotBlank() }?.let { n ->
            sb.append("&tn=").append(percentEncode(n))
        }
        return sb.toString()
    }

    private fun findParamIgnoreCase(params: Map<String, String>, targetKey: String): String? {
        return params.entries.firstOrNull { (key, _) -> key.equals(targetKey, ignoreCase = true) }?.value
    }

    private fun decodeParam(raw: String): String {
        return try {
            URLDecoder.decode(raw, "UTF-8")
        } catch (_: Exception) {
            raw
        }
    }

    private fun encodeVpaPreservingAt(vpa: String): String {
        return percentEncode(vpa).replace("%40", "@")
    }

    private fun percentEncode(raw: String): String {
        return URLEncoder.encode(raw, "UTF-8").replace("+", "%20")
    }
}
