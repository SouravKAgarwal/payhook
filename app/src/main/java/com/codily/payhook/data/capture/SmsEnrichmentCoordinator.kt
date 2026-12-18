package com.codily.payhook.data.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import com.codily.payhook.core.common.BoundedTtlCache
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.capture.SmsMatchDetails
import com.codily.payhook.domain.capture.SmsMatcherRules
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Coordinates immediate capture and cross-source UTR/sender enrichment between
 * payment app notifications and bank credit SMS messages without artificial hold timers.
 */
@Singleton
class SmsEnrichmentCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val preferencesRepository: PreferencesRepository,
    private val captureCoordinator: PaymentCaptureCoordinator,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) {
    companion object {
        private const val TAG = "SmsEnrichment"
        private const val LOG_CATEGORY_CAPTURE = "CAPTURE"
        private const val DEDUP_CACHE_CAPACITY = 50
        private const val DEDUP_WINDOW_MS = 60_000L
        private const val RECENT_SMS_CAPACITY = 50
        private const val RECENT_SMS_TTL_MS = 5 * 60_000L
        private const val SMS_INBOX_LOOKBACK_MS = 120_000L
        private const val SMS_INBOX_LOOKAHEAD_MS = 60_000L
        private const val MAX_INBOX_ROWS = 25
    }

    private data class RecentSmsEntry(
        val body: String,
        val timestampMillis: Long,
    )

    private val recentNotificationCache = BoundedTtlCache<String>(
        maxEntries = DEDUP_CACHE_CAPACITY,
        ttlMillis = DEDUP_WINDOW_MS,
    )
    private val recentSmsCache = BoundedTtlCache<String>(
        maxEntries = DEDUP_CACHE_CAPACITY,
        ttlMillis = DEDUP_WINDOW_MS,
    )
    private val smsLock = Any()
    private val recentSmsEntries = ArrayDeque<RecentSmsEntry>(RECENT_SMS_CAPACITY)

    fun onNotificationPayment(transaction: TransactionData, postTimeMillis: Long) {
        val dedupKey = buildNotificationDedupKey(transaction)
        if (!recentNotificationCache.putIfAbsentOrExpired(dedupKey)) {
            PayHookDiagnosticsLogger.log(
                severity = DiagnosticSeverity.DEBUG,
                category = LOG_CATEGORY_CAPTURE,
                message = "Skipped duplicate notification from ${transaction.sourceApp}",
            )
            return
        }

        appScope.launch(ioDispatcher) {
            val enriched = if (transaction.upiRefNumber.isNullOrBlank()) {
                val match = findMatchingSms(
                    amount = transaction.amount,
                    senderName = transaction.senderName,
                    postTimeMillis = postTimeMillis,
                )
                if (match != null) {
                    SmsMatcherRules.mergeNotificationWithSms(transaction, match)
                } else {
                    transaction
                }
            } else {
                transaction
            }
            captureCoordinator.captureAndSyncFromIo(enriched)
        }
    }

    /**
     * Synchronously processes a bank credit SMS on the caller's background dispatcher.
     */
    fun processIncomingSmsFromIo(
        body: String,
        timestampMillis: Long,
        senderAddress: String?,
    ) {
        val parsed = prepareIncomingSms(
            body = body,
            timestampMillis = timestampMillis,
            senderAddress = senderAddress,
        ) ?: return
        captureCoordinator.captureFromIo(parsed)
    }

    /**
     * Processes a bank credit SMS and awaits RTDB sync completion within a bounded window
     * (used by [com.codily.payhook.SmsReceiver] inside `goAsync()`).
     */
    suspend fun processIncomingSmsAndAwaitSyncFromIo(
        body: String,
        timestampMillis: Long,
        senderAddress: String?,
    ) {
        val parsed = prepareIncomingSms(
            body = body,
            timestampMillis = timestampMillis,
            senderAddress = senderAddress,
        ) ?: return
        captureCoordinator.captureAndSyncFromIo(parsed)
    }

    private fun prepareIncomingSms(
        body: String,
        timestampMillis: Long,
        senderAddress: String?,
    ): TransactionData? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null

        if (preferencesRepository.isSmsAntiSpoofEnabled() &&
            !SmsMatcherRules.isAllowedSmsSender(senderAddress)
        ) {
            PayHookDiagnosticsLogger.log(
                severity = DiagnosticSeverity.INFO,
                category = LOG_CATEGORY_CAPTURE,
                message = "Rejected SMS from untrusted sender header",
            )
            return null
        }

        val amountMinor = TransactionParser.extractAmountMinor(trimmed)
        val utr = TransactionParser.extractUtr(trimmed)
        val dedupKey = "${amountMinor ?: 0L}:${utr.orEmpty()}:${trimmed.hashCode()}"
        if (!recentSmsCache.putIfAbsentOrExpired(dedupKey)) {
            return null
        }

        if ((amountMinor != null) && (utr != null)) {
            recordRecentSms(trimmed, timestampMillis)
        }

        if (!preferencesRepository.isBankSmsEnabled() ||
            !preferencesRepository.canListenForPayments() ||
            preferencesRepository.isListenerPaused()
        ) {
            return null
        }

        return TransactionParser.parseCreditSms(trimmed, timestampMillis)
    }

    private fun recordRecentSms(body: String, timestampMillis: Long) {
        val cutoff = System.currentTimeMillis() - RECENT_SMS_TTL_MS
        synchronized(smsLock) {
            while (recentSmsEntries.isNotEmpty() && (recentSmsEntries.first().timestampMillis < cutoff)) {
                recentSmsEntries.removeFirst()
            }
            if (recentSmsEntries.size >= RECENT_SMS_CAPACITY) {
                recentSmsEntries.removeFirst()
            }
            recentSmsEntries.addLast(RecentSmsEntry(body = body, timestampMillis = timestampMillis))
        }
    }

    private fun findMatchingSms(
        amount: Double?,
        senderName: String?,
        postTimeMillis: Long,
    ): SmsMatchDetails? {
        if ((amount == null) || (amount <= 0.0)) return null
        val cutoff = postTimeMillis - RECENT_SMS_TTL_MS
        val snapshot: List<RecentSmsEntry> = synchronized(smsLock) {
            while (recentSmsEntries.isNotEmpty() && (recentSmsEntries.first().timestampMillis < cutoff)) {
                recentSmsEntries.removeFirst()
            }
            recentSmsEntries.toList()
        }

        for (entry in snapshot.asReversed()) {
            val match = SmsMatcherRules.matchSmsCandidateDetails(
                txAmount = amount,
                txSender = senderName,
                smsBody = entry.body,
            )
            if (match != null) return match
        }

        return queryInboxForMatch(
            amount = amount,
            senderName = senderName,
            postTimeMillis = postTimeMillis,
        )
    }

    private fun queryInboxForMatch(
        amount: Double,
        senderName: String?,
        postTimeMillis: Long,
    ): SmsMatchDetails? {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.READ_SMS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return null
        }
        val minTs = postTimeMillis - SMS_INBOX_LOOKBACK_MS
        val maxTs = postTimeMillis + SMS_INBOX_LOOKAHEAD_MS
        val antiSpoofEnabled = preferencesRepository.isSmsAntiSpoofEnabled()

        return try {
            context.contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                "${Telephony.Sms.DATE} BETWEEN ? AND ?",
                arrayOf(minTs.toString(), maxTs.toString()),
                "${Telephony.Sms.DATE} DESC",
            )?.use { cursor ->
                val addressIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
                val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
                var checked = 0
                while (cursor.moveToNext() && (checked < MAX_INBOX_ROWS)) {
                    checked++
                    val address = if (addressIdx >= 0) cursor.getString(addressIdx) else null
                    if (antiSpoofEnabled && !SmsMatcherRules.isAllowedSmsSender(address)) {
                        continue
                    }
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx) else null
                    if (body.isNullOrBlank()) continue
                    val match = SmsMatcherRules.matchSmsCandidateDetails(
                        txAmount = amount,
                        txSender = senderName,
                        smsBody = body,
                    )
                    if (match != null) {
                        return match
                    }
                }
                null
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "READ_SMS permission denied during inbox lookup", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "SMS inbox lookup failed", e)
            null
        }
    }

    private fun buildNotificationDedupKey(tx: TransactionData): String {
        val minor = tx.resolvedAmountMinor()
        val utr = tx.upiRefNumber?.trim().orEmpty().uppercase()
        val sender = tx.senderName?.trim().orEmpty().lowercase()
        val rawHash = tx.rawMessage.trim().take(80).hashCode()
        return "${tx.sourceApp}:$minor:$utr:$sender:$rawHash"
    }
}
