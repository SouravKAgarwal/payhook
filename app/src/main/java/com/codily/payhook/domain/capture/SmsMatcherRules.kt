package com.codily.payhook.domain.capture

import com.codily.payhook.domain.model.TransactionData
import kotlin.math.abs

data class SmsMatchDetails(
    val utr: String,
    val senderName: String?,
)

/**
 * Pure matching, sender-normalization, and DLT anti-spoofing rules for payment notifications
 * and bank credit SMS messages.
 */
object SmsMatcherRules {

    private val GENERIC_SENDERS = setOf(
        "unknown",
        "paytm",
        "paytm user",
        "paytm business",
        "paytm for business",
        "upi",
        "upi user",
        "customer",
        "user",
        "someone",
        "sender",
        "merchant",
        "bank",
        "a c",
        "ac",
    )

    private val COMPACT_SEPARATORS_REGEX = Regex("""[\s().-]""")
    private val NON_ALNUM_REGEX = Regex("""[^a-z0-9]+""")
    private val DLT_SENDER_REGEX = Regex("""^[A-Za-z]{2}-[A-Za-z0-9]{3,12}(?:-[A-Za-z])?$""")
    private val ALPHA_SENDER_REGEX = Regex("""^[A-Za-z0-9-]{3,20}$""")

    fun cleanNonGenericSenderName(raw: String?): String? {
        val cleaned = TransactionParser.cleanSenderName(raw)
        if (cleaned.isEmpty() || isGenericSender(cleaned)) return null
        return cleaned
    }

    fun isGenericSender(raw: String?): Boolean {
        val norm = normalizeForMatch(raw ?: return true)
        return norm.isEmpty() || (norm in GENERIC_SENDERS) || norm.all { it.isDigit() }
    }

    /**
     * Picks the fuller, cleaner sender name between notification and SMS, rejecting generic
     * placeholders and preferring non-VPA names, multi-word names, and mixed-case formatting.
     */
    fun chooseCleanerSenderName(primarySender: String?, secondarySender: String?): String? {
        val cleanA = cleanNonGenericSenderName(primarySender)
        val cleanB = cleanNonGenericSenderName(secondarySender)
        if (cleanA == null) return cleanB
        if (cleanB == null) return cleanA

        val aIsVpa = cleanA.contains('@')
        val bIsVpa = cleanB.contains('@')
        if (aIsVpa != bIsVpa) {
            return if (aIsVpa) cleanB else cleanA
        }

        val wordsA = normalizeForMatch(cleanA).split(' ').count { it.isNotEmpty() }
        val wordsB = normalizeForMatch(cleanB).split(' ').count { it.isNotEmpty() }
        if (wordsA != wordsB) {
            return if (wordsA > wordsB) cleanA else cleanB
        }

        if (cleanA.length != cleanB.length) {
            return if (cleanA.length > cleanB.length) cleanA else cleanB
        }

        val aHasLower = cleanA.any { it.isLowerCase() }
        val bHasLower = cleanB.any { it.isLowerCase() }
        return if (bHasLower && !aHasLower) cleanB else cleanA
    }

    fun mergeNotificationWithSms(
        notificationTx: TransactionData,
        smsDetails: SmsMatchDetails,
    ): TransactionData {
        val mergedSender = chooseCleanerSenderName(notificationTx.senderName, smsDetails.senderName)
        val mergedUtr = notificationTx.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }
            ?: smsDetails.utr.trim()
        return notificationTx.copy(
            senderName = mergedSender,
            upiRefNumber = mergedUtr,
        )
    }

    fun matchSmsCandidateDetails(
        txAmount: Double?,
        txSender: String?,
        smsBody: String,
    ): SmsMatchDetails? {
        if ((txAmount == null) || (txAmount <= 0.0)) return null
        val smsAmount = TransactionParser.extractAmount(smsBody) ?: return null
        if (abs(smsAmount - txAmount) >= 0.01) return null

        val smsUtr = TransactionParser.extractUtr(smsBody) ?: return null
        val smsSender = TransactionParser.extractSender(smsBody)

        if (!areSendersCompatible(txSender, smsSender) && !matchesSender(txSender, smsBody)) {
            return null
        }

        return SmsMatchDetails(utr = smsUtr, senderName = smsSender)
    }

    fun areSendersCompatible(senderA: String?, senderB: String?): Boolean {
        val cleanedA = TransactionParser.cleanSenderName(senderA)
        val cleanedB = TransactionParser.cleanSenderName(senderB)
        if (isGenericSender(cleanedA) || isGenericSender(cleanedB)) return true
        val normA = normalizeForMatch(cleanedA)
        val normB = normalizeForMatch(cleanedB)
        if (normA.contains(normB) || normB.contains(normA)) return true
        val tokensA = normA.split(' ').asSequence().filter { it.length >= 2 }.toSet()
        val tokensB = normB.split(' ').asSequence().filter { it.length >= 2 }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return true
        if (tokensA.all { it in tokensB } || tokensB.all { it in tokensA }) return true

        val firstA = tokensA.first()
        val firstB = tokensB.first()
        return (firstA == firstB) && (firstA.length >= 3)
    }

    fun matchesSender(txSender: String?, smsBody: String): Boolean {
        val cleanedTxSender = TransactionParser.cleanSenderName(txSender)
        if (isGenericSender(cleanedTxSender)) return true
        val expected = normalizeForMatch(cleanedTxSender)

        val normalizedBody = normalizeForMatch(smsBody)
        if (normalizedBody.contains(expected)) return true

        val smsExtractedSender = TransactionParser.extractSender(smsBody)
        if (areSendersCompatible(cleanedTxSender, smsExtractedSender)) {
            return true
        }

        val tokens = expected.split(' ').filter { it.length >= 2 }
        if (tokens.isEmpty()) return false
        val bodyWords = normalizedBody.split(' ').toSet()
        return tokens.all { it in bodyWords }
    }

    /**
     * Allows Indian DLT / short alphanumeric transactional bank sender IDs (e.g. "AD-HDFCBK",
     * "VK-SBIUPI", "HDFCBK") while rejecting personal 10+ digit mobile numbers or E.164 numbers.
     */
    fun isAllowedSmsSender(senderAddress: String?): Boolean {
        val raw = senderAddress?.trim().orEmpty()
        if (raw.isEmpty() || raw.startsWith("+")) return false

        val compact = raw.replace(COMPACT_SEPARATORS_REGEX, "")
        if (compact.isEmpty() || compact.all { it.isDigit() }) return false

        val letterCount = raw.count { (it in 'A'..'Z') || (it in 'a'..'z') }
        val digitCount = raw.count { it in '0'..'9' }
        return (letterCount >= 2) &&
            (digitCount < 10) &&
            (DLT_SENDER_REGEX.matches(raw) || ALPHA_SENDER_REGEX.matches(raw))
    }

    private fun normalizeForMatch(input: String): String {
        return input
            .lowercase()
            .replace(NON_ALNUM_REGEX, " ")
            .trim()
    }
}
