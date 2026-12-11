package com.codily.payhook

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.button.MaterialButton
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class WebhookLogRow(
    val record: TransactionRecord,
    val webhookHost: String,
    val webhookConfigured: Boolean
)

class WebhookLogAdapter(
    private val onRetryClick: (TransactionRecord) -> Unit,
    private val onOpenReceipt: (TransactionRecord) -> Unit
) : ListAdapter<WebhookLogRow, WebhookLogAdapter.WebhookLogViewHolder>(DiffCallback) {

    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
    private val amountFormat = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))
    private val expandedIds = HashSet<Long>()

    fun submitLogs(records: List<TransactionRecord>, webhookHost: String, webhookConfigured: Boolean) {
        submitList(records.map { WebhookLogRow(it, webhookHost, webhookConfigured) })
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): WebhookLogViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_webhook_delivery, parent, false)
        return WebhookLogViewHolder(view)
    }

    override fun onBindViewHolder(holder: WebhookLogViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class WebhookLogViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvTitle: TextView = itemView.findViewById(R.id.tvWhTitle)
        private val tvUtr: TextView = itemView.findViewById(R.id.tvWhUtr)
        private val llStatusBadge: LinearLayout = itemView.findViewById(R.id.llWhStatusBadge)
        private val ivStatusIcon: ImageView = itemView.findViewById(R.id.ivWhStatusIcon)
        private val tvStatusText: TextView = itemView.findViewById(R.id.tvWhStatusText)

        private val layoutFailedBox: LinearLayout = itemView.findViewById(R.id.layoutWhFailedBox)
        private val tvErrorMsg: TextView = itemView.findViewById(R.id.tvWhErrorMsg)
        private val tvFailedSub: TextView = itemView.findViewById(R.id.tvWhFailedSub)
        private val btnRetry: MaterialButton = itemView.findViewById(R.id.btnWhRetry)

        private val layoutSentFooter: LinearLayout = itemView.findViewById(R.id.layoutWhSentFooter)
        private val tvSentMeta: TextView = itemView.findViewById(R.id.tvWhSentMeta)
        private val tvDeliveredLabel: TextView = itemView.findViewById(R.id.tvWhDeliveredLabel)

        private val layoutDetails: LinearLayout = itemView.findViewById(R.id.layoutWhDetails)
        private val tvDetailsText: TextView = itemView.findViewById(R.id.tvWhDetailsText)
        private val tvOpenReceipt: TextView = itemView.findViewById(R.id.tvWhOpenReceipt)

        fun bind(row: WebhookLogRow) {
            val ctx = itemView.context
            val tx = row.record
            val amountStr = tx.amount?.let { amountFormat.format(it) } ?: "0.00"
            val senderStr = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            tvTitle.text = ctx.getString(R.string.tx_amount_sender_fmt, amountStr, senderStr)

            val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
            tvUtr.text = if (utr != null) {
                ctx.getString(R.string.tx_utr_fmt, utr)
            } else {
                ctx.getString(R.string.tx_utr_pending)
            }

            val deviceLabel = tx.deviceName?.takeIf { it.isNotBlank() }
                ?: SecurePrefs.getDeviceName(ctx)
            val timeStr = timeFormat.format(Date(tx.createdAt))

            val isFailed = tx.status == TransactionQueueDb.STATUS_FAILED
            val isPendingWithWebhook = row.webhookConfigured && tx.status == TransactionQueueDb.STATUS_PENDING
            val isNeedsRetry = isFailed || isPendingWithWebhook

            if (isNeedsRetry) {
                llStatusBadge.visibility = View.VISIBLE
                if (isFailed) {
                    llStatusBadge.setBackgroundResource(R.drawable.bg_status_failed)
                    ivStatusIcon.setImageResource(R.drawable.ic_error)
                    ivStatusIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_failed_text))
                    tvStatusText.setText(R.string.tx_status_failed)
                    tvStatusText.setTextColor(ContextCompat.getColor(ctx, R.color.status_failed_text))
                    tvErrorMsg.setTextColor(ContextCompat.getColor(ctx, R.color.status_error_text))
                } else {
                    llStatusBadge.setBackgroundResource(R.drawable.bg_status_pending)
                    ivStatusIcon.setImageResource(R.drawable.ic_schedule)
                    ivStatusIcon.imageTintList = ColorStateList.valueOf(ContextCompat.getColor(ctx, R.color.status_pending_text))
                    tvStatusText.setText(R.string.tx_status_pending)
                    tvStatusText.setTextColor(ContextCompat.getColor(ctx, R.color.status_pending_text))
                    tvErrorMsg.setTextColor(ContextCompat.getColor(ctx, R.color.status_warn))
                }

                tvErrorMsg.text = tx.lastError?.takeIf { it.isNotBlank() }
                    ?: ctx.getString(R.string.webhooks_could_not_reach)
                tvFailedSub.text = ctx.getString(R.string.webhooks_tap_retry_fmt, timeStr)

                layoutFailedBox.visibility = View.VISIBLE
                layoutSentFooter.visibility = View.GONE
                layoutDetails.visibility = View.GONE

                btnRetry.setOnClickListener {
                    onRetryClick(tx)
                }
                itemView.setOnClickListener {
                    onOpenReceipt(tx)
                }
            } else {
                llStatusBadge.visibility = View.GONE

                layoutFailedBox.visibility = View.GONE
                layoutSentFooter.visibility = View.VISIBLE

                tvSentMeta.text = ctx.getString(R.string.tx_subtitle_fmt, timeStr, deviceLabel)
                tvDeliveredLabel.setText(
                    if (tx.status == TransactionQueueDb.STATUS_SENT) {
                        R.string.webhooks_delivered
                    } else {
                        R.string.webhooks_local_only
                    }
                )

                val hostLabel = row.webhookHost.ifBlank { "local store" }
                tvDetailsText.text = if (tx.status == TransactionQueueDb.STATUS_SENT) {
                    ctx.getString(R.string.webhooks_sent_verified_fmt, hostLabel)
                } else {
                    ctx.getString(R.string.webhooks_local_only)
                }

                val isExpanded = expandedIds.contains(tx.id)
                layoutDetails.visibility = if (isExpanded) View.VISIBLE else View.GONE

                itemView.setOnClickListener {
                    if (expandedIds.contains(tx.id)) {
                        expandedIds.remove(tx.id)
                        layoutDetails.visibility = View.GONE
                    } else {
                        expandedIds.add(tx.id)
                        layoutDetails.visibility = View.VISIBLE
                    }
                }
                tvOpenReceipt.setOnClickListener {
                    onOpenReceipt(tx)
                }
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<WebhookLogRow>() {
        override fun areItemsTheSame(oldItem: WebhookLogRow, newItem: WebhookLogRow): Boolean {
            return oldItem.record.id == newItem.record.id
        }

        override fun areContentsTheSame(oldItem: WebhookLogRow, newItem: WebhookLogRow): Boolean {
            return oldItem == newItem
        }
    }
}
