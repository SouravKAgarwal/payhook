package com.codily.paymentwebhook

import java.util.Locale

enum class TransactionFilterMode {
    ALL,
    UPI_APPS,
    SENT,
    MATCHED,
    PENDING,
    FAILED,
    SMS
}

object TransactionFilter {

    fun apply(
        transactions: List<TransactionRecord>,
        mode: TransactionFilterMode,
        query: String
    ): List<TransactionRecord> {
        val trimmedQuery = query.trim().lowercase(Locale.ROOT)

        return transactions.filter { tx ->
            val modeMatches = when (mode) {
                TransactionFilterMode.ALL -> true
                TransactionFilterMode.UPI_APPS -> !tx.sourceApp.equals(TransactionParser.SOURCE_SMS, ignoreCase = true)
                TransactionFilterMode.SENT -> tx.status == TransactionQueueDb.STATUS_SENT
                TransactionFilterMode.MATCHED -> !tx.matchedOrder.isNullOrBlank()
                TransactionFilterMode.PENDING -> tx.status == TransactionQueueDb.STATUS_PENDING
                TransactionFilterMode.FAILED -> tx.status == TransactionQueueDb.STATUS_FAILED
                TransactionFilterMode.SMS -> tx.sourceApp.equals(TransactionParser.SOURCE_SMS, ignoreCase = true)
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
                tx.sourceApp.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.status.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                amountPlain.contains(trimmedQuery) ||
                amountCompact.contains(trimmedQuery)
        }
    }
}
