package com.codily.payhook.data.remote

import android.util.Log
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Firebase Realtime Database node constants, key sanitization, and snapshot mapping.
 */
object FirebaseSchema {
    private const val TAG = "FirebaseSchema"

    const val NODE_ECOSYSTEMS = "ecosystems"
    const val NODE_DEVICES = "devices"
    const val NODE_TRANSACTIONS = "transactions"
    const val NODE_LIVE_ALERTS = "live_alerts"
    const val NODE_MEMBERS = "members"
    const val NODE_INVITATIONS = "invitations"
    const val NODE_INVITATION_LOOKUP = "invitation_lookup"
    const val NODE_SHARED_QR = "shared_qr"
    const val NODE_APP_CONFIG = "app_config"
    const val NODE_UPDATE = "update"
    const val NODE_SDUI = "sdui"
    const val NODE_SDUI_PUBLISHED = "published"
    const val NODE_SDUI_DRAFT = "draft"
    const val NODE_SDUI_HISTORY = "history"
    const val NODE_DEVELOPER_ADMINS = "developer_admins"

    private val UNSAFE_KEY_CHARS_REGEX = Regex("""[.#$\[\]/]""")

    fun ecosystemRef(root: DatabaseReference, ownerUid: String): DatabaseReference {
        return root.child(NODE_ECOSYSTEMS).child(ownerUid)
    }

    fun buildTransactionKey(record: TransactionRecord, fallbackDeviceId: String): String {
        record.firebaseKey?.takeIf { it.isNotBlank() }?.let { return it }
        val deviceKey = sanitizeKey(record.deviceId ?: fallbackDeviceId)
        return "tx_${record.transactionTimestamp}_${deviceKey}_${record.id}"
    }

    fun buildTransactionPayloadMap(
        record: TransactionRecord,
        ownerUid: String,
        fallbackDeviceId: String,
        fallbackDeviceName: String,
    ): Map<String, Any>? {
        val base = buildBasePaymentFields(
            record = record,
            ownerUid = ownerUid,
            fallbackDeviceId = fallbackDeviceId,
            fallbackDeviceName = fallbackDeviceName,
        ) ?: return null

        val map = hashMapOf<String, Any>().apply {
            putAll(base)
            put("currency", record.currency.ifBlank { "INR" })
            put("status", TransactionStatus.SYNC_SYNCED)
            put("captureStatus", record.captureStatus)
        }
        record.upiReference?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["upiReference"] = it.take(64)
        }
        return map
    }

    fun buildLiveAlertPayloadMap(
        record: TransactionRecord,
        txKey: String,
        ownerUid: String,
        fallbackDeviceId: String,
        fallbackDeviceName: String,
    ): Map<String, Any>? {
        val base = buildBasePaymentFields(
            record = record,
            ownerUid = ownerUid,
            fallbackDeviceId = fallbackDeviceId,
            fallbackDeviceName = fallbackDeviceName,
        ) ?: return null

        return hashMapOf<String, Any>().apply {
            putAll(base)
            put("txKey", txKey.take(120))
        }
    }

    private fun buildBasePaymentFields(
        record: TransactionRecord,
        ownerUid: String,
        fallbackDeviceId: String,
        fallbackDeviceName: String,
    ): Map<String, Any>? {
        if (record.amountMinor <= 0L) return null
        if ((record.captureStatus == TransactionStatus.CAPTURE_UNMATCHED) ||
            (record.captureStatus == TransactionStatus.CAPTURE_IGNORED)
        ) {
            return null
        }
        val amount = BigDecimal.valueOf(record.amountMinor, 2).toDouble()
        val resolvedDeviceName = record.deviceName?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackDeviceName
        val resolvedDeviceId = record.deviceId?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackDeviceId

        val map = hashMapOf<String, Any>(
            "amount" to amount,
            "amountMinor" to record.amountMinor,
            "senderName" to (record.senderName?.trim()?.takeIf { it.isNotEmpty() }?.take(80) ?: "Unknown"),
            "sourceApp" to record.sourceApp.trim().ifEmpty { "PayHook" }.take(40),
            "createdAt" to record.transactionTimestamp,
            "ownerUid" to ownerUid,
            "deviceName" to resolvedDeviceName.take(60),
            "deviceId" to resolvedDeviceId.take(40),
        )
        record.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["upiRefNumber"] = it.take(32)
        }
        return map
    }

    fun parseDeviceSnapshot(child: DataSnapshot, fallbackOwnerUid: String): ConnectedDeviceItem? {
        if (!child.exists()) return null
        return try {
            val id = child.child("deviceId").getValue(String::class.java)
                ?: child.key
                ?: return null
            val name = child.child("deviceName").getValue(String::class.java) ?: id
            val model = child.child("model").getValue(String::class.java) ?: "Android"
            val role = child.child("role").getValue(String::class.java) ?: "VIEWER"
            val status = child.child("status").getValue(String::class.java) ?: "ONLINE"
            val authUid = child.child("authUid").getValue(String::class.java)
            val devOwnerUid = child.child("ownerUid").getValue(String::class.java) ?: fallbackOwnerUid
            val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
            val lastSeenAt = child.child("lastSeenAt").getValue(Long::class.java) ?: 0L
            val tokenHash = child.child("invitationTokenHash").getValue(String::class.java)
            val expiresAt = child.child("expiresAt").getValue(Long::class.java) ?: 0L

            ConnectedDeviceItem(
                deviceId = id,
                deviceName = name,
                model = model,
                role = role,
                status = status,
                authUid = authUid,
                ownerUid = devOwnerUid,
                createdAt = createdAt,
                lastSeenAt = lastSeenAt,
                tokenHash = tokenHash,
                expiresAt = expiresAt,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Skipping malformed device record: ${e.javaClass.simpleName}")
            null
        }
    }

    fun parseLiveAlertSnapshot(child: DataSnapshot): SharedTransactionItem? {
        return parsePaymentSnapshot(
            child = child,
            overrideKey = child.child("txKey").getValue(String::class.java)?.trim()?.takeIf { it.isNotEmpty() },
        )
    }

    fun parseSharedTransactionSnapshot(child: DataSnapshot): SharedTransactionItem? {
        return parsePaymentSnapshot(child = child, overrideKey = null)
    }

    private fun parsePaymentSnapshot(
        child: DataSnapshot,
        overrideKey: String?,
    ): SharedTransactionItem? {
        return try {
            val key = overrideKey ?: child.key ?: return null
            val rawMinor = child.child("amountMinor").getValue(Long::class.java)
            val amount = child.child("amount").getValue(Double::class.java)
                ?: child.child("amount").getValue(Long::class.java)?.toDouble()
                ?: rawMinor?.let { BigDecimal.valueOf(it, 2).toDouble() }
                ?: return null
            val resolvedMinor = rawMinor
                ?: if (amount > 0.0) {
                    BigDecimal.valueOf(amount).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
                } else {
                    0L
                }
            val senderName = child.child("senderName").getValue(String::class.java) ?: "Unknown"
            val sourceApp = child.child("sourceApp").getValue(String::class.java) ?: "PayHook"
            val utr = child.child("upiRefNumber").getValue(String::class.java)
                ?: child.child("utr").getValue(String::class.java)
            val upiReference = child.child("upiReference").getValue(String::class.java) ?: utr
            val status = child.child("status").getValue(String::class.java) ?: TransactionStatus.SYNC_SYNCED
            val captureStatus = child.child("captureStatus").getValue(String::class.java)
                ?: TransactionStatus.CAPTURE_CAPTURED
            val createdAt = child.child("createdAt").getValue(Long::class.java)
                ?: child.child("timestamp").getValue(Long::class.java)
                ?: 0L
            val deviceName = child.child("deviceName").getValue(String::class.java)
            val deviceId = child.child("deviceId").getValue(String::class.java)

            SharedTransactionItem(
                key = key,
                amount = amount,
                senderName = senderName,
                sourceApp = sourceApp,
                upiRefNumber = utr,
                status = status,
                createdAt = createdAt,
                deviceName = deviceName,
                deviceId = deviceId,
                amountMinor = resolvedMinor,
                captureStatus = captureStatus,
                syncStatus = TransactionStatus.SYNC_SYNCED,
                upiReference = upiReference,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Skipping malformed payment snapshot entry: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun sanitizeKey(raw: String): String {
        return raw.replace(UNSAFE_KEY_CHARS_REGEX, "_").take(32)
    }
}
