package com.codily.payhook

import android.app.Notification
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

class PaytmNotificationListener : NotificationListenerService() {

    companion object {
        private const val TAG = "PaytmListener"
        private const val DEDUP_WINDOW_MS = 20_000L
        private const val CACHE_PRUNE_AGE_MS = 60_000L
        private const val MAX_CACHE_ENTRIES = 100

        // Deduplication cache (prevents duplicate captures for updated notifications)
        private val recentHashes = ConcurrentHashMap<String, Long>()
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        sbn ?: return
        if (!SecurePrefs.canListenForPayments(applicationContext)) return
        if (SecurePrefs.isListenerPaused(applicationContext)) return
        if (sbn.packageName !in TransactionParser.SUPPORTED_PAYMENT_PACKAGES) return

        val notification = sbn.notification ?: return
        if ((notification.flags and Notification.FLAG_GROUP_SUMMARY) != 0) return
        if ((notification.flags and Notification.FLAG_ONGOING_EVENT) != 0) return

        val extras = notification.extras ?: return
        val title = extras.getCharSequence(Notification.EXTRA_TITLE)?.toString()?.trim() ?: ""
        val text = extractNotificationBody(extras)

        if (text.isBlank()) return

        // Deduplicate within a 20-second window using bounded LRU eviction
        val hashKey = "${sbn.packageName}|$title|$text"
        val now = System.currentTimeMillis()
        if (recentHashes.size >= MAX_CACHE_ENTRIES) {
            recentHashes.entries.removeIf { (_, value) -> (now - value) > CACHE_PRUNE_AGE_MS }
            if (recentHashes.size >= MAX_CACHE_ENTRIES) {
                val toEvict = (recentHashes.size - (MAX_CACHE_ENTRIES / 2)).coerceAtLeast(1)
                recentHashes.entries
                    .sortedBy { it.value }
                    .take(toEvict)
                    .forEach { recentHashes.remove(it.key) }
            }
        }
        val lastSeen = recentHashes[hashKey]
        if ((lastSeen != null) && ((now - lastSeen) < DEDUP_WINDOW_MS)) return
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
