package com.codily.payhook

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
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
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.widget.doAfterTextChanged
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.security.PermissionHelper
import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.databinding.ActivityOnboardingBinding
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.pairing.PairingTokenCodec
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class OnboardingActivity : AppCompatActivity() {

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var pairingRepository: PairingRepository

    @Inject
    lateinit var deviceRepository: DeviceRepository

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var alertNotifier: PaymentAlertNotifier

    companion object {
        const val EXTRA_FROM_SETTINGS = "extra_from_settings"
    }

    private enum class Step {
        ROLE_CHOICE,
        ADMIN_AUTH,
        TEAM_PAIR,
        PERMISSIONS
    }

    private lateinit var binding: ActivityOnboardingBinding
    private var currentStep = Step.ROLE_CHOICE
    private var totalSteps = 3
    private var launchedFromSettings = false
    private var pendingScannedUri: String? = null

    private val backCallback = object : OnBackPressedCallback(true) {
        override fun handleOnBackPressed() {
            handleBackNavigation()
        }
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    private val smsPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { results ->
            val receiveGranted = results[Manifest.permission.RECEIVE_SMS] == true
            val readGranted = results[Manifest.permission.READ_SMS] == true
            updatePermissionBadges()
            if (receiveGranted && readGranted) {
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
                        startActivity(
                            Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                                data = Uri.fromParts("package", packageName, null)
                            }
                        )
                    } catch (_: ActivityNotFoundException) {
                    }
                }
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
        binding = ActivityOnboardingBinding.inflate(layoutInflater)
        setContentView(binding.root)

        launchedFromSettings = intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)
        onBackPressedDispatcher.addCallback(this, backCallback)

        setupWindowInsets()
        setupListeners()

        binding.stepAdminAuth.etAdminDeviceName.setText(preferencesRepository.getDeviceName())
        authRepository.currentOwnerEmail()?.let { existingEmail ->
            binding.stepAdminAuth.etAdminEmail.setText(existingEmail)
        }
        renderStep(Step.ROLE_CHOICE)
    }

    override fun onResume() {
        super.onResume()
        if (currentStep == Step.PERMISSIONS) {
            updatePermissionBadges()
        }
    }

    private fun setupWindowInsets() {
        val headerLeft = binding.onboardingHeader.paddingLeft
        val headerTop = binding.onboardingHeader.paddingTop
        val headerRight = binding.onboardingHeader.paddingRight
        val headerBottom = binding.onboardingHeader.paddingBottom

        val scrollLeft = binding.onboardingScroll.paddingLeft
        val scrollTop = binding.onboardingScroll.paddingTop
        val scrollRight = binding.onboardingScroll.paddingRight
        val scrollBottom = binding.onboardingScroll.paddingBottom

        ViewCompat.setOnApplyWindowInsetsListener(binding.onboardingRoot) { _, insets ->
            val sysBars = insets.getInsets(WindowInsetsCompat.Type.systemBars())
            val cutout = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            val ime = insets.getInsets(WindowInsetsCompat.Type.ime())

            val left = maxOf(sysBars.left, cutout.left)
            val right = maxOf(sysBars.right, cutout.right)
            val top = maxOf(sysBars.top, cutout.top)
            val bottom = maxOf(sysBars.bottom, cutout.bottom, ime.bottom)

            binding.onboardingHeader.setPadding(
                headerLeft + left,
                headerTop + top,
                headerRight + right,
                headerBottom
            )
            binding.onboardingScroll.setPadding(
                scrollLeft + left,
                scrollTop,
                scrollRight + right,
                scrollBottom + bottom
            )
            WindowInsetsCompat.CONSUMED
        }
        ViewCompat.requestApplyInsets(binding.onboardingRoot)
    }

    private fun setupListeners() {
        binding.btnOnboardingBack.setOnClickListener {
            handleBackNavigation()
        }

        // Step 1: Role Choice
        binding.stepRoleChoice.cardRoleAdmin.setOnClickListener {
            totalSteps = 3
            renderStep(Step.ADMIN_AUTH)
        }

        binding.stepRoleChoice.cardRoleTeam.setOnClickListener {
            totalSteps = 3
            renderStep(Step.TEAM_PAIR)
        }

        binding.stepRoleChoice.btnStandaloneSkip.setOnClickListener {
            if (authRepository.isOwnerAuthenticated() || preferencesRepository.isPairedUserDevice()) {
                authRepository.signOutOwner {
                    runOnUiThread {
                        totalSteps = 2
                        renderStep(Step.PERMISSIONS)
                    }
                }
            } else {
                authRepository.disconnectPairedStore {
                    totalSteps = 2
                    renderStep(Step.PERMISSIONS)
                }
            }
        }

        // Step 2A: Admin Register / Sign In
        binding.stepAdminAuth.etAdminEmail.doAfterTextChanged {
            binding.stepAdminAuth.tvAdminAuthError.visibility = View.GONE
        }
        binding.stepAdminAuth.etAdminPassword.doAfterTextChanged {
            binding.stepAdminAuth.tvAdminAuthError.visibility = View.GONE
        }
        binding.stepAdminAuth.etAdminDeviceName.doAfterTextChanged {
            binding.stepAdminAuth.tvAdminAuthError.visibility = View.GONE
        }

        binding.stepAdminAuth.btnAdminAuthSubmit.setOnClickListener {
            submitAdminAuth()
        }

        // Step 2B: Team Pairing (PHK- prefix fixed)
        binding.stepTeamPair.etOnboardingPairDigits.doAfterTextChanged {
            binding.stepTeamPair.tvTeamPairError.visibility = View.GONE
        }

        binding.stepTeamPair.btnTeamConnect.setOnClickListener {
            submitTeamPairing()
        }

        binding.stepTeamPair.btnTeamScanQr.setOnClickListener {
            scanTeamPairingQr()
        }

        // Step 3: Guided Permissions
        binding.stepPermissions.rowObNotif.setOnClickListener {
            PermissionHelper.openNotificationListenerSettings(this)
        }
        binding.stepPermissions.rowObSms.setOnClickListener {
            requestSmsPermissions()
        }
        binding.stepPermissions.rowObBattery.setOnClickListener {
            PermissionHelper.openBatteryOptimizationSettings(this)
        }

        binding.stepPermissions.btnOnboardingFinish.setOnClickListener {
            if (PermissionHelper.isNotificationAccessGranted(this)) {
                completeOnboardingAndOpenDashboard()
            } else {
                MaterialAlertDialogBuilder(this)
                    .setTitle(R.string.perm_notif_title)
                    .setMessage(R.string.onboarding_perms_required_note)
                    .setNegativeButton(R.string.onboarding_skip_for_now) { _, _ ->
                        completeOnboardingAndOpenDashboard()
                    }
                    .setPositiveButton(R.string.btn_grant) { _, _ ->
                        PermissionHelper.openNotificationListenerSettings(this)
                    }
                    .show()
            }
        }

        binding.stepPermissions.btnOnboardingFinishLater.setOnClickListener {
            completeOnboardingAndOpenDashboard()
        }
    }

    private fun renderStep(step: Step) {
        currentStep = step
        binding.stepRoleChoice.root.visibility = if (step == Step.ROLE_CHOICE) View.VISIBLE else View.GONE
        binding.stepAdminAuth.root.visibility = if (step == Step.ADMIN_AUTH) View.VISIBLE else View.GONE
        binding.stepTeamPair.root.visibility = if (step == Step.TEAM_PAIR) View.VISIBLE else View.GONE
        binding.stepPermissions.root.visibility = if (step == Step.PERMISSIONS) View.VISIBLE else View.GONE

        val showBack = (step != Step.ROLE_CHOICE) || launchedFromSettings
        binding.btnOnboardingBack.visibility = if (showBack) View.VISIBLE else View.GONE
        binding.flOnboardingLogo.visibility = if (showBack) View.GONE else View.VISIBLE

        val stepIndex = when (step) {
            Step.ROLE_CHOICE -> 1
            Step.ADMIN_AUTH, Step.TEAM_PAIR -> 2
            Step.PERMISSIONS -> totalSteps
        }
        val displayedTotal = if (step == Step.ROLE_CHOICE) 3 else totalSteps
        binding.tvOnboardingStep.text = getString(R.string.onboarding_step_fmt, stepIndex, displayedTotal)

        if (step == Step.PERMISSIONS) {
            requestPostNotificationPermissionIfNeeded()
            updatePermissionBadges()
        }
        binding.onboardingScroll.scrollTo(0, 0)
    }

    private fun handleBackNavigation() {
        when (currentStep) {
            Step.ROLE_CHOICE -> {
                if (launchedFromSettings) {
                    finish()
                } else {
                    backCallback.isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
            Step.ADMIN_AUTH, Step.TEAM_PAIR, Step.PERMISSIONS -> renderStep(Step.ROLE_CHOICE)
        }
    }

    private fun submitAdminAuth() {
        val authBinding = binding.stepAdminAuth
        val email = authBinding.etAdminEmail.text?.toString()?.trim().orEmpty()
        val password = authBinding.etAdminPassword.text?.toString().orEmpty()
        val deviceName = authBinding.etAdminDeviceName.text?.toString()?.trim().orEmpty()
        val createAccount = (authBinding.toggleAdminAuthMode.checkedButtonId == R.id.btnModeRegister)

        if (email.isEmpty() || !email.contains("@")) {
            showAdminError("Enter a valid email address")
            return
        }
        if (password.length < 6) {
            showAdminError("Password must be at least 6 characters")
            return
        }
        if (deviceName.isEmpty()) {
            showAdminError("Enter a name for this device")
            return
        }

        authBinding.tvAdminAuthError.visibility = View.GONE
        authBinding.btnAdminAuthSubmit.isEnabled = false
        preferencesRepository.setDeviceName(deviceName)

        authRepository.signInOwner(email, password, createAccount) { result ->
            authBinding.btnAdminAuthSubmit.isEnabled = true
            result.onSuccess {
                deviceRepository.registerOrUpdateCurrentDevice()
                alertNotifier.resetBaseline()
                renderStep(Step.PERMISSIONS)
            }.onFailure { err ->
                showAdminError(err.message ?: "Authentication failed")
            }
        }
    }

    private fun showAdminError(message: String) {
        binding.stepAdminAuth.tvAdminAuthError.text = message
        binding.stepAdminAuth.tvAdminAuthError.visibility = View.VISIBLE
    }

    private fun submitTeamPairing() {
        val teamBinding = binding.stepTeamPair
        val rawDigits = teamBinding.etOnboardingPairDigits.text?.toString()?.trim().orEmpty()
        val customDeviceName = teamBinding.etOnboardingTeamDeviceName.text?.toString()?.trim()?.ifEmpty { null }
        val normalized = Formatters.normalizePairingToken(rawDigits)
        if (normalized == null) {
            showTeamError("Enter the full pairing token or scan the Admin QR code")
            return
        }

        val payloadToClaim = pendingScannedUri?.takeIf {
            PairingTokenCodec.parsePairingCode(it) == normalized
        } ?: normalized
        pendingScannedUri = null

        teamBinding.tvTeamPairError.visibility = View.GONE
        teamBinding.btnTeamConnect.isEnabled = false

        pairingRepository.claimPairingToken(payloadToClaim, customDeviceName) { result ->
            teamBinding.btnTeamConnect.isEnabled = true
            val paired = result.getOrNull()
            if (paired != null) {
                alertNotifier.resetBaseline()
                Toast.makeText(this, "Connected as ${paired.deviceName}", Toast.LENGTH_SHORT).show()
                if (paired.role == "RELAY") {
                    renderStep(Step.PERMISSIONS)
                } else {
                    completeOnboardingAndOpenDashboard()
                }
            } else {
                val err = result.exceptionOrNull()
                showTeamError(err?.message ?: "Pairing failed")
            }
        }
    }

    private fun showTeamError(message: String) {
        binding.stepTeamPair.tvTeamPairError.text = message
        binding.stepTeamPair.tvTeamPairError.visibility = View.VISIBLE
    }

    private fun scanTeamPairingQr() {
        val options = GmsBarcodeScannerOptions.Builder()
            .setBarcodeFormats(Barcode.FORMAT_QR_CODE)
            .enableAutoZoom()
            .build()
        val scanner = GmsBarcodeScanning.getClient(this, options)
        scanner.startScan()
            .addOnSuccessListener { barcode ->
                val rawValue = barcode.rawValue
                val payload = PairingTokenCodec.parsePairingPayload(rawValue)
                if (payload == null) {
                    showTeamError("QR code is not a valid PayHook pairing token")
                } else {
                    pendingScannedUri = rawValue
                    binding.stepTeamPair.etOnboardingPairDigits.setText(
                        Formatters.formatPairingTokenForDisplay(payload.token).removePrefix("PHK-")
                    )
                    submitTeamPairing()
                }
            }
            .addOnFailureListener {
                Toast.makeText(this, "Unable to scan QR — enter the pairing token manually", Toast.LENGTH_SHORT).show()
            }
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

    private fun requestSmsPermissions() {
        val perms = arrayOf(Manifest.permission.RECEIVE_SMS, Manifest.permission.READ_SMS)
        if (PermissionHelper.hasSmsPermissions(this)) {
            updatePermissionBadges()
            return
        }
        val showRationale = perms.any { shouldShowRequestPermissionRationale(it) }
        if (showRationale) {
            MaterialAlertDialogBuilder(this)
                .setTitle("SMS Permission Required")
                .setMessage(
                    "Allow SMS access so PayHook can merge the 12-digit UTR and sender name from bank SMS with UPI notifications."
                )
                .setNegativeButton(android.R.string.cancel, null)
                .setPositiveButton("Continue") { _, _ ->
                    smsPermissionLauncher.launch(perms)
                }
                .show()
        } else {
            smsPermissionLauncher.launch(perms)
        }
    }

    private fun updatePermissionBadges() {
        val notifGranted = PermissionHelper.isNotificationAccessGranted(this)
        val smsGranted = PermissionHelper.hasSmsPermissions(this)
        val batteryIgnored = PermissionHelper.isBatteryOptimizationIgnored(this)
        val permsBinding = binding.stepPermissions

        PermissionHelper.applyPermissionRowState(
            this,
            notifGranted,
            permsBinding.ivObNotif,
            permsBinding.tvObNotifBadge,
            R.string.btn_grant
        )
        PermissionHelper.applyPermissionRowState(
            this,
            smsGranted,
            permsBinding.ivObSms,
            permsBinding.tvObSmsBadge,
            R.string.btn_grant
        )
        PermissionHelper.applyPermissionRowState(
            this,
            batteryIgnored,
            permsBinding.ivObBattery,
            permsBinding.tvObBatteryBadge,
            R.string.btn_fix
        )

        if (notifGranted &&
            preferencesRepository.canListenForPayments() &&
            !preferencesRepository.isListenerPaused()
        ) {
            PermissionHelper.startKeepAliveServiceSafely(this)
        }
    }

    private fun completeOnboardingAndOpenDashboard() {
        preferencesRepository.setOnboardingComplete(complete = true)
        if (PermissionHelper.isNotificationAccessGranted(this) &&
            preferencesRepository.canListenForPayments() &&
            !preferencesRepository.isListenerPaused()
        ) {
            PermissionHelper.startKeepAliveServiceSafely(this)
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }
}
