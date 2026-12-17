package com.codily.payhook

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.View
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.databinding.ActivityMainBinding
import com.codily.payhook.databinding.IncludeSettingsPermissionsBinding
import com.codily.payhook.features.activity.ActivityViewModel
import com.codily.payhook.features.devices.DevicesViewModel
import com.codily.payhook.features.home.HomeViewModel
import com.codily.payhook.features.qr.QrScreenController
import com.codily.payhook.features.qr.QrViewModel
import com.codily.payhook.features.settings.SettingsViewModel
import com.codily.payhook.features.transactiondetail.TransactionDetailViewModel
import com.codily.payhook.ui.ConnectedDevicesController
import com.codily.payhook.ui.HomeTabController
import com.codily.payhook.ui.SettingsTabController
import com.codily.payhook.ui.TransactionsTabController
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : AppCompatActivity() {

    enum class BackAction {
        COLLAPSE_SEARCH,
        GO_HOME,
        EXIT_APP,
    }

    companion object {
        const val LOCK_GRACE_PERIOD_MS = 60_000L
        const val EXTRA_OPEN_TAB = "extra_open_tab"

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
            currentTabId: Int,
            isActivitySearchOpen: Boolean,
        ): BackAction {
            if (isLocked) return BackAction.EXIT_APP
            if (currentTabId == R.id.nav_transactions && isActivitySearchOpen) {
                return BackAction.COLLAPSE_SEARCH
            }
            if (currentTabId != R.id.nav_home) {
                return BackAction.GO_HOME
            }
            return BackAction.EXIT_APP
        }
    }

    @Inject
    lateinit var ecosystemCoordinator: SharedEcosystemCoordinator

    private val homeViewModel: HomeViewModel by viewModels()
    private val activityViewModel: ActivityViewModel by viewModels()
    private val devicesViewModel: DevicesViewModel by viewModels()
    private val qrViewModel: QrViewModel by viewModels()
    private val settingsViewModel: SettingsViewModel by viewModels()
    private val transactionDetailViewModel: TransactionDetailViewModel by viewModels()

    private lateinit var binding: ActivityMainBinding
    private lateinit var lockController: BiometricLockController
    private lateinit var homeController: HomeTabController
    private lateinit var transactionsController: TransactionsTabController
    private lateinit var qrController: QrScreenController
    private lateinit var settingsController: SettingsTabController
    private lateinit var devicesController: ConnectedDevicesController

    private var availableUpdate: AppUpdateInfo? = null
    private var pendingInstallAfterUnknownSources = false
    private var prefsLoaded = false
    private var prefsBoundToSettings = false
    private var currentTabId: Int = R.id.nav_home
    private var activePermissionsDialog: AlertDialog? = null
    private var activePermissionsBinding: IncludeSettingsPermissionsBinding? = null
    private var connectivityManager: ConnectivityManager? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    private val backCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            val isLocked = binding.lockOverlay.lockOverlay.isVisible
            val searchOpen = ::transactionsController.isInitialized && transactionsController.isSearchOpen()
            when (resolveBackAction(isLocked, currentTabId, searchOpen)) {
                BackAction.COLLAPSE_SEARCH -> {
                    if (::transactionsController.isInitialized) {
                        transactionsController.collapseSearchIfOpen()
                    }
                    syncBackCallbackState()
                }
                BackAction.GO_HOME -> {
                    binding.bottomNav.selectedItemId = R.id.nav_home
                }
                BackAction.EXIT_APP -> {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
    }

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
            qrViewModel.importQrFromUri(this, uri) { result ->
                result.onSuccess {
                    if (::qrController.isInitialized) {
                        qrController.dismissMerchantProfileDialogIfShowing()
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
            if (receiveGranted && readGranted) {
                ecosystemCoordinator.refreshIdentityAndPermissions()
                if (PermissionHelper.isNotificationAccessGranted(this)) {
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
                        lockController.suppressNextBackgroundLock = true
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", packageName, null)
                            }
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
        if (!SecurePrefs.isOnboardingComplete(this)) {
            super.onCreate(savedInstanceState)
            startActivity(Intent(this, OnboardingActivity::class.java))
            finish()
            return
        }

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE,
        )
        super.onCreate(savedInstanceState)
        binding = ActivityMainBinding.inflate(layoutInflater)
        setContentView(binding.root)

        initControllers()
        setupShellListeners()
        onBackPressedDispatcher.addCallback(this, backCallback)
        setupWindowInsets()
        handleOpenTabIntent(intent)
        requestPostNotificationPermissionIfNeeded()
        AppUpdateManager.cleanupOldApks(this)
        showInitialLoadingStates()
        registerNetworkMonitor()

        ecosystemCoordinator.startIfNeeded()
        observeViewModels()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleOpenTabIntent(intent)
    }

    override fun onDestroy() {
        unregisterNetworkMonitor()
        activePermissionsDialog?.dismiss()
        activePermissionsDialog = null
        activePermissionsBinding = null
        if (::settingsController.isInitialized) {
            settingsController.destroy()
        }
        if (::transactionsController.isInitialized) {
            transactionsController.destroy()
        }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        lockController.enforceIfEnabled(prefsLoaded)
        lockController.suppressNextBackgroundLock = false
        syncBackCallbackState()
        refreshCapturePermissionsDialogIfShowing()
        if (pendingInstallAfterUnknownSources && AppUpdateManager.canRequestPackageInstalls(this)) {
            pendingInstallAfterUnknownSources = false
            availableUpdate?.let { startOrInstallUpdate(it) }
        }
        availableUpdate?.let { AppUpdateManager.maybeNotifyUpdateAvailable(this, it) }
        ecosystemCoordinator.refreshAll()
    }

    override fun onStop() {
        super.onStop()
        if (::lockController.isInitialized) {
            lockController.onActivityStop(isChangingConfigurations)
        }
    }

    private fun initControllers() {
        lockController = BiometricLockController(
            activity = this,
            binding = binding.lockOverlay,
            onLockStateChanged = { syncBackCallbackState() },
        ) {
            settingsViewModel.setBiometricLockEnabled(false)
            settingsController.setBiometricChecked(checked = false)
        }.apply { bindActions() }

        val jumpToSetup = {
            if (!PermissionHelper.isNotificationAccessGranted(this)) {
                lockController.suppressNextBackgroundLock = true
                PermissionHelper.openNotificationListenerSettings(this)
            } else {
                showCapturePermissionsDialog()
            }
        }

        homeController = HomeTabController(
            context = this,
            binding = binding.tabHome,
            onJumpToMissingSetup = jumpToSetup,
            onNavigateTab = { tabId -> binding.bottomNav.selectedItemId = tabId },
            onOpenConnectedDevices = { binding.bottomNav.selectedItemId = R.id.nav_devices },
            onOpenCollect = { binding.bottomNav.selectedItemId = R.id.nav_collect },
            onExportLogs = { showExportFormatDialog() },
            onTransactionClick = { tx -> showTransactionSheet(tx) },
            onUpdateActionClick = { info -> startOrInstallUpdate(info) },
        ).apply { bind() }

        transactionsController = TransactionsTabController(
            context = this,
            binding = binding.tabTransactions,
            onJumpToMissingSetup = jumpToSetup,
            onDateRangeChanged = { range -> activityViewModel.setDateRangeFilter(range) },
            onSourceAppFilterChanged = { app -> activityViewModel.setSourceAppFilter(app) },
            onSearchQueryChanged = { query -> activityViewModel.setSearchQuery(query) },
            onClearFilters = { activityViewModel.clearFilters() },
            onSearchVisibilityChanged = { syncBackCallbackState() },
            onTransactionClick = { tx -> showTransactionSheet(tx) },
        ).apply { bind() }

        settingsController = SettingsTabController(
            activity = this,
            binding = binding.tabSystem,
            canDeviceAuthenticate = { lockController.canDeviceAuthenticate() },
            onToggleListener = { isChecked -> handleListenerSwitch(isChecked) },
            onToggleBankSms = { enabled -> settingsViewModel.setBankSmsEnabled(enabled) },
            onToggleSmsAntiSpoof = { enabled -> settingsViewModel.setSmsAntiSpoofEnabled(enabled) },
            onTogglePaymentAlerts = { enabled -> settingsViewModel.setPaymentAlertsEnabled(enabled) },
            onToggleSoundbox = { enabled -> settingsViewModel.setSoundboxEnabled(enabled) },
            onBiometricLockToggled = { enabled ->
                settingsViewModel.setBiometricLockEnabled(enabled)
                lockController.onLockPreferenceToggled(enabled)
            },
            onThemeModeSelected = { mode -> settingsViewModel.setThemeMode(mode) },
            onOpenConnectedDevices = { binding.bottomNav.selectedItemId = R.id.nav_devices },
            onOpenCapturePermissions = { showCapturePermissionsDialog() },
            onOpenSetupWizard = {
                startActivity(
                    Intent(this, OnboardingActivity::class.java).apply {
                        putExtra(OnboardingActivity.EXTRA_FROM_SETTINGS, true)
                    }
                )
            },
            onExportLogs = { showExportFormatDialog() },
            onClearLogs = { confirmClearLogs() },
        ).apply { bind() }

        devicesController = ConnectedDevicesController(
            activity = this,
            binding = binding.screenConnectedDevices,
            onBack = { binding.bottomNav.selectedItemId = R.id.nav_home },
            onCreatePairingToken = { name, role, cb -> devicesViewModel.createPairingToken(name, role, cb) },
            onClaimPairingToken = { code, customName, cb -> devicesViewModel.claimPairingToken(code, customName, cb) },
            onSignInOwner = { email, password, createAccount, cb ->
                devicesViewModel.signInOwner(email, password, createAccount, cb)
            },
            onSignOutOwner = { cb -> devicesViewModel.signOutOwner(cb) },
            onDisconnectStore = { cb -> devicesViewModel.disconnectPairedStore(cb) },
            onRenameDevice = { deviceId, newName, cb -> devicesViewModel.renameDevice(deviceId, newName, cb) },
            onUpdateDeviceRole = { device, newRole, cb -> devicesViewModel.updateDeviceRole(device, newRole, cb) },
            onRevokeDevice = { device, cb -> devicesViewModel.revokeDevice(device, cb) },
            onSetPublishEnabled = { enabled -> devicesViewModel.setSharedFeedPublishEnabled(enabled) },
            onClearSharedFeed = { cb -> devicesViewModel.clearSharedFeed(cb) },
            onScanPairingQr = { onCodeFound -> startQrPairingScan(onCodeFound) },
        ).apply { bind() }

        qrController = QrScreenController(
            activity = this,
            binding = binding.tabCollect,
            onShareLaunched = { lockController.suppressNextBackgroundLock = true },
            onScanMerchantQr = { startUpiQrScan() },
            onUploadMerchantQr = {
                lockController.suppressNextBackgroundLock = true
                qrImagePickerLauncher.launch(
                    PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
                )
            },
            onAmountChanged = { raw -> qrViewModel.onAmountInputChanged(raw) },
            onResetAmount = { qrViewModel.resetAmount() },
            onSaveMerchantProfile = { upiId, payeeName, defaultNote, cb ->
                qrViewModel.saveMerchantProfile(upiId, payeeName, defaultNote, cb)
            },
        ).apply { bind() }
    }

    private fun observeViewModels() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch {
                    homeViewModel.uiState.collect { state ->
                        availableUpdate = state.availableUpdate
                        homeController.renderUpdateBanner(
                            state.availableUpdate,
                            AppUpdateManager.getInstalledVersionCode(this@MainActivity),
                        )
                        homeController.setSetupBannerVisible(state.canListen && !state.notifGranted)
                        if (state.isLoading) {
                            homeController.showLoading()
                        } else {
                            homeController.render(state)
                        }
                        if (state.isOnline) {
                            homeController.hideOfflineBanner()
                        } else {
                            homeController.showOfflineBanner(true)
                        }
                    }
                }

                launch {
                    activityViewModel.uiState.collect { state ->
                        transactionsController.syncSetupBanner(
                            canListen = state.canListen,
                            notifGranted = state.notifGranted,
                        )
                        transactionsController.showOfflineBanner(!state.isOnline)
                        if (state.isLoading) {
                            transactionsController.showLoading()
                        } else {
                            transactionsController.render(
                                mergedTransactions = state.mergedTransactions,
                            )
                        }
                    }
                }

                launch {
                    devicesViewModel.uiState.collect { state ->
                        devicesController.render(state)
                    }
                }

                launch {
                    qrViewModel.uiState.collect { state ->
                        qrController.render(state)
                    }
                }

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

                launch {
                    settingsViewModel.uiState.collect { state ->
                        if (state.isLocalLoaded && !prefsBoundToSettings) {
                            prefsBoundToSettings = true
                            settingsController.bindInitialPreferences(
                                smsAntiSpoof = state.smsAntiSpoof,
                                bankSmsEnabled = state.bankSmsEnabled,
                                paymentAlertsEnabled = state.paymentAlertsEnabled,
                                soundboxEnabled = state.soundboxEnabled,
                                biometricLock = state.biometricLock,
                                themeMode = state.themeMode,
                            )
                            prefsLoaded = true
                            lockController.enforceIfEnabled(prefsLoaded)
                        }

                        if (!state.canListen) {
                            try {
                                stopService(Intent(this@MainActivity, KeepAliveService::class.java))
                            } catch (_: Exception) {
                            }
                        } else if (state.notifGranted) {
                            PermissionHelper.startKeepAliveServiceSafely(this@MainActivity)
                        }

                        settingsController.syncAlertPreferences(
                            smsAntiSpoof = state.smsAntiSpoof,
                            bankSmsEnabled = state.bankSmsEnabled,
                            paymentAlertsEnabled = state.paymentAlertsEnabled,
                            soundboxEnabled = state.soundboxEnabled,
                            biometricLock = state.biometricLock,
                        )
                        settingsController.syncThemeSelection(state.themeMode)
                        settingsController.syncListenerSwitch(state.isListenerEnabled)
                        settingsController.updateRoleUi(canListen = state.canListen)
                        settingsController.updateDevicesSubtitle(
                            isOwner = state.isOwner,
                            isPairedUser = state.isPairedUser,
                            totalActive = state.deviceCount,
                        )
                    }
                }
            }
        }
    }

    private fun setupShellListeners() {
        binding.bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }

        binding.btnTopCollectQr.setOnClickListener {
            binding.bottomNav.selectedItemId = R.id.nav_collect
        }
    }

    private fun syncBackCallbackState() {
        val isLocked = binding.lockOverlay.lockOverlay.isVisible
        val searchOpen = ::transactionsController.isInitialized && transactionsController.isSearchOpen()
        backCallback.isEnabled = resolveBackAction(isLocked, currentTabId, searchOpen) != BackAction.EXIT_APP
    }

    private fun handleOpenTabIntent(intent: Intent?) {
        val tabId = intent?.getIntExtra(EXTRA_OPEN_TAB, 0) ?: 0
        if (tabId in setOf(R.id.nav_home, R.id.nav_transactions, R.id.nav_collect, R.id.nav_devices, R.id.nav_system)) {
            binding.bottomNav.selectedItemId = tabId
        }
    }

    private fun setupWindowInsets() {
        val headerPadLeft = binding.topHeader.paddingLeft
        val headerPadTop = binding.topHeader.paddingTop
        val headerPadRight = binding.topHeader.paddingRight
        val headerPadBottom = binding.topHeader.paddingBottom

        val navPadLeft = binding.bottomNavContainer.paddingLeft
        val navPadTop = binding.bottomNavContainer.paddingTop
        val navPadRight = binding.bottomNavContainer.paddingRight
        val navPadBottom = binding.bottomNavContainer.paddingBottom

        val lockRoot = binding.lockOverlay.lockOverlay
        val lockPadLeft = lockRoot.paddingLeft
        val lockPadTop = lockRoot.paddingTop
        val lockPadRight = lockRoot.paddingRight
        val lockPadBottom = lockRoot.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.rootLayout) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val leftInset = maxOf(sysBars.left, cutout.left)
            val rightInset = maxOf(sysBars.right, cutout.right)
            val topInset = maxOf(sysBars.top, cutout.top)
            val bottomInset = maxOf(sysBars.bottom, cutout.bottom)
            val imeVisible = ime.bottom > sysBars.bottom

            binding.topHeader.setPadding(
                headerPadLeft + leftInset,
                headerPadTop + topInset,
                headerPadRight + rightInset,
                headerPadBottom,
            )

            binding.bottomNavContainer.setPadding(
                navPadLeft + leftInset,
                navPadTop,
                navPadRight + rightInset,
                navPadBottom + bottomInset,
            )

            val navVisibility = if (imeVisible) View.GONE else View.VISIBLE
            if (binding.bottomNavContainer.visibility != navVisibility) {
                binding.bottomNavContainer.visibility = navVisibility
                binding.bottomNavDivider.visibility = navVisibility
            }

            binding.tabContainer.setPadding(
                leftInset,
                0,
                rightInset,
                if (imeVisible) ime.bottom else 0,
            )

            lockRoot.setPadding(
                lockPadLeft + leftInset,
                lockPadTop + topInset,
                lockPadRight + rightInset,
                lockPadBottom + maxOf(bottomInset, ime.bottom),
            )

            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(binding.rootLayout)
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

    private fun showTab(itemId: Int) {
        currentTabId = itemId
        binding.btnTopCollectQr.visibility = if (itemId == R.id.nav_collect) View.GONE else View.VISIBLE
        val targetView = when (itemId) {
            R.id.nav_transactions -> binding.tabTransactions.root
            R.id.nav_collect -> binding.tabCollect.root
            R.id.nav_devices -> binding.screenConnectedDevices.root
            R.id.nav_system -> binding.tabSystem.root
            else -> binding.tabHome.root
        }
        val allTabs = listOf(
            binding.tabHome.root,
            binding.tabTransactions.root,
            binding.tabCollect.root,
            binding.screenConnectedDevices.root,
            binding.tabSystem.root,
        )
        for (tab in allTabs) {
            if (tab === targetView) {
                if (tab.visibility != View.VISIBLE) {
                    tab.alpha = 0f
                    tab.visibility = View.VISIBLE
                    tab.animate().alpha(1f).setDuration(140L).start()
                }
            } else {
                tab.animate().cancel()
                tab.visibility = View.GONE
            }
        }
        syncBackCallbackState()
    }

    private fun handleListenerSwitch(isChecked: Boolean) {
        if (!PermissionHelper.isNotificationAccessGranted(this)) {
            lockController.suppressNextBackgroundLock = true
            PermissionHelper.openNotificationListenerSettings(this)
        } else {
            settingsViewModel.setListenerPaused(paused = !isChecked)
            Toast.makeText(
                this,
                if (isChecked) "Listener resumed" else "Listener paused",
                Toast.LENGTH_SHORT,
            ).show()
        }
    }

    private fun showCapturePermissionsDialog() {
        val existing = activePermissionsDialog
        if (existing != null && existing.isShowing) {
            refreshCapturePermissionsDialogIfShowing()
            return
        }
        val permBinding = IncludeSettingsPermissionsBinding.inflate(layoutInflater)
        permBinding.root.visibility = View.VISIBLE
        permBinding.tvPermissionsCardTitle.visibility = View.GONE
        permBinding.cardSystemReadiness.strokeWidth = 0
        permBinding.cardSystemReadiness.setCardBackgroundColor(Color.TRANSPARENT)
        (permBinding.cardSystemReadiness.layoutParams as? android.view.ViewGroup.MarginLayoutParams)?.bottomMargin = 0

        permBinding.rowNotifPermission.setOnClickListener {
            lockController.suppressNextBackgroundLock = true
            PermissionHelper.openNotificationListenerSettings(this)
        }
        permBinding.rowSmsPermission.setOnClickListener {
            requestSmsPermissionsSafely()
        }
        permBinding.rowBatteryPermission.setOnClickListener {
            lockController.suppressNextBackgroundLock = true
            PermissionHelper.openBatteryOptimizationSettings(this)
        }

        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(R.string.settings_permissions_dialog_title)
            .setView(permBinding.root)
            .setPositiveButton(R.string.btn_close, null)
            .create()

        dialog.setOnDismissListener {
            if (activePermissionsDialog === dialog) {
                activePermissionsDialog = null
                activePermissionsBinding = null
            }
        }
        activePermissionsDialog = dialog
        activePermissionsBinding = permBinding
        refreshCapturePermissionsDialogIfShowing()
        dialog.show()
    }

    private fun refreshCapturePermissionsDialogIfShowing() {
        val permBinding = activePermissionsBinding ?: return
        val notifGranted = PermissionHelper.isNotificationAccessGranted(this)
        val smsGranted = PermissionHelper.hasSmsPermissions(this)
        val batteryIgnored = PermissionHelper.isBatteryOptimizationIgnored(this)

        PermissionHelper.applyPermissionRowState(
            this,
            notifGranted,
            permBinding.ivNotifStatusIcon,
            permBinding.tvNotifActionBadge,
            R.string.btn_grant,
        )
        PermissionHelper.applyPermissionRowState(
            this,
            smsGranted,
            permBinding.ivSmsStatusIcon,
            permBinding.tvSmsActionBadge,
            R.string.btn_grant,
        )
        PermissionHelper.applyPermissionRowState(
            this,
            batteryIgnored,
            permBinding.ivBatteryStatusIcon,
            permBinding.tvBatteryActionBadge,
            R.string.btn_fix,
        )
    }

    private fun startQrPairingScan(onCodeFound: (String) -> Unit) {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        lockController.suppressNextBackgroundLock = true
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val rawValue = barcode.rawValue
                val payload = PairingQrHelper.parsePairingPayload(rawValue)
                if (payload == null || rawValue.isNullOrBlank()) {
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
        lockController.suppressNextBackgroundLock = true
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val rawValue = barcode.rawValue
                if (rawValue.isNullOrBlank()) {
                    Toast.makeText(this, "Scanned QR is empty", Toast.LENGTH_SHORT).show()
                    return@addOnSuccessListener
                }
                qrViewModel.importScannedQrPayload(rawValue) { result ->
                    result.onSuccess {
                        if (::qrController.isInitialized) {
                            qrController.dismissMerchantProfileDialogIfShowing()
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
            ecosystemCoordinator.refreshIdentityAndPermissions()
            return
        }
        val showRationale = perms.any { shouldShowRequestPermissionRationale(it) }
        if (showRationale) {
            MaterialAlertDialogBuilder(this)
                .setTitle("SMS Permission Required")
                .setMessage(
                    "Allow SMS access so PayHook can merge the 12-digit UTR and sender name from bank SMS with UPI notifications."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Continue") { _, _ ->
                    lockController.suppressNextBackgroundLock = true
                    smsPermissionLauncher.launch(perms)
                }
                .show()
        } else {
            lockController.suppressNextBackgroundLock = true
            smsPermissionLauncher.launch(perms)
        }
    }

    private fun showExportFormatDialog() {
        val recordsToExport = activityViewModel.buildExportRecords()
        if (recordsToExport.isEmpty()) {
            Toast.makeText(this, "No transactions to export", Toast.LENGTH_SHORT).show()
            return
        }
        val options = arrayOf(
            "Export as CSV (${recordsToExport.size} rows)",
            "Export as JSON (${recordsToExport.size} rows)",
        )
        MaterialAlertDialogBuilder(this)
            .setTitle("Export Transactions")
            .setItems(options) { _, which ->
                val asCsv = (which == 0)
                lifecycleScope.launch {
                    try {
                        val uri = withContext(Dispatchers.IO) {
                            TransactionLogExporter.writeExportFile(this@MainActivity, recordsToExport, asCsv)
                        }
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = if (asCsv) "text/csv" else "application/json"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "PayHook Transactions Export")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        lockController.suppressNextBackgroundLock = true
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
            .show()
    }

    private fun confirmClearLogs() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear Transaction History")
            .setMessage("Delete all captured and historical transactions from this device?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                settingsViewModel.clearLocalLogs {
                    Toast.makeText(this, "Cleared", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun showInitialLoadingStates() {
        homeController.showLoading()
        transactionsController.showLoading()
    }

    private fun isNetworkAvailable(): Boolean {
        val cm = connectivityManager ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun registerNetworkMonitor() {
        val cm = getSystemService(ConnectivityManager::class.java) ?: return
        connectivityManager = cm
        ecosystemCoordinator.setOnline(isNetworkAvailable())
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        ecosystemCoordinator.setOnline(true)
                    }
                }
            }

            override fun onLost(network: Network) {
                runOnUiThread {
                    if (!isDestroyed && !isFinishing) {
                        ecosystemCoordinator.setOnline(isNetworkAvailable())
                    }
                }
            }
        }
        networkCallback = callback
        try {
            cm.registerNetworkCallback(
                NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build(),
                callback,
            )
        } catch (_: Exception) {
            networkCallback = null
        }
    }

    private fun unregisterNetworkMonitor() {
        val cm = connectivityManager ?: return
        val callback = networkCallback ?: return
        try {
            cm.unregisterNetworkCallback(callback)
        } catch (_: Exception) {
        }
        networkCallback = null
    }

    private fun showTransactionSheet(tx: DisplayTransaction) {
        transactionDetailViewModel.loadDetails(tx)
        val activityState = activityViewModel.uiState.value
        val matchingRemoteKeys = activityViewModel.findMatchingRemoteKeys(tx)
        val canDelete = activityState.isOwner || (tx.localRecord != null && matchingRemoteKeys.isEmpty())

        TransactionDetailSheet.show(
            activity = this,
            tx = tx,
            canDelete = canDelete,
            onDelete = { onConfirmed ->
                confirmDeleteTransaction(tx, matchingRemoteKeys, activityState.isOwner, onConfirmed)
            },
        )
    }

    private fun confirmDeleteTransaction(
        tx: DisplayTransaction,
        matchingRemoteKeys: List<String>,
        isOwner: Boolean,
        onConfirmed: () -> Unit,
    ) {
        val amountLabel = tx.amount?.let {
            getString(R.string.tx_amount_fmt, Formatters.formatAmount(it))
        } ?: "N/A"
        val senderLabel = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_delete_tx_title)
            .setMessage(getString(R.string.dialog_delete_tx_message, amountLabel, senderLabel))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_delete_confirm) { _, _ ->
                onConfirmed()
                val keysToDelete = linkedSetOf<String>()
                keysToDelete.addAll(matchingRemoteKeys)
                tx.localRecord?.let {
                    keysToDelete.add(SharedTransactionsSync.buildTransactionKey(this, it))
                }
                transactionDetailViewModel.delete(
                    localId = tx.localRecord?.id,
                    remoteKeys = keysToDelete.toList(),
                    isOwner = isOwner,
                    onRemoteError = { e ->
                        Toast.makeText(
                            this,
                            "Remote delete failed: ${SecurityRedactor.sanitizeThrowableMessage(e)}",
                            Toast.LENGTH_SHORT,
                        ).show()
                    },
                )
                Toast.makeText(this, R.string.tx_deleted_toast, Toast.LENGTH_SHORT).show()
            }
            .show()
    }

    private fun startOrInstallUpdate(info: AppUpdateInfo) {
        if (!AppUpdateManager.canRequestPackageInstalls(this)) {
            pendingInstallAfterUnknownSources = true
            lockController.suppressNextBackgroundLock = true
            Toast.makeText(this, R.string.update_allow_install_toast, Toast.LENGTH_LONG).show()
            try {
                startActivity(AppUpdateManager.createManageUnknownSourcesIntent(this))
            } catch (_: ActivityNotFoundException) {
                pendingInstallAfterUnknownSources = false
            }
            return
        }

        val cachedApk = AppUpdateManager.getVerifiedCachedApk(this, info)
        if (cachedApk != null) {
            launchApkInstaller(cachedApk)
            return
        }

        homeController.showDownloadProgress(0)
        AppUpdateManager.downloadAndVerifyApk(
            context = this,
            info = info,
            onProgress = { pct ->
                if (isDestroyed || isFinishing) return@downloadAndVerifyApk
                homeController.showDownloadProgress(pct)
            },
            onComplete = { result ->
                if (isDestroyed || isFinishing) return@downloadAndVerifyApk
                result.onSuccess { apkFile ->
                    homeController.showDownloadReady()
                    launchApkInstaller(apkFile)
                }.onFailure { err ->
                    homeController.showDownloadError(err.message)
                    Toast.makeText(
                        this,
                        err.message ?: getString(R.string.update_failed_retry),
                        Toast.LENGTH_LONG,
                    ).show()
                }
            },
        )
    }

    private fun launchApkInstaller(apkFile: File) {
        lockController.suppressNextBackgroundLock = true
        try {
            startActivity(AppUpdateManager.createInstallIntent(this, apkFile))
        } catch (e: Exception) {
            Toast.makeText(
                this,
                e.message ?: "Unable to launch package installer",
                Toast.LENGTH_LONG,
            ).show()
        }
    }
}
