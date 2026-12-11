package com.codily.payhook

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.method.HideReturnsTransformationMethod
import android.text.method.PasswordTransformationMethod
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.bottomnavigation.BottomNavigationView
import com.google.android.material.bottomsheet.BottomSheetDialog
import com.google.android.material.button.MaterialButton
import com.google.android.material.card.MaterialCardView
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private enum class WebhookFilterMode {
        ALL,
        SENT,
        FAILED
    }

    private enum class UnlockMode {
        BIOMETRIC,
        FACE,
        PIN
    }

    companion object {
        const val LOCK_GRACE_PERIOD_MS = 60_000L

        fun shouldRelockAfterBackground(
            lockEnabled: Boolean,
            isUnlockedThisSession: Boolean,
            lastBackgroundedElapsedMs: Long,
            nowElapsedMs: Long
        ): Boolean {
            if (!lockEnabled) return false
            if (!isUnlockedThisSession) return true
            return lastBackgroundedElapsedMs > 0L &&
                (nowElapsedMs - lastBackgroundedElapsedMs) >= LOCK_GRACE_PERIOD_MS
        }
    }

    // Shell views
    private lateinit var rootLayout: LinearLayout
    private lateinit var topHeader: LinearLayout
    private lateinit var topHeaderDivider: View
    private lateinit var tabContainer: FrameLayout
    private lateinit var tabHome: View
    private lateinit var tabTransactions: View
    private lateinit var tabWebhook: View
    private lateinit var tabSystem: View
    private lateinit var screenConnectedDevices: View
    private lateinit var bottomNavDivider: View
    private lateinit var bottomNavContainer: View
    private lateinit var bottomNav: BottomNavigationView

    private lateinit var btnTopRefresh: ImageButton

    // Home tab views
    private lateinit var cardHomeUpdateBanner: MaterialCardView
    private lateinit var tvHomeUpdateTitle: TextView
    private lateinit var tvHomeUpdateSubtitle: TextView
    private lateinit var progressHomeUpdate: ProgressBar
    private lateinit var btnHomeUpdateAction: MaterialButton
    private lateinit var btnHomeUpdateDismiss: ImageButton
    private lateinit var cardHomeSetupBanner: MaterialCardView
    private lateinit var tvHomeCollectionAmount: TextView
    private lateinit var tvHomePaymentsCount: TextView
    private lateinit var tvHomeLastPayment: TextView
    private lateinit var btnHomeViewAll: MaterialButton
    private lateinit var qaPayments: LinearLayout
    private lateinit var qaWebhooks: LinearLayout
    private lateinit var qaDevices: LinearLayout
    private lateinit var qaSettings: LinearLayout
    private lateinit var cardHomeWebsiteAlerts: LinearLayout
    private lateinit var tvHomeWebsiteAlertsSub: TextView
    private lateinit var cardHomeDeviceSync: LinearLayout
    private lateinit var tvHomeDeviceSyncSub: TextView
    private lateinit var llHomeSeeAll: LinearLayout
    private lateinit var llHomeRecentList: LinearLayout
    private lateinit var tvHomeRecentEmpty: TextView

    // Transactions tab views
    private lateinit var cardSetupBanner: MaterialCardView
    private lateinit var tvSetupBannerTitle: TextView
    private lateinit var tvSummaryTotalAmount: TextView
    private lateinit var switchListener: MaterialSwitch
    private lateinit var tvListenerStatus: TextView
    private lateinit var tvSummaryStat1: TextView
    private lateinit var tvSummaryStat2Label: TextView
    private lateinit var tvSummaryStat2: TextView
    private lateinit var chipGroupFilters: ChipGroup
    private lateinit var chipAll: Chip
    private lateinit var chipThisDevice: Chip
    private lateinit var chipShared: Chip
    private lateinit var btnToggleTxSearch: ImageButton
    private lateinit var layoutTxSearch: View
    private lateinit var etSearchTransactions: EditText
    private lateinit var btnClearSearch: ImageButton
    private lateinit var rvTransactions: RecyclerView
    private lateinit var layoutEmptyState: View
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptyBody: TextView
    private lateinit var btnEmptyTest: MaterialButton

    // Webhooks tab views
    private lateinit var tvWebhookDeliveryRate: TextView
    private lateinit var tvWebhookHost: TextView
    private lateinit var tvWebhookDeliveryCounts: TextView
    private lateinit var chipGroupWebhookFilters: ChipGroup
    private lateinit var chipWhAll: Chip
    private lateinit var chipWhSent: Chip
    private lateinit var chipWhFailed: Chip
    private lateinit var rvWebhookLogs: RecyclerView
    private lateinit var layoutWebhookEmpty: View
    private lateinit var tvWebhookEmptyTitle: TextView
    private lateinit var tvWebhookEmptyBody: TextView
    private lateinit var btnOpenWebhookConfig: MaterialButton

    // Settings tab views
    private lateinit var cardSystemReadiness: MaterialCardView
    private lateinit var divPermNotifSms: View
    private lateinit var divPermSmsBattery: View
    private lateinit var rowNotifPermission: LinearLayout
    private lateinit var ivNotifIcon: ImageView
    private lateinit var tvNotifActionBadge: TextView
    private lateinit var rowSmsPermission: LinearLayout
    private lateinit var ivSmsIcon: ImageView
    private lateinit var tvSmsActionBadge: TextView
    private lateinit var rowBatteryPermission: LinearLayout
    private lateinit var ivBatteryIcon: ImageView
    private lateinit var tvBatteryActionBadge: TextView

    private lateinit var cardSettingsWebhook: MaterialCardView
    private lateinit var cardPairedWebhookNotice: MaterialCardView
    private lateinit var tvPairedNoticeTitle: TextView
    private lateinit var tvPairedNoticeDesc: TextView
    private lateinit var etUrl: EditText
    private lateinit var tvWebhookUrlError: TextView
    private lateinit var etSecret: EditText
    private lateinit var btnToggleSecret: ImageButton
    private lateinit var layoutTestResult: LinearLayout
    private lateinit var tvTestResult: TextView
    private lateinit var btnTestWebhook: MaterialButton
    private lateinit var btnSave: MaterialButton
    private lateinit var btnScanQr: MaterialButton
    private lateinit var btnPasteConfig: MaterialButton
    private lateinit var btnDisableWebhook: MaterialButton

    private lateinit var rowSettingsUpiAlerts: LinearLayout
    private lateinit var divSettingsUpiSms: View
    private lateinit var rowSettingsBankSms: LinearLayout
    private lateinit var divSettingsSmsSpoof: View
    private lateinit var rowSettingsSmsAntiSpoof: LinearLayout
    private lateinit var divSettingsSpoofBio: View
    private lateinit var switchSettingsListener: MaterialSwitch
    private lateinit var switchBankSms: MaterialSwitch

    private lateinit var cardConnectedDevicesEntry: LinearLayout
    private lateinit var tvSettingsDevicesSub: TextView

    private lateinit var switchSmsAntiSpoof: MaterialSwitch
    private lateinit var switchBiometricLock: MaterialSwitch
    private lateinit var rowExportLogs: LinearLayout
    private lateinit var rowClearLogs: LinearLayout

    // Connected Devices screen views
    private lateinit var connectedHeader: LinearLayout
    private lateinit var btnConnectedBack: ImageButton
    private lateinit var btnPairDevice: MaterialButton
    private lateinit var tvConnectedSummaryTitle: TextView
    private lateinit var tvSharedRoleSubtitle: TextView
    private lateinit var btnSharedSyncNow: MaterialButton
    private lateinit var cardPairingDrawer: LinearLayout
    private lateinit var layoutOwnerAddDevice: LinearLayout
    private lateinit var etNewDeviceName: EditText
    private lateinit var chipGroupNewDeviceRole: ChipGroup
    private lateinit var chipRoleRelay: Chip
    private lateinit var chipRoleViewer: Chip
    private lateinit var btnGeneratePairingCode: MaterialButton
    private lateinit var layoutGeneratedCodeBox: LinearLayout
    private lateinit var tvGeneratedPairingCode: TextView
    private lateinit var btnCopyPairingCode: MaterialButton
    private lateinit var layoutOwnerSignInForm: LinearLayout
    private lateinit var etJoinPairingCode: EditText
    private lateinit var etJoinDeviceName: EditText
    private lateinit var btnJoinWithCode: MaterialButton
    private lateinit var etInlineOwnerEmail: EditText
    private lateinit var etInlineOwnerPassword: EditText
    private lateinit var btnInlineOwnerRegister: MaterialButton
    private lateinit var btnInlineOwnerSignIn: MaterialButton
    private lateinit var tvAuthorizedDevicesTitle: TextView
    private lateinit var tvSharedCountBadge: TextView
    private lateinit var tvThisDeviceName: TextView
    private lateinit var tvThisDeviceRole: TextView
    private lateinit var tvThisDeviceAccess: TextView
    private lateinit var btnRenameThisDevice: TextView
    private lateinit var rvConnectedDevices: RecyclerView
    private lateinit var tvOwnerAccountTitle: TextView
    private lateinit var tvOwnerAccountDesc: TextView
    private lateinit var layoutSharedPublishToggle: LinearLayout
    private lateinit var switchSharedPublish: MaterialSwitch
    private lateinit var divClearSharedFeed: View
    private lateinit var rowClearSharedFeed: LinearLayout
    private lateinit var rowOwnerAccount: LinearLayout
    private lateinit var tvOwnerAccountAction: TextView

    // Lock overlay
    private lateinit var lockOverlay: View
    private lateinit var flBioPad: FrameLayout
    private lateinit var btnUnlock: MaterialButton
    private lateinit var btnUnlockFace: MaterialButton
    private lateinit var btnUnlockPin: MaterialButton

    private lateinit var transactionAdapter: TransactionAdapter
    private lateinit var sharedTransactionAdapter: SharedTransactionAdapter
    private lateinit var webhookLogAdapter: WebhookLogAdapter
    private lateinit var connectedDeviceAdapter: ConnectedDeviceAdapter

    private var sharedFeedObserver: SharedObserverHandle? = null
    private var devicesObserver: SharedObserverHandle? = null
    private var updateObserver: SharedObserverHandle? = null
    private var availableUpdate: AppUpdateInfo? = null
    private var dismissedUpdateVersionCode: Long = -1L
    private var pendingInstallAfterUnknownSources = false
    private var cachedSharedTransactions: List<SharedTransactionItem> = emptyList()
    private var cachedConnectedDevices: List<ConnectedDeviceItem> = emptyList()

    private var prefsLoaded = false
    private var isBindingSwitches = false
    private var isSecretVisible = false
    private var isConnectedDevicesOpen = false
    private var isWebhookConfigured = false
    private var cachedWebhookUrl = ""
    private var cachedStats = TransactionStats(0, 0, 0, 0)

    private var activeFilterMode = TransactionFilterMode.ALL
    private var isSharedFeedFilterSelected = false
    private var activeSearchQuery = ""
    private var activeWebhookFilterMode = WebhookFilterMode.ALL
    private var cachedTransactions: List<TransactionRecord> = emptyList()

    private var isUnlockedThisSession = false
    private var lastBackgroundedElapsedMs = 0L
    private var isAuthPromptShowing = false
    private var suppressNextBackgroundLock = false
    private var biometricPrompt: BiometricPrompt? = null
    private var activeUnlockMode = UnlockMode.BIOMETRIC

    private val timeFormat = SimpleDateFormat("hh:mm a", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
    private val amountFormat = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))

    private val connectedBackCallback = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() {
            closeConnectedDevicesScreen()
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(
                    this,
                    "Notification permission helps keep the background relay service visible",
                    Toast.LENGTH_SHORT,
                ).show()
            }
        }

    private val smsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val receiveGranted = results[Manifest.permission.RECEIVE_SMS] == true
            val readGranted = results[Manifest.permission.READ_SMS] == true
            if (receiveGranted && readGranted) {
                checkPermissionsAndServiceStatus()
                if (isNotificationAccessGranted()) {
                    startKeepAliveServiceSafely()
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
                        Toast.LENGTH_LONG
                    ).show()
                    try {
                        suppressNextBackgroundLock = true
                        val settingsIntent = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.fromParts("package", packageName, null)
                        }
                        startActivity(settingsIntent)
                    } catch (_: ActivityNotFoundException) {}
                } else {
                    Toast.makeText(
                        this,
                        "SMS permission is needed to merge UTR from payment SMS",
                        Toast.LENGTH_SHORT
                    ).show()
                }
                checkPermissionsAndServiceStatus()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT)
        )
        window.setFlags(
            WindowManager.LayoutParams.FLAG_SECURE,
            WindowManager.LayoutParams.FLAG_SECURE
        )
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        onBackPressedDispatcher.addCallback(this, connectedBackCallback)

        initViews()
        ensureBiometricPrompt()
        setupLists()
        setupWindowInsets()
        requestPostNotificationPermissionIfNeeded()
        AppUpdateManager.cleanupOldApks(this)
        loadPreferences()
        setupListeners()
        observeDataChanges()
        initSharedFeed()
    }

    override fun onDestroy() {
        SharedTransactionsSync.removeObserver(sharedFeedObserver)
        SharedTransactionsSync.removeObserver(devicesObserver)
        AppUpdateManager.removeObserver(updateObserver)
        sharedFeedObserver = null
        devicesObserver = null
        updateObserver = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        enforceBiometricLockIfEnabled()
        suppressNextBackgroundLock = false
        if (pendingInstallAfterUnknownSources && AppUpdateManager.canRequestPackageInstalls(this)) {
            pendingInstallAfterUnknownSources = false
            availableUpdate?.let { startOrInstallUpdate(it) }
        }
        checkPermissionsAndServiceStatus()
        loadDataAndRefreshList()
        SharedTransactionsSync.registerOrUpdateCurrentDevice(this) {
            runOnUiThread {
                restartEcosystemObservers()
                updateSharedOwnerUiState()
                checkPermissionsAndServiceStatus()
                loadDataAndRefreshList()
                Toast.makeText(this, "This device was removed by the owner", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            if (suppressNextBackgroundLock) {
                suppressNextBackgroundLock = false
            } else if (isUnlockedThisSession) {
                lastBackgroundedElapsedMs = SystemClock.elapsedRealtime()
            }
        }
    }

    private fun initViews() {
        rootLayout = findViewById(R.id.rootLayout)
        topHeader = findViewById(R.id.topHeader)
        topHeaderDivider = findViewById(R.id.topHeaderDivider)
        tabContainer = findViewById(R.id.tabContainer)
        tabHome = findViewById(R.id.tabHome)
        tabTransactions = findViewById(R.id.tabTransactions)
        tabWebhook = findViewById(R.id.tabWebhook)
        tabSystem = findViewById(R.id.tabSystem)
        screenConnectedDevices = findViewById(R.id.screenConnectedDevices)
        bottomNavDivider = findViewById(R.id.bottomNavDivider)
        bottomNavContainer = findViewById(R.id.bottomNavContainer)
        bottomNav = findViewById(R.id.bottomNav)

        btnTopRefresh = findViewById(R.id.btnTopRefresh)

        // Home tab
        cardHomeUpdateBanner = findViewById(R.id.cardHomeUpdateBanner)
        tvHomeUpdateTitle = findViewById(R.id.tvHomeUpdateTitle)
        tvHomeUpdateSubtitle = findViewById(R.id.tvHomeUpdateSubtitle)
        progressHomeUpdate = findViewById(R.id.progressHomeUpdate)
        btnHomeUpdateAction = findViewById(R.id.btnHomeUpdateAction)
        btnHomeUpdateDismiss = findViewById(R.id.btnHomeUpdateDismiss)
        cardHomeSetupBanner = findViewById(R.id.cardHomeSetupBanner)
        tvHomeCollectionAmount = findViewById(R.id.tvHomeCollectionAmount)
        tvHomePaymentsCount = findViewById(R.id.tvHomePaymentsCount)
        tvHomeLastPayment = findViewById(R.id.tvHomeLastPayment)
        btnHomeViewAll = findViewById(R.id.btnHomeViewAll)
        qaPayments = findViewById(R.id.qaPayments)
        qaWebhooks = findViewById(R.id.qaWebhooks)
        qaDevices = findViewById(R.id.qaDevices)
        qaSettings = findViewById(R.id.qaSettings)
        cardHomeWebsiteAlerts = findViewById(R.id.cardHomeWebsiteAlerts)
        tvHomeWebsiteAlertsSub = findViewById(R.id.tvHomeWebsiteAlertsSub)
        cardHomeDeviceSync = findViewById(R.id.cardHomeDeviceSync)
        tvHomeDeviceSyncSub = findViewById(R.id.tvHomeDeviceSyncSub)
        llHomeSeeAll = findViewById(R.id.llHomeSeeAll)
        llHomeRecentList = findViewById(R.id.llHomeRecentList)
        tvHomeRecentEmpty = findViewById(R.id.tvHomeRecentEmpty)

        // Transactions tab
        cardSetupBanner = findViewById(R.id.cardSetupBanner)
        tvSetupBannerTitle = findViewById(R.id.tvSetupBannerTitle)
        tvSummaryTotalAmount = findViewById(R.id.tvSummaryTotalAmount)
        switchListener = findViewById(R.id.switchListener)
        tvListenerStatus = findViewById(R.id.tvListenerStatus)
        tvSummaryStat1 = findViewById(R.id.tvSummaryStat1)
        tvSummaryStat2Label = findViewById(R.id.tvSummaryStat2Label)
        tvSummaryStat2 = findViewById(R.id.tvSummaryStat2)
        chipGroupFilters = findViewById(R.id.chipGroupFilters)
        chipAll = findViewById(R.id.chipAll)
        chipThisDevice = findViewById(R.id.chipThisDevice)
        chipShared = findViewById(R.id.chipShared)
        btnToggleTxSearch = findViewById(R.id.btnToggleTxSearch)
        layoutTxSearch = findViewById(R.id.layoutTxSearch)
        etSearchTransactions = findViewById(R.id.etSearchTransactions)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        rvTransactions = findViewById(R.id.rvTransactions)
        layoutEmptyState = findViewById(R.id.layoutEmptyState)
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle)
        tvEmptyBody = findViewById(R.id.tvEmptyBody)
        btnEmptyTest = findViewById(R.id.btnEmptyTest)

        // Webhooks tab
        tvWebhookDeliveryRate = findViewById(R.id.tvWebhookDeliveryRate)
        tvWebhookHost = findViewById(R.id.tvWebhookHost)
        tvWebhookDeliveryCounts = findViewById(R.id.tvWebhookDeliveryCounts)
        chipGroupWebhookFilters = findViewById(R.id.chipGroupWebhookFilters)
        chipWhAll = findViewById(R.id.chipWhAll)
        chipWhSent = findViewById(R.id.chipWhSent)
        chipWhFailed = findViewById(R.id.chipWhFailed)
        rvWebhookLogs = findViewById(R.id.rvWebhookLogs)
        layoutWebhookEmpty = findViewById(R.id.layoutWebhookEmpty)
        tvWebhookEmptyTitle = findViewById(R.id.tvWebhookEmptyTitle)
        tvWebhookEmptyBody = findViewById(R.id.tvWebhookEmptyBody)
        btnOpenWebhookConfig = findViewById(R.id.btnOpenWebhookConfig)

        // Settings tab
        cardSystemReadiness = findViewById(R.id.cardSystemReadiness)
        divPermNotifSms = findViewById(R.id.divPermNotifSms)
        divPermSmsBattery = findViewById(R.id.divPermSmsBattery)
        rowNotifPermission = findViewById(R.id.rowNotifPermission)
        ivNotifIcon = findViewById(R.id.ivNotifStatusIcon)
        tvNotifActionBadge = findViewById(R.id.tvNotifActionBadge)
        rowSmsPermission = findViewById(R.id.rowSmsPermission)
        ivSmsIcon = findViewById(R.id.ivSmsStatusIcon)
        tvSmsActionBadge = findViewById(R.id.tvSmsActionBadge)
        rowBatteryPermission = findViewById(R.id.rowBatteryPermission)
        ivBatteryIcon = findViewById(R.id.ivBatteryStatusIcon)
        tvBatteryActionBadge = findViewById(R.id.tvBatteryActionBadge)

        cardSettingsWebhook = findViewById(R.id.cardSettingsWebhook)
        cardPairedWebhookNotice = findViewById(R.id.cardPairedWebhookNotice)
        tvPairedNoticeTitle = findViewById(R.id.tvPairedNoticeTitle)
        tvPairedNoticeDesc = findViewById(R.id.tvPairedNoticeDesc)
        etUrl = findViewById(R.id.etWebhookUrl)
        tvWebhookUrlError = findViewById(R.id.tvWebhookUrlError)
        etSecret = findViewById(R.id.etSecretKey)
        btnToggleSecret = findViewById(R.id.btnToggleSecret)
        layoutTestResult = findViewById(R.id.layoutTestResult)
        tvTestResult = findViewById(R.id.tvTestResult)
        btnTestWebhook = findViewById(R.id.btnTestWebhook)
        btnSave = findViewById(R.id.btnSave)
        btnScanQr = findViewById(R.id.btnScanQr)
        btnPasteConfig = findViewById(R.id.btnPasteConfig)
        btnDisableWebhook = findViewById(R.id.btnDisableWebhook)

        rowSettingsUpiAlerts = findViewById(R.id.rowSettingsUpiAlerts)
        divSettingsUpiSms = findViewById(R.id.divSettingsUpiSms)
        rowSettingsBankSms = findViewById(R.id.rowSettingsBankSms)
        divSettingsSmsSpoof = findViewById(R.id.divSettingsSmsSpoof)
        rowSettingsSmsAntiSpoof = findViewById(R.id.rowSettingsSmsAntiSpoof)
        divSettingsSpoofBio = findViewById(R.id.divSettingsSpoofBio)
        switchSettingsListener = findViewById(R.id.switchSettingsListener)
        switchBankSms = findViewById(R.id.switchBankSms)

        cardConnectedDevicesEntry = findViewById(R.id.cardConnectedDevicesEntry)
        tvSettingsDevicesSub = findViewById(R.id.tvSettingsDevicesSub)

        switchSmsAntiSpoof = findViewById(R.id.switchSmsAntiSpoof)
        switchBiometricLock = findViewById(R.id.switchBiometricLock)
        rowExportLogs = findViewById(R.id.rowExportLogs)
        rowClearLogs = findViewById(R.id.rowClearLogs)

        // Connected Devices screen
        connectedHeader = findViewById(R.id.connectedHeader)
        btnConnectedBack = findViewById(R.id.btnConnectedBack)
        btnPairDevice = findViewById(R.id.btnPairDevice)
        tvConnectedSummaryTitle = findViewById(R.id.tvConnectedSummaryTitle)
        tvSharedRoleSubtitle = findViewById(R.id.tvSharedRoleSubtitle)
        btnSharedSyncNow = findViewById(R.id.btnSharedSyncNow)
        cardPairingDrawer = findViewById(R.id.cardPairingDrawer)
        layoutOwnerAddDevice = findViewById(R.id.layoutOwnerAddDevice)
        etNewDeviceName = findViewById(R.id.etNewDeviceName)
        chipGroupNewDeviceRole = findViewById(R.id.chipGroupNewDeviceRole)
        chipRoleRelay = findViewById(R.id.chipRoleRelay)
        chipRoleViewer = findViewById(R.id.chipRoleViewer)
        btnGeneratePairingCode = findViewById(R.id.btnGeneratePairingCode)
        layoutGeneratedCodeBox = findViewById(R.id.layoutGeneratedCodeBox)
        tvGeneratedPairingCode = findViewById(R.id.tvGeneratedPairingCode)
        btnCopyPairingCode = findViewById(R.id.btnCopyPairingCode)
        layoutOwnerSignInForm = findViewById(R.id.layoutOwnerSignInForm)
        etJoinPairingCode = findViewById(R.id.etJoinPairingCode)
        etJoinDeviceName = findViewById(R.id.etJoinDeviceName)
        btnJoinWithCode = findViewById(R.id.btnJoinWithCode)
        etInlineOwnerEmail = findViewById(R.id.etInlineOwnerEmail)
        etInlineOwnerPassword = findViewById(R.id.etInlineOwnerPassword)
        btnInlineOwnerRegister = findViewById(R.id.btnInlineOwnerRegister)
        btnInlineOwnerSignIn = findViewById(R.id.btnInlineOwnerSignIn)
        tvAuthorizedDevicesTitle = findViewById(R.id.tvAuthorizedDevicesTitle)
        tvSharedCountBadge = findViewById(R.id.tvSharedCountBadge)
        tvThisDeviceName = findViewById(R.id.tvThisDeviceName)
        tvThisDeviceRole = findViewById(R.id.tvThisDeviceRole)
        tvThisDeviceAccess = findViewById(R.id.tvThisDeviceAccess)
        btnRenameThisDevice = findViewById(R.id.btnRenameThisDevice)
        rvConnectedDevices = findViewById(R.id.rvConnectedDevices)
        tvOwnerAccountTitle = findViewById(R.id.tvOwnerAccountTitle)
        tvOwnerAccountDesc = findViewById(R.id.tvOwnerAccountDesc)
        layoutSharedPublishToggle = findViewById(R.id.layoutSharedPublishToggle)
        switchSharedPublish = findViewById(R.id.switchSharedPublish)
        divClearSharedFeed = findViewById(R.id.divClearSharedFeed)
        rowClearSharedFeed = findViewById(R.id.rowClearSharedFeed)
        rowOwnerAccount = findViewById(R.id.rowOwnerAccount)
        tvOwnerAccountAction = findViewById(R.id.tvOwnerAccountAction)

        // Lock overlay
        lockOverlay = findViewById(R.id.lockOverlay)
        flBioPad = findViewById(R.id.flBioPad)
        btnUnlock = findViewById(R.id.btnUnlock)
        btnUnlockFace = findViewById(R.id.btnUnlockFace)
        btnUnlockPin = findViewById(R.id.btnUnlockPin)

        tvThisDeviceName.text = SecurePrefs.getDeviceName(this)
    }

    private fun setupLists() {
        transactionAdapter = TransactionAdapter { tx -> showTransactionDetails(tx) }
        sharedTransactionAdapter = SharedTransactionAdapter { item -> showSharedTransactionDetails(item) }
        webhookLogAdapter = WebhookLogAdapter(
            onRetryClick = {
                WebhookSender.retryFailed(this)
                Toast.makeText(this, "Retrying queued webhooks…", Toast.LENGTH_SHORT).show()
            },
            onOpenReceipt = { tx -> showTransactionDetails(tx) }
        )
        connectedDeviceAdapter = ConnectedDeviceAdapter(
            onRoleClick = { device -> showChangeDeviceRoleDialog(device) },
            onRenameClick = { device -> showRenameDeviceDialog(device.deviceId, device.deviceName) },
            onRemoveClick = { device -> confirmRemoveDevice(device) }
        )

        rvTransactions.layoutManager = LinearLayoutManager(this)
        rvTransactions.adapter = transactionAdapter

        rvWebhookLogs.layoutManager = LinearLayoutManager(this)
        rvWebhookLogs.adapter = webhookLogAdapter

        rvConnectedDevices.layoutManager = LinearLayoutManager(this)
        rvConnectedDevices.adapter = connectedDeviceAdapter
    }

    private fun setupWindowInsets() {
        val headerPadLeft = topHeader.paddingLeft
        val headerPadTop = topHeader.paddingTop
        val headerPadRight = topHeader.paddingRight
        val headerPadBottom = topHeader.paddingBottom

        val connHeaderPadLeft = connectedHeader.paddingLeft
        val connHeaderPadTop = connectedHeader.paddingTop
        val connHeaderPadRight = connectedHeader.paddingRight
        val connHeaderPadBottom = connectedHeader.paddingBottom

        val navPadLeft = bottomNavContainer.paddingLeft
        val navPadTop = bottomNavContainer.paddingTop
        val navPadRight = bottomNavContainer.paddingRight
        val navPadBottom = bottomNavContainer.paddingBottom

        val lockPadLeft = lockOverlay.paddingLeft
        val lockPadTop = lockOverlay.paddingTop
        val lockPadRight = lockOverlay.paddingRight
        val lockPadBottom = lockOverlay.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val leftInset = maxOf(sysBars.left, cutout.left)
            val rightInset = maxOf(sysBars.right, cutout.right)
            val topInset = maxOf(sysBars.top, cutout.top)
            val bottomInset = maxOf(sysBars.bottom, cutout.bottom)
            val imeVisible = ime.bottom > sysBars.bottom

            topHeader.setPadding(
                headerPadLeft + leftInset,
                headerPadTop + topInset,
                headerPadRight + rightInset,
                headerPadBottom
            )

            connectedHeader.setPadding(
                connHeaderPadLeft + leftInset,
                connHeaderPadTop + topInset,
                connHeaderPadRight + rightInset,
                connHeaderPadBottom
            )

            bottomNavContainer.setPadding(
                navPadLeft + leftInset,
                navPadTop,
                navPadRight + rightInset,
                navPadBottom + bottomInset
            )

            val navVisibility = if (imeVisible) View.GONE else View.VISIBLE
            if (bottomNavContainer.visibility != navVisibility) {
                bottomNavContainer.visibility = navVisibility
                bottomNavDivider.visibility = navVisibility
            }

            tabContainer.setPadding(
                leftInset,
                0,
                rightInset,
                if (imeVisible) ime.bottom else 0
            )

            lockOverlay.setPadding(
                lockPadLeft + leftInset,
                lockPadTop + topInset,
                lockPadRight + rightInset,
                lockPadBottom + maxOf(bottomInset, ime.bottom)
            )

            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(rootLayout)
    }

    private fun requestPostNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    private fun loadPreferences() {
        lifecycleScope.launch {
            val loaded = withContext(Dispatchers.IO) {
                TransactionQueueDb.getInstance(this@MainActivity).pruneOldSentTransactions()
                LoadedPrefs(
                    url = SecurePrefs.getWebhookUrl(this@MainActivity),
                    secret = SecurePrefs.getWebhookSecret(this@MainActivity),
                    smsAntiSpoof = SecurePrefs.isSmsAntiSpoofEnabled(this@MainActivity),
                    bankSmsEnabled = SecurePrefs.isBankSmsEnabled(this@MainActivity),
                    biometricLock = SecurePrefs.isBiometricLockEnabled(this@MainActivity)
                )
            }
            etUrl.setText(loaded.url)
            etSecret.setText(loaded.secret)

            isBindingSwitches = true
            switchSmsAntiSpoof.isChecked = loaded.smsAntiSpoof
            switchBankSms.isChecked = loaded.bankSmsEnabled
            switchBiometricLock.isChecked = loaded.biometricLock
            switchSharedPublish.isChecked = SecurePrefs.isSharedFeedPublishEnabled(this@MainActivity)
            isBindingSwitches = false

            prefsLoaded = true
            cachedWebhookUrl = loaded.url
            isWebhookConfigured = WebhookSender.isValidWebhookUrl(loaded.url)
            if (!isWebhookConfigured) {
                WebhookSender.flushQueue(this@MainActivity)
            }
            updateSharedOwnerUiState()
            enforceBiometricLockIfEnabled()
            checkPermissionsAndServiceStatus()
        }
    }

    private data class LoadedPrefs(
        val url: String,
        val secret: String,
        val smsAntiSpoof: Boolean,
        val bankSmsEnabled: Boolean,
        val biometricLock: Boolean
    )

    private fun observeDataChanges() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WebhookSender.dataChangedFlow.collect {
                    loadDataAndRefreshList()
                }
            }
        }
    }

    @SuppressLint("BatteryLife")
    private fun setupListeners() {
        bottomNav.setOnItemSelectedListener { item ->
            showTab(item.itemId)
            true
        }

        val jumpToMissingSetup = View.OnClickListener {
            closeConnectedDevicesScreen()
            bottomNav.selectedItemId = R.id.nav_system
        }
        cardHomeSetupBanner.setOnClickListener(jumpToMissingSetup)
        cardSetupBanner.setOnClickListener(jumpToMissingSetup)

        btnHomeUpdateAction.setOnClickListener {
            availableUpdate?.let { startOrInstallUpdate(it) }
        }
        btnHomeUpdateDismiss.setOnClickListener {
            availableUpdate?.let { dismissedUpdateVersionCode = it.latestVersionCode }
            cardHomeUpdateBanner.visibility = View.GONE
        }

        btnTopRefresh.setOnClickListener {
            loadDataAndRefreshList()
            renderSharedTransactions()
            SharedTransactionsSync.registerOrUpdateCurrentDevice(this)
            Toast.makeText(this, "Refreshed", Toast.LENGTH_SHORT).show()
        }

        // Home Tab Actions
        btnHomeViewAll.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_transactions
        }
        qaPayments.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_transactions
        }
        qaWebhooks.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_webhook
        }
        qaDevices.setOnClickListener {
            openConnectedDevicesScreen()
        }
        qaSettings.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_system
        }
        cardHomeWebsiteAlerts.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_webhook
        }
        cardHomeDeviceSync.setOnClickListener {
            openConnectedDevicesScreen()
        }
        llHomeSeeAll.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_transactions
        }

        val listenerSwitchHandler: (Boolean) -> Unit = { isChecked ->
            if (!isBindingSwitches) {
                if (!isNotificationAccessGranted()) {
                    syncListenerSwitchesAndStatus(notifGranted = false)
                    try {
                        suppressNextBackgroundLock = true
                        startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        Toast.makeText(
                            this,
                            "Notification listener settings unavailable",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                } else {
                    SecurePrefs.setListenerPaused(this, paused = !isChecked)
                    syncListenerSwitchesAndStatus(notifGranted = true)
                    Toast.makeText(
                        this,
                        if (isChecked) "Listener resumed" else "Listener paused",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
        }
        switchListener.setOnCheckedChangeListener { _, isChecked -> listenerSwitchHandler(isChecked) }
        switchSettingsListener.setOnCheckedChangeListener { _, isChecked -> listenerSwitchHandler(isChecked) }

        // Transactions Tab
        btnToggleTxSearch.setOnClickListener {
            if (layoutTxSearch.visibility == View.VISIBLE) {
                layoutTxSearch.visibility = View.GONE
                etSearchTransactions.setText("")
            } else {
                layoutTxSearch.visibility = View.VISIBLE
                etSearchTransactions.requestFocus()
            }
        }

        etSearchTransactions.doAfterTextChanged { editable ->
            activeSearchQuery = editable?.toString().orEmpty()
            btnClearSearch.visibility = if (activeSearchQuery.isEmpty()) View.GONE else View.VISIBLE
            renderFilteredTransactions()
        }

        btnClearSearch.setOnClickListener {
            etSearchTransactions.setText("")
        }

        chipGroupFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: R.id.chipAll
            isSharedFeedFilterSelected = (checkedId == R.id.chipShared)
            activeFilterMode = when (checkedId) {
                R.id.chipThisDevice -> TransactionFilterMode.THIS_DEVICE
                else -> TransactionFilterMode.ALL
            }
            renderFilteredTransactions()
        }

        btnEmptyTest.setOnClickListener {
            sendTestWebhook()
        }

        // Webhooks Tab
        chipGroupWebhookFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            activeWebhookFilterMode = when (checkedIds.firstOrNull()) {
                R.id.chipWhSent -> WebhookFilterMode.SENT
                R.id.chipWhFailed -> WebhookFilterMode.FAILED
                else -> WebhookFilterMode.ALL
            }
            renderWebhookLogs()
        }

        btnOpenWebhookConfig.setOnClickListener {
            bottomNav.selectedItemId = R.id.nav_system
        }

        // Settings Tab — Permissions
        rowNotifPermission.setOnClickListener {
            try {
                suppressNextBackgroundLock = true
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "Notification listener settings unavailable", Toast.LENGTH_SHORT).show()
            }
        }

        rowSmsPermission.setOnClickListener {
            requestSmsPermissionsSafely()
        }

        rowBatteryPermission.setOnClickListener {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = "package:$packageName".toUri()
            }
            try {
                suppressNextBackgroundLock = true
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                try {
                    suppressNextBackgroundLock = true
                    startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                } catch (_: ActivityNotFoundException) {
                    Toast.makeText(this, "Battery settings unavailable", Toast.LENGTH_SHORT).show()
                }
            }
        }

        // Settings Tab — Webhook Configuration
        etUrl.doAfterTextChanged {
            tvWebhookUrlError.visibility = View.GONE
        }

        btnToggleSecret.setOnClickListener {
            isSecretVisible = !isSecretVisible
            val selStart = etSecret.selectionStart
            val selEnd = etSecret.selectionEnd
            etSecret.transformationMethod = if (isSecretVisible) {
                HideReturnsTransformationMethod.getInstance()
            } else {
                PasswordTransformationMethod.getInstance()
            }
            btnToggleSecret.setImageResource(
                if (isSecretVisible) R.drawable.ic_visibility_off else R.drawable.ic_visibility
            )
            if (selStart >= 0 && selEnd >= 0) {
                etSecret.setSelection(selStart, selEnd)
            }
        }

        btnDisableWebhook.setOnClickListener {
            confirmDisableWebhook()
        }

        btnScanQr.setOnClickListener {
            startQrConfigScan()
        }

        btnPasteConfig.setOnClickListener {
            showManualConfigImportDialog()
        }

        btnSave.setOnClickListener {
            saveAndActivateWebhook()
        }

        btnTestWebhook.setOnClickListener {
            sendTestWebhook()
        }

        // Settings Tab — Payment sources & security & data
        switchBankSms.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingSwitches) return@setOnCheckedChangeListener
            SecurePrefs.setBankSmsEnabled(this, isChecked)
        }

        switchSmsAntiSpoof.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingSwitches) return@setOnCheckedChangeListener
            SecurePrefs.setSmsAntiSpoofEnabled(this, isChecked)
        }

        switchBiometricLock.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingSwitches) return@setOnCheckedChangeListener
            if (isChecked && !canDeviceAuthenticate()) {
                isBindingSwitches = true
                switchBiometricLock.isChecked = false
                isBindingSwitches = false
                Toast.makeText(
                    this,
                    "Set up a screen lock or biometric in Android Settings first",
                    Toast.LENGTH_LONG
                ).show()
                return@setOnCheckedChangeListener
            }
            SecurePrefs.setBiometricLockEnabled(this, isChecked)
            lastBackgroundedElapsedMs = 0L
            if (isChecked) {
                isUnlockedThisSession = true
            }
        }

        rowExportLogs.setOnClickListener {
            showExportFormatDialog()
        }

        rowClearLogs.setOnClickListener {
            confirmClearLogs()
        }

        // Settings Tab -> Connected Devices Screen
        cardConnectedDevicesEntry.setOnClickListener {
            openConnectedDevicesScreen()
        }

        btnConnectedBack.setOnClickListener {
            closeConnectedDevicesScreen()
        }

        btnPairDevice.setOnClickListener {
            val isOpening = (cardPairingDrawer.visibility != View.VISIBLE)
            cardPairingDrawer.visibility = if (isOpening) View.VISIBLE else View.GONE
            if (isOpening) {
                if (SharedTransactionsSync.isOwnerAuthenticated()) {
                    layoutGeneratedCodeBox.visibility = View.GONE
                    etNewDeviceName.requestFocus()
                } else {
                    etJoinPairingCode.requestFocus()
                }
            }
        }

        btnGeneratePairingCode.setOnClickListener {
            val name = etNewDeviceName.text.toString().trim()
            val role = if (chipGroupNewDeviceRole.checkedChipId == R.id.chipRoleRelay) "RELAY" else "VIEWER"
            if (name.isEmpty()) {
                Toast.makeText(this, "Enter a device name", Toast.LENGTH_SHORT).show()
                return@setOnClickListener
            }
            btnGeneratePairingCode.isEnabled = false
            SharedTransactionsSync.createUserDeviceWithPairingCode(this, name, role) { result ->
                btnGeneratePairingCode.isEnabled = true
                result.onSuccess { created ->
                    etNewDeviceName.setText("")
                    tvGeneratedPairingCode.text = created.pairingCode.orEmpty()
                    layoutGeneratedCodeBox.visibility = View.VISIBLE
                    btnCopyPairingCode.setText(R.string.btn_copy_code)
                    Toast.makeText(this, "Device added — share pairing code", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this, err.message ?: "Failed to create device", Toast.LENGTH_LONG).show()
                }
            }
        }

        btnCopyPairingCode.setOnClickListener {
            val code = tvGeneratedPairingCode.text.toString().trim()
            if (code.isNotEmpty()) {
                val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
                clipboard.setPrimaryClip(ClipData.newPlainText("Pairing Code", code))
                btnCopyPairingCode.setText(R.string.btn_copied_code)
                Toast.makeText(this, "Pairing code copied", Toast.LENGTH_SHORT).show()
            }
        }

        btnJoinWithCode.setOnClickListener {
            val code = etJoinPairingCode.text.toString().trim()
            val customName = etJoinDeviceName.text.toString().trim().ifEmpty { null }
            btnJoinWithCode.isEnabled = false
            SharedTransactionsSync.pairDeviceWithCode(this, code, customName) { result ->
                btnJoinWithCode.isEnabled = true
                result.onSuccess { paired ->
                    etJoinPairingCode.setText("")
                    etJoinDeviceName.setText("")
                    cardPairingDrawer.visibility = View.GONE
                    restartEcosystemObservers()
                    updateSharedOwnerUiState()
                    checkPermissionsAndServiceStatus()
                    loadDataAndRefreshList()
                    Toast.makeText(this, "Paired as ${paired.deviceName}", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this, err.message ?: "Pairing failed", Toast.LENGTH_LONG).show()
                }
            }
        }

        btnRenameThisDevice.setOnClickListener {
            val myId = SecurePrefs.getDeviceId(this)
            val currentName = SecurePrefs.getDeviceName(this)
            showRenameDeviceDialog(myId, currentName)
        }

        btnInlineOwnerSignIn.setOnClickListener {
            submitOwnerAuth(
                etInlineOwnerEmail.text.toString(),
                etInlineOwnerPassword.text.toString(),
                createAccount = false
            )
        }

        btnInlineOwnerRegister.setOnClickListener {
            submitOwnerAuth(
                etInlineOwnerEmail.text.toString(),
                etInlineOwnerPassword.text.toString(),
                createAccount = true
            )
        }

        btnSharedSyncNow.setOnClickListener {
            syncAllLocalToSharedFeed()
        }

        rowOwnerAccount.setOnClickListener {
            if (SharedTransactionsSync.isOwnerAuthenticated()) {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.dialog_owner_signout_title)
                    .setMessage(R.string.dialog_owner_signout_message)
                    .setNegativeButton(android.R.string.cancel, null)
                    .setPositiveButton(R.string.btn_owner_sign_out) { _, _ ->
                        SharedTransactionsSync.signOutOwner(this) {
                            restartEcosystemObservers()
                            updateSharedOwnerUiState()
                            checkPermissionsAndServiceStatus()
                            loadDataAndRefreshList()
                            Toast.makeText(this, "Signed out of owner ecosystem", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .show()
            } else {
                cardPairingDrawer.visibility = View.VISIBLE
                etInlineOwnerEmail.requestFocus()
            }
        }

        switchSharedPublish.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingSwitches) return@setOnCheckedChangeListener
            SecurePrefs.setSharedFeedPublishEnabled(this, isChecked)
            updateSharedOwnerUiState()
        }

        rowClearSharedFeed.setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle(R.string.dialog_clear_shared_title)
                .setMessage(R.string.dialog_clear_shared_message)
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton(R.string.btn_clear_confirm) { _, _ ->
                    SharedTransactionsSync.clearSharedFeed { result ->
                        result.onSuccess {
                            Toast.makeText(this, "Public feed cleared", Toast.LENGTH_SHORT).show()
                        }.onFailure { err ->
                            Toast.makeText(this, err.message ?: "Failed to clear feed", Toast.LENGTH_LONG).show()
                        }
                    }
                }
                .show()
        }

        flBioPad.setOnClickListener {
            promptBiometricUnlock(UnlockMode.BIOMETRIC, forceRestart = true)
        }
        btnUnlock.setOnClickListener {
            promptBiometricUnlock(UnlockMode.BIOMETRIC, forceRestart = true)
        }
        btnUnlockFace.setOnClickListener {
            promptBiometricUnlock(UnlockMode.FACE, forceRestart = true)
        }
        btnUnlockPin.setOnClickListener {
            promptBiometricUnlock(UnlockMode.PIN, forceRestart = true)
        }
    }

    private fun showTab(itemId: Int) {
        if (isConnectedDevicesOpen) {
            isConnectedDevicesOpen = false
            connectedBackCallback.isEnabled = false
            screenConnectedDevices.visibility = View.GONE
            topHeader.visibility = View.VISIBLE
            topHeaderDivider.visibility = View.VISIBLE
        }

        val targetView = when (itemId) {
            R.id.nav_transactions -> tabTransactions
            R.id.nav_webhook -> tabWebhook
            R.id.nav_system -> tabSystem
            else -> tabHome
        }
        val allTabs = listOf(tabHome, tabTransactions, tabWebhook, tabSystem)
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
    }

    private fun openConnectedDevicesScreen() {
        isConnectedDevicesOpen = true
        connectedBackCallback.isEnabled = true
        topHeader.visibility = View.GONE
        topHeaderDivider.visibility = View.GONE
        tabHome.visibility = View.GONE
        tabTransactions.visibility = View.GONE
        tabWebhook.visibility = View.GONE
        tabSystem.visibility = View.GONE

        screenConnectedDevices.alpha = 0f
        screenConnectedDevices.visibility = View.VISIBLE
        screenConnectedDevices.animate().alpha(1f).setDuration(140L).start()
        updateConnectedDevicesListUi()
    }

    private fun closeConnectedDevicesScreen() {
        if (!isConnectedDevicesOpen) return
        isConnectedDevicesOpen = false
        connectedBackCallback.isEnabled = false
        screenConnectedDevices.animate().cancel()
        screenConnectedDevices.visibility = View.GONE
        topHeader.visibility = View.VISIBLE
        topHeaderDivider.visibility = View.VISIBLE
        showTab(bottomNav.selectedItemId)
    }

    private fun showRenameDeviceDialog(deviceId: String, currentName: String) {
        val input = EditText(this).apply {
            setText(currentName)
            setSelection(text.length)
            hint = getString(R.string.rename_device_hint)
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.rename_device_title)
            .setView(input)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val newName = input.text?.toString()?.trim().orEmpty()
                if (newName.isEmpty()) {
                    Toast.makeText(this, "Device name cannot be empty", Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                SharedTransactionsSync.renameDevice(this, deviceId, newName) { result ->
                    result.onSuccess {
                        updateSharedOwnerUiState()
                        loadDataAndRefreshList()
                        Toast.makeText(this, "Renamed to $newName", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "Rename failed", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun showChangeDeviceRoleDialog(device: ConnectedDeviceItem) {
        val options = arrayOf(
            getString(R.string.device_receive_view),
            getString(R.string.device_view_only)
        )
        var selectedIndex = if (device.role == "RELAY") 0 else 1
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_change_role_title)
            .setSingleChoiceItems(options, selectedIndex) { _, which ->
                selectedIndex = which
            }
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_save) { _, _ ->
                val newRole = if (selectedIndex == 0) "RELAY" else "VIEWER"
                if (newRole == device.role) return@setPositiveButton
                SharedTransactionsSync.updateDeviceRole(device, newRole) { result ->
                    result.onSuccess {
                        val label = options[selectedIndex]
                        Toast.makeText(
                            this,
                            getString(R.string.role_changed_toast_fmt, device.deviceName, label),
                            Toast.LENGTH_SHORT
                        ).show()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "Failed to update role", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun confirmRemoveDevice(device: ConnectedDeviceItem) {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_remove_device_title)
            .setMessage(getString(R.string.dialog_remove_device_message, device.deviceName))
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_remove_device) { _, _ ->
                SharedTransactionsSync.removeDevice(device) { result ->
                    result.onSuccess {
                        Toast.makeText(this, "Device removed", Toast.LENGTH_SHORT).show()
                    }.onFailure { err ->
                        Toast.makeText(this, err.message ?: "Failed to remove device", Toast.LENGTH_LONG).show()
                    }
                }
            }
            .show()
    }

    private fun saveAndActivateWebhook() {
        val url = etUrl.text.toString().trim()
        val secret = etSecret.text.toString().trim()

        if (!WebhookSender.isValidWebhookUrl(url)) {
            tvWebhookUrlError.setText(R.string.error_invalid_https_url)
            tvWebhookUrlError.visibility = View.VISIBLE
            return
        }
        tvWebhookUrlError.visibility = View.GONE

        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                SecurePrefs.saveConfig(this@MainActivity, url, secret)
            }
            cachedWebhookUrl = url
            startKeepAliveServiceSafely()
            checkPermissionsAndServiceStatus()
            WebhookSender.flushQueue(this@MainActivity)
            Toast.makeText(this@MainActivity, "Saved securely & activated", Toast.LENGTH_SHORT).show()
        }
    }

    private fun confirmClearLogs() {
        MaterialAlertDialogBuilder(this)
            .setTitle("Clear Transaction History")
            .setMessage("Delete all queued and historical webhook logs from this device?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Clear") { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        TransactionQueueDb.getInstance(this@MainActivity).clearAll()
                    }
                    loadDataAndRefreshList()
                    Toast.makeText(this@MainActivity, "Cleared", Toast.LENGTH_SHORT).show()
                }
            }
            .show()
    }

    private fun startQrConfigScan() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        suppressNextBackgroundLock = true
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val raw = barcode.rawValue
                val imported = ConfigQrParser.parse(raw)
                if (imported == null) {
                    showManualConfigImportDialog()
                    Toast.makeText(
                        this,
                        "QR does not contain a valid PayHook HTTPS config",
                        Toast.LENGTH_LONG
                    ).show()
                } else {
                    applyImportedConfig(imported)
                }
            }
            .addOnFailureListener {
                showManualConfigImportDialog()
            }
    }

    private fun showManualConfigImportDialog() {
        val input = EditText(this).apply {
            hint = """{"url":"https://...","secret":"..."}"""
            setPadding(48, 32, 48, 32)
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Import Config Payload")
            .setMessage("Paste your PayHook QR JSON or payhook:// config link:")
            .setView(input)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Import") { _, _ ->
                val imported = ConfigQrParser.parse(input.text?.toString())
                if (imported == null) {
                    Toast.makeText(this, "Invalid config payload", Toast.LENGTH_SHORT).show()
                } else {
                    applyImportedConfig(imported)
                }
            }
            .show()
    }

    private fun applyImportedConfig(imported: ImportedWebhookConfig) {
        etUrl.setText(imported.url)
        if (!imported.secret.isNullOrBlank()) {
            etSecret.setText(imported.secret)
        }
        tvWebhookUrlError.visibility = View.GONE
        Toast.makeText(this, "Config imported — tap Save", Toast.LENGTH_SHORT).show()
    }

    private fun showExportFormatDialog() {
        val toExport = TransactionFilter.apply(
            cachedTransactions,
            activeFilterMode,
            activeSearchQuery,
            SecurePrefs.getDeviceId(this)
        )
        if (toExport.isEmpty()) {
            Toast.makeText(this, "No transactions to export", Toast.LENGTH_SHORT).show()
            return
        }
        val options = arrayOf("Export as CSV (${toExport.size} rows)", "Export as JSON (${toExport.size} rows)")
        MaterialAlertDialogBuilder(this)
            .setTitle("Export Transactions")
            .setItems(options) { _, which ->
                val asCsv = (which == 0)
                lifecycleScope.launch {
                    try {
                        val uri = withContext(Dispatchers.IO) {
                            TransactionLogExporter.writeExportFile(this@MainActivity, toExport, asCsv)
                        }
                        val shareIntent = Intent(Intent.ACTION_SEND).apply {
                            type = if (asCsv) "text/csv" else "application/json"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "PayHook Transactions Export")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        suppressNextBackgroundLock = true
                        startActivity(Intent.createChooser(shareIntent, "Export PayHook Logs"))
                    } catch (e: Exception) {
                        Toast.makeText(
                            this@MainActivity,
                            "Export failed: ${e.javaClass.simpleName}",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }
            }
            .show()
    }

    private fun canDeviceAuthenticate(): Boolean {
        val manager = BiometricManager.from(this)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            @Suppress("DEPRECATION")
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }
        return manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun isBiometricAvailable(): Boolean {
        val manager = BiometricManager.from(this)
        val authenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        } else {
            @Suppress("DEPRECATION")
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
        return manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun isFaceUnlockAvailable(): Boolean {
        val hasFaceFeature = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            packageManager.hasSystemFeature(PackageManager.FEATURE_FACE)
        } else {
            packageManager.hasSystemFeature("android.hardware.biometrics.face")
        }
        return hasFaceFeature && isBiometricAvailable()
    }

    private fun configureLockOverlayOptions() {
        val bioReady = isBiometricAvailable()
        val faceReady = isFaceUnlockAvailable()
        btnUnlock.visibility = if (bioReady) View.VISIBLE else View.GONE
        btnUnlockFace.visibility = if (faceReady) View.VISIBLE else View.GONE
        btnUnlockPin.visibility = View.VISIBLE
    }

    private fun enforceBiometricLockIfEnabled() {
        if (!prefsLoaded) return
        val lockEnabled = SecurePrefs.isBiometricLockEnabled(this)
        val shouldRelock = shouldRelockAfterBackground(
            lockEnabled = lockEnabled,
            isUnlockedThisSession = isUnlockedThisSession,
            lastBackgroundedElapsedMs = lastBackgroundedElapsedMs,
            nowElapsedMs = SystemClock.elapsedRealtime()
        )
        if (!shouldRelock) {
            lastBackgroundedElapsedMs = 0L
            lockOverlay.visibility = View.GONE
            return
        }
        isUnlockedThisSession = false
        lastBackgroundedElapsedMs = 0L
        configureLockOverlayOptions()
        lockOverlay.visibility = View.VISIBLE
        if (!isAuthPromptShowing) {
            lockOverlay.post {
                if (!isFinishing && !isDestroyed && !isUnlockedThisSession && !isAuthPromptShowing) {
                    promptBiometricUnlock(UnlockMode.BIOMETRIC, forceRestart = false)
                }
            }
        }
    }

    private fun ensureBiometricPrompt(): BiometricPrompt {
        biometricPrompt?.let { return it }
        val executor = ContextCompat.getMainExecutor(this)
        return BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    isAuthPromptShowing = false
                    isUnlockedThisSession = true
                    lastBackgroundedElapsedMs = 0L
                    lockOverlay.visibility = View.GONE
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isAuthPromptShowing = false
                    if (errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON && activeUnlockMode != UnlockMode.PIN) {
                        lockOverlay.post {
                            promptBiometricUnlock(UnlockMode.PIN, forceRestart = true)
                        }
                        return
                    }
                    when (errorCode) {
                        BiometricPrompt.ERROR_USER_CANCELED,
                        BiometricPrompt.ERROR_CANCELED -> Unit
                        BiometricPrompt.ERROR_NO_BIOMETRICS,
                        BiometricPrompt.ERROR_HW_UNAVAILABLE,
                        BiometricPrompt.ERROR_LOCKOUT,
                        BiometricPrompt.ERROR_LOCKOUT_PERMANENT -> {
                            Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show()
                            if (activeUnlockMode != UnlockMode.PIN && canDeviceAuthenticate()) {
                                lockOverlay.post {
                                    promptBiometricUnlock(UnlockMode.PIN, forceRestart = true)
                                }
                            }
                        }
                        else -> {
                            if (errString.isNotBlank()) {
                                Toast.makeText(this@MainActivity, errString, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                override fun onAuthenticationFailed() {}
            }
        ).also { biometricPrompt = it }
    }

    private fun promptBiometricUnlock(mode: UnlockMode, forceRestart: Boolean = false) {
        if (isFinishing || isDestroyed || supportFragmentManager.isStateSaved) return
        if (isAuthPromptShowing) {
            if (!forceRestart) return
            try {
                biometricPrompt?.cancelAuthentication()
            } catch (_: Exception) {
            }
            isAuthPromptShowing = false
        }
        if (!canDeviceAuthenticate()) {
            SecurePrefs.setBiometricLockEnabled(this, enabled = false)
            isBindingSwitches = true
            switchBiometricLock.isChecked = false
            isBindingSwitches = false
            isUnlockedThisSession = true
            lastBackgroundedElapsedMs = 0L
            lockOverlay.visibility = View.GONE
            return
        }

        val biometricReady = isBiometricAvailable()
        if (mode == UnlockMode.FACE && !biometricReady) {
            Toast.makeText(
                this,
                "Face unlock is unavailable for apps on this device. Using phone PIN.",
                Toast.LENGTH_LONG
            ).show()
        }
        val resolvedMode = if (mode != UnlockMode.PIN && !biometricReady) {
            UnlockMode.PIN
        } else {
            mode
        }
        activeUnlockMode = resolvedMode

        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.lock_title))
            .setSubtitle(getString(R.string.lock_subtitle))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (resolvedMode) {
                UnlockMode.PIN -> {
                    infoBuilder.setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                }
                UnlockMode.FACE -> {
                    infoBuilder
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                        .setConfirmationRequired(false)
                        .setNegativeButtonText(getString(R.string.btn_unlock_pin))
                }
                UnlockMode.BIOMETRIC -> {
                    infoBuilder
                        .setAllowedAuthenticators(BiometricManager.Authenticators.BIOMETRIC_WEAK)
                        .setConfirmationRequired(false)
                        .setNegativeButtonText(getString(R.string.btn_unlock_pin))
                }
            }
        } else {
            if (resolvedMode == UnlockMode.PIN) {
                @Suppress("DEPRECATION")
                infoBuilder.setDeviceCredentialAllowed(true)
            } else {
                infoBuilder
                    .setConfirmationRequired(false)
                    .setNegativeButtonText(getString(R.string.btn_unlock_pin))
            }
        }

        try {
            val prompt = ensureBiometricPrompt()
            isAuthPromptShowing = true
            prompt.authenticate(infoBuilder.build())
        } catch (e: Exception) {
            isAuthPromptShowing = false
            Toast.makeText(
                this,
                e.message ?: "Unable to start biometric unlock",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    private fun applyPermissionRowState(
        granted: Boolean,
        icon: ImageView,
        actionBadge: TextView,
        missingActionTextRes: Int
    ) {
        if (granted) {
            icon.setImageResource(R.drawable.ic_check_circle)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.status_ok))
            actionBadge.setText(R.string.perm_status_ok)
            actionBadge.setBackgroundResource(R.drawable.bg_status_sent)
            actionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_sent_text))
        } else {
            icon.setImageResource(R.drawable.ic_warning)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.status_error_text))
            actionBadge.setText(missingActionTextRes)
            actionBadge.setBackgroundResource(R.drawable.bg_status_failed)
            actionBadge.setTextColor(ContextCompat.getColor(this, R.color.status_failed_text))
        }
    }

    private fun isNotificationAccessGranted(): Boolean {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        return (flat != null) && flat.contains(packageName)
    }

    private fun startKeepAliveServiceSafely() {
        try {
            ContextCompat.startForegroundService(
                this,
                Intent(this, KeepAliveService::class.java)
            )
        } catch (_: Exception) {
        }
    }

    private fun confirmDisableWebhook() {
        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_disable_webhook_title)
            .setMessage(R.string.dialog_disable_webhook_message)
            .setNegativeButton(android.R.string.cancel, null)
            .setPositiveButton(R.string.btn_clear_confirm) { _, _ ->
                lifecycleScope.launch {
                    withContext(Dispatchers.IO) {
                        SecurePrefs.saveConfig(this@MainActivity, "", "")
                    }
                    etUrl.setText("")
                    etSecret.setText("")
                    tvWebhookUrlError.visibility = View.GONE
                    layoutTestResult.visibility = View.GONE
                    cachedWebhookUrl = ""
                    isWebhookConfigured = false
                    checkPermissionsAndServiceStatus()
                    loadDataAndRefreshList()
                    Toast.makeText(
                        this@MainActivity,
                        "Webhook removed — local capture continues",
                        Toast.LENGTH_SHORT
                    ).show()
                }
            }
            .show()
    }

    private fun extractWebhookHost(): String {
        if (!isWebhookConfigured || cachedWebhookUrl.isBlank()) return ""
        return try {
            cachedWebhookUrl.toUri().host?.takeIf { it.isNotBlank() } ?: cachedWebhookUrl
        } catch (_: Exception) {
            cachedWebhookUrl
        }
    }

    private fun updateWebhookTabStatusUi(configured: Boolean, stats: TransactionStats = cachedStats) {
        if (configured) {
            tvWebhookHost.text = extractWebhookHost()
            btnDisableWebhook.visibility = View.VISIBLE

            val deliveredTotal = stats.sent + stats.failed
            val rateText = if (deliveredTotal > 0) {
                val pct = (stats.sent * 100.0) / deliveredTotal
                "${"%.1f".format(Locale.US, pct)}%"
            } else {
                getString(R.string.webhook_delivery_ready)
            }
            tvWebhookDeliveryRate.text = rateText
            tvWebhookDeliveryCounts.text = if (stats.sent + stats.failed > 0) {
                getString(R.string.webhook_delivery_counts_fmt, stats.sent, stats.failed)
            } else {
                getString(R.string.webhook_speed_instant)
            }
        } else {
            tvWebhookDeliveryRate.setText(R.string.webhook_delivery_local)
            tvWebhookHost.setText(R.string.webhook_not_configured)
            tvWebhookDeliveryCounts.setText(R.string.webhook_speed_instant)
            btnDisableWebhook.visibility = View.GONE
        }
    }

    private fun activeDeviceCount(): Int {
        val activeRemote = cachedConnectedDevices.count { it.status != "REVOKED" }
        return maxOf(1, activeRemote)
    }

    private fun syncListenerSwitchesAndStatus(notifGranted: Boolean) {
        val canListen = SecurePrefs.canListenForPayments(this)
        val paused = SecurePrefs.isListenerPaused(this)
        isBindingSwitches = true
        switchListener.isChecked = canListen && notifGranted && !paused
        switchSettingsListener.isChecked = canListen && notifGranted && !paused
        isBindingSwitches = false

        if (!canListen) {
            val mutedColor = MaterialColors.getColor(
                tvListenerStatus,
                com.google.android.material.R.attr.colorOnSurfaceVariant
            )
            switchListener.visibility = View.GONE
            tvListenerStatus.setText(R.string.listener_view_only)
            tvListenerStatus.setTextColor(mutedColor)
            cardSetupBanner.visibility = View.GONE
            cardHomeSetupBanner.visibility = View.GONE
            return
        }

        switchListener.visibility = View.VISIBLE

        when {
            !notifGranted -> {
                val warnColor = ContextCompat.getColor(this, R.color.status_warn)
                tvListenerStatus.setText(R.string.listener_setup)
                tvListenerStatus.setTextColor(warnColor)
                cardSetupBanner.visibility = View.VISIBLE
                cardHomeSetupBanner.visibility = View.VISIBLE
                tvSetupBannerTitle.setText(R.string.setup_banner_title)
            }
            paused -> {
                val mutedColor = MaterialColors.getColor(
                    tvListenerStatus,
                    com.google.android.material.R.attr.colorOnSurfaceVariant
                )
                tvListenerStatus.setText(R.string.listener_paused)
                tvListenerStatus.setTextColor(mutedColor)
                cardSetupBanner.visibility = View.GONE
                cardHomeSetupBanner.visibility = View.GONE
            }
            else -> {
                val okDotColor = ContextCompat.getColor(this, R.color.status_ok)
                tvListenerStatus.setText(R.string.listener_on)
                tvListenerStatus.setTextColor(okDotColor)
                cardSetupBanner.visibility = View.GONE
                cardHomeSetupBanner.visibility = View.GONE
            }
        }
    }

    private fun checkPermissionsAndServiceStatus() {
        val canListen = SecurePrefs.canListenForPayments(this)
        val canConfigureWebhooks = SecurePrefs.canConfigureWebhooks(this)

        cardSettingsWebhook.visibility = if (canConfigureWebhooks) View.VISIBLE else View.GONE
        cardPairedWebhookNotice.visibility = if (canConfigureWebhooks) View.GONE else View.VISIBLE
        if (!canConfigureWebhooks) {
            tvPairedNoticeTitle.setText(R.string.paired_webhook_managed_title)
            tvPairedNoticeDesc.setText(
                if (canListen) R.string.paired_webhook_managed_desc else R.string.paired_viewer_managed_desc
            )
        }

        val alertsVis = if (canListen) View.VISIBLE else View.GONE
        rowSettingsUpiAlerts.visibility = alertsVis
        divSettingsUpiSms.visibility = alertsVis
        rowSettingsBankSms.visibility = alertsVis
        divSettingsSmsSpoof.visibility = alertsVis
        rowSettingsSmsAntiSpoof.visibility = alertsVis
        divSettingsSpoofBio.visibility = alertsVis

        val notifGranted = isNotificationAccessGranted()
        applyPermissionRowState(
            granted = notifGranted,
            icon = ivNotifIcon,
            actionBadge = tvNotifActionBadge,
            missingActionTextRes = R.string.btn_grant
        )

        val smsGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED
        applyPermissionRowState(
            granted = smsGranted,
            icon = ivSmsIcon,
            actionBadge = tvSmsActionBadge,
            missingActionTextRes = R.string.btn_grant
        )

        val pm = getSystemService(POWER_SERVICE) as PowerManager
        val batteryIgnored = pm.isIgnoringBatteryOptimizations(packageName)
        applyPermissionRowState(
            granted = batteryIgnored,
            icon = ivBatteryIcon,
            actionBadge = tvBatteryActionBadge,
            missingActionTextRes = R.string.btn_fix
        )

        if (!canListen) {
            cardSystemReadiness.visibility = View.GONE
            try {
                stopService(Intent(this, KeepAliveService::class.java))
            } catch (_: Exception) {
            }
        } else {
            val showNotif = !notifGranted
            val showSms = !smsGranted
            val showBattery = !batteryIgnored
            rowNotifPermission.visibility = if (showNotif) View.VISIBLE else View.GONE
            rowSmsPermission.visibility = if (showSms) View.VISIBLE else View.GONE
            rowBatteryPermission.visibility = if (showBattery) View.VISIBLE else View.GONE
            divPermNotifSms.visibility = if (showNotif && (showSms || showBattery)) View.VISIBLE else View.GONE
            divPermSmsBattery.visibility = if (showSms && showBattery) View.VISIBLE else View.GONE
            cardSystemReadiness.visibility = if (showNotif || showSms || showBattery) View.VISIBLE else View.GONE
        }

        syncListenerSwitchesAndStatus(notifGranted)

        lifecycleScope.launch {
            val savedUrl = if (canConfigureWebhooks) {
                withContext(Dispatchers.IO) {
                    SecurePrefs.getWebhookUrl(this@MainActivity)
                }
            } else {
                ""
            }
            val urlConfigured = canConfigureWebhooks && WebhookSender.isValidWebhookUrl(savedUrl)

            val webhookChanged = (isWebhookConfigured != urlConfigured) || (cachedWebhookUrl != savedUrl)
            cachedWebhookUrl = savedUrl
            isWebhookConfigured = urlConfigured

            updateWebhookTabStatusUi(urlConfigured, cachedStats)

            if (canListen && notifGranted) {
                startKeepAliveServiceSafely()
            }

            if (webhookChanged) {
                loadDataAndRefreshList()
            }
        }
    }

    private fun requestSmsPermissionsSafely() {
        val perms = arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        val allGranted = perms.all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
        if (allGranted) {
            checkPermissionsAndServiceStatus()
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
                    suppressNextBackgroundLock = true
                    smsPermissionLauncher.launch(perms)
                }
                .show()
        } else {
            suppressNextBackgroundLock = true
            smsPermissionLauncher.launch(perms)
        }
    }

    private fun sendTestWebhook() {
        if (!SecurePrefs.canConfigureWebhooks(this)) {
            Toast.makeText(this, "Only the owner device can test webhooks", Toast.LENGTH_SHORT).show()
            return
        }
        lifecycleScope.launch {
            val url = withContext(Dispatchers.IO) {
                SecurePrefs.getWebhookUrl(this@MainActivity)
            }
            if (!WebhookSender.isValidWebhookUrl(url)) {
                Toast.makeText(
                    this@MainActivity,
                    "Save a valid HTTPS Webhook URL first",
                    Toast.LENGTH_LONG
                ).show()
                bottomNav.selectedItemId = R.id.nav_system
                return@launch
            }

            val randomAmount = (50..5000).random().toDouble()
            val randomUtr = "4123${(10000000..99999999).random()}"

            val testTx = TransactionData(
                sourceApp = "Paytm for Business",
                amount = randomAmount,
                senderName = "Demo Customer",
                upiRefNumber = randomUtr,
                transactionDateIso = Instant.now().truncatedTo(ChronoUnit.SECONDS).toString(),
                title = "Payment Received",
                rawMessage = "Received Rs. ${"%.2f".format(Locale.US, randomAmount)} from Demo Customer via UPI Ref $randomUtr",
                deviceName = SecurePrefs.getDeviceName(this@MainActivity),
                deviceId = SecurePrefs.getDeviceId(this@MainActivity)
            )

            WebhookSender.sendTransaction(this@MainActivity, testTx)
            val formatted = amountFormat.format(randomAmount)
            layoutTestResult.visibility = View.VISIBLE
            tvTestResult.text = getString(R.string.webhook_test_sent_fmt, formatted)
            Toast.makeText(this@MainActivity, "Sent test ₹$formatted", Toast.LENGTH_SHORT).show()
        }
    }

    private fun startOfTodayMillis(): Long {
        val cal = java.util.Calendar.getInstance()
        cal.set(java.util.Calendar.HOUR_OF_DAY, 0)
        cal.set(java.util.Calendar.MINUTE, 0)
        cal.set(java.util.Calendar.SECOND, 0)
        cal.set(java.util.Calendar.MILLISECOND, 0)
        return cal.timeInMillis
    }

    private fun loadDataAndRefreshList() {
        lifecycleScope.launch {
            val (transactions, stats) = withContext(Dispatchers.IO) {
                val db = TransactionQueueDb.getInstance(this@MainActivity)
                db.getAllTransactions() to db.getStats()
            }

            cachedTransactions = transactions
            cachedStats = stats

            val isViewer = SecurePrefs.isPairedViewerDevice(this@MainActivity)
            val isOwner = SharedTransactionsSync.isOwnerAuthenticated()
            val deviceCount = if (isOwner) activeDeviceCount() else 1
            val myDeviceId = SecurePrefs.getDeviceId(this@MainActivity)

            val todayStart = startOfTodayMillis()
            val sharedToday = cachedSharedTransactions.filter { it.createdAt >= todayStart }
            val heroAmount = if (isViewer) sharedToday.sumOf { it.amount } else stats.todayAmount
            val heroCount = if (isViewer) sharedToday.size else stats.todayCount

            // Transactions Hero
            tvSummaryTotalAmount.text = getString(
                R.string.tx_amount_fmt,
                amountFormat.format(heroAmount)
            )
            tvSummaryStat1.text = getString(R.string.summary_received_fmt, heroCount)

            val neutralColor = MaterialColors.getColor(
                tvSummaryStat2,
                com.google.android.material.R.attr.colorOnSurface
            )

            if (isWebhookConfigured) {
                tvSummaryStat2Label.setText(R.string.summary_webhook_relay_label)
                tvSummaryStat2.text = getString(R.string.summary_relay_split_fmt, stats.sent, stats.pending)
                tvSummaryStat2.setTextColor(
                    when {
                        stats.failed > 0 -> ContextCompat.getColor(this@MainActivity, R.color.status_error_text)
                        stats.pending > 0 -> ContextCompat.getColor(this@MainActivity, R.color.status_warn)
                        else -> neutralColor
                    }
                )
            } else {
                tvSummaryStat2Label.setText(R.string.summary_live_device_sync_label)
                tvSummaryStat2.text = when {
                    !isOwner && SecurePrefs.isPairedUserDevice(this@MainActivity) ->
                        getString(R.string.devices_paired_store)
                    deviceCount <= 1 ->
                        getString(R.string.summary_synced_one_device)
                    else ->
                        getString(R.string.summary_synced_devices_fmt, deviceCount)
                }
                tvSummaryStat2.setTextColor(neutralColor)
            }

            val thisDeviceCount = transactions.count {
                it.deviceId.isNullOrBlank() || it.deviceId == myDeviceId
            }
            chipAll.text = getString(R.string.filter_all_count, transactions.size)
            chipThisDevice.text = getString(R.string.filter_this_device_count, thisDeviceCount)

            val sentCount = transactions.count {
                it.status == TransactionQueueDb.STATUS_SENT ||
                    (!isWebhookConfigured && it.status == TransactionQueueDb.STATUS_CAPTURED)
            }
            val failedCount = transactions.count {
                it.status == TransactionQueueDb.STATUS_FAILED ||
                    (isWebhookConfigured && it.status == TransactionQueueDb.STATUS_PENDING)
            }
            chipWhAll.text = getString(R.string.filter_all_count, transactions.size)
            chipWhSent.text = getString(R.string.filter_sent_count, sentCount)
            chipWhFailed.text = getString(R.string.filter_failed_count, failedCount)

            updateHomeTabUi(transactions, stats, deviceCount, heroAmount, heroCount)
            updateWebhookTabStatusUi(isWebhookConfigured, stats)
            renderFilteredTransactions()
            renderWebhookLogs()
        }
    }

    private fun updateHomeTabUi(
        transactions: List<TransactionRecord>,
        stats: TransactionStats,
        deviceCount: Int,
        heroAmount: Double = stats.todayAmount,
        heroCount: Int = stats.todayCount
    ) {
        val isViewer = SecurePrefs.isPairedViewerDevice(this)
        val isOwner = SharedTransactionsSync.isOwnerAuthenticated()
        tvHomeCollectionAmount.text = getString(
            R.string.tx_amount_fmt,
            amountFormat.format(heroAmount)
        )
        tvHomePaymentsCount.text = if (heroCount == 1) {
            getString(R.string.summary_payment_singular)
        } else {
            getString(R.string.summary_payments_count_fmt, heroCount)
        }

        val latestTime = if (isViewer) {
            cachedSharedTransactions.firstOrNull()?.createdAt
        } else {
            transactions.firstOrNull()?.createdAt
        }
        tvHomeLastPayment.text = if (latestTime != null) {
            getString(R.string.home_last_payment_fmt, timeFormat.format(Date(latestTime)))
        } else {
            getString(R.string.home_no_payments_today)
        }

        // Website alerts card
        if (!isWebhookConfigured) {
            tvHomeWebsiteAlertsSub.setText(R.string.home_local_only)
        } else {
            tvHomeWebsiteAlertsSub.text = getString(
                R.string.home_sent_of_total_fmt,
                stats.sent,
                stats.total
            )
        }

        // Device sync card
        tvHomeDeviceSyncSub.text = when {
            !isOwner && SecurePrefs.isPairedUserDevice(this) ->
                getString(R.string.devices_paired_store)
            deviceCount == 1 ->
                getString(R.string.home_one_phone_active)
            else ->
                getString(R.string.home_phones_active_fmt, deviceCount)
        }

        // Recent payments passbook (top 3 unified items)
        llHomeRecentList.removeAllViews()
        val inflater = LayoutInflater.from(this)
        val fallbackDevice = SecurePrefs.getDeviceName(this)
        val outlineColor = MaterialColors.getColor(
            llHomeRecentList,
            com.google.android.material.R.attr.colorOutlineVariant
        )

        if (isViewer) {
            val recentShared = cachedSharedTransactions.take(3)
            if (recentShared.isEmpty()) {
                tvHomeRecentEmpty.visibility = View.VISIBLE
            } else {
                tvHomeRecentEmpty.visibility = View.GONE
                recentShared.forEachIndexed { index, item ->
                    val row = inflater.inflate(R.layout.item_home_recent_payment, llHomeRecentList, false)
                    val tvSender = row.findViewById<TextView>(R.id.tvRecentSender)
                    val tvMeta = row.findViewById<TextView>(R.id.tvRecentMeta)
                    val tvAmount = row.findViewById<TextView>(R.id.tvRecentAmount)

                    tvSender.text = item.senderName.ifBlank { "Unknown" }
                    val devName = item.deviceName?.takeIf { it.isNotBlank() } ?: fallbackDevice
                    tvMeta.text = getString(
                        R.string.tx_subtitle_fmt,
                        timeFormat.format(Date(item.createdAt)),
                        devName
                    )
                    tvAmount.text = getString(R.string.home_amount_credit_fmt, amountFormat.format(item.amount))
                    row.setOnClickListener { showSharedTransactionDetails(item) }
                    llHomeRecentList.addView(row)

                    if (index < recentShared.lastIndex) {
                        val dividerHeightPx = (resources.displayMetrics.density).toInt().coerceAtLeast(1)
                        val divider = MaterialDivider(this).apply {
                            dividerColor = outlineColor
                            layoutParams = LinearLayout.LayoutParams(
                                LinearLayout.LayoutParams.MATCH_PARENT,
                                dividerHeightPx
                            )
                        }
                        llHomeRecentList.addView(divider)
                    }
                }
            }
            return
        }

        val recent = transactions.take(3)
        if (recent.isEmpty()) {
            tvHomeRecentEmpty.visibility = View.VISIBLE
        } else {
            tvHomeRecentEmpty.visibility = View.GONE
            recent.forEachIndexed { index, tx ->
                val row = inflater.inflate(R.layout.item_home_recent_payment, llHomeRecentList, false)
                val tvSender = row.findViewById<TextView>(R.id.tvRecentSender)
                val tvMeta = row.findViewById<TextView>(R.id.tvRecentMeta)
                val tvAmount = row.findViewById<TextView>(R.id.tvRecentAmount)

                tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
                val devName = tx.deviceName?.takeIf { it.isNotBlank() } ?: fallbackDevice
                tvMeta.text = getString(
                    R.string.tx_subtitle_fmt,
                    timeFormat.format(Date(tx.createdAt)),
                    devName
                )
                tvAmount.text = tx.amount?.let {
                    getString(R.string.home_amount_credit_fmt, amountFormat.format(it))
                } ?: "N/A"
                row.setOnClickListener { showTransactionDetails(tx) }
                llHomeRecentList.addView(row)

                if (index < recent.lastIndex) {
                    val dividerHeightPx = (resources.displayMetrics.density).toInt().coerceAtLeast(1)
                    val divider = MaterialDivider(this).apply {
                        dividerColor = outlineColor
                        layoutParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.MATCH_PARENT,
                            dividerHeightPx
                        )
                    }
                    llHomeRecentList.addView(divider)
                }
            }
        }
    }

    private fun renderFilteredTransactions() {
        if (isSharedFeedFilterSelected) {
            if (rvTransactions.adapter !== sharedTransactionAdapter) {
                rvTransactions.adapter = sharedTransactionAdapter
            }
            val query = activeSearchQuery.trim().lowercase(Locale.ROOT)
            val filteredShared = if (query.isEmpty()) {
                cachedSharedTransactions
            } else {
                cachedSharedTransactions.filter { item ->
                    val amountPlain = "%.2f".format(Locale.US, item.amount)
                    val amountCompact = if (item.amount % 1.0 == 0.0) item.amount.toLong().toString() else amountPlain
                    item.senderName.lowercase(Locale.ROOT).contains(query) ||
                        item.upiRefNumber.orEmpty().lowercase(Locale.ROOT).contains(query) ||
                        item.matchedOrder.orEmpty().lowercase(Locale.ROOT).contains(query) ||
                        item.deviceName.orEmpty().lowercase(Locale.ROOT).contains(query) ||
                        amountPlain.contains(query) ||
                        amountCompact.contains(query)
                }
            }
            btnEmptyTest.visibility = View.GONE
            if (filteredShared.isEmpty()) {
                rvTransactions.visibility = View.GONE
                layoutEmptyState.visibility = View.VISIBLE
                if (cachedSharedTransactions.isEmpty()) {
                    tvEmptyTitle.setText(R.string.shared_empty_title)
                    tvEmptyBody.setText(R.string.shared_empty_body)
                } else {
                    tvEmptyTitle.setText(R.string.empty_filtered_title)
                    tvEmptyBody.setText(R.string.empty_filtered_logs)
                }
                sharedTransactionAdapter.submitTransactions(emptyList())
            } else {
                layoutEmptyState.visibility = View.GONE
                rvTransactions.visibility = View.VISIBLE
                sharedTransactionAdapter.submitTransactions(filteredShared)
            }
            return
        }

        if (rvTransactions.adapter !== transactionAdapter) {
            rvTransactions.adapter = transactionAdapter
        }

        if (cachedTransactions.isEmpty()) {
            rvTransactions.visibility = View.GONE
            layoutEmptyState.visibility = View.VISIBLE
            tvEmptyTitle.setText(R.string.empty_title)
            tvEmptyBody.setText(R.string.empty_logs)
            btnEmptyTest.visibility = if (isWebhookConfigured) View.VISIBLE else View.GONE
            transactionAdapter.submitTransactions(emptyList(), isWebhookConfigured)
            return
        }

        val filtered = TransactionFilter.apply(
            cachedTransactions,
            activeFilterMode,
            activeSearchQuery,
            SecurePrefs.getDeviceId(this)
        )
        if (filtered.isEmpty()) {
            rvTransactions.visibility = View.GONE
            layoutEmptyState.visibility = View.VISIBLE
            tvEmptyTitle.setText(R.string.empty_filtered_title)
            tvEmptyBody.setText(R.string.empty_filtered_logs)
            btnEmptyTest.visibility = View.GONE
            transactionAdapter.submitTransactions(emptyList(), isWebhookConfigured)
            return
        }

        layoutEmptyState.visibility = View.GONE
        rvTransactions.visibility = View.VISIBLE
        transactionAdapter.submitTransactions(filtered, isWebhookConfigured)
    }

    private fun renderWebhookLogs() {
        val filtered = when (activeWebhookFilterMode) {
            WebhookFilterMode.ALL -> cachedTransactions
            WebhookFilterMode.SENT -> cachedTransactions.filter {
                it.status == TransactionQueueDb.STATUS_SENT ||
                    (!isWebhookConfigured && it.status == TransactionQueueDb.STATUS_CAPTURED)
            }
            WebhookFilterMode.FAILED -> cachedTransactions.filter {
                it.status == TransactionQueueDb.STATUS_FAILED ||
                    (isWebhookConfigured && it.status == TransactionQueueDb.STATUS_PENDING)
            }
        }

        if (filtered.isEmpty()) {
            rvWebhookLogs.visibility = View.GONE
            layoutWebhookEmpty.visibility = View.VISIBLE
            if (cachedTransactions.isEmpty()) {
                tvWebhookEmptyTitle.setText(R.string.webhooks_empty_title)
                tvWebhookEmptyBody.setText(R.string.webhooks_empty_body)
                btnOpenWebhookConfig.visibility =
                    if (!isWebhookConfigured && SecurePrefs.canConfigureWebhooks(this)) View.VISIBLE else View.GONE
            } else {
                tvWebhookEmptyTitle.setText(R.string.empty_filtered_title)
                tvWebhookEmptyBody.setText(R.string.empty_filtered_logs)
                btnOpenWebhookConfig.visibility = View.GONE
            }
            webhookLogAdapter.submitLogs(emptyList(), extractWebhookHost(), isWebhookConfigured)
            return
        }

        layoutWebhookEmpty.visibility = View.GONE
        rvWebhookLogs.visibility = View.VISIBLE
        webhookLogAdapter.submitLogs(filtered, extractWebhookHost(), isWebhookConfigured)
    }

    private fun showTransactionDetails(tx: TransactionRecord) {
        val dialog = BottomSheetDialog(this)
        val sheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_transaction, tabContainer, false)
        dialog.setContentView(sheetView)

        val tvAmount = sheetView.findViewById<TextView>(R.id.tvSheetAmount)
        val llStatusBadge = sheetView.findViewById<LinearLayout>(R.id.llSheetStatusBadge)
        val viewStatusDot = sheetView.findViewById<View>(R.id.viewSheetStatusDot)
        val tvStatus = sheetView.findViewById<TextView>(R.id.tvSheetStatus)
        val tvTime = sheetView.findViewById<TextView>(R.id.tvSheetTime)
        val tvSender = sheetView.findViewById<TextView>(R.id.tvSheetSender)
        val tvUtr = sheetView.findViewById<TextView>(R.id.tvSheetUtr)
        val btnCopyUtr = sheetView.findViewById<ImageButton>(R.id.btnCopyUtr)
        val tvDevice = sheetView.findViewById<TextView>(R.id.tvSheetSource)
        val rowOrder = sheetView.findViewById<LinearLayout>(R.id.rowSheetOrder)
        val tvOrder = sheetView.findViewById<TextView>(R.id.tvSheetOrder)
        val rowRetries = sheetView.findViewById<LinearLayout>(R.id.rowSheetRetries)
        val tvRetries = sheetView.findViewById<TextView>(R.id.tvSheetRetries)
        val rowError = sheetView.findViewById<LinearLayout>(R.id.rowSheetError)
        val tvError = sheetView.findViewById<TextView>(R.id.tvSheetError)
        val btnRetry = sheetView.findViewById<MaterialButton>(R.id.btnSheetRetry)
        val btnClose = sheetView.findViewById<MaterialButton>(R.id.btnSheetClose)

        tvAmount.text = tx.amount?.let {
            getString(R.string.tx_amount_fmt, amountFormat.format(it))
        } ?: "N/A"
        tvAmount.setTextColor(
            if (tx.amount != null) {
                MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurface)
            } else {
                MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurfaceVariant)
            }
        )
        tvTime.text = dateTimeFormat.format(Date(tx.createdAt))
        tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
        tvDevice.text = tx.deviceName?.takeIf { it.isNotBlank() } ?: SecurePrefs.getDeviceName(this)

        val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
        tvUtr.text = utr ?: "—"
        btnCopyUtr.visibility = if (utr != null) View.VISIBLE else View.GONE
        btnCopyUtr.setOnClickListener {
            if (utr != null) {
                copyUtrToClipboard(utr)
                Toast.makeText(this, "UTR copied", Toast.LENGTH_SHORT).show()
            }
        }

        val (statusText, bgRes, textColorRes, dotColorRes) = when {
            tx.status == TransactionQueueDb.STATUS_CAPTURED ||
                (!isWebhookConfigured && tx.status == TransactionQueueDb.STATUS_PENDING) ->
                Quad(getString(R.string.tx_status_captured), R.drawable.bg_status_sent, R.color.status_sent_text, R.color.status_ok)
            tx.status == TransactionQueueDb.STATUS_SENT ->
                Quad(getString(R.string.tx_status_sent), R.drawable.bg_status_sent, R.color.status_sent_text, R.color.status_ok)
            tx.status == TransactionQueueDb.STATUS_PENDING ->
                Quad(getString(R.string.tx_status_pending), R.drawable.bg_status_pending, R.color.status_pending_text, R.color.status_warn)
            else ->
                Quad(getString(R.string.tx_status_failed), R.drawable.bg_status_failed, R.color.status_failed_text, R.color.status_error_text)
        }
        llStatusBadge.setBackgroundResource(bgRes)
        tvStatus.text = statusText
        tvStatus.setTextColor(ContextCompat.getColor(this, textColorRes))
        viewStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, dotColorRes))

        if (!tx.matchedOrder.isNullOrBlank()) {
            rowOrder.visibility = View.VISIBLE
            tvOrder.text = getString(R.string.tx_order_fmt, tx.matchedOrder)
        }

        if (isWebhookConfigured && tx.retryCount > 0) {
            rowRetries.visibility = View.VISIBLE
            tvRetries.text = tx.retryCount.toString()
        }

        val hasRealWebhookError = !tx.lastError.isNullOrBlank() &&
            tx.lastError != "Webhook URL not configured" &&
            tx.status != TransactionQueueDb.STATUS_CAPTURED
        if (hasRealWebhookError) {
            rowError.visibility = View.VISIBLE
            tvError.text = tx.lastError
        }

        if (isWebhookConfigured &&
            (tx.status == TransactionQueueDb.STATUS_PENDING || tx.status == TransactionQueueDb.STATUS_FAILED)
        ) {
            btnRetry.visibility = View.VISIBLE
            btnRetry.setOnClickListener {
                WebhookSender.retryFailed(this)
                Toast.makeText(this, "Retrying webhook…", Toast.LENGTH_SHORT).show()
                dialog.dismiss()
            }
        }

        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private data class Quad<A, B, C, D>(val first: A, val second: B, val third: C, val fourth: D)

    private fun initSharedFeed() {
        SharedTransactionsSync.ensureViewerSignedIn { ready ->
            updateSharedOwnerUiState()
            if (ready) {
                if (updateObserver == null) {
                    updateObserver = AppUpdateManager.observeUpdates(this) { info ->
                        handleAppUpdateInfo(info)
                    }
                }
                SharedTransactionsSync.registerOrUpdateCurrentDevice(this) {
                    runOnUiThread {
                        restartEcosystemObservers()
                        updateSharedOwnerUiState()
                        checkPermissionsAndServiceStatus()
                        loadDataAndRefreshList()
                    }
                }
                restartEcosystemObservers()
            }
        }
    }

    private fun handleAppUpdateInfo(info: AppUpdateInfo?) {
        availableUpdate = info
        renderUpdateBanner()
    }

    private fun renderUpdateBanner() {
        val info = availableUpdate
        val installedVc = AppUpdateManager.getInstalledVersionCode(this)
        val mandatory = info != null && AppUpdateManager.isMandatoryUpdate(installedVc, info)
        if (info == null || (!mandatory && dismissedUpdateVersionCode == info.latestVersionCode)) {
            cardHomeUpdateBanner.visibility = View.GONE
            return
        }

        cardHomeUpdateBanner.visibility = View.VISIBLE
        btnHomeUpdateDismiss.visibility = if (mandatory) View.GONE else View.VISIBLE
        tvHomeUpdateTitle.text = getString(
            if (mandatory) R.string.update_required_fmt else R.string.update_available_fmt,
            info.latestVersionName
        )

        if (AppUpdateManager.isDownloading()) {
            progressHomeUpdate.visibility = View.VISIBLE
            btnHomeUpdateAction.isEnabled = false
            return
        }

        progressHomeUpdate.visibility = View.GONE
        btnHomeUpdateAction.isEnabled = true
        val cachedApk = AppUpdateManager.getVerifiedCachedApk(this, info)
        if (cachedApk != null) {
            tvHomeUpdateSubtitle.setText(R.string.update_ready_to_install)
            btnHomeUpdateAction.setText(R.string.btn_install_now)
        } else {
            tvHomeUpdateSubtitle.text = info.releaseNotes.ifBlank {
                getString(R.string.update_default_notes)
            }
            btnHomeUpdateAction.setText(R.string.btn_update_now)
        }
    }

    private fun startOrInstallUpdate(info: AppUpdateInfo) {
        if (!AppUpdateManager.canRequestPackageInstalls(this)) {
            pendingInstallAfterUnknownSources = true
            suppressNextBackgroundLock = true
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

        btnHomeUpdateAction.isEnabled = false
        progressHomeUpdate.visibility = View.VISIBLE
        progressHomeUpdate.isIndeterminate = false
        progressHomeUpdate.progress = 0
        tvHomeUpdateSubtitle.text = getString(R.string.update_downloading_fmt, 0)

        AppUpdateManager.downloadAndVerifyApk(
            context = this,
            info = info,
            onProgress = { pct ->
                if (isDestroyed || isFinishing) return@downloadAndVerifyApk
                progressHomeUpdate.progress = pct
                tvHomeUpdateSubtitle.text = if (pct >= 99) {
                    getString(R.string.update_verifying)
                } else {
                    getString(R.string.update_downloading_fmt, pct)
                }
            },
            onComplete = { result ->
                if (isDestroyed || isFinishing) return@downloadAndVerifyApk
                progressHomeUpdate.visibility = View.GONE
                btnHomeUpdateAction.isEnabled = true
                result.onSuccess { apkFile ->
                    btnHomeUpdateAction.setText(R.string.btn_install_now)
                    tvHomeUpdateSubtitle.setText(R.string.update_ready_to_install)
                    launchApkInstaller(apkFile)
                }.onFailure { err ->
                    btnHomeUpdateAction.setText(R.string.btn_retry_update)
                    tvHomeUpdateSubtitle.text = err.message ?: getString(R.string.update_failed_retry)
                    Toast.makeText(
                        this,
                        err.message ?: getString(R.string.update_failed_retry),
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        )
    }

    private fun launchApkInstaller(apkFile: java.io.File) {
        suppressNextBackgroundLock = true
        try {
            startActivity(AppUpdateManager.createInstallIntent(this, apkFile))
        } catch (e: Exception) {
            Toast.makeText(
                this,
                e.message ?: "Unable to launch package installer",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    private fun restartEcosystemObservers() {
        SharedTransactionsSync.removeObserver(sharedFeedObserver)
        SharedTransactionsSync.removeObserver(devicesObserver)
        sharedFeedObserver = null
        devicesObserver = null
        cachedSharedTransactions = emptyList()
        cachedConnectedDevices = emptyList()

        val activeOwnerUid = SharedTransactionsSync.getActiveEcosystemOwnerUid(this)
        if (activeOwnerUid.isNullOrBlank()) {
            updateConnectedDevicesListUi()
            renderSharedTransactions()
            return
        }

        sharedFeedObserver = SharedTransactionsSync.observeSharedTransactions(
            context = this,
            onData = { items ->
                cachedSharedTransactions = items
                renderSharedTransactions()
            },
            onError = { message ->
                if (isSharedFeedFilterSelected) {
                    tvEmptyTitle.setText(R.string.shared_error_title)
                    tvEmptyBody.text = message
                }
            }
        )
        devicesObserver = SharedTransactionsSync.observeDevices(
            context = this,
            onData = { devices ->
                handleRemoteDevicesUpdate(devices)
            },
            onError = { }
        )
    }

    private fun handleRemoteDevicesUpdate(devices: List<ConnectedDeviceItem>) {
        cachedConnectedDevices = devices
        val myId = SecurePrefs.getDeviceId(this)
        val isOwner = SharedTransactionsSync.isOwnerAuthenticated()
        val myRemote = devices.firstOrNull { it.deviceId == myId }

        if (!isOwner && SecurePrefs.isPairedUserDevice(this)) {
            val wasRevoked = (myRemote?.status == "REVOKED") ||
                (devices.isNotEmpty() && myRemote == null)
            if (wasRevoked) {
                SecurePrefs.clearPairing(this)
                restartEcosystemObservers()
                checkPermissionsAndServiceStatus()
                Toast.makeText(this, "This device was removed by the owner", Toast.LENGTH_LONG).show()
                return
            } else if (myRemote != null) {
                if (myRemote.role != SecurePrefs.getPairedDeviceRole(this)) {
                    SecurePrefs.setPairedDeviceRole(this, myRemote.role)
                    SecurePrefs.setSharedFeedPublishEnabled(this, myRemote.role == "RELAY")
                }
                if (myRemote.deviceName != SecurePrefs.getDeviceName(this)) {
                    SecurePrefs.setDeviceName(this, myRemote.deviceName)
                    lifecycleScope.launch(Dispatchers.IO) {
                        TransactionQueueDb.getInstance(this@MainActivity)
                            .updateDeviceNameForDeviceId(myId, myRemote.deviceName)
                        withContext(Dispatchers.Main) {
                            loadDataAndRefreshList()
                        }
                    }
                }
            }
        }

        updateConnectedDevicesListUi()
        updateSharedOwnerUiState()
        checkPermissionsAndServiceStatus()
        loadDataAndRefreshList()
    }

    private fun updateConnectedDevicesListUi() {
        val myId = SecurePrefs.getDeviceId(this)
        val isOwner = SharedTransactionsSync.isOwnerAuthenticated()
        val isPaired = SecurePrefs.isPairedUserDevice(this)

        if (!isOwner) {
            rvConnectedDevices.visibility = View.GONE
            connectedDeviceAdapter.submitDevices(emptyList(), false)
            tvSharedCountBadge.visibility = View.GONE
            tvAuthorizedDevicesTitle.setText(R.string.device_this_device_title)
            tvConnectedSummaryTitle.setText(
                if (isPaired) R.string.devices_paired_store else R.string.devices_one_active
            )
            tvSettingsDevicesSub.setText(
                if (isPaired) R.string.devices_paired_store else R.string.settings_devices_one
            )
            return
        }

        val activeDevices = cachedConnectedDevices.filter { it.status != "REVOKED" }
        val otherDevices = activeDevices.filter { it.deviceId != myId }

        if (otherDevices.isEmpty()) {
            rvConnectedDevices.visibility = View.GONE
            connectedDeviceAdapter.submitDevices(emptyList(), true)
        } else {
            rvConnectedDevices.visibility = View.VISIBLE
            connectedDeviceAdapter.submitDevices(otherDevices, true)
        }

        tvAuthorizedDevicesTitle.setText(R.string.authorized_devices_title)
        tvSharedCountBadge.visibility = View.VISIBLE
        val totalActive = maxOf(1, activeDevices.size)
        tvConnectedSummaryTitle.text = if (totalActive == 1) {
            getString(R.string.devices_one_active)
        } else {
            getString(R.string.devices_active_count_fmt, totalActive)
        }
        tvSharedCountBadge.text = if (totalActive == 1) {
            getString(R.string.status_device_singular)
        } else {
            getString(R.string.devices_count_badge_fmt, totalActive)
        }
        tvSettingsDevicesSub.text = if (totalActive == 1) {
            getString(R.string.settings_devices_one)
        } else {
            getString(R.string.settings_devices_synced_fmt, totalActive)
        }
    }

    private fun updateSharedOwnerUiState() {
        val isOwner = SharedTransactionsSync.isOwnerAuthenticated()
        val isRelay = SecurePrefs.isPairedRelayDevice(this)
        val isViewer = SecurePrefs.isPairedViewerDevice(this)
        val publishOn = SecurePrefs.isSharedFeedPublishEnabled(this)
        val deviceName = SecurePrefs.getDeviceName(this)

        tvThisDeviceName.text = deviceName

        if (isOwner) {
            val email = SharedTransactionsSync.currentOwnerEmail() ?: "Owner"
            val roleText = if (publishOn) {
                getString(R.string.shared_tab_owner_subtitle)
            } else {
                getString(R.string.shared_tab_owner_paused_subtitle)
            }

            btnPairDevice.setText(R.string.btn_pair_device)
            layoutOwnerAddDevice.visibility = View.VISIBLE
            layoutOwnerSignInForm.visibility = View.GONE

            tvOwnerAccountTitle.text = getString(R.string.shared_owner_signed_in_fmt, email)
            tvOwnerAccountDesc.setText(R.string.shared_owner_signed_in_desc)
            tvOwnerAccountAction.setText(R.string.btn_owner_sign_out)
            layoutSharedPublishToggle.visibility = View.VISIBLE
            divClearSharedFeed.visibility = View.VISIBLE
            rowClearSharedFeed.visibility = View.VISIBLE
            btnSharedSyncNow.visibility = View.VISIBLE

            tvThisDeviceRole.text = roleText
            tvThisDeviceAccess.setText(R.string.device_full_access)

            isBindingSwitches = true
            switchSharedPublish.isChecked = publishOn
            isBindingSwitches = false

            tvSharedRoleSubtitle.text = roleText
        } else {
            val pairedRole = SecurePrefs.getPairedDeviceRole(this)
            val roleText = when (pairedRole) {
                "RELAY" -> getString(R.string.shared_tab_relay_subtitle)
                else -> getString(R.string.shared_tab_viewer_subtitle)
            }
            val accessRes = if (isRelay) R.string.device_receive_view else R.string.device_view_only

            btnPairDevice.setText(R.string.btn_join_device)
            layoutOwnerAddDevice.visibility = View.GONE
            layoutOwnerSignInForm.visibility = View.VISIBLE

            tvOwnerAccountTitle.setText(R.string.shared_owner_signed_out)
            tvOwnerAccountDesc.setText(R.string.shared_owner_signed_out_desc)
            tvOwnerAccountAction.setText(R.string.btn_owner_connect)
            layoutSharedPublishToggle.visibility = if (isRelay) View.VISIBLE else View.GONE
            divClearSharedFeed.visibility = View.GONE
            rowClearSharedFeed.visibility = View.GONE
            btnSharedSyncNow.visibility = if (isRelay) View.VISIBLE else View.GONE

            tvThisDeviceRole.text = roleText
            tvThisDeviceAccess.setText(accessRes)

            if (isRelay) {
                isBindingSwitches = true
                switchSharedPublish.isChecked = publishOn
                isBindingSwitches = false
            }

            tvSharedRoleSubtitle.text = roleText
        }

        updateConnectedDevicesListUi()

        if (isViewer) {
            chipAll.visibility = View.GONE
            chipThisDevice.visibility = View.GONE
            chipShared.visibility = View.VISIBLE
            isSharedFeedFilterSelected = true
            chipGroupFilters.check(R.id.chipShared)
        } else {
            chipAll.visibility = View.VISIBLE
            chipThisDevice.visibility = View.VISIBLE
            val showSharedChip = isOwner || isRelay || cachedSharedTransactions.isNotEmpty()
            chipShared.visibility = if (showSharedChip) View.VISIBLE else View.GONE
            if (!showSharedChip && isSharedFeedFilterSelected) {
                isSharedFeedFilterSelected = false
                activeFilterMode = TransactionFilterMode.ALL
                chipGroupFilters.check(R.id.chipAll)
            }
        }
    }

    private fun renderSharedTransactions() {
        chipShared.text = getString(R.string.filter_shared_count, cachedSharedTransactions.size)

        val isOwner = SharedTransactionsSync.isOwnerAuthenticated()
        val isRelay = SecurePrefs.isPairedRelayDevice(this)
        val isViewer = SecurePrefs.isPairedViewerDevice(this)
        val showSharedChip = isViewer || isOwner || isRelay || cachedSharedTransactions.isNotEmpty()
        chipShared.visibility = if (showSharedChip) View.VISIBLE else View.GONE
        if (!showSharedChip && isSharedFeedFilterSelected) {
            isSharedFeedFilterSelected = false
            activeFilterMode = TransactionFilterMode.ALL
            chipGroupFilters.check(R.id.chipAll)
        }

        if (isViewer) {
            loadDataAndRefreshList()
        } else if (isSharedFeedFilterSelected) {
            renderFilteredTransactions()
        }
    }

    private fun submitOwnerAuth(email: String, password: String, createAccount: Boolean) {
        if (email.isBlank() || password.length < 6) {
            Toast.makeText(this, "Enter a valid email and 6+ character password", Toast.LENGTH_LONG).show()
            return
        }
        SharedTransactionsSync.signInOwner(this, email, password, createAccount) { result ->
            result.onSuccess { signedInEmail ->
                etInlineOwnerEmail.setText("")
                etInlineOwnerPassword.setText("")
                cardPairingDrawer.visibility = View.GONE
                restartEcosystemObservers()
                updateSharedOwnerUiState()
                checkPermissionsAndServiceStatus()
                loadDataAndRefreshList()
                Toast.makeText(this, "Owner connected ($signedInEmail)", Toast.LENGTH_SHORT).show()
            }.onFailure { err ->
                Toast.makeText(this, err.message ?: "Owner authentication failed", Toast.LENGTH_LONG).show()
            }
        }
    }

    private fun syncAllLocalToSharedFeed() {
        lifecycleScope.launch {
            val local = withContext(Dispatchers.IO) {
                TransactionQueueDb.getInstance(this@MainActivity).getAllTransactions(limit = 100)
            }
            SharedTransactionsSync.publishBatch(this@MainActivity, local) { result ->
                result.onSuccess { count ->
                    Toast.makeText(this@MainActivity, "Synced $count transactions", Toast.LENGTH_SHORT).show()
                }.onFailure { err ->
                    Toast.makeText(this@MainActivity, err.message ?: "Sync failed", Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    private fun showSharedTransactionDetails(item: SharedTransactionItem) {
        val dialog = BottomSheetDialog(this)
        val sheetView = LayoutInflater.from(this).inflate(R.layout.bottom_sheet_transaction, tabContainer, false)
        dialog.setContentView(sheetView)

        val tvAmount = sheetView.findViewById<TextView>(R.id.tvSheetAmount)
        val llStatusBadge = sheetView.findViewById<LinearLayout>(R.id.llSheetStatusBadge)
        val viewStatusDot = sheetView.findViewById<View>(R.id.viewSheetStatusDot)
        val tvStatus = sheetView.findViewById<TextView>(R.id.tvSheetStatus)
        val tvTime = sheetView.findViewById<TextView>(R.id.tvSheetTime)
        val tvSender = sheetView.findViewById<TextView>(R.id.tvSheetSender)
        val tvUtr = sheetView.findViewById<TextView>(R.id.tvSheetUtr)
        val btnCopyUtr = sheetView.findViewById<ImageButton>(R.id.btnCopyUtr)
        val tvDevice = sheetView.findViewById<TextView>(R.id.tvSheetSource)
        val rowOrder = sheetView.findViewById<LinearLayout>(R.id.rowSheetOrder)
        val tvOrder = sheetView.findViewById<TextView>(R.id.tvSheetOrder)
        val btnClose = sheetView.findViewById<MaterialButton>(R.id.btnSheetClose)

        tvAmount.text = getString(R.string.tx_amount_fmt, amountFormat.format(item.amount))
        tvAmount.setTextColor(
            MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurface)
        )
        tvTime.text = dateTimeFormat.format(Date(item.createdAt))
        tvSender.text = item.senderName.ifBlank { "Unknown" }
        tvDevice.text = item.deviceName?.takeIf { it.isNotBlank() } ?: getString(R.string.badge_this_device)

        val utr = item.upiRefNumber?.takeIf { it.isNotBlank() }
        tvUtr.text = utr ?: "—"
        btnCopyUtr.visibility = if (utr != null) View.VISIBLE else View.GONE
        btnCopyUtr.setOnClickListener {
            if (utr != null) {
                copyUtrToClipboard(utr)
                Toast.makeText(this, "UTR copied", Toast.LENGTH_SHORT).show()
            }
        }

        val (statusText, bgRes, textColorRes, dotColorRes) = when (item.status) {
            TransactionQueueDb.STATUS_SENT ->
                Quad(getString(R.string.tx_status_captured), R.drawable.bg_status_sent, R.color.status_sent_text, R.color.status_ok)
            TransactionQueueDb.STATUS_PENDING ->
                Quad(getString(R.string.tx_status_pending), R.drawable.bg_status_pending, R.color.status_pending_text, R.color.status_warn)
            else ->
                Quad(getString(R.string.tx_status_failed), R.drawable.bg_status_failed, R.color.status_failed_text, R.color.status_error_text)
        }
        llStatusBadge.setBackgroundResource(bgRes)
        tvStatus.text = statusText
        tvStatus.setTextColor(ContextCompat.getColor(this, textColorRes))
        viewStatusDot.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, dotColorRes))

        if (!item.matchedOrder.isNullOrBlank()) {
            rowOrder.visibility = View.VISIBLE
            tvOrder.text = getString(R.string.tx_order_fmt, item.matchedOrder)
        }

        btnClose.setOnClickListener { dialog.dismiss() }
        dialog.show()
    }

    private fun copyUtrToClipboard(utr: String) {
        val clipboard = getSystemService(CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText("UTR", utr))
    }
}
