package com.codily.payhook

import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import com.codily.payhook.databinding.LayoutLockOverlayBinding
import java.util.Locale

class BiometricLockController(
    private val activity: AppCompatActivity,
    private val binding: LayoutLockOverlayBinding,
    private val onLockStateChanged: (Boolean) -> Unit = {},
    private val onLockDisabledFallback: () -> Unit,
) {

    enum class UnlockMode {
        BIOMETRIC,
        PIN
    }

    enum class BiometricModality {
        FINGERPRINT,
        FACE,
        FACE_OR_FINGERPRINT,
        NONE
    }

    companion object {
        fun resolveBiometricModality(
            biometricAvailable: Boolean,
            buttonLabel: CharSequence?,
            settingName: CharSequence?,
            hasFaceFeature: Boolean,
            hasFingerprintFeature: Boolean,
        ): BiometricModality {
            if (!biometricAvailable) return BiometricModality.NONE
            val combined = "${buttonLabel?.toString().orEmpty()} ${settingName?.toString().orEmpty()}".lowercase(Locale.ROOT)
            val mentionsFace = combined.contains("face")
            val mentionsFingerprint = combined.contains("fingerprint")
            return when {
                mentionsFace && mentionsFingerprint -> BiometricModality.FACE_OR_FINGERPRINT
                mentionsFace -> BiometricModality.FACE
                mentionsFingerprint -> BiometricModality.FINGERPRINT
                hasFaceFeature && hasFingerprintFeature -> BiometricModality.FACE_OR_FINGERPRINT
                hasFaceFeature -> BiometricModality.FACE
                else -> BiometricModality.FINGERPRINT
            }
        }
    }

    var isUnlockedThisSession = false
        private set
    private var lastBackgroundedElapsedMs = 0L
    private var isAuthPromptShowing = false
    var suppressNextBackgroundLock = false
    private var biometricPrompt: BiometricPrompt? = null
    private var activeUnlockMode = UnlockMode.BIOMETRIC
    private var pendingUnlockMode: UnlockMode? = null

    fun bindActions() {
        ensureBiometricPrompt()
        binding.flBioPad.setOnClickListener {
            val mode = if (isBiometricAvailable()) UnlockMode.BIOMETRIC else UnlockMode.PIN
            promptBiometricUnlock(mode, forceRestart = true)
        }
        binding.btnUnlock.setOnClickListener {
            promptBiometricUnlock(UnlockMode.BIOMETRIC, forceRestart = true)
        }
        binding.btnUnlockPin.setOnClickListener {
            promptBiometricUnlock(UnlockMode.PIN, forceRestart = true)
        }
    }

    fun onLockPreferenceToggled(enabled: Boolean) {
        lastBackgroundedElapsedMs = 0L
        if (enabled) {
            isUnlockedThisSession = true
        }
    }

    fun onActivityStop(isChangingConfigurations: Boolean) {
        if (!isChangingConfigurations) {
            if (suppressNextBackgroundLock) {
                suppressNextBackgroundLock = false
            } else if (isUnlockedThisSession) {
                lastBackgroundedElapsedMs = SystemClock.elapsedRealtime()
            }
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
        val lockEnabled = SecurePrefs.isBiometricLockEnabled(activity)
        val shouldRelock = MainActivity.shouldRelockAfterBackground(
            lockEnabled = lockEnabled,
            isUnlockedThisSession = isUnlockedThisSession,
            lastBackgroundedElapsedMs = lastBackgroundedElapsedMs,
            nowElapsedMs = SystemClock.elapsedRealtime()
        )
        if (!shouldRelock) {
            lastBackgroundedElapsedMs = 0L
            binding.lockOverlay.visibility = View.GONE
            onLockStateChanged(false)
            return
        }
        isUnlockedThisSession = false
        lastBackgroundedElapsedMs = 0L
        val modality = configureLockOverlayOptions()
        binding.lockOverlay.visibility = View.VISIBLE
        onLockStateChanged(true)
        if (!isAuthPromptShowing) {
            val initialMode = if (modality == BiometricModality.NONE) {
                UnlockMode.PIN
            } else {
                UnlockMode.BIOMETRIC
            }
            binding.lockOverlay.post {
                if (!activity.isFinishing && !activity.isDestroyed && !isUnlockedThisSession && !isAuthPromptShowing) {
                    promptBiometricUnlock(initialMode, forceRestart = false)
                }
            }
        }
    }

    private fun biometricAuthenticators(): Int {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            BiometricManager.Authenticators.BIOMETRIC_STRONG or
                BiometricManager.Authenticators.BIOMETRIC_WEAK
        } else {
            @Suppress("DEPRECATION")
            BiometricManager.Authenticators.BIOMETRIC_WEAK
        }
    }

    private fun isBiometricAvailable(): Boolean {
        val manager = BiometricManager.from(activity)
        return manager.canAuthenticate(biometricAuthenticators()) == BiometricManager.BIOMETRIC_SUCCESS
    }

    private fun hasFaceHardware(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            activity.packageManager.hasSystemFeature(PackageManager.FEATURE_FACE)
        } else {
            activity.packageManager.hasSystemFeature("android.hardware.biometrics.face")
        }
    }

    private fun hasFingerprintHardware(): Boolean {
        return activity.packageManager.hasSystemFeature(PackageManager.FEATURE_FINGERPRINT)
    }

    private fun detectModality(): BiometricModality {
        val bioReady = isBiometricAvailable()
        if (!bioReady) return BiometricModality.NONE
        val strings = try {
            BiometricManager.from(activity).getStrings(biometricAuthenticators())
        } catch (_: Exception) {
            null
        }
        return resolveBiometricModality(
            biometricAvailable = true,
            buttonLabel = strings?.buttonLabel,
            settingName = strings?.settingName,
            hasFaceFeature = hasFaceHardware(),
            hasFingerprintFeature = hasFingerprintHardware()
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
                    }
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
                    binding.lockOverlay.visibility = View.GONE
                    onLockStateChanged(false)
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    isAuthPromptShowing = false
                    val nextQueued = pendingUnlockMode
                    pendingUnlockMode = null
                    if (nextQueued != null) {
                        binding.lockOverlay.post {
                            promptBiometricUnlock(nextQueued, forceRestart = false)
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

                override fun onAuthenticationFailed() {}
            }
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
            SecurePrefs.setBiometricLockEnabled(activity, enabled = false)
            onLockDisabledFallback()
            isUnlockedThisSession = true
            lastBackgroundedElapsedMs = 0L
            binding.lockOverlay.visibility = View.GONE
            onLockStateChanged(false)
            return
        }

        val biometricReady = isBiometricAvailable()
        val resolvedMode = if (mode != UnlockMode.PIN && !biometricReady) {
            UnlockMode.PIN
        } else {
            mode
        }
        activeUnlockMode = resolvedMode

        val infoBuilder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(activity.getString(R.string.lock_title))
            .setSubtitle(activity.getString(R.string.lock_subtitle))

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            when (resolvedMode) {
                UnlockMode.PIN -> {
                    infoBuilder.setAllowedAuthenticators(BiometricManager.Authenticators.DEVICE_CREDENTIAL)
                }
                UnlockMode.BIOMETRIC -> {
                    infoBuilder
                        .setAllowedAuthenticators(biometricAuthenticators())
                        .setConfirmationRequired(false)
                        .setNegativeButtonText(activity.getString(R.string.btn_unlock_pin))
                }
            }
        } else {
            if (resolvedMode == UnlockMode.PIN) {
                @Suppress("DEPRECATION")
                infoBuilder.setDeviceCredentialAllowed(true)
            } else {
                infoBuilder
                    .setConfirmationRequired(false)
                    .setNegativeButtonText(activity.getString(R.string.btn_unlock_pin))
            }
        }

        try {
            val prompt = ensureBiometricPrompt()
            isAuthPromptShowing = true
            prompt.authenticate(infoBuilder.build())
        } catch (e: Exception) {
            isAuthPromptShowing = false
            Toast.makeText(
                activity,
                e.message ?: "Unable to start biometric unlock",
                Toast.LENGTH_SHORT
            ).show()
        }
    }
}
