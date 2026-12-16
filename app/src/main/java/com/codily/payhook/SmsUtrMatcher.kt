package com.codily.payhook

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.time.Duration.Companion.milliseconds

object SmsUtrMatcher {
    private const val TAG = "SmsUtrMatcher"

    // 18-second buffer for UTR-less Paytm notifications waiting for delayed bank SMS
    internal const val PAYTM_MERGE_BUFFER_MS = 18_000L

    // Lookback when checking if SMS arrived before Paytm notification
    internal const val SMS_LOOKBACK_WINDOW_MS = 120_000L

    // Lookback for retroactive DB deduplication/merging (3 minutes)
    internal const val LATE_MERGE_WINDOW_MS = 180_000L

    // Short grace period when standalone SMS arrives first, in case Paytm notification is right behind
    private const val STANDALONE_SMS_DELAY_MS = 8_000L
    private const val CACHE_MAX_AGE_MS = 5 * 60 * 1000L
    private const val SMS_DEDUP_WINDOW_MS = 60 * 1000L
    private const val MAX_CACHE_SIZE = 50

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

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val bufferLock = Any()

    internal data class SmsMatchDetails(
        val utr: String,
        val senderName: String?
    )

    private class CachedSms(
        val body: String,
        val utr: String,
        val amount: Double,
        val senderName: String?,
        val timestampMillis: Long,
        var consumedByNotification: Boolean = false,
        var standaloneJob: Job? = null
    )

    private class PendingPaytmEntry(
        val amount: Double,
        var transaction: TransactionData,
        val postTimeMillis: Long,
        var consumed: Boolean = false,
        var timerJob: Job? = null
    )

    private val recentSms = ArrayList<CachedSms>()
    private val pendingPaytmBuffer = ArrayList<PendingPaytmEntry>()
    private val recentSmsKeys = ConcurrentHashMap<String, Long>()

    /**
     * Called by SmsReceiver when a new SMS arrives.
     * Pipeline:
     * 1) Deduplicate raw SMS callbacks and check storage strictly by 12-digit UTR.
     * 2) Check the pending 18s Paytm merge buffer for an exact amount match; if found, cancel
     *    the timer, merge into ONE transaction with UTR + fuller sender name, and capture/sync ONCE.
     * 3) Otherwise, parse credit SMS: if a UTR-less Paytm row is already in Recent Transactions
     *    from the last 180s, update it in-place immediately; else hold briefly for an incoming
     *    Paytm notification before flushing as standalone SMS.
     */
    fun onSmsReceived(
        context: Context,
        body: String,
        timestampMillis: Long,
        senderAddress: String? = null
    ) {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return

        if ((senderAddress != null) &&
            SecurePrefs.isSmsAntiSpoofEnabled(context) &&
            !isAllowedSmsSender(senderAddress)
        ) {
            Log.d(TAG, "Blocked SMS from non-transactional sender")
            return
        }

        val utr = TransactionParser.extractUtr(trimmed) ?: return
        val amount = TransactionParser.extractAmount(trimmed) ?: return
        val smsSender = TransactionParser.extractSender(trimmed)

        val now = System.currentTimeMillis()
        val dedupKey = "$utr|$amount"
        if (recentSmsKeys.size >= MAX_CACHE_SIZE) {
            recentSmsKeys.entries.removeIf { (_, ts) -> (now - ts) > CACHE_MAX_AGE_MS }
            if (recentSmsKeys.size >= MAX_CACHE_SIZE) {
                val toEvict = (recentSmsKeys.size - (MAX_CACHE_SIZE / 2)).coerceAtLeast(1)
                recentSmsKeys.entries
                    .sortedBy { it.value }
                    .take(toEvict)
                    .forEach { recentSmsKeys.remove(it.key) }
            }
        }
        val prevSeen = recentSmsKeys.putIfAbsent(dedupKey, now)
        if (prevSeen != null && (now - prevSeen) < SMS_DEDUP_WINDOW_MS) {
            return
        }
        recentSmsKeys[dedupKey] = now

        val appContext = context.applicationContext
        scope.launch {
            val db = TransactionQueueDb.getInstance(appContext)

            // Strict deduplication by 12-digit UTR in storage
            if (db.existsByUtr(utr)) {
                Log.d(TAG, "Ignoring SMS with duplicate UTR already in storage")
                return@launch
            }

            // 1) Check pending 18s Paytm merge buffer
            var mergedFromBuffer: TransactionData? = null
            var cachedEntry: CachedSms? = null

            synchronized(bufferLock) {
                pruneExpiredCachesLocked(now)
                val pending = pendingPaytmBuffer.firstOrNull { entry ->
                    !entry.consumed &&
                        abs(entry.amount - amount) < 0.01 &&
                        areSendersCompatible(entry.transaction.senderName, smsSender)
                }
                if (pending != null) {
                    pending.consumed = true
                    pending.timerJob?.cancel()
                    pendingPaytmBuffer.remove(pending)
                    mergedFromBuffer = mergePaytmWithSms(
                        pending.transaction,
                        SmsMatchDetails(utr = utr, senderName = smsSender)
                    )
                } else {
                    cachedEntry = CachedSms(
                        body = trimmed,
                        utr = utr,
                        amount = amount,
                        senderName = smsSender,
                        timestampMillis = timestampMillis
                    ).also { recentSms.add(0, it) }
                }
            }

            val merged = mergedFromBuffer
            if (merged != null) {
                Log.d(TAG, "Merged pending 18s Paytm notification with incoming SMS UTR")
                PaymentCaptureManager.captureTransactionFromIo(appContext, merged)
                return@launch
            }

            // 2) No buffered Paytm alert matched; evaluate credit SMS for DB merge or standalone send
            val creditTx = TransactionParser.parseCreditSms(trimmed, timestampMillis) ?: return@launch
            val entry = cachedEntry ?: return@launch

            if (db.hasRecentMissingUtrMatch(creditTx.resolvedAmountMinor(), creditTx.senderName, LATE_MERGE_WINDOW_MS)) {
                val shouldSendNow = synchronized(bufferLock) {
                    if (entry.consumedByNotification) {
                        false
                    } else {
                        entry.consumedByNotification = true
                        true
                    }
                }
                if (shouldSendNow) {
                    Log.d(TAG, "Late SMS matched existing UTR-less Paytm row; updating in-place")
                    PaymentCaptureManager.captureTransactionFromIo(appContext, creditTx)
                }
                return@launch
            }

            // Wait briefly in case a Paytm notification arrives right after the SMS
            val job = scope.launch {
                delay(STANDALONE_SMS_DELAY_MS.milliseconds)
                val shouldFlush = synchronized(bufferLock) {
                    if (entry.consumedByNotification) {
                        false
                    } else {
                        entry.consumedByNotification = true
                        true
                    }
                }
                if (shouldFlush) {
                    Log.d(TAG, "Flushing standalone credit SMS (or merging into recent DB row)")
                    PaymentCaptureManager.captureTransactionFromIo(appContext, creditTx)
                }
            }
            synchronized(bufferLock) {
                if (entry.consumedByNotification) {
                    job.cancel()
                } else {
                    entry.standaloneJob = job
                }
            }
        }
    }

    /**
     * Enqueues a parsed Paytm transaction using the 2-way merge & 18s buffer pipeline:
     * - If Paytm notification already has a 12-digit UTR: claim any matching cached SMS and send
     *   (DB still strictly deduplicates by UTR).
     * - If Paytm notification has NO UTR:
     *   1) Check if a matching SMS (exact amount) already arrived in the last 120s (in-memory
     *      cache, SQLite DB, or SMS Inbox). If already in DB, enrich sender if cleaner and drop
     *      the duplicate; if in cache/inbox, merge into ONE transaction and capture/sync ONCE.
     *   2) Otherwise hold in the 18-second pending merge buffer waiting for bank SMS.
     */
    fun enqueueWithSmsEnrichment(
        context: Context,
        transaction: TransactionData,
        postTimeMillis: Long
    ) {
        val appContext = context.applicationContext
        val cleanedSender = cleanSenderName(transaction.senderName).ifEmpty { null }
        val sanitizedTx = if (cleanedSender == transaction.senderName) {
            transaction
        } else {
            transaction.copy(senderName = cleanedSender)
        }

        if (!sanitizedTx.upiRefNumber.isNullOrBlank()) {
            scope.launch {
                val db = TransactionQueueDb.getInstance(appContext)
                synchronized(bufferLock) {
                    markMatchingSmsConsumedLocked(sanitizedTx, postTimeMillis)
                }
                if (db.existsByUtr(sanitizedTx.upiRefNumber)) {
                    if (db.enrichSenderByUtrIfBetter(sanitizedTx.upiRefNumber, sanitizedTx.senderName)) {
                        PaymentCaptureManager.notifyDataChanged()
                    }
                    Log.d(TAG, "Ignored duplicate Paytm notification matching existing UTR")
                    return@launch
                }
                PaymentCaptureManager.captureTransactionFromIo(appContext, sanitizedTx)
            }
            return
        }

        val amount = sanitizedTx.amount
        if (amount == null || amount <= 0.0) {
            PaymentCaptureManager.captureTransaction(appContext, sanitizedTx)
            return
        }

        scope.launch {
            val db = TransactionQueueDb.getInstance(appContext)

            // Step 1a: Check in-memory recentSms (last 120s) before hitting DB/Inbox
            val matchedCached = claimMatchingCachedSms(amount, sanitizedTx.senderName, postTimeMillis)
            if (matchedCached != null) {
                val merged = mergePaytmWithSms(sanitizedTx, matchedCached)
                Log.d(TAG, "Merged UTR-less Paytm alert with cached SMS from last 120s")
                PaymentCaptureManager.captureTransactionFromIo(appContext, merged)
                return@launch
            }

            // Step 1b: Check if an SMS transaction with exact same amount already exists in DB (last 120s)
            if (db.findAndEnrichStandaloneSmsMatch(sanitizedTx, SMS_LOOKBACK_WINDOW_MS)) {
                Log.d(TAG, "Dropped duplicate UTR-less Paytm alert; SMS already stored in last 120s")
                PaymentCaptureManager.notifyDataChanged()
                return@launch
            }

            // Step 1c: Check SMS Inbox (last 120s) in case SMS arrived before service/receiver observed it
            val inboxMatch = findMatchingInboxSms(appContext, amount, sanitizedTx.senderName, postTimeMillis)
            if (inboxMatch != null) {
                if (db.existsByUtr(inboxMatch.utr)) {
                    if (db.enrichSenderByUtrIfBetter(inboxMatch.utr, sanitizedTx.senderName)) {
                        PaymentCaptureManager.notifyDataChanged()
                    }
                    Log.d(TAG, "Dropped duplicate UTR-less Paytm alert; inbox SMS UTR already stored")
                    return@launch
                }
                val merged = mergePaytmWithSms(sanitizedTx, inboxMatch)
                Log.d(TAG, "Merged UTR-less Paytm alert with recent inbox SMS")
                PaymentCaptureManager.captureTransactionFromIo(appContext, merged)
                return@launch
            }

            // Step 2: Buffer UTR-less Paytm notification for 18 seconds waiting for bank SMS
            val now = System.currentTimeMillis()
            val pendingEntry = synchronized(bufferLock) {
                pruneExpiredCachesLocked(now)
                val existingBuffered = pendingPaytmBuffer.firstOrNull { entry ->
                    !entry.consumed &&
                        abs(entry.amount - amount) < 0.01 &&
                        areSendersCompatible(entry.transaction.senderName, sanitizedTx.senderName)
                }
                if (existingBuffered != null) {
                    val betterSender = chooseCleanerSenderName(
                        sanitizedTx.senderName,
                        existingBuffered.transaction.senderName
                    )
                    if (!betterSender.isNullOrBlank()) {
                        existingBuffered.transaction = existingBuffered.transaction.copy(
                            senderName = betterSender
                        )
                    }
                    null
                } else {
                    PendingPaytmEntry(
                        amount = amount,
                        transaction = sanitizedTx,
                        postTimeMillis = postTimeMillis
                    ).also { pendingPaytmBuffer.add(it) }
                }
            } ?: return@launch

            val timerJob = scope.launch {
                delay(PAYTM_MERGE_BUFFER_MS.milliseconds)
                val flushedTx = synchronized(bufferLock) {
                    if (pendingEntry.consumed) {
                        null
                    } else {
                        pendingEntry.consumed = true
                        pendingPaytmBuffer.remove(pendingEntry)
                        pendingEntry.transaction
                    }
                } ?: return@launch

                // Final safety check against DB/cache/inbox right at timer expiration
                val lateCached = claimMatchingCachedSms(amount, flushedTx.senderName, pendingEntry.postTimeMillis)
                if (lateCached != null) {
                    PaymentCaptureManager.captureTransactionFromIo(appContext, mergePaytmWithSms(flushedTx, lateCached))
                    return@launch
                }
                if (db.findAndEnrichStandaloneSmsMatch(flushedTx, SMS_LOOKBACK_WINDOW_MS)) {
                    PaymentCaptureManager.notifyDataChanged()
                    return@launch
                }
                val lateInbox = findMatchingInboxSms(appContext, amount, flushedTx.senderName, pendingEntry.postTimeMillis)
                if (lateInbox != null) {
                    if (db.existsByUtr(lateInbox.utr)) {
                        if (db.enrichSenderByUtrIfBetter(lateInbox.utr, flushedTx.senderName)) {
                            PaymentCaptureManager.notifyDataChanged()
                        }
                    } else {
                        PaymentCaptureManager.captureTransactionFromIo(appContext, mergePaytmWithSms(flushedTx, lateInbox))
                    }
                    return@launch
                }

                Log.d(TAG, "18s merge buffer expired without SMS; flushing Paytm alert normally")
                PaymentCaptureManager.captureTransactionFromIo(appContext, flushedTx)
            }

            synchronized(bufferLock) {
                if (pendingEntry.consumed) {
                    timerJob.cancel()
                } else {
                    pendingEntry.timerJob = timerJob
                }
            }
        }
    }

    internal fun mergePaytmWithSms(
        paytmTx: TransactionData,
        smsDetails: SmsMatchDetails
    ): TransactionData {
        val mergedSender = chooseCleanerSenderName(paytmTx.senderName, smsDetails.senderName)
        val mergedUtr = paytmTx.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() } ?: smsDetails.utr.trim()
        return paytmTx.copy(
            senderName = mergedSender,
            upiRefNumber = mergedUtr
        )
    }

    internal fun cleanNonGenericSenderName(raw: String?): String? {
        val cleaned = TransactionParser.cleanSenderName(raw).takeIf { it.isNotEmpty() } ?: return null
        return if (isGenericSender(cleaned)) null else cleaned
    }

    internal fun isGenericSender(raw: String?): Boolean {
        val norm = normalizeForMatch(raw ?: return true)
        return norm.isEmpty() || (norm in GENERIC_SENDERS) || norm.all { it.isDigit() }
    }

    /**
     * Picks the fuller, cleaner sender name between Paytm and SMS (rejecting generic/blank values,
     * preferring non-VPA names over VPAs, more words, and longer cleaned names).
     */
    internal fun chooseCleanerSenderName(paytmSender: String?, smsSender: String?): String? {
        val cleanA = cleanNonGenericSenderName(paytmSender)
        val cleanB = cleanNonGenericSenderName(smsSender)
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

        // Prefer Paytm's mixed-case formatting over ALL-CAPS bank SMS when identical length
        val aHasLower = cleanA.any { it.isLowerCase() }
        val bHasLower = cleanB.any { it.isLowerCase() }
        return if (bHasLower && !aHasLower) cleanB else cleanA
    }

    private fun claimMatchingCachedSms(
        amount: Double,
        txSender: String?,
        postTimeMillis: Long
    ): SmsMatchDetails? {
        val minTime = postTimeMillis - SMS_LOOKBACK_WINDOW_MS
        val maxTime = postTimeMillis + SMS_LOOKBACK_WINDOW_MS
        synchronized(bufferLock) {
            for (sms in recentSms) {
                if (sms.timestampMillis !in minTime..maxTime) continue
                if (abs(sms.amount - amount) >= 0.01) continue
                if (!areSendersCompatible(txSender, sms.senderName)) continue
                sms.consumedByNotification = true
                sms.standaloneJob?.cancel()
                return SmsMatchDetails(utr = sms.utr, senderName = sms.senderName)
            }
        }
        return null
    }

    private fun markMatchingSmsConsumedLocked(tx: TransactionData, postTimeMillis: Long) {
        val minTime = postTimeMillis - SMS_LOOKBACK_WINDOW_MS
        val maxTime = postTimeMillis + SMS_LOOKBACK_WINDOW_MS
        for (sms in recentSms) {
            if (sms.timestampMillis !in minTime..maxTime) continue
            val sameUtr = !tx.upiRefNumber.isNullOrBlank() &&
                sms.utr.equals(tx.upiRefNumber.trim(), ignoreCase = true)
            val sameAmountAndSender = tx.amount != null &&
                abs(sms.amount - tx.amount) < 0.01 &&
                areSendersCompatible(tx.senderName, sms.senderName)
            if (sameUtr || sameAmountAndSender) {
                sms.consumedByNotification = true
                sms.standaloneJob?.cancel()
            }
        }
    }

    private fun findMatchingInboxSms(
        context: Context,
        amount: Double,
        txSender: String?,
        postTimeMillis: Long
    ): SmsMatchDetails? {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        return try {
            val cutoff = postTimeMillis - SMS_LOOKBACK_WINDOW_MS
            val antiSpoofEnabled = SecurePrefs.isSmsAntiSpoofEnabled(context)
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.ADDRESS),
                "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.TYPE} = ?",
                arrayOf(cutoff.toString(), Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                var checked = 0
                while (cursor.moveToNext() && checked < 25) {
                    checked++
                    val body = cursor.getString(0) ?: continue
                    val address = cursor.getString(2)?.trim()
                    if (antiSpoofEnabled && !isAllowedSmsSender(address)) {
                        continue
                    }
                    val details = matchSmsCandidateDetails(amount, txSender, body)
                    if (details != null) {
                        synchronized(bufferLock) {
                            recentSms.firstOrNull { it.body == body }?.let { cached ->
                                cached.consumedByNotification = true
                                cached.standaloneJob?.cancel()
                            }
                        }
                        return details
                    }
                }
                null
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "READ_SMS permission denied while querying inbox", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "Error querying SMS inbox: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun pruneExpiredCachesLocked(nowMillis: Long) {
        if (recentSms.size > MAX_CACHE_SIZE) {
            recentSms.removeIf { (nowMillis - it.timestampMillis) > CACHE_MAX_AGE_MS }
            while (recentSms.size > MAX_CACHE_SIZE) {
                recentSms.removeAt(recentSms.lastIndex)
            }
        }
        if (pendingPaytmBuffer.size > MAX_CACHE_SIZE) {
            pendingPaytmBuffer.removeIf {
                it.consumed || (nowMillis - it.postTimeMillis) > PAYTM_MERGE_BUFFER_MS * 2
            }
            while (pendingPaytmBuffer.size > MAX_CACHE_SIZE) {
                pendingPaytmBuffer.removeAt(0)
            }
        }
    }

    internal fun matchSmsCandidate(
        txAmount: Double?,
        txSender: String?,
        smsBody: String
    ): String? {
        return matchSmsCandidateDetails(txAmount, txSender, smsBody)?.utr
    }

    internal fun matchSmsCandidateDetails(
        txAmount: Double?,
        txSender: String?,
        smsBody: String
    ): SmsMatchDetails? {
        if (txAmount == null || txAmount <= 0.0) return null
        val smsAmount = TransactionParser.extractAmount(smsBody) ?: return null
        if (abs(smsAmount - txAmount) >= 0.01) return null

        val smsUtr = TransactionParser.extractUtr(smsBody) ?: return null
        val smsSender = TransactionParser.extractSender(smsBody)

        if (!areSendersCompatible(txSender, smsSender) && !matchesSender(txSender, smsBody)) {
            return null
        }

        return SmsMatchDetails(utr = smsUtr, senderName = smsSender)
    }

    internal fun areSendersCompatible(senderA: String?, senderB: String?): Boolean {
        val cleanedA = cleanSenderName(senderA)
        val cleanedB = cleanSenderName(senderB)
        if (isGenericSender(cleanedA) || isGenericSender(cleanedB)) return true
        val normA = normalizeForMatch(cleanedA)
        val normB = normalizeForMatch(cleanedB)
        if (normA.contains(normB) || normB.contains(normA)) return true
        val tokensA = normA.split(' ').asSequence().filter { it.length >= 2 }.toSet()
        val tokensB = normB.split(' ').asSequence().filter { it.length >= 2 }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return true
        if (tokensA.all { it in tokensB } || tokensB.all { it in tokensA }) return true

        // Allow truncated last-name initial matches (e.g. "Ananya S" vs "Ananya Sen")
        val firstA = tokensA.first()
        val firstB = tokensB.first()
        return firstA == firstB && firstA.length >= 3
    }

    internal fun matchesSender(txSender: String?, smsBody: String): Boolean {
        val cleanedTxSender = cleanSenderName(txSender)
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

    private val DLT_SENDER_REGEX = Regex("""^[A-Za-z]{2}-[A-Za-z0-9]{3,12}(?:-[A-Za-z])?$""")
    private val ALPHA_SENDER_REGEX = Regex("""^[A-Za-z0-9-]{3,20}$""")

    /**
     * Allows Indian DLT / short alphanumeric transactional bank sender IDs (e.g. "AD-HDFCBK",
     * "VK-SBIUPI", "HDFCBK") while rejecting personal 10+ digit mobile numbers or E.164 numbers
     * (e.g. "+919876543210", "9876543210", "09876543210").
     */
    internal fun isAllowedSmsSender(senderAddress: String?): Boolean {
        val raw = senderAddress?.trim().orEmpty()
        if (raw.isEmpty()) return false
        if (raw.startsWith("+")) return false

        val compact = raw.replace(Regex("""[\s().-]"""), "")
        if (compact.isEmpty() || compact.all { it.isDigit() }) return false

        val letterCount = raw.count { it in 'A'..'Z' || it in 'a'..'z' }
        val digitCount = raw.count { it in '0'..'9' }
        return (letterCount >= 2) &&
            (digitCount < 10) &&
            (DLT_SENDER_REGEX.matches(raw) || ALPHA_SENDER_REGEX.matches(raw))
    }

    private fun normalizeForMatch(input: String): String {
        return input
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
    }
}
