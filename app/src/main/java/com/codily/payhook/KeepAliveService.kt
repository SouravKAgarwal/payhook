package com.codily.payhook

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.provider.Telephony
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.WorkManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class KeepAliveService : Service() {

    companion object {
        private const val TAG = "KeepAliveService"
        private const val CHANNEL_ID = "paytm_webhook_channel"
        private const val NOTIF_ID = 1001
        private const val LEGACY_HEARTBEAT_WORK_NAME = "payhook_heartbeat_periodic"
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var connectivityManager: ConnectivityManager
    private var networkCallbackRegistered = false
    private var smsObserver: ContentObserver? = null

    private val networkCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onAvailable(network: Network) {
            WebhookSender.flushQueue(applicationContext)
        }
    }

    override fun onCreate() {
        super.onCreate()
        connectivityManager = getSystemService(CONNECTIVITY_SERVICE) as ConnectivityManager
        registerNetworkListener()
        registerSmsObserverIfPermitted()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        createNotificationChannel()
        registerSmsObserverIfPermitted()

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            this.flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        val notification = NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.notif_service_title))
            .setContentText(getString(R.string.notif_service_text))
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(contentIntent)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            startForeground(NOTIF_ID, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIF_ID, notification)
        }

        serviceScope.launch {
            TransactionQueueDb.getInstance(applicationContext).pruneOldSentTransactions()
        }
        WebhookSender.flushQueue(applicationContext)
        try {
            WorkManager.getInstance(applicationContext).cancelUniqueWork(LEGACY_HEARTBEAT_WORK_NAME)
        } catch (_: Exception) {
        }

        return START_STICKY
    }

    override fun onDestroy() {
        if (networkCallbackRegistered) {
            try {
                connectivityManager.unregisterNetworkCallback(networkCallback)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unregister network callback", e)
            }
            networkCallbackRegistered = false
        }
        smsObserver?.let { observer ->
            try {
                contentResolver.unregisterContentObserver(observer)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unregister SMS observer", e)
            }
            smsObserver = null
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun registerSmsObserverIfPermitted() {
        if (smsObserver != null) return
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_SMS,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
            override fun onChange(selfChange: Boolean) {
                serviceScope.launch {
                    readLatestInboxSms()
                }
            }
        }
        try {
            contentResolver.registerContentObserver(
                Telephony.Sms.Inbox.CONTENT_URI,
                true,
                observer
            )
            smsObserver = observer
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register SMS inbox observer", e)
        }
    }

    private fun readLatestInboxSms() {
        if (!SecurePrefs.canListenForPayments(applicationContext)) return
        if (SecurePrefs.isListenerPaused(applicationContext)) return
        if (!SecurePrefs.isBankSmsEnabled(applicationContext)) return
        if (ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.READ_SMS
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        try {
            val cutoff = System.currentTimeMillis() - 60_000L
            val antiSpoofEnabled = SecurePrefs.isSmsAntiSpoofEnabled(applicationContext)
            contentResolver.query(
                Telephony.Sms.Inbox.CONTENT_URI,
                arrayOf(Telephony.Sms.BODY, Telephony.Sms.DATE, Telephony.Sms.ADDRESS),
                "${Telephony.Sms.DATE} >= ? AND ${Telephony.Sms.TYPE} = ?",
                arrayOf(cutoff.toString(), Telephony.Sms.MESSAGE_TYPE_INBOX.toString()),
                "${Telephony.Sms.DATE} DESC"
            )?.use { cursor ->
                var count = 0
                while (cursor.moveToNext() && (count < 5)) {
                    count++
                    val body = cursor.getString(0) ?: continue
                    val date = cursor.getLong(1)
                    val address = cursor.getString(2)?.trim()
                    if (antiSpoofEnabled && !SmsUtrMatcher.isAllowedSmsSender(address)) {
                        continue
                    }
                    SmsUtrMatcher.onSmsReceived(applicationContext, body, date, address)
                }
            }
        } catch (e: SecurityException) {
            Log.w(TAG, "READ_SMS permission revoked while observing inbox", e)
        } catch (e: Exception) {
            Log.w(TAG, "Error reading latest SMS from inbox", e)
        }
    }

    private fun registerNetworkListener() {
        try {
            val request = NetworkRequest.Builder()
                .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                .addCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
                .build()
            connectivityManager.registerNetworkCallback(request, networkCallback)
            networkCallbackRegistered = true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to register network callback", e)
        }
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java)?.createNotificationChannel(channel)
    }
}
