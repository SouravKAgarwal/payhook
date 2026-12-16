package com.codily.payhook

import com.codily.payhook.data.repository.EcosystemSnapshot
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.data.repository.SystemPermissionsSnapshot
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import com.codily.payhook.features.devices.DevicesViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class Phase5DevicesTest {

    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `device type classification and pending expiry checks behave cleanly`() {
        assertEquals(
            "Pending Invitation",
            ConnectedDeviceAdapter.classifyDeviceType("Pending pairing", "PENDING"),
        )
        assertEquals(
            "Tablet · Galaxy Tab S9",
            ConnectedDeviceAdapter.classifyDeviceType("Galaxy Tab S9", "ONLINE"),
        )
        assertEquals(
            "Phone · Pixel 8",
            ConnectedDeviceAdapter.classifyDeviceType("Pixel 8", "ONLINE"),
        )

        val now = 1_700_000_000_000L
        val activePending = ConnectedDeviceItem(
            deviceId = "DEV-1",
            deviceName = "Counter",
            model = "Pending pairing",
            role = "RELAY",
            status = "PENDING",
            expiresAt = now + 60_000L,
        )
        val expiredPending = activePending.copy(expiresAt = now - 1_000L)

        assertFalse(ConnectedDeviceAdapter.isExpiredPending(activePending, now))
        assertTrue(ConnectedDeviceAdapter.isExpiredPending(expiredPending, now))
    }

    @Test
    fun `devicesViewModel exposes sync counts and marks records synced on batch success`() = runTest {
        val snapshotFlow = MutableStateFlow(
            EcosystemSnapshot(
                isLocalLoaded = true,
                stats = TransactionStats(total = 5, syncPending = 2, synced = 2, syncFailed = 1),
                permissions = SystemPermissionsSnapshot(notifGranted = true, smsGranted = true, batteryIgnored = true, isOnline = true),
                isOwner = true,
                capabilities = SharedTransactionsSync.resolveCapabilities(true, "", ""),
                myDeviceId = "DEV-OWNER",
                myDeviceName = "Owner Phone",
            )
        )
        val coordinator = mockk<SharedEcosystemCoordinator>(relaxed = true)
        every { coordinator.snapshot } returns snapshotFlow
        every { coordinator.revocationEvents } returns MutableSharedFlow()

        val authRepo = mockk<AuthRepository>(relaxed = true)
        val pairingRepo = mockk<PairingRepository>(relaxed = true)
        val deviceRepo = mockk<DeviceRepository>(relaxed = true)
        val sharedTxRepo = mockk<SharedTransactionRepository>(relaxed = true)
        val txRepo = mockk<TransactionRepository>(relaxed = true)
        val prefsRepo = mockk<PreferencesRepository>(relaxed = true)

        val pendingRecord = TransactionRecord(
            id = "tx-11",
            amountMinor = 500_00L,
            senderName = "Rahul",
            sourceApp = "Paytm",
            utr = "412345678901",
            transactionTimestamp = 1_700_000_000_000L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_PENDING,
        )
        coEvery { txRepo.getPendingSyncBatch(100) } returns listOf(pendingRecord)
        every { sharedTxRepo.buildTransactionKey(pendingRecord) } returns "tx_key_11"
        every { sharedTxRepo.publishBatch(listOf(pendingRecord), any()) } answers {
            secondArg<(Result<Int>) -> Unit>().invoke(Result.success(1))
        }

        val vm = DevicesViewModel(
            coordinator = coordinator,
            authRepository = authRepo,
            pairingRepository = pairingRepo,
            deviceRepository = deviceRepo,
            sharedTransactionRepository = sharedTxRepo,
            transactionRepository = txRepo,
            preferencesRepository = prefsRepo,
        )
        val messages = mutableListOf<Pair<String, Boolean>>()
        val uiJob = launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        val msgJob = launch(UnconfinedTestDispatcher(testScheduler)) { vm.syncMessages.collect { messages.add(it) } }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(3, state.pendingSyncCount)
        assertEquals(2, state.syncedCount)

        vm.syncAllLocalToSharedFeed()
        advanceUntilIdle()

        coVerify(exactly = 1) { txRepo.markSynced("tx-11", "tx_key_11") }
        coVerify(atLeast = 1) { coordinator.reloadLocalAndConfig() }
        assertEquals(listOf("Synced 1 transactions" to false), messages)
        uiJob.cancel()
        msgJob.cancel()
    }
}
