package com.codily.paymentwebhook

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.os.BatteryManager
import android.os.PowerManager
import android.provider.Settings
import android.util.Log
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.concurrent.TimeUnit

class HeartbeatWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    companion object {
        private const val TAG = "HeartbeatWorker"
        private const val UNIQUE_WORK_NAME = "payhook_heartbeat_periodic"
        private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

        private val client = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .writeTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .followRedirects(followRedirects = false)
            .followSslRedirects(followProtocolRedirects = false)
            .build()

        fun syncSchedule(context: Context) {
            val appContext = context.applicationContext
            val workManager = WorkManager.getInstance(appContext)
            val enabled = SecurePrefs.isHeartbeatEnabled(appContext)
            val url = SecurePrefs.getHeartbeatUrl(appContext).trim()

            if (!enabled || !WebhookSender.isValidWebhookUrl(url)) {
                workManager.cancelUniqueWork(UNIQUE_WORK_NAME)
                return
            }

            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()

            val request = PeriodicWorkRequestBuilder<HeartbeatWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()

            workManager.enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.UPDATE,
                request
            )
        }
    }

    override suspend fun doWork(): Result {
        val context = applicationContext
        if (!SecurePrefs.isHeartbeatEnabled(context)) {
            return Result.success()
        }

        val url = SecurePrefs.getHeartbeatUrl(context).trim()
        if (!WebhookSender.isValidWebhookUrl(url)) {
            return Result.success()
        }

        val secret = SecurePrefs.getWebhookSecret(context).trim()
        val payload = buildHeartbeatPayload(context)
        val timestamp = (System.currentTimeMillis() / 1000).toString()

        return try {
            val builder = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(JSON_MEDIA))
                .addHeader("Content-Type", "application/json")
                .addHeader("x-webhook-timestamp", timestamp)

            if (secret.isNotEmpty()) {
                val signature = WebhookSender.computeHmacSha256("$timestamp.$payload", secret)
                builder.addHeader("x-webhook-signature", signature)
            }

            client.newCall(builder.build()).execute().use { response ->
                when {
                    response.isSuccessful -> {
                        Log.d(TAG, "Heartbeat delivered (HTTP ${response.code})")
                        Result.success()
                    }
                    (response.code == 408) || (response.code == 429) || (response.code in 500..599) -> {
                        Log.w(TAG, "Transient heartbeat error HTTP ${response.code}")
                        Result.retry()
                    }
                    else -> {
                        Log.w(TAG, "Heartbeat rejected HTTP ${response.code}")
                        Result.failure()
                    }
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Heartbeat failed: ${e.javaClass.simpleName}")
            Result.retry()
        }
    }

    private fun buildHeartbeatPayload(context: Context): String {
        val flat = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners")
        val notifGranted = flat != null && flat.contains(context.packageName)

        val smsGranted =
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED

        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryIgnored = pm.isIgnoringBatteryOptimizations(context.packageName)

        val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPercent = if (level >= 0 && scale > 0) (level * 100) / scale else -1
        val status = batteryIntent?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL

        val (total, pending, sent, failed) = TransactionQueueDb.getInstance(context).getStats()

        return JSONObject().apply {
            put("event", "heartbeat")
            put("app", "PayHook")
            put("timestamp", Instant.now().truncatedTo(ChronoUnit.SECONDS).toString())
            put("notification_listener_active", notifGranted)
            put("sms_permission_granted", smsGranted)
            put("battery_optimization_ignored", batteryIgnored)
            put("battery_percent", batteryPercent)
            put("is_charging", isCharging)
            put(
                "queue",
                JSONObject().apply {
                    put("total", total)
                    put("pending", pending)
                    put("sent", sent)
                    put("failed", failed)
                }
            )
        }.toString()
    }
}
