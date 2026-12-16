package com.codily.payhook

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.codily.payhook.databinding.ItemDateHeaderBinding
import com.codily.payhook.databinding.ItemTransactionBinding
import com.codily.payhook.databinding.ItemTransactionSkeletonBinding
import com.codily.payhook.databinding.ItemTransactionsEmptyBinding
import com.google.android.material.color.MaterialColors
import java.time.LocalDate
import java.time.ZoneId

sealed interface UnifiedListItem {
    data class Header(val title: String, val isToday: Boolean, val totalAmount: Double) : UnifiedListItem
    data class Item(val tx: DisplayTransaction) : UnifiedListItem
    data class Skeleton(val itemCount: Int, val hasHeader: Boolean) : UnifiedListItem
    data class Empty(val titleRes: Int, val bodyRes: Int) : UnifiedListItem
}

class UnifiedTransactionAdapter(
    private val onClick: (DisplayTransaction) -> Unit,
) : ListAdapter<UnifiedListItem, RecyclerView.ViewHolder>(DiffCallback) {

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ITEM = 1
        private const val VIEW_TYPE_SKELETON = 2
        private const val VIEW_TYPE_EMPTY = 3
    }

    fun submitTransactions(items: List<DisplayTransaction>) {
        if (items.isEmpty()) {
            submitList(emptyList())
            return
        }
        val zone = ZoneId.systemDefault()
        val today = LocalDate.now(zone)
        val yesterday = today.minusDays(1)
        val grouped = ArrayList<UnifiedListItem>(items.size + 4)

        var currentDate: LocalDate? = null
        var currentLabel = ""
        var currentIsToday = false
        val currentBucket = ArrayList<DisplayTransaction>()

        fun flushGroup() {
            if (currentBucket.isEmpty()) return
            val sum = currentBucket.sumOf { it.amount ?: 0.0 }
            grouped.add(UnifiedListItem.Header(currentLabel, currentIsToday, sum))
            for (tx in currentBucket) {
                grouped.add(UnifiedListItem.Item(tx))
            }
            currentBucket.clear()
        }

        for (tx in items) {
            val date = Formatters.toLocalDate(tx.createdAt, zone)
            if (date != currentDate) {
                flushGroup()
                currentDate = date
                currentIsToday = (date == today)
                currentLabel = when (date) {
                    today -> "Today"
                    yesterday -> "Yesterday"
                    else -> Formatters.formatDateHeader(date)
                }
            }
            currentBucket.add(tx)
        }
        flushGroup()
        submitList(grouped)
    }

    fun submitSkeletons(count: Int, includeHeader: Boolean = true) {
        val skeleton = UnifiedListItem.Skeleton(count, includeHeader)
        submitList(listOf(skeleton))
    }

    fun submitEmpty(titleRes: Int, bodyRes: Int) {
        submitList(listOf(UnifiedListItem.Empty(titleRes, bodyRes)))
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is UnifiedListItem.Header -> VIEW_TYPE_HEADER
            is UnifiedListItem.Item -> VIEW_TYPE_ITEM
            is UnifiedListItem.Skeleton -> VIEW_TYPE_SKELETON
            is UnifiedListItem.Empty -> VIEW_TYPE_EMPTY
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> HeaderViewHolder(
                ItemDateHeaderBinding.inflate(inflater, parent, false)
            )
            VIEW_TYPE_SKELETON -> SkeletonViewHolder(
                ItemTransactionSkeletonBinding.inflate(inflater, parent, false).root
            )
            VIEW_TYPE_EMPTY -> EmptyViewHolder(
                ItemTransactionsEmptyBinding.inflate(inflater, parent, false)
            )
            else -> TransactionViewHolder(
                ItemTransactionBinding.inflate(inflater, parent, false),
                onClick
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val row = getItem(position)) {
            is UnifiedListItem.Header -> (holder as HeaderViewHolder).bind(row)
            is UnifiedListItem.Item -> (holder as TransactionViewHolder).bind(row.tx)
            is UnifiedListItem.Skeleton -> (holder as SkeletonViewHolder).bind()
            is UnifiedListItem.Empty -> (holder as EmptyViewHolder).bind(row)
        }
    }

    class HeaderViewHolder(
        private val binding: ItemDateHeaderBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(header: UnifiedListItem.Header) {
            binding.tvDateHeader.text = header.title
            binding.tvDateTotal.text = if (header.isToday) {
                binding.root.context.getString(R.string.date_header_sorted_newest)
            } else {
                binding.root.context.getString(
                    R.string.date_header_total_fmt,
                    Formatters.formatAmount(header.totalAmount)
                )
            }
        }
    }

    class TransactionViewHolder(
        private val binding: ItemTransactionBinding,
        private val onClick: (DisplayTransaction) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        private val cachedFallbackDeviceName: String by lazy {
            SecurePrefs.getDeviceName(binding.root.context)
        }

        fun bind(tx: DisplayTransaction) {
            val ctx = binding.root.context
            val deviceLabel = tx.deviceName?.takeIf { it.isNotBlank() }
                ?: cachedFallbackDeviceName

            binding.tvItemSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            binding.tvItemSubtitle.text = ctx.getString(
                R.string.tx_subtitle_fmt,
                Formatters.formatTime(tx.createdAt),
                deviceLabel
            )

            binding.tvItemAmount.text = tx.amount?.let {
                ctx.getString(R.string.tx_amount_fmt, Formatters.formatAmount(it))
            } ?: "N/A"
            binding.tvItemAmount.setTextColor(
                if (tx.amount != null) {
                    MaterialColors.getColor(binding.tvItemAmount, com.google.android.material.R.attr.colorOnSurface)
                } else {
                    MaterialColors.getColor(binding.tvItemAmount, com.google.android.material.R.attr.colorOnSurfaceVariant)
                }
            )

            val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
            binding.tvItemUtr.text = if (utr != null) {
                ctx.getString(R.string.tx_utr_fmt, utr)
            } else {
                ctx.getString(R.string.tx_utr_pending)
            }

            val isRemoteSynced = tx.sharedItem != null || tx.syncStatus == TransactionQueueDb.SYNC_SYNCED
            val (statusLabel, statusColorRes) = when {
                tx.captureStatus == TransactionQueueDb.CAPTURE_UNMATCHED ->
                    ctx.getString(R.string.tx_status_unmatched) to R.color.status_warn
                isRemoteSynced ->
                    ctx.getString(R.string.tx_status_synced) to R.color.status_ok
                tx.captureStatus == TransactionQueueDb.CAPTURE_ENRICHED ->
                    ctx.getString(R.string.tx_status_enriched) to R.color.status_ok
                else ->
                    ctx.getString(R.string.tx_status_captured) to R.color.status_ok
            }
            binding.tvItemStatus.text = statusLabel
            binding.tvItemStatus.setTextColor(ContextCompat.getColor(ctx, statusColorRes))

            binding.root.setOnClickListener { onClick(tx) }
        }
    }

    class SkeletonViewHolder(
        root: View
    ) : RecyclerView.ViewHolder(root) {
        fun bind() = Unit
    }

    class EmptyViewHolder(
        private val binding: ItemTransactionsEmptyBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind(item: UnifiedListItem.Empty) {
            binding.tvEmptyTitle.setText(item.titleRes)
            binding.tvEmptyBody.setText(item.bodyRes)
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<UnifiedListItem>() {
        override fun areItemsTheSame(oldItem: UnifiedListItem, newItem: UnifiedListItem): Boolean {
            return when (oldItem) {
                is UnifiedListItem.Header if newItem is UnifiedListItem.Header ->
                    oldItem.title == newItem.title
                is UnifiedListItem.Item if newItem is UnifiedListItem.Item ->
                    oldItem.tx.stableId == newItem.tx.stableId
                is UnifiedListItem.Skeleton if newItem is UnifiedListItem.Skeleton ->
                    oldItem.itemCount == newItem.itemCount && oldItem.hasHeader == newItem.hasHeader
                is UnifiedListItem.Empty if newItem is UnifiedListItem.Empty ->
                    true
                else -> false
            }
        }

        override fun areContentsTheSame(oldItem: UnifiedListItem, newItem: UnifiedListItem): Boolean {
            return oldItem == newItem
        }
    }
}
