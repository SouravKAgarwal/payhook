package com.codily.paymentwebhook

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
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
import com.google.android.material.chip.ChipGroup
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputLayout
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

    private lateinit var rootLayout: LinearLayout
    private lateinit var topHeader: LinearLayout
    private lateinit var tabContainer: FrameLayout
    private lateinit var tabActivity: View
    private lateinit var tabTransactions: View
    private lateinit var tabWebhook: View
    private lateinit var tabSystem: View
    private lateinit var bottomNavDivider: View
    private lateinit var bottomNav: BottomNavigationView

    private lateinit var layoutServiceStatus: LinearLayout
    private lateinit var viewServiceStatusDot: View
    private lateinit var tvServiceStatus: TextView

    // Activity tab views
    private lateinit var cardSetupBanner: MaterialCardView
    private lateinit var tvSetupBannerTitle: TextView
    private lateinit var tvSummaryCountBadge: TextView
    private lateinit var tvSummaryTotalAmount: TextView
    private lateinit var tvSummaryStat1: TextView
    private lateinit var tvSummaryStat2: TextView
    private lateinit var tvSummaryStat3: TextView
    private lateinit var etSearchTransactions: EditText
    private lateinit var btnClearSearch: ImageButton
    private lateinit var btnRetryFailed: MaterialButton
    private lateinit var btnMoreActions: ImageButton
    private lateinit var chipGroupFilters: ChipGroup
    private lateinit var chipSent: View
    private lateinit var chipMatched: View
    private lateinit var chipPending: View
    private lateinit var chipFailed: View
    private lateinit var rvTransactions: RecyclerView
    private lateinit var layoutEmptyState: LinearLayout
    private lateinit var tvEmptyTitle: TextView
    private lateinit var tvEmptyBody: TextView
    private lateinit var btnEmptyTest: MaterialButton

    // Webhook tab views
    private lateinit var tvWebhookStatusBadge: TextView
    private lateinit var tvWebhookStatusDesc: TextView
    private lateinit var btnDisableWebhook: MaterialButton
    private lateinit var btnScanQr: MaterialButton
    private lateinit var btnPasteConfig: MaterialButton
    private lateinit var tilWebhookUrl: TextInputLayout
    private lateinit var etUrl: EditText
    private lateinit var etSecret: EditText
    private lateinit var tilHeartbeatUrl: TextInputLayout
    private lateinit var etHeartbeatUrl: EditText
    private lateinit var switchHeartbeat: MaterialSwitch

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
    private lateinit var switchSmsAntiSpoof: MaterialSwitch
    private lateinit var switchBiometricLock: MaterialSwitch
    private lateinit var rowExportLogs: LinearLayout
    private lateinit var rowClearLogs: LinearLayout

    // Shared Transactions tab & Settings views
    private lateinit var tvSharedRoleSubtitle: TextView
    private lateinit var btnSharedSyncNow: MaterialButton
    private lateinit var tvSharedCountBadge: TextView
    private lateinit var etSearchShared: EditText
    private lateinit var btnClearSharedSearch: ImageButton
    private lateinit var rvSharedTransactions: RecyclerView
    private lateinit var layoutSharedEmpty: LinearLayout
    private lateinit var tvSharedEmptyTitle: TextView
    private lateinit var tvSharedEmptyBody: TextView

    private lateinit var rowOwnerAccount: LinearLayout
    private lateinit var tvOwnerAccountTitle: TextView
    private lateinit var tvOwnerAccountDesc: TextView
    private lateinit var tvOwnerAccountAction: TextView
    private lateinit var layoutSharedPublishToggle: LinearLayout
    private lateinit var switchSharedPublish: MaterialSwitch
    private lateinit var rowClearSharedFeed: LinearLayout

    // Lock overlay
    private lateinit var lockOverlay: FrameLayout
    private lateinit var btnUnlock: MaterialButton

    private lateinit var transactionAdapter: TransactionAdapter
    private lateinit var sharedTransactionAdapter: SharedTransactionAdapter

    private var sharedFeedObserver: SharedObserverHandle? = null
    private var cachedSharedTransactions: List<SharedTransactionItem> = emptyList()
    private var activeSharedSearchQuery = ""

    private var prefsLoaded = false
    private var isBindingSwitches = false
    private var needsPermissionSetup = false
    private var isWebhookConfigured = false

    private var activeFilterMode = TransactionFilterMode.ALL
    private var activeSearchQuery = ""
    private var cachedTransactions: List<TransactionRecord> = emptyList()

    private var isUnlockedThisSession = false
    private var isAuthPromptShowing = false
    private var suppressNextBackgroundLock = false

    private val dateTimeFormat = SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault())
    private val amountFormat = DecimalFormat("#,##0.00", DecimalFormatSymbols(Locale.US))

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
                    try {
                        ContextCompat.startForegroundService(
                            this@MainActivity,
                            Intent(this@MainActivity, KeepAliveService::class.java),
                        )
                    } catch (_: Exception) {}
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

        initViews()
        setupTransactionsList()
        setupSharedTransactionsList()
        setupWindowInsets()
        requestPostNotificationPermissionIfNeeded()
        loadPreferences()
        setupListeners()
        observeDataChanges()
        initSharedFeed()
    }

    override fun onDestroy() {
        SharedTransactionsSync.removeObserver(sharedFeedObserver)
        sharedFeedObserver = null
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        enforceBiometricLockIfEnabled()
        suppressNextBackgroundLock = false
        checkPermissionsAndServiceStatus()
        loadDataAndRefreshList()
    }

    override fun onStop() {
        super.onStop()
        if (!isChangingConfigurations) {
            if (suppressNextBackgroundLock) {
                suppressNextBackgroundLock = false
            } else {
                isUnlockedThisSession = false
            }
        }
    }

    private fun initViews() {
        rootLayout = findViewById(R.id.rootLayout)
        topHeader = findViewById(R.id.topHeader)
        tabContainer = findViewById(R.id.tabContainer)
        tabActivity = findViewById(R.id.tabActivity)
        tabTransactions = findViewById(R.id.tabTransactions)
        tabWebhook = findViewById(R.id.tabWebhook)
        tabSystem = findViewById(R.id.tabSystem)
        bottomNavDivider = findViewById(R.id.bottomNavDivider)
        bottomNav = findViewById(R.id.bottomNav)

        tvSharedRoleSubtitle = findViewById(R.id.tvSharedRoleSubtitle)
        btnSharedSyncNow = findViewById(R.id.btnSharedSyncNow)
        tvSharedCountBadge = findViewById(R.id.tvSharedCountBadge)
        etSearchShared = findViewById(R.id.etSearchShared)
        btnClearSharedSearch = findViewById(R.id.btnClearSharedSearch)
        rvSharedTransactions = findViewById(R.id.rvSharedTransactions)
        layoutSharedEmpty = findViewById(R.id.layoutSharedEmpty)
        tvSharedEmptyTitle = findViewById(R.id.tvSharedEmptyTitle)
        tvSharedEmptyBody = findViewById(R.id.tvSharedEmptyBody)

        rowOwnerAccount = findViewById(R.id.rowOwnerAccount)
        tvOwnerAccountTitle = findViewById(R.id.tvOwnerAccountTitle)
        tvOwnerAccountDesc = findViewById(R.id.tvOwnerAccountDesc)
        tvOwnerAccountAction = findViewById(R.id.tvOwnerAccountAction)
        layoutSharedPublishToggle = findViewById(R.id.layoutSharedPublishToggle)
        switchSharedPublish = findViewById(R.id.switchSharedPublish)
        rowClearSharedFeed = findViewById(R.id.rowClearSharedFeed)

        layoutServiceStatus = findViewById(R.id.layoutServiceStatus)
        viewServiceStatusDot = findViewById(R.id.viewServiceStatusDot)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)

        cardSetupBanner = findViewById(R.id.cardSetupBanner)
        tvSetupBannerTitle = findViewById(R.id.tvSetupBannerTitle)
        tvSummaryCountBadge = findViewById(R.id.tvSummaryCountBadge)
        tvSummaryTotalAmount = findViewById(R.id.tvSummaryTotalAmount)
        tvSummaryStat1 = findViewById(R.id.tvSummaryStat1)
        tvSummaryStat2 = findViewById(R.id.tvSummaryStat2)
        tvSummaryStat3 = findViewById(R.id.tvSummaryStat3)
        etSearchTransactions = findViewById(R.id.etSearchTransactions)
        btnClearSearch = findViewById(R.id.btnClearSearch)
        btnRetryFailed = findViewById(R.id.btnRetryFailed)
        btnMoreActions = findViewById(R.id.btnMoreActions)
        chipGroupFilters = findViewById(R.id.chipGroupFilters)
        chipSent = findViewById(R.id.chipSent)
        chipMatched = findViewById(R.id.chipMatched)
        chipPending = findViewById(R.id.chipPending)
        chipFailed = findViewById(R.id.chipFailed)
        rvTransactions = findViewById(R.id.rvTransactions)
        layoutEmptyState = findViewById(R.id.layoutEmptyState)
        tvEmptyTitle = findViewById(R.id.tvEmptyTitle)
        tvEmptyBody = findViewById(R.id.tvEmptyBody)
        btnEmptyTest = findViewById(R.id.btnEmptyTest)

        tvWebhookStatusBadge = findViewById(R.id.tvWebhookStatusBadge)
        tvWebhookStatusDesc = findViewById(R.id.tvWebhookStatusDesc)
        btnDisableWebhook = findViewById(R.id.btnDisableWebhook)
        btnScanQr = findViewById(R.id.btnScanQr)
        btnPasteConfig = findViewById(R.id.btnPasteConfig)
        tilWebhookUrl = findViewById(R.id.tilWebhookUrl)
        etUrl = findViewById(R.id.etWebhookUrl)
        etSecret = findViewById(R.id.etSecretKey)
        tilHeartbeatUrl = findViewById(R.id.tilHeartbeatUrl)
        etHeartbeatUrl = findViewById(R.id.etHeartbeatUrl)
        switchHeartbeat = findViewById(R.id.switchHeartbeat)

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
        switchSmsAntiSpoof = findViewById(R.id.switchSmsAntiSpoof)
        switchBiometricLock = findViewById(R.id.switchBiometricLock)
        rowExportLogs = findViewById(R.id.rowExportLogs)
        rowClearLogs = findViewById(R.id.rowClearLogs)

        lockOverlay = findViewById(R.id.lockOverlay)
        btnUnlock = findViewById(R.id.btnUnlock)
    }

    private fun setupTransactionsList() {
        transactionAdapter = TransactionAdapter { tx -> showTransactionDetails(tx) }
        rvTransactions.layoutManager = LinearLayoutManager(this)
        rvTransactions.adapter = transactionAdapter

        val dividerColor = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorOutlineVariant,
            Color.LTGRAY
        )
        val density = resources.displayMetrics.density
        val insetStartPx = (70 * density).toInt()
        val insetEndPx = (16 * density).toInt()
        val dividerHeight = (1 * density).coerceAtLeast(1f)

        rvTransactions.addItemDecoration(object : RecyclerView.ItemDecoration() {
            private val paint = Paint().apply {
                color = dividerColor
                strokeWidth = dividerHeight
            }

            override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                val childCount = parent.childCount
                for (i in 0 until childCount - 1) {
                    val child = parent.getChildAt(i)
                    val nextChild = parent.getChildAt(i + 1)
                    if (parent.getChildViewHolder(child) is TransactionAdapter.HeaderViewHolder ||
                        parent.getChildViewHolder(nextChild) is TransactionAdapter.HeaderViewHolder
                    ) {
                        continue
                    }
                    val y = child.bottom.toFloat()
                    c.drawLine(
                        insetStartPx.toFloat(),
                        y,
                        (parent.width - insetEndPx).toFloat(),
                        y,
                        paint
                    )
                }
            }
        })
    }

    private fun setupWindowInsets() {
        val headerPadLeft = topHeader.paddingLeft
        val headerPadTop = topHeader.paddingTop
        val headerPadRight = topHeader.paddingRight
        val headerPadBottom = topHeader.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val leftInset = maxOf(sysBars.left, cutout.left)
            val rightInset = maxOf(sysBars.right, cutout.right)
            val topInset = maxOf(sysBars.top, cutout.top)
            val imeVisible = ime.bottom > sysBars.bottom

            topHeader.setPadding(
                headerPadLeft + leftInset,
                headerPadTop + topInset,
                headerPadRight + rightInset,
                headerPadBottom
            )

            val navVisibility = if (imeVisible) View.GONE else View.VISIBLE
            if (bottomNav.visibility != navVisibility) {
                bottomNav.visibility = navVisibility
                bottomNavDivider.visibility = navVisibility
            }

            tabContainer.setPadding(
                leftInset,
                0,
                rightInset,
                if (imeVisible) ime.bottom else 0
            )

            insets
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
                    heartbeatEnabled = SecurePrefs.isHeartbeatEnabled(this@MainActivity),
                    heartbeatUrl = SecurePrefs.getHeartbeatUrl(this@MainActivity),
                    biometricLock = SecurePrefs.isBiometricLockEnabled(this@MainActivity)
                )
            }
            etUrl.setText(loaded.url)
            etSecret.setText(loaded.secret)
            etHeartbeatUrl.setText(loaded.heartbeatUrl)

            isBindingSwitches = true
            switchSmsAntiSpoof.isChecked = loaded.smsAntiSpoof
            switchHeartbeat.isChecked = loaded.heartbeatEnabled
            tilHeartbeatUrl.visibility = if (loaded.heartbeatEnabled) View.VISIBLE else View.GONE
            switchBiometricLock.isChecked = loaded.biometricLock
            switchSharedPublish.isChecked = SecurePrefs.isSharedFeedPublishEnabled(this@MainActivity)
            isBindingSwitches = false

            prefsLoaded = true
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
        val heartbeatEnabled: Boolean,
        val heartbeatUrl: String,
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
            if (needsPermissionSetup) {
                if (bottomNav.selectedItemId != R.id.nav_system) {
                    bottomNav.selectedItemId = R.id.nav_system
                } else {
                    showTab(R.id.nav_system)
                }
            } else {
                if (bottomNav.selectedItemId != R.id.nav_system) {
                    bottomNav.selectedItemId = R.id.nav_system
                }
            }
        }
        layoutServiceStatus.setOnClickListener(jumpToMissingSetup)
        cardSetupBanner.setOnClickListener(jumpToMissingSetup)

        // Activity Tab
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
            activeFilterMode = when (checkedId) {
                R.id.chipUpiApps -> TransactionFilterMode.UPI_APPS
                R.id.chipSent -> TransactionFilterMode.SENT
                R.id.chipMatched -> TransactionFilterMode.MATCHED
                R.id.chipPending -> TransactionFilterMode.PENDING
                R.id.chipFailed -> TransactionFilterMode.FAILED
                R.id.chipSms -> TransactionFilterMode.SMS
                else -> TransactionFilterMode.ALL
            }
            renderFilteredTransactions()
        }

        btnRetryFailed.setOnClickListener {
            WebhookSender.retryFailed(this)
            Toast.makeText(this, "Retrying queued webhooks…", Toast.LENGTH_SHORT).show()
        }

        btnMoreActions.setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            popup.menuInflater.inflate(R.menu.activity_actions_menu, popup.menu)
            popup.setOnMenuItemClickListener { menuItem ->
                when (menuItem.itemId) {
                    R.id.action_refresh -> {
                        loadDataAndRefreshList()
                        Toast.makeText(this, "Refreshed", Toast.LENGTH_SHORT).show()
                        true
                    }
                    R.id.action_export -> {
                        showExportFormatDialog()
                        true
                    }
                    R.id.action_clear -> {
                        confirmClearLogs()
                        true
                    }
                    else -> false
                }
            }
            popup.show()
        }

        btnEmptyTest.setOnClickListener {
            sendTestWebhook()
        }

        // Webhook Tab
        btnDisableWebhook.setOnClickListener {
            confirmDisableWebhook()
        }

        btnScanQr.setOnClickListener {
            startQrConfigScan()
        }

        btnPasteConfig.setOnClickListener {
            showManualConfigImportDialog()
        }

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            saveAndActivateWebhook()
        }

        findViewById<Button>(R.id.btnTestWebhook).setOnClickListener {
            sendTestWebhook()
        }

        switchHeartbeat.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingSwitches) return@setOnCheckedChangeListener
            tilHeartbeatUrl.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (isChecked && etHeartbeatUrl.text.isNullOrBlank()) {
                val baseUrl = etUrl.text.toString().trim()
                if (WebhookSender.isValidWebhookUrl(baseUrl)) {
                    etHeartbeatUrl.setText(deriveDefaultHeartbeatUrl(baseUrl))
                }
            }
            val hbUrl = etHeartbeatUrl.text.toString().trim()
            if (!isChecked || WebhookSender.isValidWebhookUrl(hbUrl)) {
                SecurePrefs.setHeartbeatEnabled(this, isChecked)
                SecurePrefs.setHeartbeatUrl(this, hbUrl)
                HeartbeatWorker.syncSchedule(this)
            } else {
                SecurePrefs.setHeartbeatEnabled(this, enabled = false)
            }
        }

        // System Tab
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

        // Shared Transactions Tab & Owner Controls
        etSearchShared.doAfterTextChanged { editable ->
            activeSharedSearchQuery = editable?.toString().orEmpty()
            btnClearSharedSearch.visibility = if (activeSharedSearchQuery.isEmpty()) View.GONE else View.VISIBLE
            renderSharedTransactions()
        }

        btnClearSharedSearch.setOnClickListener {
            etSearchShared.setText("")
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
                            updateSharedOwnerUiState()
                            Toast.makeText(this, "Switched to read-only mode", Toast.LENGTH_SHORT).show()
                        }
                    }
                    .show()
            } else {
                showOwnerSignInDialog()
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

        btnUnlock.setOnClickListener {
            promptBiometricUnlock()
        }
    }

    private fun showTab(itemId: Int) {
        val targetView = when (itemId) {
            R.id.nav_transactions -> tabTransactions
            R.id.nav_webhook -> tabWebhook
            R.id.nav_system -> tabSystem
            else -> tabActivity
        }
        val allTabs = listOf(tabActivity, tabTransactions, tabWebhook, tabSystem)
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

    private fun saveAndActivateWebhook() {
        val url = etUrl.text.toString().trim()
        val secret = etSecret.text.toString().trim()
        val heartbeatOn = switchHeartbeat.isChecked
        val heartbeatUrl = etHeartbeatUrl.text.toString().trim()

        if (!WebhookSender.isValidWebhookUrl(url)) {
            tilWebhookUrl.error = "Enter a valid HTTPS URL"
            return
        }
        tilWebhookUrl.error = null

        if (heartbeatOn && !WebhookSender.isValidWebhookUrl(heartbeatUrl)) {
            tilHeartbeatUrl.error = "Enter a valid HTTPS Heartbeat URL"
            return
        }
        tilHeartbeatUrl.error = null

        lifecycleScope.launch {
            withContext(Dispatchers.IO) {
                SecurePrefs.saveConfig(this@MainActivity, url, secret)
                SecurePrefs.setHeartbeatEnabled(this@MainActivity, heartbeatOn)
                SecurePrefs.setHeartbeatUrl(this@MainActivity, heartbeatUrl)
                HeartbeatWorker.syncSchedule(this@MainActivity)
            }
            try {
                ContextCompat.startForegroundService(
                    this@MainActivity,
                    Intent(this@MainActivity, KeepAliveService::class.java)
                )
            } catch (e: Exception) {
                Toast.makeText(
                    this@MainActivity,
                    "Saved, but service start failed: ${e.javaClass.simpleName}",
                    Toast.LENGTH_LONG
                ).show()
            }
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

    private fun deriveDefaultHeartbeatUrl(webhookUrl: String): String {
        return try {
            val uri = webhookUrl.toUri()
            "${uri.scheme}://${uri.authority}/api/webhooks/health"
        } catch (_: Exception) {
            ""
        }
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
        if (!imported.heartbeatUrl.isNullOrBlank()) {
            etHeartbeatUrl.setText(imported.heartbeatUrl)
            switchHeartbeat.isChecked = true
        }
        tilWebhookUrl.error = null
        Toast.makeText(this, "Config imported — tap Save & activate", Toast.LENGTH_SHORT).show()
    }

    private fun showExportFormatDialog() {
        val toExport = TransactionFilter.apply(cachedTransactions, activeFilterMode, activeSearchQuery)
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

    private fun enforceBiometricLockIfEnabled() {
        if (!prefsLoaded) return
        val lockEnabled = SecurePrefs.isBiometricLockEnabled(this)
        if (!lockEnabled || isUnlockedThisSession) {
            lockOverlay.visibility = View.GONE
            return
        }
        lockOverlay.visibility = View.VISIBLE
        if (!isAuthPromptShowing) {
            promptBiometricUnlock()
        }
    }

    private fun promptBiometricUnlock() {
        if (isAuthPromptShowing) return
        if (!canDeviceAuthenticate()) {
            SecurePrefs.setBiometricLockEnabled(this, enabled = false)
            isBindingSwitches = true
            switchBiometricLock.isChecked = false
            isBindingSwitches = false
            isUnlockedThisSession = true
            lockOverlay.visibility = View.GONE
            return
        }

        isAuthPromptShowing = true
        val executor = ContextCompat.getMainExecutor(this)
        val prompt = BiometricPrompt(
            this,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    isAuthPromptShowing = false
                    isUnlockedThisSession = true
                    lockOverlay.visibility = View.GONE
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isAuthPromptShowing = false
                }

                override fun onAuthenticationFailed() {}
            }
        )

        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(getString(R.string.lock_title))
            .setSubtitle(getString(R.string.lock_subtitle))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            infoBuilder.setAllowedAuthenticators(
                BiometricManager.Authenticators.BIOMETRIC_STRONG or
                    BiometricManager.Authenticators.BIOMETRIC_WEAK or
                    BiometricManager.Authenticators.DEVICE_CREDENTIAL
            )
        } else {
            @Suppress("DEPRECATION")
            infoBuilder.setDeviceCredentialAllowed(true)
        }

        prompt.authenticate(infoBuilder.build())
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
            icon.setColorFilter(ContextCompat.getColor(this, R.color.status_failed_text))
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
                        SecurePrefs.setHeartbeatEnabled(this@MainActivity, false)
                        HeartbeatWorker.syncSchedule(this@MainActivity)
                    }
                    etUrl.setText("")
                    etSecret.setText("")
                    tilWebhookUrl.error = null
                    isBindingSwitches = true
                    switchHeartbeat.isChecked = false
                    tilHeartbeatUrl.visibility = View.GONE
                    isBindingSwitches = false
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

    private fun updateWebhookTabStatusUi(configured: Boolean) {
        if (configured) {
            tvWebhookStatusBadge.setText(R.string.webhook_badge_active)
            tvWebhookStatusBadge.setBackgroundResource(R.drawable.bg_status_sent)
            tvWebhookStatusBadge.setTextColor(ContextCompat.getColor(this, R.color.status_sent_text))
            tvWebhookStatusDesc.setText(R.string.webhook_status_active_desc)
            btnDisableWebhook.visibility = View.VISIBLE
        } else {
            tvWebhookStatusBadge.setText(R.string.webhook_badge_optional)
            tvWebhookStatusBadge.setBackgroundResource(R.drawable.bg_status_neutral)
            tvWebhookStatusBadge.setTextColor(
                MaterialColors.getColor(
                    tvWebhookStatusBadge,
                    com.google.android.material.R.attr.colorOnSurfaceVariant
                )
            )
            tvWebhookStatusDesc.setText(R.string.webhook_status_optional_desc)
            btnDisableWebhook.visibility = View.GONE
        }
    }

    private fun updateWebhookFilterChipsVisibility(configured: Boolean) {
        val webhookChipVisibility = if (configured) View.VISIBLE else View.GONE
        chipSent.visibility = webhookChipVisibility
        chipMatched.visibility = webhookChipVisibility
        chipPending.visibility = webhookChipVisibility
        chipFailed.visibility = webhookChipVisibility

        if (!configured && (
            activeFilterMode == TransactionFilterMode.SENT ||
                activeFilterMode == TransactionFilterMode.MATCHED ||
                activeFilterMode == TransactionFilterMode.PENDING ||
                activeFilterMode == TransactionFilterMode.FAILED
            )
        ) {
            activeFilterMode = TransactionFilterMode.ALL
            chipGroupFilters.check(R.id.chipAll)
        }
    }

    private fun checkPermissionsAndServiceStatus() {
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

        val showNotif = !notifGranted
        val showSms = !smsGranted
        val showBattery = !batteryIgnored
        rowNotifPermission.visibility = if (showNotif) View.VISIBLE else View.GONE
        rowSmsPermission.visibility = if (showSms) View.VISIBLE else View.GONE
        rowBatteryPermission.visibility = if (showBattery) View.VISIBLE else View.GONE
        divPermNotifSms.visibility = if (showNotif && (showSms || showBattery)) View.VISIBLE else View.GONE
        divPermSmsBattery.visibility = if (showSms && showBattery) View.VISIBLE else View.GONE
        cardSystemReadiness.visibility = if (showNotif || showSms || showBattery) View.VISIBLE else View.GONE

        lifecycleScope.launch {
            val urlConfigured = withContext(Dispatchers.IO) {
                WebhookSender.isValidWebhookUrl(SecurePrefs.getWebhookUrl(this@MainActivity))
            }

            val webhookChanged = (isWebhookConfigured != urlConfigured)
            isWebhookConfigured = urlConfigured
            needsPermissionSetup = !notifGranted

            updateWebhookTabStatusUi(urlConfigured)
            updateWebhookFilterChipsVisibility(urlConfigured)

            if (notifGranted) {
                startKeepAliveServiceSafely()
                val okColor = ContextCompat.getColor(this@MainActivity, R.color.status_sent_text)
                layoutServiceStatus.setBackgroundResource(R.drawable.bg_status_sent)
                tvServiceStatus.text = getString(R.string.status_active)
                tvServiceStatus.setTextColor(okColor)
                viewServiceStatusDot.backgroundTintList = ColorStateList.valueOf(okColor)
                cardSetupBanner.visibility = View.GONE
            } else {
                val warnColor = ContextCompat.getColor(this@MainActivity, R.color.status_pending_text)
                layoutServiceStatus.setBackgroundResource(R.drawable.bg_status_pending)
                tvServiceStatus.text = getString(R.string.status_setup_needed)
                tvServiceStatus.setTextColor(warnColor)
                viewServiceStatusDot.backgroundTintList = ColorStateList.valueOf(warnColor)
                cardSetupBanner.visibility = View.VISIBLE
                tvSetupBannerTitle.setText(R.string.setup_banner_title)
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
                bottomNav.selectedItemId = R.id.nav_webhook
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
                rawMessage = "Received Rs. ${"%.2f".format(Locale.US, randomAmount)} from Demo Customer via UPI Ref $randomUtr"
            )

            WebhookSender.sendTransaction(this@MainActivity, testTx)
            Toast.makeText(this@MainActivity, "Sent test ₹${amountFormat.format(randomAmount)}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadDataAndRefreshList() {
        lifecycleScope.launch {
            val (transactions, stats) = withContext(Dispatchers.IO) {
                val db = TransactionQueueDb.getInstance(this@MainActivity)
                db.getAllTransactions() to db.getStats()
            }

            cachedTransactions = transactions

            tvSummaryTotalAmount.text = getString(
                R.string.tx_amount_fmt,
                amountFormat.format(stats.totalAmount)
            )
            tvSummaryCountBadge.text = if (stats.total == 1) {
                getString(R.string.summary_payment_singular)
            } else {
                getString(R.string.summary_payments_count_fmt, stats.total)
            }

            val neutralColor = MaterialColors.getColor(
                tvSummaryStat1,
                com.google.android.material.R.attr.colorOnSurfaceVariant
            )

            if (isWebhookConfigured) {
                tvSummaryStat1.text = getString(R.string.summary_sent_fmt, stats.sent)
                tvSummaryStat1.setTextColor(
                    ContextCompat.getColor(this@MainActivity, R.color.status_sent_text)
                )

                tvSummaryStat2.text = getString(R.string.summary_pending_fmt, stats.pending)
                tvSummaryStat2.setTextColor(
                    if (stats.pending > 0) {
                        ContextCompat.getColor(this@MainActivity, R.color.status_pending_text)
                    } else {
                        neutralColor
                    }
                )

                if (stats.failed > 0) {
                    tvSummaryStat3.visibility = View.VISIBLE
                    tvSummaryStat3.text = getString(R.string.summary_failed_fmt, stats.failed)
                    tvSummaryStat3.setTextColor(
                        ContextCompat.getColor(this@MainActivity, R.color.status_failed_text)
                    )
                } else {
                    tvSummaryStat3.visibility = View.GONE
                }

                val attentionCount = stats.pending + stats.failed
                if (attentionCount > 0) {
                    btnRetryFailed.visibility = View.VISIBLE
                    btnRetryFailed.text = getString(R.string.btn_retry_count, attentionCount)
                } else {
                    btnRetryFailed.visibility = View.GONE
                }
            } else {
                tvSummaryStat1.text = getString(R.string.summary_upi_apps_fmt, stats.upiCount)
                tvSummaryStat1.setTextColor(neutralColor)
                tvSummaryStat2.text = getString(R.string.summary_sms_fmt, stats.smsCount)
                tvSummaryStat2.setTextColor(neutralColor)
                tvSummaryStat3.visibility = View.GONE
                btnRetryFailed.visibility = View.GONE
            }

            renderFilteredTransactions()
        }
    }

    private fun renderFilteredTransactions() {
        if (cachedTransactions.isEmpty()) {
            rvTransactions.visibility = View.GONE
            layoutEmptyState.visibility = View.VISIBLE
            tvEmptyTitle.setText(R.string.empty_title)
            tvEmptyBody.setText(R.string.empty_logs)
            btnEmptyTest.visibility = if (isWebhookConfigured) View.VISIBLE else View.GONE
            transactionAdapter.submitTransactions(emptyList(), isWebhookConfigured)
            return
        }

        val filtered = TransactionFilter.apply(cachedTransactions, activeFilterMode, activeSearchQuery)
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
        val tvSource = sheetView.findViewById<TextView>(R.id.tvSheetSource)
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
                ContextCompat.getColor(this, R.color.credit_amount)
            } else {
                MaterialColors.getColor(tvAmount, com.google.android.material.R.attr.colorOnSurfaceVariant)
            }
        )
        tvTime.text = dateTimeFormat.format(Date(tx.createdAt))
        tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
        tvSource.text = tx.sourceApp

        val utr = tx.upiRefNumber?.takeIf { it.isNotBlank() }
        tvUtr.text = utr ?: "—"
        btnCopyUtr.visibility = if (utr != null) View.VISIBLE else View.GONE
        btnCopyUtr.setOnClickListener {
            if (utr != null) {
                copyUtrToClipboard(utr)
                Toast.makeText(this, "UTR copied", Toast.LENGTH_SHORT).show()
            }
        }

        val (statusText, bgRes, colorRes) = when {
            tx.status == TransactionQueueDb.STATUS_CAPTURED ||
                (!isWebhookConfigured && tx.status == TransactionQueueDb.STATUS_PENDING) ->
                Triple(getString(R.string.tx_status_captured), R.drawable.bg_status_sent, R.color.credit_amount)
            tx.status == TransactionQueueDb.STATUS_SENT ->
                Triple(getString(R.string.tx_status_sent), R.drawable.bg_status_sent, R.color.status_sent_text)
            tx.status == TransactionQueueDb.STATUS_PENDING ->
                Triple(getString(R.string.tx_status_pending), R.drawable.bg_status_pending, R.color.status_pending_text)
            else ->
                Triple(getString(R.string.tx_status_failed), R.drawable.bg_status_failed, R.color.status_failed_text)
        }
        val statusColor = ContextCompat.getColor(this, colorRes)
        llStatusBadge.setBackgroundResource(bgRes)
        tvStatus.text = statusText
        tvStatus.setTextColor(statusColor)
        viewStatusDot.backgroundTintList = ColorStateList.valueOf(statusColor)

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

    private fun setupSharedTransactionsList() {
        sharedTransactionAdapter = SharedTransactionAdapter { item -> showSharedTransactionDetails(item) }
        rvSharedTransactions.layoutManager = LinearLayoutManager(this)
        rvSharedTransactions.adapter = sharedTransactionAdapter

        val dividerColor = MaterialColors.getColor(
            this,
            com.google.android.material.R.attr.colorOutlineVariant,
            Color.LTGRAY
        )
        val density = resources.displayMetrics.density
        val insetStartPx = (70 * density).toInt()
        val insetEndPx = (16 * density).toInt()
        val dividerHeight = (1 * density).coerceAtLeast(1f)

        rvSharedTransactions.addItemDecoration(object : RecyclerView.ItemDecoration() {
            private val paint = Paint().apply {
                color = dividerColor
                strokeWidth = dividerHeight
            }

            override fun onDrawOver(c: Canvas, parent: RecyclerView, state: RecyclerView.State) {
                val childCount = parent.childCount
                for (i in 0 until childCount - 1) {
                    val child = parent.getChildAt(i)
                    val nextChild = parent.getChildAt(i + 1)
                    if (parent.getChildViewHolder(child) is SharedTransactionAdapter.HeaderViewHolder ||
                        parent.getChildViewHolder(nextChild) is SharedTransactionAdapter.HeaderViewHolder
                    ) {
                        continue
                    }
                    val y = child.bottom.toFloat()
                    c.drawLine(
                        insetStartPx.toFloat(),
                        y,
                        (parent.width - insetEndPx).toFloat(),
                        y,
                        paint
                    )
                }
            }
        })
    }

    private fun initSharedFeed() {
        SharedTransactionsSync.ensureViewerSignedIn { ready ->
            updateSharedOwnerUiState()
            if (ready && sharedFeedObserver == null) {
                sharedFeedObserver = SharedTransactionsSync.observeSharedTransactions(
                    onData = { items ->
                        cachedSharedTransactions = items
                        renderSharedTransactions()
                    },
                    onError = { message ->
                        tvSharedEmptyTitle.setText(R.string.shared_error_title)
                        tvSharedEmptyBody.text = message
                    }
                )
            }
        }
    }

    private fun updateSharedOwnerUiState() {
        val isOwner = SharedTransactionsSync.isOwnerAuthenticated()
        val publishOn = SecurePrefs.isSharedFeedPublishEnabled(this)

        if (isOwner) {
            val email = SharedTransactionsSync.currentOwnerEmail() ?: "Owner"
            tvOwnerAccountTitle.text = getString(R.string.shared_owner_signed_in_fmt, email)
            tvOwnerAccountDesc.setText(R.string.shared_owner_signed_in_desc)
            tvOwnerAccountAction.setText(R.string.btn_owner_sign_out)
            layoutSharedPublishToggle.visibility = View.VISIBLE
            btnSharedSyncNow.visibility = View.VISIBLE

            isBindingSwitches = true
            switchSharedPublish.isChecked = publishOn
            isBindingSwitches = false

            tvSharedRoleSubtitle.setText(
                if (publishOn) R.string.shared_tab_owner_subtitle else R.string.shared_tab_owner_paused_subtitle
            )
        } else {
            tvOwnerAccountTitle.setText(R.string.shared_owner_signed_out)
            tvOwnerAccountDesc.setText(R.string.shared_owner_signed_out_desc)
            tvOwnerAccountAction.setText(R.string.btn_owner_connect)
            layoutSharedPublishToggle.visibility = View.GONE
            btnSharedSyncNow.visibility = View.GONE
            tvSharedRoleSubtitle.setText(R.string.shared_tab_viewer_subtitle)
        }
    }

    private fun renderSharedTransactions() {
        val query = activeSharedSearchQuery.trim().lowercase(Locale.ROOT)
        val filtered = if (query.isEmpty()) {
            cachedSharedTransactions
        } else {
            cachedSharedTransactions.filter { item ->
                val amountPlain = "%.2f".format(Locale.US, item.amount)
                val amountCompact = if (item.amount % 1.0 == 0.0) item.amount.toLong().toString() else amountPlain
                item.senderName.lowercase(Locale.ROOT).contains(query) ||
                    item.upiRefNumber.orEmpty().lowercase(Locale.ROOT).contains(query) ||
                    item.matchedOrder.orEmpty().lowercase(Locale.ROOT).contains(query) ||
                    item.sourceApp.lowercase(Locale.ROOT).contains(query) ||
                    amountPlain.contains(query) ||
                    amountCompact.contains(query)
            }
        }

        tvSharedCountBadge.text = cachedSharedTransactions.size.toString()

        if (filtered.isEmpty()) {
            rvSharedTransactions.visibility = View.GONE
            layoutSharedEmpty.visibility = View.VISIBLE
            if (cachedSharedTransactions.isEmpty()) {
                tvSharedEmptyTitle.setText(R.string.shared_empty_title)
                tvSharedEmptyBody.setText(R.string.shared_empty_body)
            } else {
                tvSharedEmptyTitle.setText(R.string.empty_filtered_title)
                tvSharedEmptyBody.setText(R.string.empty_filtered_logs)
            }
            sharedTransactionAdapter.submitTransactions(emptyList())
            return
        }

        layoutSharedEmpty.visibility = View.GONE
        rvSharedTransactions.visibility = View.VISIBLE
        sharedTransactionAdapter.submitTransactions(filtered)
    }

    private fun showOwnerSignInDialog() {
        val dialogView = LayoutInflater.from(this).inflate(R.layout.dialog_owner_signin, tabContainer, false)
        val etEmail = dialogView.findViewById<EditText>(R.id.etOwnerEmail)
        val etPassword = dialogView.findViewById<EditText>(R.id.etOwnerPassword)

        MaterialAlertDialogBuilder(this)
            .setTitle(R.string.dialog_owner_signin_title)
            .setMessage(R.string.dialog_owner_signin_message)
            .setView(dialogView)
            .setNegativeButton(android.R.string.cancel, null)
            .setNeutralButton(R.string.btn_register_new) { _, _ ->
                submitOwnerAuth(etEmail.text.toString(), etPassword.text.toString(), createAccount = true)
            }
            .setPositiveButton(R.string.btn_sign_in) { _, _ ->
                submitOwnerAuth(etEmail.text.toString(), etPassword.text.toString(), createAccount = false)
            }
            .show()
    }

    private fun submitOwnerAuth(email: String, password: String, createAccount: Boolean) {
        if (email.isBlank() || password.length < 6) {
            Toast.makeText(this, "Enter a valid email and 6+ character password", Toast.LENGTH_LONG).show()
            return
        }
        SharedTransactionsSync.signInOwner(this, email, password, createAccount) { result ->
            result.onSuccess { signedInEmail ->
                updateSharedOwnerUiState()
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
        val tvSource = sheetView.findViewById<TextView>(R.id.tvSheetSource)
        val rowOrder = sheetView.findViewById<LinearLayout>(R.id.rowSheetOrder)
        val tvOrder = sheetView.findViewById<TextView>(R.id.tvSheetOrder)
        val btnClose = sheetView.findViewById<MaterialButton>(R.id.btnSheetClose)

        tvAmount.text = getString(R.string.tx_amount_fmt, amountFormat.format(item.amount))
        tvAmount.setTextColor(ContextCompat.getColor(this, R.color.credit_amount))
        tvTime.text = dateTimeFormat.format(Date(item.createdAt))
        tvSender.text = item.senderName.ifBlank { "Unknown" }
        tvSource.text = item.sourceApp

        val utr = item.upiRefNumber?.takeIf { it.isNotBlank() }
        tvUtr.text = utr ?: "—"
        btnCopyUtr.visibility = if (utr != null) View.VISIBLE else View.GONE
        btnCopyUtr.setOnClickListener {
            if (utr != null) {
                copyUtrToClipboard(utr)
                Toast.makeText(this, "UTR copied", Toast.LENGTH_SHORT).show()
            }
        }

        val (statusText, bgRes, colorRes) = when (item.status) {
            TransactionQueueDb.STATUS_SENT ->
                Triple(getString(R.string.tx_status_captured), R.drawable.bg_status_sent, R.color.credit_amount)
            TransactionQueueDb.STATUS_PENDING ->
                Triple(getString(R.string.tx_status_pending), R.drawable.bg_status_pending, R.color.status_pending_text)
            else ->
                Triple(getString(R.string.tx_status_failed), R.drawable.bg_status_failed, R.color.status_failed_text)
        }
        val statusColor = ContextCompat.getColor(this, colorRes)
        llStatusBadge.setBackgroundResource(bgRes)
        tvStatus.text = statusText
        tvStatus.setTextColor(statusColor)
        viewStatusDot.backgroundTintList = ColorStateList.valueOf(statusColor)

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
