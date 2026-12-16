package com.codily.payhook

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit
import java.util.Locale
import java.util.UUID

/**
 * Stores PayHook feature preferences, device identity, and pairing state safely in private SharedPreferences.
 * Cleans up legacy webhook-only preferences while preserving onboarding and pairing state on upgrade.
 */
object SecurePrefs {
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

    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_PAIRED_ROLE = "paired_device_role"
    private const val KEY_PAIRED_CODE = "paired_code"
    private const val KEY_PAIRED_OWNER_UID = "paired_owner_uid"
    private const val KEY_RETENTION_DAYS = "local_retention_days"
    private const val KEY_LAST_NOTIFIED_UPDATE_VERSION = "last_notified_update_version_code"

    @Volatile
    private var legacyWebhookCleaned = false

    private fun cleanupLegacyWebhookPrefsIfNeeded(context: Context) {
        if (legacyWebhookCleaned) return
        synchronized(this) {
            if (legacyWebhookCleaned) return
            val prefs = appPrefs(context)
            val hadLegacyWebhook = prefs.contains(LEGACY_KEY_URL)
            if (hadLegacyWebhook || prefs.contains(LEGACY_KEY_SECRET)) {
                prefs.edit {
                    if (hadLegacyWebhook && !prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)) {
                        putBoolean(KEY_ONBOARDING_COMPLETE, true)
                    }
                    remove(LEGACY_KEY_URL)
                    remove(LEGACY_KEY_SECRET)
                }
            }
            val legacy = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            if (legacy.contains(LEGACY_KEY_URL) || legacy.contains(LEGACY_KEY_SECRET)) {
                legacy.edit {
                    remove(LEGACY_KEY_URL)
                    remove(LEGACY_KEY_SECRET)
                }
            }
            legacyWebhookCleaned = true
        }
    }

    fun isSmsAntiSpoofEnabled(context: Context): Boolean =
        appPrefs(context.applicationContext).getBoolean(KEY_SMS_ANTI_SPOOF, true)

    fun setSmsAntiSpoofEnabled(context: Context, enabled: Boolean) {
        appPrefs(context.applicationContext).edit(commit = true) {
            putBoolean(KEY_SMS_ANTI_SPOOF, enabled)
        }
    }

    fun isBiometricLockEnabled(context: Context): Boolean =
        appPrefs(context.applicationContext).getBoolean(KEY_BIOMETRIC_LOCK, false)

    fun setBiometricLockEnabled(context: Context, enabled: Boolean) {
        appPrefs(context.applicationContext).edit(commit = true) {
            putBoolean(KEY_BIOMETRIC_LOCK, enabled)
        }
    }

    fun isSharedFeedPublishEnabled(context: Context): Boolean =
        appPrefs(context.applicationContext).getBoolean(KEY_SHARED_FEED_PUBLISH, false)

    fun setSharedFeedPublishEnabled(context: Context, enabled: Boolean) {
        appPrefs(context.applicationContext).edit {
            putBoolean(KEY_SHARED_FEED_PUBLISH, enabled)
        }
    }

    fun isListenerPaused(context: Context): Boolean =
        appPrefs(context.applicationContext).getBoolean(KEY_LISTENER_PAUSED, false)

    fun setListenerPaused(context: Context, paused: Boolean) {
        appPrefs(context.applicationContext).edit {
            putBoolean(KEY_LISTENER_PAUSED, paused)
        }
    }

    fun isBankSmsEnabled(context: Context): Boolean =
        appPrefs(context.applicationContext).getBoolean(KEY_BANK_SMS_ENABLED, true)

    fun setBankSmsEnabled(context: Context, enabled: Boolean) {
        appPrefs(context.applicationContext).edit(commit = true) {
            putBoolean(KEY_BANK_SMS_ENABLED, enabled)
        }
    }

    fun isOnboardingComplete(context: Context): Boolean {
        val appContext = context.applicationContext
        cleanupLegacyWebhookPrefsIfNeeded(appContext)
        val prefs = appPrefs(appContext)
        if (prefs.getBoolean(KEY_ONBOARDING_COMPLETE, false)) return true
        if (isPairedUserDevice(appContext)) {
            prefs.edit { putBoolean(KEY_ONBOARDING_COMPLETE, true) }
            return true
        }
        return false
    }

    fun setOnboardingComplete(context: Context, complete: Boolean) {
        appPrefs(context.applicationContext).edit {
            putBoolean(KEY_ONBOARDING_COMPLETE, complete)
        }
    }

    fun isPaymentNotificationAlertsEnabled(context: Context): Boolean =
        appPrefs(context.applicationContext).getBoolean(KEY_PAYMENT_ALERTS_ENABLED, true)

    fun setPaymentNotificationAlertsEnabled(context: Context, enabled: Boolean) {
        appPrefs(context.applicationContext).edit(commit = true) {
            putBoolean(KEY_PAYMENT_ALERTS_ENABLED, enabled)
        }
    }

    fun isSoundboxEnabled(context: Context): Boolean =
        appPrefs(context.applicationContext).getBoolean(KEY_SOUNDBOX_ENABLED, false)

    fun setSoundboxEnabled(context: Context, enabled: Boolean) {
        appPrefs(context.applicationContext).edit(commit = true) {
            putBoolean(KEY_SOUNDBOX_ENABLED, enabled)
        }
    }

    fun getThemeMode(context: Context): String {
        val stored = appPrefs(context.applicationContext).getString(KEY_THEME_MODE, null)
        return com.codily.payhook.core.designsystem.ThemeHelper.normalizeMode(stored)
    }

    fun setThemeMode(context: Context, mode: String) {
        val normalized = com.codily.payhook.core.designsystem.ThemeHelper.normalizeMode(mode)
        appPrefs(context.applicationContext).edit(commit = true) {
            putString(KEY_THEME_MODE, normalized)
        }
    }

    fun getRetentionDays(context: Context): Int {
        val raw = appPrefs(context.applicationContext).getInt(KEY_RETENTION_DAYS, 30)
        return when (raw) {
            14, 30, 90 -> raw
            else -> 30
        }
    }

    fun setRetentionDays(context: Context, days: Int) {
        val safeDays = when (days) {
            14, 30, 90 -> days
            else -> 30
        }
        appPrefs(context.applicationContext).edit(commit = true) {
            putInt(KEY_RETENTION_DAYS, safeDays)
        }
    }

    fun getLastNotifiedUpdateVersionCode(context: Context): Long =
        appPrefs(context.applicationContext).getLong(KEY_LAST_NOTIFIED_UPDATE_VERSION, -1L)

    fun setLastNotifiedUpdateVersionCode(context: Context, versionCode: Long) {
        appPrefs(context.applicationContext).edit(commit = true) {
            putLong(KEY_LAST_NOTIFIED_UPDATE_VERSION, versionCode)
        }
    }

    fun getDeviceId(context: Context): String {
        val prefs = appPrefs(context.applicationContext)
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) return existing
        val generated = "DEV-${UUID.randomUUID().toString().replace("-", "").take(10).uppercase(Locale.US)}"
        prefs.edit { putString(KEY_DEVICE_ID, generated) }
        return generated
    }

    fun setDeviceId(context: Context, deviceId: String) {
        val clean = deviceId.trim()
        if (clean.isEmpty()) return
        appPrefs(context.applicationContext).edit {
            putString(KEY_DEVICE_ID, clean)
        }
    }

    fun getDeviceName(context: Context): String {
        val saved = appPrefs(context.applicationContext).getString(KEY_DEVICE_NAME, null)?.trim()
        if (!saved.isNullOrEmpty()) return saved
        return Build.MODEL?.takeIf { it.isNotBlank() } ?: "This device"
    }

    fun setDeviceName(context: Context, name: String) {
        val trimmed = name.trim().take(40)
        appPrefs(context.applicationContext).edit {
            if (trimmed.isEmpty()) {
                remove(KEY_DEVICE_NAME)
            } else {
                putString(KEY_DEVICE_NAME, trimmed)
            }
        }
    }

    fun getPairedDeviceRole(context: Context): String =
        appPrefs(context.applicationContext).getString(KEY_PAIRED_ROLE, "").orEmpty()

    fun setPairedDeviceRole(context: Context, role: String) {
        appPrefs(context.applicationContext).edit {
            if (role.isBlank()) {
                remove(KEY_PAIRED_ROLE)
            } else {
                putString(KEY_PAIRED_ROLE, role.trim())
            }
        }
    }

    fun getPairedOwnerUid(context: Context): String =
        appPrefs(context.applicationContext).getString(KEY_PAIRED_OWNER_UID, "").orEmpty()

    fun setPairedOwnerUid(context: Context, ownerUid: String) {
        appPrefs(context.applicationContext).edit {
            remove(KEY_PAIRED_CODE)
            if (ownerUid.isBlank()) {
                remove(KEY_PAIRED_OWNER_UID)
            } else {
                putString(KEY_PAIRED_OWNER_UID, ownerUid.trim())
            }
        }
    }

    fun isPairedRelayDevice(context: Context): Boolean =
        getPairedDeviceRole(context) == "RELAY" && getPairedOwnerUid(context).isNotEmpty()

    fun isPairedViewerDevice(context: Context): Boolean =
        getPairedDeviceRole(context) == "VIEWER" && getPairedOwnerUid(context).isNotEmpty()

    fun isPairedUserDevice(context: Context): Boolean =
        isPairedRelayDevice(context) || isPairedViewerDevice(context)

    fun canListenForPayments(context: Context): Boolean =
        !isPairedViewerDevice(context)

    fun clearPairing(context: Context) {
        appPrefs(context.applicationContext).edit {
            remove(KEY_PAIRED_ROLE)
            remove(KEY_PAIRED_CODE)
            remove(KEY_PAIRED_OWNER_UID)
            putBoolean(KEY_SHARED_FEED_PUBLISH, false)
        }
    }

    private fun appPrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
