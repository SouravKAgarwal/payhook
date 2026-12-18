package com.codily.payhook

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.service.notification.NotificationListenerService
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.codily.payhook.core.security.PermissionHelper
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.TransactionRetentionPolicy
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject
import kotlin.time.Duration.Companion.hours

/**
 * Persistent foreground service keeping notification capture and ecosystem RTDB sync active
 * while maintaining scheduled retention cleanup of local transaction records.
 */
@AndroidEntryPoint
class KeepAliveService : Service() {

    companion object {
        private const val TAG = "KeepAliveService"
        private const val CHANNEL_ID = "payhook_keepalive"
        private const val NOTIFICATION_ID = 1001

        internal fun shouldStayActive(preferencesRepository: PreferencesRepository): Boolean {
            return preferencesRepository.isPairedViewerDevice() ||
                (preferencesRepository.canListenForPayments() && !preferencesRepository.isListenerPaused())
        }
    }

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var transactionRepository: TransactionRepository

    @Inject
    lateinit var ecosystemCoordinator: EcosystemCoordinator

    @Inject
    @IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    private var maintenanceScope: CoroutineScope? = null

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        val scope = CoroutineScope(SupervisorJob() + ioDispatcher)
        maintenanceScope = scope
        scope.launch {
            while (isActive) {
                try {
                    transactionRepository.pruneOldTransactions(TransactionRetentionPolicy.DEFAULT_DAYS)
                } catch (e: Exception) {
                    Log.w(TAG, "Scheduled retention prune failed", e)
                }
                delay(12.hours)
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Call startForeground immediately even if we immediately stopSelf(); otherwise
        // startForegroundService() triggers ForegroundServiceDidNotStartInTimeException.
        val notification = buildForegroundNotification()
        val serviceType = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        } else {
            0
        }
        ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, serviceType)

        if (!shouldStayActive(preferencesRepository)) {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
            stopSelf()
            return START_NOT_STICKY
        }

        ecosystemCoordinator.startIfNeeded()
        FirebaseSyncScheduler.enqueuePendingSync(
            context = this,
            publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
        )

        if (preferencesRepository.canListenForPayments() &&
            PermissionHelper.isNotificationAccessGranted(this)
        ) {
            try {
                NotificationListenerService.requestRebind(
                    ComponentName(this, PaytmNotificationListener::class.java),
                )
            } catch (e: Exception) {
                Log.w(TAG, "NotificationListener rebind request failed", e)
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        maintenanceScope?.cancel()
        maintenanceScope = null
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java) ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel_name),
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    private fun buildForegroundNotification(): Notification {
        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val pendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.notif_service_title))
            .setContentText(getString(R.string.notif_service_text))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .build()
    }
}
