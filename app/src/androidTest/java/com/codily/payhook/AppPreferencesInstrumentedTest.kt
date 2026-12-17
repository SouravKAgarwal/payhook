package com.codily.payhook

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.data.local.prefs.SecurePreferencesStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AppPreferencesInstrumentedTest {

    @Test
    fun preferencesStorePersistsRolesAndThemeAndClearsPairingCleanly() {
        val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
        val store = SecurePreferencesStore(context)

        val previousTheme = store.getThemeMode()
        try {
            store.setPairedOwnerUid("owner-instr")
            store.setPairedDeviceRole("VIEWER")
            assertTrue(store.isPairedUserDevice())
            assertTrue(store.isPairedViewerDevice())
            assertFalse(store.canListenForPayments())

            store.setThemeMode(ThemeHelper.MODE_DARK)
            assertEquals(ThemeHelper.MODE_DARK, SecurePreferencesStore.readStartupThemeMode(context))

            store.clearPairing()
            assertFalse(store.isPairedUserDevice())
            assertTrue(store.canListenForPayments())
        } finally {
            store.clearPairing()
            store.setThemeMode(previousTheme)
        }
    }
}
