package com.codily.payhook.data.local.prefs

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import com.codily.payhook.core.designsystem.ThemeHelper
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Thread-safe preferences store backed by private [SharedPreferences] with volatile
 * in-memory caching for hot-path identity and toggle reads.
 */
@Singleton
class SecurePreferencesStore @Inject constructor(
    @ApplicationContext context: Context,
) {
    companion object {
        private const val PREFS_NAME = "webhook_secure_prefs"
        private const val LEGACY_PREFS_NAME = "webhook_prefs"

        private const val LEGACY_KEY_URL = "webhook_url"
        private const val LEGACY_KEY_SECRET = "webhook_secret"

        private const val KEY_SMS_ANTI_SPOOF = "sms_anti_spoof_enabled"
        private const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
        private const val KEY_SHARED_FEED_PUBLISH = "shared_feed_publish_enabled"
        private const val KEY_LISTENER_PAUSED = "listener_paused"
        private const val KEY_BANK_SMS_ENABLED = "bank_sms_enabled"
        private const val KEY_ONBOARDING_COMPLETE = "onboarding_complete"
        private const val KEY_PAYMENT_ALERTS_ENABLED = "payment_alerts_enabled"
        private const val KEY_SOUNDBOX_ENABLED = "soundbox_tts_enabled"
        private const val KEY_THEME_MODE = "theme_mode"

        private const val KEY_ADMIN_UID = "admin_uid"
        private const val KEY_PAIRED_DEVICE_ID = "paired_device_id"
        private const val KEY_DEVICE_ID = "device_id"
        private const val KEY_DEVICE_NAME = "device_name"
        private const val KEY_PAIRED_ROLE = "paired_device_role"
        private const val KEY_PAIRED_CODE = "paired_code"
        private const val KEY_PAIRED_OWNER_UID = "paired_owner_uid"
        private const val KEY_LAST_NOTIFIED_UPDATE_VERSION = "last_notified_update_version_code"

        fun readStartupThemeMode(context: Context): String {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            return ThemeHelper.normalizeMode(prefs.getString(KEY_THEME_MODE, null))
        }

        fun readStartupDeviceId(context: Context): String? {
            val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs.getString(KEY_PAIRED_DEVICE_ID, null)?.let { return it }
            return prefs.getString(KEY_DEVICE_ID, null)?.trim()?.takeIf { it.isNotEmpty() }
        }
    }

    private val appContext: Context = context.applicationContext
    private val prefsChangeListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        when (key) {
            null -> {
                cachedDeviceId = null
                cachedDeviceName = null
                cachedPairedRole = null
                cachedPairedOwnerUid = null
                cachedThemeMode = null
                cachedListenerPaused = null
                cachedBankSmsEnabled = null
                cachedAntiSpoofEnabled = null
                cachedSharedPublishEnabled = null
                cachedPaymentAlertsEnabled = null
                cachedSoundboxEnabled = null
                cachedBiometricLockEnabled = null
                cachedOnboardingComplete = null
            }
            KEY_DEVICE_ID -> cachedDeviceId = null
            KEY_DEVICE_NAME -> cachedDeviceName = null
            KEY_PAIRED_ROLE -> cachedPairedRole = null
            KEY_PAIRED_OWNER_UID -> cachedPairedOwnerUid = null
            KEY_THEME_MODE -> cachedThemeMode = null
            KEY_LISTENER_PAUSED -> cachedListenerPaused = null
            KEY_BANK_SMS_ENABLED -> cachedBankSmsEnabled = null
            KEY_SMS_ANTI_SPOOF -> cachedAntiSpoofEnabled = null
            KEY_SHARED_FEED_PUBLISH -> cachedSharedPublishEnabled = null
            KEY_PAYMENT_ALERTS_ENABLED -> cachedPaymentAlertsEnabled = null
            KEY_SOUNDBOX_ENABLED -> cachedSoundboxEnabled = null
            KEY_BIOMETRIC_LOCK -> cachedBiometricLockEnabled = null
            KEY_ONBOARDING_COMPLETE -> cachedOnboardingComplete = null
        }
    }
    private val prefs: SharedPreferences by lazy {
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).also {
            it.registerOnSharedPreferenceChangeListener(prefsChangeListener)
        }
    }

    @Volatile
    private var legacyWebhookCleaned = false

    @Volatile
    private var cachedDeviceId: String? = null

    @Volatile
    private var cachedDeviceName: String? = null

    @Volatile
    private var cachedPairedRole: String? = null

    @Volatile
    private var cachedPairedOwnerUid: String? = null

    @Volatile
    private var cachedThemeMode: String? = null

    @Volatile
    private var cachedListenerPaused: Boolean? = null

    @Volatile
    private var cachedBankSmsEnabled: Boolean? = null

    @Volatile
    private var cachedAntiSpoofEnabled: Boolean? = null

    @Volatile
    private var cachedSharedPublishEnabled: Boolean? = null

    @Volatile
    private var cachedPaymentAlertsEnabled: Boolean? = null

    @Volatile
    private var cachedSoundboxEnabled: Boolean? = null

    @Volatile
    private var cachedBiometricLockEnabled: Boolean? = null

    @Volatile
    private var cachedOnboardingComplete: Boolean? = null

    fun isSmsAntiSpoofEnabled(): Boolean {
        return cachedAntiSpoofEnabled ?: prefs.getBoolean(KEY_SMS_ANTI_SPOOF, true).also {
            cachedAntiSpoofEnabled = it
        }
    }

    fun setSmsAntiSpoofEnabled(enabled: Boolean) {
        cachedAntiSpoofEnabled = enabled
        prefs.edit { putBoolean(KEY_SMS_ANTI_SPOOF, enabled) }
    }

    fun isBiometricLockEnabled(): Boolean {
        return cachedBiometricLockEnabled ?: prefs.getBoolean(KEY_BIOMETRIC_LOCK, false).also {
            cachedBiometricLockEnabled = it
        }
    }

    fun setBiometricLockEnabled(enabled: Boolean) {
        cachedBiometricLockEnabled = enabled
        prefs.edit { putBoolean(KEY_BIOMETRIC_LOCK, enabled) }
    }

    fun isSharedFeedPublishEnabled(): Boolean {
        return cachedSharedPublishEnabled ?: prefs.getBoolean(KEY_SHARED_FEED_PUBLISH, false).also {
            cachedSharedPublishEnabled = it
        }
    }

    fun setSharedFeedPublishEnabled(enabled: Boolean) {
        cachedSharedPublishEnabled = enabled
        prefs.edit { putBoolean(KEY_SHARED_FEED_PUBLISH, enabled) }
    }

    fun isListenerPaused(): Boolean {
        return cachedListenerPaused ?: prefs.getBoolean(KEY_LISTENER_PAUSED, false).also {
            cachedListenerPaused = it
        }
    }

    fun setListenerPaused(paused: Boolean) {
        cachedListenerPaused = paused
        prefs.edit { putBoolean(KEY_LISTENER_PAUSED, paused) }
    }

    fun isBankSmsEnabled(): Boolean {
        return cachedBankSmsEnabled ?: prefs.getBoolean(KEY_BANK_SMS_ENABLED, true).also {
            cachedBankSmsEnabled = it
        }
    }

    fun setBankSmsEnabled(enabled: Boolean) {
        cachedBankSmsEnabled = enabled
        prefs.edit { putBoolean(KEY_BANK_SMS_ENABLED, enabled) }
    }

    fun isOnboardingComplete(): Boolean {
        cleanupLegacyWebhookPrefsIfNeeded()
        val cached = cachedOnboardingComplete
        if (cached == true) return true
        if (prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)) {
            cachedOnboardingComplete = true
            return true
        }
        if (isPairedUserDevice()) {
            cachedOnboardingComplete = true
            prefs.edit { putBoolean(KEY_ONBOARDING_COMPLETE, true) }
            return true
        }
        cachedOnboardingComplete = false
        return false
    }

    fun setOnboardingComplete(complete: Boolean) {
        cachedOnboardingComplete = complete
        prefs.edit { putBoolean(KEY_ONBOARDING_COMPLETE, complete) }
    }

    fun isPaymentAlertsEnabled(): Boolean {
        return cachedPaymentAlertsEnabled ?: prefs.getBoolean(KEY_PAYMENT_ALERTS_ENABLED, true).also {
            cachedPaymentAlertsEnabled = it
        }
    }

    fun setPaymentAlertsEnabled(enabled: Boolean) {
        cachedPaymentAlertsEnabled = enabled
        prefs.edit { putBoolean(KEY_PAYMENT_ALERTS_ENABLED, enabled) }
    }

    fun isSoundboxEnabled(): Boolean {
        return cachedSoundboxEnabled ?: prefs.getBoolean(KEY_SOUNDBOX_ENABLED, false).also {
            cachedSoundboxEnabled = it
        }
    }

    fun setSoundboxEnabled(enabled: Boolean) {
        cachedSoundboxEnabled = enabled
        prefs.edit { putBoolean(KEY_SOUNDBOX_ENABLED, enabled) }
    }

    fun getThemeMode(): String {
        return cachedThemeMode ?: ThemeHelper.normalizeMode(prefs.getString(KEY_THEME_MODE, null)).also {
            cachedThemeMode = it
        }
    }

    fun setThemeMode(mode: String) {
        val normalized = ThemeHelper.normalizeMode(mode)
        cachedThemeMode = normalized
        prefs.edit { putString(KEY_THEME_MODE, normalized) }
    }

    fun getLastNotifiedUpdateVersionCode(): Long =
        prefs.getLong(KEY_LAST_NOTIFIED_UPDATE_VERSION, -1L)

    fun setLastNotifiedUpdateVersionCode(versionCode: Long) {
        prefs.edit { putLong(KEY_LAST_NOTIFIED_UPDATE_VERSION, versionCode) }
    }

    fun getDeviceId(): String {
        prefs.getString(KEY_PAIRED_DEVICE_ID, null)?.let { return it }
        cachedDeviceId?.let { return it }
        synchronized(this) {
            cachedDeviceId?.let { return it }
            val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
            if (!existing.isNullOrEmpty()) {
                cachedDeviceId = existing
                return existing
            }
            val generated = "DEV-${UUID.randomUUID().toString().replace("-", "").take(10).uppercase(Locale.US)}"
            cachedDeviceId = generated
            prefs.edit { putString(KEY_DEVICE_ID, generated) }
            return generated
        }
    }

    fun setDeviceId(deviceId: String) {
        val clean = deviceId.trim()
        if (clean.isEmpty()) return
        prefs.edit { putString(KEY_PAIRED_DEVICE_ID, clean) }
    }

    fun getDeviceName(): String {
        cachedDeviceName?.let { return it }
        val saved = prefs.getString(KEY_DEVICE_NAME, null)?.trim()?.takeUnless { '@' in it }
        val resolved = if (!saved.isNullOrEmpty()) {
            saved
        } else {
            Build.MODEL?.takeIf { it.isNotBlank() } ?: "This device"
        }
        cachedDeviceName = resolved
        return resolved
    }

    fun setDeviceName(name: String) {
        val trimmed = name.trim().take(40)
        if (trimmed.isEmpty() || '@' in name) {
            cachedDeviceName = null
            prefs.edit { remove(KEY_DEVICE_NAME) }
        } else {
            cachedDeviceName = trimmed
            prefs.edit { putString(KEY_DEVICE_NAME, trimmed) }
        }
    }

    fun getPairedDeviceRole(): String {
        return cachedPairedRole ?: prefs.getString(KEY_PAIRED_ROLE, "").orEmpty().also {
            cachedPairedRole = it
        }
    }

    fun setPairedDeviceRole(role: String) {
        val trimmed = role.trim()
        cachedPairedRole = trimmed
        prefs.edit {
            if (trimmed.isEmpty()) remove(KEY_PAIRED_ROLE) else putString(KEY_PAIRED_ROLE, trimmed)
        }
    }

    fun getAdminUid(): String? = prefs.getString(KEY_ADMIN_UID, null)

    fun setAdminUid(uid: String) {
        prefs.edit { putString(KEY_ADMIN_UID, uid) }
    }

    fun getPairedOwnerUid(): String {
        return cachedPairedOwnerUid ?: prefs.getString(KEY_PAIRED_OWNER_UID, "").orEmpty().also {
            cachedPairedOwnerUid = it
        }
    }

    fun setPairedOwnerUid(ownerUid: String) {
        val trimmed = ownerUid.trim()
        cachedPairedOwnerUid = trimmed
        prefs.edit {
            remove(KEY_PAIRED_CODE)
            if (trimmed.isEmpty()) remove(KEY_PAIRED_OWNER_UID) else putString(KEY_PAIRED_OWNER_UID, trimmed)
        }
    }

    fun isPairedRelayDevice(): Boolean =
        (getPairedDeviceRole() == "RELAY") && getPairedOwnerUid().isNotEmpty()

    fun isPairedViewerDevice(): Boolean =
        (getPairedDeviceRole() == "VIEWER") && getPairedOwnerUid().isNotEmpty()

    fun isPairedUserDevice(): Boolean = isPairedRelayDevice() || isPairedViewerDevice()

    fun canListenForPayments(): Boolean = !isPairedViewerDevice()

    fun clearPairing() {
        cachedPairedRole = ""
        cachedPairedOwnerUid = ""
        cachedSharedPublishEnabled = false
        prefs.edit {
            remove(KEY_ADMIN_UID)
            remove(KEY_PAIRED_DEVICE_ID)
            remove(KEY_PAIRED_ROLE)
            remove(KEY_PAIRED_CODE)
            remove(KEY_PAIRED_OWNER_UID)
            putBoolean(KEY_SHARED_FEED_PUBLISH, false)
        }
    }

    private fun cleanupLegacyWebhookPrefsIfNeeded() {
        if (legacyWebhookCleaned) return
        synchronized(this) {
            if (legacyWebhookCleaned) return
            val hadLegacyWebhook = prefs.contains(LEGACY_KEY_URL)
            if (hadLegacyWebhook || prefs.contains(LEGACY_KEY_SECRET)) {
                prefs.edit {
                    if (hadLegacyWebhook && !prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)) {
                        cachedOnboardingComplete = true
                        putBoolean(KEY_ONBOARDING_COMPLETE, true)
                    }
                    remove(LEGACY_KEY_URL)
                    remove(LEGACY_KEY_SECRET)
                }
            }
            val legacy = appContext.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            if (legacy.contains(LEGACY_KEY_URL) || legacy.contains(LEGACY_KEY_SECRET)) {
                legacy.edit {
                    remove(LEGACY_KEY_URL)
                    remove(LEGACY_KEY_SECRET)
                }
            }
            legacyWebhookCleaned = true
        }
    }
}
