package com.codily.payhook.features.transactiondetail

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.res.ColorStateList
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.databinding.BottomSheetTransactionBinding
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStatus
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.color.MaterialColors

object TransactionDetailSheet {

    private data class StatusStyle(
        val label: String,
        val bgRes: Int,
        val textColorRes: Int,
        val dotColorRes: Int,
    )

    fun show(
        activity: AppCompatActivity,
        tx: DisplayTransaction,
        canDelete: Boolean,
        onDelete: (onConfirmed: () -> Unit) -> Unit,
    ) {
        val dialog = BottomSheetDialog(activity)
        val binding = BottomSheetTransactionBinding.inflate(activity.layoutInflater)
        dialog.setContentView(binding.root)

        binding.tvSheetAmount.text = tx.amount?.let {
            activity.getString(R.string.tx_amount_fmt, Formatters.formatAmount(it))
        } ?: "N/A"
        binding.tvSheetAmount.setTextColor(
            if (tx.amount != null) {
                MaterialColors.getColor(binding.tvSheetAmount, com.google.android.material.R.attr.colorOnSurface)
            } else {
                MaterialColors.getColor(binding.tvSheetAmount, com.google.android.material.R.attr.colorOnSurfaceVariant)
            },
        )

        binding.tvSheetTime.text = Formatters.formatDateTime(tx.createdAt)
        binding.tvSheetSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
        binding.tvSheetSourceApp.text = tx.sourceApp.ifBlank { "PayHook" }
        binding.tvSheetSource.text = tx.deviceName?.takeIf { it.isNotBlank() }
            ?: activity.getString(R.string.app_name)

        val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
        binding.tvSheetUtr.text = utr ?: "—"
        binding.btnCopyUtr.visibility = if (utr != null) View.VISIBLE else View.GONE
        binding.btnCopyUtr.setOnClickListener {
            if (utr != null) {
                val clipboard = activity.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("UTR", utr))
                Toast.makeText(activity, "UTR copied", Toast.LENGTH_SHORT).show()
            }
        }

        binding.tvSheetCaptureStatus.text = when (tx.captureStatus) {
            TransactionStatus.CAPTURE_ENRICHED -> activity.getString(R.string.tx_capture_enriched)
            TransactionStatus.CAPTURE_UNMATCHED -> activity.getString(R.string.tx_capture_unmatched)
            TransactionStatus.CAPTURE_IGNORED -> activity.getString(R.string.tx_capture_ignored)
            else -> activity.getString(R.string.tx_capture_captured)
        }

        val effectiveSyncStatus = if (tx.sharedItem != null) {
            TransactionStatus.SYNC_SYNCED
        } else {
            tx.syncStatus
        }
        binding.tvSheetSyncStatus.text = when (effectiveSyncStatus) {
            TransactionStatus.SYNC_SYNCED -> activity.getString(R.string.tx_sync_synced)
            TransactionStatus.SYNC_PENDING -> activity.getString(R.string.tx_sync_pending)
            TransactionStatus.SYNC_FAILED -> activity.getString(R.string.tx_sync_failed)
            else -> activity.getString(R.string.tx_sync_local)
        }

        val isSynced = (tx.sharedItem != null) || (tx.syncStatus == TransactionStatus.SYNC_SYNCED)
        val (label, bgRes, textColorRes, dotColorRes) = when {
            tx.captureStatus == TransactionStatus.CAPTURE_UNMATCHED ->
                StatusStyle(
                    label = activity.getString(R.string.tx_status_unmatched),
                    bgRes = R.drawable.bg_status_pending,
                    textColorRes = R.color.status_pending_text,
                    dotColorRes = R.color.status_pending_text,
                )
            isSynced ->
                StatusStyle(
                    label = activity.getString(R.string.tx_status_synced),
                    bgRes = R.drawable.bg_status_sent,
                    textColorRes = R.color.status_sent_text,
                    dotColorRes = R.color.status_ok,
                )
            tx.captureStatus == TransactionStatus.CAPTURE_ENRICHED ->
                StatusStyle(
                    label = activity.getString(R.string.tx_status_enriched),
                    bgRes = R.drawable.bg_status_sent,
                    textColorRes = R.color.status_sent_text,
                    dotColorRes = R.color.status_ok,
                )
            else ->
                StatusStyle(
                    label = activity.getString(R.string.tx_status_captured),
                    bgRes = R.drawable.bg_status_sent,
                    textColorRes = R.color.status_sent_text,
                    dotColorRes = R.color.status_ok,
                )
        }
        binding.llSheetStatusBadge.setBackgroundResource(bgRes)
        binding.tvSheetStatus.text = label
        binding.tvSheetStatus.setTextColor(ContextCompat.getColor(activity, textColorRes))
        binding.viewSheetStatusDot.backgroundTintList = ColorStateList.valueOf(
            ContextCompat.getColor(activity, dotColorRes),
        )

        if (canDelete) {
            binding.btnSheetDelete.visibility = View.VISIBLE
            binding.btnSheetDelete.setOnClickListener {
                onDelete { dialog.dismiss() }
            }
        } else {
            binding.btnSheetDelete.visibility = View.GONE
        }

        binding.btnSheetClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }
}
