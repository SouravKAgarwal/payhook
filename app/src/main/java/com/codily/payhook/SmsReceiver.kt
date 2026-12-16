package com.codily.payhook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.util.Log

class SmsReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "SmsReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        if (!SecurePrefs.canListenForPayments(context) ||
            SecurePrefs.isListenerPaused(context) ||
            !SecurePrefs.isBankSmsEnabled(context)
        ) return

        try {
            val messages = Telephony.Sms.Intents.getMessagesFromIntent(intent)
            if (messages.isNullOrEmpty()) return

            // Group multi-part SMS segments from the same originating address into one message body
            val groupedBodies = LinkedHashMap<String, StringBuilder>()
            var timestamp = System.currentTimeMillis()
            for (sms in messages) {
                val address = sms.originatingAddress?.trim().orEmpty()
                val body = sms.messageBody ?: continue
                timestamp = sms.timestampMillis.takeIf { it > 0L } ?: timestamp
                groupedBodies.getOrPut(address) { StringBuilder() }.append(body)
            }

            val antiSpoofEnabled = SecurePrefs.isSmsAntiSpoofEnabled(context)
            for ((address, bodyBuilder) in groupedBodies) {
                val fullBody = bodyBuilder.toString().trim()
                if (fullBody.isEmpty()) continue
                if (antiSpoofEnabled && !SmsUtrMatcher.isAllowedSmsSender(address)) {
                    Log.d(TAG, "Ignored non-transactional SMS sender")
                    continue
                }
                SmsUtrMatcher.onSmsReceived(context, fullBody, timestamp, address.ifEmpty { null })
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "Missing SMS permission while reading incoming SMS", e)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to process incoming SMS: ${e.javaClass.simpleName}")
        }
    }
}
