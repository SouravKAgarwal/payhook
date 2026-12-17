package com.codily.payhook.features.shell

import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.codily.payhook.MainActivity
import com.codily.payhook.R
import com.codily.payhook.databinding.LayoutLockOverlayBinding
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.google.android.material.color.MaterialColors
import java.util.Locale

class BiometricLockController(
    private val activity: AppCompatActivity,
    private val binding: LayoutLockOverlayBinding,
    private val preferencesRepository: PreferencesRepository,
    private val onLockStateChanged: (Boolean) -> Unit = {},
    private val onLockDisabledFallback: () -> Unit,
) {
    enum class UnlockMode {
        BIOMETRIC,
        PIN,
    }

    enum class BiometricModality {
        FINGERPRINT,
        FACE,
        FACE_OR_FINGERPRINT,
        NONE,
    }

    companion object {
        internal fun resolveBiometricModality(
            isBiometricAvailable: Boolean,
            biometricPromptTitle: CharSequence? = null,
            biometricButtonLabel: CharSequence? = null,
            hasFaceHardware: Boolean = false,
            hasFingerprintHardware: Boolean = false,
        ): BiometricModality {
            if (!isBiometricAvailable) return BiometricModality.NONE
            val labelText = buildString {
                if (!biometricPromptTitle.isNullOrBlank()) append(biometricPromptTitle).append(' ')
                if (!biometricButtonLabel.isNullOrBlank()) append(biometricButtonLabel)
            }.lowercase(Locale.ROOT)
            val mentionsFace = labelText.contains("face")
            val mentionsFingerprint = labelText.contains("fingerprint") || labelText.contains("touch")
            return when {
                (mentionsFace && mentionsFingerprint) || (hasFaceHardware && hasFingerprintHardware) ->
                    BiometricModality.FACE_OR_FINGERPRINT
                mentionsFace || hasFaceHardware -> BiometricModality.FACE
                mentionsFingerprint || hasFingerprintHardware -> BiometricModality.FINGERPRINT
                else -> BiometricModality.FINGERPRINT
            }
        }
    }

    var isUnlockedThisSession: Boolean = false
        private set
    private var lastBackgroundedElapsedMs: Long = 0L
    private var isAuthPromptShowing = false
    var suppressNextBackgroundLock = false
    private var biometricPrompt: BiometricPrompt? = null
    private var activeUnlockMode: UnlockMode = UnlockMode.BIOMETRIC
    private var pendingUnlockMode: UnlockMode? = null

    fun bindActions() {
        binding.flBioPad.setOnClickListener {
            promptBiometricUnlock(UnlockMode.BIOMETRIC)
        }
        binding.btnUnlock.setOnClickListener {
            promptBiometricUnlock(UnlockMode.BIOMETRIC, forceRestart = true)
        }
        binding.btnUnlockPin.setOnClickListener {
            promptBiometricUnlock(UnlockMode.PIN, forceRestart = true)
        }
    }

    fun onLockPreferenceToggled(enabled: Boolean) {
        isUnlockedThisSession = true
        if (!enabled) {
            lastBackgroundedElapsedMs = 0L
            setOverlayVisible(false)
            onLockStateChanged(false)
        }
    }

    fun onActivityStop(changingConfigurations: Boolean) {
        if (!changingConfigurations && isUnlockedThisSession) {
            if (suppressNextBackgroundLock) {
                suppressNextBackgroundLock = false
                return
            }
            lastBackgroundedElapsedMs = SystemClock.elapsedRealtime()
        }
    }

    fun canDeviceAuthenticate(): Boolean {
        val manager = BiometricManager.from(activity)
        val authenticators = biometricAuthenticators() or
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        return manager.canAuthenticate(authenticators) == BiometricManager.BIOMETRIC_SUCCESS
    }

    fun enforceIfEnabled(prefsLoaded: Boolean) {
        if (!prefsLoaded) return
        val lockEnabled = preferencesRepository.isBiometricLockEnabled()
        val shouldRelock = MainActivity.shouldRelockAfterBackground(
            lockEnabled = lockEnabled,
            isUnlockedThisSession = isUnlockedThisSession,
            lastBackgroundedElapsedMs = lastBackgroundedElapsedMs,
            nowElapsedMs = SystemClock.elapsedRealtime(),
        )

        if (!lockEnabled) {
            isUnlockedThisSession = true
            lastBackgroundedElapsedMs = 0L
            setOverlayVisible(false)
            onLockStateChanged(false)
            return
        }

        if (shouldRelock) {
            isUnlockedThisSession = false
            lastBackgroundedElapsedMs = 0L
        }

        if (!isUnlockedThisSession) {
            val modality = configureLockOverlayOptions()
            setOverlayVisible(true)
            onLockStateChanged(true)
            val initialMode = if (modality == BiometricModality.NONE) {
                UnlockMode.PIN
            } else {
                UnlockMode.BIOMETRIC
            }
            binding.lockOverlay.post {
                if (!isUnlockedThisSession && !activity.isFinishing && !activity.isDestroyed) {
                    promptBiometricUnlock(initialMode)
                }
            }
        } else {
            setOverlayVisible(false)
            onLockStateChanged(false)
        }
    }

    private fun setOverlayVisible(visible: Boolean) {
        if (visible) {
            val surfaceColor = MaterialColors.getColor(
                binding.lockOverlay,
                com.google.android.material.R.attr.colorSurface,
            )
            binding.lockOverlay.setBackgroundColor(surfaceColor)
            binding.lockOverlay.visibility = View.VISIBLE
        } else {
            binding.lockOverlay.visibility = View.GONE
            binding.lockOverlay.background = null
        }
    }

    private fun biometricAuthenticators(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
    }

    private fun isBiometricAvailable(): Boolean {
        val manager = BiometricManager.from(activity)
        return manager.canAuthenticate(biometricAuthenticators()) == BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun hasFaceHardware(): Boolean {
        return (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) && try {
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_FACE)
        } catch (_: Exception) {
            false
        }
    }

    private fun hasFingerprintHardware(): Boolean {
        return try {
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
        } catch (_: Exception) {
            false
        }
    }

    private fun detectModality(): BiometricModality {
        val manager = BiometricManager.from(activity)
        val strings = try {
            manager.getStrings(biometricAuthenticators())
        } catch (_: Exception) {
            null
        }
        return resolveBiometricModality(
            isBiometricAvailable = isBiometricAvailable(),
            biometricPromptTitle = strings?.promptMessage,
            biometricButtonLabel = strings?.buttonLabel,
            hasFaceHardware = hasFaceHardware(),
            hasFingerprintHardware = hasFingerprintHardware(),
        )
    }

    private fun configureLockOverlayOptions(): BiometricModality {
        val modality = detectModality()
        when (modality) {
            BiometricModality.FACE -> {
                binding.btnUnlock.visibility = View.VISIBLE
                binding.btnUnlock.setText(R.string.btn_unlock_face)
                binding.btnUnlock.setIconResource(R.drawable.ic_face_unlock)
                binding.ivBioIcon.setImageResource(R.drawable.ic_face_unlock)
                binding.tvLockFooterNote.setText(R.string.lock_footer_note)
            }
            BiometricModality.FACE_OR_FINGERPRINT -> {
                binding.btnUnlock.visibility = View.VISIBLE
                binding.btnUnlock.setText(R.string.btn_unlock_biometric)
                binding.btnUnlock.setIconResource(R.drawable.ic_face_unlock)
                binding.ivBioIcon.setImageResource(R.drawable.ic_face_unlock)
                binding.tvLockFooterNote.setText(R.string.lock_footer_note)
            }
            BiometricModality.FINGERPRINT -> {
                binding.btnUnlock.visibility = View.VISIBLE
                binding.btnUnlock.setText(R.string.btn_unlock)
                binding.btnUnlock.setIconResource(R.drawable.ic_fingerprint)
                binding.ivBioIcon.setImageResource(R.drawable.ic_fingerprint)
                binding.tvLockFooterNote.setText(
                    if (hasFaceHardware()) {
                        R.string.lock_footer_face_unavailable_note
                    } else {
                        R.string.lock_footer_note
                    },
                )
            }
            BiometricModality.NONE -> {
                binding.btnUnlock.visibility = View.GONE
                binding.ivBioIcon.setImageResource(R.drawable.ic_pin)
                binding.tvLockFooterNote.setText(R.string.lock_footer_note)
            }
        }
        binding.btnUnlockPin.visibility = View.VISIBLE
        return modality
    }

    private fun ensureBiometricPrompt(): BiometricPrompt {
        biometricPrompt?.let { return it }
        val executor = ContextCompat.getMainExecutor(activity)
        return BiometricPrompt(
            activity,
            executor,
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    isAuthPromptShowing = false
                    pendingUnlockMode = null
                    isUnlockedThisSession = true
                    lastBackgroundedElapsedMs = 0L
                    setOverlayVisible(false)
                    onLockStateChanged(false)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isAuthPromptShowing = false
                    val queued = pendingUnlockMode
                    pendingUnlockMode = null
                    if (queued != null) {
                        binding.lockOverlay.post {
                            promptBiometricUnlock(queued, forceRestart = false)
                        }
                        return
                    }
                    if ((errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON) &&
                        (activeUnlockMode != UnlockMode.PIN)
                    ) {
                        binding.lockOverlay.post {
                            promptBiometricUnlock(UnlockMode.PIN, forceRestart = false)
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
                            Toast.makeText(activity, errString, Toast.LENGTH_SHORT).show()
                            if ((activeUnlockMode != UnlockMode.PIN) && canDeviceAuthenticate()) {
                                binding.lockOverlay.post {
                                    promptBiometricUnlock(UnlockMode.PIN, forceRestart = false)
                                }
                            }
                        }
                        else -> {
                            if (errString.isNotBlank()) {
                                Toast.makeText(activity, errString, Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                override fun onAuthenticationFailed() = Unit
            },
        ).also { biometricPrompt = it }
    }

    private fun promptBiometricUnlock(mode: UnlockMode, forceRestart: Boolean = false) {
        if (activity.isFinishing || activity.isDestroyed || activity.supportFragmentManager.isStateSaved) return
        if (isAuthPromptShowing) {
            if (!forceRestart || (mode == activeUnlockMode)) return
            pendingUnlockMode = mode
            try {
                biometricPrompt?.cancelAuthentication()
            } catch (_: Exception) {
                isAuthPromptShowing = false
                pendingUnlockMode = null
            }
            if (isAuthPromptShowing) return
        }
        if (!canDeviceAuthenticate()) {
            preferencesRepository.setBiometricLockEnabled(enabled = false)
            onLockDisabledFallback()
            isUnlockedThisSession = true
            lastBackgroundedElapsedMs = 0L
            setOverlayVisible(false)
            onLockStateChanged(false)
            return
        }

        val resolvedMode = if ((mode == UnlockMode.BIOMETRIC) && !isBiometricAvailable()) {
            UnlockMode.PIN
        } else {
            mode
        }
        activeUnlockMode = resolvedMode

        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.lock_title))
            .setSubtitle(activity.getString(R.string.lock_subtitle))

        val pinAuthenticators = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.DEVICE_CREDENTIAL
        } else {
            BiometricManager.Authenticators.BIOMETRIC_WEAK or
                BiometricManager.Authenticators.DEVICE_CREDENTIAL
        }

        if (resolvedMode == UnlockMode.PIN) {
            infoBuilder.setAllowedAuthenticators(pinAuthenticators)
        } else {
            infoBuilder
                .setAllowedAuthenticators(biometricAuthenticators())
                .setConfirmationRequired(false)
                .setNegativeButtonText(activity.getString(R.string.btn_unlock_pin))
        }

        isAuthPromptShowing = true
        try {
            ensureBiometricPrompt().authenticate(infoBuilder.build())
        } catch (_: Exception) {
            isAuthPromptShowing = false
        }
    }
}
