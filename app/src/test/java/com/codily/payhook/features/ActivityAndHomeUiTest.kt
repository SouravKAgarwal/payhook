package com.codily.payhook.features

import android.app.Application
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOff
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.MainActivity
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.core.designsystem.theme.PayHookSduiTheme
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.data.sdui.BundledSduiLoader
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.EcosystemSnapshot
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.sdui.SduiBindingContext
import com.codily.payhook.domain.sdui.SduiNode
import com.codily.payhook.domain.sdui.SduiThemeConfig
import kotlinx.serialization.json.Json
import com.codily.payhook.features.activity.ActivityUiState
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.activity.DeviceFilterOption
import com.codily.payhook.features.activity.TransactionListGrouper
import com.codily.payhook.features.activity.UnifiedListItem
import com.codily.payhook.features.devices.DevicesUiState
import com.codily.payhook.features.home.HomeUiState
import com.codily.payhook.features.qr.QrUiState
import com.codily.payhook.features.sdui.SduiRenderEnvironment
import com.codily.payhook.features.sdui.SduiScreenView
import com.codily.payhook.features.sdui.widgets.RenderDomainCompositeNode
import com.codily.payhook.features.sdui.widgets.SduiDomainBindings
import com.codily.payhook.features.settings.SettingsViewModel
import com.codily.payhook.features.shell.ActivityFilterBottomSheet
import com.codily.payhook.features.shell.BiometricModality
import com.codily.payhook.features.shell.PayHookAppShell
import com.codily.payhook.features.shell.SetAmountDialog
import com.codily.payhook.features.shell.TransactionDetailBottomSheet
import com.codily.payhook.testing.FakeEcosystemCoordinator
import com.codily.payhook.testing.FakePreferencesRepository
import com.codily.payhook.testing.FakeTransactionRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ActivityAndHomeUiTest {
    @Test
    fun loadingKeepsVisiblePaymentsAndDistinguishesEmptyOfflineAndDelayedFeeds() {
        val waiting = EcosystemSnapshot(ownerUid = "store", isLocalLoaded = true)
        assertTrue(waiting.isLoadingTransactions)
        assertFalse(waiting.copy(isSharedLoaded = true).isLoadingTransactions)
        assertFalse(waiting.copy(permissions = SystemPermissionsSnapshot(isOnline = false)).isLoadingTransactions)
        assertFalse(waiting.copy(ownerUid = null).isLoadingTransactions)
        assertFalse(waiting.copy(isSharedLoadDelayed = true).isLoadingTransactions)
        val cached = DisplayTransaction(
            stableId = "cached", amount = 10.0, senderName = "Aarav", sourceApp = "Paytm",
            upiRefNumber = null, status = "SYNCED", createdAt = 1, deviceName = null, deviceId = null, isLocal = true,
        )
        assertFalse(waiting.copy(mergedTransactions = listOf(cached)).isLoadingTransactions)
    }

    @Test
    fun recentAndActivitySkeletonsGiveWayToEmptyOrDelayedMessages() {
        val env = SduiRenderEnvironment(bundle = loadBundled(), bindingContext = SduiBindingContext())
        val home = androidx.compose.runtime.mutableStateOf(true)
        val loading = androidx.compose.runtime.mutableStateOf(true)
        val delayed = androidx.compose.runtime.mutableStateOf(false)
        composeRule.setContent {
            PayHookSduiTheme(themeConfig = env.bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                val node = if (home.value) SduiNode.RecentPaymentsCompositeNode(id = "recent")
                    else SduiNode.TransactionFeedCompositeNode(id = "feed")
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        homeState = HomeUiState(isLoading = loading.value, isSyncDelayed = delayed.value),
                        activityState = ActivityUiState(isLoading = loading.value, isSyncDelayed = delayed.value),
                    ),
                )
            }
        }
        for (isHome in listOf(true, false)) {
            composeRule.runOnIdle { home.value = isHome; loading.value = true; delayed.value = false }
            val empty = if (isHome) "Incoming payments will appear here" else "No payments yet"
            composeRule.onNodeWithContentDescription("Loading payments").assertIsDisplayed()
            composeRule.onNodeWithText("No payments today").assertDoesNotExist()
            composeRule.onNodeWithText(empty).assertDoesNotExist()
            composeRule.runOnIdle { loading.value = false; delayed.value = true }
            composeRule.onNodeWithText("Waiting for store payments").assertIsDisplayed()
            composeRule.onNodeWithContentDescription("Loading payments").assertDoesNotExist()
            composeRule.runOnIdle { delayed.value = false }
            composeRule.onNodeWithText(empty).assertIsDisplayed()
        }
    }


    @get:Rule
    val composeRule = createComposeRule()

    private fun loadBundled(): com.codily.payhook.domain.sdui.SduiBundle {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        return BundledSduiLoader(ctx, Json { ignoreUnknownKeys = true }).loadOrFallback()
    }

    @Test
    fun `studio layers render one header per tab and open the selected device sheet`() {
        val bundle = loadBundled()
        assertFalse(bundle.navigation.topBar.homeOnly)
        val todayStart = Formatters.startOfTodayMillis()
        val tx = DisplayTransaction(
            stableId = "tx_layer_1",
            amount = 450.0,
            senderName = "Neha Kapoor",
            sourceApp = "Paytm",
            upiRefNumber = "535719002499",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = todayStart + 60_000L,
            deviceName = "Counter Alpha",
            deviceId = "main",
            isLocal = true,
            amountMinor = 45_000L,
        )
        val screen = androidx.compose.runtime.mutableStateOf("tab_home")
        val bindings = SduiDomainBindings(
            homeState = HomeUiState(isLoading = false, mergedTransactions = listOf(tx)),
            activityState = ActivityUiState(
                isLoading = false,
                mergedTransactions = listOf(tx),
                filteredTransactions = listOf(tx),
                groupedListItems = TransactionListGrouper.groupByDate(listOf(tx)),
            ),
            devicesState = DevicesUiState(
                isOwner = true,
                isLoading = false,
                myDeviceId = "main",
                myDeviceName = "Main Counter",
                devices = listOf(ConnectedDeviceItem("counter", "Counter 1", "Pixel", "VIEWER", "ONLINE")),
            ),
        )
        val env = SduiRenderEnvironment(
            bundle = bundle,
            bindingContext = SduiBindingContext(
                role = "OWNER",
                flags = mapOf("capabilities.canListen" to true),
                strings = mapOf("home.greeting" to "Good evening, Main Counter"),
            ),
            onCompositeRender = { node, renderEnv, mod -> RenderDomainCompositeNode(node, renderEnv, bindings, mod) },
        )
        composeRule.setContent {
            PayHookSduiTheme(themeConfig = bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                SduiScreenView(bundle.screens.getValue(screen.value), env)
            }
        }
        composeRule.onNodeWithText("Good evening, Main Counter").assertIsDisplayed()
        composeRule.onNodeWithText("Quick actions").performScrollTo().assertIsDisplayed()
        composeRule.onNodeWithText("Recent Transactions").performScrollTo().assertIsDisplayed()

        composeRule.runOnIdle { screen.value = "tab_activity" }
        composeRule.onNodeWithText("Activity").assertIsDisplayed()
        composeRule.onNodeWithText("UTR 535719002499").assertIsDisplayed()
        composeRule.onNodeWithText("Counter Alpha", substring = true).assertDoesNotExist()

        composeRule.runOnIdle { screen.value = "tab_collect" }
        composeRule.onNodeWithText("Collect").assertIsDisplayed()

        composeRule.runOnIdle { screen.value = "tab_devices" }
        composeRule.onNodeWithText("Devices").assertIsDisplayed()
        composeRule.onNodeWithText("Main Counter").performScrollTo().performClick()
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        composeRule.onNodeWithText(ctx.getString(R.string.btn_rename_device)).performClick()
        composeRule.onNodeWithText("Counter 1").performScrollTo().performClick()
        composeRule.onNodeWithText(ctx.getString(R.string.device_change_access)).assertIsDisplayed()
    }

    @Test
    fun `recent payments composite formats relative dates without leaking hidden device names`() {
        val todayStart = Formatters.startOfTodayMillis()
        val txToday = DisplayTransaction(
            stableId = "tx_1",
            amount = 250.0,
            senderName = "Aarav",
            sourceApp = "Paytm",
            upiRefNumber = "123456789012",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = todayStart + 60_000L,
            deviceName = "Hidden Counter",
            deviceId = "dev-1",
            isLocal = true,
            amountMinor = 25_000L,
            capturedByUid = "u1",
            capturedByEmail = "staff@store.test",
        )
        val txYesterday = DisplayTransaction(
            stableId = "tx_2",
            amount = 100.0,
            senderName = "Neha",
            sourceApp = "GPay",
            upiRefNumber = "223456789012",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = todayStart - 3_600_000L,
            deviceName = "Owner Pixel",
            deviceId = "dev-2",
            isLocal = false,
            amountMinor = 10_000L,
        )
        var clicked: DisplayTransaction? = null
        val node = SduiNode.RecentPaymentsCompositeNode(
            id = "recent_list",
            showDeviceBadge = false,
        )
        val env = SduiRenderEnvironment(
            bundle = loadBundled(),
            bindingContext = SduiBindingContext(),
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = env.bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        homeState = HomeUiState(
                            isLoading = false,
                            mergedTransactions = listOf(txToday, txYesterday),
                            myDeviceName = "Front Desk",
                        ),
                        onTransactionClick = { clicked = it },
                    ),
                )
            }
        }

        val todayLabel = "Today · ${Formatters.formatTime(txToday.createdAt)}"
        val yesterdayLabel = "Yesterday · ${Formatters.formatTime(txYesterday.createdAt)}"

        composeRule.onNodeWithText("Aarav").assertIsDisplayed()
        composeRule.onNodeWithText(todayLabel).assertIsDisplayed()
        composeRule.onNodeWithText(yesterdayLabel).assertIsDisplayed()
        composeRule.onNodeWithText("Hidden Counter", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("staff@store.test", substring = true).assertDoesNotExist()

        composeRule.onNodeWithText("Aarav").performClick()
        assertEquals("tx_1", clicked?.stableId)
    }

    @Test
    fun `transaction list grouper formats today yesterday and older dates consistently`() {
        val todayStart = Formatters.startOfTodayMillis()
        val todayTs = todayStart + 60_000L
        val yesterdayTs = todayStart - 3_600_000L
        val olderTs = todayStart - (10L * 86_400_000L)

        val rows = TransactionListGrouper.groupByDate(
            listOf(
                DisplayTransaction("t1", 100.0, "Buyer 1", "Paytm", "111", TransactionStatus.CAPTURE_CAPTURED, todayTs, "Secret", "d1", true),
                DisplayTransaction("t2", 200.0, "Buyer 2", "Paytm", "222", TransactionStatus.CAPTURE_CAPTURED, yesterdayTs, "Secret", "d1", true),
                DisplayTransaction("t3", 300.0, "Buyer 3", "Paytm", "333", TransactionStatus.CAPTURE_CAPTURED, olderTs, "Secret", "d1", true),
            ),
        )

        val headers = rows.filterIsInstance<UnifiedListItem.Header>()
        assertEquals(3, headers.size)
        assertTrue(headers[0].isToday)
        assertEquals("Today", headers[0].title)
        assertEquals("Yesterday", headers[1].title)
        assertFalse(headers[2].isToday)
    }

    @Test
    fun `transaction feed composite triggers search toggle and filter sheet callbacks`() {
        var searchOpened = false
        var filterOpened = false
        val node = SduiNode.TransactionFeedCompositeNode(id = "feed")
        val env = SduiRenderEnvironment(
            bundle = loadBundled(),
            bindingContext = SduiBindingContext(),
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = env.bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        activityState = ActivityUiState(isLoading = false),
                        onActivitySearchOpenChange = { searchOpened = it },
                        onOpenFilterSheet = { filterOpened = true },
                    ),
                )
            }
        }

        val context = ApplicationProvider.getApplicationContext<Application>()
        composeRule.onNodeWithContentDescription(context.getString(R.string.hint_search_transactions)).performClick()
        assertTrue(searchOpened)

        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_filter_transactions)).performClick()
        assertTrue(filterOpened)
    }

    @Test
    fun `activity filter bottom sheet displays date and device chips and applies selection`() {
        var appliedDate: DateRangeFilter? = null
        var appliedDevice: DeviceFilterOption? = null
        val counter2 = DeviceFilterOption(deviceId = "dev-2", deviceName = "Counter 2")
        val frontDesk = DeviceFilterOption(deviceId = "dev-1", deviceName = "Front Desk")

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = SduiThemeConfig(), themeMode = ThemeHelper.MODE_LIGHT) {
                ActivityFilterBottomSheet(
                    initialDateRange = DateRangeFilter.ALL,
                    initialDevice = null,
                    availableDevices = listOf(counter2, frontDesk),
                    onDismiss = {},
                    onApply = { date, dev ->
                        appliedDate = date
                        appliedDevice = dev
                    },
                )
            }
        }

        composeRule.onNodeWithText("Counter 2").performClick()
        composeRule.onNodeWithText("Today").performClick()
        composeRule.onNodeWithText("Apply filters").performClick()

        assertEquals(DateRangeFilter.TODAY, appliedDate)
        assertEquals(counter2, appliedDevice)
    }

    @Test
    fun `activity transaction card shows device name when enabled and never displays capturing email`() {
        val todayStart = Formatters.startOfTodayMillis()
        val tx = DisplayTransaction(
            stableId = "tx_act_1",
            amount = 350.0,
            senderName = "Vikram Patel",
            sourceApp = "Paytm",
            upiRefNumber = "412345678901",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = todayStart + 60_000L,
            deviceName = "Counter 1",
            deviceId = "dev-1",
            isLocal = true,
            amountMinor = 35_000L,
            capturedByUid = "u1",
            capturedByEmail = "cashier@store.test",
        )
        val node = SduiNode.TransactionFeedCompositeNode(
            id = "feed",
            showDeviceInRow = true,
        )
        val env = SduiRenderEnvironment(
            bundle = loadBundled(),
            bindingContext = SduiBindingContext(),
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = env.bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        activityState = ActivityUiState(
                            isLoading = false,
                            mergedTransactions = listOf(tx),
                            filteredTransactions = listOf(tx),
                            groupedListItems = TransactionListGrouper.groupByDate(listOf(tx)),
                        ),
                    ),
                )
            }
        }

        composeRule.onNodeWithText("Vikram Patel").assertIsDisplayed()
        composeRule.onNodeWithText("Counter 1", substring = true).assertIsDisplayed()
        composeRule.onNodeWithText("cashier@store.test", substring = true).assertDoesNotExist()
    }

    @Test
    fun `transaction detail bottom sheet omits detected via cloud backup and captured synced pills`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bundle = BundledSduiLoader(context, Json { ignoreUnknownKeys = true }).loadOrFallback()
        val tx = DisplayTransaction(
            stableId = "local_t1",
            amount = 750.0,
            senderName = "Ananya Verma",
            sourceApp = "Paytm",
            upiRefNumber = "535719002418",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 1_765_000_000_000L,
            deviceName = "Main Counter",
            deviceId = "dev-1",
            isLocal = true,
            syncStatus = TransactionStatus.SYNC_SYNCED,
            capturedByUid = "u1",
            capturedByEmail = "cashier@store.test",
        )

        var copied: String? = null
        composeRule.setContent {
            PayHookSduiTheme(themeConfig = bundle.theme, themeMode = ThemeHelper.MODE_DARK) {
                TransactionDetailBottomSheet(
                    tx = tx,
                    canDelete = true,
                    bundle = bundle,
                    onDismiss = {},
                    onCopyUtr = { copied = it },
                    onRequestDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("Ananya Verma").assertIsDisplayed()
        composeRule.onNodeWithText("Main Counter").assertIsDisplayed()
        composeRule.onNodeWithText("Received on").assertIsDisplayed()
        composeRule.onNodeWithText("Receiving phone").assertDoesNotExist()
        composeRule.onNodeWithText("cashier@store.test", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("535719002418").performScrollTo().performClick()
        assertEquals("535719002418", copied)
        composeRule.onNodeWithText("Captured from payment alerts", substring = true).assertDoesNotExist()
        composeRule.onNodeWithText("Detected via").assertDoesNotExist()
        composeRule.onNodeWithText("Cloud backup").assertDoesNotExist()
        composeRule.onNodeWithText("Captured").assertDoesNotExist()
        composeRule.onNodeWithText("Synced").assertDoesNotExist()
    }

    @Test
    fun `set amount bottom sheet selects preset and applies amount`() {
        var appliedAmount: String? = null
        val state = QrUiState(
            upiId = "store@paytm",
            payeeName = "Sharma Stores",
            amountInput = "",
            noteInput = "",
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = SduiThemeConfig(), themeMode = ThemeHelper.MODE_DARK) {
                SetAmountDialog(
                    state = state,
                    onDismiss = {},
                    onApply = { appliedAmount = it },
                    onReset = {},
                )
            }
        }

        composeRule.onNodeWithText("₹500").performClick()
        composeRule.onNodeWithText("Apply").performClick()

        assertEquals("500", appliedAmount)
    }

    @Test
    fun `settings shell switches and theme selector update UI immediately on tap`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bundle = loadBundled()
        val prefs = FakePreferencesRepository()
        val coordinator = FakeEcosystemCoordinator(
            EcosystemSnapshot(isLocalLoaded = true, isOwner = true, ownerUid = "owner-1"),
        )
        val settingsVm = SettingsViewModel(
            context = context,
            coordinator = coordinator,
            transactionRepository = FakeTransactionRepository(),
            preferencesRepository = prefs,
        )
        var renderedDark = false

        composeRule.setContent {
            val settingsState by settingsVm.uiState.collectAsState()
            PayHookSduiTheme(themeConfig = bundle.theme, themeMode = settingsState.themeMode) {
                renderedDark = PayHookTheme.colors.isDark
                PayHookAppShell(
                    bundle = bundle,
                    selectedTabId = MainActivity.TAB_SYSTEM,
                    onSelectTab = {},
                    homeState = HomeUiState(isLoading = false),
                    activityState = ActivityUiState(isLoading = false),
                    qrState = QrUiState(),
                    devicesState = DevicesUiState(),
                    settingsState = settingsState,
                    permissions = SystemPermissionsSnapshot(),
                    installedVersionCode = 1L,
                    updateDownloadPct = null,
                    updateErrorMessage = null,
                    isLocked = false,
                    biometricModality = BiometricModality.NONE,
                    hasFaceHardware = false,
                    activeModal = null,
                    onOpenModal = {},
                    onUnlockClick = {},
                    onJumpToMissingSetup = {},
                    onStartOrInstallUpdate = {},
                    onSearchQueryChanged = {},
                    onApplyActivityFilters = { _, _ -> },
                    onTogglePreference = { key ->
                        when (key) {
                            "listener_enabled" -> settingsVm.setListenerPaused(!prefs.isListenerPaused())
                            "soundbox_enabled" -> settingsVm.setSoundboxEnabled(!prefs.isSoundboxEnabled())
                        }
                    },
                    onSetThemeMode = { mode -> settingsVm.setThemeMode(mode) },
                    onOpenOnboarding = {},
                    onOpenUrl = {},
                    onExportTransactions = {},
                    onClearLocalLogs = {},
                    canDeleteTransaction = { true },
                    onConfirmDeleteTransaction = {},
                    onScanMerchantQr = {},
                    onUploadMerchantQr = {},
                    onSaveMerchantProfile = { _, _, _, _ -> },
                    onApplySetAmount = {},
                    onResetAmount = {},
                    onShareQr = {},
                    onCreatePairingInvite = { _, _, _ -> },
                    onGeneratePairingQrBitmap = { _, _ -> },
                    onClaimPairingToken = { _, _, _ -> },
                    onScanPairingQr = {},
                    onSignInOwner = { _, _, _, _ -> },
                    onSignOutOwner = {},
                    onDisconnectStore = {},
                    onRenameDevice = { _, _ -> },
                    onUpdateDeviceRole = { _, _ -> },
                    onRevokeDevice = {},
                    onTogglePublishEnabled = {},
                    onClearSharedFeed = {},
                    onPermissionAction = {},
                    onCopyText = { _, _ -> },
                    onSharePairingCode = {},
                    onShowToast = {},
                    onRequestExitApp = {},
                )
            }
        }

        composeRule.onNodeWithText("UPI payment listener").assertDoesNotExist()
        composeRule.onNodeWithText("Payment capture").performScrollTo().performClick()
        composeRule.onNodeWithText("Capture permissions").assertDoesNotExist()
        val listener = composeRule.onNodeWithText("UPI payment listener")
        listener.assertIsOn().performScrollTo().performClick()
        composeRule.waitForIdle()
        listener.assertIsOff()

        val voice = composeRule.onNodeWithText("Voice alerts")
        voice.assertIsOff().performScrollTo().performClick()
        composeRule.waitForIdle()
        voice.assertIsOn()

        assertFalse(renderedDark)
        composeRule.onNodeWithText("Dark").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(renderedDark)
    }

    @Test
    fun `transaction feed search field accepts rapid typed input and clears cleanly`() {
        var lastQuery = ""
        val node = SduiNode.TransactionFeedCompositeNode(id = "feed")
        val env = SduiRenderEnvironment(
            bundle = loadBundled(),
            bindingContext = SduiBindingContext(),
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = env.bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        activityState = ActivityUiState(isLoading = false),
                        isActivitySearchOpen = true,
                        onSearchQueryChanged = { lastQuery = it },
                    ),
                )
            }
        }

        val context = ApplicationProvider.getApplicationContext<Application>()
        composeRule.onNode(hasSetTextAction()).performTextInput("p")
        composeRule.onNode(hasSetTextAction()).performTextInput("ay")
        composeRule.onNode(hasSetTextAction()).performTextInput("tm")
        composeRule.waitForIdle()

        assertEquals("paytm", lastQuery)
        composeRule.onNodeWithText("paytm").assertIsDisplayed()

        composeRule.onNodeWithContentDescription(context.getString(R.string.action_clear)).performClick()
        composeRule.waitForIdle()
        assertEquals("", lastQuery)
        composeRule.onNodeWithText("paytm").assertDoesNotExist()
    }
}
