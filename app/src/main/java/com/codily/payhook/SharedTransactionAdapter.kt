package com.codily.payhook

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

sealed interface SharedListItem {
    data class Header(val title: String, val isToday: Boolean, val totalAmount: Double) : SharedListItem
    data class Item(val item: SharedTransactionItem) : SharedListItem
}

class SharedTransactionAdapter(
    private val onClick: (SharedTransactionItem) -> Unit
) : ListAdapter<SharedListItem, RecyclerView.ViewHolder>(DiffCallback) {

    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
    private val amountFormat = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))
    private val dateHeaderFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.getDefault())

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ITEM = 1
    }

    fun submitTransactions(items: List<SharedTransactionItem>) {
        if (items.isEmpty()) {
            submitList(emptyList())
            return
        }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val grouped = mutableListOf<SharedListItem>()

        var currentDate: LocalDate? = null
        var currentLabel = ""
        var currentIsToday = false
        val currentItems = mutableListOf<SharedTransactionItem>()

        fun flushGroup() {
            if (currentItems.isEmpty()) return
            val sum = currentItems.sumOf { it.amount }
            grouped.add(SharedListItem.Header(currentLabel, currentIsToday, sum))
            for (i in currentItems) {
                grouped.add(SharedListItem.Item(i))
            }
            currentItems.clear()
        }

        for (tx in items) {
            val date = Instant.ofEpochMilli(tx.createdAt).atZone(zone).toLocalDate()
            if (date != currentDate) {
                flushGroup()
                currentDate = date
                currentIsToday = (date == today)
                currentLabel = when (date) {
                    today -> "Today"
                    yesterday -> "Yesterday"
                    else -> date.format(dateHeaderFormatter)
                }
            }
            currentItems.add(tx)
        }
        flushGroup()
        submitList(grouped)
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is SharedListItem.Header -> VIEW_TYPE_HEADER
            is SharedListItem.Item -> VIEW_TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> HeaderViewHolder(
                inflater.inflate(R.layout.item_date_header, parent, false)
            )
            else -> SharedViewHolder(
                inflater.inflate(R.layout.item_transaction, parent, false),
                onClick
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is SharedListItem.Header -> (holder as HeaderViewHolder).bind(row.title, row.isToday, row.totalAmount)
            is SharedListItem.Item -> (holder as SharedViewHolder).bind(row.item)
        }
    }

    inner class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvDateHeader: TextView = itemView.findViewById(R.id.tvDateHeader)
        private val tvDateTotal: TextView = itemView.findViewById(R.id.tvDateTotal)

        fun bind(title: String, isToday: Boolean, totalAmount: Double) {
            tvDateHeader.text = title
            tvDateTotal.text = if (isToday) {
                itemView.context.getString(R.string.date_header_sorted_newest)
            } else {
                itemView.context.getString(
                    R.string.date_header_total_fmt,
                    amountFormat.format(totalAmount)
                )
            }
        }
    }

    inner class SharedViewHolder(
        itemView: View,
        private val onClick: (SharedTransactionItem) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {

        private val tvSender: TextView = itemView.findViewById(R.id.tvItemSender)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvItemSubtitle)
        private val tvUtr: TextView = itemView.findViewById(R.id.tvItemUtr)
        private val tvOrder: TextView = itemView.findViewById(R.id.tvItemOrder)
        private val tvAmount: TextView = itemView.findViewById(R.id.tvItemAmount)
        private val tvStatus: TextView = itemView.findViewById(R.id.tvItemStatus)

        fun bind(item: SharedTransactionItem) {
            val ctx = itemView.context
            val deviceLabel = item.deviceName?.takeIf { it.isNotBlank() }
                ?: ctx.getString(R.string.badge_this_device)

            tvSender.text = item.senderName.ifBlank { "Unknown" }
            tvSubtitle.text = ctx.getString(
                R.string.tx_subtitle_fmt,
                timeFormat.format(Date(item.createdAt)),
                deviceLabel
            )

            tvAmount.text = ctx.getString(R.string.tx_amount_fmt, amountFormat.format(item.amount))
            tvAmount.setTextColor(
                MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurface)
            )

            val utr = item.upiRefNumber?.takeIf { it.isNotBlank() }
            val order = item.matchedOrder?.takeIf { it.isNotBlank() }
            tvUtr.text = if (utr != null) {
                ctx.getString(R.string.tx_utr_fmt, utr)
            } else {
                ctx.getString(R.string.tx_utr_pending)
            }
            if (order != null) {
                tvOrder.visibility = View.VISIBLE
                tvOrder.text = ctx.getString(R.string.tx_order_fmt, order)
            } else {
                tvOrder.visibility = View.GONE
            }

            val (statusLabel, statusColorRes) = when (item.status) {
                TransactionQueueDb.STATUS_SENT ->
                    ctx.getString(R.string.tx_status_captured) to R.color.status_ok
                TransactionQueueDb.STATUS_PENDING ->
                    ctx.getString(R.string.tx_status_pending) to R.color.status_warn
                else ->
                    ctx.getString(R.string.tx_status_failed) to R.color.status_error_text
            }
            val color = ContextCompat.getColor(ctx, statusColorRes)
            tvStatus.text = statusLabel
            tvStatus.setTextColor(color)

            itemView.setOnClickListener { onClick(item) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<SharedListItem>() {
        override fun areItemsTheSame(oldItem: SharedListItem, newItem: SharedListItem): Boolean {
            return when {
                oldItem is SharedListItem.Header && newItem is SharedListItem.Header ->
                    oldItem.title == newItem.title
                oldItem is SharedListItem.Item && newItem is SharedListItem.Item ->
                    oldItem.item.key == newItem.item.key
                else -> false
            }
        }

        override fun areContentsTheSame(oldItem: SharedListItem, newItem: SharedListItem): Boolean {
            return oldItem == newItem
        }
    }
}
