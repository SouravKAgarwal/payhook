package com.codily.payhook.domain.model

import java.math.BigDecimal
import java.math.RoundingMode

object TransactionStatus {
    const val CAPTURE_CAPTURED = "CAPTURED"
    const val CAPTURE_ENRICHED = "ENRICHED"
    const val CAPTURE_UNMATCHED = "UNMATCHED"
    const val CAPTURE_IGNORED = "IGNORED"

    const val SYNC_LOCAL_ONLY = "LOCAL_ONLY"
    const val SYNC_PENDING = "SYNC_PENDING"
    const val SYNC_SYNCED = "SYNCED"
    const val SYNC_FAILED = "SYNC_FAILED"
}

object OutboxSyncStatus {
    const val PENDING = "PENDING"
    const val IN_FLIGHT = "IN_FLIGHT"
    const val SYNCED = "SYNCED"
    const val FAILED_TRANSIENT = "FAILED_TRANSIENT"
    const val FAILED_PERMANENT = "FAILED_PERMANENT"
}

object OutboxErrorCategory {
    const val NETWORK = "NETWORK"
    const val AUTH_PENDING = "AUTH_PENDING"
    const val PERMISSION_DENIED = "PERMISSION_DENIED"
    const val VALIDATION = "VALIDATION"
    const val TIMEOUT = "TIMEOUT"
    const val UNAUTHORIZED = "UNAUTHORIZED"
    const val TRANSIENT = "TRANSIENT"
}

object TransactionRetentionPolicy {
    const val DEFAULT_DAYS = 30
}

data class TransactionData(
    val sourceApp: String,
    val amount: Double?,
    val senderName: String?,
    val upiRefNumber: String?,
    val transactionDateIso: String,
    val title: String,
    val rawMessage: String,
    val deviceName: String? = null,
    val deviceId: String? = null,
    val amountMinor: Long? = null,
    val upiReference: String? = null,
    val transactionTimestampMillis: Long? = null,
    val sourceEventKey: String? = null,
    val notificationKey: String? = null,
    val notificationWhenMillis: Long? = null,
    val monotonicReceivedNanos: Long? = null,
    val capturedByUid: String? = null,
    val capturedByEmail: String? = null,
) {
    fun resolvedAmountMinor(): Long {
        amountMinor?.let { return it }
        val amt = amount ?: return 0L
        return if (amt <= 0.0) {
            0L
        } else {
            BigDecimal.valueOf(amt)
                .movePointRight(2)
                .setScale(0, RoundingMode.HALF_UP)
                .toLong()
        }
    }
}

data class TransactionRecord(
    val id: String,
    val amountMinor: Long,
    val currency: String = "INR",
    val senderName: String?,
    val sourceApp: String,
    val upiReference: String? = null,
    val utr: String? = null,
    val notificationTitle: String? = null,
    val notificationText: String? = null,
    val transactionTimestamp: Long,
    val captureStatus: String = TransactionStatus.CAPTURE_CAPTURED,
    val syncStatus: String = TransactionStatus.SYNC_LOCAL_ONLY,
    val deviceName: String? = null,
    val deviceId: String? = null,
    val firebaseKey: String? = null,
    val createdAt: Long = transactionTimestamp,
    val updatedAt: Long = transactionTimestamp,
    val sourceEventKey: String? = null,
    val notificationKey: String? = null,
    val notificationWhenMillis: Long? = null,
    val ownerUid: String? = null,
    val payloadVersion: Int = 1,
    val capturedByUid: String? = null,
    val capturedByEmail: String? = null,
) {
    val amount: Double?
        get() = if (amountMinor > 0L) BigDecimal.valueOf(amountMinor, 2).toDouble() else null

    val upiRefNumber: String?
        get() = utr?.takeIf { it.isNotBlank() } ?: upiReference?.takeIf { it.isNotBlank() }
}

data class OutboxEntry(
    val eventId: String,
    val transactionId: String,
    val firebaseKey: String,
    val syncStatus: String,
    val payloadVersion: Int,
    val syncedVersion: Int,
    val retryCount: Int,
    val nextAttemptAt: Long,
    val leaseOwner: String? = null,
    val leaseExpiresAt: Long = 0L,
    val lastErrorCategory: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

data class ClaimedOutboxWork(
    val outbox: OutboxEntry,
    val record: TransactionRecord,
)

data class RemoteTransactionPage(
    val items: List<SharedTransactionItem>,
    val hasMore: Boolean,
)

sealed interface RemoteFeedEvent {
    data class SnapshotLoaded(val items: List<SharedTransactionItem>) : RemoteFeedEvent
    data class Added(val item: SharedTransactionItem) : RemoteFeedEvent
    data class Changed(val item: SharedTransactionItem) : RemoteFeedEvent
    data class Removed(val key: String, val deleted: Boolean = false) : RemoteFeedEvent
}

data class MerchantProfileRecord(
    val id: String = "default",
    val upiId: String,
    val payeeName: String,
    val defaultNote: String? = null,
    val baseUpiUri: String? = null,
    val createdAt: Long,
    val updatedAt: Long,
)

data class TransactionStats(
    val total: Int,
    val captured: Int = 0,
    val enriched: Int = 0,
    val unmatched: Int = 0,
    val localOnly: Int = 0,
    val syncPending: Int = 0,
    val synced: Int = 0,
    val syncFailed: Int = 0,
    val totalAmountMinor: Long = 0L,
    val upiCount: Int = 0,
    val smsCount: Int = 0,
    val todayAmountMinor: Long = 0L,
    val todayCount: Int = 0,
)

data class SharedTransactionItem(
    val key: String,
    val amount: Double,
    val senderName: String,
    val sourceApp: String,
    val upiRefNumber: String?,
    val status: String,
    val createdAt: Long,
    val deviceName: String? = null,
    val deviceId: String? = null,
    val amountMinor: Long = if (amount > 0.0) {
        BigDecimal.valueOf(amount).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
    } else {
        0L
    },
    val captureStatus: String = TransactionStatus.CAPTURE_CAPTURED,
    val syncStatus: String = TransactionStatus.SYNC_SYNCED,
    val upiReference: String? = upiRefNumber,
    val capturedByUid: String? = null,
    val capturedByEmail: String? = null,
)

data class DisplayTransaction(
    val stableId: String,
    val amount: Double?,
    val senderName: String?,
    val sourceApp: String,
    val upiRefNumber: String?,
    val status: String,
    val createdAt: Long,
    val deviceName: String?,
    val deviceId: String?,
    val isLocal: Boolean,
    val localRecord: TransactionRecord? = null,
    val sharedItem: SharedTransactionItem? = null,
    val amountMinor: Long = localRecord?.amountMinor
        ?: sharedItem?.amountMinor
        ?: amount?.takeIf { it > 0.0 }?.let {
            BigDecimal.valueOf(it).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
        } ?: 0L,
    val captureStatus: String = localRecord?.captureStatus
        ?: sharedItem?.captureStatus
        ?: status,
    val syncStatus: String = localRecord?.syncStatus
        ?: sharedItem?.syncStatus
        ?: TransactionStatus.SYNC_LOCAL_ONLY,
    val upiReference: String? = localRecord?.upiReference ?: upiRefNumber,
    val notificationText: String? = localRecord?.notificationText,
    val capturedByUid: String? = localRecord?.capturedByUid ?: sharedItem?.capturedByUid,
    val capturedByEmail: String? = localRecord?.capturedByEmail ?: sharedItem?.capturedByEmail,
)

data class ConnectedDeviceItem(
    val deviceId: String,
    val deviceName: String,
    val model: String,
    val role: String, // "OWNER", "RELAY", "VIEWER"
    val status: String, // "ONLINE", "PENDING", "REVOKED"
    val pairingCode: String? = null,
    val authUid: String? = null,
    val ownerUid: String? = null,
    val createdAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val tokenHash: String? = null,
    val expiresAt: Long = 0L,
)

data class EcosystemCapabilities(
    val canListen: Boolean,
    val canPublishToEcosystem: Boolean,
    val canViewEcosystem: Boolean,
    val canManageDevices: Boolean,
) {
    companion object {
        fun resolve(
            isOwnerSignedIn: Boolean,
            pairedRole: String,
            pairedOwnerUid: String,
        ): EcosystemCapabilities {
            if (isOwnerSignedIn) {
                return EcosystemCapabilities(
                    canListen = true,
                    canPublishToEcosystem = true,
                    canViewEcosystem = true,
                    canManageDevices = true,
                )
            }
            val hasOwner = pairedOwnerUid.isNotBlank()
            if (hasOwner && (pairedRole == "RELAY")) {
                return EcosystemCapabilities(
                    canListen = true,
                    canPublishToEcosystem = true,
                    canViewEcosystem = true,
                    canManageDevices = false,
                )
            }
            if (hasOwner && (pairedRole == "VIEWER")) {
                return EcosystemCapabilities(
                    canListen = false,
                    canPublishToEcosystem = false,
                    canViewEcosystem = true,
                    canManageDevices = false,
                )
            }
            return EcosystemCapabilities(
                canListen = true,
                canPublishToEcosystem = false,
                canViewEcosystem = false,
                canManageDevices = false,
            )
        }
    }
}

data class AppUpdateInfo(
    val latestVersionCode: Long,
    val latestVersionName: String,
    val minSupportedVersionCode: Long,
    val apkUrl: String,
    val sha256: String,
    val releaseNotes: String,
    val isCachedApkReady: Boolean = false,
)
