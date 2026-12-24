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
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.codily.payhook.MainActivity
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import java.math.BigDecimal
import java.math.BigInteger
import java.math.RoundingMode
import java.util.Locale
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class PaymentAlertNotifier @Inject constructor(
    @ApplicationContext context: Context,
    private val preferencesRepository: PreferencesRepository,
) {
    companion object {
        private const val CHANNEL_ID = "payhook_payment_alerts"
        private const val LATEST_PAYMENT_NOTIF_ID = 2001
        private const val MAX_SEEN_KEYS = 200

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

    private val appContext = context.applicationContext
    private val seenLock = Any()
    private val seenSharedKeys = LinkedHashSet<String>()
    private val seenLocalIds = LinkedHashSet<String>()

    @Volatile
    private var sharedBaselineReady = false

    @Volatile
    private var liveAlertsBaselineReady = false
    private val sessionStartedAtMs = System.currentTimeMillis()

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var tts: TextToSpeech? = null

    @Volatile
    private var ttsReady = false
    private var pendingSpeech: String? = null

    fun resetBaseline() {
        synchronized(seenLock) {
            sharedBaselineReady = false
            liveAlertsBaselineReady = false
            seenSharedKeys.clear()
        }
    }

    fun onSharedFeedUpdated(items: List<SharedTransactionItem>) {
        processRemoteStreamUpdate(items = items, isLiveAlertStream = false)
    }

    fun onLiveAlertsUpdated(items: List<SharedTransactionItem>) {
        processRemoteStreamUpdate(items = items, isLiveAlertStream = true)
    }

    private fun processRemoteStreamUpdate(
        items: List<SharedTransactionItem>,
        isLiveAlertStream: Boolean,
    ) {
        val myDeviceId = preferencesRepository.getDeviceId()
        val newlyArrived = mutableListOf<SharedTransactionItem>()

        synchronized(seenLock) {
            val baselineReady = if (isLiveAlertStream) liveAlertsBaselineReady else sharedBaselineReady
            if (!baselineReady) {
                if (isLiveAlertStream) liveAlertsBaselineReady = true else sharedBaselineReady = true
                items.forEach { item -> seenSharedKeys.add(item.key) }
                trimSetLocked(seenSharedKeys, MAX_SEEN_KEYS)
                return
            }

            for (item in items) {
                if (seenSharedKeys.add(item.key)) {
                    val isFromOtherDevice = item.deviceId.isNullOrBlank() || (item.deviceId != myDeviceId)
                    val isRecent = item.createdAt >= (sessionStartedAtMs - 120_000L)
                    if (isFromOtherDevice && isRecent) {
                        newlyArrived.add(item)
                    }
                }
            }
            trimSetLocked(seenSharedKeys, MAX_SEEN_KEYS)
        }

        val latest = newlyArrived.maxByOrNull { it.createdAt } ?: return
        val sender = latest.senderName.ifBlank { "Customer" }
        val device = latest.deviceName?.takeIf { it.isNotBlank() } ?: appContext.getString(R.string.app_name)
        notifyPayment(
            amount = latest.amount,
            senderName = sender,
            deviceName = device,
            utr = latest.upiRefNumber,
        )
    }

    fun onLocalPaymentCaptured(record: TransactionRecord) {
        val amount = record.amount ?: return
        synchronized(seenLock) {
            if (!seenLocalIds.add(record.id)) return
            trimSetLocked(seenLocalIds, MAX_SEEN_KEYS / 2, triggerSize = MAX_SEEN_KEYS)
        }
        val sender = record.senderName?.takeIf { it.isNotBlank() } ?: "Customer"
        val device = record.deviceName?.takeIf { it.isNotBlank() } ?: preferencesRepository.getDeviceName()
        notifyPayment(
            amount = amount,
            senderName = sender,
            deviceName = device,
            utr = record.upiRefNumber,
        )
    }

    fun warmUpTtsIfEnabled() {
        if (!preferencesRepository.isSoundboxEnabled()) return
        mainHandler.post {
            ensureTtsInitialized()
        }
    }

    fun shutdown() {
        mainHandler.post {
            pendingSpeech = null
            ttsReady = false
            tts?.stop()
            tts?.shutdown()
            tts = null
        }
    }

    private fun ensureTtsInitialized() {
        if (tts != null) return
        try {
            tts = TextToSpeech(appContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    tts?.language = Locale.forLanguageTag("en-IN")
                    ttsReady = true
                    val pending = pendingSpeech
                    pendingSpeech = null
                    if (!pending.isNullOrBlank()) {
                        tts?.speak(
                            pending,
                            TextToSpeech.QUEUE_ADD,
                            null,
                            "payhook_${System.currentTimeMillis()}",
                        )
                    }
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun notifyPayment(
        amount: Double,
        senderName: String,
        deviceName: String,
        utr: String?,
    ) {
        if (preferencesRepository.isSoundboxEnabled()) {
            speakPayment(amount, senderName)
        }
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

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_TRANSACTIONS)
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            LATEST_PAYMENT_NOTIF_ID,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val (title, body) = buildNotificationContent(appContext, amount, senderName, deviceName, utr)
        val notification = NotificationCompat.Builder(appContext, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        manager.notify(LATEST_PAYMENT_NOTIF_ID, notification)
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

    private fun speakPayment(amount: Double, senderName: String) {
        val utterance = buildPaymentSpeechUtterance(amount, senderName)
        mainHandler.post {
            val engine = tts
            if ((engine != null) && ttsReady) {
                engine.speak(utterance, TextToSpeech.QUEUE_ADD, null, "payhook_${System.currentTimeMillis()}")
            } else {
                pendingSpeech = utterance
                ensureTtsInitialized()
            }
        }
    }

    private fun trimSetLocked(
        set: LinkedHashSet<String>,
        targetSize: Int,
        triggerSize: Int = targetSize,
    ) {
        if (set.size <= triggerSize) return
        val iter = set.iterator()
        while ((set.size > targetSize) && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }
}
