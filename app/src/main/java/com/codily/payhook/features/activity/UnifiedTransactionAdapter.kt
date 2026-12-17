package com.codily.payhook.features.activity

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.databinding.ItemDateHeaderBinding
import com.codily.payhook.databinding.ItemTransactionBinding
import com.codily.payhook.databinding.ItemTransactionSkeletonBinding
import com.codily.payhook.databinding.ItemTransactionsEmptyBinding
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStatus
import com.google.android.material.color.MaterialColors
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

class UnifiedTransactionAdapter(
    private val onClick: (DisplayTransaction) -> Unit,
) : ListAdapter<UnifiedListItem, RecyclerView.ViewHolder>(DiffCallback) {

    companion object {
        private const val VIEW_TYPE_HEADER = 0
        private const val VIEW_TYPE_ITEM = 1
        private const val VIEW_TYPE_SKELETON = 2
        private const val VIEW_TYPE_EMPTY = 3
    }

    fun submitGroupedItems(rows: List<UnifiedListItem>) {
        submitList(rows)
    }

    fun submitSkeletons(count: Int = 5, showHeader: Boolean = true) {
        val list = List(count) { index -> UnifiedListItem.Skeleton(count, showHeader && (index == 0)) }
        submitList(list)
    }

    fun submitEmpty(titleRes: Int, bodyRes: Int) {
        submitList(listOf(UnifiedListItem.Empty(titleRes, bodyRes)))
    }

    override fun getItemViewType(position: Int): Int {
        val row: UnifiedListItem? = getItem(position)
        return when (row) {
            is UnifiedListItem.Header -> VIEW_TYPE_HEADER
            is UnifiedListItem.Skeleton -> VIEW_TYPE_SKELETON
            is UnifiedListItem.Empty -> VIEW_TYPE_EMPTY
            is UnifiedListItem.Item,
            null -> VIEW_TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_HEADER -> HeaderViewHolder(
                ItemDateHeaderBinding.inflate(inflater, parent, false),
            )
            VIEW_TYPE_SKELETON -> SkeletonViewHolder(
                ItemTransactionSkeletonBinding.inflate(inflater, parent, false).root,
            )
            VIEW_TYPE_EMPTY -> EmptyViewHolder(
                ItemTransactionsEmptyBinding.inflate(inflater, parent, false),
            )
            else -> TransactionViewHolder(
                ItemTransactionBinding.inflate(inflater, parent, false),
                onClick,
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row: UnifiedListItem? = getItem(position)
        when (row) {
            is UnifiedListItem.Header -> (holder as HeaderViewHolder).bind(row)
            is UnifiedListItem.Item -> (holder as TransactionViewHolder).bind(row.tx)
            is UnifiedListItem.Skeleton -> (holder as SkeletonViewHolder).bind()
            is UnifiedListItem.Empty -> (holder as EmptyViewHolder).bind(row)
            null -> Unit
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
                    Formatters.formatAmount(header.totalAmount),
                )
            }
        }
    }

    class TransactionViewHolder(
        private val binding: ItemTransactionBinding,
        private val onClick: (DisplayTransaction) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(tx: DisplayTransaction) {
            val ctx = binding.root.context

            binding.tvItemSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            binding.tvItemSubtitle.text = ctx.getString(
                R.string.tx_subtitle_fmt,
                Formatters.formatRelativeDate(tx.createdAt),
                Formatters.formatTime(tx.createdAt),
            )

            binding.tvItemAmount.text = tx.amount?.let {
                ctx.getString(R.string.tx_amount_fmt, Formatters.formatAmount(it))
            } ?: "N/A"
            binding.tvItemAmount.setTextColor(
                if (tx.amount != null) {
                    MaterialColors.getColor(binding.tvItemAmount, com.google.android.material.R.attr.colorOnSurface)
                } else {
                    MaterialColors.getColor(
                        binding.tvItemAmount,
                        com.google.android.material.R.attr.colorOnSurfaceVariant,
                    )
                },
            )

            val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
            binding.tvItemUtr.text = if (utr != null) {
                ctx.getString(R.string.tx_utr_fmt, utr)
            } else {
                ctx.getString(R.string.tx_utr_pending)
            }

            val isRemoteSynced = (tx.sharedItem != null) || (tx.syncStatus == TransactionStatus.SYNC_SYNCED)
            val (statusLabel, statusColorRes) = when {
                tx.captureStatus == TransactionStatus.CAPTURE_UNMATCHED ->
                    ctx.getString(R.string.tx_status_unmatched) to R.color.status_warn
                isRemoteSynced ->
                    ctx.getString(R.string.tx_status_synced) to R.color.status_ok
                tx.captureStatus == TransactionStatus.CAPTURE_ENRICHED ->
                    ctx.getString(R.string.tx_status_enriched) to R.color.status_ok
                else ->
                    ctx.getString(R.string.tx_status_captured) to R.color.status_ok
            }
            binding.tvItemStatus.text = statusLabel
            binding.tvItemStatus.setTextColor(ContextCompat.getColor(ctx, statusColorRes))

            binding.root.setOnClickListener { onClick(tx) }
        }
    }

    class SkeletonViewHolder(view: View) : RecyclerView.ViewHolder(view) {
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
                    (oldItem.itemCount == newItem.itemCount) && (oldItem.hasHeader == newItem.hasHeader)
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
