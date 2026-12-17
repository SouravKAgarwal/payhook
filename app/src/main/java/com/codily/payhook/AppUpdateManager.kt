package com.codily.payhook

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.content.pm.PackageInfoCompat
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

data class AppUpdateInfo(
    val latestVersionCode: Long,
    val latestVersionName: String,
    val minSupportedVersionCode: Long,
    val apkUrl: String,
    val sha256: String,
    val releaseNotes: String,
)

object AppUpdateManager {
    private const val TAG = "AppUpdateManager"
    private const val NODE_APP_CONFIG = "app_config"
    private const val NODE_UPDATE = "update"
    private const val UPDATES_SUBDIR = "updates"
    private const val MAX_APK_BYTES = 150L * 1024L * 1024L
    private const val REST_CHECK_COOLDOWN_MS = 30_000L
    private const val UPDATE_CHANNEL_ID = "payhook_app_updates"
    private const val UPDATE_NOTIF_ID = 2002

    private val SHA256_REGEX = Regex("^[0-9a-fA-F]{64}$")
    private val mainHandler: Handler by lazy { Handler(Looper.getMainLooper()) }
    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val downloading = AtomicBoolean(false)
    private val checkingViaRest = AtomicBoolean(false)
    private val lastRestCheckMs = AtomicLong(0L)

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
            .followRedirects(followRedirects = true)
            .followSslRedirects(followProtocolRedirects = true)
            .retryOnConnectionFailure(retryOnConnectionFailure = true)
            .build()
    }

    fun isValidApkUrl(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        return parsed.isHttps &&
            parsed.host.isNotBlank() &&
            parsed.username.isEmpty() &&
            parsed.password.isEmpty()
    }

    fun buildUpdateMetadataUrl(rawDatabaseUrl: String?): String? {
        val trimmed = rawDatabaseUrl?.trim()?.trimEnd('/') ?: return null
        if (!isValidApkUrl(trimmed)) return null
        return "$trimmed/$NODE_APP_CONFIG/$NODE_UPDATE.json"
    }

    private fun logDebug(message: String) {
        try {
            Log.d(TAG, message)
        } catch (_: RuntimeException) {
            // Pure JVM unit tests do not mock android.util.Log.
        }
    }

    private fun logWarn(message: String) {
        try {
            Log.w(TAG, message)
        } catch (_: RuntimeException) {
            // Pure JVM unit tests do not mock android.util.Log.
        }
    }

    private fun resolveUpdateMetadataUrl(): String? {
        return try {
            val db = FirebaseDatabase.getInstance()
            val candidate = db.app.options.databaseUrl ?: db.reference.root.toString()
            buildUpdateMetadataUrl(candidate)
        } catch (e: Exception) {
            logWarn("Unable to resolve Firebase update URL: ${e.javaClass.simpleName}")
            null
        }
    }

    fun isValidSha256(hex: String): Boolean {
        return SHA256_REGEX.matches(hex.trim())
    }

    fun isUpdateAvailable(installedVersionCode: Long, remote: AppUpdateInfo): Boolean {
        return (remote.latestVersionCode > installedVersionCode) &&
            remote.latestVersionName.isNotBlank() &&
            isValidApkUrl(remote.apkUrl) &&
            isValidSha256(remote.sha256)
    }

    fun isMandatoryUpdate(installedVersionCode: Long, remote: AppUpdateInfo): Boolean {
        return isUpdateAvailable(installedVersionCode, remote) &&
            (remote.minSupportedVersionCode > installedVersionCode)
    }

    fun getInstalledVersionCode(context: Context): Long {
        return try {
            val info = context.packageManager.getPackageInfo(context.packageName, 0)
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            1L
        }
    }

    fun canRequestPackageInstalls(context: Context): Boolean {
        return context.packageManager.canRequestPackageInstalls()
    }

    fun createManageUnknownSourcesIntent(context: Context): Intent {
        return Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
            data = Uri.fromParts("package", context.packageName, null)
        }
    }

    fun observeUpdates(
        context: Context,
        onCancelled: () -> Unit = {},
        onUpdate: (AppUpdateInfo?) -> Unit,
    ): SharedObserverHandle? {
        val appContext = context.applicationContext
        val ref = try {
            FirebaseDatabase.getInstance().reference
                .child(NODE_APP_CONFIG)
                .child(NODE_UPDATE)
        } catch (e: Exception) {
            logWarn("FirebaseDatabase unavailable for update check: ${e.javaClass.simpleName}")
            return null
        }

        val installedVersionCode = getInstalledVersionCode(appContext)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val parsed = parseUpdateSnapshot(snapshot)
                processParsedUpdate(
                    appContext = appContext,
                    installedVersionCode = installedVersionCode,
                    parsed = parsed,
                    source = "RTDB",
                    onUpdate = onUpdate,
                )
            }

            override fun onCancelled(error: DatabaseError) {
                logWarn(
                    "Update observer cancelled (${error.code}): " +
                        SecurityRedactor.redactSensitiveData(error.message),
                )
                mainHandler.post { onCancelled() }
            }
        }
        ref.addValueEventListener(listener)
        return SharedObserverHandle(ref, listener)
    }

    fun checkForUpdateViaRest(
        context: Context,
        force: Boolean = false,
        onResult: (AppUpdateInfo?) -> Unit,
    ) {
        val metadataUrl = resolveUpdateMetadataUrl() ?: return
        val now = System.currentTimeMillis()
        if (!force && ((now - lastRestCheckMs.get()) < REST_CHECK_COOLDOWN_MS)) {
            return
        }
        if (!checkingViaRest.compareAndSet(false, true)) {
            return
        }

        val appContext = context.applicationContext
        val installedVersionCode = getInstalledVersionCode(appContext)
        ioScope.launch {
            try {
                val request = Request.Builder()
                    .url(metadataUrl)
                    .header("User-Agent", "PayHook-Updater/1.0")
                    .header("Accept", "application/json")
                    .get()
                    .build()
                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        logWarn("REST update check returned HTTP ${response.code}")
                        return@launch
                    }
                    val rawBody = response.body.string().trim()
                    lastRestCheckMs.set(System.currentTimeMillis())
                    if (rawBody.isEmpty() || rawBody == "null") {
                        processParsedUpdate(
                            appContext = appContext,
                            installedVersionCode = installedVersionCode,
                            parsed = null,
                            source = "REST",
                            onUpdate = onResult,
                        )
                        return@launch
                    }
                    val parsed = parseUpdateJson(rawBody) ?: return@launch
                    processParsedUpdate(
                        appContext = appContext,
                        installedVersionCode = installedVersionCode,
                        parsed = parsed,
                        source = "REST",
                        onUpdate = onResult,
                    )
                }
            } catch (e: Exception) {
                logWarn("REST update check error: ${SecurityRedactor.sanitizeThrowableMessage(e)}")
            } finally {
                checkingViaRest.set(false)
            }
        }
    }

    private fun processParsedUpdate(
        appContext: Context,
        installedVersionCode: Long,
        parsed: AppUpdateInfo?,
        source: String,
        onUpdate: (AppUpdateInfo?) -> Unit,
    ) {
        val available = parsed?.takeIf {
            isUpdateAvailable(installedVersionCode, it)
        }
        logDebug(
            "$source update check: installed=$installedVersionCode, " +
                "remote=${parsed?.latestVersionCode ?: "invalid-or-missing"}, " +
                "available=${available != null}",
        )
        available?.let { maybeNotifyUpdateAvailable(appContext, it) }
        mainHandler.post { onUpdate(available) }
    }

    fun removeObserver(handle: SharedObserverHandle?) {
        if (handle == null) return
        try {
            handle.query.removeEventListener(handle.listener)
        } catch (_: Exception) {
        }
    }

    @Synchronized
    fun maybeNotifyUpdateAvailable(context: Context, info: AppUpdateInfo): Boolean {
        val appContext = context.applicationContext
        val installed = getInstalledVersionCode(appContext)
        if (!isUpdateAvailable(installed, info)) return false

        val lastNotified = SecurePrefs.getLastNotifiedUpdateVersionCode(appContext)
        if (info.latestVersionCode <= lastNotified) return false

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                appContext,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) return false
        }

        ensureUpdateChannel(appContext)

        val mandatory = isMandatoryUpdate(installed, info)
        val title = appContext.getString(
            if (mandatory) R.string.update_required_fmt else R.string.update_available_fmt,
            info.latestVersionName,
        )
        val body = info.releaseNotes.trim().ifEmpty {
            appContext.getString(R.string.notif_update_body_fmt, info.latestVersionName)
        }

        val launchIntent = Intent(appContext, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            putExtra(MainActivity.EXTRA_OPEN_TAB, R.id.nav_home)
        }
        val contentIntent = PendingIntent.getActivity(
            appContext,
            UPDATE_NOTIF_ID,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

        val notification = NotificationCompat.Builder(appContext, UPDATE_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_RECOMMENDATION)
            .setAutoCancel(true)
            .setContentIntent(contentIntent)
            .build()

        val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        nm.notify(UPDATE_NOTIF_ID, notification)
        SecurePrefs.setLastNotifiedUpdateVersionCode(appContext, info.latestVersionCode)
        return true
    }

    private fun ensureUpdateChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        val existing = nm.getNotificationChannel(UPDATE_CHANNEL_ID)
        if (existing != null) return
        val channel = NotificationChannel(
            UPDATE_CHANNEL_ID,
            context.getString(R.string.notif_update_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = context.getString(R.string.notif_update_channel_desc)
        }
        nm.createNotificationChannel(channel)
    }

    fun parseUpdateSnapshot(snapshot: DataSnapshot): AppUpdateInfo? {
        if (!snapshot.exists()) {
            logWarn("Firebase app_config/update node does not exist")
            return null
        }

        return buildValidatedUpdateInfo(
            versionCode = snapshot.child("latestVersionCode").getValue(Long::class.java),
            versionName = snapshot.child("latestVersionName").getValue(String::class.java)?.trim().orEmpty(),
            minSupported = snapshot.child("minSupportedVersionCode").getValue(Long::class.java) ?: 1L,
            apkUrl = snapshot.child("apkUrl").getValue(String::class.java)?.trim().orEmpty(),
            sha256 = snapshot.child("sha256").getValue(String::class.java)?.trim().orEmpty(),
            releaseNotes = snapshot.child("releaseNotes").getValue(String::class.java)?.trim().orEmpty(),
        )
    }

    fun parseUpdateJson(rawJson: String): AppUpdateInfo? {
        val trimmed = rawJson.trim()
        if (trimmed.isEmpty() || trimmed == "null") return null
        return try {
            val obj = JSONObject(trimmed)
            val versionCode = (obj.opt("latestVersionCode") as? Number)?.toLong()
            val minSupported = (obj.opt("minSupportedVersionCode") as? Number)?.toLong() ?: 1L
            buildValidatedUpdateInfo(
                versionCode = versionCode,
                versionName = obj.optString("latestVersionName", "").trim(),
                minSupported = minSupported,
                apkUrl = obj.optString("apkUrl", "").trim(),
                sha256 = obj.optString("sha256", "").trim(),
                releaseNotes = obj.optString("releaseNotes", "").trim(),
            )
        } catch (e: Exception) {
            logWarn("Malformed update metadata JSON: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun buildValidatedUpdateInfo(
        versionCode: Long?,
        versionName: String,
        minSupported: Long,
        apkUrl: String,
        sha256: String,
        releaseNotes: String,
    ): AppUpdateInfo? {
        if (versionCode == null || versionCode <= 0L) {
            logWarn("Invalid or missing latestVersionCode in Firebase update metadata")
            return null
        }
        if (versionName.isBlank()) {
            logWarn("Missing latestVersionName in Firebase update metadata")
            return null
        }
        if (!isValidApkUrl(apkUrl)) {
            logWarn("Invalid or missing HTTPS apkUrl in Firebase update metadata")
            return null
        }
        if (!isValidSha256(sha256)) {
            logWarn("Invalid or missing SHA-256 in Firebase update metadata")
            return null
        }

        return AppUpdateInfo(
            latestVersionCode = versionCode,
            latestVersionName = versionName,
            minSupportedVersionCode = minSupported,
            apkUrl = apkUrl,
            sha256 = sha256.lowercase(Locale.US),
            releaseNotes = releaseNotes,
        )
    }

    private fun updatesDir(context: Context): File {
        return File(context.applicationContext.cacheDir, UPDATES_SUBDIR).apply {
            if (!exists()) mkdirs()
        }
    }

    private fun targetApkFile(context: Context, info: AppUpdateInfo): File {
        return File(updatesDir(context), "payhook-v${info.latestVersionCode}.apk")
    }

    fun getVerifiedCachedApk(context: Context, info: AppUpdateInfo): File? {
        val file = targetApkFile(context, info)
        if (!file.exists() || file.length() <= 0L) return null
        return if (computeFileSha256(file).equals(info.sha256, ignoreCase = true)) {
            file
        } else {
            file.delete()
            null
        }
    }

    fun cleanupOldApks(context: Context) {
        val appContext = context.applicationContext
        val installedVc = getInstalledVersionCode(appContext)
        ioScope.launch {
            val dir = File(appContext.cacheDir, UPDATES_SUBDIR)
            if (!dir.exists()) return@launch
            dir.listFiles()?.forEach { file ->
                val name = file.name
                val match = Regex("^payhook-v(\\d+)\\.apk$").find(name)
                val vc = match?.groupValues?.getOrNull(1)?.toLongOrNull()
                if (vc == null || vc <= installedVc) {
                    file.delete()
                }
            }
        }
    }

    fun isDownloading(): Boolean = downloading.get()

    fun downloadAndVerifyApk(
        context: Context,
        info: AppUpdateInfo,
        onProgress: (Int) -> Unit,
        onComplete: (Result<File>) -> Unit
    ) {
        val appContext = context.applicationContext
        if (!isValidApkUrl(info.apkUrl) || !isValidSha256(info.sha256)) {
            mainHandler.post {
                onComplete(Result.failure(IllegalArgumentException("Invalid update metadata")))
            }
            return
        }
        if (!downloading.compareAndSet(false, true)) {
            return
        }

        ioScope.launch {
            try {
                val cached = getVerifiedCachedApk(appContext, info)
                if (cached != null) {
                    mainHandler.post {
                        onProgress(100)
                        onComplete(Result.success(cached))
                    }
                    return@launch
                }

                val dir = updatesDir(appContext)
                val targetFile = targetApkFile(appContext, info)
                val partFile = File(dir, "${targetFile.name}.part")
                if (partFile.exists()) partFile.delete()

                val request = Request.Builder()
                    .url(info.apkUrl)
                    .header("User-Agent", "PayHook-Updater/1.0")
                    .get()
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) {
                        throw IOException("Download failed (HTTP ${response.code})")
                    }
                    val body = response.body
                    val contentLength = body.contentLength()
                    if (contentLength > MAX_APK_BYTES) {
                        throw IOException("Update APK exceeds maximum allowed size")
                    }

                    val digest = MessageDigest.getInstance("SHA-256")
                    var totalRead = 0L
                    var lastReportedPct = -1

                    body.byteStream().use { input ->
                        FileOutputStream(partFile).use { output ->
                            val buffer = ByteArray(16 * 1024)
                            while (true) {
                                val read = input.read(buffer)
                                if (read == -1) break
                                totalRead += read
                                if (totalRead > MAX_APK_BYTES) {
                                    throw IOException("Update APK exceeds maximum allowed size")
                                }
                                digest.update(buffer, 0, read)
                                output.write(buffer, 0, read)

                                if (contentLength > 0L) {
                                    val pct = ((totalRead * 100L) / contentLength).toInt().coerceIn(0, 99)
                                    if (pct != lastReportedPct) {
                                        lastReportedPct = pct
                                        mainHandler.post { onProgress(pct) }
                                    }
                                }
                            }
                            output.flush()
                        }
                    }

                    val actualSha256 = digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
                    if (!actualSha256.equals(info.sha256, ignoreCase = true)) {
                        partFile.delete()
                        throw SecurityException("APK checksum verification failed")
                    }

                    if (targetFile.exists()) targetFile.delete()
                    if (!partFile.renameTo(targetFile)) {
                        partFile.copyTo(targetFile, overwrite = true)
                        partFile.delete()
                    }

                    mainHandler.post {
                        onProgress(100)
                        onComplete(Result.success(targetFile))
                    }
                }
            } catch (e: Exception) {
                Log.w(TAG, "Update download error: ${SecurityRedactor.sanitizeThrowableMessage(e)}")
                mainHandler.post {
                    onComplete(Result.failure(e))
                }
            } finally {
                downloading.set(false)
            }
        }
    }

    fun createInstallIntent(context: Context, apkFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        return Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    private fun computeFileSha256(file: File): String {
        return try {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(16 * 1024)
            FileInputStream(file).use { input ->
                while (true) {
                    val read = input.read(buffer)
                    if (read == -1) break
                    digest.update(buffer, 0, read)
                }
            }
            digest.digest().joinToString("") { "%02x".format(Locale.US, it) }
        } catch (_: Exception) {
            ""
        }
    }
}
