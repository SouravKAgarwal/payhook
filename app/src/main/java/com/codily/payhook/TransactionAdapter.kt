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

sealed interface TransactionListItem {
    data class Header(val title: String, val isToday: Boolean, val totalAmount: Double) : TransactionListItem
    data class Item(val record: TransactionRecord, val webhookConfigured: Boolean) : TransactionListItem
}

class TransactionAdapter(
    private val onClick: (TransactionRecord) -> Unit
) : ListAdapter<TransactionListItem, RecyclerView.ViewHolder>(DiffCallback) {

    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
    private val amountFormat = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))
    private val dateHeaderFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.getDefault())

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ITEM = 1
    }

    fun submitTransactions(records: List<TransactionRecord>, webhookConfigured: Boolean) {
        if (records.isEmpty()) {
            submitList(emptyList())
            return
        }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val grouped = mutableListOf<TransactionListItem>()

        var currentDate: LocalDate? = null
        var currentLabel = ""
        var currentIsToday = false
        val currentRecords = mutableListOf<TransactionRecord>()

        fun flushGroup() {
            if (currentRecords.isEmpty()) return
            val sum = currentRecords.sumOf { it.amount ?: 0.0 }
            grouped.add(TransactionListItem.Header(currentLabel, currentIsToday, sum))
            for (r in currentRecords) {
                grouped.add(TransactionListItem.Item(r, webhookConfigured))
            }
            currentRecords.clear()
        }

        for (tx in records) {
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
            currentRecords.add(tx)
        }
        flushGroup()
        submitList(grouped)
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is TransactionListItem.Header -> VIEW_TYPE_HEADER
            is TransactionListItem.Item -> VIEW_TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> HeaderViewHolder(
                inflater.inflate(R.layout.item_date_header, parent, false)
            )
            else -> TransactionViewHolder(
                inflater.inflate(R.layout.item_transaction, parent, false),
                onClick
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is TransactionListItem.Header -> (holder as HeaderViewHolder).bind(row.title, row.isToday, row.totalAmount)
            is TransactionListItem.Item -> (holder as TransactionViewHolder).bind(row.record, row.webhookConfigured)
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

    inner class TransactionViewHolder(
        itemView: View,
        private val onClick: (TransactionRecord) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {

        private val tvSender: TextView = itemView.findViewById(R.id.tvItemSender)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvItemSubtitle)
        private val tvUtr: TextView = itemView.findViewById(R.id.tvItemUtr)
        private val tvOrder: TextView = itemView.findViewById(R.id.tvItemOrder)
        private val tvAmount: TextView = itemView.findViewById(R.id.tvItemAmount)
        private val tvStatus: TextView = itemView.findViewById(R.id.tvItemStatus)

        fun bind(tx: TransactionRecord, webhookConfigured: Boolean) {
            val ctx = itemView.context
            val deviceLabel = tx.deviceName?.takeIf { it.isNotBlank() }
                ?: SecurePrefs.getDeviceName(ctx)

            tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            tvSubtitle.text = ctx.getString(
                R.string.tx_subtitle_fmt,
                timeFormat.format(Date(tx.createdAt)),
                deviceLabel
            )

            tvAmount.text = tx.amount?.let {
                ctx.getString(R.string.tx_amount_fmt, amountFormat.format(it))
            } ?: "N/A"
            tvAmount.setTextColor(
                if (tx.amount != null) {
                    MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurface)
                } else {
                    MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurfaceVariant)
                }
            )

            val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
            val order = tx.matchedOrder?.takeIf { it.isNotBlank() }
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

            val (statusLabel, statusColor) = when {
                tx.status == TransactionQueueDb.STATUS_CAPTURED ||
                    (!webhookConfigured && tx.status == TransactionQueueDb.STATUS_PENDING) -> {
                    ctx.getString(R.string.tx_status_captured) to
                        ContextCompat.getColor(ctx, R.color.status_ok)
                }
                tx.status == TransactionQueueDb.STATUS_SENT -> {
                    ctx.getString(R.string.tx_status_sent) to
                        ContextCompat.getColor(ctx, R.color.status_ok)
                }
                tx.status == TransactionQueueDb.STATUS_PENDING -> {
                    ctx.getString(R.string.tx_status_pending) to
                        ContextCompat.getColor(ctx, R.color.status_warn)
                }
                else -> {
                    ctx.getString(R.string.tx_status_failed) to
                        ContextCompat.getColor(ctx, R.color.status_error_text)
                }
            }
            tvStatus.text = statusLabel
            tvStatus.setTextColor(statusColor)

            itemView.setOnClickListener { onClick(tx) }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<TransactionListItem>() {
        override fun areItemsTheSame(oldItem: TransactionListItem, newItem: TransactionListItem): Boolean {
            return when {
                oldItem is TransactionListItem.Header && newItem is TransactionListItem.Header ->
                    oldItem.title == newItem.title
                oldItem is TransactionListItem.Item && newItem is TransactionListItem.Item ->
                    oldItem.record.id == newItem.record.id
                else -> false
            }
        }

        override fun areContentsTheSame(oldItem: TransactionListItem, newItem: TransactionListItem): Boolean {
            return oldItem == newItem
        }
    }
}
