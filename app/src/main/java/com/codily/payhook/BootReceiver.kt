package com.codily.payhook

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.core.content.ContextCompat
import com.codily.payhook.data.sync.FirebaseSyncScheduler

class BootReceiver : BroadcastReceiver() {

    companion object {
        private const val TAG = "BootReceiver"
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) {
            val appContext = context.applicationContext
            FirebaseSyncScheduler.enqueuePendingSync(appContext)
            if (SecurePrefs.canListenForPayments(appContext) &&
                PermissionHelper.isNotificationAccessGranted(appContext)
            ) {
                val serviceIntent = Intent(context, KeepAliveService::class.java)
                try {
                    ContextCompat.startForegroundService(context, serviceIntent)
                } catch (e: Exception) {
                    Log.w(TAG, "Unable to start KeepAliveService on boot: ${e.javaClass.simpleName}")
                }
            }
        }
    }
}
