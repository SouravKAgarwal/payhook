package com.codily.paymentwebhook

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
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
    data class Header(val title: String) : TransactionListItem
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
        var lastDate: LocalDate? = null

        for (tx in records) {
            val date = Instant.ofEpochMilli(tx.createdAt).atZone(zone).toLocalDate()
            if (date != lastDate) {
                val label = when (date) {
                    today -> "Today"
                    yesterday -> "Yesterday"
                    else -> date.format(dateHeaderFormatter)
                }
                grouped.add(TransactionListItem.Header(label))
                lastDate = date
            }
            grouped.add(TransactionListItem.Item(tx, webhookConfigured))
        }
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
            is TransactionListItem.Header -> (holder as HeaderViewHolder).bind(row.title)
            is TransactionListItem.Item -> (holder as TransactionViewHolder).bind(row.record, row.webhookConfigured)
        }
    }

    class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvDateHeader: TextView = itemView.findViewById(R.id.tvDateHeader)
        fun bind(title: String) {
            tvDateHeader.text = title
        }
    }

    inner class TransactionViewHolder(
        itemView: View,
        private val onClick: (TransactionRecord) -> Unit
    ) : RecyclerView.ViewHolder(itemView) {

        private val ivSourceIcon: ImageView = itemView.findViewById(R.id.ivSourceIcon)
        private val tvSender: TextView = itemView.findViewById(R.id.tvItemSender)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvItemSubtitle)
        private val layoutTags: View = itemView.findViewById(R.id.layoutItemTags)
        private val tvUtr: TextView = itemView.findViewById(R.id.tvItemUtr)
        private val tvOrder: TextView = itemView.findViewById(R.id.tvItemOrder)
        private val tvAmount: TextView = itemView.findViewById(R.id.tvItemAmount)
        private val viewStatusDot: View = itemView.findViewById(R.id.viewItemStatusDot)
        private val tvStatus: TextView = itemView.findViewById(R.id.tvItemStatus)

        fun bind(tx: TransactionRecord, webhookConfigured: Boolean) {
            val ctx = itemView.context

            val isSms = tx.sourceApp.equals(TransactionParser.SOURCE_SMS, ignoreCase = true)
            ivSourceIcon.setImageResource(if (isSms) R.drawable.ic_sms else R.drawable.ic_payments)

            tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            tvSubtitle.text = ctx.getString(
                R.string.tx_subtitle_fmt,
                tx.sourceApp,
                timeFormat.format(Date(tx.createdAt))
            )

            tvAmount.text = tx.amount?.let {
                ctx.getString(R.string.tx_amount_fmt, amountFormat.format(it))
            } ?: "N/A"
            tvAmount.setTextColor(
                if (tx.amount != null) {
                    ContextCompat.getColor(ctx, R.color.credit_amount)
                } else {
                    MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurfaceVariant)
                }
            )

            val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
            val order = tx.matchedOrder?.takeIf { it.isNotBlank() }
            if ((utr == null) && (order == null)) {
                layoutTags.visibility = View.GONE
            } else {
                layoutTags.visibility = View.VISIBLE
                if (utr != null) {
                    tvUtr.visibility = View.VISIBLE
                    tvUtr.text = ctx.getString(R.string.tx_utr_fmt, utr)
                } else {
                    tvUtr.visibility = View.GONE
                }
                if (order != null) {
                    tvOrder.visibility = View.VISIBLE
                    tvOrder.text = ctx.getString(R.string.tx_order_fmt, order)
                } else {
                    tvOrder.visibility = View.GONE
                }
            }

            val (statusLabel, statusColor) = when {
                tx.status == TransactionQueueDb.STATUS_CAPTURED ||
                    (!webhookConfigured && tx.status == TransactionQueueDb.STATUS_PENDING) -> {
                    ctx.getString(R.string.tx_status_captured) to
                        ContextCompat.getColor(ctx, R.color.credit_amount)
                }
                tx.status == TransactionQueueDb.STATUS_SENT -> {
                    ctx.getString(R.string.tx_status_sent) to
                        ContextCompat.getColor(ctx, R.color.status_sent_text)
                }
                tx.status == TransactionQueueDb.STATUS_PENDING -> {
                    ctx.getString(R.string.tx_status_pending) to
                        ContextCompat.getColor(ctx, R.color.status_pending_text)
                }
                else -> {
                    ctx.getString(R.string.tx_status_failed) to
                        ContextCompat.getColor(ctx, R.color.status_failed_text)
                }
            }
            tvStatus.text = statusLabel
            tvStatus.setTextColor(statusColor)
            viewStatusDot.backgroundTintList = ColorStateList.valueOf(statusColor)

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
