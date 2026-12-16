package com.codily.payhook

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.data.qr.MerchantProfileRepository
import com.codily.payhook.data.qr.ZxingQrGenerator
import com.codily.payhook.data.repository.EcosystemSnapshot
import com.codily.payhook.data.repository.SecurePreferencesRepository
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.domain.transaction.TransactionRepository
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.home.HomeViewModel
import com.codily.payhook.features.settings.SettingsViewModel
import com.codily.payhook.ui.HomeTabController
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase7RedesignTest {

    private lateinit var context: Context
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        context.deleteDatabase("phase7_test.db")
    }

    @Test
    fun `transactionMerger filter supports date cutoff and source app filtering`() {
        val now = 1_700_000_000_000L
        val paytmToday = DisplayTransaction(
            stableId = "loc_1",
            amount = 500.0,
            senderName = "Rahul",
            sourceApp = "Paytm for Business",
            upiRefNumber = "111122223333",
            status = TransactionQueueDb.CAPTURE_ENRICHED,
            createdAt = now,
            deviceName = "Owner",
            deviceId = "DEV-1",
            isLocal = true,
            amountMinor = 500_00L,
            captureStatus = TransactionQueueDb.CAPTURE_ENRICHED,
            syncStatus = TransactionQueueDb.SYNC_SYNCED,
        )
        val phonePeOld = paytmToday.copy(
            stableId = "loc_2",
            amount = 250.0,
            amountMinor = 250_00L,
            sourceApp = "PhonePe Business",
            createdAt = now - 3L * 24 * 60 * 60 * 1000L,
        )
        val smsToday = paytmToday.copy(
            stableId = "loc_3",
            amount = 100.0,
            amountMinor = 100_00L,
            sourceApp = TransactionParser.SOURCE_SMS,
            createdAt = now - 10_000L,
        )

        val all = listOf(paytmToday, phonePeOld, smsToday)
        val todayOnly = TransactionMerger.filter(
            items = all,
            thisDeviceOnly = false,
            query = "",
            currentDeviceId = "DEV-1",
            minTimestampMillis = now - 60_000L,
        )
        assertEquals(listOf("loc_1", "loc_3"), todayOnly.map { it.stableId })

        val phonePeOnly = TransactionMerger.filter(
            items = all,
            thisDeviceOnly = false,
            query = "",
            currentDeviceId = "DEV-1",
            sourceAppFilter = "PhonePe",
        )
        assertEquals(listOf("loc_2"), phonePeOnly.map { it.stableId })

        val todayCutoff = DateRangeFilter.TODAY.cutoffMillis(now)
        assertNotNull(todayCutoff)
        assertTrue(todayCutoff!! <= now)
    }

    @Test
    fun `home greeting and preferences retention work cleanly`() = runTest {
        assertEquals("Good morning!", HomeTabController.greetingForHour(8))
        assertEquals("Good afternoon!", HomeTabController.greetingForHour(14))
        assertEquals("Good evening!", HomeTabController.greetingForHour(20))
        assertEquals("Good evening!", HomeTabController.greetingForHour(2))

        val prefs = SecurePreferencesRepository(context)
        assertEquals(30, prefs.getRetentionDays())
        prefs.setRetentionDays(90)
        assertEquals(90, prefs.getRetentionDays())
        prefs.setRetentionDays(14)
        assertEquals(14, prefs.getRetentionDays())

        val db = TransactionQueueDb.createForTest(context, "phase7_test.db")
        val qrRepo = MerchantProfileRepository(db, ZxingQrGenerator(), testDispatcher, testDispatcher)
        val snapshotFlow = MutableStateFlow(EcosystemSnapshot(isLocalLoaded = true))
        val coordinator = mockk<SharedEcosystemCoordinator>(relaxed = true)
        every { coordinator.snapshot } returns snapshotFlow
        val txRepo = mockk<TransactionRepository>(relaxed = true)

        val settingsVm = SettingsViewModel(coordinator, txRepo, prefs, qrRepo)
        val job = launch(UnconfinedTestDispatcher(testScheduler)) { settingsVm.uiState.collect {} }
        advanceUntilIdle()

        assertFalse(settingsVm.uiState.value.hasMerchantProfile)
        var saveRes: Result<Unit>? = null
        settingsVm.saveMerchantProfile("bistro@okhdfcbank", "Metro Bistro", "Bill") { saveRes = it }
        advanceUntilIdle()

        assertTrue(saveRes?.isSuccess == true)
        assertNotNull(qrRepo.loadMerchantProfile())
        assertEquals("Metro Bistro", settingsVm.uiState.value.merchantPayeeName)
        assertEquals("bistro@okhdfcbank", settingsVm.uiState.value.merchantUpiId)
        assertEquals(14, settingsVm.uiState.value.retentionDays)

        val homeVm = HomeViewModel(coordinator, qrRepo)
        val homeJob = launch(UnconfinedTestDispatcher(testScheduler)) { homeVm.uiState.collect {} }
        advanceUntilIdle()
        assertEquals("Metro Bistro", homeVm.uiState.value.merchantPayeeName)
        assertEquals("bistro@okhdfcbank", homeVm.uiState.value.merchantUpiId)

        job.cancel()
        homeJob.cancel()
        db.close()
    }
}
