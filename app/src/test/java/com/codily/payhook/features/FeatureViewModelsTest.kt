package com.codily.payhook.features

import android.content.Context
import android.graphics.Bitmap
import com.codily.payhook.MainActivity
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.data.qr.ZxingQrGenerator
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.EcosystemCapabilities
import com.codily.payhook.domain.model.EcosystemSnapshot
import com.codily.payhook.domain.model.MerchantProfileRecord
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStats
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.qr.ParsedUpiUri
import com.codily.payhook.features.activity.ActivityViewModel
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.activity.DeviceFilterOption
import com.codily.payhook.features.activity.UnifiedListItem
import com.codily.payhook.features.devices.DeviceDisplayRules
import com.codily.payhook.features.devices.DevicesViewModel
import com.codily.payhook.features.home.HomeViewModel
import com.codily.payhook.features.qr.QrViewModel
import com.codily.payhook.features.settings.SettingsViewModel
import com.codily.payhook.features.shell.BiometricLockHelper
import com.codily.payhook.features.shell.BiometricModality
import com.codily.payhook.features.transactiondetail.TransactionDetailViewModel
import com.codily.payhook.testing.FakeAuthRepository
import com.codily.payhook.testing.FakeDeviceRepository
import com.codily.payhook.testing.FakeEcosystemCoordinator
import com.codily.payhook.testing.FakePairingRepository
import com.codily.payhook.testing.FakePreferencesRepository
import com.codily.payhook.testing.FakeQrGenerationRepository
import com.codily.payhook.testing.FakeSharedQrRepository
import com.codily.payhook.testing.FakeSharedTransactionRepository
import com.codily.payhook.testing.FakeTransactionRepository
import com.codily.payhook.testing.MainDispatcherRule
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
class FeatureViewModelsTest {

    @get:Rule
    val mainDispatcherRule = MainDispatcherRule()

    @Test
    fun `home viewmodel projects device name stats and connection state`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(
                isLocalLoaded = true,
                isOwner = true,
                ownerUid = "owner-1",
                myDeviceName = "Front Desk",
                stats = TransactionStats(total = 4),
            ),
        )
        val vm = HomeViewModel(coordinator)
        val collectJob = backgroundScope.launch { vm.uiState.collect {} }
        runCurrent()

        assertEquals("Front Desk", vm.uiState.value.myDeviceName)
        assertEquals(4, vm.uiState.value.stats.total)
        assertTrue(vm.uiState.value.isOwner)

        coordinator.setSnapshot(
            coordinator.snapshot.value.copy(
                isOwner = false,
                isPairedUser = true,
                myDeviceName = "Counter 2",
            ),
        )
        runCurrent()
        assertEquals("Counter 2", vm.uiState.value.myDeviceName)
        assertTrue(vm.uiState.value.isPairedUser)
        collectJob.cancel()
    }

    @Test
    fun `activity viewmodel debounces search filters computes grouped headers and exports records`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val todayStart = Formatters.startOfTodayMillis()
        val tx1 = DisplayTransaction(
            stableId = "local_1",
            amount = 500.0,
            senderName = "Deepak Joshi",
            sourceApp = "Paytm",
            upiRefNumber = "111222333444",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = todayStart + 5_000L,
            deviceName = "Counter 1",
            deviceId = "dev-local",
            isLocal = true,
            localRecord = TransactionRecord(
                id = "1",
                amountMinor = 50_000L,
                senderName = "Deepak Joshi",
                sourceApp = "Paytm",
                utr = "111222333444",
                transactionTimestamp = todayStart + 5_000L,
            ),
        )
        val tx2 = DisplayTransaction(
            stableId = "local_2",
            amount = 150.0,
            senderName = "Zoya Khan",
            sourceApp = "PhonePe",
            upiRefNumber = "999888777666",
            status = TransactionStatus.CAPTURE_UNMATCHED,
            createdAt = todayStart - 86_400_000L,
            deviceName = "Billing Tab",
            deviceId = "dev-2",
            isLocal = false,
            captureStatus = TransactionStatus.CAPTURE_UNMATCHED,
        )
        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(
                isLocalLoaded = true,
                mergedTransactions = listOf(tx1, tx2),
                localTransactions = listOfNotNull(tx1.localRecord),
                connectedDevices = listOf(
                    ConnectedDeviceItem(
                        deviceId = "dev-local",
                        deviceName = "Counter 1",
                        model = "Pixel 8",
                        role = "OWNER",
                        status = "ONLINE",
                    ),
                    ConnectedDeviceItem(
                        deviceId = "dev-2",
                        deviceName = "Billing Tab",
                        model = "Galaxy",
                        role = "RELAY",
                        status = "ONLINE",
                    ),
                ),
                sharedTransactions = listOf(
                    SharedTransactionItem(
                        key = "shared_key_1",
                        amount = 500.0,
                        senderName = "Deepak Joshi",
                        sourceApp = "Paytm",
                        upiRefNumber = "111222333444",
                        status = TransactionStatus.CAPTURE_CAPTURED,
                        createdAt = todayStart + 5_000L,
                    ),
                ),
                myDeviceId = "dev-local",
                myDeviceName = "Counter 1",
            ),
        )

        val vm = ActivityViewModel(
            coordinator = coordinator,
            sharedTransactionRepository = FakeSharedTransactionRepository(),
            defaultDispatcher = mainDispatcherRule.dispatcher,
        )
        val collectJob = backgroundScope.launch { vm.uiState.collect {} }
        advanceUntilIdle()

        assertEquals(2, vm.uiState.value.filteredTransactions.size)
        assertTrue(vm.uiState.value.groupedListItems.any { it is UnifiedListItem.Header })
        assertEquals(50_000L, vm.uiState.value.todayMatchedAmountMinor)
        assertEquals(
            listOf("Billing Tab", "Counter 1"),
            vm.uiState.value.availableDevices.map { it.deviceName },
        )

        vm.setSearchQuery("zoya")
        assertEquals("zoya", vm.searchQuery.value)
        advanceTimeBy(150.milliseconds)
        runCurrent()
        assertEquals("zoya", vm.searchQuery.value)
        assertEquals(2, vm.uiState.value.filteredTransactions.size)
        advanceTimeBy(150.milliseconds)
        runCurrent()
        assertEquals(listOf("local_2"), vm.uiState.value.filteredTransactions.map { it.stableId })

        vm.setDateRangeFilter(DateRangeFilter.TODAY)
        advanceUntilIdle()
        assertTrue(vm.uiState.value.filteredTransactions.isEmpty())

        vm.clearFilters()
        vm.setDeviceFilter(DeviceFilterOption(deviceId = "dev-local", deviceName = "Counter 1"))
        advanceUntilIdle()
        assertEquals(listOf("local_1"), vm.uiState.value.filteredTransactions.map { it.stableId })

        vm.applyFilters(DateRangeFilter.ALL, DeviceFilterOption(deviceId = "dev-2", deviceName = "Billing Tab"))
        advanceUntilIdle()
        assertEquals(listOf("local_2"), vm.uiState.value.filteredTransactions.map { it.stableId })
        assertTrue(vm.uiState.value.hasDialogFilters)

        assertTrue(vm.findMatchingRemoteKeys(tx1).contains("shared_key_1"))
        assertEquals(1, vm.buildExportRecords().size)

        assertFalse(vm.uiState.value.hasMoreTransactions)
        coordinator.setSnapshot(
            coordinator.snapshot.value.copy(hasMoreTransactions = true, isLoadingMoreTransactions = true),
        )
        advanceUntilIdle()
        assertTrue(vm.uiState.value.hasMoreTransactions)
        assertTrue(vm.uiState.value.isLoadingMoreTransactions)
        vm.loadMoreTransactions()
        assertEquals(1, coordinator.loadMoreCalls)

        collectJob.cancel()
    }

    @Test
    fun `activity viewmodel canDeleteTransaction allows standalone local deletes and restricts paired non-owner remote items`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val localWithFirebaseKey = DisplayTransaction(
            stableId = "local_1",
            amount = 250.0,
            senderName = "Rohan",
            sourceApp = "Paytm",
            upiRefNumber = "111222333444",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 10_000L,
            deviceName = "Counter 1",
            deviceId = "dev-local",
            isLocal = true,
            localRecord = TransactionRecord(
                id = "1",
                amountMinor = 25_000L,
                senderName = "Rohan",
                sourceApp = "Paytm",
                utr = "111222333444",
                transactionTimestamp = 10_000L,
                firebaseKey = "tx_preassigned_key",
            ),
        )
        val syncedLocalAndShared = localWithFirebaseKey.copy(
            sharedItem = SharedTransactionItem(
                key = "tx_preassigned_key",
                amount = 250.0,
                senderName = "Rohan",
                sourceApp = "Paytm",
                upiRefNumber = "111222333444",
                status = TransactionStatus.CAPTURE_CAPTURED,
                createdAt = 10_000L,
            ),
        )
        val remoteOnly = DisplayTransaction(
            stableId = "remote_1",
            amount = 500.0,
            senderName = "Meera",
            sourceApp = "Paytm",
            upiRefNumber = "999888777666",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 20_000L,
            deviceName = "Billing Tab",
            deviceId = "dev-2",
            isLocal = false,
            sharedItem = SharedTransactionItem(
                key = "remote_only_key",
                amount = 500.0,
                senderName = "Meera",
                sourceApp = "Paytm",
                upiRefNumber = "999888777666",
                status = TransactionStatus.CAPTURE_CAPTURED,
                createdAt = 20_000L,
            ),
        )

        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(
                isLocalLoaded = true,
                isOwner = false,
                isPairedUser = false,
                sharedTransactions = emptyList(),
            ),
        )
        val vm = ActivityViewModel(
            coordinator = coordinator,
            sharedTransactionRepository = FakeSharedTransactionRepository(),
            defaultDispatcher = mainDispatcherRule.dispatcher,
        )

        // Standalone local record with pre-assigned firebaseKey must be deletable
        assertTrue(vm.canDeleteTransaction(localWithFirebaseKey))

        // Paired non-owner: can delete local-only unsynced record, cannot delete remote-only or remote-backed shared item
        coordinator.setSnapshot(
            coordinator.snapshot.value.copy(
                isOwner = false,
                isPairedUser = true,
                sharedTransactions = listOf(remoteOnly.sharedItem!!, syncedLocalAndShared.sharedItem!!),
            ),
        )
        val unsyncedLocal = localWithFirebaseKey.copy(
            stableId = "local_2",
            upiRefNumber = "333444555666",
            localRecord = localWithFirebaseKey.localRecord!!.copy(
                id = "2",
                utr = "333444555666",
                firebaseKey = "unsynced_key",
            ),
        )
        assertTrue(vm.canDeleteTransaction(unsyncedLocal))
        assertFalse(vm.canDeleteTransaction(syncedLocalAndShared))
        assertFalse(vm.canDeleteTransaction(remoteOnly))

        // Paired owner can delete any local or remote item
        coordinator.setSnapshot(coordinator.snapshot.value.copy(isOwner = true))
        assertTrue(vm.canDeleteTransaction(syncedLocalAndShared))
        assertTrue(vm.canDeleteTransaction(remoteOnly))
    }

    @Test
    fun `qr viewmodel caches bitmaps builds dynamic amount uri and decodes qr imports`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val mockBitmap = mockk<Bitmap>(relaxed = true)
        val qrRepo = FakeQrGenerationRepository(
            MerchantProfileRecord(
                upiId = "store@okhdfcbank",
                payeeName = "Star Groceries",
                defaultNote = "Invoice",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        ).apply {
            nextBitmap = mockBitmap
            nextDecodeResult = Result.success(
                ParsedUpiUri(
                    rawUri = "upi://pay?pa=newstore@ybl&pn=New%20Store&tn=Fresh",
                    upiId = "newstore@ybl",
                    payeeName = "New Store",
                    note = "Fresh",
                ),
            )
        }
        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(
                isLocalLoaded = true,
                isOwner = false,
                ownerUid = null,
                deviceCount = 1,
            ),
        )
        val vm = QrViewModel(qrRepo, FakeSharedQrRepository(), coordinator)
        val collectJob = backgroundScope.launch { vm.uiState.collect {} }

        advanceUntilIdle()
        assertEquals("store@okhdfcbank", vm.uiState.value.upiId)
        assertEquals(1, qrRepo.generateBitmapCalls)

        // Updating deviceCount only should reuse cached bitmap without invoking ZXing again.
        coordinator.setSnapshot(coordinator.snapshot.value.copy(deviceCount = 3))
        advanceUntilIdle()
        assertEquals(1, qrRepo.generateBitmapCalls)

        vm.onPresetAmountClicked("250")
        advanceUntilIdle()
        assertEquals("250.00", vm.uiState.value.formattedAmount)
        assertTrue(vm.uiState.value.upiUri.orEmpty().contains("mam=0.01"))
        assertEquals(2, qrRepo.generateBitmapCalls)

        vm.resetAmount()
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.formattedAmount)

        var importedOk = false
        vm.importQrFromUri("content://gallery/qr.png") { res -> importedOk = res.isSuccess }
        advanceUntilIdle()
        assertTrue(importedOk)
        assertEquals("newstore@ybl", qrRepo.merchantProfile.value?.upiId)
        collectJob.cancel()
    }

    @Test
    fun `qr viewmodel resets isSyncingToDevices when publishSharedQr is cancelled mid-flight`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val qrRepo = FakeQrGenerationRepository(
            MerchantProfileRecord(
                upiId = "store@okhdfcbank",
                payeeName = "Star Groceries",
                defaultNote = "Invoice",
                createdAt = 1L,
                updatedAt = 1L,
            ),
        ).apply {
            nextBitmap = mockk<Bitmap>(relaxed = true)
        }
        val publishStarted = CompletableDeferred<Unit>()
        val suspendingSharedQrRepo = object : com.codily.payhook.domain.qr.SharedQrRepository {
            override fun observeSharedQr(ownerUid: String?) = kotlinx.coroutines.flow.flowOf<com.codily.payhook.domain.qr.SharedQrRecord?>(null)
            override suspend fun publishSharedQr(record: com.codily.payhook.domain.qr.SharedQrRecord): Result<Unit> {
                publishStarted.complete(Unit)
                awaitCancellation()
            }
            override suspend fun clearSharedQr(): Result<Unit> = Result.success(Unit)
        }
        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(
                isLocalLoaded = true,
                isOwner = true,
                isPairedUser = false,
                ownerUid = "owner-1",
                deviceCount = 2,
            ),
        )
        val vm = QrViewModel(qrRepo, suspendingSharedQrRepo, coordinator)
        val collectJob = backgroundScope.launch { vm.uiState.collect {} }

        // Advance past the 300ms publish debounce so publishSharedQr suspends mid-sync
        advanceTimeBy(350.milliseconds)
        runCurrent()
        publishStarted.await()
        assertTrue(vm.uiState.value.isSyncingToDevices)

        // Entering an invalid amount cancels collectLatest mid-publishSharedQr
        vm.onAmountInputChanged("999999999")
        advanceUntilIdle()
        assertFalse(vm.uiState.value.isSyncingToDevices)

        collectJob.cancel()
    }

    @Test
    fun `devices viewmodel batch syncs valid records updates prefs and forwards revocation events`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val pendingTx = TransactionRecord(
            id = "tx_sync_1",
            amountMinor = 50_000L,
            senderName = "Buyer",
            sourceApp = "Paytm",
            utr = "123456123456",
            transactionTimestamp = 10_000L,
            captureStatus = TransactionStatus.CAPTURE_CAPTURED,
            syncStatus = TransactionStatus.SYNC_PENDING,
        )
        val unmatchedTx = TransactionRecord(
            id = "tx_unmatched",
            amountMinor = 10_000L,
            senderName = "Unknown",
            sourceApp = "Paytm",
            utr = null,
            transactionTimestamp = 12_000L,
            captureStatus = TransactionStatus.CAPTURE_UNMATCHED,
            syncStatus = TransactionStatus.SYNC_PENDING,
        )
        val coordinator = FakeEcosystemCoordinator()
        val txRepo = FakeTransactionRepository(listOf(pendingTx, unmatchedTx))
        val sharedTxRepo = FakeSharedTransactionRepository()
        val prefsRepo = FakePreferencesRepository()
        val qrGenerator = mockk<ZxingQrGenerator>()
        val mockBmp = mockk<Bitmap>(relaxed = true)
        every { qrGenerator.generate(any(), any(), any()) } returns mockBmp
        val notifier = mockk<PaymentAlertNotifier>(relaxed = true)

        val vm = DevicesViewModel(
            coordinator = coordinator,
            authRepository = FakeAuthRepository(),
            pairingRepository = FakePairingRepository(),
            deviceRepository = FakeDeviceRepository(),
            sharedTransactionRepository = sharedTxRepo,
            transactionRepository = txRepo,
            preferencesRepository = prefsRepo,
            qrGenerator = qrGenerator,
            alertNotifier = notifier,
            computeDispatcher = mainDispatcherRule.dispatcher,
        )

        val msgDeferred = async { vm.syncMessages.first() }
        runCurrent()
        vm.syncAllLocalToSharedFeed()
        advanceUntilIdle()
        val (msg, _) = msgDeferred.await()
        assertEquals("Synced 1 transactions", msg)
        assertEquals(1, sharedTxRepo.publishedBatches.size)
        assertEquals(listOf("tx_sync_1"), sharedTxRepo.publishedBatches[0].map { it.id })
        assertEquals(TransactionStatus.SYNC_SYNCED, txRepo.records.first { it.id == "tx_sync_1" }.syncStatus)

        var renderedBitmap: Bitmap? = null
        vm.generatePairingQrBitmap("payhook://pair?token=PHK-TEST") { bmp -> renderedBitmap = bmp }
        advanceUntilIdle()
        assertEquals(mockBmp, renderedBitmap)

        vm.resetAlertBaseline()
        verify(exactly = 1) { notifier.resetBaseline() }

        vm.setSharedFeedPublishEnabled(true)
        assertTrue(prefsRepo.isSharedFeedPublishEnabled())
        assertTrue(coordinator.identityRefreshCalls >= 1)

        val revDeferred = async { vm.revocationEvents.first() }
        runCurrent()
        coordinator.emitRevocation()
        revDeferred.await()
    }

    @Test
    fun `settings and transaction detail viewmodels mutate prefs clear logs and route deletes`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val mockContext = mockk<Context>(relaxed = true)
        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(isLocalLoaded = true, isOwner = true, ownerUid = "owner-1"),
        )
        val txRepo = FakeTransactionRepository()
        val prefsRepo = FakePreferencesRepository()

        val settingsVm = SettingsViewModel(
            context = mockContext,
            coordinator = coordinator,
            transactionRepository = txRepo,
            preferencesRepository = prefsRepo,
        )

        settingsVm.setThemeMode(ThemeHelper.MODE_DARK)
        settingsVm.setBiometricLockEnabled(true)
        settingsVm.setSoundboxEnabled(true)
        assertEquals(ThemeHelper.MODE_DARK, prefsRepo.getThemeMode())
        assertTrue(prefsRepo.isBiometricLockEnabled())
        assertTrue(prefsRepo.isSoundboxEnabled())

        var cleared = false
        settingsVm.clearLocalLogs { cleared = true }
        advanceUntilIdle()
        assertTrue(cleared)
        assertTrue(txRepo.clearAllCalled)
        assertTrue(coordinator.reloadCalls >= 1)

        val detailVm = TransactionDetailViewModel(coordinator, FakeSharedTransactionRepository())
        val tx = DisplayTransaction(
            stableId = "local_9",
            amount = 75.0,
            senderName = "Buyer",
            sourceApp = "Paytm",
            upiRefNumber = "444555666777",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 50_000L,
            deviceName = "Counter 1",
            deviceId = "dev-local",
            isLocal = true,
            localRecord = TransactionRecord(
                id = "9",
                amountMinor = 7_500L,
                senderName = "Buyer",
                sourceApp = "Paytm",
                utr = "444555666777",
                transactionTimestamp = 50_000L,
                firebaseKey = "fb_9",
            ),
        )
        detailVm.loadDetails(tx)
        assertEquals(tx, detailVm.uiState.value.transaction)

        detailVm.delete(tx = tx, matchingRemoteKeys = listOf("extra_key"), isOwner = true) {}
        assertEquals("9", coordinator.removedRequests.single().first)
        assertEquals(listOf("extra_key", "fb_9"), coordinator.removedRequests.single().second)

        detailVm.delete(tx = tx, matchingRemoteKeys = listOf("extra_key"), isOwner = false) {}
        assertTrue(coordinator.removedRequests.last().second.isEmpty())
    }

    @Test
    fun `settings viewmodel uiState updates immediately on preference and theme changes`() = runTest(
        mainDispatcherRule.dispatcher,
    ) {
        val mockContext = mockk<Context>(relaxed = true)
        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(isLocalLoaded = true, isListenerPaused = false),
        )
        val settingsVm = SettingsViewModel(
            context = mockContext,
            coordinator = coordinator,
            transactionRepository = FakeTransactionRepository(),
            preferencesRepository = FakePreferencesRepository(),
        )
        val collectJob = backgroundScope.launch { settingsVm.uiState.collect {} }
        runCurrent()

        assertTrue(settingsVm.uiState.value.isListenerEnabled)
        assertTrue(settingsVm.uiState.value.bankSmsEnabled)
        assertTrue(settingsVm.uiState.value.smsAntiSpoof)
        assertTrue(settingsVm.uiState.value.paymentAlertsEnabled)
        assertFalse(settingsVm.uiState.value.soundboxEnabled)
        assertFalse(settingsVm.uiState.value.biometricLock)
        assertEquals(ThemeHelper.MODE_SYSTEM, settingsVm.uiState.value.themeMode)

        // Mutate every preference without emitting any new coordinator.snapshot
        settingsVm.setListenerPaused(true)
        settingsVm.setBankSmsEnabled(false)
        settingsVm.setSmsAntiSpoofEnabled(false)
        settingsVm.setPaymentAlertsEnabled(false)
        settingsVm.setSoundboxEnabled(true)
        settingsVm.setBiometricLockEnabled(true)
        settingsVm.setThemeMode(ThemeHelper.MODE_DARK)
        runCurrent()

        assertFalse(settingsVm.uiState.value.isListenerEnabled)
        assertFalse(settingsVm.uiState.value.bankSmsEnabled)
        assertFalse(settingsVm.uiState.value.smsAntiSpoof)
        assertFalse(settingsVm.uiState.value.paymentAlertsEnabled)
        assertTrue(settingsVm.uiState.value.soundboxEnabled)
        assertTrue(settingsVm.uiState.value.biometricLock)
        assertEquals(ThemeHelper.MODE_DARK, settingsVm.uiState.value.themeMode)

        collectJob.cancel()
    }

    @Test
    fun `shell lock grace back action biometric modality and device classification behave consistently`() {
        assertFalse(
            MainActivity.shouldRelockAfterBackground(
                lockEnabled = false,
                isUnlockedThisSession = false,
                lastBackgroundedElapsedMs = 0L,
                nowElapsedMs = 100_000L,
            ),
        )
        assertTrue(
            MainActivity.shouldRelockAfterBackground(
                lockEnabled = true,
                isUnlockedThisSession = true,
                lastBackgroundedElapsedMs = 1_000L,
                nowElapsedMs = 1_000L + MainActivity.LOCK_GRACE_PERIOD_MS,
            ),
        )
        assertEquals(
            MainActivity.BackAction.COLLAPSE_SEARCH,
            MainActivity.resolveBackAction(isLocked = false, currentTabId = MainActivity.TAB_TRANSACTIONS, isActivitySearchOpen = true),
        )
        assertEquals(
            BiometricModality.FACE_OR_FINGERPRINT,
            BiometricLockHelper.resolveBiometricModality(
                isBiometricAvailable = true,
                hasFaceHardware = true,
                hasFingerprintHardware = true,
            ),
        )
        assertEquals("Tablet • Galaxy Tab S9", DeviceDisplayRules.classifyDeviceType("Galaxy Tab S9", "ONLINE"))
        assertTrue(
            DeviceDisplayRules.isExpiredPending(
                ConnectedDeviceItem("d1", "Cashier", "Phone", "VIEWER", "PENDING", expiresAt = 100L),
                nowMillis = 200L,
            ),
        )
        assertFalse(EcosystemCapabilities.resolve(false, "VIEWER", "owner-1").canListen)
    }
}
