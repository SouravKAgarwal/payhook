package com.codily.payhook.features.devices

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.PopupMenu
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.databinding.ItemConnectedDeviceBinding
import com.codily.payhook.databinding.ItemConnectedDeviceSkeletonBinding
import com.codily.payhook.domain.model.ConnectedDeviceItem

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
    private val onRemoveClick: (ConnectedDeviceItem) -> Unit,
) : ListAdapter<DeviceListItem, RecyclerView.ViewHolder>(DiffCallback) {

    companion object {
        private const val VIEW_TYPE_DEVICE = 0
        private const val VIEW_TYPE_SKELETON = 1

        private const val MENU_CHANGE_ACCESS = 1
        private const val MENU_RENAME = 2
        private const val MENU_REVOKE = 3

        fun classifyDeviceType(model: String, status: String): String {
            if (status == "PENDING") {
                return "Invited device"
            }
            val lower = model.lowercase()
            val prefix = if (lower.contains("tab") || lower.contains("pad")) "Tablet" else "Phone"
            return if (model.isBlank()) prefix else "$prefix • $model"
        }

        fun isExpiredPending(
            device: ConnectedDeviceItem,
            nowMillis: Long = System.currentTimeMillis(),
        ): Boolean {
            return (device.status == "PENDING") &&
                (device.expiresAt > 0L) &&
                (device.expiresAt < nowMillis)
        }

        fun formatLastActive(timestampMillis: Long, context: Context): String {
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

    fun submitSkeletons(count: Int = 3) {
        submitList(List(count) { DeviceListItem.Skeleton(count) })
    }

    override fun getItemViewType(position: Int): Int {
        val row: DeviceListItem? = getItem(position)
        return when (row) {
            is DeviceListItem.Skeleton -> VIEW_TYPE_SKELETON
            is DeviceListItem.DeviceRow,
            null -> VIEW_TYPE_DEVICE
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): RecyclerView.ViewHolder {
        val inflater = LayoutInflater.from(parent.context)
        return when (viewType) {
            VIEW_TYPE_SKELETON -> SkeletonViewHolder(
                ItemConnectedDeviceSkeletonBinding.inflate(inflater, parent, false),
            )
            else -> DeviceViewHolder(
                ItemConnectedDeviceBinding.inflate(inflater, parent, false),
                onRoleClick = onRoleClick,
                onRenameClick = onRenameClick,
                onRemoveClick = onRemoveClick,
            )
        }
    }

    override fun onBindViewHolder(holder: RecyclerView.ViewHolder, position: Int) {
        val row: DeviceListItem? = getItem(position)
        when (row) {
            is DeviceListItem.DeviceRow -> (holder as DeviceViewHolder).bind(row.device, row.canManage)
            is DeviceListItem.Skeleton -> (holder as SkeletonViewHolder).bind()
            null -> Unit
        }
    }

    class DeviceViewHolder(
        private val binding: ItemConnectedDeviceBinding,
        private val onRoleClick: (ConnectedDeviceItem) -> Unit,
        private val onRenameClick: (ConnectedDeviceItem) -> Unit,
        private val onRemoveClick: (ConnectedDeviceItem) -> Unit,
    ) : RecyclerView.ViewHolder(binding.root) {

        fun bind(dev: ConnectedDeviceItem, canManage: Boolean) {
            val ctx = binding.root.context
            val isPending = dev.status == "PENDING"

            binding.tvDeviceItemName.text = dev.deviceName.ifBlank { dev.deviceId }
            binding.tvDeviceItemSubtitle.text = classifyDeviceType(dev.model, dev.status)
            binding.llDeviceStatusBadge.visibility =
                if (isPending) View.VISIBLE else View.GONE
            if (isPending) {
                binding.llDeviceStatusBadge.setBackgroundResource(R.drawable.bg_status_pending)
                binding.tvDeviceStatusText.setText(R.string.badge_pending_pair)
            }
            binding.tvDeviceItemMeta.text = if (isPending) {
                ctx.getString(R.string.device_waiting_to_connect)
            } else {
                formatLastActive(dev.lastSeenAt, ctx)
            }

            if (canManage) {
                binding.btnDeviceOptions.visibility = View.VISIBLE
                binding.btnDeviceOptions.setOnClickListener { anchor ->
                    PopupMenu(ctx, anchor).apply {
                        if (!isPending) {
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
                            }
                            true
                        }
                        show()
                    }
                }
            } else {
                binding.btnDeviceOptions.visibility = View.GONE
                binding.btnDeviceOptions.setOnClickListener(null)
            }
        }
    }

    class SkeletonViewHolder(
        binding: ItemConnectedDeviceSkeletonBinding,
    ) : RecyclerView.ViewHolder(binding.root) {
        fun bind() = Unit
    }

    private object DiffCallback : DiffUtil.ItemCallback<DeviceListItem>() {
        override fun areItemsTheSame(oldItem: DeviceListItem, newItem: DeviceListItem): Boolean {
            return when (oldItem) {
                is DeviceListItem.DeviceRow if newItem is DeviceListItem.DeviceRow ->
                    oldItem.device.deviceId == newItem.device.deviceId
                is DeviceListItem.Skeleton if newItem is DeviceListItem.Skeleton ->
                    oldItem.itemCount == newItem.itemCount
                else -> false
            }
        }

        override fun areContentsTheSame(oldItem: DeviceListItem, newItem: DeviceListItem): Boolean {
            return oldItem == newItem
        }
    }
}
