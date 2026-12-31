package com.codily.payhook

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.core.designsystem.theme.PayHookSduiTheme
import com.codily.payhook.core.security.PermissionHelper
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.core.sharing.QrShareManager
import com.codily.payhook.core.sharing.TransactionLogExporter
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.AppUpdateInfo
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.pairing.PairingTokenCodec
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.sdui.SduiRepository
import com.codily.payhook.domain.update.AppUpdateRepository
import com.codily.payhook.features.activity.ActivityViewModel
import com.codily.payhook.features.devices.DevicesViewModel
import com.codily.payhook.features.home.HomeViewModel
import com.codily.payhook.features.qr.QrViewModel
import com.codily.payhook.features.settings.SettingsViewModel
import com.codily.payhook.features.shell.BiometricLockHelper
import com.codily.payhook.features.shell.PayHookAppShell
import com.codily.payhook.features.shell.PayHookOverlayModal
import com.codily.payhook.features.transactiondetail.TransactionDetailViewModel
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : FragmentActivity() {

    enum class BackAction {
        COLLAPSE_SEARCH,
        GO_HOME,
        EXIT_APP,
    }

    companion object {
        const val LOCK_GRACE_PERIOD_MS = 60_000L
        const val EXTRA_OPEN_TAB = "extra_open_tab"
        const val TAB_HOME = "nav_home"
        const val TAB_TRANSACTIONS = "nav_transactions"
        const val TAB_COLLECT = "nav_collect"
        const val TAB_DEVICES = "nav_devices"
        const val TAB_SYSTEM = "nav_system"

        fun shouldRelockAfterBackground(
            lockEnabled: Boolean,
            isUnlockedThisSession: Boolean,
            lastBackgroundedElapsedMs: Long,
            nowElapsedMs: Long,
        ): Boolean {
            return lockEnabled &&
                (!isUnlockedThisSession ||
                    ((lastBackgroundedElapsedMs > 0L) &&
                        ((nowElapsedMs - lastBackgroundedElapsedMs) >= LOCK_GRACE_PERIOD_MS)))
        }

        fun resolveBackAction(
            isLocked: Boolean,
            currentTabId: String,
            isActivitySearchOpen: Boolean,
        ): BackAction {
            if (isLocked) return BackAction.EXIT_APP
            if ((currentTabId == TAB_TRANSACTIONS) && isActivitySearchOpen) {
                return BackAction.COLLAPSE_SEARCH
            }
            if (currentTabId != TAB_HOME) {
                return BackAction.GO_HOME
            }
            return BackAction.EXIT_APP
        }
    }

    @Inject
    lateinit var paymentAlerts: com.codily.payhook.data.capture.PaymentAlertNotifier

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var ecosystemCoordinator: EcosystemCoordinator

    @Inject
    lateinit var appUpdateRepository: AppUpdateRepository

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var sduiRepository: SduiRepository

    @Inject
    @IoDispatcher
    lateinit var ioDispatcher: CoroutineDispatcher

    private val homeViewModel: HomeViewModel by viewModels()
    private val activityViewModel: ActivityViewModel by viewModels()
    private val devicesViewModel: DevicesViewModel by viewModels()
    private val qrViewModel: QrViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()
    private val transactionDetailViewModel: TransactionDetailViewModel by viewModels()

    private lateinit var lockHelper: BiometricLockHelper

    private var selectedTabId by mutableStateOf(TAB_HOME)
    private var activeModal by mutableStateOf<PayHookOverlayModal?>(null)
    private var permissionsSnapshot by mutableStateOf(SystemPermissionsSnapshot())
    private var updateDownloadPct by mutableStateOf<Int?>(null)
    private var updateErrorMessage by mutableStateOf<String?>(null)

    private var availableUpdate: AppUpdateInfo? = null
    private var pendingInstallAfterUnknownSources = false
    private var prefsLoaded = false
    private var lastKeepAliveActive: Boolean? = null

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)) {
                Toast.makeText(
                    this,
                    "Notification permission helps keep the background capture service visible",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

    private val qrImagePickerLauncher =
        registerForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri == null) return@registerForActivityResult
            qrViewModel.importQrFromUri(uri.toString()) { result ->
                result.onSuccess {
                    if (activeModal is PayHookOverlayModal.MerchantProfile) {
                        activeModal = null
                    }
                    Toast.makeText(this, R.string.collect_qr_uploaded_toast, Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(
                        this,
                        err.message ?: "Unable to read UPI QR from image",
                        Toast.LENGTH_LONG,
                    ).show()
                }
            }
        }

    private val smsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val receiveGranted = results[Manifest.permission.RECEIVE_SMS] == true
            val readGranted = results[Manifest.permission.READ_SMS] == true
            refreshPermissionsSnapshot()
            if (receiveGranted && readGranted) {
                ecosystemCoordinator.refreshIdentityAndPermissions()
                if (PermissionHelper.shouldRunKeepAliveService(this, preferencesRepository) &&
                    (lastKeepAliveActive != true)
                ) {
                    lastKeepAliveActive = true
                    PermissionHelper.startKeepAliveServiceSafely(this)
                }
                Toast.makeText(this, "SMS UTR merge enabled", Toast.LENGTH_SHORT).show()
            } else {
                val shouldShowRationale =
                    shouldShowRequestPermissionRationale(Manifest.permission.RECEIVE_SMS) ||
                        shouldShowRequestPermissionRationale(Manifest.permission.READ_SMS)
                if (!shouldShowRationale) {
                    Toast.makeText(
                        this,
                        "Enable SMS permission in App Settings to extract UTRs from bank SMS",
                        Toast.LENGTH_LONG,
                    ).show()
                    try {
                        lockHelper.suppressNextBackgroundLock = true
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", packageName, null)
                            },
                        )
                    } catch (_: ActivityNotFoundException) {
                    }
                } else {
                    Toast.makeText(
                        this,
                        "SMS permission is needed to merge UTR from payment SMS",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
                ecosystemCoordinator.refreshIdentityAndPermissions()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        super.onCreate(savedInstanceState)
        authRepository.refreshSession()
        if (!preferencesRepository.isOnboardingComplete() || authRepository.getActiveEcosystemOwnerUid() == null) {
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        lifecycleScope.launch {
            authRepository.currentUserUidFlow.collect { uid ->
                if (uid == null && !isFinishing) {
                    stopService(Intent(this@MainActivity, KeepAliveService::class.java))
                    startActivity(Intent(this@MainActivity, OnboardingActivity::class.java).apply {
                        flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
                    })
                    finish()
                }
            }
        }

        lockHelper = BiometricLockHelper(
            activity = this,
            preferencesRepository = preferencesRepository,
            onLockDisabledFallback = {
                settingsViewModel.setBiometricLockEnabled(enabled = false)
            },
        )

        handleOpenTabIntent(intent)
        requestPostNotificationPermissionIfNeeded()
        refreshPermissionsSnapshot()
        lifecycleScope.launch { appUpdateRepository.cleanupOldApks() }
        ecosystemCoordinator.startIfNeeded()
        sduiRepository.startObserving()

        lifecycleScope.launch {
            settingsViewModel.uiState.collect { settingsState ->
                if (settingsState.isLocalLoaded && !prefsLoaded) {
                    prefsLoaded = true
                    lockHelper.enforceIfEnabled(prefsLoaded = true)
                }
                val shouldRunKeepAlive = settingsState.isViewer ||
                    (settingsState.canListen && settingsState.notifGranted && settingsState.isListenerEnabled)
                if (lastKeepAliveActive != shouldRunKeepAlive) {
                    lastKeepAliveActive = shouldRunKeepAlive
                    if (shouldRunKeepAlive) {
                        PermissionHelper.startKeepAliveServiceSafely(this@MainActivity)
                    } else {
                        try {
                            stopService(Intent(this@MainActivity, KeepAliveService::class.java))
                        } catch (_: Exception) {
                        }
                    }
                }
            }
        }

        setContent {
            val sduiBundle by sduiRepository.activeBundle.collectAsStateWithLifecycle()
            val homeState by homeViewModel.uiState.collectAsStateWithLifecycle()
            val activityState by activityViewModel.uiState.collectAsStateWithLifecycle()
            val activitySearchQuery by activityViewModel.searchQuery.collectAsStateWithLifecycle()
            val qrState by qrViewModel.uiState.collectAsStateWithLifecycle()
            val devicesState by devicesViewModel.uiState.collectAsStateWithLifecycle()
            val settingsState by settingsViewModel.uiState.collectAsStateWithLifecycle()

            val darkActive = ThemeHelper.isDarkModeActive(settingsState.themeMode, isSystemInDarkTheme())
            LaunchedEffect(darkActive) {
                enableEdgeToEdge(
                    statusBarStyle = if (darkActive) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (darkActive) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                )
            }

            LaunchedEffect(homeState.availableUpdate) {
                availableUpdate = homeState.availableUpdate
            }

            LaunchedEffect(Unit) {
                launch {
                    devicesViewModel.revocationEvents.collect {
                        Toast.makeText(
                            this@MainActivity,
                            "This device was removed by the Admin",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
                launch {
                    devicesViewModel.syncMessages.collect { (msg, isLong) ->
                        Toast.makeText(
                            this@MainActivity,
                            msg,
                            if (isLong) Toast.LENGTH_LONG else Toast.LENGTH_SHORT,
                        ).show()
                    }
                }
            }

            PayHookSduiTheme(
                themeConfig = sduiBundle.theme,
                themeMode = settingsState.themeMode,
            ) {
                PayHookAppShell(
                    paymentArrivals = paymentAlerts.paymentArrivals,
                    bundle = sduiBundle,
                    selectedTabId = selectedTabId,
                    onSelectTab = { selectedTabId = it },
                    homeState = homeState,
                    activityState = activityState,
                    activitySearchQuery = activitySearchQuery,
                    qrState = qrState,
                    devicesState = devicesState,
                    settingsState = settingsState,
                    permissions = permissionsSnapshot,
                    installedVersionCode = appUpdateRepository.getInstalledVersionCode(),
                    updateDownloadPct = updateDownloadPct,
                    updateErrorMessage = updateErrorMessage,
                    isLocked = lockHelper.isLocked,
                    biometricModality = lockHelper.activeModality,
                    hasFaceHardware = lockHelper.hasFaceSensor,
                    activeModal = activeModal,
                    onOpenModal = { modal ->
                        if (modal is PayHookOverlayModal.TransactionDetail) {
                            transactionDetailViewModel.loadDetails(modal.tx)
                        }
                        activeModal = modal
                    },
                    onUnlockClick = { mode -> lockHelper.promptUnlock(mode, forceRestart = true) },
                    onJumpToMissingSetup = ::jumpToMissingSetup,
                    onStartOrInstallUpdate = ::startOrInstallUpdate,
                    onSearchQueryChanged = { query -> activityViewModel.setSearchQuery(query) },
                    onApplyActivityFilters = { range, dev -> activityViewModel.applyFilters(range, dev) },
                    onLoadMoreTransactions = { activityViewModel.loadMoreTransactions() },
                    onTogglePreference = ::handlePreferenceToggle,
                    onSetThemeMode = { mode -> settingsViewModel.setThemeMode(mode) },
                    onOpenOnboarding = {
                        startActivity(
                            Intent(this@MainActivity, OnboardingActivity::class.java).apply {
                                putExtra(OnboardingActivity.EXTRA_FROM_SETTINGS, true)
                            },
                        )
                    },
                    onOpenUrl = { url ->
                        try {
                            lockHelper.suppressNextBackgroundLock = true
                            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
                        } catch (_: ActivityNotFoundException) {
                        }
                    },
                    onExportTransactions = ::runTransactionExport,
                    onClearLocalLogs = {
                        settingsViewModel.clearLocalLogs {
                            Toast.makeText(this@MainActivity, "Cleared", Toast.LENGTH_SHORT).show()
                        }
                    },
                    canDeleteTransaction = activityViewModel::canDeleteTransaction,
                    onConfirmDeleteTransaction = { tx ->
                        val matchingRemoteKeys = activityViewModel.findMatchingRemoteKeys(tx)
                        transactionDetailViewModel.delete(
                            tx = tx,
                            matchingRemoteKeys = matchingRemoteKeys,
                            isOwner = activityState.isOwner,
                            onRemoteError = { e ->
                                Toast.makeText(
                                    this@MainActivity,
                                    "Remote delete failed: ${SecurityRedactor.sanitizeThrowableMessage(e)}",
                                    Toast.LENGTH_SHORT,
                                ).show()
                            },
                        )
                        Toast.makeText(this@MainActivity, R.string.tx_deleted_toast, Toast.LENGTH_SHORT).show()
                    },
                    onScanMerchantQr = ::startUpiQrScan,
                    onUploadMerchantQr = {
                        lockHelper.suppressNextBackgroundLock = true
                        qrImagePickerLauncher.launch(
                            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly),
                        )
                    },
                    onSaveMerchantProfile = { upiId, payeeName, defaultNote, cb ->
                        qrViewModel.saveMerchantProfile(upiId, payeeName, defaultNote, cb)
                    },
                    onApplySetAmount = { raw -> qrViewModel.onAmountInputChanged(raw) },
                    onResetAmount = { qrViewModel.resetAmount() },
                    onShareQr = {
                        val bmp = qrState.qrBitmap
                        if (bmp != null) {
                            lockHelper.suppressNextBackgroundLock = true
                            val shareIntent = QrShareManager.buildShareIntent(
                                context = this@MainActivity,
                                qrBitmap = bmp,
                                payeeName = qrState.payeeName,
                                upiId = qrState.upiId,
                                formattedAmount = qrState.formattedAmount,
                                note = qrState.noteInput.takeIf { it.isNotBlank() },
                            )
                            startActivity(shareIntent)
                        }
                    },
                    onCreatePairingInvite = { name, role, cb -> devicesViewModel.createPairingToken(name, role, cb) },
                    onGeneratePairingQrBitmap = { payload, cb -> devicesViewModel.generatePairingQrBitmap(payload, cb) },
                    onClaimPairingToken = { code, customName, cb ->
                        devicesViewModel.claimPairingToken(code, customName) { res ->
                            if (res.isSuccess) devicesViewModel.resetAlertBaseline()
                            cb(res)
                        }
                    },
                    onScanPairingQr = ::startQrPairingScan,
                    onSignInOwner = { email, pwd, createAccount, cb ->
                        devicesViewModel.signInOwner(email, pwd, createAccount) { res ->
                            if (res.isSuccess) devicesViewModel.resetAlertBaseline()
                            cb(res)
                        }
                    },
                    onSignOutOwner = {
                        devicesViewModel.signOutOwner {
                            Toast.makeText(this@MainActivity, "Signed out", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onDisconnectStore = {
                        devicesViewModel.disconnectPairedStore {
                            Toast.makeText(this@MainActivity, "Disconnected from store", Toast.LENGTH_SHORT).show()
                        }
                    },
                    onRenameDevice = { deviceId, newName ->
                        devicesViewModel.renameDevice(deviceId, newName) { res ->
                            Toast.makeText(
                                this@MainActivity,
                                if (res.isSuccess) "Device renamed" else (res.exceptionOrNull()?.message ?: "Failed to rename device"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onUpdateDeviceRole = { device, newRole ->
                        if (newRole != device.role) {
                            devicesViewModel.updateDeviceRole(device, newRole) { res ->
                                Toast.makeText(
                                    this@MainActivity,
                                    if (res.isSuccess) "Updated ${device.deviceName} access" else (res.exceptionOrNull()?.message ?: "Failed to update role"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                    onRevokeDevice = { device ->
                        devicesViewModel.revokeDevice(device) { res ->
                            Toast.makeText(
                                this@MainActivity,
                                if (res.isSuccess) "Device removed" else (res.exceptionOrNull()?.message ?: "Failed to remove device"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onTogglePublishEnabled = { enabled -> devicesViewModel.setSharedFeedPublishEnabled(enabled) },
                    onClearSharedFeed = {
                        devicesViewModel.clearSharedFeed { res ->
                            Toast.makeText(
                                this@MainActivity,
                                if (res.isSuccess) "Shared feed cleared" else (res.exceptionOrNull()?.message ?: "Failed to clear shared feed"),
                                Toast.LENGTH_SHORT,
                            ).show()
                        }
                    },
                    onSyncAllLocal = { devicesViewModel.syncAllLocalToSharedFeed() },
                    onPermissionAction = ::handlePermissionTarget,
                    onCopyText = { text, toast ->
                        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                        clipboard.setPrimaryClip(ClipData.newPlainText("PayHook", text))
                        Toast.makeText(this@MainActivity, toast, Toast.LENGTH_SHORT).show()
                    },
                    onSharePairingCode = { code ->
                        lockHelper.suppressNextBackgroundLock = true
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = "text/plain"
                            putExtra(
                                Intent.EXTRA_TEXT,
                                "Join my PayHook store using invite code: $code",
                            )
                        }
                        startActivity(Intent.createChooser(shareIntent, "Share PayHook Invite"))
                    },
                    onShowToast = { msg -> Toast.makeText(this@MainActivity, msg, Toast.LENGTH_SHORT).show() },
                    onRequestExitApp = { finish() },
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenTabIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing || !::lockHelper.isInitialized) return
        lockHelper.enforceIfEnabled(prefsLoaded)
        lockHelper.suppressNextBackgroundLock = false
        refreshPermissionsSnapshot()
        if (pendingInstallAfterUnknownSources && appUpdateRepository.canRequestPackageInstalls()) {
            pendingInstallAfterUnknownSources = false
            availableUpdate?.let { startOrInstallUpdate(it) }
        }
        ecosystemCoordinator.refreshAll()
        lifecycleScope.launch { sduiRepository.refreshFromRest() }
    }

    override fun onStop() {
        super.onStop()
        if (::lockHelper.isInitialized) {
            lockHelper.onActivityStop(isChangingConfigurations)
        }
    }

    private fun refreshPermissionsSnapshot() {
        permissionsSnapshot = SystemPermissionsSnapshot(
            notifGranted = PermissionHelper.isNotificationAccessGranted(this),
            smsGranted = PermissionHelper.hasSmsPermissions(this),
            batteryIgnored = PermissionHelper.isBatteryOptimizationIgnored(this),
            isOnline = true,
        )
    }

    private fun handleOpenTabIntent(intent: Intent?) {
        val strTab = intent?.getStringExtra(EXTRA_OPEN_TAB)?.takeIf { it.isNotBlank() }
        if (strTab != null && strTab in setOf(TAB_HOME, TAB_TRANSACTIONS, TAB_COLLECT, TAB_DEVICES, TAB_SYSTEM)) {
            selectedTabId = strTab
        }
    }

    private fun requestPostNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun jumpToMissingSetup() {
        if (!PermissionHelper.isNotificationAccessGranted(this)) {
            lockHelper.suppressNextBackgroundLock = true
            PermissionHelper.openNotificationListenerSettings(this)
        } else {
            activeModal = PayHookOverlayModal.CapturePermissions
        }
    }

    private fun handlePermissionTarget(target: String) {
        when (target) {
            "notification_listener" -> {
                lockHelper.suppressNextBackgroundLock = true
                PermissionHelper.openNotificationListenerSettings(this)
            }
            "sms_permission" -> requestSmsPermissionsSafely()
            "battery_optimization" -> {
                lockHelper.suppressNextBackgroundLock = true
                PermissionHelper.openBatteryOptimizationSettings(this)
            }
        }
    }

    private fun handlePreferenceToggle(prefKey: String) {
        when (prefKey) {
            "listener_enabled" -> {
                if (!PermissionHelper.isNotificationAccessGranted(this)) {
                    lockHelper.suppressNextBackgroundLock = true
                    PermissionHelper.openNotificationListenerSettings(this)
                } else {
                    val nextEnabled = preferencesRepository.isListenerPaused()
                    settingsViewModel.setListenerPaused(paused = !nextEnabled)
                    Toast.makeText(
                        this,
                        if (nextEnabled) "Listener resumed" else "Listener paused",
                        Toast.LENGTH_SHORT,
                    ).show()
                }
            }
            "bank_sms_enabled" -> settingsViewModel.setBankSmsEnabled(!preferencesRepository.isBankSmsEnabled())
            "sms_anti_spoof" -> settingsViewModel.setSmsAntiSpoofEnabled(!preferencesRepository.isSmsAntiSpoofEnabled())
            "payment_alerts" -> settingsViewModel.setPaymentAlertsEnabled(!preferencesRepository.isPaymentAlertsEnabled())
            "soundbox_enabled" -> settingsViewModel.setSoundboxEnabled(!preferencesRepository.isSoundboxEnabled())
            "biometric_lock" -> {
                val next = !preferencesRepository.isBiometricLockEnabled()
                if (next && !lockHelper.canDeviceAuthenticate()) {
                    Toast.makeText(this, "Set up a device screen lock (PIN/Biometric) first", Toast.LENGTH_LONG).show()
                } else {
                    settingsViewModel.setBiometricLockEnabled(next)
                    lockHelper.onLockPreferenceToggled(next)
                }
            }
        }
    }

    private fun runTransactionExport(asCsv: Boolean?) {
        val prepared = activeModal as? PayHookOverlayModal.ExportFormat
        val owner = ecosystemCoordinator.snapshot.value.ownerUid
        lifecycleScope.launch {
            try {
                check(prepared == null || prepared.ownerUid == owner) { "Store changed" }
                val recordsToExport = prepared?.records ?: withContext(ioDispatcher) {
                    activityViewModel.buildExportRecords()
                }
                check(ecosystemCoordinator.snapshot.value.ownerUid == owner) { "Store changed" }
                if (recordsToExport.isEmpty()) {
                    Toast.makeText(this@MainActivity, "No transactions to export", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (asCsv == null) {
                    activeModal = PayHookOverlayModal.ExportFormat(recordsToExport, owner)
                    return@launch
                }
                val uri = withContext(ioDispatcher) {
                    TransactionLogExporter.writeExportFile(this@MainActivity, recordsToExport, asCsv)
                }
                check(ecosystemCoordinator.snapshot.value.ownerUid == owner) { "Store changed" }
                val shareIntent = Intent(Intent.ACTION_SEND).apply {
                    type = if (asCsv) "text/csv" else "application/json"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_SUBJECT, "PayHook Transactions Export")
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }
                lockHelper.suppressNextBackgroundLock = true
                startActivity(Intent.createChooser(shareIntent, "Export PayHook Logs"))
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Export failed: ${e.javaClass.simpleName}",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }
    }

    private fun startQrPairingScan(onCodeFound: (String) -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        lockHelper.suppressNextBackgroundLock = true
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val rawValue = barcode.rawValue
                val payload = PairingTokenCodec.parsePairingPayload(rawValue)
                if ((payload == null) || rawValue.isNullOrBlank()) {
                    Toast.makeText(
                        this,
                        "QR does not contain a valid PayHook pairing code",
                        Toast.LENGTH_LONG,
                    ).show()
                } else {
                    onCodeFound(rawValue)
                }
            }
            .addOnFailureListener {
                Toast.makeText(this, "Unable to scan QR code", Toast.LENGTH_SHORT).show()
            }
    }

    private fun startUpiQrScan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        lockHelper.suppressNextBackgroundLock = true
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val rawValue = barcode.rawValue
                if (rawValue.isNullOrBlank()) {
                    Toast.makeText(this, "Scanned QR is empty", Toast.LENGTH_SHORT).show()
                    return@addOnSuccessListener
                }
                qrViewModel.importScannedQrPayload(rawValue) { result ->
                    result.onSuccess {
                        if (activeModal is PayHookOverlayModal.MerchantProfile) {
                            activeModal = null
                        }
                        Toast.makeText(this, R.string.collect_qr_uploaded_toast, Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(
                            this,
                            err.message ?: "Scanned QR is not a valid UPI QR",
                            Toast.LENGTH_LONG,
                        ).show()
                    }
                }
            }
            .addOnFailureListener {
                Toast.makeText(this, "Unable to scan UPI QR code", Toast.LENGTH_SHORT).show()
            }
    }

    private fun requestSmsPermissionsSafely() {
        val perms = arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        if (PermissionHelper.hasSmsPermissions(this)) {
            refreshPermissionsSnapshot()
            ecosystemCoordinator.refreshIdentityAndPermissions()
            return
        }
        lockHelper.suppressNextBackgroundLock = true
        smsPermissionLauncher.launch(perms)
    }

    private fun startOrInstallUpdate(info: AppUpdateInfo) {
        if (!appUpdateRepository.canRequestPackageInstalls()) {
            pendingInstallAfterUnknownSources = true
            lockHelper.suppressNextBackgroundLock = true
            Toast.makeText(this, R.string.update_allow_install_toast, Toast.LENGTH_LONG).show()
            try {
                startActivity(PermissionHelper.createManageUnknownSourcesIntent(this))
            } catch (_: ActivityNotFoundException) {
                pendingInstallAfterUnknownSources = false
            }
            return
        }

        lifecycleScope.launch {
            val cachedApk = appUpdateRepository.getVerifiedCachedApk(info)
            if (cachedApk != null) {
                launchApkInstaller(cachedApk)
                return@launch
            }

            updateErrorMessage = null
            updateDownloadPct = 0
            val downloadResult = appUpdateRepository.downloadAndVerifyApk(
                info = info,
                onProgress = { pct ->
                    if (!isDestroyed && !isFinishing) {
                        runOnUiThread { updateDownloadPct = pct }
                    }
                },
            )
            if (isDestroyed || isFinishing) return@launch
            val downloadedFile = downloadResult.getOrNull()
            if (downloadedFile != null) {
                updateDownloadPct = null
                launchApkInstaller(downloadedFile)
            } else {
                updateDownloadPct = null
                val err = downloadResult.exceptionOrNull()
                updateErrorMessage = err?.message ?: getString(R.string.update_failed_retry)
                Toast.makeText(this@MainActivity, updateErrorMessage, Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun launchApkInstaller(apkFile: File) {
        lockHelper.suppressNextBackgroundLock = true
        try {
            startActivity(PermissionHelper.createApkInstallIntent(this, apkFile))
        } catch (e: Exception) {
            Toast.makeText(
                this,
                e.message ?: "Unable to launch package installer",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
}
