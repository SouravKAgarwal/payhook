package com.codily.payhook.data.capture

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.codily.payhook.MainActivity
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.LatencyMetric
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.Locale
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Dispatches distinct system payment notifications and queued Text-to-Speech announcements.
 *
 * Delivery semantics across process restarts: deduplication state (`seenAlertEventKeys`) is
 * memory-bounded per process. Within a running process, duplicate delivery across `transactions`
 * and enrichment updates is suppressed deterministically. Across a cold restart,
 * initial `SnapshotLoaded` baselines suppress historical notifications while process crashes
 * mid-speech remain at-most-once best-effort.
 */
@Singleton
class PaymentAlertNotifier @Inject constructor(
    @ApplicationContext context: Context,
    private val preferencesRepository: PreferencesRepository,
) {
    companion object {
        private const val TAG = "PaymentAlertNotifier"
        private const val CHANNEL_ID = "payhook_payment_alerts"
        private const val PAYMENT_ALERT_GROUP = "payhook_payments"
        private const val NOTIFICATION_ID_BASE = 2100
        private const val NOTIFICATION_ID_SPAN = 100_000
        private const val MAX_SEEN_KEYS = 1000
        private const val RECENT_ALERT_WINDOW_MS = 120_000L
        private const val BURST_INDIVIDUAL_SPEECH_LIMIT = 8
        private const val MAX_SPEECH_QUEUE = 24

        fun buildNotificationId(eventKey: String): Int {
            val nonNegativeHash = eventKey.hashCode() and 0x7FFFFFFF
            return NOTIFICATION_ID_BASE + (nonNegativeHash % NOTIFICATION_ID_SPAN)
        }

        fun buildNotificationContent(
            context: Context,
            amount: Double,
            senderName: String,
            deviceName: String,
            utr: String?,
        ): Pair<String, String> {
            val formattedAmount = Formatters.formatAmount(amount)
            val cleanSender = senderName.trim().ifEmpty { "Customer" }
            val cleanDevice = deviceName.trim().ifEmpty { context.getString(R.string.app_name) }
            val title = context.getString(R.string.notif_payment_title_fmt, formattedAmount, cleanSender)
            val body = if (!utr.isNullOrBlank()) {
                context.getString(R.string.notif_payment_body_utr_fmt, cleanDevice, utr.trim())
            } else {
                context.getString(R.string.notif_payment_body_fmt, cleanDevice)
            }
            return title to body
        }

        fun buildPaymentSpeechUtterance(amount: Double, senderName: String): String {
            val cleanSender = senderName.trim().ifEmpty { "Unknown" }
            return "Received ${amountToSpokenWords(amount)} from $cleanSender"
        }

        fun buildBurstSummaryUtterance(count: Int, totalAmount: Double): String {
            return "Received $count payments totaling ${amountToSpokenWords(totalAmount)}"
        }

        /**
         * Converts a numeric rupee amount into explicit English words (Indian numbering scale)
         * so TTS speaks "one thousand eight hundred forty rupees" rather than years or trailing digits.
         */
        fun amountToSpokenWords(amount: Double): String {
            if (!amount.isFinite() || (amount <= 0.0)) return "zero rupees"
            val totalPaise = BigDecimal.valueOf(amount)
                .setScale(2, RoundingMode.HALF_UP)
                .movePointRight(2)
                .toBigInteger()
            val hundred = BigInteger.valueOf(100L)
            val rupees = totalPaise.divide(hundred).toLong()
            val paise = totalPaise.mod(hundred).toInt()

            val parts = mutableListOf<String>()
            if (rupees > 0L) {
                val rupeeUnit = if (rupees == 1L) "rupee" else "rupees"
                parts += "${integerToWords(rupees)} $rupeeUnit"
            }
            if (paise > 0) {
                val paiseUnit = if (paise == 1) "paisa" else "paise"
                parts += "${integerToWords(paise.toLong())} $paiseUnit"
            }
            return if (parts.isEmpty()) "zero rupees" else parts.joinToString(" and ")
        }

        private fun integerToWords(value: Long): String {
            if (value == 0L) return "zero"
            val parts = mutableListOf<String>()
            var remaining = value
            if (remaining >= 10_000_000L) {
                val crores = remaining / 10_000_000L
                parts += "${integerToWords(crores)} crore"
                remaining %= 10_000_000L
            }
            if (remaining >= 100_000L) {
                val lakhs = remaining / 100_000L
                parts += "${integerToWords(lakhs)} lakh"
                remaining %= 100_000L
            }
            if (remaining >= 1_000L) {
                val thousands = remaining / 1_000L
                parts += "${belowThousandToWords(thousands.toInt())} thousand"
                remaining %= 1_000L
            }
            if (remaining > 0L) {
                parts += belowThousandToWords(remaining.toInt())
            }
            return parts.joinToString(" ")
        }

        private fun belowThousandToWords(n: Int): String {
            val ones = arrayOf(
                "", "one", "two", "three", "four", "five", "six", "seven", "eight", "nine",
                "ten", "eleven", "twelve", "thirteen", "fourteen", "fifteen", "sixteen",
                "seventeen", "eighteen", "nineteen",
            )
            val tens = arrayOf(
                "", "", "twenty", "thirty", "forty", "fifty", "sixty", "seventy", "eighty", "ninety",
            )
            val parts = mutableListOf<String>()
            val hundreds = n / 100
            if (hundreds > 0) {
                parts += "${ones[hundreds]} hundred"
            }
            val rem = n % 100
            when {
                rem in 1..19 -> parts += ones[rem]
                rem >= 20 -> {
                    val tenWord = tens[rem / 10]
                    val oneRem = rem % 10
                    parts += if (oneRem > 0) "$tenWord ${ones[oneRem]}" else tenWord
                }
            }
            return parts.joinToString(" ")
        }
    }

    private data class QueuedSpeechItem(
        val amount: Double,
        val utterance: String,
    )

    private val appContext = context.applicationContext
    private val seenLock = Any()
    private val seenAlertEventKeys = LinkedHashSet<String>()
    private val speechLock = Any()
    private val pendingSpeechQueue = ArrayDeque<QueuedSpeechItem>(MAX_SPEECH_QUEUE)
    private val utteranceSeq = AtomicLong(0L)

    @Volatile
    private var sharedBaselineReady = false

    internal var nowMillisProvider: () -> Long = System::currentTimeMillis
    private var sessionStartedAtMs: Long = nowMillisProvider()

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false

    // Optional test sink for verifying QUEUE_ADD ordering without Android TTS binder service.
    internal var speechTestSink: ((utterance: String, queueMode: Int, utteranceId: String) -> Unit)? = null

    fun resetBaseline() {
        synchronized(seenLock) {
            sharedBaselineReady = false
            seenAlertEventKeys.clear()
            sessionStartedAtMs = nowMillisProvider()
        }
    }

    fun onSharedFeedEvent(event: RemoteFeedEvent) {
        when (event) {
            is RemoteFeedEvent.SnapshotLoaded -> {
                processRemoteBatch(items = event.items)
            }
            is RemoteFeedEvent.Added -> {
                val item = event.item
                val myDeviceId = preferencesRepository.getDeviceId()
                val now = nowMillisProvider()
                val shouldNotify: Boolean
                synchronized(seenLock) {
                    val added = seenAlertEventKeys.add(item.key)
                    trimSeenKeysLocked()
                    if (!sharedBaselineReady) {
                        shouldNotify = false
                    } else {
                        val isFromOtherDevice = item.deviceId.isNullOrBlank() || (item.deviceId != myDeviceId)
                        val cutoff = maxOf(sessionStartedAtMs - RECENT_ALERT_WINDOW_MS, now - RECENT_ALERT_WINDOW_MS)
                        val isRecent = item.createdAt >= cutoff
                        shouldNotify = added && isFromOtherDevice && isRecent
                    }
                }
                if (shouldNotify) {
                    PipelineMetrics.recordCrossDeviceDeliveryLatency(item.createdAt, now)
                    dispatchRemoteBatch(listOf(item))
                }
            }
            is RemoteFeedEvent.Changed -> {
                // Enrichment/modification never re-announces the payment.
                synchronized(seenLock) {
                    seenAlertEventKeys.add(event.item.key)
                    trimSeenKeysLocked()
                }
            }
            is RemoteFeedEvent.Removed -> Unit
        }
    }

    fun onSharedFeedUpdated(items: List<SharedTransactionItem>) {
        processRemoteBatch(items = items)
    }

    private fun processRemoteBatch(items: List<SharedTransactionItem>) {
        val myDeviceId = preferencesRepository.getDeviceId()
        val now = nowMillisProvider()
        val newlyArrived = mutableListOf<SharedTransactionItem>()

        synchronized(seenLock) {
            if (!sharedBaselineReady) {
                sharedBaselineReady = true
                items.forEach { item -> seenAlertEventKeys.add(item.key) }
                trimSeenKeysLocked()
                return
            }

            val cutoff = maxOf(sessionStartedAtMs - RECENT_ALERT_WINDOW_MS, now - RECENT_ALERT_WINDOW_MS)
            for (item in items) {
                if (seenAlertEventKeys.add(item.key)) {
                    val isFromOtherDevice = item.deviceId.isNullOrBlank() || (item.deviceId != myDeviceId)
                    val isRecent = item.createdAt >= cutoff
                    if (isFromOtherDevice && isRecent) {
                        newlyArrived.add(item)
                    }
                }
            }
            trimSeenKeysLocked()
        }

        if (newlyArrived.isEmpty()) return
        newlyArrived.sortBy { it.createdAt }
        for (item in newlyArrived) {
            PipelineMetrics.recordCrossDeviceDeliveryLatency(item.createdAt, now)
        }
        dispatchRemoteBatch(newlyArrived)
    }

    // No replay: returning to the app must not announce an old payment.
    private val arrivals = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
    val paymentArrivals = arrivals.asSharedFlow()

    private fun dispatchRemoteBatch(items: List<SharedTransactionItem>) {
        if (items.isEmpty()) return
        arrivals.tryEmit("shared_${items.maxBy { it.createdAt }.key}")
        val speakIndividually = items.size <= BURST_INDIVIDUAL_SPEECH_LIMIT
        if (!speakIndividually && preferencesRepository.isSoundboxEnabled()) {
            val totalAmount = items.sumOf { it.amount }
            enqueueSpeechUtterance(
                amount = totalAmount,
                utterance = buildBurstSummaryUtterance(items.size, totalAmount),
            )
        }

        for (item in items) {
            val sender = item.senderName.ifBlank { "Customer" }
            val device = item.deviceName?.takeIf { it.isNotBlank() }
                ?: appContext.getString(R.string.app_name)
            if (speakIndividually && preferencesRepository.isSoundboxEnabled()) {
                enqueueSpeechUtterance(
                    amount = item.amount,
                    utterance = buildPaymentSpeechUtterance(item.amount, sender),
                )
            }
            postPaymentNotification(
                eventKey = item.key,
                amount = item.amount,
                senderName = sender,
                deviceName = device,
                utr = item.upiRefNumber,
            )
            PipelineMetrics.recordStage(PipelineStage.ALERT_DISPATCHED)
        }
    }

    fun onLocalPaymentCaptured(
        record: TransactionRecord,
        monotonicReceivedNanos: Long? = null,
    ) {
        val amount = record.amount ?: return
        val eventKey = record.firebaseKey?.takeIf { it.isNotBlank() } ?: record.id
        synchronized(seenLock) {
            val addedId = seenAlertEventKeys.add(record.id)
            val addedKey = (eventKey == record.id) || seenAlertEventKeys.add(eventKey)
            trimSeenKeysLocked()
            if (!addedId || !addedKey) return
        }

        arrivals.tryEmit("local_${record.id}")
        val sender = record.senderName?.takeIf { it.isNotBlank() } ?: "Customer"
        val device = record.deviceName?.takeIf { it.isNotBlank() } ?: preferencesRepository.getDeviceName()

        if (preferencesRepository.isSoundboxEnabled()) {
            enqueueSpeechUtterance(
                amount = amount,
                utterance = buildPaymentSpeechUtterance(amount, sender),
            )
        }
        postPaymentNotification(
            eventKey = eventKey,
            amount = amount,
            senderName = sender,
            deviceName = device,
            utr = record.upiRefNumber,
        )
        PipelineMetrics.recordStage(PipelineStage.ALERT_DISPATCHED)
        monotonicReceivedNanos?.let { startNanos ->
            PipelineMetrics.recordDurationNanos(
                LatencyMetric.CAPTURE_TO_ALERT,
                PipelineMetrics.monotonicNanos() - startNanos,
            )
        }
    }

    fun warmUpTtsIfEnabled() {
        if (!preferencesRepository.isSoundboxEnabled()) return
        mainHandler.post {
            ensureTtsInitialized()
        }
    }

    fun shutdown() {
        synchronized(speechLock) {
            pendingSpeechQueue.clear()
        }
        mainHandler.post {
            ttsReady = false
            try {
                tts?.stop()
                tts?.shutdown()
            } catch (_: Exception) {
            }
            tts = null
        }
    }

    internal fun getPendingSpeechQueueSnapshot(): List<String> {
        synchronized(speechLock) {
            return pendingSpeechQueue.map { it.utterance }
        }
    }

    private fun ensureTtsInitialized() {
        if (tts != null) return
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    try {
                        tts?.language = Locale.forLanguageTag("en-IN")
                        ttsReady = true
                        drainPendingSpeechQueue()
                    } catch (e: Exception) {
                        ttsReady = false
                        Log.w(TAG, "TTS configuration failed: ${e.javaClass.simpleName}")
                    }
                } else {
                    ttsReady = false
                    synchronized(speechLock) {
                        pendingSpeechQueue.clear()
                    }
                    PayHookDiagnosticsLogger.log(
                        severity = DiagnosticSeverity.WARNING,
                        category = "ALERT",
                        message = "TTS initialization returned status=$status",
                    )
                }
            }
        } catch (e: Exception) {
            ttsReady = false
            Log.w(TAG, "TTS init skipped: ${e.javaClass.simpleName}")
        }
    }

    private fun drainPendingSpeechQueue() {
        val itemsToSpeak: List<QueuedSpeechItem> = synchronized(speechLock) {
            if (pendingSpeechQueue.isEmpty()) return
            pendingSpeechQueue.toList().also { pendingSpeechQueue.clear() }
        }
        val engine = tts ?: return
        for (item in itemsToSpeak) {
            speakSafely(engine, item.utterance)
        }
    }

    private fun enqueueSpeechUtterance(amount: Double, utterance: String) {
        val testSink = speechTestSink
        if (testSink != null) {
            testSink(utterance, TextToSpeech.QUEUE_ADD, "payhook_${utteranceSeq.incrementAndGet()}")
            return
        }

        val readyEngine = if (ttsReady) tts else null
        if (readyEngine != null) {
            mainHandler.post {
                val engine = tts
                if ((engine != null) && ttsReady) {
                    drainPendingSpeechQueue()
                    speakSafely(engine, utterance)
                } else {
                    enqueueToPendingQueue(amount, utterance)
                    ensureTtsInitialized()
                }
            }
        } else {
            enqueueToPendingQueue(amount, utterance)
            mainHandler.post {
                if ((tts != null) && ttsReady) {
                    drainPendingSpeechQueue()
                } else {
                    ensureTtsInitialized()
                }
            }
        }
    }

    private fun enqueueToPendingQueue(amount: Double, utterance: String) {
        synchronized(speechLock) {
            if (pendingSpeechQueue.size >= MAX_SPEECH_QUEUE) {
                // Keep earliest announcements and fold overflow into a trailing summary.
                val overflowTail = mutableListOf<QueuedSpeechItem>()
                while (pendingSpeechQueue.size > BURST_INDIVIDUAL_SPEECH_LIMIT) {
                    overflowTail.add(pendingSpeechQueue.removeLast())
                }
                val count = overflowTail.size + 1
                val totalAmount = overflowTail.sumOf { it.amount } + amount
                pendingSpeechQueue.addLast(
                    QueuedSpeechItem(
                        amount = totalAmount,
                        utterance = buildBurstSummaryUtterance(count, totalAmount),
                    ),
                )
            } else {
                pendingSpeechQueue.addLast(QueuedSpeechItem(amount = amount, utterance = utterance))
            }
        }
    }

    private fun speakSafely(engine: TextToSpeech, utterance: String) {
        try {
            val utteranceId = "payhook_${utteranceSeq.incrementAndGet()}"
            engine.speak(utterance, TextToSpeech.QUEUE_ADD, null, utteranceId)
        } catch (e: Exception) {
            Log.w(TAG, "TTS speak failed: ${e.javaClass.simpleName}")
        }
    }

    private fun postPaymentNotification(
        eventKey: String,
        amount: Double,
        senderName: String,
        deviceName: String,
        utr: String?,
    ) {
        if (!preferencesRepository.isPaymentAlertsEnabled()) return

        if ((Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) &&
            (ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) != PackageManager.PERMISSION_GRANTED)
        ) {
            return
        }

        val manager = appContext.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(manager)

        val notifId = buildNotificationId(eventKey)
        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_TRANSACTIONS)
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            notifId,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val (title, body) = buildNotificationContent(appContext, amount, senderName, deviceName, utr)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setGroup(PAYMENT_ALERT_GROUP)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        manager.notify(notifId, notification)
    }

    private fun ensureChannel(manager: NotificationManager) {
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            appContext.getString(R.string.notif_payment_channel_name),
            NotificationManager.IMPORTANCE_HIGH,
        ).apply {
            description = appContext.getString(R.string.notif_payment_channel_desc)
        }
        manager.createNotificationChannel(channel)
    }

    private fun trimSeenKeysLocked() {
        if (seenAlertEventKeys.size <= MAX_SEEN_KEYS) return
        val targetSize = MAX_SEEN_KEYS / 2
        val iter = seenAlertEventKeys.iterator()
        while ((seenAlertEventKeys.size > targetSize) && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }
}
