package com.codily.payhook.features.devices

import android.content.Context
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.domain.model.ConnectedDeviceItem

object DeviceDisplayRules {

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
