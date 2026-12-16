package com.codily.payhook

import org.json.JSONObject
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.temporal.ChronoUnit

data class TransactionData(
    val sourceApp: String,
    val amount: Double?,
    val senderName: String?,
    val upiRefNumber: String?,
    val transactionDateIso: String,
    val title: String,
    val rawMessage: String,
    val deviceName: String? = null,
    val deviceId: String? = null,
    val amountMinor: Long? = null,
    val upiReference: String? = null,
    val transactionTimestampMillis: Long? = null,
) {
    fun resolvedAmountMinor(): Long {
        amountMinor?.let { return it }
        val amt = amount ?: return 0L
        return if (amt <= 0.0) 0L else BigDecimal.valueOf(amt).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
    }

    fun toJson(): String {
        val minor = resolvedAmountMinor()
        val exactDecimal = if (minor > 0L) BigDecimal.valueOf(minor, 2).toPlainString() else null
        return JSONObject().apply {
            put("source_app", sourceApp)
            put("amount", exactDecimal?.toDoubleOrNull() ?: amount ?: JSONObject.NULL)
            put("amount_minor", minor)
            put("currency", "INR")
            put("sender_name", senderName ?: JSONObject.NULL)
            put("upi_ref_number", upiRefNumber ?: JSONObject.NULL)
            put("transaction_date", transactionDateIso)
            put("notification_title", title)
            put("raw_message", rawMessage)
            if (!deviceName.isNullOrBlank()) {
                put("device_name", deviceName)
            }
            if (!deviceId.isNullOrBlank()) {
                put("device_id", deviceId)
            }
        }.toString()
    }
}

object TransactionParser {

    const val PKG_PAYTM = "net.one97.paytm"
    const val PKG_PAYTM_BUSINESS = "com.paytm.business"
    const val PKG_PHONEPE = "com.phonepe.app"
    const val PKG_PHONEPE_BUSINESS = "com.phonepe.app.business"
    const val PKG_GPAY = "com.google.android.apps.nbu.paisa.user"
    const val PKG_GPAY_BUSINESS = "com.google.android.apps.nbu.paisa.merchant"
    const val PKG_BHARATPE = "com.bharatpe.app"
    const val PKG_BHARATPE_MERCHANT = "com.bharatpe.merchant"
    const val PKG_BHIM = "in.org.npci.upiapp"
    const val SOURCE_SMS = "SMS"

    val SUPPORTED_PAYMENT_PACKAGES: Set<String> = setOf(
        PKG_PAYTM,
        PKG_PAYTM_BUSINESS,
        PKG_PHONEPE,
        PKG_PHONEPE_BUSINESS,
        PKG_GPAY,
        PKG_GPAY_BUSINESS,
        PKG_BHARATPE,
        PKG_BHARATPE_MERCHANT,
        PKG_BHIM
    )

    // Matches ₹500, Rs. 1,250.50, INR 99, etc.
    private val AMOUNT_REGEX = Regex(
        """(?:₹|Rs\.?|INR)\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE
    )

    // Prioritized UTR/RRN patterns so explicitly labeled references win over earlier 12-digit numbers
    private val LABELED_UTR_REGEX = Regex(
        """(?:UTR|RRN|UPI\s*Ref(?:\s*(?:No\.?|ID))?|Ref(?:\s*(?:No\.?|ID))?|Txn\s*ID)[:\s#-]*([A-Za-z0-9]{12,18})""",
        RegexOption.IGNORE_CASE
    )
    private val UPI_SLASH_UTR_REGEX = Regex(
        """UPI[:/\s#-]+(\d{12,18})""",
        RegexOption.IGNORE_CASE
    )
    private val STANDALONE_UTR_REGEX = Regex("""\b(\d{12})\b""")

    private val SENDER_AFTER_PREPOSITION_REGEX = Regex(
        """(?:from|by)\s+(?!(?:Rs\.?|INR)\s*[0-9])([A-Za-z0-9 .@_-]{2,50}?)(?=\s+(?:thru|through|via|by|from|on|using|to|at|for|upi|ref|utr|rrn|txn|imps|neft|bharatpe)\b|\.(?:\s|$)|[,;(:|]|$)""",
        RegexOption.IGNORE_CASE
    )

    private val SENDER_BEFORE_VERB_REGEX = Regex(
        """^([A-Za-z][A-Za-z0-9 ._-]{1,40}?)(?=\s+(?:thru|through|via|by|from|on|at|upi|ref|utr|imps|neft|paid|sent)\b)(?:\s+(?:thru|through|via|by|from|on|at|upi|ref|utr|imps|neft)\b.*?)?\s+(?:paid|sent)\s+(?:you\s+)?(?:₹|Rs\.?|INR)""",
        RegexOption.IGNORE_CASE
    )

    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    private val TRAILING_STOPWORD_REGEX = Regex(
        """\s+(?:thru|through|via|by|from|on|to|for|upi|ref|utr)\b.*$""",
        RegexOption.IGNORE_CASE
    )

    private val TRAILING_PUNCTUATION_REGEX = Regex("""[\s\-:.,/|]+$""")

    private val CONNECTOR_ONLY_WORDS = setOf(
        "thru", "through", "via", "by", "from", "on", "at",
        "upi", "ref", "utr", "imps", "neft", "rrn", "txn", "using", "to", "for", "you"
    )

    private val PAYMENT_KEYWORD_REGEX = Regex(
        """\b(received|paid|credited|sent)\b""",
        RegexOption.IGNORE_CASE
    )

    private val OUTGOING_PAYMENT_REGEX = Regex(
        """\b(?:you\s+(?:have\s+)?(?:paid|sent|transferred)|(?:paid|sent)\s+(?:₹|Rs\.?|INR)\s*[0-9,.]+\s+to|(?:paid|sent)\s+to)\b""",
        RegexOption.IGNORE_CASE
    )

    private val CREDIT_KEYWORD_REGEX = Regex(
        """\b(credited|received|deposited)\b""",
        RegexOption.IGNORE_CASE
    )

    private val DEBIT_KEYWORD_REGEX = Regex(
        """\b(debited|withdrawn|spent|charged|deducted)\b""",
        RegexOption.IGNORE_CASE
    )

    private val PROMO_REGEX = Regex(
        """\b(cashback\s+offer|scratch\s+card|win\s+up\s*to|get\s+up\s*to|coupon|voucher|recharge\s+offer)\b""",
        RegexOption.IGNORE_CASE
    )

    fun mapSourceAppName(packageName: String): String {
        return when (packageName) {
            PKG_PAYTM_BUSINESS -> "Paytm for Business"
            PKG_PAYTM -> "Paytm"
            PKG_PHONEPE -> "PhonePe"
            PKG_PHONEPE_BUSINESS -> "PhonePe Business"
            PKG_GPAY -> "Google Pay"
            PKG_GPAY_BUSINESS -> "Google Pay for Business"
            PKG_BHARATPE, PKG_BHARATPE_MERCHANT -> "BharatPe"
            PKG_BHIM -> "BHIM"
            else -> packageName
        }
    }

    fun cleanSenderName(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        var cleaned = raw.trim().replace(MULTI_SPACE_REGEX, " ")
        while (true) {
            val next = cleaned
                .replace(TRAILING_PUNCTUATION_REGEX, "")
                .replace(TRAILING_STOPWORD_REGEX, "")
                .replace(TRAILING_PUNCTUATION_REGEX, "")
                .trim()
            if (next == cleaned) break
            cleaned = next
        }
        return cleaned
    }

    internal fun extractAmountMinor(text: String): Long? {
        val amountStr = AMOUNT_REGEX.find(text)?.groupValues?.get(1)?.replace(",", "") ?: return null
        return try {
            val minor = BigDecimal(amountStr).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
            if (minor > 0L) minor else null
        } catch (_: Exception) {
            null
        }
    }

    internal fun extractAmount(text: String): Double? {
        val minor = extractAmountMinor(text) ?: return null
        return BigDecimal.valueOf(minor, 2).toDouble()
    }

    internal fun extractUtr(text: String): String? {
        LABELED_UTR_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotEmpty() }?.let { return it }
        UPI_SLASH_UTR_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotEmpty() }?.let { return it }
        return STANDALONE_UTR_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotEmpty() }
    }

    internal fun extractSender(text: String): String? {
        for (match in SENDER_AFTER_PREPOSITION_REGEX.findAll(text)) {
            val cleaned = cleanSenderName(match.groupValues[1])
            if (cleaned.isNotEmpty() && (cleaned.lowercase() !in CONNECTOR_ONLY_WORDS)) {
                return cleaned
            }
        }
        val beforeVerb = SENDER_BEFORE_VERB_REGEX.find(text.trim())?.groupValues?.get(1)
            ?.let(::cleanSenderName)
        return beforeVerb?.takeIf { it.isNotEmpty() && it.lowercase() !in CONNECTOR_ONLY_WORDS }
    }

    fun parse(packageName: String, title: String, text: String, postTimeMillis: Long): TransactionData? {
        val combined = "$title $text".trim()

        if (!PAYMENT_KEYWORD_REGEX.containsMatchIn(combined)) return null
        if (DEBIT_KEYWORD_REGEX.containsMatchIn(combined)) return null
        if (OUTGOING_PAYMENT_REGEX.containsMatchIn(combined)) return null

        val utr = extractUtr(combined)

        if (utr == null && PROMO_REGEX.containsMatchIn(combined)) return null

        val amountMinor = extractAmountMinor(combined) ?: return null
        val amount = BigDecimal.valueOf(amountMinor, 2).toDouble()

        val rawSender = extractSender(text) ?: extractSender(title)
        val sender = cleanSenderName(rawSender).ifEmpty { null }

        val isoUtcSeconds = Instant.ofEpochMilli(postTimeMillis)
            .truncatedTo(ChronoUnit.SECONDS)
            .toString()

        return TransactionData(
            sourceApp = mapSourceAppName(packageName),
            amount = amount,
            senderName = sender,
            upiRefNumber = utr,
            transactionDateIso = isoUtcSeconds,
            title = title,
            rawMessage = text,
            amountMinor = amountMinor,
            transactionTimestampMillis = postTimeMillis,
        )
    }

    fun parseCreditSms(body: String, timestampMillis: Long): TransactionData? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        if (!CREDIT_KEYWORD_REGEX.containsMatchIn(trimmed)) return null
        if (DEBIT_KEYWORD_REGEX.containsMatchIn(trimmed)) return null

        val utr = extractUtr(trimmed) ?: return null
        val amountMinor = extractAmountMinor(trimmed) ?: return null
        val amount = BigDecimal.valueOf(amountMinor, 2).toDouble()
        val sender = cleanSenderName(extractSender(trimmed)).ifEmpty { null }

        val isoUtcSeconds = Instant.ofEpochMilli(timestampMillis)
            .truncatedTo(ChronoUnit.SECONDS)
            .toString()

        return TransactionData(
            sourceApp = SOURCE_SMS,
            amount = amount,
            senderName = sender,
            upiRefNumber = utr,
            transactionDateIso = isoUtcSeconds,
            title = "Payment Credited (SMS)",
            rawMessage = trimmed,
            amountMinor = amountMinor,
            transactionTimestampMillis = timestampMillis,
        )
    }
}

fun cleanSenderName(raw: String?): String = TransactionParser.cleanSenderName(raw)
