package com.codily.payhook.data.local.db

import android.content.ContentValues
import android.database.Cursor
import androidx.core.database.sqlite.transaction
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.domain.capture.SmsMatcherRules
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionRetentionPolicy
import com.codily.payhook.domain.model.TransactionStats
import com.codily.payhook.domain.model.TransactionStatus
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TransactionDao @Inject constructor(
    private val helper: PayHookDatabaseHelper,
) {
    companion object {
        const val DEFAULT_SMS_LOOKBACK_MS = 120_000L
        const val DEFAULT_LATE_MERGE_WINDOW_MS = 180_000L
        private const val DUPLICATE_NOTIF_WINDOW_MS = 20_000L
        private val UNSAFE_KEY_CHARS_REGEX = Regex("""[.#$\[\]/]""")

        private val COLUMNS = arrayOf(
            "id",
            "amount_minor",
            "currency",
            "sender_name",
            "source_app",
            "upi_reference",
            "utr",
            "notification_title",
            "notification_text",
            "transaction_timestamp",
            "capture_status",
            "sync_status",
            "device_name",
            "device_id",
            "firebase_key",
            "created_at",
            "updated_at",
        )
    }

    sealed interface EnqueueResult {
        data class Inserted(val id: String) : EnqueueResult
        data class Enriched(val id: String) : EnqueueResult
        data class Deduplicated(val id: String) : EnqueueResult
        data class UnmatchedInserted(val id: String) : EnqueueResult
    }

    fun existsByUtr(utr: String?): Boolean {
        val normalized = utr?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            arrayOf("id"),
            "utr = ? COLLATE NOCASE OR upi_reference = ? COLLATE NOCASE",
            arrayOf(normalized, normalized),
            null,
            null,
            "transaction_timestamp DESC",
            "1",
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    /**
     * Inserts, deduplicates, or enriches a payment notification / bank SMS record using:
     * 1) Exact UTR / UPI reference match
     * 2) Unambiguous match on exact minor amount, compatible sender, and time window
     * 3) Ambiguous matches retained with `UNMATCHED` capture status rather than auto-merged
     */
    fun enqueueOrMerge(
        transaction: TransactionData,
        nowMillis: Long = transaction.transactionTimestampMillis ?: System.currentTimeMillis(),
        initialSyncStatus: String = TransactionStatus.SYNC_LOCAL_ONLY,
    ): EnqueueResult {
        val cleanedSender = SmsMatcherRules.cleanNonGenericSenderName(transaction.senderName)
        val incomingUtr = transaction.upiRefNumber?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val incomingRef = transaction.upiReference?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val incomingAmountMinor = transaction.resolvedAmountMinor()
        val txTimestamp = transaction.transactionTimestampMillis ?: nowMillis

        return helper.writableDatabase.transaction {
            val exactMatch = if ((incomingUtr != null) || (incomingRef != null)) {
                findByUtrOrRefLocked(incomingUtr, incomingRef)
            } else {
                null
            }
            if (exactMatch != null) {
                val enriched = enrichExistingInPlaceLocked(
                    existing = exactMatch,
                    incoming = transaction,
                    incomingSender = cleanedSender,
                    incomingUtr = incomingUtr,
                    incomingRef = incomingRef,
                    nowMillis = System.currentTimeMillis(),
                )
                return@transaction if (enriched) {
                    EnqueueResult.Enriched(exactMatch.id)
                } else {
                    EnqueueResult.Deduplicated(exactMatch.id)
                }
            }

            if ((incomingUtr != null) && (incomingAmountMinor > 0L)) {
                val minTs = txTimestamp - DEFAULT_LATE_MERGE_WINDOW_MS
                val maxTs = txTimestamp + DEFAULT_LATE_MERGE_WINDOW_MS
                val candidates = findMissingUtrCandidatesLocked(incomingAmountMinor, cleanedSender, minTs, maxTs)
                return@transaction when (candidates.size) {
                    1 -> {
                        val target = candidates[0]
                        enrichExistingInPlaceLocked(
                            existing = target,
                            incoming = transaction,
                            incomingSender = cleanedSender,
                            incomingUtr = incomingUtr,
                            incomingRef = incomingRef,
                            nowMillis = System.currentTimeMillis(),
                        )
                        EnqueueResult.Enriched(target.id)
                    }
                    0 -> EnqueueResult.Inserted(
                        insertNewRecordLocked(
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = incomingUtr,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = TransactionStatus.CAPTURE_CAPTURED,
                            syncStatus = initialSyncStatus,
                            nowMillis = nowMillis,
                        ),
                    )
                    else -> EnqueueResult.UnmatchedInserted(
                        insertNewRecordLocked(
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = incomingUtr,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = TransactionStatus.CAPTURE_UNMATCHED,
                            syncStatus = initialSyncStatus,
                            nowMillis = nowMillis,
                        ),
                    )
                }
            }

            val identicalNotif = findIdenticalNotificationLocked(
                sourceApp = transaction.sourceApp,
                amountMinor = incomingAmountMinor,
                senderName = cleanedSender,
                notificationText = transaction.rawMessage,
                minTs = txTimestamp - DUPLICATE_NOTIF_WINDOW_MS,
                maxTs = txTimestamp + DUPLICATE_NOTIF_WINDOW_MS,
            )
            if (identicalNotif != null) {
                EnqueueResult.Deduplicated(identicalNotif.id)
            } else if ((transaction.sourceApp != TransactionParser.SOURCE_SMS) && (incomingAmountMinor > 0L)) {
                val smsCandidates = findStandaloneSmsCandidatesLocked(
                    amountMinor = incomingAmountMinor,
                    senderName = cleanedSender,
                    minTs = txTimestamp - DEFAULT_SMS_LOOKBACK_MS,
                    maxTs = txTimestamp + DEFAULT_SMS_LOOKBACK_MS,
                )
                when (smsCandidates.size) {
                    1 -> {
                        val smsRow = smsCandidates[0]
                        enrichExistingInPlaceLocked(
                            existing = smsRow,
                            incoming = transaction,
                            incomingSender = cleanedSender,
                            incomingUtr = null,
                            incomingRef = incomingRef,
                            nowMillis = System.currentTimeMillis(),
                        )
                        EnqueueResult.Enriched(smsRow.id)
                    }
                    0 -> EnqueueResult.Inserted(
                        insertNewRecordLocked(
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = null,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = TransactionStatus.CAPTURE_CAPTURED,
                            syncStatus = initialSyncStatus,
                            nowMillis = nowMillis,
                        ),
                    )
                    else -> EnqueueResult.UnmatchedInserted(
                        insertNewRecordLocked(
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = null,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = TransactionStatus.CAPTURE_UNMATCHED,
                            syncStatus = initialSyncStatus,
                            nowMillis = nowMillis,
                        ),
                    )
                }
            } else {
                EnqueueResult.Inserted(
                    insertNewRecordLocked(
                        transaction = transaction,
                        amountMinor = incomingAmountMinor,
                        senderName = cleanedSender,
                        utr = null,
                        upiReference = incomingRef,
                        txTimestamp = txTimestamp,
                        captureStatus = TransactionStatus.CAPTURE_CAPTURED,
                        syncStatus = initialSyncStatus,
                        nowMillis = nowMillis,
                    ),
                )
            }
        }
    }

    private fun enrichExistingInPlaceLocked(
        existing: TransactionRecord,
        incoming: TransactionData,
        incomingSender: String?,
        incomingUtr: String?,
        incomingRef: String?,
        nowMillis: Long,
    ): Boolean {
        val mergedSource = when {
            existing.sourceApp != TransactionParser.SOURCE_SMS -> existing.sourceApp
            incoming.sourceApp != TransactionParser.SOURCE_SMS -> incoming.sourceApp
            else -> existing.sourceApp
        }
        val mergedSender = SmsMatcherRules.chooseCleanerSenderName(
            primarySender = if (existing.sourceApp != TransactionParser.SOURCE_SMS) {
                existing.senderName
            } else {
                incomingSender
            },
            secondarySender = if (incoming.sourceApp == TransactionParser.SOURCE_SMS) {
                incomingSender
            } else {
                existing.senderName
            },
        )
        val mergedUtr = existing.utr?.takeIf { it.isNotBlank() } ?: incomingUtr
        val mergedRef = existing.upiReference?.takeIf { it.isNotBlank() } ?: incomingRef
        val isUpgradeFromSms = (existing.sourceApp == TransactionParser.SOURCE_SMS) &&
            (incoming.sourceApp != TransactionParser.SOURCE_SMS)
        val mergedTitle = if (isUpgradeFromSms) {
            incoming.title.takeIf { it.isNotBlank() } ?: existing.notificationTitle
        } else {
            existing.notificationTitle ?: incoming.title.takeIf { it.isNotBlank() }
        }
        val mergedText = if (isUpgradeFromSms) {
            incoming.rawMessage.takeIf { it.isNotBlank() } ?: existing.notificationText
        } else {
            existing.notificationText ?: incoming.rawMessage.takeIf { it.isNotBlank() }
        }
        val mergedDeviceName = existing.deviceName?.takeIf { it.isNotBlank() }
            ?: incoming.deviceName?.takeIf { it.isNotBlank() }
        val mergedDeviceId = existing.deviceId?.takeIf { it.isNotBlank() }
            ?: incoming.deviceId?.takeIf { it.isNotBlank() }

        val changed = (mergedSource != existing.sourceApp) ||
            (mergedSender != existing.senderName) ||
            (mergedUtr != existing.utr) ||
            (mergedRef != existing.upiReference) ||
            (mergedTitle != existing.notificationTitle) ||
            (mergedText != existing.notificationText) ||
            (mergedDeviceName != existing.deviceName) ||
            (mergedDeviceId != existing.deviceId)

        if (!changed) return false

        val nextSyncStatus = if (existing.syncStatus == TransactionStatus.SYNC_SYNCED) {
            TransactionStatus.SYNC_PENDING
        } else {
            existing.syncStatus
        }
        val nextCaptureStatus = if ((existing.captureStatus == TransactionStatus.CAPTURE_CAPTURED) ||
            (existing.captureStatus == TransactionStatus.CAPTURE_ENRICHED)
        ) {
            TransactionStatus.CAPTURE_ENRICHED
        } else {
            existing.captureStatus
        }

        val values = ContentValues().apply {
            put("source_app", mergedSource)
            if (mergedSender != null) put("sender_name", mergedSender) else putNull("sender_name")
            if (mergedUtr != null) put("utr", mergedUtr) else putNull("utr")
            if (mergedRef != null) put("upi_reference", mergedRef) else putNull("upi_reference")
            if (mergedTitle != null) put("notification_title", mergedTitle) else putNull("notification_title")
            if (mergedText != null) put("notification_text", mergedText) else putNull("notification_text")
            if (mergedDeviceName != null) put("device_name", mergedDeviceName) else putNull("device_name")
            if (mergedDeviceId != null) put("device_id", mergedDeviceId) else putNull("device_id")
            put("capture_status", nextCaptureStatus)
            put("sync_status", nextSyncStatus)
            put("updated_at", nowMillis)
        }
        helper.writableDatabase.update(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            values,
            "id = ?",
            arrayOf(existing.id),
        )
        return true
    }

    private fun insertNewRecordLocked(
        transaction: TransactionData,
        amountMinor: Long,
        senderName: String?,
        utr: String?,
        upiReference: String?,
        txTimestamp: Long,
        captureStatus: String,
        syncStatus: String,
        nowMillis: Long,
    ): String {
        val newId = "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val safeDev = transaction.deviceId?.trim()?.takeIf { it.isNotEmpty() }
            ?.replace(UNSAFE_KEY_CHARS_REGEX, "_")?.take(32) ?: "local"
        val firebaseKey = "tx_${txTimestamp}_${safeDev}_$newId"

        val values = ContentValues().apply {
            put("id", newId)
            put("amount_minor", amountMinor)
            put("currency", "INR")
            if (senderName != null) put("sender_name", senderName) else putNull("sender_name")
            put("source_app", transaction.sourceApp)
            if (upiReference != null) put("upi_reference", upiReference) else putNull("upi_reference")
            if (utr != null) put("utr", utr) else putNull("utr")
            put("notification_title", transaction.title.takeIf { it.isNotBlank() })
            put("notification_text", transaction.rawMessage.takeIf { it.isNotBlank() })
            put("transaction_timestamp", txTimestamp)
            put("capture_status", captureStatus)
            put("sync_status", syncStatus)
            put("device_name", transaction.deviceName?.takeIf { it.isNotBlank() })
            put("device_id", transaction.deviceId?.takeIf { it.isNotBlank() })
            put("firebase_key", firebaseKey)
            put("created_at", nowMillis)
            put("updated_at", nowMillis)
        }
        helper.writableDatabase.insertOrThrow(PayHookDatabaseHelper.TABLE_TRANSACTIONS, null, values)
        return newId
    }

    private fun findByUtrOrRefLocked(utr: String?, upiRef: String?): TransactionRecord? {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!utr.isNullOrBlank()) {
            val trimmed = utr.trim()
            clauses.add("utr = ? COLLATE NOCASE")
            args.add(trimmed)
            clauses.add("upi_reference = ? COLLATE NOCASE")
            args.add(trimmed)
        }
        if (!upiRef.isNullOrBlank() && !upiRef.equals(utr, ignoreCase = true)) {
            val trimmedRef = upiRef.trim()
            clauses.add("upi_reference = ? COLLATE NOCASE")
            args.add(trimmedRef)
            clauses.add("utr = ? COLLATE NOCASE")
            args.add(trimmedRef)
        }
        if (clauses.isEmpty()) return null

        helper.writableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            COLUMNS,
            clauses.joinToString(" OR "),
            args.toTypedArray(),
            null,
            null,
            "transaction_timestamp DESC",
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    private fun findMissingUtrCandidatesLocked(
        amountMinor: Long,
        senderName: String?,
        minTs: Long,
        maxTs: Long,
    ): List<TransactionRecord> {
        val matches = mutableListOf<TransactionRecord>()
        helper.writableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            COLUMNS,
            "transaction_timestamp BETWEEN ? AND ? AND amount_minor = ? AND (utr IS NULL OR TRIM(utr) = '') AND capture_status != ?",
            arrayOf(minTs.toString(), maxTs.toString(), amountMinor.toString(), TransactionStatus.CAPTURE_IGNORED),
            null,
            null,
            "transaction_timestamp DESC",
            "20",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if (SmsMatcherRules.areSendersCompatible(rec.senderName, senderName)) {
                    matches.add(rec)
                }
            }
        }
        return matches
    }

    private fun findStandaloneSmsCandidatesLocked(
        amountMinor: Long,
        senderName: String?,
        minTs: Long,
        maxTs: Long,
    ): List<TransactionRecord> {
        val matches = mutableListOf<TransactionRecord>()
        helper.writableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            COLUMNS,
            "transaction_timestamp BETWEEN ? AND ? AND amount_minor = ? AND source_app = ? AND capture_status = ? AND utr IS NOT NULL AND TRIM(utr) != ''",
            arrayOf(
                minTs.toString(),
                maxTs.toString(),
                amountMinor.toString(),
                TransactionParser.SOURCE_SMS,
                TransactionStatus.CAPTURE_CAPTURED,
            ),
            null,
            null,
            "transaction_timestamp DESC",
            "20",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if (SmsMatcherRules.areSendersCompatible(rec.senderName, senderName)) {
                    matches.add(rec)
                }
            }
        }
        return matches
    }

    private fun findIdenticalNotificationLocked(
        sourceApp: String,
        amountMinor: Long,
        senderName: String?,
        notificationText: String,
        minTs: Long,
        maxTs: Long,
    ): TransactionRecord? {
        helper.writableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            COLUMNS,
            "transaction_timestamp BETWEEN ? AND ? AND source_app = ? AND amount_minor = ?",
            arrayOf(minTs.toString(), maxTs.toString(), sourceApp, amountMinor.toString()),
            null,
            null,
            "transaction_timestamp DESC",
            "10",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                val sameText = rec.notificationText.orEmpty().trim() == notificationText.trim()
                val sameSender = rec.senderName.orEmpty().trim()
                    .equals(senderName.orEmpty().trim(), ignoreCase = true)
                if (sameText && sameSender) {
                    return rec
                }
            }
        }
        return null
    }

    fun markSynced(
        id: String,
        firebaseKey: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val values = ContentValues().apply {
            put("sync_status", TransactionStatus.SYNC_SYNCED)
            if (!firebaseKey.isNullOrBlank()) {
                put("firebase_key", firebaseKey)
            }
            put("updated_at", nowMillis)
        }
        helper.writableDatabase.update(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            values,
            "id = ?",
            arrayOf(id),
        )
    }

    fun markSyncedBatch(
        updates: List<Pair<String, String?>>,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (updates.isEmpty()) return
        helper.writableDatabase.transaction {
            val values = ContentValues()
            for ((id, firebaseKey) in updates) {
                values.clear()
                values.put("sync_status", TransactionStatus.SYNC_SYNCED)
                if (!firebaseKey.isNullOrBlank()) {
                    values.put("firebase_key", firebaseKey)
                }
                values.put("updated_at", nowMillis)
                update(PayHookDatabaseHelper.TABLE_TRANSACTIONS, values, "id = ?", arrayOf(id))
            }
        }
    }

    fun markSyncFailed(id: String, nowMillis: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("sync_status", TransactionStatus.SYNC_FAILED)
            put("updated_at", nowMillis)
        }
        helper.writableDatabase.update(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            values,
            "id = ?",
            arrayOf(id),
        )
    }

    fun markSyncFailedBatch(
        ids: List<String>,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (ids.isEmpty()) return
        helper.writableDatabase.transaction {
            val values = ContentValues()
            for (id in ids) {
                values.clear()
                values.put("sync_status", TransactionStatus.SYNC_FAILED)
                values.put("updated_at", nowMillis)
                update(PayHookDatabaseHelper.TABLE_TRANSACTIONS, values, "id = ?", arrayOf(id))
            }
        }
    }

    fun getPendingSyncBatch(limit: Int = 50): List<TransactionRecord> {
        val list = mutableListOf<TransactionRecord>()
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            COLUMNS,
            "sync_status = ? OR sync_status = ?",
            arrayOf(TransactionStatus.SYNC_PENDING, TransactionStatus.SYNC_FAILED),
            null,
            null,
            "transaction_timestamp ASC",
            limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readRecord(cursor))
            }
        }
        return list
    }

    fun getAllTransactions(limit: Int = 200): List<TransactionRecord> {
        return getTransactionsPage(limit = limit, beforeTimestamp = null, beforeId = null)
    }

    fun getTransactionsPage(
        limit: Int = 100,
        beforeTimestamp: Long? = null,
        beforeId: String? = null,
    ): List<TransactionRecord> {
        val safeLimit = limit.coerceIn(1, 500)
        val selection: String?
        val args: Array<String>?
        if ((beforeTimestamp != null) && (beforeId != null)) {
            selection = "(transaction_timestamp < ?) OR (transaction_timestamp = ? AND id < ?)"
            args = arrayOf(beforeTimestamp.toString(), beforeTimestamp.toString(), beforeId)
        } else if (beforeTimestamp != null) {
            selection = "transaction_timestamp < ?"
            args = arrayOf(beforeTimestamp.toString())
        } else {
            selection = null
            args = null
        }

        val list = mutableListOf<TransactionRecord>()
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            COLUMNS,
            selection,
            args,
            null,
            null,
            "transaction_timestamp DESC, id DESC",
            safeLimit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readRecord(cursor))
            }
        }
        return list
    }

    fun getTransactionById(id: String): TransactionRecord? {
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            COLUMNS,
            "id = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    fun getStats(): TransactionStats {
        return getStatsForToday(Formatters.startOfTodayMillis())
    }

    fun getStatsForToday(startOfTodayMillis: Long): TransactionStats {
        val sql = """
            SELECT
                COALESCE(SUM(CASE WHEN capture_status = '${TransactionStatus.CAPTURE_CAPTURED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status = '${TransactionStatus.CAPTURE_ENRICHED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status = '${TransactionStatus.CAPTURE_UNMATCHED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') THEN amount_minor ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_LOCAL_ONLY}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_PENDING}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_SYNCED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_FAILED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') AND LOWER(source_app) = ? THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') AND LOWER(source_app) != ? THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN transaction_timestamp >= ? AND capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN transaction_timestamp >= ? AND capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') THEN amount_minor ELSE 0 END), 0)
            FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}
        """.trimIndent()
        val smsLower = TransactionParser.SOURCE_SMS.lowercase()
        val todayStr = startOfTodayMillis.toString()

        helper.readableDatabase.rawQuery(sql, arrayOf(smsLower, smsLower, todayStr, todayStr)).use { cursor ->
            if (!cursor.moveToFirst()) {
                return TransactionStats(total = 0)
            }
            val captured = cursor.getInt(0)
            val enriched = cursor.getInt(1)
            val unmatched = cursor.getInt(2)
            val totalAmountMinor = cursor.getLong(3)
            val localOnly = cursor.getInt(4)
            val syncPending = cursor.getInt(5)
            val synced = cursor.getInt(6)
            val syncFailed = cursor.getInt(7)
            val smsCount = cursor.getInt(8)
            val upiCount = cursor.getInt(9)
            val todayCount = cursor.getInt(10)
            val todayAmountMinor = cursor.getLong(11)

            return TransactionStats(
                total = captured + enriched,
                captured = captured,
                enriched = enriched,
                unmatched = unmatched,
                localOnly = localOnly,
                syncPending = syncPending,
                synced = synced,
                syncFailed = syncFailed,
                totalAmountMinor = totalAmountMinor,
                upiCount = upiCount,
                smsCount = smsCount,
                todayAmountMinor = todayAmountMinor,
                todayCount = todayCount,
            )
        }
    }

    fun pruneOldTransactions(
        retentionDays: Int = TransactionRetentionPolicy.DEFAULT_DAYS,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int {
        if (retentionDays <= 0) return 0
        val cutoff = nowMillis - (retentionDays.toLong() * 24L * 60L * 60L * 1000L)
        return helper.writableDatabase.delete(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            "(sync_status = ? OR sync_status = ?) AND capture_status != ? AND transaction_timestamp < ?",
            arrayOf(
                TransactionStatus.SYNC_SYNCED,
                TransactionStatus.SYNC_LOCAL_ONLY,
                TransactionStatus.CAPTURE_UNMATCHED,
                cutoff.toString(),
            ),
        )
    }

    fun updateDeviceNameForDeviceId(deviceId: String, newName: String) {
        val values = ContentValues().apply {
            put("device_name", newName)
            put("updated_at", System.currentTimeMillis())
        }
        helper.writableDatabase.update(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            values,
            "device_id = ?",
            arrayOf(deviceId),
        )
    }

    fun deleteById(id: String): Int {
        return helper.writableDatabase.delete(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            "id = ?",
            arrayOf(id),
        )
    }

    fun clearAll() {
        helper.writableDatabase.transaction {
            delete(PayHookDatabaseHelper.TABLE_TRANSACTIONS, null, null)
        }
    }

    private fun readRecord(cursor: Cursor): TransactionRecord {
        return TransactionRecord(
            id = cursor.getString(0),
            amountMinor = cursor.getLong(1),
            currency = cursor.getString(2) ?: "INR",
            senderName = cursor.getString(3),
            sourceApp = cursor.getString(4),
            upiReference = cursor.getString(5),
            utr = cursor.getString(6),
            notificationTitle = cursor.getString(7),
            notificationText = cursor.getString(8),
            transactionTimestamp = cursor.getLong(9),
            captureStatus = cursor.getString(10),
            syncStatus = cursor.getString(11),
            deviceName = cursor.getString(12),
            deviceId = cursor.getString(13),
            firebaseKey = cursor.getString(14),
            createdAt = cursor.getLong(15),
            updatedAt = cursor.getLong(16),
        )
    }
}
