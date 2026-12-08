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
    data class Header(val title: String) : SharedListItem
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
        var lastDate: LocalDate? = null

        for (tx in items) {
            val date = Instant.ofEpochMilli(tx.createdAt).atZone(zone).toLocalDate()
            if (date != lastDate) {
                val label = when (date) {
                    today -> "Today"
                    yesterday -> "Yesterday"
                    else -> date.format(dateHeaderFormatter)
                }
                grouped.add(SharedListItem.Header(label))
                lastDate = date
            }
            grouped.add(SharedListItem.Item(tx))
        }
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
            is SharedListItem.Header -> (holder as HeaderViewHolder).bind(row.title)
            is SharedListItem.Item -> (holder as SharedViewHolder).bind(row.item)
        }
    }

    class HeaderViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvDateHeader: TextView = itemView.findViewById(R.id.tvDateHeader)
        fun bind(title: String) {
            tvDateHeader.text = title
        }
    }

    inner class SharedViewHolder(
        itemView: View,
        private val onClick: (SharedTransactionItem) -> Unit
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

        fun bind(item: SharedTransactionItem) {
            val ctx = itemView.context

            val isSms = item.sourceApp.equals(TransactionParser.SOURCE_SMS, ignoreCase = true)
            ivSourceIcon.setImageResource(if (isSms) R.drawable.ic_sms else R.drawable.ic_payments)

            tvSender.text = item.senderName.ifBlank { "Unknown" }
            tvSubtitle.text = ctx.getString(
                R.string.tx_subtitle_fmt,
                item.sourceApp,
                timeFormat.format(Date(item.createdAt))
            )

            tvAmount.text = ctx.getString(R.string.tx_amount_fmt, amountFormat.format(item.amount))
            tvAmount.setTextColor(ContextCompat.getColor(ctx, R.color.credit_amount))

            val utr = item.upiRefNumber?.takeIf { it.isNotBlank() }
            val order = item.matchedOrder?.takeIf { it.isNotBlank() }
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

            val (statusLabel, statusColorRes) = when (item.status) {
                TransactionQueueDb.STATUS_SENT ->
                    ctx.getString(R.string.tx_status_captured) to R.color.credit_amount
                TransactionQueueDb.STATUS_PENDING ->
                    ctx.getString(R.string.tx_status_pending) to R.color.status_pending_text
                else ->
                    ctx.getString(R.string.tx_status_failed) to R.color.status_failed_text
            }
            val color = ContextCompat.getColor(ctx, statusColorRes)
            tvStatus.text = statusLabel
            tvStatus.setTextColor(color)
            viewStatusDot.backgroundTintList = ColorStateList.valueOf(color)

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
