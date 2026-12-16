package com.codily.payhook

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.codily.payhook.databinding.ItemConnectedDeviceBinding
import com.codily.payhook.databinding.ItemConnectedDeviceSkeletonBinding

sealed interface DeviceListItem {
    data class DeviceRow(
        val device: ConnectedDeviceItem,
        val canManage: Boolean,
    ) : DeviceListItem
    data class Skeleton(val itemCount: Int) : DeviceListItem
}

class ConnectedDeviceAdapter(
    private val onRoleClick: (ConnectedDeviceItem) -> Unit,
    private val onRenameClick: (ConnectedDeviceItem) -> Unit,
    private val onRemoveClick: (ConnectedDeviceItem) -> Unit
) : ListAdapter<DeviceListItem, RecyclerView.ViewHolder>(DiffCallback) {

    companion object {
        private const val VIEW_TYPE_ITEM = 0
        private const val VIEW_TYPE_SKELETON = 1
        private const val MENU_CHANGE_ACCESS = 1
        private const val MENU_RENAME = 2
        private const val MENU_REVOKE = 3

        fun classifyDeviceType(model: String, status: String): String {
            if (status == "PENDING" || model.equals("Pending pairing", ignoreCase = true)) {
                return "Pending Invitation"
            }
            val cleanModel = model.trim()
            if (cleanModel.isEmpty()) return "Android Phone"
            val lower = cleanModel.lowercase()
            val prefix = if (lower.contains("tab") || lower.contains("pad")) "Tablet" else "Phone"
            return "$prefix · $cleanModel"
        }

        fun isExpiredPending(
            device: ConnectedDeviceItem,
            nowMillis: Long = System.currentTimeMillis(),
        ): Boolean {
            return device.status == "PENDING" &&
                device.expiresAt > 0L &&
                device.expiresAt < nowMillis
        }

        fun formatLastActive(timestampMillis: Long, context: android.content.Context): String {
            if (timestampMillis <= 0L) {
                return context.getString(R.string.device_last_active_unknown)
            }
            val diffSec = ((System.currentTimeMillis() - timestampMillis) / 1000L).coerceAtLeast(0L)
            return when {
                diffSec < 60L -> context.getString(R.string.device_last_active_just_now)
                diffSec < 3600L -> context.getString(R.string.device_last_active_minutes_fmt, diffSec / 60L)
                diffSec < 86_400L -> context.getString(R.string.device_last_active_hours_fmt, diffSec / 3600L)
                else -> context.getString(
                    R.string.device_last_active_time_fmt,
                    Formatters.formatShortDateTime(timestampMillis),
                )
            }
        }
    }

    fun submitDevices(devices: List<ConnectedDeviceItem>, canManage: Boolean) {
        submitList(devices.map { DeviceListItem.DeviceRow(it, canManage) })
    }

    fun submitSkeletons(count: Int) {
        submitList(List(count) { DeviceListItem.Skeleton(1) })
    }

    override fun getItemViewType(position: Int): Int {
        return when (getItem(position)) {
            is DeviceListItem.Skeleton -> VIEW_TYPE_SKELETON
            else -> VIEW_TYPE_ITEM
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        return when (viewType) {
            VIEW_TYPE_SKELETON -> SkeletonViewHolder(
                ItemConnectedDeviceSkeletonBinding.inflate(LayoutInflater.from(parent.context), parent, false)
            )
            else -> DeviceViewHolder(
                ItemConnectedDeviceBinding.inflate(
                    LayoutInflater.from(parent.context),
                    parent,
                    false
                )
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        when (val item = getItem(position)) {
            is DeviceListItem.DeviceRow -> (holder as DeviceViewHolder).bind(item)
            is DeviceListItem.Skeleton -> (holder as SkeletonViewHolder).bind()
        }
    }

    inner class DeviceViewHolder(
        private val binding: ItemConnectedDeviceBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(row: DeviceListItem.DeviceRow) {
            val ctx = binding.root.context
            val dev = row.device

            binding.tvDeviceItemName.text = dev.deviceName.ifBlank { dev.deviceId }
            binding.tvDeviceItemSubtitle.text = classifyDeviceType(dev.model, dev.status)
            binding.llDeviceStatusBadge.visibility =
                if (dev.status == "PENDING") View.VISIBLE else View.GONE
            if (dev.status == "PENDING") {
                binding.llDeviceStatusBadge.setBackgroundResource(R.drawable.bg_status_pending)
                binding.tvDeviceStatusText.setText(R.string.badge_pending_pair)
            }
            binding.tvDeviceItemMeta.text = if (dev.status == "PENDING") {
                ctx.getString(R.string.device_waiting_to_connect)
            } else {
                formatLastActive(dev.lastSeenAt, ctx)
            }

            if (row.canManage) {
                binding.btnDeviceOptions.visibility = View.VISIBLE
                binding.btnDeviceOptions.setOnClickListener { anchor ->
                    PopupMenu(ctx, anchor).apply {
                        if (dev.role != "OWNER") {
                            menu.add(0, MENU_CHANGE_ACCESS, 0, R.string.device_change_access)
                        }
                        menu.add(0, MENU_RENAME, 1, R.string.btn_rename_device)
                        if (dev.role != "OWNER") {
                            menu.add(0, MENU_REVOKE, 2, R.string.btn_remove_device)
                        }
                        setOnMenuItemClickListener { item ->
                            when (item.itemId) {
                                MENU_CHANGE_ACCESS -> onRoleClick(dev)
                                MENU_RENAME -> onRenameClick(dev)
                                MENU_REVOKE -> onRemoveClick(dev)
                                else -> return@setOnMenuItemClickListener false
                            }
                            true
                        }
                    }.show()
                }
            } else {
                binding.btnDeviceOptions.visibility = View.GONE
            }
        }

    }

    class SkeletonViewHolder(
        binding: ItemConnectedDeviceSkeletonBinding
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind() {
            // Layout is already item_connected_device_skeleton.xml which has the right structure
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<DeviceListItem>() {
        override fun areItemsTheSame(oldItem: DeviceListItem, newItem: DeviceListItem): Boolean {
            return when (oldItem) {
                is DeviceListItem.DeviceRow if newItem is DeviceListItem.DeviceRow ->
                    oldItem.device.deviceId == newItem.device.deviceId
                is DeviceListItem.Skeleton if newItem is DeviceListItem.Skeleton ->
                    true
                else -> false
            }
        }

        override fun areContentsTheSame(oldItem: DeviceListItem, newItem: DeviceListItem): Boolean {
            return oldItem == newItem
        }
    }
}
