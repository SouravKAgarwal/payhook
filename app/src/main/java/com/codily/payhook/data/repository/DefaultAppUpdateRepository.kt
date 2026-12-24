package com.codily.payhook.data.repository

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.pm.PackageInfoCompat
import com.codily.payhook.MainActivity
import com.codily.payhook.R
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.model.AppUpdateInfo
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.update.AppUpdateRepository
import com.codily.payhook.domain.update.AppUpdateRules
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class DefaultAppUpdateRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val firebaseClients: FirebaseClients,
    private val preferencesRepository: PreferencesRepository,
    private val okHttpClient: OkHttpClient,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) : AppUpdateRepository {

    companion object {
        private const val TAG = "AppUpdateRepo"
        private const val UPDATES_SUBDIR = "updates"
        private const val MAX_APK_BYTES = 150L * 1024L * 1024L
        private const val REST_CHECK_COOLDOWN_MS = 30_000L
        private const val UPDATE_CHANNEL_ID = "payhook_app_updates"
        private const val UPDATE_NOTIF_ID = 2002
        private val APK_FILENAME_REGEX = Regex("^payhook-v(\\d+)\\.apk$")

        internal fun parseUpdateSnapshot(snapshot: DataSnapshot): AppUpdateInfo? {
            if (!snapshot.exists()) return null
            return AppUpdateRules.buildValidatedUpdateInfo(
                versionCode = snapshot.child("latestVersionCode").getValue(Long::class.java),
                versionName = snapshot.child("latestVersionName").getValue(String::class.java)?.trim().orEmpty(),
                minSupported = snapshot.child("minSupportedVersionCode").getValue(Long::class.java) ?: 1L,
                apkUrl = snapshot.child("apkUrl").getValue(String::class.java)?.trim().orEmpty(),
                sha256 = snapshot.child("sha256").getValue(String::class.java)?.trim().orEmpty(),
                releaseNotes = snapshot.child("releaseNotes").getValue(String::class.java)?.trim().orEmpty(),
            )
        }

        internal fun parseUpdateJson(rawJson: String): AppUpdateInfo? {
            val trimmed = rawJson.trim()
            if (trimmed.isEmpty() || (trimmed == "null")) return null
            return try {
                val obj = JSONObject(trimmed)
                val versionCode = (obj.opt("latestVersionCode") as? Number)?.toLong()
                val minSupported = (obj.opt("minSupportedVersionCode") as? Number)?.toLong() ?: 1L
                AppUpdateRules.buildValidatedUpdateInfo(
                    versionCode = versionCode,
                    versionName = obj.optString("latestVersionName", "").trim(),
                    minSupported = minSupported,
                    apkUrl = obj.optString("apkUrl", "").trim(),
                    sha256 = obj.optString("sha256", "").trim(),
                    releaseNotes = obj.optString("releaseNotes", "").trim(),
                )
            } catch (e: Exception) {
                Log.w(TAG, "Malformed update metadata JSON: ${e.javaClass.simpleName}")
                null
            }
        }
    }

    private val appContext = context.applicationContext
    private val downloading = AtomicBoolean(false)
    private val checkingViaRest = AtomicBoolean(false)
    private val lastRestCheckMs = AtomicLong(0L)
    private val notifLock = Any()

    override fun getInstalledVersionCode(): Long {
        return try {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            1L
        }
    }

    override fun canRequestPackageInstalls(): Boolean {
        return appContext.packageManager.canRequestPackageInstalls()
    }

    override fun observeUpdates(): Flow<AppUpdateInfo?> {
        val root = firebaseClients.databaseRefOrNull() ?: return flowOf(null)
        return callbackFlow {
            val ref = root.child(FirebaseSchema.NODE_APP_CONFIG).child(FirebaseSchema.NODE_UPDATE)
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val parsed = parseUpdateSnapshot(snapshot)
                    appScope.launch {
                        val processed = processParsedUpdate(parsed)
                        trySend(processed)
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(
                        TAG,
                        "Update observer cancelled (${error.code}): " +
                            SecurityRedactor.redactSensitiveData(error.message),
                    )
                    trySend(null)
                }
            }
            ref.addValueEventListener(listener)
            awaitClose { ref.removeEventListener(listener) }
        }
    }

    override suspend fun checkForUpdateViaRest(force: Boolean): AppUpdateInfo? = withContext(ioDispatcher) {
        val metadataUrl = resolveUpdateMetadataUrl() ?: return@withContext null
        val now = System.currentTimeMillis()
        if (!force && ((now - lastRestCheckMs.get()) < REST_CHECK_COOLDOWN_MS)) {
            return@withContext null
        }
        if (!checkingViaRest.compareAndSet(false, true)) {
            return@withContext null
        }

        try {
            val request = Request.Builder()
                .url(metadataUrl)
                .header("User-Agent", "PayHook-Updater/1.0")
                .header("Accept", "application/json")
                .get()
                .build()
            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "REST update check returned HTTP ${response.code}")
                    return@withContext null
                }
                val rawBody = response.body.string().trim()
                lastRestCheckMs.set(System.currentTimeMillis())
                if (rawBody.isEmpty() || (rawBody == "null")) {
                    return@withContext null
                }
                val parsed = parseUpdateJson(rawBody) ?: return@withContext null
                processParsedUpdate(parsed)
            }
        } catch (e: Exception) {
            Log.w(TAG, "REST update check error: ${SecurityRedactor.sanitizeThrowableMessage(e)}")
            null
        } finally {
            checkingViaRest.set(false)
        }
    }

    override suspend fun isCachedApkVerified(info: AppUpdateInfo): Boolean = withContext(ioDispatcher) {
        verifyCachedApkFile(info) != null
    }

    override suspend fun getVerifiedCachedApk(info: AppUpdateInfo): File? = withContext(ioDispatcher) {
        verifyCachedApkFile(info)
    }

    override suspend fun downloadAndVerifyApk(
        info: AppUpdateInfo,
        onProgress: (Int) -> Unit,
    ): Result<File> = withContext(ioDispatcher) {
        val installed = getInstalledVersionCode()
        if (!AppUpdateRules.isUpdateAvailable(installed, info)) {
            return@withContext Result.failure(IllegalArgumentException("Invalid or outdated update metadata"))
        }
        if (!downloading.compareAndSet(false, true)) {
            return@withContext Result.failure(IllegalStateException("Update download already in progress"))
        }

        try {
            val cached = verifyCachedApkFile(info)
            if (cached != null) {
                onProgress(100)
                return@withContext Result.success(cached)
            }

            val dir = updatesDir()
            val targetFile = targetApkFile(info)
            val partFile = File(dir, "${targetFile.name}.part")
            if (partFile.exists()) partFile.delete()

            val request = Request.Builder()
                .url(info.apkUrl)
                .header("User-Agent", "PayHook-Updater/1.0")
                .get()
                .build()

            okHttpClient.newCall(request).execute().use { response ->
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
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }

                val actualSha256 = digest.digest().joinToString("") { byte -> "%02x".format(Locale.US, byte) }
                if (!actualSha256.equals(info.sha256, ignoreCase = true)) {
                    partFile.delete()
                    throw SecurityException("APK checksum verification failed")
                }

                if (targetFile.exists()) targetFile.delete()
                if (!partFile.renameTo(targetFile)) {
                    partFile.copyTo(targetFile, overwrite = true)
                    partFile.delete()
                }

                onProgress(100)
                Result.success(targetFile)
            }
        } catch (e: Exception) {
            Log.w(TAG, "Update download error: ${SecurityRedactor.sanitizeThrowableMessage(e)}")
            Result.failure(e)
        } finally {
            downloading.set(false)
        }
    }

    override fun isDownloading(): Boolean = downloading.get()

    override suspend fun cleanupOldApks() = withContext(ioDispatcher) {
        val installedVc = getInstalledVersionCode()
        val dir = File(appContext.cacheDir, UPDATES_SUBDIR)
        if (!dir.exists()) return@withContext
        dir.listFiles()?.forEach { file ->
            val vc = APK_FILENAME_REGEX.find(file.name)?.groupValues?.getOrNull(1)?.toLongOrNull()
            if ((vc == null) || (vc <= installedVc)) {
                file.delete()
            }
        }
    }

    private fun resolveUpdateMetadataUrl(): String? {
        return try {
            val db = FirebaseDatabase.getInstance()
            val candidate = db.app.options.databaseUrl ?: db.reference.root.toString()
            AppUpdateRules.buildUpdateMetadataUrl(candidate)
        } catch (e: Exception) {
            Log.w(TAG, "Unable to resolve Firebase update URL: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun processParsedUpdate(parsed: AppUpdateInfo?): AppUpdateInfo? {
        val installed = getInstalledVersionCode()
        val available = parsed?.takeIf { info ->
            AppUpdateRules.isUpdateAvailable(installed, info)
        } ?: return null

        maybeNotifyUpdateAvailable(installed, available)
        val cachedReady = verifyCachedApkFile(available) != null
        return available.copy(isCachedApkReady = cachedReady)
    }

    private fun maybeNotifyUpdateAvailable(installedVersionCode: Long, info: AppUpdateInfo) {
        synchronized(notifLock) {
            val lastNotified = preferencesRepository.getLastNotifiedUpdateVersionCode()
            if (info.latestVersionCode <= lastNotified) return

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                val granted = ContextCompat.checkSelfPermission(
                    appContext,
                    Manifest.permission.POST_NOTIFICATIONS,
                ) == PackageManager.PERMISSION_GRANTED
                if (!granted) return
            }

            val nm = appContext.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
                ?: return
            ensureUpdateChannel(nm)

            val mandatory = AppUpdateRules.isMandatoryUpdate(installedVersionCode, info)
            val title = appContext.getString(
                if (mandatory) R.string.update_required_fmt else R.string.update_available_fmt,
                info.latestVersionName,
            )
            val body = info.releaseNotes.trim().ifEmpty {
                appContext.getString(R.string.notif_update_body_fmt, info.latestVersionName)
            }

            val launchIntent = Intent(appContext, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
                putExtra(MainActivity.EXTRA_OPEN_TAB, MainActivity.TAB_HOME)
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

            nm.notify(UPDATE_NOTIF_ID, notification)
            preferencesRepository.setLastNotifiedUpdateVersionCode(info.latestVersionCode)
        }
    }

    private fun ensureUpdateChannel(nm: NotificationManager) {
        if (nm.getNotificationChannel(UPDATE_CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            UPDATE_CHANNEL_ID,
            appContext.getString(R.string.notif_update_channel_name),
            NotificationManager.IMPORTANCE_DEFAULT,
        ).apply {
            description = appContext.getString(R.string.notif_update_channel_desc)
        }
        nm.createNotificationChannel(channel)
    }

    private fun updatesDir(): File {
        return File(appContext.cacheDir, UPDATES_SUBDIR).apply {
            if (!exists()) mkdirs()
        }
    }

    private fun targetApkFile(info: AppUpdateInfo): File {
        return File(updatesDir(), "payhook-v${info.latestVersionCode}.apk")
    }

    private fun verifyCachedApkFile(info: AppUpdateInfo): File? {
        val file = targetApkFile(info)
        if (!file.exists() || (file.length() <= 0L)) return null
        return if (computeFileSha256(file).equals(info.sha256, ignoreCase = true)) {
            file
        } else {
            file.delete()
            null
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
            digest.digest().joinToString("") { byte -> "%02x".format(Locale.US, byte) }
        } catch (_: Exception) {
            ""
        }
    }
}
