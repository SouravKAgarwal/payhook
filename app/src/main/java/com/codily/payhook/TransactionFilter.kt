package com.codily.payhook

import java.util.Locale

enum class TransactionFilterMode {
    ALL,
    THIS_DEVICE,
    SYNCED,
    LOCAL_ONLY,
    ENRICHED,
    UNMATCHED,
}

object TransactionFilter {

    fun apply(
        transactions: List<TransactionRecord>,
        mode: TransactionFilterMode,
        query: String,
        currentDeviceId: String? = null
    ): List<TransactionRecord> {
        val trimmedQuery = query.trim().lowercase(Locale.ROOT)

        return transactions.filter { tx ->
            val modeMatches = when (mode) {
                TransactionFilterMode.ALL -> true
                TransactionFilterMode.THIS_DEVICE ->
                    currentDeviceId.isNullOrBlank() ||
                        tx.deviceId.isNullOrBlank() ||
                        tx.deviceId == currentDeviceId
                TransactionFilterMode.SYNCED -> tx.syncStatus == TransactionQueueDb.SYNC_SYNCED
                TransactionFilterMode.LOCAL_ONLY ->
                    tx.syncStatus == TransactionQueueDb.SYNC_LOCAL_ONLY ||
                        tx.syncStatus == TransactionQueueDb.SYNC_PENDING
                TransactionFilterMode.ENRICHED -> tx.captureStatus == TransactionQueueDb.CAPTURE_ENRICHED
                TransactionFilterMode.UNMATCHED -> tx.captureStatus == TransactionQueueDb.CAPTURE_UNMATCHED
            }
            if (!modeMatches) return@filter false
            if (trimmedQuery.isEmpty()) return@filter true

            val amountPlain = tx.amount?.let { "%.2f".format(Locale.US, it) }.orEmpty()
            val amountCompact = tx.amount?.let {
                if (it % 1.0 == 0.0) it.toLong().toString() else amountPlain
            }.orEmpty()

            tx.senderName.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.sourceApp.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.upiRefNumber.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.upiReference.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.deviceName.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.captureStatus.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.syncStatus.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                amountPlain.contains(trimmedQuery) ||
                amountCompact.contains(trimmedQuery)
        }
    }
}
