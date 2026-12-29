package com.codily.payhook.data.sdui

import android.content.Context
import android.util.Log
import androidx.core.content.pm.PackageInfoCompat
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.sdui.SduiBundle
import com.codily.payhook.domain.sdui.SduiRepository
import com.codily.payhook.domain.sdui.SduiSource
import com.codily.payhook.domain.sdui.SduiSyncState
import com.codily.payhook.domain.sdui.SduiValidationResult
import com.codily.payhook.domain.sdui.SduiValidator
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.ValueEventListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Observes `app_config/sdui/published` from Firebase RTDB with REST fallback,
 * validates compatibility against `minAppVersionCode`, caches atomically on disk,
 * and falls back safely to the APK-bundled schema.
 */
@Singleton
class FirebaseSduiRepository @Inject constructor(
    @ApplicationContext context: Context,
    private val firebaseClients: FirebaseClients,
    bundledLoader: BundledSduiLoader,
    private val diskCache: SduiDiskCache,
    private val okHttpClient: OkHttpClient,
    private val json: Json,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) : SduiRepository {

    companion object {
        private const val TAG = "FirebaseSduiRepo"
        private const val REST_COOLDOWN_MS = 30_000L

        internal fun anyToJsonElement(value: Any?): JsonElement {
            return when (value) {
                null -> JsonNull
                is Boolean -> JsonPrimitive(value)
                is Number -> JsonPrimitive(value)
                is String -> JsonPrimitive(value)
                is Map<*, *> -> {
                    val entries = LinkedHashMap<String, JsonElement>(value.size)
                    for ((k, v) in value) {
                        val key = k?.toString() ?: continue
                        entries[key] = anyToJsonElement(v)
                    }
                    JsonObject(entries)
                }
                is Iterable<*> -> JsonArray(value.map { anyToJsonElement(it) })
                is Array<*> -> JsonArray(value.map { anyToJsonElement(it) })
                else -> JsonPrimitive(value.toString())
            }
        }
    }

    private val appContext = context.applicationContext
    private val initialBundle: SduiBundle = bundledLoader.loadOrFallback()
    private val _activeBundle = MutableStateFlow(initialBundle)
    override val activeBundle: StateFlow<SduiBundle> = _activeBundle.asStateFlow()

    private val _syncState = MutableStateFlow(
        SduiSyncState(
            source = SduiSource.BUNDLED,
            bundleVersion = initialBundle.bundleVersion,
        ),
    )
    override val syncState: StateFlow<SduiSyncState> = _syncState.asStateFlow()

    private val started = AtomicBoolean(false)
    private val restInFlight = AtomicBoolean(false)
    private val lastRestFetchMs = AtomicLong(0L)

    override fun startObserving() {
        if (!started.compareAndSet(false, true)) return

        appScope.launch(ioDispatcher) {
            val installedVc = installedVersionCode()
            synchronized(this@FirebaseSduiRepository) {
                val cached = diskCache.read()
                if ((cached != null) &&
                    (SduiValidator.validate(cached, installedVc) == SduiValidationResult.Valid) &&
                    (cached.bundleVersion >= _activeBundle.value.bundleVersion)
                ) {
                    _activeBundle.value = cached
                    _syncState.value = SduiSyncState(
                        source = SduiSource.CACHED,
                        bundleVersion = cached.bundleVersion,
                        lastSyncedAt = System.currentTimeMillis(),
                    )
                }
            }
            attachRtdbListener()
            refreshFromRest(force = true)
        }
    }

    private fun attachRtdbListener() {
        val root = firebaseClients.databaseRefOrNull() ?: return
        val ref = root.child(FirebaseSchema.NODE_APP_CONFIG)
            .child(FirebaseSchema.NODE_SDUI)
            .child(FirebaseSchema.NODE_SDUI_PUBLISHED)

        ref.addValueEventListener(
            object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    if (!snapshot.exists()) return
                    val rawValue = snapshot.value ?: return
                    appScope.launch(ioDispatcher) {
                        processRemoteRawValue(rawValue)
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    Log.w(
                        TAG,
                        "SDUI RTDB listener cancelled (${error.code}): ${SecurityRedactor.redactSensitiveData(error.message)}",
                    )
                }
            },
        )
    }

    override suspend fun refreshFromRest(force: Boolean) = withContext(ioDispatcher) {
        val url = resolveSduiRestUrl() ?: return@withContext
        val now = System.currentTimeMillis()
        if (!force && ((now - lastRestFetchMs.get()) < REST_COOLDOWN_MS)) {
            return@withContext
        }
        if (!restInFlight.compareAndSet(false, true)) return@withContext

        try {
            val request = Request.Builder()
                .url(url)
                .header("Accept", "application/json")
                .header("User-Agent", "PayHook-SDUI/1.0")
                .get()
                .build()

            okHttpClient.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "REST SDUI fetch returned HTTP ${response.code}")
                    return@withContext
                }
                val body = response.body.string().trim()
                lastRestFetchMs.set(System.currentTimeMillis())
                if (body.isEmpty() || (body == "null")) return@withContext
                val decoded = json.decodeFromString<SduiBundle>(body)
                applyRemoteBundleIfValid(decoded)
            }
        } catch (e: Exception) {
            Log.w(TAG, "REST SDUI refresh failed: ${SecurityRedactor.sanitizeThrowableMessage(e)}")
        } finally {
            restInFlight.set(false)
        }
    }

    internal fun processRemoteRawValue(rawValue: Any) {
        try {
            val element = anyToJsonElement(rawValue)
            val decoded = json.decodeFromJsonElement<SduiBundle>(element)
            applyRemoteBundleIfValid(decoded)
        } catch (e: Exception) {
            val reason = "Remote SDUI decode error: ${e.javaClass.simpleName}"
            Log.w(TAG, reason)
            _syncState.value = _syncState.value.copy(lastError = reason)
        }
    }

    @Synchronized
    private fun applyRemoteBundleIfValid(decoded: SduiBundle) {
        if (decoded.bundleVersion <= _activeBundle.value.bundleVersion) return
        val installedVc = installedVersionCode()
        when (val validation = SduiValidator.validate(decoded, installedVc)) {
            is SduiValidationResult.Invalid -> {
                Log.w(TAG, "Rejected remote SDUI bundle v${decoded.bundleVersion}: ${validation.reason}")
                PayHookDiagnosticsLogger.log(
                    DiagnosticSeverity.WARNING,
                    "SDUI",
                    "Rejected remote bundle v${decoded.bundleVersion}: ${validation.reason}",
                )
                _syncState.value = _syncState.value.copy(lastError = validation.reason)
            }
            SduiValidationResult.Valid -> {
                diskCache.write(decoded)
                _activeBundle.value = decoded
                _syncState.value = SduiSyncState(
                    source = SduiSource.REMOTE,
                    bundleVersion = decoded.bundleVersion,
                    lastSyncedAt = System.currentTimeMillis(),
                    lastError = null,
                )
                PayHookDiagnosticsLogger.log(
                    DiagnosticSeverity.INFO,
                    "SDUI",
                    "Applied remote SDUI bundle v${decoded.bundleVersion}",
                )
            }
        }
    }

    private fun resolveSduiRestUrl(): String? {
        return try {
            val db = FirebaseDatabase.getInstance()
            val baseUrl = (db.app.options.databaseUrl ?: db.reference.root.toString()).trimEnd('/')
            if (!baseUrl.startsWith("https://")) return null
            "$baseUrl/${FirebaseSchema.NODE_APP_CONFIG}/${FirebaseSchema.NODE_SDUI}/${FirebaseSchema.NODE_SDUI_PUBLISHED}.json"
        } catch (_: Exception) {
            null
        }
    }

    private fun installedVersionCode(): Long {
        return try {
            val info = appContext.packageManager.getPackageInfo(appContext.packageName, 0)
            PackageInfoCompat.getLongVersionCode(info)
        } catch (_: Exception) {
            1L
        }
    }
}
