package com.codily.payhook.domain.capture

import com.codily.payhook.domain.model.TransactionData
import java.math.BigDecimal
import java.math.RoundingMode
import java.time.Instant
import java.time.temporal.ChronoUnit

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
        PKG_BHIM,
    )

    private val AMOUNT_REGEX = Regex(
        """(?:₹|Rs\.?|INR)\s*([0-9,]+(?:\.[0-9]{1,2})?)""",
        RegexOption.IGNORE_CASE,
    )

    private val LABELED_UTR_REGEX = Regex(
        """(?:UTR|RRN|UPI\s*Ref(?:\s*(?:No\.?|ID))?|Ref(?:\s*(?:No\.?|ID))?|Txn\s*ID)[:\s#-]*([A-Za-z0-9]{12,18})""",
        RegexOption.IGNORE_CASE,
    )
    private val UPI_SLASH_UTR_REGEX = Regex(
        """UPI[:/\s#-]+(\d{12,18})""",
        RegexOption.IGNORE_CASE,
    )
    private val STANDALONE_UTR_REGEX = Regex("""\b(\d{12})\b""")

    private val SENDER_AFTER_PREPOSITION_REGEX = Regex(
        """(?:from|by)\s+(?!(?:Rs\.?|INR)\s*[0-9])([A-Za-z0-9 .@_-]{2,50}?)(?=\s+(?:thru|through|via|by|from|on|using|to|at|for|upi|ref|utr|rrn|txn|imps|neft|bharatpe)\b|\.(?:\s|$)|[,;(:|]|$)""",
        RegexOption.IGNORE_CASE,
    )

    private val SENDER_BEFORE_VERB_REGEX = Regex(
        """^([A-Za-z][A-Za-z0-9 ._-]{1,40}?)(?=\s+(?:thru|through|via|by|from|on|at|upi|ref|utr|imps|neft|paid|sent)\b)(?:\s+(?:thru|through|via|by|from|on|at|upi|ref|utr|imps|neft)\b.*?)?\s+(?:paid|sent)\s+(?:you\s+)?(?:₹|Rs\.?|INR)""",
        RegexOption.IGNORE_CASE,
    )

    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    private val TRAILING_STOPWORD_REGEX = Regex(
        """\s+(?:thru|through|via|by|from|on|to|for|upi|ref|utr)\b.*$""",
        RegexOption.IGNORE_CASE,
    )

    private val TRAILING_PUNCTUATION_REGEX = Regex("""[\s\-:.,/|]+$""")

    private val CONNECTOR_ONLY_WORDS = setOf(
        "thru", "through", "via", "by", "from", "on", "at",
        "upi", "ref", "utr", "imps", "neft", "rrn", "txn", "using", "to", "for", "you",
    )

    private val PAYMENT_KEYWORD_REGEX = Regex(
        """\b(received|paid|credited|sent)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val POSITIVE_INCOMING_HINT_REGEX = Regex(
        """\b(received|credited|deposited)\b|\b(?:paid|sent)\s+you\b|\bsent\s+from\b""",
        RegexOption.IGNORE_CASE,
    )

    private val OUTGOING_PAYMENT_REGEX = Regex(
        """\b(?:you\s+(?:have\s+)?(?:paid|sent|transferred)|payment\s+(?:of\s+(?:₹|Rs\.?|INR)\s*[0-9,.]+\s+)?(?:sent|transferred)|(?:paid|sent|transferred)\s+(?:₹|Rs\.?|INR)?\s*[0-9,.]*\s*(?:to|at))\b|^\s*(?:money\s+|payment\s+)?(?:paid|sent|transferred)\b(?!\s+(?:you|from)\b)""",
        RegexOption.IGNORE_CASE,
    )

    private val FAILED_OR_PENDING_REGEX = Regex(
        """\b(failed|failure|unsuccessful|declined|rejected|cancelled|canceled|pending|processing|in\s+progress|expired|reverted|requested|requesting|collect\s+request|approval\s+pending|mandate|autopay\s+upcoming)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val UNCONFIRMED_CREDIT_REGEX = Regex(
        """\b(?:not|will\s+be|to\s+be|may\s+be|would\s+be|could\s+be)\s+credited\b""",
        RegexOption.IGNORE_CASE,
    )

    private val CREDIT_KEYWORD_REGEX = Regex(
        """\b(credited|received|deposited)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val DEBIT_KEYWORD_REGEX = Regex(
        """\b(debited|withdrawn|spent|charged|deducted)\b""",
        RegexOption.IGNORE_CASE,
    )

    private val PROMO_REGEX = Regex(
        """\b(offer|cashback|win|reward|scratch|lottery|prepaid|recharge|apply\s+now|loan)\b""",
        RegexOption.IGNORE_CASE,
    )

    sealed interface ParseOutcome {
        data class Parsed(val data: TransactionData) : ParseOutcome
        data class Rejected(val reason: String) : ParseOutcome
    }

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

    fun extractAmountMinor(text: String): Long? {
        val amountStr = AMOUNT_REGEX.find(text)?.groupValues?.get(1)?.replace(",", "") ?: return null
        return try {
            val minor = BigDecimal(amountStr).movePointRight(2).setScale(0, RoundingMode.HALF_UP).longValueExact()
            if (minor > 0L) minor else null
        } catch (_: Exception) {
            null
        }
    }

    fun extractAmount(text: String): Double? {
        val minor = extractAmountMinor(text) ?: return null
        return BigDecimal.valueOf(minor, 2).toDouble()
    }

    fun extractUtr(text: String): String? {
        LABELED_UTR_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotEmpty() }?.let { return it }
        UPI_SLASH_UTR_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotEmpty() }?.let { return it }
        return STANDALONE_UTR_REGEX.find(text)?.groupValues?.getOrNull(1)
            ?.takeIf { it.isNotEmpty() }
    }

    fun extractSender(text: String): String? {
        for (match in SENDER_AFTER_PREPOSITION_REGEX.findAll(text)) {
            val cleaned = cleanSenderName(match.groupValues[1])
            if (cleaned.isNotEmpty() && (cleaned.lowercase() !in CONNECTOR_ONLY_WORDS)) {
                return cleaned
            }
        }
        val beforeVerb = SENDER_BEFORE_VERB_REGEX.find(text.trim())?.groupValues?.get(1)
            ?.let(::cleanSenderName)
        return beforeVerb?.takeIf { it.isNotEmpty() && (it.lowercase() !in CONNECTOR_ONLY_WORDS) }
    }

    fun parseWithDiagnostics(
        packageName: String,
        title: String,
        text: String,
        postTimeMillis: Long,
        sourceEventKey: String? = null,
        notificationKey: String? = null,
        notificationWhenMillis: Long? = null,
        monotonicReceivedNanos: Long? = null,
    ): ParseOutcome {
        val combined = "$title $text".trim()

        if (!PAYMENT_KEYWORD_REGEX.containsMatchIn(combined)) {
            return ParseOutcome.Rejected("NO_PAYMENT_KEYWORD")
        }
        if (DEBIT_KEYWORD_REGEX.containsMatchIn(combined)) {
            return ParseOutcome.Rejected("DEBIT_KEYWORD")
        }
        if (FAILED_OR_PENDING_REGEX.containsMatchIn(combined)) {
            return ParseOutcome.Rejected("FAILED_OR_PENDING")
        }
        if (OUTGOING_PAYMENT_REGEX.containsMatchIn(title) ||
            OUTGOING_PAYMENT_REGEX.containsMatchIn(text) ||
            OUTGOING_PAYMENT_REGEX.containsMatchIn(combined)
        ) {
            return ParseOutcome.Rejected("OUTGOING_PAYMENT")
        }
        // Reject bare "Sent ₹500" notifications unless there's an incoming cue or "<Sender> paid ₹...".
        val hasSentWord = Regex("""\bsent\b""", RegexOption.IGNORE_CASE).containsMatchIn(combined)
        val hasPaidWord = Regex("""\bpaid\b""", RegexOption.IGNORE_CASE).containsMatchIn(combined)
        if (hasSentWord && !POSITIVE_INCOMING_HINT_REGEX.containsMatchIn(combined)) {
            return ParseOutcome.Rejected("OUTGOING_SENT")
        }
        if (hasPaidWord && !POSITIVE_INCOMING_HINT_REGEX.containsMatchIn(combined)) {
            val hasPayerBeforePaid = SENDER_BEFORE_VERB_REGEX.containsMatchIn(title.trim()) ||
                SENDER_BEFORE_VERB_REGEX.containsMatchIn(text.trim()) ||
                SENDER_BEFORE_VERB_REGEX.containsMatchIn(combined)
            if (!hasPayerBeforePaid) {
                return ParseOutcome.Rejected("OUTGOING_OR_AMBIGUOUS_PAID")
            }
        }

        val utr = extractUtr(combined)
        if ((utr == null) && PROMO_REGEX.containsMatchIn(combined)) {
            return ParseOutcome.Rejected("PROMO")
        }

        val amountMinor = extractAmountMinor(combined)
            ?: return ParseOutcome.Rejected("NO_VALID_AMOUNT")
        val amount = BigDecimal.valueOf(amountMinor, 2).toDouble()

        val rawSender = extractSender(text) ?: extractSender(title)
        val sender = cleanSenderName(rawSender).ifEmpty { null }
        val resolvedTimestamp = if (postTimeMillis > 0L) postTimeMillis else System.currentTimeMillis()

        val isoUtcSeconds = Instant.ofEpochMilli(resolvedTimestamp)
            .truncatedTo(ChronoUnit.SECONDS)
            .toString()

        return ParseOutcome.Parsed(
            TransactionData(
                sourceApp = mapSourceAppName(packageName),
                amount = amount,
                senderName = sender,
                upiRefNumber = utr,
                transactionDateIso = isoUtcSeconds,
                title = title,
                rawMessage = text,
                amountMinor = amountMinor,
                transactionTimestampMillis = resolvedTimestamp,
                sourceEventKey = sourceEventKey,
                notificationKey = notificationKey,
                notificationWhenMillis = notificationWhenMillis?.takeIf { it > 0L },
                monotonicReceivedNanos = monotonicReceivedNanos,
            ),
        )
    }

    fun parse(
        packageName: String,
        title: String,
        text: String,
        postTimeMillis: Long,
        sourceEventKey: String? = null,
        notificationKey: String? = null,
        notificationWhenMillis: Long? = null,
        monotonicReceivedNanos: Long? = null,
    ): TransactionData? {
        return when (
            val outcome = parseWithDiagnostics(
                packageName = packageName,
                title = title,
                text = text,
                postTimeMillis = postTimeMillis,
                sourceEventKey = sourceEventKey,
                notificationKey = notificationKey,
                notificationWhenMillis = notificationWhenMillis,
                monotonicReceivedNanos = monotonicReceivedNanos,
            )
        ) {
            is ParseOutcome.Parsed -> outcome.data
            is ParseOutcome.Rejected -> null
        }
    }

    fun parseCreditSmsWithDiagnostics(
        body: String,
        timestampMillis: Long,
        sourceEventKey: String? = null,
        monotonicReceivedNanos: Long? = null,
    ): ParseOutcome {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return ParseOutcome.Rejected("EMPTY_SMS")
        if (!CREDIT_KEYWORD_REGEX.containsMatchIn(trimmed)) return ParseOutcome.Rejected("NO_CREDIT_KEYWORD")
        if (UNCONFIRMED_CREDIT_REGEX.containsMatchIn(trimmed)) return ParseOutcome.Rejected("UNCONFIRMED_CREDIT")
        if (DEBIT_KEYWORD_REGEX.containsMatchIn(trimmed)) return ParseOutcome.Rejected("DEBIT_KEYWORD")
        if (FAILED_OR_PENDING_REGEX.containsMatchIn(trimmed)) return ParseOutcome.Rejected("FAILED_OR_PENDING")
        if (OUTGOING_PAYMENT_REGEX.containsMatchIn(trimmed)) return ParseOutcome.Rejected("OUTGOING_PAYMENT")

        val utr = extractUtr(trimmed)
        val amountMinor = extractAmountMinor(trimmed) ?: return ParseOutcome.Rejected("NO_VALID_AMOUNT")
        val amount = BigDecimal.valueOf(amountMinor, 2).toDouble()
        val sender = cleanSenderName(extractSender(trimmed)).ifEmpty { null }
        if (utr == null && (!trimmed.contains("UPI", ignoreCase = true) ||
                !trimmed.contains("credited", ignoreCase = true) || PROMO_REGEX.containsMatchIn(trimmed) ||
                SmsMatcherRules.isGenericSender(sender))
        ) return ParseOutcome.Rejected("SMS_NO_UTR")
        val resolvedTimestamp = if (timestampMillis > 0L) timestampMillis else System.currentTimeMillis()

        val isoUtcSeconds = Instant.ofEpochMilli(resolvedTimestamp)
            .truncatedTo(ChronoUnit.SECONDS)
            .toString()

        return ParseOutcome.Parsed(
            TransactionData(
                sourceApp = SOURCE_SMS,
                amount = amount,
                senderName = sender,
                upiRefNumber = utr,
                transactionDateIso = isoUtcSeconds,
                title = "Payment Credited (SMS)",
                rawMessage = trimmed,
                amountMinor = amountMinor,
                transactionTimestampMillis = resolvedTimestamp,
                sourceEventKey = sourceEventKey,
                monotonicReceivedNanos = monotonicReceivedNanos,
            ),
        )
    }

    fun parseCreditSms(
        body: String,
        timestampMillis: Long,
        sourceEventKey: String? = null,
        monotonicReceivedNanos: Long? = null,
    ): TransactionData? {
        return when (
            val outcome = parseCreditSmsWithDiagnostics(
                body = body,
                timestampMillis = timestampMillis,
                sourceEventKey = sourceEventKey,
                monotonicReceivedNanos = monotonicReceivedNanos,
            )
        ) {
            is ParseOutcome.Parsed -> outcome.data
            is ParseOutcome.Rejected -> null
        }
    }
}
