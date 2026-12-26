package com.codily.payhook.data.capture

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Telephony
import android.util.Log
import androidx.core.content.ContextCompat
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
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
 * Coordinates fast-path capture of payment notifications and bank credit SMS messages,
 * keeping cross-source SMS inbox enrichment strictly asynchronous off the capture critical path.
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
        private const val RECENT_SMS_CAPACITY = 64
        private const val RECENT_SMS_TTL_MS = 5 * 60_000L
        private const val SMS_INBOX_LOOKBACK_MS = 120_000L
        private const val SMS_INBOX_LOOKAHEAD_MS = 60_000L
        private const val MAX_INBOX_ROWS = 25
    }

    private data class RecentSmsEntry(
        val utr: String,
        val body: String,
        val timestampMillis: Long,
    )

    private val smsLock = Any()
    private val recentSmsEntries = ArrayDeque<RecentSmsEntry>(RECENT_SMS_CAPACITY)

    /**
     * Offloads parsing, durable SQLite commit, and outbox wake-up from `NotificationListenerService`.
     * Never suppresses distinct payments based on amount/sender/text similarity alone.
     */
    fun onNotificationReceived(
        packageName: String,
        sbnKey: String?,
        postTimeMillis: Long,
        notificationWhenMillis: Long,
        title: String,
        body: String,
        sourceEventKey: String,
        monotonicReceivedNanos: Long,
    ) {
        appScope.launch(ioDispatcher) {
            when (
                val parsed = TransactionParser.parseWithDiagnostics(
                    packageName = packageName,
                    title = title,
                    text = body,
                    postTimeMillis = postTimeMillis,
                    sourceEventKey = sourceEventKey,
                    notificationKey = sbnKey,
                    notificationWhenMillis = notificationWhenMillis,
                    monotonicReceivedNanos = monotonicReceivedNanos,
                )
            ) {
                is TransactionParser.ParseOutcome.Rejected -> {
                    PipelineMetrics.recordStage(PipelineStage.PARSE_REJECTED, parsed.reason)
                }
                is TransactionParser.ParseOutcome.Parsed -> {
                    PipelineMetrics.recordStage(PipelineStage.PARSED)
                    handleParsedNotificationOnIo(parsed.data, postTimeMillis)
                }
            }
        }
    }

    fun onNotificationPayment(transaction: TransactionData, postTimeMillis: Long) {
        appScope.launch(ioDispatcher) {
            handleParsedNotificationOnIo(transaction, postTimeMillis)
        }
    }

    private fun handleParsedNotificationOnIo(
        transaction: TransactionData,
        postTimeMillis: Long,
    ) {
        // Fast path: commit and wake outbox immediately without waiting on SMS inbox I/O.
        val memoryEnriched = if (transaction.upiRefNumber.isNullOrBlank()) {
            val inMemoryMatch = findMatchingSmsInMemory(
                amount = transaction.amount,
                senderName = transaction.senderName,
                postTimeMillis = postTimeMillis,
            )
            if (inMemoryMatch != null) {
                SmsMatcherRules.mergeNotificationWithSms(transaction, inMemoryMatch)
            } else {
                transaction
            }
        } else {
            transaction
        }

        val outcome = captureCoordinator.captureFromIo(memoryEnriched) ?: return
        if (outcome.isNewInsert && outcome.record.utr.isNullOrBlank()) {
            appScope.launch(ioDispatcher) {
                val inboxMatch = queryInboxForMatch(
                    amount = outcome.record.amount ?: return@launch,
                    senderName = outcome.record.senderName,
                    postTimeMillis = postTimeMillis,
                ) ?: return@launch
                captureCoordinator.applyAsyncEnrichment(
                    recordId = outcome.record.id,
                    utr = inboxMatch.utr,
                    smsSenderName = inboxMatch.senderName,
                )
            }
        }
    }

    /**
     * Synchronously processes a bank credit SMS on the caller's background dispatcher.
     */
    fun processIncomingSmsFromIo(
        body: String,
        timestampMillis: Long,
        senderAddress: String?,
        monotonicReceivedNanos: Long? = null,
    ) {
        val parsed = prepareIncomingSms(
            body = body,
            timestampMillis = timestampMillis,
            senderAddress = senderAddress,
            monotonicReceivedNanos = monotonicReceivedNanos,
        ) ?: return
        captureCoordinator.captureFromIo(parsed)
    }

    /**
     * Processes a bank credit SMS and awaits bounded RTDB sync completion
     * (used by [com.codily.payhook.SmsReceiver] inside `goAsync()`).
     */
    suspend fun processIncomingSmsAndAwaitSyncFromIo(
        body: String,
        timestampMillis: Long,
        senderAddress: String?,
        monotonicReceivedNanos: Long? = null,
    ) {
        val parsed = prepareIncomingSms(
            body = body,
            timestampMillis = timestampMillis,
            senderAddress = senderAddress,
            monotonicReceivedNanos = monotonicReceivedNanos,
        ) ?: return
        captureCoordinator.captureAndSyncFromIo(parsed)
    }

    private fun prepareIncomingSms(
        body: String,
        timestampMillis: Long,
        senderAddress: String?,
        monotonicReceivedNanos: Long?,
    ): TransactionData? {
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null

        if (preferencesRepository.isSmsAntiSpoofEnabled() &&
            !SmsMatcherRules.isAllowedSmsSender(senderAddress)
        ) {
            PipelineMetrics.recordStage(PipelineStage.PARSE_REJECTED, "SMS_UNTRUSTED_SENDER")
            PayHookDiagnosticsLogger.log(
                severity = DiagnosticSeverity.INFO,
                category = LOG_CATEGORY_CAPTURE,
                message = "Rejected SMS from untrusted sender header",
            )
            return null
        }

        val utr = TransactionParser.extractUtr(trimmed)
        val amountMinor = TransactionParser.extractAmountMinor(trimmed)
        if ((amountMinor != null) && (utr != null)) {
            recordRecentSms(utr = utr, body = trimmed, timestampMillis = timestampMillis)
        }

        if (!preferencesRepository.isBankSmsEnabled() ||
            !preferencesRepository.canListenForPayments() ||
            preferencesRepository.isListenerPaused()
        ) {
            return null
        }

        val sourceEventKey = if (utr != null) {
            "sms:${utr.uppercase()}:${trimmed.hashCode()}"
        } else {
            "sms:${senderAddress.orEmpty()}:$timestampMillis:${trimmed.hashCode()}"
        }

        return when (
            val outcome = TransactionParser.parseCreditSmsWithDiagnostics(
                body = trimmed,
                timestampMillis = timestampMillis,
                sourceEventKey = sourceEventKey,
                monotonicReceivedNanos = monotonicReceivedNanos,
            )
        ) {
            is TransactionParser.ParseOutcome.Rejected -> {
                PipelineMetrics.recordStage(PipelineStage.PARSE_REJECTED, outcome.reason)
                null
            }
            is TransactionParser.ParseOutcome.Parsed -> {
                PipelineMetrics.recordStage(PipelineStage.PARSED)
                outcome.data
            }
        }
    }

    private fun recordRecentSms(utr: String, body: String, timestampMillis: Long) {
        val cutoff = System.currentTimeMillis() - RECENT_SMS_TTL_MS
        synchronized(smsLock) {
            while (recentSmsEntries.isNotEmpty() && (recentSmsEntries.first().timestampMillis < cutoff)) {
                recentSmsEntries.removeFirst()
            }
            if (recentSmsEntries.any { it.utr.equals(utr, ignoreCase = true) && it.body == body }) {
                return
            }
            if (recentSmsEntries.size >= RECENT_SMS_CAPACITY) {
                recentSmsEntries.removeFirst()
            }
            recentSmsEntries.addLast(RecentSmsEntry(utr = utr, body = body, timestampMillis = timestampMillis))
        }
    }

    private fun findMatchingSmsInMemory(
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

        var matched: SmsMatchDetails? = null
        for (entry in snapshot.asReversed()) {
            val candidate = SmsMatcherRules.matchSmsCandidateDetails(
                txAmount = amount,
                txSender = senderName,
                smsBody = entry.body,
            ) ?: continue
            if (matched != null && !matched.utr.equals(candidate.utr, ignoreCase = true)) {
                // Multiple ambiguous SMS candidates in memory; let SQLite reconciliation decide safely.
                return null
            }
            matched = candidate
        }
        return matched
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
                var match: SmsMatchDetails? = null
                while (cursor.moveToNext() && (checked < MAX_INBOX_ROWS)) {
                    checked++
                    val address = if (addressIdx >= 0) cursor.getString(addressIdx) else null
                    if (antiSpoofEnabled && !SmsMatcherRules.isAllowedSmsSender(address)) {
                        continue
                    }
                    val body = if (bodyIdx >= 0) cursor.getString(bodyIdx) else null
                    if (body.isNullOrBlank()) continue
                    val candidate = SmsMatcherRules.matchSmsCandidateDetails(
                        txAmount = amount,
                        txSender = senderName,
                        smsBody = body,
                    ) ?: continue
                    if (match != null && !match.utr.equals(candidate.utr, ignoreCase = true)) {
                        return null
                    }
                    match = candidate
                }
                match
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "READ_SMS permission denied during inbox lookup", e)
            null
        } catch (e: Exception) {
            Log.w(TAG, "SMS inbox lookup failed", e)
            null
        }
    }
}
