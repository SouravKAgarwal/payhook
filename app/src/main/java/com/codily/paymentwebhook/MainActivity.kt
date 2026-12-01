package com.codily.paymentwebhook

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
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
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.NestedScrollView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.divider.MaterialDivider
import com.google.android.material.textfield.TextInputLayout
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

    private lateinit var layoutServiceStatus: LinearLayout
    private lateinit var ivServiceStatusIcon: ImageView
    private lateinit var tvServiceStatus: TextView

    private lateinit var tilWebhookUrl: TextInputLayout
    private lateinit var etUrl: EditText
    private lateinit var etSecret: EditText

    private lateinit var badgeNotifIcon: FrameLayout
    private lateinit var ivNotifIcon: ImageView
    private lateinit var tvNotifSubtitle: TextView
    private lateinit var btnNotifPermission: Button

    private lateinit var badgeSmsIcon: FrameLayout
    private lateinit var ivSmsIcon: ImageView
    private lateinit var tvSmsSubtitle: TextView
    private lateinit var btnSmsPermission: Button

    private lateinit var badgeBatteryIcon: FrameLayout
    private lateinit var ivBatteryIcon: ImageView
    private lateinit var tvBatterySubtitle: TextView
    private lateinit var btnBattery: Button

    private lateinit var btnRetryFailed: MaterialButton
    private lateinit var tvStatTotal: TextView
    private lateinit var tvStatSent: TextView
    private lateinit var tvStatPending: TextView
    private lateinit var tvStatFailed: TextView

    private lateinit var tvEmptyState: TextView
    private lateinit var llTransactionsList: LinearLayout

    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.getDefault())
    private val dateTimeFormat = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault())

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (!granted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                Toast.makeText(
                    this,
                    "Notification permission helps keep the background relay service visible",
                    Toast.LENGTH_SHORT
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
                                Intent(this@MainActivity, KeepAliveService::class.java)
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
        checkPermissionsAndServiceStatus()
        loadDataAndRefreshList()
    }

    private fun initViews() {
        rootLayout = findViewById(R.id.rootLayout)
        topHeader = findViewById(R.id.topHeader)
        scrollContent = findViewById(R.id.scrollContent)

        layoutServiceStatus = findViewById(R.id.layoutServiceStatus)
        ivServiceStatusIcon = findViewById(R.id.ivServiceStatusIcon)
        tvServiceStatus = findViewById(R.id.tvServiceStatus)

        tilWebhookUrl = findViewById(R.id.tilWebhookUrl)
        etUrl = findViewById(R.id.etWebhookUrl)
        etSecret = findViewById(R.id.etSecretKey)

        badgeNotifIcon = findViewById(R.id.badgeNotifIcon)
        ivNotifIcon = findViewById(R.id.ivNotifStatusIcon)
        tvNotifSubtitle = findViewById(R.id.tvNotifSubtitle)
        btnNotifPermission = findViewById(R.id.btnNotifPermission)

        badgeSmsIcon = findViewById(R.id.badgeSmsIcon)
        ivSmsIcon = findViewById(R.id.ivSmsStatusIcon)
        tvSmsSubtitle = findViewById(R.id.tvSmsSubtitle)
        btnSmsPermission = findViewById(R.id.btnSmsPermission)

        badgeBatteryIcon = findViewById(R.id.badgeBatteryIcon)
        ivBatteryIcon = findViewById(R.id.ivBatteryStatusIcon)
        tvBatterySubtitle = findViewById(R.id.tvBatterySubtitle)
        btnBattery = findViewById(R.id.btnBattery)

        btnRetryFailed = findViewById(R.id.btnRetryFailed)
        tvStatTotal = findViewById(R.id.tvStatTotal)
        tvStatSent = findViewById(R.id.tvStatSent)
        tvStatPending = findViewById(R.id.tvStatPending)
        tvStatFailed = findViewById(R.id.tvStatFailed)

        tvEmptyState = findViewById(R.id.tvEmptyState)
        llTransactionsList = findViewById(R.id.llTransactionsList)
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
            val (url, secret) = withContext(Dispatchers.IO) {
                SecurePrefs.getWebhookUrl(this@MainActivity) to
                    SecurePrefs.getWebhookSecret(this@MainActivity)
            }
            etUrl.setText(url)
            etSecret.setText(secret)
            checkPermissionsAndServiceStatus()
        }
    }

    private fun observeDataChanges() {
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                WebhookSender.dataChangedFlow.collect {
                    loadDataAndRefreshList()
                }
            }
        }
    }

    private fun setupListeners() {
        findViewById<Button>(R.id.btnSave).setOnClickListener {
            val url = etUrl.text.toString().trim()
            val secret = etSecret.text.toString().trim()
            if (!WebhookSender.isValidWebhookUrl(url)) {
                tilWebhookUrl.error = "Enter a valid HTTPS URL (e.g. https://yourdomain.com/api/webhooks/paytm)"
                return@setOnClickListener
            }
            tilWebhookUrl.error = null

            lifecycleScope.launch {
                withContext(Dispatchers.IO) {
                    SecurePrefs.saveConfig(this@MainActivity, url, secret)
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

        btnNotifPermission.setOnClickListener {
            try {
                startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "Notification listener settings unavailable", Toast.LENGTH_SHORT).show()
            }
        }

        btnSmsPermission.setOnClickListener {
            requestSmsPermissionsSafely()
        }

        btnBattery.setOnClickListener {
            val intent = Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            }
            try {
                startActivity(intent)
            } catch (_: ActivityNotFoundException) {
                try {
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
    }

    private fun applyPermissionRowState(
        granted: Boolean,
        badge: FrameLayout,
        icon: ImageView,
        subtitle: TextView,
        actionButton: Button,
        okSubtitleRes: Int,
        warnSubtitleRes: Int
    ) {
        if (granted) {
            badge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_ok_bg))
            icon.setImageResource(R.drawable.ic_check_circle)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.status_ok))
            subtitle.setText(okSubtitleRes)
            actionButton.visibility = View.GONE
        } else {
            badge.backgroundTintList = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.status_warn_bg))
            icon.setImageResource(R.drawable.ic_warning)
            icon.setColorFilter(ContextCompat.getColor(this, R.color.status_warn))
            subtitle.setText(warnSubtitleRes)
            actionButton.visibility = View.VISIBLE
        }
    }

    private fun checkPermissionsAndServiceStatus() {
        val flat = Settings.Secure.getString(contentResolver, "enabled_notification_listeners")
        val notifGranted = flat != null && flat.contains(packageName)
        applyPermissionRowState(
            granted = notifGranted,
            badge = badgeNotifIcon,
            icon = ivNotifIcon,
            subtitle = tvNotifSubtitle,
            actionButton = btnNotifPermission,
            okSubtitleRes = R.string.perm_notif_subtitle_ok,
            warnSubtitleRes = R.string.perm_notif_subtitle_warn
        )

        val smsGranted =
            ContextCompat.checkSelfPermission(this, Manifest.permission.RECEIVE_SMS) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.READ_SMS) ==
                PackageManager.PERMISSION_GRANTED
        applyPermissionRowState(
            granted = smsGranted,
            badge = badgeSmsIcon,
            icon = ivSmsIcon,
            subtitle = tvSmsSubtitle,
            actionButton = btnSmsPermission,
            okSubtitleRes = R.string.perm_sms_subtitle_ok,
            warnSubtitleRes = R.string.perm_sms_subtitle_warn
        )

        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        val batteryIgnored = pm.isIgnoringBatteryOptimizations(packageName)
        applyPermissionRowState(
            granted = batteryIgnored,
            badge = badgeBatteryIcon,
            icon = ivBatteryIcon,
            subtitle = tvBatterySubtitle,
            actionButton = btnBattery,
            okSubtitleRes = R.string.perm_battery_subtitle_ok,
            warnSubtitleRes = R.string.perm_battery_subtitle_warn
        )

        lifecycleScope.launch {
            val urlConfigured = withContext(Dispatchers.IO) {
                WebhookSender.isValidWebhookUrl(SecurePrefs.getWebhookUrl(this@MainActivity))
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
                    "Allow SMS access so Paytm Webhook Bridge can merge the 12-digit UTR and sender name from bank SMS with Paytm notifications."
                )
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Continue") { _, _ ->
                    smsPermissionLauncher.launch(perms)
                }
                .show()
        } else {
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

            tvStatTotal.text = stats.total.toString()
            tvStatSent.text = stats.sent.toString()
            tvStatPending.text = stats.pending.toString()
            tvStatFailed.text = stats.failed.toString()
            btnRetryFailed.visibility = if (stats.pending + stats.failed > 0) View.VISIBLE else View.GONE

            llTransactionsList.removeAllViews()

            if (transactions.isEmpty()) {
                tvEmptyState.visibility = View.VISIBLE
                llTransactionsList.visibility = View.GONE
                return@launch
            }

            tvEmptyState.visibility = View.GONE
            llTransactionsList.visibility = View.VISIBLE

            val inflater = LayoutInflater.from(this@MainActivity)
            for (index in transactions.indices) {
                val tx = transactions[index]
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
                tvMeta.text = "$utrLabel • ${timeFormat.format(Date(tx.createdAt))}"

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
                        tvStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_sent_text))
                    }
                    TransactionQueueDb.STATUS_PENDING -> {
                        tvStatus.setBackgroundResource(R.drawable.bg_status_pending)
                        tvStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_pending_text))
                    }
                    else -> {
                        tvStatus.setBackgroundResource(R.drawable.bg_status_failed)
                        tvStatus.setTextColor(ContextCompat.getColor(this@MainActivity, R.color.status_failed_text))
                    }
                }

                itemView.setOnClickListener { showTransactionDetails(tx) }
                llTransactionsList.addView(itemView)

                if (index < transactions.lastIndex) {
                    val divider = MaterialDivider(this@MainActivity).apply {
                        dividerInsetStart = (16 * resources.displayMetrics.density).toInt()
                        dividerInsetEnd = (16 * resources.displayMetrics.density).toInt()
                    }
                    llTransactionsList.addView(divider)
                }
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
