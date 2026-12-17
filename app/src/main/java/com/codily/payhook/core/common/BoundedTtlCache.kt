package com.codily.payhook.core.common

import java.util.concurrent.ConcurrentHashMap

/**
 * Thread-safe bounded deduplication cache with TTL expiry and deterministic eviction.
 */
class BoundedTtlCache<K : Any>(
    private val maxEntries: Int,
    private val ttlMillis: Long,
    private val nowProvider: () -> Long = System::currentTimeMillis,
) {
    private val entries = ConcurrentHashMap<K, Long>()

    /**
     * Records [key] if absent or older than [windowMillis].
     * Returns true when [key] was newly inserted/expired (caller should process),
     * or false if an active duplicate exists within [windowMillis].
     */
    fun putIfAbsentOrExpired(key: K, windowMillis: Long = ttlMillis): Boolean {
        val now = nowProvider()
        if (entries.size >= maxEntries) {
            pruneLocked(now)
        }
        val previous = entries[key]
        if ((previous != null) && ((now - previous) < windowMillis)) {
            return false
        }
        entries[key] = now
        return true
    }

    fun clear() {
        entries.clear()
    }

    private fun pruneLocked(nowMillis: Long) {
        entries.entries.removeIf { (_, timestamp) -> (nowMillis - timestamp) > ttlMillis }
        if (entries.size >= maxEntries) {
            val toEvict = (entries.size - (maxEntries / 2)).coerceAtLeast(1)
            entries.entries
                .asSequence()
                .sortedBy { (_, timestamp) -> timestamp }
                .take(toEvict)
                .map { (key, _) -> key }
                .toList()
                .forEach { key -> entries.remove(key) }
        }
    }
}
