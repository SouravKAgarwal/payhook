package com.codily.payhook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
import com.codily.payhook.data.capture.SmsEnrichmentCoordinator
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.preferences.PreferencesRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds

/**
 * Receives incoming bank credit SMS broadcasts, delegating parsing and cross-source
 * enrichment asynchronously inside `goAsync()` so background work is never preempted.
 */
@AndroidEntryPoint
class SmsReceiver : BroadcastReceiver() {

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var smsEnrichmentCoordinator: SmsEnrichmentCoordinator

    @Inject
    @IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    @Inject
    @ApplicationScope
    lateinit var appScope: CoroutineScope

    override fun onReceive(context: Context?, intent: Intent?) {
        if ((context == null) || (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION)) {
            return
        }
        val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
        if (messages.isNullOrEmpty()) return

        val receivedNanos = PipelineMetrics.monotonicNanos()
        PipelineMetrics.recordStage(PipelineStage.CALLBACK_RECEIVED)

        val senderAddress = messages.firstNotNullOfOrNull {
            it.displayOriginatingAddress ?: it.originatingAddress
        }
        val timestampMillis = messages.firstOrNull()?.timestampMillis
            ?.takeIf { it > 0L }
            ?: System.currentTimeMillis()
        val fullBody = buildString {
            for (sms in messages) {
                val part = sms.messageBody
                if (!part.isNullOrEmpty()) {
                    append(part)
                }
            }
        }.trim()
        if (fullBody.isEmpty()) return

        val pendingResult = goAsync()
        appScope.launch(ioDispatcher) {
            try {
                withTimeoutOrNull(8.seconds) {
                    if (preferencesRepository.canListenForPayments() &&
                        !preferencesRepository.isListenerPaused()
                    ) {
                        smsEnrichmentCoordinator.processIncomingSmsAndAwaitSyncFromIo(
                            body = fullBody,
                            timestampMillis = timestampMillis,
                            senderAddress = senderAddress,
                            monotonicReceivedNanos = receivedNanos,
                        )
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
