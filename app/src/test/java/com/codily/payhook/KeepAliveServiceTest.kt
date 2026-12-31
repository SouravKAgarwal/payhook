package com.codily.payhook

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Looper
import android.provider.Settings
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.assertIsSelected
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.data.local.prefs.SecurePreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowApplication

@RunWith(RobolectricTestRunner::class)
@Config(application = PayHookApplication::class, sdk = [34])
class KeepAliveServiceTest {
    @org.junit.After
    fun tearDown() = io.mockk.unmockkStatic(com.google.firebase.auth.FirebaseAuth::class)

    @Test
    fun emailCannotBeUsedAsDeviceLabel() {
        val store = SecurePreferencesStore(ApplicationProvider.getApplicationContext<PayHookApplication>())
        store.setDeviceName("user@example.test")
        assertTrue('@' !in store.getDeviceName())
        store.setDeviceName("Counter 1")
        assertEquals("Counter 1", store.getDeviceName())
    }

    @Test
    fun pairingPreservesInstallationId() {
        val store = SecurePreferencesStore(ApplicationProvider.getApplicationContext<PayHookApplication>())
        val original = store.getDeviceId()
        store.setDeviceId("team-device")
        assertEquals("team-device", store.getDeviceId())
        store.clearPairing()
        assertEquals(original, store.getDeviceId())
    }


    @get:Rule
    val composeRule = createEmptyComposeRule()

    @Test
    fun `onStartCommand calls startForeground before stopping when listener is paused`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            clearPairing()
            setListenerPaused(true)
        }

        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        try {
            val service = controller.get()
            val shadow = Shadows.shadowOf(service)

            val result = service.onStartCommand(Intent(app, KeepAliveService::class.java), 0, 1)

            assertEquals(Service.START_NOT_STICKY, result)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                assertEquals(
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                    service.foregroundServiceType,
                )
            }
            assertTrue(shadow.isForegroundStopped)
            assertTrue(shadow.notificationShouldRemoved)
            assertTrue(shadow.isStoppedBySelf)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `onStartCommand stays in foreground and returns START_STICKY for viewer role`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            setListenerPaused(false)
            setPairedDeviceRole("VIEWER")
            setPairedOwnerUid("owner-1")
        }

        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        try {
            val service = controller.get()
            val shadow = Shadows.shadowOf(service)

            val result = service.onStartCommand(Intent(app, KeepAliveService::class.java), 0, 1)

            assertEquals(Service.START_STICKY, result)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                assertEquals(
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE,
                    service.foregroundServiceType,
                )
            }
            assertNotNull(shadow.lastForegroundNotification)
            assertFalse(shadow.isForegroundStopped)
            assertFalse(shadow.isStoppedBySelf)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `onStartCommand stays in foreground and returns START_STICKY when active`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            clearPairing()
            setListenerPaused(false)
        }

        val controller = Robolectric.buildService(KeepAliveService::class.java).create()
        try {
            val service = controller.get()
            val shadow = Shadows.shadowOf(service)

            val result = service.onStartCommand(Intent(app, KeepAliveService::class.java), 0, 1)

            assertEquals(Service.START_STICKY, result)
            assertNotNull(shadow.lastForegroundNotification)
            assertEquals(1001, shadow.lastForegroundNotificationId)
            assertFalse(shadow.isForegroundStopped)
            assertFalse(shadow.isStoppedBySelf)
        } finally {
            controller.destroy()
        }
    }

    @Test
    fun `MainActivity does not start KeepAliveService when listener is paused`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            clearPairing()
            setAdminUid("test-owner")
            setOnboardingComplete(true)
            setListenerPaused(true)
        }
        Settings.Secure.putString(
            app.contentResolver,
            "enabled_notification_listeners",
            app.packageName,
        )
        val shadowApp = Shadows.shadowOf(app)
        drainKeepAliveStarts(shadowApp)

        mockEmailSession()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(emptyList<Intent>(), drainKeepAliveStarts(shadowApp))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun `MainActivity starts KeepAliveService once and stops it when listener is paused`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            clearPairing()
            setAdminUid("test-owner")
            setOnboardingComplete(true)
            setListenerPaused(false)
        }
        Settings.Secure.putString(
            app.contentResolver,
            "enabled_notification_listeners",
            app.packageName,
        )
        val shadowApp = Shadows.shadowOf(app)
        drainKeepAliveStarts(shadowApp)

        mockEmailSession()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val activity = controller.get()
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, drainKeepAliveStarts(shadowApp).size)

            // Unrelated preference emissions must not re-trigger startForegroundService.
            activity.preferencesRepository.setPaymentAlertsEnabled(false)
            Thread.sleep(50)
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(0, drainKeepAliveStarts(shadowApp).size)

            drainKeepAliveStops(shadowApp)
            activity.preferencesRepository.setListenerPaused(true)
            val stops = awaitKeepAliveStops(shadowApp)
            assertEquals(0, drainKeepAliveStarts(shadowApp).size)
            assertEquals(1, stops.size)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun `MainActivity starts KeepAliveService for paired viewer role`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            setOnboardingComplete(true)
            setListenerPaused(false)
            setPairedDeviceRole("VIEWER")
            setPairedOwnerUid("owner-1")
        }
        val shadowApp = Shadows.shadowOf(app)
        drainKeepAliveStarts(shadowApp)

        mockEmailSession()
        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(1, drainKeepAliveStarts(shadowApp).size)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun `OnboardingActivity does not start KeepAliveService when listener is paused`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            clearPairing()
            setListenerPaused(true)
        }
        Settings.Secure.putString(
            app.contentResolver,
            "enabled_notification_listeners",
            app.packageName,
        )
        val shadowApp = Shadows.shadowOf(app)
        drainKeepAliveStarts(shadowApp)

        val controller = Robolectric.buildActivity(OnboardingActivity::class.java).setup()
        try {
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Use standalone (this phone only)").assertDoesNotExist()
            composeRule.onNodeWithText("Join a store").performScrollTo().performClick()
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Team account").assertExists()
            composeRule.onNodeWithText("Sign in").assertIsSelected()
            composeRule.onNodeWithText(app.getString(R.string.onboarding_mode_register)).performClick()
            composeRule.onNodeWithText("Create account").assertIsSelected()
            composeRule.onNodeWithText(app.getString(R.string.onboarding_team_register)).assertExists()
            composeRule.onNodeWithText("Connect to store").assertDoesNotExist()
            composeRule.onNodeWithText("Continue to Home").assertDoesNotExist()

            assertEquals(emptyList<Intent>(), drainKeepAliveStarts(shadowApp))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun awaitKeepAliveStops(shadowApp: ShadowApplication): List<Intent> {
        val collected = mutableListOf<Intent>()
        val deadlineNanos = System.nanoTime() + 3_000_000_000L
        while (System.nanoTime() < deadlineNanos) {
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            collected += drainKeepAliveStops(shadowApp)
            if (collected.isNotEmpty()) break
            Thread.sleep(15)
        }
        Shadows.shadowOf(Looper.getMainLooper()).idle()
        return collected
    }

    private fun drainKeepAliveStarts(shadowApp: ShadowApplication): List<Intent> {
        return generateSequence { shadowApp.nextStartedService }
            .filter { it.component?.className == KeepAliveService::class.java.name }
            .toList()
    }

    private fun drainKeepAliveStops(shadowApp: ShadowApplication): List<Intent> {
        return generateSequence { shadowApp.nextStoppedService }
            .filter { it.component?.className == KeepAliveService::class.java.name }
            .toList()
    }

    @Test
    fun `getDeviceId returns single consistent id across concurrent callers on cold start`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        val store = SecurePreferencesStore(app)
        val threads = 8
        val pool = java.util.concurrent.Executors.newFixedThreadPool(threads)
        val startLatch = java.util.concurrent.CountDownLatch(1)
        try {
            val futures = (0 until threads).map {
                pool.submit<String> {
                    startLatch.await()
                    store.getDeviceId()
                }
            }
            startLatch.countDown()
            val ids = futures.map { it.get() }.toSet()
            assertEquals(1, ids.size)
            assertTrue(ids.single().startsWith("DEV-"))
        } finally {
            pool.shutdownNow()
        }
    }
}
