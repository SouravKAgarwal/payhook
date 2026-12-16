package com.codily.payhook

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
import java.util.Collections
import java.util.Locale

object PaymentAlertNotifier {
    private const val CHANNEL_ID = "payhook_payment_alerts"
    private const val LATEST_PAYMENT_NOTIF_ID = 2001
    private const val MAX_SEEN_KEYS = 200

    private val seenSharedKeys = Collections.synchronizedSet(LinkedHashSet<String>())
    private val seenLocalIds = Collections.synchronizedSet(LinkedHashSet<String>())
    @Volatile
    private var sharedBaselineReady = false
    private val sessionStartedAtMs = System.currentTimeMillis()

    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile
    private var tts: TextToSpeech? = null
    @Volatile
    private var ttsReady = false
    private var pendingSpeech: String? = null

    fun resetBaseline() {
        sharedBaselineReady = false
        seenSharedKeys.clear()
    }

    fun onSharedFeedUpdated(context: Context, items: List<SharedTransactionItem>) {
        val appContext = context.applicationContext
        if (!sharedBaselineReady) {
            sharedBaselineReady = true
            synchronized(seenSharedKeys) {
                items.forEach { seenSharedKeys.add(it.key) }
                trimSeenKeysLocked()
            }
            return
        }

        val myDeviceId = SecurePrefs.getDeviceId(appContext)
        val newlyArrived = mutableListOf<SharedTransactionItem>()
        for (item in items) {
            if (seenSharedKeys.add(item.key)) {
                val isFromOtherDevice = item.deviceId.isNullOrBlank() || item.deviceId != myDeviceId
                val isRecent = item.createdAt >= (sessionStartedAtMs - 120_000L)
                if (isFromOtherDevice && isRecent) {
                    newlyArrived.add(item)
                }
            }
        }
        synchronized(seenSharedKeys) { trimSeenKeysLocked() }

        val latest = newlyArrived.maxByOrNull { it.createdAt } ?: return
        val sender = latest.senderName.ifBlank { "Customer" }
        val device = latest.deviceName?.takeIf { it.isNotBlank() } ?: appContext.getString(R.string.app_name)
        notifyPayment(
            context = appContext,
            amount = latest.amount,
            senderName = sender,
            deviceName = device,
            utr = latest.upiRefNumber
        )
    }

    fun onLocalPaymentCaptured(context: Context, record: TransactionRecord) {
        val appContext = context.applicationContext
        val amount = record.amount ?: return
        if (!seenLocalIds.add(record.id)) return
        if (seenLocalIds.size > MAX_SEEN_KEYS) {
            synchronized(seenLocalIds) {
                val iter = seenLocalIds.iterator()
                while (seenLocalIds.size > MAX_SEEN_KEYS / 2 && iter.hasNext()) {
                    iter.next()
                    iter.remove()
                }
            }
        }
        val sender = record.senderName?.takeIf { it.isNotBlank() } ?: "Customer"
        val device = record.deviceName?.takeIf { it.isNotBlank() } ?: SecurePrefs.getDeviceName(appContext)
        notifyPayment(
            context = appContext,
            amount = amount,
            senderName = sender,
            deviceName = device,
            utr = record.upiRefNumber
        )
    }

    private fun notifyPayment(
        context: Context,
        amount: Double,
        senderName: String,
        deviceName: String,
        utr: String?
    ) {
        if (SecurePrefs.isSoundboxEnabled(context)) {
            speakPayment(context, amount, senderName)
        }
        if (!SecurePrefs.isPaymentNotificationAlertsEnabled(context)) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }

        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        ensureChannel(context, manager)

        val launchIntent = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, R.id.nav_transactions)
        }
        val contentIntent = PendingIntent.getActivity(
            context,
            LATEST_PAYMENT_NOTIF_ID,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        val (title, body) = buildNotificationTitleAndBody(
            context = context,
            amount = amount,
            senderName = senderName,
            deviceName = deviceName,
            utr = utr,
        )

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        manager.notify(LATEST_PAYMENT_NOTIF_ID, notification)
    }

    private fun ensureChannel(context: Context, manager: NotificationManager) {
        val existing = manager.getNotificationChannel(CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            context.getString(R.string.notif_payment_channel_name),
            NotificationManager.IMPORTANCE_HIGH
        ).apply {
            description = context.getString(R.string.notif_payment_channel_desc)
            enableVibration(true)
        }
        manager.createNotificationChannel(channel)
    }

    internal fun buildNotificationTitleAndBody(
        context: Context,
        amount: Double,
        senderName: String,
        deviceName: String,
        utr: String?,
    ): Pair<String, String> {
        val formattedAmount = Formatters.formatAmount(amount)
        val cleanSender = senderName.trim().ifEmpty { "Unknown" }
        val cleanDevice = deviceName.trim().ifEmpty { context.getString(R.string.app_name) }
        val title = context.getString(R.string.notif_payment_title_fmt, formattedAmount, cleanSender)
        val body = if (!utr.isNullOrBlank()) {
            context.getString(R.string.notif_payment_body_utr_fmt, cleanDevice, utr.trim())
        } else {
            context.getString(R.string.notif_payment_body_fmt, cleanDevice)
        }
        return title to body
    }

    internal fun buildPaymentSpeechUtterance(amount: Double, senderName: String): String {
        val cleanSender = senderName.trim().ifEmpty { "Unknown" }
        return "Received ${amountToSpokenWords(amount)} from $cleanSender"
    }

    /**
     * Converts a numeric rupee amount into explicit English words (Indian numbering scale)
     * so TTS speaks "one thousand eight hundred forty rupees" or "forty thousand rupees"
     * instead of reading years ("eighteen forty") or trailing zeros ("forty o o o").
     */
    internal fun amountToSpokenWords(amount: Double): String {
        if (!amount.isFinite() || amount <= 0.0) return "zero rupees"
        val totalPaise = java.math.BigDecimal.valueOf(amount)
            .setScale(2, java.math.RoundingMode.HALF_UP)
            .movePointRight(2)
            .toBigInteger()
        val rupees = totalPaise.divide(java.math.BigInteger.valueOf(100L)).toLong()
        val paise = totalPaise.mod(java.math.BigInteger.valueOf(100L)).toInt()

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

    private fun speakPayment(context: Context, amount: Double, senderName: String) {
        val utterance = buildPaymentSpeechUtterance(amount, senderName)
        mainHandler.post {
            val engine = tts
            if (engine != null && ttsReady) {
                engine.speak(utterance, TextToSpeech.QUEUE_ADD, null, "payhook_${System.currentTimeMillis()}")
            } else {
                pendingSpeech = utterance
                if (tts == null) {
                    tts = TextToSpeech(context.applicationContext) { status ->
                        if (status == TextToSpeech.SUCCESS) {
                            tts?.language = Locale.forLanguageTag("en-IN")
                            ttsReady = true
                            val pending = pendingSpeech
                            pendingSpeech = null
                            if (!pending.isNullOrBlank()) {
                                tts?.speak(pending, TextToSpeech.QUEUE_ADD, null, "payhook_${System.currentTimeMillis()}")
                            }
                        }
                    }
                }
            }
        }
    }

    private fun trimSeenKeysLocked() {
        val iter = seenSharedKeys.iterator()
        while (seenSharedKeys.size > MAX_SEEN_KEYS && iter.hasNext()) {
            iter.next()
            iter.remove()
        }
    }
}
