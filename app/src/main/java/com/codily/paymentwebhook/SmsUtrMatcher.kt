package com.codily.paymentwebhook

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.math.abs

object SmsUtrMatcher {
    private const val TAG = "SmsUtrMatcher"
    private const val MATCH_WINDOW_MS = 3 * 60 * 1000L
    private const val CACHE_MAX_AGE_MS = 5 * 60 * 1000L
    private const val SMS_DEDUP_WINDOW_MS = 60 * 1000L
    private const val LIVE_WAIT_TIMEOUT_MS = 8_000L
    private const val STANDALONE_SMS_DELAY_MS = 8_000L
    private const val MAX_CACHE_SIZE = 50

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    internal data class SmsMatchDetails(
        val utr: String,
        val senderName: String?
    )

    private class CachedSms(
        val body: String,
        val utr: String,
        val timestampMillis: Long,
        @Volatile var consumedByNotification: Boolean = false
    )

    private data class PendingWaiter(
        val amount: Double?,
        val senderName: String?,
        val deferred: CompletableDeferred<SmsMatchDetails?> = CompletableDeferred()
    )

    private val recentSms = CopyOnWriteArrayList<CachedSms>()
    private val waiters = CopyOnWriteArrayList<PendingWaiter>()
    private val recentSmsKeys = ConcurrentHashMap<String, Long>()

    /**
     * Called by SmsReceiver or KeepAliveService's SMS ContentObserver when a new SMS arrives.
     * 1) Caches the SMS and resolves any waiting Paytm notification matching amount (+ sender if known).
     * 2) If it is a standalone bank/UPI credit SMS with a UTR and no Paytm notification
     *    claims it within the grace window, forwards it (still merging with DB if Paytm arrived).
     */
    fun onSmsReceived(context: Context, body: String, timestampMillis: Long) {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return

        val utr = TransactionParser.extractUtr(trimmed) ?: return
        val amount = TransactionParser.extractAmount(trimmed) ?: return

        val now = System.currentTimeMillis()
        val dedupKey = "$utr|$amount"
        if (recentSmsKeys.size > MAX_CACHE_SIZE) {
            recentSmsKeys.entries.removeIf { (_, ts) -> (now - ts) > CACHE_MAX_AGE_MS }
        }
        val prevSeen = recentSmsKeys.putIfAbsent(dedupKey, now)
        if (prevSeen != null && (now - prevSeen) < SMS_DEDUP_WINDOW_MS) {
            return
        }
        recentSmsKeys[dedupKey] = now

        val entry = CachedSms(trimmed, utr, timestampMillis)
        recentSms.add(0, entry)
        if (recentSms.size > MAX_CACHE_SIZE) {
            recentSms.removeIf { (now - it.timestampMillis) > CACHE_MAX_AGE_MS }
        }

        for (waiter in waiters) {
            val matched = matchSmsCandidateDetails(waiter.amount, waiter.senderName, trimmed)
            if (matched != null) {
                entry.consumedByNotification = true
                waiter.deferred.complete(matched)
            }
        }

        val creditTx = TransactionParser.parseCreditSms(trimmed, timestampMillis) ?: return
        val appContext = context.applicationContext
        scope.launch {
            delay(STANDALONE_SMS_DELAY_MS)
            if (!entry.consumedByNotification) {
                entry.consumedByNotification = true
                Log.d(TAG, "Sending standalone credit SMS webhook (or merging with recent Paytm entry)")
                WebhookSender.sendTransaction(appContext, creditTx)
            }
        }
    }

    /**
     * Enqueues a parsed Paytm transaction after merging any missing UTR and/or sender name
     * from a matching SMS (same amount & compatible/missing sender), keeping Paytm's source_app,
     * title, date, and raw_message intact so SMS + Paytm never create duplicate rows.
     */
    fun enqueueWithSmsEnrichment(
        context: Context,
        transaction: TransactionData,
        postTimeMillis: Long
    ) {
        val appContext = context.applicationContext
        val needsEnrichment = transaction.upiRefNumber.isNullOrBlank() || transaction.senderName.isNullOrBlank()

        if (!needsEnrichment) {
            markMatchingSmsConsumed(transaction, postTimeMillis)
            WebhookSender.sendTransaction(appContext, transaction)
            return
        }

        scope.launch {
            var resolved = findDetailsInCacheOrInbox(appContext, transaction, postTimeMillis)

            if (resolved == null && hasAnySmsPermission(appContext)) {
                val waiter = PendingWaiter(transaction.amount, transaction.senderName)
                waiters.add(waiter)
                try {
                    resolved = withTimeoutOrNull(LIVE_WAIT_TIMEOUT_MS) {
                        waiter.deferred.await()
                    }
                } finally {
                    waiters.remove(waiter)
                }

                if (resolved == null) {
                    resolved = findDetailsInCacheOrInbox(appContext, transaction, postTimeMillis)
                }
            }

            val finalTx = if (resolved != null) {
                Log.d(TAG, "Merged Paytm notification with SMS UTR/sender")
                mergePaytmWithSms(transaction, resolved)
            } else {
                transaction
            }

            WebhookSender.sendTransaction(appContext, finalTx)
        }
    }

    internal fun mergePaytmWithSms(
        paytmTx: TransactionData,
        smsDetails: SmsMatchDetails
    ): TransactionData {
        return paytmTx.copy(
            senderName = paytmTx.senderName?.takeIf { it.isNotBlank() } ?: smsDetails.senderName,
            upiRefNumber = paytmTx.upiRefNumber?.takeIf { it.isNotBlank() } ?: smsDetails.utr
        )
    }

    private fun markMatchingSmsConsumed(tx: TransactionData, postTimeMillis: Long) {
        val minTime = postTimeMillis - MATCH_WINDOW_MS
        val maxTime = postTimeMillis + MATCH_WINDOW_MS
        for (sms in recentSms) {
            if (sms.timestampMillis !in minTime..maxTime) continue
            if (sms.utr.equals(tx.upiRefNumber, ignoreCase = true) ||
                matchSmsCandidateDetails(tx.amount, tx.senderName, sms.body) != null
            ) {
                sms.consumedByNotification = true
            }
        }
    }

    private fun findDetailsInCacheOrInbox(
        context: Context,
        tx: TransactionData,
        postTimeMillis: Long
    ): SmsMatchDetails? {
        val minTime = postTimeMillis - MATCH_WINDOW_MS
        val maxTime = postTimeMillis + MATCH_WINDOW_MS

        for (sms in recentSms) {
            if (sms.timestampMillis in minTime..maxTime) {
                val details = matchSmsCandidateDetails(tx.amount, tx.senderName, sms.body)
                if (details != null) {
                    sms.consumedByNotification = true
                    return details
                }
            }
        }

        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }

        return try {
            val cutoff = postTimeMillis - MATCH_WINDOW_MS
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} >= ?",
                arrayOf(cutoff.toString()),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                var checked = 0
                while (cursor.moveToNext() && checked < 25) {
                    checked++
                    val body = cursor.getString(0) ?: continue
                    val details = matchSmsCandidateDetails(tx.amount, tx.senderName, body)
                    if (details != null) {
                        recentSms.firstOrNull { it.body == body }?.consumedByNotification = true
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

        // If Paytm notification omitted sender ("Unknown"), match by amount + time window so we can fill sender & UTR
        if (!txSender.isNullOrBlank() && !matchesSender(txSender, smsBody)) {
            return null
        }

        return SmsMatchDetails(utr = smsUtr, senderName = smsSender)
    }

    internal fun areSendersCompatible(senderA: String?, senderB: String?): Boolean {
        val normA = normalizeForMatch(senderA ?: "")
        val normB = normalizeForMatch(senderB ?: "")
        if (normA.isEmpty() || normB.isEmpty()) return true
        if (normA.contains(normB) || normB.contains(normA)) return true
        val tokensA = normA.split(' ').filter { it.length >= 2 }.toSet()
        val tokensB = normB.split(' ').filter { it.length >= 2 }.toSet()
        if (tokensA.isEmpty() || tokensB.isEmpty()) return true
        return tokensA.all { it in tokensB } || tokensB.all { it in tokensA }
    }

    internal fun matchesSender(txSender: String?, smsBody: String): Boolean {
        val expected = normalizeForMatch(txSender ?: return true)
        if (expected.isBlank()) return true

        val normalizedBody = normalizeForMatch(smsBody)
        if (normalizedBody.contains(expected)) return true

        val smsExtractedSender = TransactionParser.extractSender(smsBody)?.let(::normalizeForMatch)
        if (smsExtractedSender != null &&
            (smsExtractedSender.contains(expected) || expected.contains(smsExtractedSender))
        ) {
            return true
        }

        val tokens = expected.split(' ').filter { it.length >= 2 }
        if (tokens.isEmpty()) return false
        val bodyWords = normalizedBody.split(' ').toSet()
        return tokens.all { it in bodyWords }
    }

    private fun normalizeForMatch(input: String): String {
        return input
            .lowercase()
            .replace(Regex("""[^a-z0-9]+"""), " ")
            .trim()
    }

    private fun hasAnySmsPermission(context: Context): Boolean {
        val receiveGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECEIVE_SMS
        ) == PackageManager.PERMISSION_GRANTED
        val readGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
        return receiveGranted || readGranted
    }
}
