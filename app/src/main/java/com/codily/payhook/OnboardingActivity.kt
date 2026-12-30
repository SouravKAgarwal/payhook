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
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.core.designsystem.theme.PayHookSduiTheme
import com.codily.payhook.core.security.PermissionHelper
import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.pairing.PairingTokenCodec
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.sdui.SduiRepository
import com.codily.payhook.features.onboarding.OnboardingScreen
import com.codily.payhook.features.onboarding.OnboardingStep
import com.codily.payhook.features.sdui.widgets.OnboardingUiState
import com.google.mlkit.vision.barcode.common.Barcode
import com.google.mlkit.vision.codescanner.GmsBarcodeScannerOptions
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class OnboardingActivity : FragmentActivity() {

    @Inject
    lateinit var authRepository: AuthRepository

    @Inject
    lateinit var pairingRepository: PairingRepository

    @Inject
    lateinit var preferencesRepository: PreferencesRepository

    @Inject
    lateinit var alertNotifier: PaymentAlertNotifier

    @Inject
    lateinit var sduiRepository: SduiRepository

    companion object {
        const val EXTRA_FROM_SETTINGS = "extra_from_settings"
    }

    private var currentStep by mutableStateOf(OnboardingStep.ROLE_CHOICE)
    private val joiningTeam get() = uiState.joiningTeam
    private var totalSteps by mutableIntStateOf(3)
    private var launchedFromSettings = false
    private var pendingScannedUri: String? = null
    private var permissionsState by mutableStateOf(SystemPermissionsSnapshot())
    private var uiState by mutableStateOf(OnboardingUiState())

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
                            },
                        )
                    } catch (_: ActivityNotFoundException) {
                    }
                }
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

        launchedFromSettings = intent.getBooleanExtra(EXTRA_FROM_SETTINGS, false)
        uiState = uiState.copy(
            adminDeviceName = preferencesRepository.getDeviceName().ifBlank {
                Build.MODEL?.takeIf { it.isNotBlank() } ?: "Admin Phone"
            },
        )
        updatePermissionBadges()
        sduiRepository.startObserving()

        setContent {
            val sduiBundle by sduiRepository.activeBundle.collectAsStateWithLifecycle()
            val themeMode = preferencesRepository.getThemeMode()
            val darkActive = ThemeHelper.isDarkModeActive(themeMode, isSystemInDarkTheme())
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

            PayHookSduiTheme(
                themeConfig = sduiBundle.theme,
                themeMode = themeMode,
            ) {
                OnboardingScreen(
                    bundle = sduiBundle,
                    currentStep = currentStep,
                    totalSteps = totalSteps,
                    launchedFromSettings = launchedFromSettings,
                    permissions = permissionsState,
                    state = uiState,
                    onUpdateState = {
                        if (!uiState.isAdminSubmitting && !uiState.isTeamSubmitting) uiState = it
                    },
                    onStepChange = { next ->
                        uiState = uiState.copy(
                            joiningTeam = next == OnboardingStep.TEAM_PAIR,
                            adminPassword = "",
                            adminError = null,
                            teamError = null,
                        )
                        val alreadySignedIn = joiningTeam && authRepository.currentUserUid() != null &&
                            !authRepository.isOwnerAuthenticated()
                        totalSteps = if (joiningTeam && !alreadySignedIn) 4 else 3
                        if (alreadySignedIn) restoreTeamOrPair() else navigateToStep(OnboardingStep.ADMIN_AUTH)
                    },
                    onBack = ::handleBackNavigation,
                    onSubmitAdmin = ::submitAdminAuth,
                    onSubmitTeam = ::submitTeamPairing,
                    onScanTeamQr = ::scanTeamPairingQr,
                    onPermissionAction = { target ->
                        when (target) {
                            "notification_listener" -> PermissionHelper.openNotificationListenerSettings(this@OnboardingActivity)
                            "sms_permission" -> requestSmsPermissions()
                            "battery_optimization" -> PermissionHelper.openBatteryOptimizationSettings(this@OnboardingActivity)
                        }
                    },
                    onFinish = ::completeOnboardingAndOpenDashboard,
                )
            }
        }
    }

    override fun onResume() {
        super.onResume()
        if (currentStep == OnboardingStep.PERMISSIONS) {
            updatePermissionBadges()
        }
    }

    private fun navigateToStep(step: OnboardingStep) {
        if (step != OnboardingStep.ADMIN_AUTH) uiState = uiState.copy(adminPassword = "")
        currentStep = step
        if (step == OnboardingStep.PERMISSIONS) {
            requestPostNotificationPermissionIfNeeded()
            updatePermissionBadges()
        }
    }

    private fun handleBackNavigation() {
        if (uiState.isAdminSubmitting || uiState.isTeamSubmitting) return
        when (currentStep) {
            OnboardingStep.ROLE_CHOICE -> if (launchedFromSettings) finish()
            OnboardingStep.ADMIN_AUTH,
            OnboardingStep.TEAM_PAIR,
            OnboardingStep.PERMISSIONS -> navigateToStep(OnboardingStep.ROLE_CHOICE)
        }
    }

    private fun submitAdminAuth() {
        if (uiState.isAdminSubmitting) return
        val email = uiState.adminEmail.trim()
        val password = uiState.adminPassword
        val deviceName = uiState.adminDeviceName.trim()
        val createAccount = uiState.isAdminCreateAccount

        if (email.isEmpty() || !email.contains("@")) {
            uiState = uiState.copy(adminError = "Enter a valid email address")
            return
        }
        if (password.length < 6) {
            uiState = uiState.copy(adminError = "Password must be at least 6 characters")
            return
        }
        if (deviceName.isEmpty() || '@' in deviceName) {
            uiState = uiState.copy(adminError = "Enter a name for this device")
            return
        }

        uiState = uiState.copy(adminError = null, isAdminSubmitting = true)
        preferencesRepository.setDeviceName(deviceName)

        authRepository.signIn(email, password, createAccount, joiningTeam) { result ->
            uiState = uiState.copy(isAdminSubmitting = false)
            result.onSuccess {
                uiState = uiState.copy(adminPassword = "", adminEmail = "")
                alertNotifier.resetBaseline()
                if (joiningTeam) restoreTeamOrPair() else navigateToStep(OnboardingStep.PERMISSIONS)
            }.onFailure { err ->
                uiState = uiState.copy(adminError = err.message ?: "Authentication failed")
            }
        }
    }

    private fun restoreTeamOrPair() {
        uiState = uiState.copy(isAdminSubmitting = true)
        pairingRepository.restoreTeamMembership { device ->
            uiState = uiState.copy(isAdminSubmitting = false)
            if (device == null) {
                navigateToStep(OnboardingStep.TEAM_PAIR)
            } else if (device.role == "RELAY") {
                totalSteps -= 1
                navigateToStep(OnboardingStep.PERMISSIONS)
            } else {
                completeOnboardingAndOpenDashboard()
            }
        }
    }

    private fun submitTeamPairing() {
        if (uiState.isTeamSubmitting) return
        val rawDigits = uiState.teamPairCode.trim()
        val customDeviceName = uiState.teamDeviceName.trim().ifEmpty { null }
        val normalized = Formatters.normalizePairingToken(rawDigits)
        if (normalized == null) {
            uiState = uiState.copy(teamError = "Enter the full pairing token or scan the Admin QR code")
            return
        }

        val payloadToClaim = pendingScannedUri?.takeIf {
            PairingTokenCodec.parsePairingCode(it) == normalized
        } ?: normalized
        pendingScannedUri = null

        uiState = uiState.copy(teamError = null, isTeamSubmitting = true)

        pairingRepository.claimPairingToken(payloadToClaim, customDeviceName) { result ->
            uiState = uiState.copy(isTeamSubmitting = false)
            val paired = result.getOrNull()
            if (paired != null) {
                alertNotifier.resetBaseline()
                Toast.makeText(this, "Connected as ${paired.deviceName}", Toast.LENGTH_SHORT).show()
                if (paired.role == "RELAY") {
                    navigateToStep(OnboardingStep.PERMISSIONS)
                } else {
                    completeOnboardingAndOpenDashboard()
                }
            } else {
                val err = result.exceptionOrNull()
                uiState = uiState.copy(teamError = err?.message ?: "Pairing failed")
            }
        }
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
                    uiState = uiState.copy(teamError = "QR code is not a valid PayHook pairing token")
                } else {
                    pendingScannedUri = rawValue
                    uiState = uiState.copy(
                        teamPairCode = Formatters.formatPairingTokenForDisplay(payload.token).removePrefix("PHK-"),
                        teamError = null,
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
                Manifest.permission.POST_NOTIFICATIONS,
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
        smsPermissionLauncher.launch(perms)
    }

    private fun updatePermissionBadges() {
        permissionsState = SystemPermissionsSnapshot(
            notifGranted = PermissionHelper.isNotificationAccessGranted(this),
            smsGranted = PermissionHelper.hasSmsPermissions(this),
            batteryIgnored = PermissionHelper.isBatteryOptimizationIgnored(this),
            isOnline = true,
        )
        if (PermissionHelper.shouldRunKeepAliveService(this, preferencesRepository)) {
            PermissionHelper.startKeepAliveServiceSafely(this)
        }
    }

    private fun completeOnboardingAndOpenDashboard() {
        if (authRepository.getActiveEcosystemOwnerUid() == null || (joiningTeam && !preferencesRepository.isPairedUserDevice())) {
            navigateToStep(OnboardingStep.ROLE_CHOICE)
            return
        }
        preferencesRepository.setOnboardingComplete(complete = true)
        if (PermissionHelper.shouldRunKeepAliveService(this, preferencesRepository)) {
            PermissionHelper.startKeepAliveServiceSafely(this)
        }
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK
        }
        startActivity(intent)
        finish()
    }
}
