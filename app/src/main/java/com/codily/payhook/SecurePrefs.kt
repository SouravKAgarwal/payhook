package com.codily.payhook

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.security.KeyStore
import java.util.Locale
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts sensitive webhook configuration (URL & HMAC secret) at rest using
 * an AES-256-GCM key stored in the Android Keystore, and stores PayHook
 * feature preferences & device identity safely in private SharedPreferences.
 */
object SecurePrefs {
    private const val TAG = "SecurePrefs"
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "paytm_webhook_aes_key"

    private const val SECURE_PREFS_NAME = "webhook_secure_prefs"
    private const val LEGACY_PREFS_NAME = "webhook_prefs"

    private const val KEY_URL = "webhook_url"
    private const val KEY_SECRET = "webhook_secret"
    private const val KEY_SMS_ANTI_SPOOF = "sms_anti_spoof_enabled"
    private const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
    private const val KEY_SHARED_FEED_PUBLISH = "shared_feed_publish_enabled"
    private const val KEY_LISTENER_PAUSED = "listener_paused"
    private const val KEY_BANK_SMS_ENABLED = "bank_sms_enabled"

    private const val KEY_DEVICE_ID = "device_id"
    private const val KEY_DEVICE_NAME = "device_name"
    private const val KEY_PAIRED_ROLE = "paired_device_role"
    private const val KEY_PAIRED_CODE = "paired_code"
    private const val KEY_PAIRED_OWNER_UID = "paired_owner_uid"

    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    @Volatile
    private var migrated = false
    private val keyLock = Any()

    fun getWebhookUrl(context: Context): String {
        val appContext = context.applicationContext
        migrateLegacyIfNeeded(appContext)
        return readDecrypted(appContext, KEY_URL) ?: ""
    }

    fun getWebhookSecret(context: Context): String {
        val appContext = context.applicationContext
        migrateLegacyIfNeeded(appContext)
        return readDecrypted(appContext, KEY_SECRET) ?: ""
    }

    fun saveConfig(context: Context, url: String, secret: String) {
        val appContext = context.applicationContext
        migrateLegacyIfNeeded(appContext)
        securePrefs(appContext).edit {
            if (url.isEmpty()) {
                remove(KEY_URL)
            } else {
                putString(KEY_URL, encrypt(url))
            }
            if (secret.isEmpty()) {
                remove(KEY_SECRET)
            } else {
                putString(KEY_SECRET, encrypt(secret))
            }
        }
    }

    fun isSmsAntiSpoofEnabled(context: Context): Boolean =
        securePrefs(context.applicationContext).getBoolean(KEY_SMS_ANTI_SPOOF, true)

    fun setSmsAntiSpoofEnabled(context: Context, enabled: Boolean) {
        securePrefs(context.applicationContext).edit {
            putBoolean(KEY_SMS_ANTI_SPOOF, enabled)
        }
    }

    fun isBiometricLockEnabled(context: Context): Boolean =
        securePrefs(context.applicationContext).getBoolean(KEY_BIOMETRIC_LOCK, false)

    fun setBiometricLockEnabled(context: Context, enabled: Boolean) {
        securePrefs(context.applicationContext).edit {
            putBoolean(KEY_BIOMETRIC_LOCK, enabled)
        }
    }

    fun isSharedFeedPublishEnabled(context: Context): Boolean =
        securePrefs(context.applicationContext).getBoolean(KEY_SHARED_FEED_PUBLISH, false)

    fun setSharedFeedPublishEnabled(context: Context, enabled: Boolean) {
        securePrefs(context.applicationContext).edit {
            putBoolean(KEY_SHARED_FEED_PUBLISH, enabled)
        }
    }

    fun isListenerPaused(context: Context): Boolean =
        securePrefs(context.applicationContext).getBoolean(KEY_LISTENER_PAUSED, false)

    fun setListenerPaused(context: Context, paused: Boolean) {
        securePrefs(context.applicationContext).edit {
            putBoolean(KEY_LISTENER_PAUSED, paused)
        }
    }

    fun isBankSmsEnabled(context: Context): Boolean =
        securePrefs(context.applicationContext).getBoolean(KEY_BANK_SMS_ENABLED, true)

    fun setBankSmsEnabled(context: Context, enabled: Boolean) {
        securePrefs(context.applicationContext).edit {
            putBoolean(KEY_BANK_SMS_ENABLED, enabled)
        }
    }

    fun getDeviceId(context: Context): String {
        val prefs = securePrefs(context.applicationContext)
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.trim()
        if (!existing.isNullOrEmpty()) return existing
        val generated = "DEV-${UUID.randomUUID().toString().replace("-", "").take(10).uppercase(Locale.US)}"
        prefs.edit { putString(KEY_DEVICE_ID, generated) }
        return generated
    }

    fun setDeviceId(context: Context, deviceId: String) {
        val clean = deviceId.trim()
        if (clean.isEmpty()) return
        securePrefs(context.applicationContext).edit {
            putString(KEY_DEVICE_ID, clean)
        }
    }

    fun getDeviceName(context: Context): String {
        val saved = securePrefs(context.applicationContext).getString(KEY_DEVICE_NAME, null)?.trim()
        if (!saved.isNullOrEmpty()) return saved
        return Build.MODEL?.takeIf { it.isNotBlank() } ?: "This device"
    }

    fun setDeviceName(context: Context, name: String) {
        val trimmed = name.trim().take(40)
        securePrefs(context.applicationContext).edit {
            if (trimmed.isEmpty()) {
                remove(KEY_DEVICE_NAME)
            } else {
                putString(KEY_DEVICE_NAME, trimmed)
            }
        }
    }

    fun getPairedDeviceRole(context: Context): String =
        securePrefs(context.applicationContext).getString(KEY_PAIRED_ROLE, "").orEmpty()

    fun setPairedDeviceRole(context: Context, role: String) {
        securePrefs(context.applicationContext).edit {
            if (role.isBlank()) {
                remove(KEY_PAIRED_ROLE)
            } else {
                putString(KEY_PAIRED_ROLE, role.trim())
            }
        }
    }

    fun getPairedCode(context: Context): String =
        securePrefs(context.applicationContext).getString(KEY_PAIRED_CODE, "").orEmpty()

    fun setPairedCode(context: Context, code: String) {
        securePrefs(context.applicationContext).edit {
            if (code.isBlank()) {
                remove(KEY_PAIRED_CODE)
            } else {
                putString(KEY_PAIRED_CODE, code.trim())
            }
        }
    }

    fun getPairedOwnerUid(context: Context): String =
        securePrefs(context.applicationContext).getString(KEY_PAIRED_OWNER_UID, "").orEmpty()

    fun setPairedOwnerUid(context: Context, ownerUid: String) {
        securePrefs(context.applicationContext).edit {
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

    fun canConfigureWebhooks(context: Context): Boolean =
        !isPairedUserDevice(context)

    fun clearPairing(context: Context) {
        securePrefs(context.applicationContext).edit {
            remove(KEY_PAIRED_ROLE)
            remove(KEY_PAIRED_CODE)
            remove(KEY_PAIRED_OWNER_UID)
            putBoolean(KEY_SHARED_FEED_PUBLISH, false)
        }
    }

    private fun migrateLegacyIfNeeded(context: Context) {
        if (migrated) return
        synchronized(this) {
            if (migrated) return
            val legacy = context.getSharedPreferences(LEGACY_PREFS_NAME, Context.MODE_PRIVATE)
            val legacyUrl = legacy.getString(KEY_URL, null)
            val legacySecret = legacy.getString(KEY_SECRET, null)

            if ((legacyUrl != null) || (legacySecret != null)) {
                val secure = securePrefs(context)
                secure.edit {
                    if (!legacyUrl.isNullOrEmpty() && !secure.contains(KEY_URL)) {
                        putString(KEY_URL, encrypt(legacyUrl))
                    }
                    if (!legacySecret.isNullOrEmpty() && !secure.contains(KEY_SECRET)) {
                        putString(KEY_SECRET, encrypt(legacySecret))
                    }
                }
                legacy.edit { remove(KEY_URL).remove(KEY_SECRET) }
            }
            migrated = true
        }
    }

    private fun securePrefs(context: Context): SharedPreferences =
        context.getSharedPreferences(SECURE_PREFS_NAME, Context.MODE_PRIVATE)

    private fun getOrCreateKey(): SecretKey {
        synchronized(keyLock) {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getKey(KEY_ALIAS, null) as? SecretKey
            return existing ?: run {
                val keyGenerator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE_PROVIDER)
                val spec = KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    .build()
                keyGenerator.init(spec)
                keyGenerator.generateKey()
            }
        }
    }

    private fun encrypt(plaintext: String): String {
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ciphertext = cipher.doFinal(plaintext.toByteArray(Charsets.UTF_8))
        val combined = ByteArray(iv.size + ciphertext.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ciphertext, 0, combined, iv.size, ciphertext.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun readDecrypted(context: Context, key: String): String? {
        val encoded = securePrefs(context).getString(key, null) ?: return null
        return try {
            val combined = Base64.decode(encoded, Base64.NO_WRAP)
            if (combined.size <= GCM_IV_LENGTH) return null
            val iv = combined.copyOfRange(0, GCM_IV_LENGTH)
            val ciphertext = combined.copyOfRange(GCM_IV_LENGTH, combined.size)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(ciphertext), Charsets.UTF_8)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to decrypt preference key", e)
            null
        }
    }
}
