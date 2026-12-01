package com.codily.paymentwebhook

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

class PaytmNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "PaytmListener"
        private const val DEDUP_WINDOW_MS = 15_000L
        private const val CACHE_PRUNE_AGE_MS = 60_000L

        // Official Paytm & Paytm for Business package names
        private val ALLOWED_PACKAGES = setOf(
            TransactionParser.PKG_PAYTM,
            TransactionParser.PKG_PAYTM_BUSINESS
        )

        // Deduplication cache (prevents duplicate webhooks for updated notifications)
        private val recentHashes = ConcurrentHashMap<String, Long>()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (sbn.packageName !in ALLOWED_PACKAGES) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = extractNotificationBody(extras)

        if (text.isBlank()) return

        // Deduplicate within a 15-second window and prune stale entries
        val hashKey = "${sbn.packageName}|$title|$text"
        val now = System.currentTimeMillis()
        if (recentHashes.size > 50) {
            recentHashes.entries.removeIf { (now - it.value) > CACHE_PRUNE_AGE_MS }
        }
        val lastSeen = recentHashes[hashKey]
        if (lastSeen != null && (now - lastSeen) < DEDUP_WINDOW_MS) return
        recentHashes[hashKey] = now

        val transaction = TransactionParser.parse(sbn.packageName, title, text, sbn.postTime)
        if (transaction != null) {
            Log.d(TAG, "Captured transaction notification from ${transaction.sourceApp}")
            SmsUtrMatcher.enqueueWithSmsEnrichment(applicationContext, transaction, sbn.postTime)
        }
    }

    private fun extractNotificationBody(extras: android.os.Bundle): String {
        val parts = LinkedHashSet<String>()
        extras.getCharSequence(Notification.EXTRA_BIG_TEXT)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        extras.getCharSequence(Notification.EXTRA_TEXT)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        extras.getCharSequenceArray(Notification.EXTRA_TEXT_LINES)?.forEach { line ->
            line?.toString()?.trim()?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }
        }
        extras.getCharSequence(Notification.EXTRA_SUB_TEXT)?.toString()?.trim()
            ?.takeIf { it.isNotEmpty() }?.let { parts.add(it) }

        return parts.joinToString(" | ")
    }
}
