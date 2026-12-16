package com.codily.payhook

import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale
import kotlin.math.abs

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
        ?: TransactionQueueDb.SYNC_LOCAL_ONLY,
    val upiReference: String? = localRecord?.upiReference ?: upiRefNumber,
    val notificationText: String? = localRecord?.notificationText,
)

object TransactionMerger {

    fun merge(
        localRecords: List<TransactionRecord>,
        sharedItems: List<SharedTransactionItem>,
        currentDeviceId: String
    ): List<DisplayTransaction> {
        val merged = ArrayList<DisplayTransaction>(localRecords.size + sharedItems.size)
        val seenKeys = HashSet<String>(localRecords.size * 3)
        val seenUtrs = HashSet<String>(localRecords.size * 2)
        val localFingerprints = ArrayList<DisplayTransaction>(localRecords.size)

        for (tx in localRecords) {
            val resolvedDeviceId = tx.deviceId?.takeIf { it.isNotBlank() } ?: currentDeviceId
            val display = DisplayTransaction(
                stableId = "local_${tx.id}",
                amount = tx.amount,
                senderName = tx.senderName,
                sourceApp = tx.sourceApp,
                upiRefNumber = tx.upiRefNumber,
                status = tx.captureStatus,
                createdAt = tx.transactionTimestamp,
                deviceName = tx.deviceName,
                deviceId = resolvedDeviceId,
                isLocal = true,
                localRecord = tx,
                sharedItem = null,
                amountMinor = tx.amountMinor,
                captureStatus = tx.captureStatus,
                syncStatus = tx.syncStatus,
                upiReference = tx.upiReference,
                notificationText = tx.notificationText,
            )
            merged.add(display)
            localFingerprints.add(display)

            val safeDevKey = resolvedDeviceId.replace(Regex("""[.#$\[\]/]"""), "_").take(32)
            tx.firebaseKey?.takeIf { it.isNotBlank() }?.let { seenKeys.add(it) }
            seenKeys.add("tx_${tx.transactionTimestamp}_${safeDevKey}_${tx.id}")
            seenKeys.add("tx_${tx.createdAt}_${safeDevKey}_${tx.id}")
            tx.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.let {
                seenUtrs.add(it.lowercase(Locale.ROOT))
            }
            tx.upiReference?.trim()?.takeIf { it.isNotEmpty() }?.let {
                seenUtrs.add(it.lowercase(Locale.ROOT))
            }
        }

        for (item in sharedItems) {
            if (item.key in seenKeys) continue
            val normUtr = item.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
            if (normUtr != null && normUtr in seenUtrs) continue

            val matchesLocalFingerprint = localFingerprints.any { local ->
                val sameDevice = !local.deviceId.isNullOrBlank() &&
                    !item.deviceId.isNullOrBlank() &&
                    local.deviceId == item.deviceId
                val sameAmount = local.amountMinor > 0L && local.amountMinor == item.amountMinor
                val closeTimestamp = abs(local.createdAt - item.createdAt) <= 5_000L
                val localUtr = local.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }
                val utrCompatible = localUtr == null || normUtr == null || localUtr.equals(normUtr, ignoreCase = true)
                val senderCompatible = SmsUtrMatcher.areSendersCompatible(local.senderName, item.senderName)
                sameDevice && sameAmount && closeTimestamp && utrCompatible && senderCompatible
            }
            if (matchesLocalFingerprint) continue

            normUtr?.let { seenUtrs.add(it) }
            merged.add(
                DisplayTransaction(
                    stableId = "shared_${item.key}",
                    amount = item.amount,
                    senderName = item.senderName,
                    sourceApp = item.sourceApp,
                    upiRefNumber = item.upiRefNumber,
                    status = item.captureStatus,
                    createdAt = item.createdAt,
                    deviceName = item.deviceName,
                    deviceId = item.deviceId,
                    isLocal = !item.deviceId.isNullOrBlank() && item.deviceId == currentDeviceId,
                    localRecord = null,
                    sharedItem = item,
                    amountMinor = item.amountMinor,
                    captureStatus = item.captureStatus,
                    syncStatus = item.syncStatus,
                    upiReference = item.upiReference,
                    notificationText = null,
                )
            )
        }

        merged.sortByDescending { it.createdAt }
        return merged
    }

    fun filter(
        items: List<DisplayTransaction>,
        thisDeviceOnly: Boolean,
        query: String,
        currentDeviceId: String,
        statusFilter: String? = null,
        sourceAppFilter: String? = null,
        minTimestampMillis: Long? = null,
    ): List<DisplayTransaction> {
        val trimmedQuery = query.trim().lowercase(Locale.ROOT)
        val trimmedSource = sourceAppFilter?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
        return items.filter { tx ->
            if (thisDeviceOnly && !tx.deviceId.isNullOrBlank() && tx.deviceId != currentDeviceId) {
                return@filter false
            }
            if (minTimestampMillis != null && tx.createdAt < minTimestampMillis) {
                return@filter false
            }
            if (trimmedSource != null && !tx.sourceApp.lowercase(Locale.ROOT).contains(trimmedSource)) {
                return@filter false
            }
            if (!statusFilter.isNullOrBlank() &&
                tx.status != statusFilter &&
                tx.captureStatus != statusFilter &&
                tx.syncStatus != statusFilter
            ) {
                return@filter false
            }
            if (trimmedQuery.isEmpty()) return@filter true

            val amountPlain = tx.amount?.let { "%.2f".format(Locale.US, it) }.orEmpty()
            val amountCompact = tx.amount?.let {
                if (it % 1.0 == 0.0) it.toLong().toString() else amountPlain
            }.orEmpty()

            tx.senderName.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.sourceApp.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.upiRefNumber.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.upiReference.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.deviceName.orEmpty().lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.captureStatus.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                tx.syncStatus.lowercase(Locale.ROOT).contains(trimmedQuery) ||
                amountPlain.contains(trimmedQuery) ||
                amountCompact.contains(trimmedQuery)
        }
    }
}
