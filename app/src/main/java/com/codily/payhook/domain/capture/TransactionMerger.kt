package com.codily.payhook.domain.capture

import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import java.util.Locale
import kotlin.math.abs

/**
 * Merges local SQLite transactions with Firebase RTDB shared feed entries and filters
 * them consistently without duplicating items across devices.
 */
object TransactionMerger {

    private val UNSAFE_KEY_CHARS_REGEX = Regex("""[.#$\[\]/]""")

    fun merge(
        localRecords: List<TransactionRecord>,
        sharedItems: List<SharedTransactionItem>,
        currentDeviceId: String,
    ): List<DisplayTransaction> {
        val merged = ArrayList<DisplayTransaction>(localRecords.size + sharedItems.size)
        val seenKeys = HashSet<String>(localRecords.size * 3)
        val seenUtrs = HashSet<String>(localRecords.size * 2)
        val localByDeviceAndAmount = HashMap<Pair<String, Long>, MutableList<DisplayTransaction>>(localRecords.size)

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
            if (tx.amountMinor > 0L) {
                localByDeviceAndAmount
                    .getOrPut(resolvedDeviceId to tx.amountMinor) { mutableListOf() }
                    .add(display)
            }

            val safeDevKey = resolvedDeviceId.replace(UNSAFE_KEY_CHARS_REGEX, "_").take(32)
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

        val consumedLocalIds = HashSet<String>(localRecords.size)

        for (item in sharedItems) {
            if (item.key in seenKeys) continue
            val normUtr = item.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.lowercase(Locale.ROOT)
            if ((normUtr != null) && (normUtr in seenUtrs)) continue

            val itemDeviceId = item.deviceId?.takeIf { it.isNotBlank() }
            val candidates = if ((itemDeviceId != null) && (item.amountMinor > 0L)) {
                localByDeviceAndAmount[itemDeviceId to item.amountMinor].orEmpty()
            } else {
                emptyList()
            }
            val matchedLocal = candidates.firstOrNull { local ->
                if (item.capturedByUid != null && local.capturedByUid != null &&
                    item.capturedByUid != local.capturedByUid
                ) return@firstOrNull false
                if (local.stableId in consumedLocalIds) return@firstOrNull false
                val closeTimestamp = abs(local.createdAt - item.createdAt) <= 5_000L
                val localUtr = local.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }
                // Only match 1-to-1 when at least one side lacks a UTR or both UTRs match,
                // never suppressing distinct simultaneous payments from the same device.
                val utrCompatible = (localUtr == null) || (normUtr == null) || localUtr.equals(normUtr, ignoreCase = true)
                val senderCompatible = SmsMatcherRules.areSendersCompatible(local.senderName, item.senderName)
                closeTimestamp && utrCompatible && senderCompatible
            }
            if (matchedLocal != null) {
                consumedLocalIds.add(matchedLocal.stableId)
                normUtr?.let { seenUtrs.add(it) }
                continue
            }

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
                    isLocal = false,
                    localRecord = null,
                    sharedItem = item,
                    amountMinor = item.amountMinor,
                    captureStatus = item.captureStatus,
                    syncStatus = item.syncStatus,
                    upiReference = item.upiReference,
                    notificationText = null,
                ),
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
        deviceIdFilter: String? = null,
        deviceNameFilter: String? = null,
        currentDeviceName: String = "",
        deviceNamesById: Map<String, String> = emptyMap(),
        minTimestampMillis: Long? = null,
    ): List<DisplayTransaction> {
        val trimmedQuery = query.trim().lowercase(Locale.ROOT)
        val normalizedDeviceId = deviceIdFilter?.trim()?.takeIf { it.isNotEmpty() }
        val normalizedDeviceName = deviceNameFilter?.trim()?.takeIf { it.isNotEmpty() }
        return items.filter { tx ->
            if (thisDeviceOnly && !tx.deviceId.isNullOrBlank() && (tx.deviceId != currentDeviceId)) {
                return@filter false
            }
            if ((minTimestampMillis != null) && (tx.createdAt < minTimestampMillis)) {
                return@filter false
            }
            if ((normalizedDeviceId != null) || (normalizedDeviceName != null)) {
                val txDeviceId = tx.deviceId?.trim()?.takeIf { it.isNotEmpty() }
                val resolvedDeviceName = (txDeviceId?.let { deviceNamesById[it] })
                    ?: tx.deviceName?.trim()?.takeIf { it.isNotEmpty() }
                    ?: if (tx.isLocal || (txDeviceId == currentDeviceId)) {
                        currentDeviceName.trim()
                    } else {
                        ""
                    }
                val matchesDevice = if (normalizedDeviceId != null) {
                    if (txDeviceId != null) {
                        txDeviceId == normalizedDeviceId
                    } else {
                        (tx.isLocal && (normalizedDeviceId == currentDeviceId)) ||
                            (!normalizedDeviceName.isNullOrEmpty() &&
                                resolvedDeviceName.equals(normalizedDeviceName, ignoreCase = true))
                    }
                } else {
                    resolvedDeviceName.equals(normalizedDeviceName, ignoreCase = true)
                }
                if (!matchesDevice) {
                    return@filter false
                }
            }
            if (!statusFilter.isNullOrBlank() &&
                (tx.status != statusFilter) &&
                (tx.captureStatus != statusFilter) &&
                (tx.syncStatus != statusFilter)
            ) {
                return@filter false
            }
            if (trimmedQuery.isEmpty()) return@filter true

            val amountPlain = tx.amount?.let { "%.2f".format(Locale.US, it) }.orEmpty()
            val amountCompact = tx.amount?.let {
                if ((it % 1.0) == 0.0) it.toLong().toString() else amountPlain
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
