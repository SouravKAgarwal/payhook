package com.codily.payhook.features

import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.mockEmailSession
import com.codily.payhook.MainActivity
import com.codily.payhook.OnboardingActivity
import com.codily.payhook.PayHookApplication
import com.codily.payhook.data.local.prefs.SecurePreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = PayHookApplication::class, sdk = [34])
class MainActivityLaunchTest {
    @org.junit.After
    fun tearDown() = io.mockk.unmockkStatic(com.google.firebase.auth.FirebaseAuth::class)


    @Test
    fun `fresh install redirects MainActivity cleanly to OnboardingActivity after Hilt injection`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).setOnboardingComplete(false)

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        assertTrue(activity.isFinishing)
        val startedIntent = Shadows.shadowOf(app).nextStartedActivity
        assertEquals(OnboardingActivity::class.java.name, startedIntent?.component?.className)

        val onboarding = Robolectric.buildActivity(OnboardingActivity::class.java).setup().get()
        assertFalse(onboarding.isFinishing)
    }

    @Test
    fun signedOutDeviceCannotReuseCompletedOnboarding() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).setOnboardingComplete(true)
        val activity = Robolectric.buildActivity(MainActivity::class.java).setup().get()
        assertTrue(activity.isFinishing)
        assertEquals(OnboardingActivity::class.java.name, Shadows.shadowOf(app).nextStartedActivity?.component?.className)
    }

    @Test
    fun `onboarded user launches MainActivity and binds all tabs without crashing`() {
        val app = ApplicationProvider.getApplicationContext<PayHookApplication>()
        SecurePreferencesStore(app).apply {
            setAdminUid("test-owner")
            setOnboardingComplete(true)
        }
        mockEmailSession()

        val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
        val activity = controller.get()

        assertFalse(activity.isFinishing)
        assertTrue(activity.preferencesRepository.isOnboardingComplete())
        controller.pause().stop().destroy()
    }
}
