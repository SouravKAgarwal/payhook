package com.codily.payhook.features.shell

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.NavigationRailItemDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.foundation.layout.heightIn
import androidx.compose.ui.draw.shadow
import androidx.compose.runtime.LaunchedEffect
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.emptyFlow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.codily.payhook.MainActivity
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.core.designsystem.theme.SduiIcon
import com.codily.payhook.core.designsystem.theme.tactileClickable
import com.codily.payhook.domain.model.AppUpdateInfo
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.sdui.SduiAction
import com.codily.payhook.domain.sdui.SduiBindingContext
import com.codily.payhook.domain.sdui.SduiBundle
import com.codily.payhook.domain.sdui.SduiConditionEvaluator
import com.codily.payhook.domain.sdui.SduiNavTabItem
import com.codily.payhook.domain.sdui.SduiScreenId
import com.codily.payhook.domain.sdui.SduiTemplateResolver
import com.codily.payhook.domain.sdui.SduiValidator
import com.codily.payhook.domain.update.AppUpdateRules
import com.codily.payhook.features.activity.ActivityUiState
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.activity.DeviceFilterOption
import com.codily.payhook.features.devices.DevicesUiState
import com.codily.payhook.features.home.HomeGreetingFormatter
import com.codily.payhook.features.home.HomeUiState
import com.codily.payhook.features.qr.QrUiState
import com.codily.payhook.features.sdui.SduiRenderEnvironment
import com.codily.payhook.features.sdui.SduiScreenView
import com.codily.payhook.features.sdui.widgets.RenderDomainCompositeNode
import com.codily.payhook.features.sdui.widgets.SduiDomainBindings
import com.codily.payhook.features.settings.SettingsUiState
import java.time.LocalTime

sealed interface PayHookOverlayModal {
    data class TransactionDetail(val tx: DisplayTransaction, val canDelete: Boolean) : PayHookOverlayModal
    data object ActivityFilters : PayHookOverlayModal
    data class PairingDrawer(val openAdminTab: Boolean) : PayHookOverlayModal
    data object MerchantProfile : PayHookOverlayModal
    data object SetAmount : PayHookOverlayModal
    data object FullscreenQr : PayHookOverlayModal
    data object CapturePermissions : PayHookOverlayModal
    data class ExportFormat(val records: List<TransactionRecord>, val ownerUid: String?) : PayHookOverlayModal
    data class RenameDevice(val deviceId: String, val currentName: String) : PayHookOverlayModal
    data class ChangeDeviceRole(val device: ConnectedDeviceItem) : PayHookOverlayModal
    data class ConfirmDeleteTransaction(val tx: DisplayTransaction) : PayHookOverlayModal
    data object ConfirmClearLocalLogs : PayHookOverlayModal
    data object ConfirmSignOutOwner : PayHookOverlayModal
    data object ConfirmDisconnectStore : PayHookOverlayModal
    data object ConfirmClearSharedFeed : PayHookOverlayModal
    data class ConfirmRevokeDevice(val device: ConnectedDeviceItem) : PayHookOverlayModal
}

@Composable
fun PayHookAppShell(
    paymentArrivals: Flow<String> = emptyFlow(),
    bundle: SduiBundle,
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
    homeState: HomeUiState,
    activityState: ActivityUiState,
    activitySearchQuery: String = activityState.searchQuery,
    qrState: QrUiState,
    devicesState: DevicesUiState,
    settingsState: SettingsUiState,
    permissions: SystemPermissionsSnapshot,
    installedVersionCode: Long,
    updateDownloadPct: Int?,
    updateErrorMessage: String?,
    isLocked: Boolean,
    biometricModality: BiometricModality,
    hasFaceHardware: Boolean,
    activeModal: PayHookOverlayModal?,
    onOpenModal: (PayHookOverlayModal?) -> Unit,
    onUnlockClick: (UnlockMode) -> Unit,
    onJumpToMissingSetup: () -> Unit,
    onStartOrInstallUpdate: (AppUpdateInfo) -> Unit,
    onSearchQueryChanged: (String) -> Unit,
    onApplyActivityFilters: (DateRangeFilter, DeviceFilterOption?) -> Unit,
    onLoadMoreTransactions: () -> Unit = {},
    onTogglePreference: (prefKey: String) -> Unit,
    onSetThemeMode: (String) -> Unit,
    onOpenOnboarding: () -> Unit,
    onOpenUrl: (String) -> Unit,
    onExportTransactions: (asCsv: Boolean?) -> Unit,
    onClearLocalLogs: () -> Unit,
    canDeleteTransaction: (DisplayTransaction) -> Boolean,
    onConfirmDeleteTransaction: (DisplayTransaction) -> Unit,
    onScanMerchantQr: () -> Unit,
    onUploadMerchantQr: () -> Unit,
    onSaveMerchantProfile: (String, String, String?, (Result<Unit>) -> Unit) -> Unit,
    onApplySetAmount: (String) -> Unit,
    onResetAmount: () -> Unit,
    onShareQr: () -> Unit,
    onCreatePairingInvite: (String, String, (Result<ConnectedDeviceItem>) -> Unit) -> Unit,
    onGeneratePairingQrBitmap: (String, (Bitmap?) -> Unit) -> Unit,
    onClaimPairingToken: (String, String?, (Result<ConnectedDeviceItem>) -> Unit) -> Unit,
    onScanPairingQr: ((String) -> Unit) -> Unit,
    onSignInOwner: (String, String, Boolean, (Result<String>) -> Unit) -> Unit,
    onSignOutOwner: () -> Unit,
    onDisconnectStore: () -> Unit,
    onRenameDevice: (String, String) -> Unit,
    onUpdateDeviceRole: (ConnectedDeviceItem, String) -> Unit,
    onRevokeDevice: (ConnectedDeviceItem) -> Unit,
    onTogglePublishEnabled: (Boolean) -> Unit,
    onClearSharedFeed: () -> Unit,
    onSyncAllLocal: () -> Unit = {},
    onPermissionAction: (String) -> Unit,
    onCopyText: (String, String) -> Unit,
    onSharePairingCode: (String) -> Unit,
    onShowToast: (String) -> Unit,
    onRequestExitApp: () -> Unit,
) {
    val context = LocalContext.current
    val colors = PayHookTheme.colors
    var dismissedBanners by remember { mutableStateOf(emptySet<String>()) }
    var isActivitySearchOpen by rememberSaveable { mutableStateOf(false) }

    val role = when {
        homeState.isOwner -> "OWNER"
        settingsState.isViewer -> "VIEWER"
        homeState.isPairedUser -> "RELAY"
        else -> "STANDALONE"
    }

    val todayStart = Formatters.startOfTodayMillis()
    var heroAmountMinor = 0L
    var heroCount = 0
    for (tx in homeState.mergedTransactions) {
        if ((tx.createdAt >= todayStart) && (tx.captureStatus != TransactionStatus.CAPTURE_UNMATCHED)) {
            heroAmountMinor += tx.amountMinor
            heroCount++
        }
    }
    val latestTodayTime = homeState.mergedTransactions
        .firstOrNull { (it.createdAt >= todayStart) && (it.captureStatus != TransactionStatus.CAPTURE_UNMATCHED) }
        ?.let { Formatters.formatTime(it.createdAt) }
    val pendingPayments = homeState.isLoading || homeState.isSyncDelayed
    val lastPaymentLabel = when {
        homeState.isLoading -> stringResource(R.string.payments_loading)
        homeState.isSyncDelayed -> stringResource(R.string.payments_sync_delayed)
        !homeState.isOnline -> stringResource(R.string.home_offline_mode)
        latestTodayTime != null -> stringResource(R.string.home_last_payment_fmt, latestTodayTime)
        else -> stringResource(R.string.home_no_payments_today)
    }

    val availUpdate = homeState.availableUpdate
    val updateAvailable = (availUpdate != null) && AppUpdateRules.isUpdateAvailable(installedVersionCode, availUpdate)
    val updateMandatory = (availUpdate != null) && AppUpdateRules.isMandatoryUpdate(installedVersionCode, availUpdate)
    val updateTitle = if (availUpdate != null) {
        stringResource(
            if (updateMandatory) R.string.update_required_fmt else R.string.update_available_fmt,
            availUpdate.latestVersionName,
        )
    } else {
        ""
    }
    val updateSubtitle = when {
        updateDownloadPct != null && updateDownloadPct >= 99 -> stringResource(R.string.update_verifying)
        updateDownloadPct != null -> stringResource(R.string.update_downloading_fmt, updateDownloadPct)
        updateErrorMessage != null -> updateErrorMessage
        availUpdate?.isCachedApkReady == true -> stringResource(R.string.update_ready_to_install)
        else -> availUpdate?.releaseNotes?.ifBlank { stringResource(R.string.update_default_notes) }.orEmpty()
    }
    val updateActionLabel = when {
        updateErrorMessage != null -> stringResource(R.string.btn_retry_update)
        availUpdate?.isCachedApkReady == true -> stringResource(R.string.btn_install_now)
        else -> stringResource(R.string.btn_update_now)
    }

    val devicesSummary = if (!settingsState.isOwner && settingsState.isPairedUser) {
        stringResource(R.string.devices_paired_store)
    } else {
        val count = maxOf(1, settingsState.deviceCount)
        pluralStringResource(R.plurals.settings_devices_synced, count, count)
    }

    val bindingCtx = SduiBindingContext(
        role = role,
        flags = mapOf(
            "home.showSetupBanner" to (homeState.canListen && !homeState.notifGranted),
            "update.showBanner" to updateAvailable,
            "capabilities.canListen" to settingsState.canListen,
            "settings.listenerEnabled" to settingsState.isListenerEnabled,
            "settings.bankSmsEnabled" to settingsState.bankSmsEnabled,
            "settings.smsAntiSpoof" to settingsState.smsAntiSpoof,
            "settings.paymentAlerts" to settingsState.paymentAlertsEnabled,
            "settings.soundboxEnabled" to settingsState.soundboxEnabled,
            "settings.biometricLock" to settingsState.biometricLock,
            "network.isOnline" to homeState.isOnline,
        ),
        strings = mapOf(
            "home.greeting" to HomeGreetingFormatter.formatGreeting(context, LocalTime.now().hour, homeState.myDeviceName),
            "home.todayTotalFormatted" to if (pendingPayments) "—" else "₹${Formatters.formatAmountMinor(heroAmountMinor)}",
            "home.todayCountLabel" to if (pendingPayments) "—" else pluralStringResource(R.plurals.summary_payments_count, heroCount, heroCount),
            "home.lastPaymentLabel" to lastPaymentLabel,
            "update.title" to updateTitle,
            "update.subtitle" to updateSubtitle,
            "update.actionLabel" to updateActionLabel,
            "settings.devicesSummary" to devicesSummary,
            "settings.themeMode" to settingsState.themeMode,
            "app.versionName" to settingsState.appVersionLabel.ifBlank { "1.1.000" },
        ),
        numbers = buildMap {
            if (updateDownloadPct != null) put("update.progress", updateDownloadPct.toDouble())
        },
    )

    val visibleTabs = remember(bundle.navigation.bottomNav.tabs, bindingCtx) {
        bundle.navigation.bottomNav.tabs.filter { tab ->
            SduiConditionEvaluator.isVisible(tab.roleVisibility, tab.visibleIf, bindingCtx)
        }
    }
    val activeTab = visibleTabs.firstOrNull { it.id == selectedTabId } ?: visibleTabs.firstOrNull()

    BackHandler(enabled = true) {
        val action = MainActivity.resolveBackAction(
            isLocked = isLocked,
            currentTabId = activeTab?.id ?: MainActivity.TAB_HOME,
            isActivitySearchOpen = isActivitySearchOpen,
        )
        when (action) {
            MainActivity.BackAction.COLLAPSE_SEARCH -> {
                isActivitySearchOpen = false
                onSearchQueryChanged("")
            }
            MainActivity.BackAction.GO_HOME -> {
                visibleTabs.firstOrNull { it.id == MainActivity.TAB_HOME }?.let { onSelectTab(it.id) } ?: onRequestExitApp()
            }
            MainActivity.BackAction.EXIT_APP -> onRequestExitApp()
        }
    }

    val handleAction: (SduiAction) -> Unit = { action ->
        when (action) {
            is SduiAction.NavigateTab -> onSelectTab(action.tabId)
            is SduiAction.OpenDialog -> when (action.dialogId) {
                SduiScreenId.DIALOG_CAPTURE_PERMISSIONS -> onOpenModal(PayHookOverlayModal.CapturePermissions)
                SduiScreenId.DIALOG_MERCHANT_PROFILE -> onOpenModal(PayHookOverlayModal.MerchantProfile)
                SduiScreenId.DIALOG_SET_AMOUNT -> onOpenModal(PayHookOverlayModal.SetAmount)
                SduiScreenId.DIALOG_QR_FULLSCREEN -> onOpenModal(PayHookOverlayModal.FullscreenQr)
                SduiScreenId.DIALOG_EXPORT_TRANSACTIONS -> onExportTransactions(null)
            }
            is SduiAction.OpenSheet -> when (action.sheetId) {
                SduiScreenId.SHEET_ACTIVITY_FILTERS -> onOpenModal(PayHookOverlayModal.ActivityFilters)
                SduiScreenId.SHEET_PAIRING_DRAWER -> onOpenModal(PayHookOverlayModal.PairingDrawer(false))
            }
            SduiAction.DismissOverlay -> onOpenModal(null)
            is SduiAction.DismissBanner -> {
                if (!updateMandatory || action.bannerKey != "home_update_banner") {
                    dismissedBanners = dismissedBanners + action.bannerKey
                }
            }
            is SduiAction.CopyText -> onCopyText(bindingCtx.lookupRaw(action.bindingKey), action.toastMessage)
            is SduiAction.OpenSystemSettings -> {
                if (action.target == "missing_setup") onJumpToMissingSetup() else onPermissionAction(action.target)
            }
            SduiAction.RequestSmsPermission -> onPermissionAction("sms_permission")
            is SduiAction.TogglePref -> onTogglePreference(action.prefKey)
            is SduiAction.SetThemeMode -> onSetThemeMode(action.mode)
            is SduiAction.ScanQr -> if (action.target == "merchant") onScanMerchantQr() else onOpenModal(PayHookOverlayModal.PairingDrawer(false))
            SduiAction.UploadQr -> onUploadMerchantQr()
            SduiAction.ShareQr -> onShareQr()
            is SduiAction.ExportTransactions -> {
                when (action.format.lowercase()) {
                    "csv" -> onExportTransactions(true)
                    "json" -> onExportTransactions(false)
                    else -> onExportTransactions(null)
                }
            }
            SduiAction.ClearLocalLogs -> onOpenModal(PayHookOverlayModal.ConfirmClearLocalLogs)
            SduiAction.OpenOnboarding -> onOpenOnboarding()
            is SduiAction.OpenUrl -> if (SduiValidator.isSafeExternalUrl(action.url)) onOpenUrl(action.url)
            SduiAction.SignOutOwner -> onOpenModal(PayHookOverlayModal.ConfirmSignOutOwner)
            SduiAction.DisconnectStore -> onOpenModal(PayHookOverlayModal.ConfirmDisconnectStore)
            SduiAction.ClearSharedFeed -> onOpenModal(PayHookOverlayModal.ConfirmClearSharedFeed)
            SduiAction.SyncAllLocal -> onSyncAllLocal()
            SduiAction.StartAppUpdate -> availUpdate?.let(onStartOrInstallUpdate)
            SduiAction.UnlockBiometric -> onUnlockClick(UnlockMode.BIOMETRIC)
            SduiAction.UnlockPin -> onUnlockClick(UnlockMode.PIN)
            is SduiAction.ShowToast -> onShowToast(action.message)
            is SduiAction.SubmitForm,
            is SduiAction.Custom -> Unit
        }
    }

    var arrivalId by remember(isLocked) { mutableStateOf<String?>(null) }
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    LaunchedEffect(paymentArrivals, lifecycle, isLocked) {
        if (!isLocked) lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            paymentArrivals.collectLatest { id ->
                arrivalId = id
                try {
                    delay(4000)
                } finally {
                    arrivalId = null
                }
            }
        }
    }
    val arrival = arrivalId?.let { id -> homeState.mergedTransactions.firstOrNull { it.stableId == id } }
    val domainBindings = SduiDomainBindings(
        highlightedPaymentId = arrivalId,
        homeState = homeState,
        activityState = activityState,
        searchQuery = activitySearchQuery,
        qrState = qrState,
        devicesState = devicesState,
        permissions = permissions,
        biometricModality = biometricModality,
        hasFaceHardware = hasFaceHardware,
        isActivitySearchOpen = isActivitySearchOpen,
        onActivitySearchOpenChange = { isActivitySearchOpen = it },
        onOpenTransactionsTab = { onSelectTab(MainActivity.TAB_TRANSACTIONS) },
        onTransactionClick = { tx ->
            onOpenModal(PayHookOverlayModal.TransactionDetail(tx = tx, canDelete = canDeleteTransaction(tx)))
        },
        onSearchQueryChanged = onSearchQueryChanged,
        onLoadMoreTransactions = onLoadMoreTransactions,
        onOpenFilterSheet = { onOpenModal(PayHookOverlayModal.ActivityFilters) },
        onJumpToMissingSetup = onJumpToMissingSetup,
        onEditMerchantProfile = { onOpenModal(PayHookOverlayModal.MerchantProfile) },
        onScanMerchantQr = onScanMerchantQr,
        onUploadMerchantQr = onUploadMerchantQr,
        onOpenSetAmount = { onOpenModal(PayHookOverlayModal.SetAmount) },
        onShareQr = onShareQr,
        onExpandQrPreview = { onOpenModal(PayHookOverlayModal.FullscreenQr) },
        onOpenPairingDrawer = { adminTab -> onOpenModal(PayHookOverlayModal.PairingDrawer(adminTab)) },
        onRenameDevice = { id, name -> onOpenModal(PayHookOverlayModal.RenameDevice(id, name)) },
        onChangeDeviceRole = { dev -> onOpenModal(PayHookOverlayModal.ChangeDeviceRole(dev)) },
        onRevokeDevice = { dev -> onOpenModal(PayHookOverlayModal.ConfirmRevokeDevice(dev)) },
        onSignOutOwner = { onOpenModal(PayHookOverlayModal.ConfirmSignOutOwner) },
        onDisconnectStore = { onOpenModal(PayHookOverlayModal.ConfirmDisconnectStore) },
        onTogglePublishEnabled = onTogglePublishEnabled,
        onClearSharedFeed = { onOpenModal(PayHookOverlayModal.ConfirmClearSharedFeed) },
        onPermissionAction = onPermissionAction,
        onUnlockClick = onUnlockClick,
    )

    val paymentBanner: @Composable () -> Unit = {
        if (arrival != null && !isLocked && settingsState.paymentAlertsEnabled) {
            Surface(
                modifier = Modifier.fillMaxWidth().padding(12.dp).tactileClickable {
                    arrivalId = null
                    domainBindings.onTransactionClick(arrival)
                },
                shape = RoundedCornerShape(18.dp),
                color = colors.primaryContainer,
                shadowElevation = 6.dp,
            ) {
                Text(
                    text = "₹${Formatters.formatAmountMinor(arrival.amountMinor)} · ${arrival.senderName ?: "Customer"}",
                    color = colors.onPrimaryContainer,
                    style = PayHookTheme.typography.titleMd,
                    modifier = Modifier.padding(16.dp),
                )
            }
        }
    }

    val env = SduiRenderEnvironment(
        bundle = bundle,
        bindingContext = bindingCtx,
        dismissedBanners = dismissedBanners,
        onAction = handleAction,
        onCompositeRender = { node, renderEnv, mod ->
            RenderDomainCompositeNode(node, renderEnv, domainBindings, mod)
        },
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(colors.surface)
            .windowInsetsPadding(WindowInsets.safeDrawing),
    ) {
        BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
            val useRail = maxWidth >= 600.dp
            Row(modifier = Modifier.fillMaxSize()) {
                if (useRail && bundle.navigation.bottomNav.visible && visibleTabs.isNotEmpty()) {
                    SduiNavigationRail(
                        bundle = bundle,
                        tabs = visibleTabs,
                        selectedTabId = activeTab?.id.orEmpty(),
                        onSelectTab = onSelectTab,
                    )
                }

                Column(modifier = Modifier.weight(1f).fillMaxHeight()) {
                    if (bundle.navigation.topBar.visible && (!bundle.navigation.topBar.homeOnly || activeTab?.id == MainActivity.TAB_HOME)) {
                        SduiTopHeader(
                            bundle = bundle,
                            bindingCtx = bindingCtx,
                            hideQrShortcut = activeTab?.id == "nav_collect",
                            onQrShortcutClick = { onSelectTab("nav_collect") },
                        )
                    }

                    Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
                        val tabIndexByScreen = visibleTabs.withIndex().associate { it.value.screenId to it.index }
                        AnimatedContent(
                            targetState = activeTab?.screenId ?: SduiScreenId.TAB_HOME,
                            transitionSpec = {
                                val fromIdx = tabIndexByScreen[initialState] ?: 0
                                val toIdx = tabIndexByScreen[targetState] ?: 0
                                val direction = if (toIdx >= fromIdx) 1 else -1
                                val enter = slideInHorizontally(tween(220, easing = FastOutSlowInEasing)) { width ->
                                    (width * 0.06f * direction).toInt()
                                } + fadeIn(tween(200))
                                val exit = slideOutHorizontally(tween(180, easing = FastOutSlowInEasing)) { width ->
                                    (-width * 0.05f * direction).toInt()
                                } + fadeOut(tween(160))
                                enter togetherWith exit
                            },
                            label = "tab_slide",
                        ) { screenId ->
                            val screenSchema = bundle.screens[screenId]
                            if (screenSchema != null) {
                                SduiScreenView(screen = screenSchema, env = env)
                            }
                        }
                    }

                    if (!useRail && bundle.navigation.bottomNav.visible && visibleTabs.isNotEmpty()) {
                        SduiBottomNavigationBar(
                            bundle = bundle,
                            tabs = visibleTabs,
                            selectedTabId = activeTab?.id.orEmpty(),
                            onSelectTab = onSelectTab,
                        )
                    }
                }
            }
        }

        if (activeModal == null && activeTab?.id != MainActivity.TAB_HOME) {
            AnimatedVisibility(visible = arrival != null && !isLocked) { paymentBanner() }
        }
        AnimatedVisibility(
            visible = isLocked,
            enter = fadeIn(tween(200)) + scaleIn(initialScale = 1.03f, animationSpec = tween(220)),
            exit = fadeOut(tween(180)) + scaleOut(targetScale = 0.98f, animationSpec = tween(180)),
            label = "lock_overlay_visibility",
        ) {
            val lockScreen = bundle.screens[SduiScreenId.LOCK_OVERLAY]
            if (lockScreen != null) {
                Surface(modifier = Modifier.fillMaxSize(), color = colors.surface) {
                    SduiScreenView(screen = lockScreen, env = env)
                }
            }
        }
    }

    // Active Modal / BottomSheet / Dialogs
    when (activeModal) {
        is PayHookOverlayModal.TransactionDetail -> {
            TransactionDetailBottomSheet(
                paymentBanner = paymentBanner,
                tx = activeModal.tx,
                canDelete = activeModal.canDelete,
                bundle = bundle,
                onDismiss = { onOpenModal(null) },
                onCopyUtr = { utr -> onCopyText(utr, "UTR copied") },
                onRequestDelete = {
                    onOpenModal(PayHookOverlayModal.ConfirmDeleteTransaction(activeModal.tx))
                },
            )
        }
        PayHookOverlayModal.ActivityFilters -> {
            ActivityFilterBottomSheet(
                initialDateRange = activityState.dateRangeFilter,
                initialDevice = activityState.deviceFilter,
                availableDevices = activityState.availableDevices,
                onDismiss = { onOpenModal(null) },
                onApply = onApplyActivityFilters,
            )
        }
        is PayHookOverlayModal.PairingDrawer -> {
            PairingDrawerBottomSheet(
                isOwner = devicesState.isOwner,
                initialAdminTab = activeModal.openAdminTab,
                bundle = bundle,
                onDismiss = { onOpenModal(null) },
                onCreateInvite = onCreatePairingInvite,
                onGenerateQrBitmap = onGeneratePairingQrBitmap,
                onClaimPairing = onClaimPairingToken,
                onScanPairingQr = onScanPairingQr,
                onSignInOwner = onSignInOwner,
                onCopyCode = { code -> onCopyText(code, "Invite code copied") },
                onShareCode = onSharePairingCode,
                onShowToast = onShowToast,
            )
        }
        PayHookOverlayModal.MerchantProfile -> {
            MerchantProfileDialog(
                state = qrState,
                bundle = bundle,
                onDismiss = { onOpenModal(null) },
                onScanMerchantQr = onScanMerchantQr,
                onUploadMerchantQr = onUploadMerchantQr,
                onSave = onSaveMerchantProfile,
                onShowToast = onShowToast,
            )
        }
        PayHookOverlayModal.SetAmount -> {
            SetAmountDialog(
                state = qrState,
                onDismiss = { onOpenModal(null) },
                onApply = onApplySetAmount,
                onReset = onResetAmount,
            )
        }
        PayHookOverlayModal.FullscreenQr -> {
            FullscreenQrDialog(
                state = qrState,
                onDismiss = { onOpenModal(null) },
            )
        }
        PayHookOverlayModal.CapturePermissions -> {
            CapturePermissionsDialog(
                bundle = bundle,
                permissions = permissions,
                onPermissionAction = onPermissionAction,
                onDismiss = { onOpenModal(null) },
            )
        }
        is PayHookOverlayModal.ExportFormat -> {
            ExportFormatDialog(
                rowCount = activeModal.records.size,
                onDismiss = { onOpenModal(null) },
                onSelectFormat = onExportTransactions,
            )
        }
        is PayHookOverlayModal.RenameDevice -> {
            RenameDeviceDialog(
                initialName = activeModal.currentName,
                onDismiss = { onOpenModal(null) },
                onConfirm = { newName -> onRenameDevice(activeModal.deviceId, newName) },
            )
        }
        is PayHookOverlayModal.ChangeDeviceRole -> {
            ChangeDeviceRoleDialog(
                device = activeModal.device,
                onDismiss = { onOpenModal(null) },
                onConfirm = { newRole -> onUpdateDeviceRole(activeModal.device, newRole) },
            )
        }
        is PayHookOverlayModal.ConfirmDeleteTransaction -> {
            val amt = activeModal.tx.amount?.let { stringResource(R.string.tx_amount_fmt, Formatters.formatAmount(it)) } ?: "N/A"
            val sender = activeModal.tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            SimpleConfirmDialog(
                title = stringResource(R.string.dialog_delete_tx_title),
                message = stringResource(R.string.dialog_delete_tx_message, amt, sender),
                confirmLabel = stringResource(R.string.btn_delete_confirm),
                destructive = true,
                onDismiss = { onOpenModal(null) },
                onConfirm = { onConfirmDeleteTransaction(activeModal.tx) },
            )
        }
        PayHookOverlayModal.ConfirmClearLocalLogs -> {
            SimpleConfirmDialog(
                title = "Clear Transaction History",
                message = "Delete all captured and historical transactions from this device?",
                confirmLabel = "Clear",
                destructive = true,
                onDismiss = { onOpenModal(null) },
                onConfirm = onClearLocalLogs,
            )
        }
        PayHookOverlayModal.ConfirmSignOutOwner -> {
            SimpleConfirmDialog(
                title = stringResource(R.string.dialog_owner_signout_title),
                message = stringResource(R.string.dialog_owner_signout_message),
                confirmLabel = stringResource(R.string.btn_owner_sign_out),
                destructive = true,
                onDismiss = { onOpenModal(null) },
                onConfirm = onSignOutOwner,
            )
        }
        PayHookOverlayModal.ConfirmDisconnectStore -> {
            SimpleConfirmDialog(
                title = stringResource(R.string.dialog_disconnect_store_title),
                message = stringResource(R.string.dialog_disconnect_store_message),
                confirmLabel = stringResource(R.string.btn_disconnect_store),
                destructive = true,
                onDismiss = { onOpenModal(null) },
                onConfirm = onDisconnectStore,
            )
        }
        PayHookOverlayModal.ConfirmClearSharedFeed -> {
            SimpleConfirmDialog(
                title = stringResource(R.string.dialog_clear_shared_title),
                message = stringResource(R.string.dialog_clear_shared_message),
                confirmLabel = stringResource(R.string.btn_clear_confirm),
                destructive = true,
                onDismiss = { onOpenModal(null) },
                onConfirm = onClearSharedFeed,
            )
        }
        is PayHookOverlayModal.ConfirmRevokeDevice -> {
            SimpleConfirmDialog(
                title = stringResource(R.string.dialog_remove_device_title),
                message = stringResource(R.string.dialog_remove_device_message, activeModal.device.deviceName),
                confirmLabel = stringResource(R.string.btn_remove_device),
                destructive = true,
                onDismiss = { onOpenModal(null) },
                onConfirm = { onRevokeDevice(activeModal.device) },
            )
        }
        null -> Unit
    }
}

@Composable
private fun SduiTopHeader(
    bundle: SduiBundle,
    bindingCtx: SduiBindingContext,
    hideQrShortcut: Boolean,
    onQrShortcutClick: () -> Unit,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val topBar = bundle.navigation.topBar
    val bg = colors.resolve(topBar.backgroundColor, colors.surface).copy(alpha = 0.96f)
    val title = SduiTemplateResolver.resolve(topBar.title, bundle.strings, bindingCtx)

    Column(modifier = Modifier.fillMaxWidth().background(bg)) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = dims.headerHorizontalPaddingDp.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (topBar.showLogo) {
                SduiIcon(
                    iconRef = topBar.logoIcon,
                    bundleIcons = bundle.icons,
                    contentDescription = stringResource(R.string.cd_app_logo),
                )
                Spacer(modifier = Modifier.width(10.dp))
            }
            Text(
                text = title,
                style = PayHookTheme.typography.byToken(topBar.titleStyle),
                color = colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (topBar.showQrShortcut && !hideQrShortcut) {
                val qrDesc = stringResource(R.string.cd_open_qr)
                val hasCustomBadge = topBar.qrShortcutIcon.badge?.shape?.let { it != "none" } == true
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .then(
                            if (hasCustomBadge) {
                                Modifier
                            } else {
                                Modifier
                                    .background(colors.surfaceVariant)
                                    .border(0.75.dp, colors.outlineVariant, CircleShape)
                            },
                        )
                        .tactileClickable(pressScale = 0.92f) { onQrShortcutClick() },
                    contentAlignment = Alignment.Center,
                ) {
                    SduiIcon(
                        iconRef = topBar.qrShortcutIcon,
                        bundleIcons = bundle.icons,
                        contentDescription = qrDesc,
                        defaultSizeDp = 20f,
                        fallbackTint = colors.onSurface,
                    )
                }
            }
        }
        if (topBar.showDivider) {
            HorizontalDivider(
                thickness = 0.75.dp,
                color = colors.resolve(topBar.dividerColor, colors.outlineVariant),
            )
        }
    }
}

@Composable
private fun SduiBottomNavigationBar(
    bundle: SduiBundle,
    tabs: List<SduiNavTabItem>,
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val navCfg = bundle.navigation.bottomNav
    val bg = colors.resolve(navCfg.backgroundColor, colors.surfaceContainerLowest)
    val activeColor = colors.resolve(navCfg.activeColor, colors.primary)
    val inactiveColor = colors.resolve(navCfg.inactiveColor, colors.onSurfaceVariant)
    val baseIndicatorColor = colors.resolve(navCfg.indicatorColor, colors.primaryContainer)
        .copy(alpha = if (colors.isDark) 0.55f else 0.72f)
    val showPill = navCfg.indicatorStyle != "none"

    val lift = if (tabs.any { it.raised }) 18.dp else 0.dp
    Box(modifier = Modifier.fillMaxWidth()) {
        Surface(
            color = bg,
            modifier = Modifier.matchParentSize().padding(top = lift),
            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
            shadowElevation = 8.dp,
        ) {}
        Column(modifier = Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
            if (navCfg.showDivider) {
                HorizontalDivider(modifier = Modifier.padding(top = lift), thickness = 0.75.dp, color = colors.outlineVariant)
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = dims.contentMaxWidthDp.dp)
                    .heightIn(min = 72.dp)
                    .padding(horizontal = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                tabs.forEach { tab ->
                    val isSelected = tab.id == selectedTabId
                    val pillColor by animateColorAsState(
                        targetValue = if (isSelected && showPill) baseIndicatorColor else Color.Transparent,
                        animationSpec = tween(durationMillis = 180),
                        label = "nav_pill_color",
                    )
                    val pillWidth by animateDpAsState(
                        targetValue = if (isSelected && showPill) 52.dp else 36.dp,
                        animationSpec = spring(stiffness = Spring.StiffnessMedium),
                        label = "nav_pill_width",
                    )
                    val itemColor by animateColorAsState(
                        targetValue = if (isSelected) activeColor else inactiveColor,
                        animationSpec = tween(durationMillis = 160),
                        label = "nav_item_tint",
                    )
                    val showLabel = (navCfg.labelVisibility != "unlabeled") &&
                        ((navCfg.labelVisibility != "selected") || isSelected)

                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .padding(top = if (tab.raised || navCfg.showDivider) 0.dp else lift)
                            .semantics {
                                selected = isSelected
                                role = Role.Tab
                            }
                            .tactileClickable(pressScale = 0.95f) { onSelectTab(tab.id) }
                            .padding(vertical = if (tab.raised) 3.dp else 6.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .width(if (tab.raised) 52.dp else pillWidth)
                                .height(if (tab.raised) 52.dp else 30.dp)
                                .then(if (tab.raised) Modifier.shadow(6.dp, CircleShape) else Modifier)
                                .clip(RoundedCornerShape(999.dp))
                                .background(if (tab.raised) colors.primary else pillColor)
                                .then(if (tab.raised && isSelected) Modifier.border(3.dp, colors.primaryContainer, CircleShape) else Modifier),
                            contentAlignment = Alignment.Center,
                        ) {
                            SduiIcon(
                                iconRef = if (isSelected) tab.selectedIcon else tab.unselectedIcon,
                                bundleIcons = bundle.icons,
                                defaultSizeDp = 20f,
                                fallbackTint = if (tab.raised) colors.onPrimary else itemColor,
                            )
                        }
                        if (showLabel) {
                            Text(
                                text = tab.label,
                                style = if (isSelected) PayHookTheme.typography.labelSmBold else PayHookTheme.typography.labelSm,
                                color = itemColor,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SduiNavigationRail(
    bundle: SduiBundle,
    tabs: List<SduiNavTabItem>,
    selectedTabId: String,
    onSelectTab: (String) -> Unit,
) {
    val colors = PayHookTheme.colors
    val navCfg = bundle.navigation.bottomNav
    val bg = colors.resolve(navCfg.backgroundColor, colors.surfaceContainerLowest)
    val activeColor = colors.resolve(navCfg.activeColor, colors.primary)
    val inactiveColor = colors.resolve(navCfg.inactiveColor, colors.onSurfaceVariant)

    Row(modifier = Modifier.fillMaxHeight()) {
        NavigationRail(containerColor = bg) {
            Spacer(modifier = Modifier.height(12.dp))
            tabs.forEach { tab ->
                val selected = tab.id == selectedTabId
                NavigationRailItem(
                    selected = selected,
                    onClick = { onSelectTab(tab.id) },
                    icon = {
                        SduiIcon(
                            iconRef = if (selected) tab.selectedIcon else tab.unselectedIcon,
                            bundleIcons = bundle.icons,
                            defaultSizeDp = 22f,
                            fallbackTint = if (selected || tab.raised) activeColor else inactiveColor,
                        )
                    },
                    label = {
                        Text(
                            text = tab.label,
                            style = if (selected) PayHookTheme.typography.labelSmBold else PayHookTheme.typography.labelSm,
                            maxLines = 1,
                        )
                    },
                    colors = NavigationRailItemDefaults.colors(
                        selectedIconColor = activeColor,
                        selectedTextColor = activeColor,
                        unselectedIconColor = inactiveColor,
                        unselectedTextColor = inactiveColor,
                        indicatorColor = colors.primaryContainer,
                    ),
                )
            }
        }
        HorizontalDivider(modifier = Modifier.fillMaxHeight().width(1.dp), color = colors.outlineVariant)
    }
}
