package com.codily.payhook.core.security

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.PowerManager
import android.provider.Settings
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.codily.payhook.KeepAliveService
import com.codily.payhook.R
import com.codily.payhook.domain.preferences.PreferencesRepository
import java.io.File

object PermissionHelper {

    fun isNotificationAccessGranted(context: Context): Boolean {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        return (flat != null) && flat.contains(context.packageName)
    }

    fun hasSmsPermissions(context: Context): Boolean {
        val receiveGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECEIVE_SMS,
        ) == PackageManager.PERMISSION_GRANTED
        val readGranted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS,
        ) == PackageManager.PERMISSION_GRANTED
        return receiveGranted && readGranted
    }

    fun isBatteryOptimizationIgnored(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun applyPermissionRowState(
        context: Context,
        granted: Boolean,
        icon: ImageView,
        actionBadge: TextView,
        missingActionTextRes: Int,
    ) {
        if (granted) {
            icon.setImageResource(R.drawable.ic_check_circle)
            icon.setColorFilter(ContextCompat.getColor(context, R.color.status_ok))
            actionBadge.setText(R.string.perm_status_ok)
            actionBadge.setBackgroundResource(R.drawable.bg_status_sent)
            actionBadge.setTextColor(ContextCompat.getColor(context, R.color.status_sent_text))
        } else {
            icon.setImageResource(R.drawable.ic_warning)
            icon.setColorFilter(ContextCompat.getColor(context, R.color.status_error_text))
            actionBadge.setText(missingActionTextRes)
            actionBadge.setBackgroundResource(R.drawable.bg_status_failed)
            actionBadge.setTextColor(ContextCompat.getColor(context, R.color.status_failed_text))
        }
    }

    fun openNotificationListenerSettings(activity: Activity) {
        try {
            activity.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, "Notification listener settings unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    fun openBatteryOptimizationSettings(activity: Activity) {
        try {
            activity.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, "Battery settings unavailable", Toast.LENGTH_SHORT).show()
        }
    }

    fun createManageUnknownSourcesIntent(context: Context): Intent {
        return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = "package:${context.packageName}".toUri()
        }
    }

    fun createApkInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile,
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun shouldRunKeepAliveService(
        context: Context,
        preferencesRepository: PreferencesRepository,
    ): Boolean {
        return preferencesRepository.isPairedViewerDevice() ||
            (preferencesRepository.canListenForPayments() &&
                !preferencesRepository.isListenerPaused() &&
                isNotificationAccessGranted(context))
    }

    fun startKeepAliveServiceSafely(context: Context) {
        try {
            ContextCompat.startForegroundService(
                context,
                Intent(context, KeepAliveService::class.java),
            )
        } catch (_: Exception) {
        }
    }
}
