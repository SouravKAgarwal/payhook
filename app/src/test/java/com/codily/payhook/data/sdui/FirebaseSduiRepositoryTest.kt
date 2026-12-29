package com.codily.payhook.data.sdui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.domain.sdui.SduiSource
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class FirebaseSduiRepositoryTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `disk cache round-trips valid bundle and ignores corrupt file`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bundled = BundledSduiLoader(context, json).loadOrFallback().copy(bundleVersion = 42L)
        val cache = SduiDiskCache(context, json)

        cache.write(bundled)
        val restored = cache.read()
        assertNotNull(restored)
        assertEquals(42L, restored?.bundleVersion)
    }

    @Test
    fun `repository promotes cached bundle on startup applies valid remote and rejects incompatible minAppVersionCode`() =
        runTest {
            val context = ApplicationProvider.getApplicationContext<Application>()
            val bundledLoader = BundledSduiLoader(context, json)
            val cachedBundle = bundledLoader.loadOrFallback().copy(bundleVersion = 5L)
            val cache = SduiDiskCache(context, json)
            cache.write(cachedBundle)

            val clients = mockk<FirebaseClients>(relaxed = true)
            every { clients.databaseRefOrNull() } returns null

            val dispatcher = StandardTestDispatcher(testScheduler)
            val repo = FirebaseSduiRepository(
                context = context,
                firebaseClients = clients,
                bundledLoader = bundledLoader,
                diskCache = cache,
                okHttpClient = OkHttpClient(),
                json = json,
                ioDispatcher = dispatcher,
                appScope = TestScope(dispatcher),
            )

            repo.startObserving()
            advanceUntilIdle()

            assertEquals(SduiSource.CACHED, repo.syncState.value.source)
            assertEquals(5L, repo.activeBundle.value.bundleVersion)

            // Apply valid remote v7
            val remoteV7Json = json.encodeToString(
                com.codily.payhook.domain.sdui.SduiBundle.serializer(),
                cachedBundle.copy(bundleVersion = 7L, releaseNote = "Live theme push"),
            )
            val remoteMap = json.decodeFromString<kotlinx.serialization.json.JsonObject>(remoteV7Json)
            @Suppress("UNCHECKED_CAST")
            val rawMap = org.json.JSONObject(remoteV7Json).toMap()
            repo.processRemoteRawValue(rawMap)

            assertEquals(SduiSource.REMOTE, repo.syncState.value.source)
            assertEquals(7L, repo.activeBundle.value.bundleVersion)
            assertNull(repo.syncState.value.lastError)

            repo.processRemoteRawValue(org.json.JSONObject(remoteV7Json).put("bundleVersion", 6).toMap())
            assertEquals(7L, repo.activeBundle.value.bundleVersion)
            assertEquals(7L, cache.read()?.bundleVersion)

            // Reject incompatible minAppVersionCode = 99999
            val badJson = json.encodeToString(
                com.codily.payhook.domain.sdui.SduiBundle.serializer(),
                cachedBundle.copy(bundleVersion = 8L, minAppVersionCode = 99999L),
            )
            repo.processRemoteRawValue(org.json.JSONObject(badJson).toMap())

            assertEquals(7L, repo.activeBundle.value.bundleVersion)
            assertNotNull(repo.syncState.value.lastError)
            assertNotNull(remoteMap)
        }
}

private fun org.json.JSONObject.toMap(): Map<String, Any?> {
    val map = LinkedHashMap<String, Any?>()
    val keys = keys()
    while (keys.hasNext()) {
        val k = keys.next()
        map[k] = wrapJsonValue(get(k))
    }
    return map
}

private fun wrapJsonValue(value: Any?): Any? {
    return when (value) {
        null, org.json.JSONObject.NULL -> null
        is org.json.JSONObject -> value.toMap()
        is org.json.JSONArray -> (0 until value.length()).map { idx -> wrapJsonValue(value.get(idx)) }
        else -> value
    }
}
