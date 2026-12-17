package com.codily.payhook

import android.app.Notification
import android.content.Intent
import android.os.IBinder
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import com.codily.payhook.data.capture.SmsEnrichmentCoordinator
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Captures incoming payment notifications from supported UPI and merchant apps in real time.
 */
@AndroidEntryPoint
class PaytmNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "PaytmNotifListener"
    }

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var smsEnrichmentCoordinator: SmsEnrichmentCoordinator

    override fun onBind(intent: Intent?): IBinder? {
        return super.onBind(intent)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!preferencesRepository.canListenForPayments()) return
        if (preferencesRepository.isListenerPaused()) return
        if (sbn.packageName !in TransactionParser.SUPPORTED_PAYMENT_PACKAGES) return

        val extras = sbn.notification?.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val body = bigText.ifBlank { text }.let { primary ->
            if (subText.isNotBlank() && !primary.contains(subText)) {
                "$primary $subText".trim()
            } else {
                primary
            }
        }
        if (title.isBlank() && body.isBlank()) return

        val parsed = TransactionParser.parse(
            packageName = sbn.packageName,
            title = title,
            text = body,
            postTimeMillis = sbn.postTime,
        ) ?: return

        Log.d(TAG, "Captured notification payment from ${parsed.sourceApp}")
        smsEnrichmentCoordinator.onNotificationPayment(parsed, sbn.postTime)
    }
}
