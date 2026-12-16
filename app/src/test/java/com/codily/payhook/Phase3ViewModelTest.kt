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
import com.codily.payhook.features.activity.ActivityViewModel
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.devices.DevicesViewModel
import com.codily.payhook.features.home.HomeViewModel
import com.codily.payhook.features.settings.SettingsViewModel
import com.codily.payhook.features.transactiondetail.TransactionDetailViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.just
import io.mockk.mockk
import io.mockk.runs
import io.mockk.verify
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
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
class Phase3ViewModelTest {

    private val testDispatcher = StandardTestDispatcher()

    private lateinit var snapshotFlow: MutableStateFlow<EcosystemSnapshot>
    private lateinit var revocationFlow: MutableSharedFlow<Unit>
    private lateinit var coordinator: SharedEcosystemCoordinator
    private lateinit var authRepository: AuthRepository
    private lateinit var pairingRepository: PairingRepository
    private lateinit var deviceRepository: DeviceRepository
    private lateinit var sharedTransactionRepository: SharedTransactionRepository
    private lateinit var transactionRepository: TransactionRepository
    private lateinit var preferencesRepository: PreferencesRepository

    @Before
    fun setUp() {
        Dispatchers.setMain(testDispatcher)
        snapshotFlow = MutableStateFlow(EcosystemSnapshot())
        revocationFlow = MutableSharedFlow(extraBufferCapacity = 2)

        coordinator = mockk(relaxed = true)
        every { coordinator.snapshot } returns snapshotFlow
        every { coordinator.revocationEvents } returns revocationFlow

        authRepository = mockk(relaxed = true)
        pairingRepository = mockk(relaxed = true)
        deviceRepository = mockk(relaxed = true)
        sharedTransactionRepository = mockk(relaxed = true)
        transactionRepository = mockk(relaxed = true)
        preferencesRepository = mockk(relaxed = true)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun `homeViewModel maps snapshot state and forwards refresh`() = runTest {
        val sampleDisplay = DisplayTransaction(
            stableId = "loc_1",
            amount = 500.0,
            senderName = "Ananya",
            sourceApp = "Paytm for Business",
            upiRefNumber = "412345678901",
            status = TransactionQueueDb.CAPTURE_CAPTURED,
            createdAt = 1_700_000_000_000L,
            deviceName = "Pixel",
            deviceId = "DEV-1",
            isLocal = true,
            localRecord = null,
            sharedItem = null,
            amountMinor = 500_00L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_SYNCED,
        )
        snapshotFlow.value = EcosystemSnapshot(
            isLocalLoaded = true,
            mergedTransactions = listOf(sampleDisplay),
            stats = TransactionStats(total = 1, captured = 1, synced = 1),
            permissions = SystemPermissionsSnapshot(notifGranted = true, smsGranted = true, batteryIgnored = true, isOnline = true),
            isOwner = true,
            capabilities = SharedTransactionsSync.resolveCapabilities(true, "", ""),
            deviceCount = 3,
        )

        val vm = HomeViewModel(coordinator)
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertFalse(state.isLoading)
        assertTrue(state.isOwner)
        assertEquals(3, state.deviceCount)
        assertEquals(1, state.mergedTransactions.size)

        vm.refresh()
        verify(exactly = 1) { coordinator.refreshAll() }
        collectJob.cancel()
    }

    @Test
    fun `activityViewModel filters transactions by source app, status, query, and clears filters`() = runTest {
        val txLocal = DisplayTransaction(
            stableId = "loc_1",
            amount = 1200.0,
            senderName = "Rahul Sharma",
            sourceApp = "Paytm",
            upiRefNumber = "412345678901",
            status = TransactionQueueDb.CAPTURE_ENRICHED,
            createdAt = 1_700_000_010_000L,
            deviceName = "Owner Phone",
            deviceId = "DEV-OWNER",
            isLocal = true,
            localRecord = null,
            sharedItem = null,
            amountMinor = 1200_00L,
            captureStatus = TransactionQueueDb.CAPTURE_ENRICHED,
            syncStatus = TransactionQueueDb.SYNC_SYNCED,
        )
        val txRemote = DisplayTransaction(
            stableId = "rem_2",
            amount = 800.0,
            senderName = "Priya Nair",
            sourceApp = "PhonePe",
            upiRefNumber = "998877665544",
            status = TransactionQueueDb.CAPTURE_CAPTURED,
            createdAt = 1_700_000_020_000L,
            deviceName = "Counter Tab",
            deviceId = "DEV-COUNTER",
            isLocal = false,
            localRecord = null,
            sharedItem = null,
            amountMinor = 800_00L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_SYNCED,
        )

        snapshotFlow.value = EcosystemSnapshot(
            isLocalLoaded = true,
            mergedTransactions = listOf(txRemote, txLocal),
            myDeviceId = "DEV-OWNER",
            isOwner = true,
            isViewer = false,
            capabilities = SharedTransactionsSync.resolveCapabilities(true, "", ""),
        )

        val vm = ActivityViewModel(coordinator, sharedTransactionRepository, preferencesRepository)
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.filteredTransactions.size)

        vm.setSourceAppFilter("Paytm")
        advanceUntilIdle()
        assertEquals(listOf("loc_1"), vm.uiState.value.filteredTransactions.map { it.stableId })

        vm.setSourceAppFilter(null)
        vm.setSearchQuery("priya")
        advanceUntilIdle()
        assertEquals(listOf("rem_2"), vm.uiState.value.filteredTransactions.map { it.stableId })

        vm.setSearchQuery("")
        vm.setStatusFilter(TransactionQueueDb.SYNC_SYNCED)
        advanceUntilIdle()
        assertEquals(2, vm.uiState.value.filteredTransactions.size)
        vm.setStatusFilter(TransactionQueueDb.CAPTURE_UNMATCHED)
        advanceUntilIdle()
        assertEquals(0, vm.uiState.value.filteredTransactions.size)
        vm.setStatusFilter(null)

        vm.setDateRangeFilter(DateRangeFilter.TODAY)
        vm.setSourceAppFilter("PhonePe")
        vm.setSearchQuery("priya")
        advanceUntilIdle()
        vm.clearFilters()
        advanceUntilIdle()
        assertEquals(DateRangeFilter.ALL, vm.uiState.value.dateRangeFilter)
        assertEquals(null, vm.uiState.value.sourceAppFilter)
        assertEquals("", vm.uiState.value.searchQuery)
        assertEquals(2, vm.uiState.value.filteredTransactions.size)
        collectJob.cancel()
    }

    @Test
    fun `devicesViewModel forwards batch sync and pairing claim refresh`() = runTest {
        val localRecords = listOf(
            TransactionRecord(
                id = "1",
                amountMinor = 250_00L,
                senderName = "Test",
                sourceApp = "Paytm",
                utr = "412345678901",
                transactionTimestamp = 1_700_000_000_000L,
                captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
                syncStatus = TransactionQueueDb.SYNC_SYNCED,
            )
        )
        coEvery { transactionRepository.getAllTransactions(100) } returns localRecords
        every { sharedTransactionRepository.publishBatch(localRecords, any()) } answers {
            val cb = secondArg<(Result<Int>) -> Unit>()
            cb(Result.success(1))
        }
        every { pairingRepository.claimPairingToken("PHK-TOKEN", "Counter", any()) } answers {
            val cb = thirdArg<(Result<ConnectedDeviceItem>) -> Unit>()
            cb(
                Result.success(
                    ConnectedDeviceItem(
                        deviceId = "DEV-2",
                        deviceName = "Counter",
                        model = "Pixel",
                        role = "RELAY",
                        status = "ONLINE",
                    )
                )
            )
        }

        val vm = DevicesViewModel(
            coordinator = coordinator,
            authRepository = authRepository,
            pairingRepository = pairingRepository,
            deviceRepository = deviceRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            transactionRepository = transactionRepository,
            preferencesRepository = preferencesRepository,
        )

        val messages = mutableListOf<Pair<String, Boolean>>()
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.syncMessages.collect { messages.add(it) }
        }

        var claimSucceeded = false
        vm.claimPairingToken("PHK-TOKEN", "Counter") { res ->
            claimSucceeded = res.isSuccess
        }
        assertTrue(claimSucceeded)
        verify(exactly = 1) { coordinator.refreshIdentityAndPermissions() }

        vm.syncAllLocalToSharedFeed()
        advanceUntilIdle()
        assertEquals(listOf("Synced 1 transactions" to false), messages)
        collectJob.cancel()
    }

    @Test
    fun `settingsViewModel maps preferences and invokes repository actions`() = runTest {
        every { preferencesRepository.isSmsAntiSpoofEnabled() } returns true
        every { preferencesRepository.isBankSmsEnabled() } returns false
        every { preferencesRepository.isPaymentAlertsEnabled() } returns true
        every { preferencesRepository.isSoundboxEnabled() } returns true
        every { preferencesRepository.isBiometricLockEnabled() } returns true
        coEvery { transactionRepository.clearAll() } just runs

        snapshotFlow.value = EcosystemSnapshot(
            isLocalLoaded = true,
            permissions = SystemPermissionsSnapshot(notifGranted = true, smsGranted = true, batteryIgnored = true),
            capabilities = SharedTransactionsSync.resolveCapabilities(true, "", ""),
            isListenerPaused = false,
            isOwner = true,
            deviceCount = 2,
        )

        val vm = SettingsViewModel(coordinator, transactionRepository, preferencesRepository)
        val collectJob = launch(UnconfinedTestDispatcher(testScheduler)) {
            vm.uiState.collect {}
        }
        advanceUntilIdle()

        val state = vm.uiState.value
        assertTrue(state.isListenerEnabled)
        assertFalse(state.bankSmsEnabled)
        assertTrue(state.soundboxEnabled)
        assertTrue(state.biometricLock)

        vm.setListenerPaused(true)
        verify { preferencesRepository.setListenerPaused(true) }

        vm.clearLocalLogs()
        advanceUntilIdle()
        coVerify { transactionRepository.clearAll() }
        collectJob.cancel()
    }

    @Test
    fun `settingsViewModel exposes persisted soundboxEnabled on initial state before upstream emissions`() {
        every { preferencesRepository.isSoundboxEnabled() } returns true
        every { preferencesRepository.isBiometricLockEnabled() } returns true
        every { preferencesRepository.isBankSmsEnabled() } returns false

        val vm = SettingsViewModel(coordinator, transactionRepository, preferencesRepository)
        val initial = vm.uiState.value
        assertTrue(initial.soundboxEnabled)
        assertTrue(initial.biometricLock)
        assertFalse(initial.bankSmsEnabled)
        assertFalse(initial.isLocalLoaded)
    }

    @Test
    fun `transactionDetailViewModel loads transaction and delegates delete`() = runTest {
        val localRecord = TransactionRecord(
            id = "77",
            amountMinor = 999_00L,
            senderName = "Rohan",
            sourceApp = "Paytm for Business",
            utr = "412345678901",
            transactionTimestamp = 1_700_000_000_000L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY,
        )
        val display = DisplayTransaction(
            stableId = "loc_77",
            amount = 999.0,
            senderName = "Rohan",
            sourceApp = "Paytm for Business",
            upiRefNumber = "412345678901",
            status = TransactionQueueDb.CAPTURE_CAPTURED,
            createdAt = 1_700_000_000_000L,
            deviceName = "Pixel",
            deviceId = "DEV-1",
            isLocal = true,
            localRecord = localRecord,
            sharedItem = null,
            amountMinor = 999_00L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY,
        )

        val vm = TransactionDetailViewModel(coordinator)
        vm.loadDetails(display)
        advanceUntilIdle()

        val loaded = vm.uiState.first()
        assertEquals("loc_77", loaded.transaction?.stableId)

        vm.delete(localId = "77", remoteKeys = listOf("k1"), isOwner = false) {}
        verify { coordinator.removeLocalAndRemoteTransactions("77", emptyList(), any()) }
    }
}
