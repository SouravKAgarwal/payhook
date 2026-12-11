package com.codily.payhook

import org.json.JSONObject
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
) {
    fun toJson(): String {
        return JSONObject().apply {
            put("source_app", sourceApp)
            put("amount", amount ?: JSONObject.NULL)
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

    // Matches labeled UTR/RRN/UPI Ref/UPI slash/colon IDs or standalone 12-digit UTR
    private val UTR_REGEX = Regex(
        """(?:UTR|RRN|UPI\s*Ref(?:\s*(?:No\.?|ID))?|Ref(?:\s*(?:No\.?|ID))?|Txn\s*ID)[:\s#-]*([A-Za-z0-9]{12,18})|UPI[:/\s#-]+(\d{12,18})|\b(\d{12})\b""",
        RegexOption.IGNORE_CASE
    )

    // Matches "from Ananya Sen via UPI", "by SUBASH DAS. RRN ...", "from subash@okaxis"
    // Capture group stops before trailing connector keywords, sentence-ending periods, or delimiters.
    private val SENDER_AFTER_PREPOSITION_REGEX = Regex(
        """(?:from|by)\s+(?!(?:Rs\.?|INR)\s*[0-9])([A-Za-z0-9 .@_-]{2,50}?)(?=\s+(?:thru|through|via|by|from|on|using|to|at|for|upi|ref|utr|rrn|txn|imps|neft|bharatpe)\b|\.(?:\s|$)|[,;(:|]|$)""",
        RegexOption.IGNORE_CASE
    )

    // Matches "<Name> paid ₹900" or "<Name> paid you ₹900" or "<Name> sent Rs. 500"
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

    // Whole-word payment keywords so words like "prepaid" do not match "paid"
    private val PAYMENT_KEYWORD_REGEX = Regex(
        """\b(received|paid|credited|sent)\b""",
        RegexOption.IGNORE_CASE
    )

    // Outgoing payment indicators (e.g. "You paid ₹500 to Zomato", "Paid ₹500 to Swiggy")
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

    // Promotional / non-transaction phrasing to ignore when no UTR is present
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

    internal fun extractAmount(text: String): Double? {
        val amountStr = AMOUNT_REGEX.find(text)?.groupValues?.get(1)?.replace(",", "")
        return amountStr?.toDoubleOrNull()?.takeIf { it > 0.0 }
    }

    internal fun extractUtr(text: String): String? {
        val match = UTR_REGEX.find(text) ?: return null
        return match.groupValues[1]
            .ifEmpty { match.groupValues[2] }
            .ifEmpty { match.groupValues[3] }
            .ifEmpty { null }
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

        val amount = extractAmount(combined) ?: return null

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
            rawMessage = text
        )
    }

    fun parseCreditSms(body: String, timestampMillis: Long): TransactionData? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        if (!CREDIT_KEYWORD_REGEX.containsMatchIn(trimmed)) return null
        if (DEBIT_KEYWORD_REGEX.containsMatchIn(trimmed)) return null

        val utr = extractUtr(trimmed) ?: return null
        val amount = extractAmount(trimmed) ?: return null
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
            rawMessage = trimmed
        )
    }
}

fun cleanSenderName(raw: String?): String = TransactionParser.cleanSenderName(raw)
