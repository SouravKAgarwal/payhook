package com.codily.payhook.features.activity

import com.codily.payhook.core.common.Formatters
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStatus
import java.time.LocalDate
import java.time.ZoneId

sealed interface UnifiedListItem {
    data class Header(val title: String, val isToday: Boolean, val totalAmount: Double) : UnifiedListItem
    data class Item(val tx: DisplayTransaction) : UnifiedListItem
    data class Skeleton(val itemCount: Int, val hasHeader: Boolean) : UnifiedListItem
    data class Empty(val titleRes: Int, val bodyRes: Int) : UnifiedListItem
}

/**
 * Pure date-grouping builder separated so callers can compute grouped rows off the main thread.
 */
object TransactionListGrouper {

    fun groupByDate(
        transactions: List<DisplayTransaction>,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): List<UnifiedListItem> {
        if (transactions.isEmpty()) return emptyList()

        val rows = ArrayList<UnifiedListItem>(transactions.size + 8)
        var currentDate: LocalDate? = null
        val groupItems = ArrayList<DisplayTransaction>()
        var groupTotal = 0.0

        fun flushGroup() {
            val date = currentDate ?: return
            val label = Formatters.formatRelativeDate(date, today)
            rows.add(UnifiedListItem.Header(label, date == today, groupTotal))
            for (item in groupItems) {
                rows.add(UnifiedListItem.Item(item))
            }
            groupItems.clear()
            groupTotal = 0.0
        }

        for (tx in transactions) {
            val date = Formatters.toLocalDate(tx.createdAt, zone)
            if (currentDate != date) {
                flushGroup()
                currentDate = date
            }
            groupItems.add(tx)
            if (tx.captureStatus != TransactionStatus.CAPTURE_UNMATCHED) {
                groupTotal += tx.amount ?: 0.0
            }
        }
        flushGroup()
        return rows
    }
}
