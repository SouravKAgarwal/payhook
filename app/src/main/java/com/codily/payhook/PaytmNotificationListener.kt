package com.codily.payhook

import android.app.Notification
import android.content.Intent
import android.os.IBinder
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
import com.codily.payhook.data.capture.SmsEnrichmentCoordinator
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

/**
 * Captures incoming payment notifications from supported UPI and merchant apps in real time
 * without blocking the NotificationListenerService binder/main thread.
 */
@AndroidEntryPoint
class PaytmNotificationListener : NotificationListenerService() {

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var smsEnrichmentCoordinator: SmsEnrichmentCoordinator

    override fun onBind(intent: Intent?): IBinder? {
        return super.onBind(intent)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        PayHookDiagnosticsLogger.log(
            severity = DiagnosticSeverity.INFO,
            category = "LISTENER",
            message = "Notification listener connected",
        )
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        PayHookDiagnosticsLogger.log(
            severity = DiagnosticSeverity.WARNING,
            category = "LISTENER",
            message = "Notification listener disconnected",
        )
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        if (sbn == null) return
        if (!preferencesRepository.canListenForPayments()) return
        if (preferencesRepository.isListenerPaused()) return
        if (sbn.packageName !in TransactionParser.SUPPORTED_PAYMENT_PACKAGES) return

        val notification = sbn.notification ?: return
        val flags = notification.flags
        if ((flags and Notification.FLAG_ONGOING_EVENT) != 0) {
            PipelineMetrics.recordStage(PipelineStage.PARSE_REJECTED, "ONGOING_EVENT")
            return
        }
        if ((flags and Notification.FLAG_FOREGROUND_SERVICE) != 0) {
            PipelineMetrics.recordStage(PipelineStage.PARSE_REJECTED, "FOREGROUND_SERVICE")
            return
        }
        if ((flags and Notification.FLAG_GROUP_SUMMARY) != 0) {
            PipelineMetrics.recordStage(PipelineStage.PARSE_REJECTED, "GROUP_SUMMARY")
            return
        }

        val receivedNanos = PipelineMetrics.monotonicNanos()
        PipelineMetrics.recordStage(PipelineStage.CALLBACK_RECEIVED)

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val bigText = extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString().orEmpty()
        val text = extras.getCharSequence(Notification.EXTRA_TEXT)?.toString().orEmpty()
        val subText = extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString().orEmpty()
        val primaryBody = bigText.ifBlank { text }.ifBlank {
            extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)
                ?.lastOrNull()
                ?.toString()
                .orEmpty()
        }
        val body = primaryBody.let { primary ->
            if (subText.isNotBlank() && !primary.contains(subText)) {
                "$primary $subText".trim()
            } else {
                primary
            }
        }
        if (title.isBlank() && body.isBlank()) return

        val sbnKey = sbn.key ?: "${sbn.packageName}|${sbn.id}|${sbn.tag.orEmpty()}"
        val notifWhen = notification.`when`
        val sourceEventKey = "sbn:$sbnKey:${sbn.postTime}:$notifWhen:${title.hashCode()}:${body.hashCode()}"

        smsEnrichmentCoordinator.onNotificationReceived(
            packageName = sbn.packageName,
            sbnKey = sbnKey,
            postTimeMillis = sbn.postTime,
            notificationWhenMillis = notifWhen,
            title = title,
            body = body,
            sourceEventKey = sourceEventKey,
            monotonicReceivedNanos = receivedNanos,
        )
    }
}
