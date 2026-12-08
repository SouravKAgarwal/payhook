package com.codily.paymentwebhook

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.util.Log
import androidx.core.content.edit
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Encrypts sensitive webhook configuration (URL & HMAC secret) at rest using
 * an AES-256-GCM key stored in the Android Keystore, and stores PayHook
 * feature preferences safely in private SharedPreferences.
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
    private const val KEY_HEARTBEAT_ENABLED = "heartbeat_enabled"
    private const val KEY_HEARTBEAT_URL = "heartbeat_url"
    private const val KEY_BIOMETRIC_LOCK = "biometric_lock_enabled"
    private const val KEY_SHARED_FEED_PUBLISH = "shared_feed_publish_enabled"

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

    fun isHeartbeatEnabled(context: Context): Boolean =
        securePrefs(context.applicationContext).getBoolean(KEY_HEARTBEAT_ENABLED, false)

    fun setHeartbeatEnabled(context: Context, enabled: Boolean) {
        securePrefs(context.applicationContext).edit {
            putBoolean(KEY_HEARTBEAT_ENABLED, enabled)
        }
    }

    fun getHeartbeatUrl(context: Context): String {
        val appContext = context.applicationContext
        return readDecrypted(appContext, KEY_HEARTBEAT_URL) ?: ""
    }

    fun setHeartbeatUrl(context: Context, url: String) {
        val appContext = context.applicationContext
        securePrefs(appContext).edit {
            if (url.isBlank()) {
                remove(KEY_HEARTBEAT_URL)
            } else {
                putString(KEY_HEARTBEAT_URL, encrypt(url.trim()))
            }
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
