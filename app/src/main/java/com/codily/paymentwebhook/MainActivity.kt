package com.codily.paymentwebhook

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.transition.AutoTransition
import android.transition.TransitionManager
import android.view.LayoutInflater
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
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
import androidx.core.widget.NestedScrollView
import androidx.core.widget.doAfterTextChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.chip.ChipGroup
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.materialswitch.MaterialSwitch
import com.google.android.material.textfield.TextInputLayout
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var rootLayout: LinearLayout
    private lateinit var topHeader: LinearLayout
    private lateinit var scrollContent: NestedScrollView
    private lateinit var llScrollBody: LinearLayout

    private lateinit var layoutServiceStatus: LinearLayout
    private lateinit var ivServiceStatusIcon: ImageView
    private lateinit var tvServiceStatus: TextView

    private lateinit var rowSettingsHeader: LinearLayout
    private lateinit var tvSettingsSummary: TextView
    private lateinit var ivSettingsChevron: ImageView
    private lateinit var llSettingsContent: LinearLayout

    private lateinit var tilWebhookUrl: TextInputLayout
    private lateinit var etUrl: EditText
    private lateinit var etSecret: EditText
    private lateinit var tilHeartbeatUrl: TextInputLayout
    private lateinit var etHeartbeatUrl: EditText

    private lateinit var switchSmsAntiSpoof: MaterialSwitch
    private lateinit var switchHeartbeat: MaterialSwitch
    private lateinit var switchBiometricLock: MaterialSwitch

    private lateinit var rowNotifPermission: LinearLayout
    private lateinit var ivNotifIcon: ImageView
    private lateinit var tvNotifActionBadge: TextView

    private lateinit var rowSmsPermission: LinearLayout
    private lateinit var ivSmsIcon: ImageView
    private lateinit var tvSmsActionBadge: TextView

    private lateinit var rowBatteryPermission: LinearLayout
    private lateinit var ivBatteryIcon: ImageView
    private lateinit var tvBatteryActionBadge: TextView

    private lateinit var btnScanQr: MaterialButton
    private lateinit var btnRetryFailed: MaterialButton
    private lateinit var btnExportLogs: MaterialButton
    private lateinit var tvStatTotal: TextView
    private lateinit var tvStatSent: TextView
    private lateinit var tvStatPending: TextView
    private lateinit var tvStatFailed: TextView

    private lateinit var etSearchTransactions: EditText
    private lateinit var chipGroupFilters: ChipGroup

    private lateinit var tvEmptyState: TextView
    private lateinit var llTransactionsList: LinearLayout

    private lateinit var lockOverlay: FrameLayout
    private lateinit var btnUnlock: MaterialButton

    private var isSettingsExpanded = false
    private var hasInitializedAccordion = false
    private var prefsLoaded = false
    private var isBindingSwitches = false

    private var activeFilterMode = TransactionFilterMode.ALL
    private var activeSearchQuery = ""
    private var cachedTransactions: List<TransactionRecord> = emptyList()

    private var isUnlockedThisSession = false
    private var isAuthPromptShowing = false
    private var suppressNextBackgroundLock = false

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)) {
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
                lifecycleScope.launch {
                    val configured = withContext(Dispatchers.IO) {
                        WebhookSender.isValidWebhookUrl(SecurePrefs.getWebhookUrl(this@MainActivity))
                    }
                    if (configured) {
                        try {
                            ContextCompat.startForegroundService(
                                this@MainActivity,
                                Intent(this@MainActivity, KeepAliveService::class.java),
                            )
                        } catch (_: Exception) {}
                    }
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
        setupWindowInsets()
        requestPostNotificationPermissionIfNeeded()
        loadPreferences()
        setupListeners()
        observeDataChanges()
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
        scrollContent = findViewById(R.id.scrollContent)
        llScrollBody = findViewById(R.id.llScrollBody)

        layoutServiceStatus = findViewById(R.id.layoutServiceStatus)
        ivServiceStatusIcon = findViewById(R.id.ivServiceStatusIcon)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)

        rowSettingsHeader = findViewById(R.id.rowSettingsHeader)
        tvSettingsSummary = findViewById(R.id.tvSettingsSummary)
        ivSettingsChevron = findViewById(R.id.ivSettingsChevron)
        llSettingsContent = findViewById(R.id.llSettingsContent)

        tilWebhookUrl = findViewById(R.id.tilWebhookUrl)
        etUrl = findViewById(R.id.etWebhookUrl)
        etSecret = findViewById(R.id.etSecretKey)
        tilHeartbeatUrl = findViewById(R.id.tilHeartbeatUrl)
        etHeartbeatUrl = findViewById(R.id.etHeartbeatUrl)

        switchSmsAntiSpoof = findViewById(R.id.switchSmsAntiSpoof)
        switchHeartbeat = findViewById(R.id.switchHeartbeat)
        switchBiometricLock = findViewById(R.id.switchBiometricLock)

        rowNotifPermission = findViewById(R.id.rowNotifPermission)
        ivNotifIcon = findViewById(R.id.ivNotifStatusIcon)
        tvNotifActionBadge = findViewById(R.id.tvNotifActionBadge)

        rowSmsPermission = findViewById(R.id.rowSmsPermission)
        ivSmsIcon = findViewById(R.id.ivSmsStatusIcon)
        tvSmsActionBadge = findViewById(R.id.tvSmsActionBadge)

        rowBatteryPermission = findViewById(R.id.rowBatteryPermission)
        ivBatteryIcon = findViewById(R.id.ivBatteryStatusIcon)
        tvBatteryActionBadge = findViewById(R.id.tvBatteryActionBadge)

        btnScanQr = findViewById(R.id.btnScanQr)
        btnRetryFailed = findViewById(R.id.btnRetryFailed)
        btnExportLogs = findViewById(R.id.btnExportLogs)
        tvStatTotal = findViewById(R.id.tvStatTotal)
        tvStatSent = findViewById(R.id.tvStatSent)
        tvStatPending = findViewById(R.id.tvStatPending)
        tvStatFailed = findViewById(R.id.tvStatFailed)

        etSearchTransactions = findViewById(R.id.etSearchTransactions)
        chipGroupFilters = findViewById(R.id.chipGroupFilters)

        tvEmptyState = findViewById(R.id.tvEmptyState)
        llTransactionsList = findViewById(R.id.llTransactionsList)

        lockOverlay = findViewById(R.id.lockOverlay)
        btnUnlock = findViewById(R.id.btnUnlock)
    }

    private fun setupWindowInsets() {
        val headerPadLeft = topHeader.paddingLeft
        val headerPadTop = topHeader.paddingTop
        val headerPadRight = topHeader.paddingRight
        val headerPadBottom = topHeader.paddingBottom

        val scrollPadLeft = scrollContent.paddingLeft
        val scrollPadTop = scrollContent.paddingTop
        val scrollPadRight = scrollContent.paddingRight
        val scrollPadBottom = scrollContent.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(rootLayout) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val leftInset = maxOf(sysBars.left, cutout.left)
            val rightInset = maxOf(sysBars.right, cutout.right)
            val topInset = maxOf(sysBars.top, cutout.top)
            val bottomInset = maxOf(sysBars.bottom, ime.bottom)

            topHeader.setPadding(
                headerPadLeft + leftInset,
                headerPadTop + topInset,
                headerPadRight + rightInset,
                headerPadBottom
            )

            scrollContent.setPadding(
                scrollPadLeft + leftInset,
                scrollPadTop,
                scrollPadRight + rightInset,
                scrollPadBottom + bottomInset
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
            val (url, secret, smsAntiSpoof, heartbeatEnabled, heartbeatUrl, biometricLock) = withContext(Dispatchers.IO) {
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
            etUrl.setText(url)
            etSecret.setText(secret)
            etHeartbeatUrl.setText(heartbeatUrl)

            isBindingSwitches = true
            switchSmsAntiSpoof.isChecked = smsAntiSpoof
            switchHeartbeat.isChecked = heartbeatEnabled
            tilHeartbeatUrl.visibility = if (heartbeatEnabled) View.VISIBLE else View.GONE
            switchBiometricLock.isChecked = biometricLock
            isBindingSwitches = false

            prefsLoaded = true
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
        rowSettingsHeader.setOnClickListener {
            setSettingsExpanded(!isSettingsExpanded, animate = true)
        }

        btnScanQr.setOnClickListener {
            startQrConfigScan()
        }

        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val url = etUrl.text.toString().trim()
            val secret = etSecret.text.toString().trim()
            val heartbeatOn = switchHeartbeat.isChecked
            val heartbeatUrl = etHeartbeatUrl.text.toString().trim()

            if (!WebhookSender.isValidWebhookUrl(url)) {
                tilWebhookUrl.error = "Enter a valid HTTPS URL"
                return@setOnClickListener
            }
            tilWebhookUrl.error = null

            if (heartbeatOn && !WebhookSender.isValidWebhookUrl(heartbeatUrl)) {
                tilHeartbeatUrl.error = "Enter a valid HTTPS Heartbeat URL"
                return@setOnClickListener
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

        findViewById<Button>(R.id.btnTestWebhook).setOnClickListener {
            sendTestWebhook()
        }

        switchSmsAntiSpoof.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingSwitches) return@setOnCheckedChangeListener
            SecurePrefs.setSmsAntiSpoofEnabled(this, isChecked)
        }

        switchHeartbeat.setOnCheckedChangeListener { _, isChecked ->
            if (isBindingSwitches) return@setOnCheckedChangeListener
            tilHeartbeatUrl.visibility = if (isChecked) View.VISIBLE else View.GONE
            if (isChecked && etHeartbeatUrl.text.isNullOrBlank()) {
                val baseUrl = etUrl.text.toString().trim()
                if (WebhookSender.isValidWebhookUrl(baseUrl)) {
                    val suggested = deriveDefaultHeartbeatUrl(baseUrl)
                    etHeartbeatUrl.setText(suggested)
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

        btnRetryFailed.setOnClickListener {
            WebhookSender.retryFailed(this)
            Toast.makeText(this, "Retrying queued webhooks…", Toast.LENGTH_SHORT).show()
        }

        btnExportLogs.setOnClickListener {
            showExportFormatDialog()
        }

        findViewById<MaterialButton>(R.id.btnRefresh).setOnClickListener {
            loadDataAndRefreshList()
            Toast.makeText(this, "Refreshed", Toast.LENGTH_SHORT).show()
        }

        findViewById<MaterialButton>(R.id.btnClearLogs).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setTitle("Clear Transaction Logs")
                .setMessage("Delete all queued and historical webhook logs?")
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

        etSearchTransactions.doAfterTextChanged { editable ->
            activeSearchQuery = editable?.toString().orEmpty()
            renderFilteredTransactions()
        }

        chipGroupFilters.setOnCheckedStateChangeListener { _, checkedIds ->
            val checkedId = checkedIds.firstOrNull() ?: R.id.chipAll
            activeFilterMode = when (checkedId) {
                R.id.chipSent -> TransactionFilterMode.SENT
                R.id.chipMatched -> TransactionFilterMode.MATCHED
                R.id.chipPending -> TransactionFilterMode.PENDING
                R.id.chipFailed -> TransactionFilterMode.FAILED
                R.id.chipSms -> TransactionFilterMode.SMS
                else -> TransactionFilterMode.ALL
            }
            renderFilteredTransactions()
        }

        btnUnlock.setOnClickListener {
            promptBiometricUnlock()
        }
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
        Toast.makeText(this, "Config imported — tap Save & Activate", Toast.LENGTH_SHORT).show()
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
            // Device removed all screen locks; avoid soft-locking user permanently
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

                override fun onAuthenticationFailed() {
                    // System prompt remains open for retry
                }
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

    private fun setSettingsExpanded(expanded: Boolean, animate: Boolean) {
        isSettingsExpanded = expanded
        if (animate) {
            TransitionManager.beginDelayedTransition(
                llScrollBody,
                AutoTransition().apply { duration = 220L }
            )
            ivSettingsChevron.animate()
                .rotation(if (expanded) 180f else 0f)
                .setDuration(220L)
                .start()
        } else {
            ivSettingsChevron.rotation = if (expanded) 180f else 0f
        }
        llSettingsContent.visibility = if (expanded) View.VISIBLE else View.GONE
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

    private fun checkPermissionsAndServiceStatus() {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        val notifGranted = (flat != null) && flat.contains(packageName)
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

        lifecycleScope.launch {
            val (urlConfigured, secretConfigured) = withContext(Dispatchers.IO) {
                val urlOk = WebhookSender.isValidWebhookUrl(SecurePrefs.getWebhookUrl(this@MainActivity))
                val secretOk = SecurePrefs.getWebhookSecret(this@MainActivity).isNotBlank()
                urlOk to secretOk
            }

            if (notifGranted && urlConfigured) {
                layoutServiceStatus.setBackgroundResource(R.drawable.bg_status_sent)
                tvServiceStatus.text = getString(R.string.status_active)
                tvServiceStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_sent_text))
                ivServiceStatusIcon.setImageResource(R.drawable.ic_check_circle)
                ivServiceStatusIcon.setColorFilter(ContextCompat.getColor(this@MainActivity, R.color.status_sent_text))
            } else {
                layoutServiceStatus.setBackgroundResource(R.drawable.bg_status_pending)
                tvServiceStatus.text = getString(R.string.status_setup_needed)
                tvServiceStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_pending_text))
                ivServiceStatusIcon.setImageResource(R.drawable.ic_warning)
                ivServiceStatusIcon.setColorFilter(ContextCompat.getColor(this@MainActivity, R.color.status_pending_text))
            }

            val missingCount = listOf(
                notifGranted,
                smsGranted,
                batteryIgnored,
                urlConfigured,
                secretConfigured
            ).count { !it }

            if (missingCount == 0) {
                tvSettingsSummary.setText(R.string.settings_summary_ready)
                tvSettingsSummary.setBackgroundResource(R.drawable.bg_status_sent)
                tvSettingsSummary.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_sent_text))
            } else {
                tvSettingsSummary.text = if (missingCount == 1) {
                    getString(R.string.settings_summary_attention_one)
                } else {
                    getString(R.string.settings_summary_attention_many, missingCount)
                }
                val criticalMissing = !notifGranted || !urlConfigured || !secretConfigured
                if (criticalMissing) {
                    tvSettingsSummary.setBackgroundResource(R.drawable.bg_status_failed)
                    tvSettingsSummary.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_failed_text))
                } else {
                    tvSettingsSummary.setBackgroundResource(R.drawable.bg_status_pending)
                    tvSettingsSummary.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_pending_text))
                }
            }

            if (prefsLoaded && !hasInitializedAccordion) {
                hasInitializedAccordion = true
                setSettingsExpanded(expanded = missingCount > 0, animate = false)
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
            Toast.makeText(this@MainActivity, "Sent Test ₹$randomAmount", Toast.LENGTH_SHORT).show()
        }
    }

    private fun loadDataAndRefreshList() {
        lifecycleScope.launch {
            val (transactions, stats) = withContext(Dispatchers.IO) {
                val db = TransactionQueueDb.getInstance(this@MainActivity)
                db.getAllTransactions() to db.getStats()
            }

            cachedTransactions = transactions

            tvStatTotal.text = getString(R.string.stat_total_fmt, stats.total)
            tvStatSent.text = getString(R.string.stat_sent_fmt, stats.sent)

            if (stats.pending > 0) {
                tvStatPending.visibility = View.VISIBLE
                tvStatPending.text = getString(R.string.stat_pending_fmt, stats.pending)
            } else {
                tvStatPending.visibility = View.GONE
            }

            if (stats.failed > 0) {
                tvStatFailed.visibility = View.VISIBLE
                tvStatFailed.text = getString(R.string.stat_failed_fmt, stats.failed)
            } else {
                tvStatFailed.visibility = View.GONE
            }

            btnRetryFailed.visibility = if (stats.pending + stats.failed > 0) View.VISIBLE else View.GONE

            renderFilteredTransactions()
        }
    }

    private fun renderFilteredTransactions() {
        llTransactionsList.removeAllViews()

        if (cachedTransactions.isEmpty()) {
            tvEmptyState.setText(R.string.empty_logs)
            tvEmptyState.visibility = View.VISIBLE
            llTransactionsList.visibility = View.GONE
            return
        }

        val filtered = TransactionFilter.apply(cachedTransactions, activeFilterMode, activeSearchQuery)
        if (filtered.isEmpty()) {
            tvEmptyState.setText(R.string.empty_filtered_logs)
            tvEmptyState.visibility = View.VISIBLE
            llTransactionsList.visibility = View.GONE
            return
        }

        tvEmptyState.visibility = View.GONE
        llTransactionsList.visibility = View.VISIBLE

        val inflater = LayoutInflater.from(this)
        for (index in filtered.indices) {
            val tx = filtered[index]
            val itemView = inflater.inflate(R.layout.item_transaction, llTransactionsList, false)

            val tvSender = itemView.findViewById<TextView>(R.id.tvItemSender)
            val tvSource = itemView.findViewById<TextView>(R.id.tvItemSource)
            val tvAmount = itemView.findViewById<TextView>(R.id.tvItemAmount)
            val tvMeta = itemView.findViewById<TextView>(R.id.tvItemMeta)
            val tvOrder = itemView.findViewById<TextView>(R.id.tvItemOrder)
            val tvStatus = itemView.findViewById<TextView>(R.id.tvItemStatus)

            tvSender.text = tx.senderName?.takeIf { it.isNotBlank() } ?: "Unknown"
            tvSource.text = tx.sourceApp
            tvAmount.text = tx.amount?.let { "₹%.2f".format(Locale.getDefault(), it) } ?: "N/A"

            val utrLabel = tx.upiRefNumber?.takeIf { it.isNotBlank() }?.let { "UTR $it" } ?: "No UTR"
            tvMeta.text = getString(R.string.tx_meta_fmt, utrLabel, timeFormat.format(Date(tx.createdAt)))

            if (!tx.matchedOrder.isNullOrBlank()) {
                tvOrder.visibility = View.VISIBLE
                tvOrder.text = tx.matchedOrder
            } else {
                tvOrder.visibility = View.GONE
            }

            tvStatus.text = tx.status
            when (tx.status) {
                TransactionQueueDb.STATUS_SENT -> {
                    tvStatus.setBackgroundResource(R.drawable.bg_status_sent)
                    tvStatus.setTextColor(ContextCompat.getColor(this, R.color.status_sent_text))
                }
                TransactionQueueDb.STATUS_PENDING -> {
                    tvStatus.setBackgroundResource(R.drawable.bg_status_pending)
                    tvStatus.setTextColor(ContextCompat.getColor(this, R.color.status_pending_text))
                }
                else -> {
                    tvStatus.setBackgroundResource(R.drawable.bg_status_failed)
                    tvStatus.setTextColor(ContextCompat.getColor(this, R.color.status_failed_text))
                }
            }

            itemView.setOnClickListener { showTransactionDetails(tx) }
            llTransactionsList.addView(itemView)

            if (index < filtered.lastIndex) {
                val divider = MaterialDivider(this).apply {
                    dividerInsetStart = (16 * resources.displayMetrics.density).toInt()
                    dividerInsetEnd = (16 * resources.displayMetrics.density).toInt()
                }
                llTransactionsList.addView(divider)
            }
        }
    }

    private fun showTransactionDetails(tx: TransactionRecord) {
        val message = buildString {
            appendLine("Status: ${tx.status}")
            appendLine("Time: ${dateTimeFormat.format(Date(tx.createdAt))}")
            appendLine("Amount: ${tx.amount?.let { "₹%.2f".format(Locale.getDefault(), it) } ?: "N/A"}")
            appendLine("Sender: ${tx.senderName ?: "Unknown"}")
            appendLine("UTR: ${tx.upiRefNumber ?: "—"}")
            appendLine("Source: ${tx.sourceApp}")
            if (!tx.matchedOrder.isNullOrBlank()) {
                appendLine("Matched Order: ${tx.matchedOrder}")
            }
            if (tx.retryCount > 0) {
                appendLine("Retries: ${tx.retryCount}")
            }
            if (!tx.lastError.isNullOrBlank()) {
                appendLine("Last Error: ${tx.lastError}")
            }
        }.trim()

        val builder = MaterialAlertDialogBuilder(this)
            .setTitle("Transaction #${tx.id}")
            .setMessage(message)
            .setPositiveButton("Close", null)

        if (tx.status != TransactionQueueDb.STATUS_SENT) {
            builder.setNeutralButton("Retry") { _, _ ->
                WebhookSender.retryFailed(this)
            }
        }
        builder.show()
    }
}
