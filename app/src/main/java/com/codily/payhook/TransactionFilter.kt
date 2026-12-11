package com.codily.payhook

import java.util.Locale

enum class TransactionFilterMode {
    ALL,
    THIS_DEVICE,
    SENT,
    MATCHED,
    PENDING,
    FAILED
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
                TransactionFilterMode.SENT -> tx.status == TransactionQueueDb.STATUS_SENT
                TransactionFilterMode.MATCHED -> !tx.matchedOrder.isNullOrBlank()
                TransactionFilterMode.PENDING -> tx.status == TransactionQueueDb.STATUS_PENDING
                TransactionFilterMode.FAILED -> tx.status == TransactionQueueDb.STATUS_FAILED
            }
            if (!modeMatches) return@filter false
            if (trimmedQuery.isEmpty()) return@filter true

            val amountPlain = tx.amount?.let { "%.2f".format(Locale.US, it) }.orEmpty()
            val amountCompact = tx.amount?.let {
                if (it % 1.0 == 0.0) it.toLong().toString() else amountPlain
            }.orEmpty()

            tx.senderName.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.upiRefNumber.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.matchedOrder.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.deviceName.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.status.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                amountPlain.contains(trimmedQuery) ||
                amountCompact.contains(trimmedQuery)
        }
    }
}
