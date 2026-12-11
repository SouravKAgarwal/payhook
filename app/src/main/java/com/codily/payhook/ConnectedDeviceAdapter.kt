package com.codily.payhook

import android.content.res.ColorStateList
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.color.MaterialColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ConnectedDeviceRow(
    val device: ConnectedDeviceItem,
    val canManage: Boolean
)

class ConnectedDeviceAdapter(
    private val onRoleClick: (ConnectedDeviceItem) -> Unit,
    private val onRenameClick: (ConnectedDeviceItem) -> Unit,
    private val onRemoveClick: (ConnectedDeviceItem) -> Unit
) : ListAdapter<ConnectedDeviceRow, ConnectedDeviceAdapter.DeviceViewHolder>(DiffCallback) {

    private val timeFormat = SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault())

    fun submitDevices(devices: List<ConnectedDeviceItem>, canManage: Boolean) {
        submitList(devices.map { ConnectedDeviceRow(it, canManage) })
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): DeviceViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_connected_device, parent, false)
        return DeviceViewHolder(view)
    }

    override fun onBindViewHolder(holder: DeviceViewHolder, position: Int) {
        holder.bind(getItem(position))
    }

    inner class DeviceViewHolder(itemView: View) : RecyclerView.ViewHolder(itemView) {
        private val tvName: TextView = itemView.findViewById(R.id.tvDeviceItemName)
        private val tvSubtitle: TextView = itemView.findViewById(R.id.tvDeviceItemSubtitle)
        private val llBadge: LinearLayout = itemView.findViewById(R.id.llDeviceStatusBadge)
        private val viewDot: View = itemView.findViewById(R.id.viewDeviceStatusDot)
        private val tvStatusText: TextView = itemView.findViewById(R.id.tvDeviceStatusText)
        private val tvMeta: TextView = itemView.findViewById(R.id.tvDeviceItemMeta)
        private val btnRole: TextView = itemView.findViewById(R.id.btnDeviceRole)
        private val btnRename: TextView = itemView.findViewById(R.id.btnDeviceRename)
        private val btnRemove: TextView = itemView.findViewById(R.id.btnDeviceRemove)

        fun bind(row: ConnectedDeviceRow) {
            val ctx = itemView.context
            val dev = row.device

            tvName.text = dev.deviceName.ifBlank { dev.deviceId }
            val roleLabel = when (dev.role) {
                "OWNER" -> ctx.getString(R.string.device_full_access)
                "RELAY" -> ctx.getString(R.string.device_receive_view)
                else -> ctx.getString(R.string.device_view_only)
            }
            val modelLabel = dev.model.takeIf { it.isNotBlank() && it != "Pending pairing" }
            tvSubtitle.text = if (modelLabel != null) {
                "$roleLabel · $modelLabel"
            } else {
                roleLabel
            }

            when (dev.status) {
                "ONLINE" -> {
                    llBadge.visibility = View.GONE
                }
                "PENDING" -> {
                    llBadge.visibility = View.VISIBLE
                    val dotColor = ContextCompat.getColor(ctx, R.color.status_warn)
                    val textColor = ContextCompat.getColor(ctx, R.color.status_pending_text)
                    llBadge.setBackgroundResource(R.drawable.bg_status_pending)
                    viewDot.backgroundTintList = ColorStateList.valueOf(dotColor)
                    tvStatusText.setText(R.string.badge_pending_pair)
                    tvStatusText.setTextColor(textColor)
                }
                else -> {
                    llBadge.visibility = View.VISIBLE
                    val textColor = ContextCompat.getColor(ctx, R.color.status_failed_text)
                    llBadge.setBackgroundResource(R.drawable.bg_status_failed)
                    viewDot.backgroundTintList = ColorStateList.valueOf(textColor)
                    tvStatusText.setText(R.string.badge_revoked)
                    tvStatusText.setTextColor(textColor)
                }
            }

            tvMeta.text = when {
                dev.status == "PENDING" && !dev.pairingCode.isNullOrBlank() ->
                    "Code: ${dev.pairingCode}"
                dev.lastSeenAt > 0L ->
                    formatRelativeOrTime(dev.lastSeenAt)
                else ->
                    ctx.getString(R.string.device_active_now)
            }

            if (row.canManage) {
                btnRole.visibility = if (dev.role != "OWNER") View.VISIBLE else View.GONE
                btnRename.visibility = View.VISIBLE
                btnRemove.visibility = if (dev.role != "OWNER") View.VISIBLE else View.GONE
                btnRole.setOnClickListener { onRoleClick(dev) }
                btnRename.setOnClickListener { onRenameClick(dev) }
                btnRemove.setOnClickListener { onRemoveClick(dev) }
            } else {
                btnRole.visibility = View.GONE
                btnRename.visibility = View.GONE
                btnRemove.visibility = View.GONE
            }

            val mutedColor = MaterialColors.getColor(tvMeta, com.google.android.material.R.attr.colorOnSurfaceVariant)
            tvMeta.setTextColor(mutedColor)
        }

        private fun formatRelativeOrTime(timestampMillis: Long): String {
            val diffSec = ((System.currentTimeMillis() - timestampMillis) / 1000L).coerceAtLeast(0L)
            return when {
                diffSec < 60L -> "Synced just now"
                diffSec < 3600L -> "Synced ${diffSec / 60L}m ago"
                diffSec < 86_400L -> "Synced ${diffSec / 3600L}h ago"
                else -> "Synced ${timeFormat.format(Date(timestampMillis))}"
            }
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<ConnectedDeviceRow>() {
        override fun areItemsTheSame(oldItem: ConnectedDeviceRow, newItem: ConnectedDeviceRow): Boolean {
            return oldItem.device.deviceId == newItem.device.deviceId
        }

        override fun areContentsTheSame(oldItem: ConnectedDeviceRow, newItem: ConnectedDeviceRow): Boolean {
            return oldItem == newItem
        }
    }
}
