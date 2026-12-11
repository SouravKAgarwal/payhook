package com.codily.payhook

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import androidx.core.database.sqlite.transaction
import org.json.JSONObject
import kotlin.math.abs

data class TransactionRecord(
    val id: Long,
    val sourceApp: String,
    val amount: Double?,
    val senderName: String?,
    val upiRefNumber: String?,
    val status: String, // "PENDING", "SENT", "FAILED"
    val createdAt: Long,
    val payloadJson: String,
    val retryCount: Int = 0,
    val lastError: String? = null,
    val matchedOrder: String? = null,
    val deviceName: String? = null,
    val deviceId: String? = null,
)

data class TransactionStats(
    val total: Int,
    val pending: Int,
    val sent: Int,
    val failed: Int,
    val captured: Int = 0,
    val totalAmount: Double = 0.0,
    val upiCount: Int = 0,
    val smsCount: Int = 0,
    val todayAmount: Double = 0.0,
    val todayCount: Int = 0
)

class TransactionQueueDb(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "paytm_webhook_queue.db"
        private const val DB_VERSION = 5
        private const val TABLE = "transactions"

        const val STATUS_PENDING = "PENDING"
        const val STATUS_SENT = "SENT"
        const val STATUS_FAILED = "FAILED"
        const val STATUS_CAPTURED = "CAPTURED"

        const val DEFAULT_SMS_LOOKBACK_MS = 120_000L
        const val DEFAULT_LATE_MERGE_WINDOW_MS = 180_000L

        private val COLUMNS = arrayOf(
            "id",
            "source_app",
            "amount",
            "sender_name",
            "upi_ref_number",
            "status",
            "created_at",
            "payload_json",
            "retry_count",
            "last_error",
            "matched_order",
            "device_name",
            "device_id"
        )

        @Volatile
        private var instance: TransactionQueueDb? = null

        fun getInstance(context: Context): TransactionQueueDb {
            return instance ?: synchronized(this) {
                instance ?: TransactionQueueDb(context.applicationContext).also { instance = it }
            }
        }
    }

    sealed interface EnqueueResult {
        data class Inserted(val id: Long) : EnqueueResult
        data class MergedPending(val id: Long) : EnqueueResult
        data class DeduplicatedSent(val id: Long) : EnqueueResult
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source_app TEXT NOT NULL,
                amount REAL,
                sender_name TEXT,
                upi_ref_number TEXT,
                status TEXT NOT NULL DEFAULT '$STATUS_PENDING',
                created_at INTEGER NOT NULL,
                payload_json TEXT NOT NULL,
                retry_count INTEGER NOT NULL DEFAULT 0,
                last_error TEXT,
                matched_order TEXT,
                device_name TEXT,
                device_id TEXT
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if ((oldVersion in 2..4) && (newVersion >= 5)) {
            if (oldVersion < 3) {
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN retry_count INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN last_error TEXT")
            }
            if (oldVersion < 4) {
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN matched_order TEXT")
            }
            if (oldVersion < 5) {
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN device_name TEXT")
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN device_id TEXT")
            }
        } else {
            db.execSQL("DROP TABLE IF EXISTS pending_transactions")
            db.execSQL("DROP TABLE IF EXISTS $TABLE")
            onCreate(db)
        }
    }

    /**
     * Strict check for whether any stored transaction already has the given 12-digit UTR.
     */
    fun existsByUtr(utr: String?): Boolean {
        val normalized = utr?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        readableDatabase.query(
            TABLE,
            arrayOf("id"),
            "LOWER(TRIM(upi_ref_number)) = LOWER(?)",
            arrayOf(normalized),
            null,
            null,
            "id DESC",
            "1"
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    /**
     * Checks if a transaction with the exact same amount (and compatible/generic sender)
     * AND a UTR already arrived in storage within [windowMs] (e.g. SMS arrived before Paytm).
     * If found, optionally enriches the existing row's sender name if [paytmTx] has a cleaner/longer
     * name, without inserting a duplicate row or firing a second webhook.
     */
    fun findAndEnrichRecentSmsMatch(
        paytmTx: TransactionData,
        windowMs: Long = DEFAULT_SMS_LOOKBACK_MS,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val amount = paytmTx.amount ?: return false
        val cutoff = nowMillis - windowMs

        return writableDatabase.transaction {
            val existing = findRecentWithUtrMatchingAmountLocked(amount, paytmTx.senderName, cutoff)
            if (existing == null) {
                false
            } else {
                val (existingId, _, _, existingSender, _, _, _, existingPayload) = existing
                val betterSender = SmsUtrMatcher.chooseCleanerSenderName(paytmTx.senderName, existingSender)
                val shouldUpdateSender = !betterSender.isNullOrBlank() &&
                    !betterSender.equals(existingSender?.trim(), ignoreCase = false)

                if (shouldUpdateSender) {
                    val updatedPayload = updatePayloadSenderName(existingPayload, betterSender)
                    val values = ContentValues().apply {
                        put("sender_name", betterSender)
                        put("payload_json", updatedPayload)
                    }
                    update(TABLE, values, "id = ?", arrayOf(existingId.toString()))
                }
                true
            }
        }
    }

    /**
     * Enriches an existing row matching [utr] if [candidateSender] is cleaner/longer,
     * without creating a duplicate row or resetting delivery status.
     */
    fun enrichSenderByUtrIfBetter(utr: String?, candidateSender: String?): Boolean {
        val normalizedUtr = utr?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val incomingSender = candidateSender?.trim()?.takeIf { it.isNotEmpty() } ?: return false

        return writableDatabase.transaction {
            val existing = findByUtrLocked(normalizedUtr)
            if (existing == null) {
                false
            } else {
                val (existingId, _, _, existingSender, _, _, _, existingPayload) = existing
                val betterSender = SmsUtrMatcher.chooseCleanerSenderName(incomingSender, existingSender)
                if (betterSender.isNullOrBlank() ||
                    betterSender.equals(existingSender?.trim(), ignoreCase = false)
                ) {
                    false
                } else {
                    val updatedPayload = updatePayloadSenderName(existingPayload, betterSender)
                    val values = ContentValues().apply {
                        put("sender_name", betterSender)
                        put("payload_json", updatedPayload)
                    }
                    update(TABLE, values, "id = ?", arrayOf(existingId.toString()))
                    true
                }
            }
        }
    }

    /**
     * Checks whether there is an existing UTR-less transaction row from the last [windowMs]
     * matching [amount] and compatible/generic [senderName].
     */
    fun hasRecentMissingUtrMatch(
        amount: Double?,
        senderName: String?,
        windowMs: Long = DEFAULT_LATE_MERGE_WINDOW_MS,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (amount == null) return false
        val cutoff = nowMillis - windowMs
        readableDatabase.query(
            TABLE,
            COLUMNS,
            "created_at >= ? AND (upi_ref_number IS NULL OR TRIM(upi_ref_number) = '')",
            arrayOf(cutoff.toString()),
            null,
            null,
            "id DESC",
            "20"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                val recAmt = rec.amount ?: continue
                if (abs(recAmt - amount) < 0.01 &&
                    SmsUtrMatcher.areSendersCompatible(rec.senderName, senderName)
                ) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Inserts a transaction, or merges/deduplicates it in-place:
     * 1. Strict UTR deduplication across all stored rows: if the same UTR already exists, ignore.
     * 2. If incoming has a UTR and an existing row from the last 180s has exact same amount
     *    and is missing a UTR, update that row in-place with the UTR & fuller cleaned sender name.
     *    Only re-queue a follow-up webhook if that existing row previously lacked a UTR.
     * 3. If incoming has NO UTR and an existing row from the last 180s already covers the same
     *    amount (+ compatible/generic sender), enrich sender if cleaner/longer and drop duplicate.
     */
    fun enqueueOrMerge(
        transaction: TransactionData,
        nowMillis: Long = System.currentTimeMillis()
    ): EnqueueResult {
        val cleanedSender = cleanSenderName(transaction.senderName).ifEmpty { null }
        val sanitizedTx = if (cleanedSender == transaction.senderName) {
            transaction
        } else {
            transaction.copy(senderName = cleanedSender)
        }
        val incomingUtr = sanitizedTx.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }
        val cutoff = nowMillis - DEFAULT_LATE_MERGE_WINDOW_MS

        return writableDatabase.transaction {
            // 1) Strict deduplication by 12-digit UTR across storage
            val sameUtrExisting = incomingUtr?.let { findByUtrLocked(it) }
            if (sameUtrExisting != null) {
                EnqueueResult.DeduplicatedSent(sameUtrExisting.id)
            } else {
                // 2) Load recent candidates within 180-second merge window
                val candidates = mutableListOf<TransactionRecord>()
                query(
                    TABLE,
                    COLUMNS,
                    "created_at >= ?",
                    arrayOf(cutoff.toString()),
                    null,
                    null,
                    "id DESC",
                    "30"
                ).use { cursor ->
                    while (cursor.moveToNext()) {
                        candidates.add(readRecord(cursor))
                    }
                }

                val incomingAmt = sanitizedTx.amount
                val existingMissingUtr = if (incomingUtr != null && incomingAmt != null) {
                    candidates.firstOrNull { rec ->
                        val recAmt = rec.amount ?: return@firstOrNull false
                        rec.upiRefNumber.isNullOrBlank() &&
                            abs(recAmt - incomingAmt) < 0.01 &&
                            SmsUtrMatcher.areSendersCompatible(rec.senderName, sanitizedTx.senderName)
                    }
                } else {
                    null
                }

                if (existingMissingUtr != null) {
                    val mergedSource = when {
                        existingMissingUtr.sourceApp != TransactionParser.SOURCE_SMS -> existingMissingUtr.sourceApp
                        sanitizedTx.sourceApp != TransactionParser.SOURCE_SMS -> sanitizedTx.sourceApp
                        else -> existingMissingUtr.sourceApp
                    }
                    val mergedSender = SmsUtrMatcher.chooseCleanerSenderName(
                        paytmSender = if (existingMissingUtr.sourceApp != TransactionParser.SOURCE_SMS) {
                            existingMissingUtr.senderName
                        } else {
                            sanitizedTx.senderName
                        },
                        smsSender = if (sanitizedTx.sourceApp == TransactionParser.SOURCE_SMS) {
                            sanitizedTx.senderName
                        } else {
                            existingMissingUtr.senderName
                        }
                    )
                    val resolvedDeviceName = existingMissingUtr.deviceName?.takeIf { it.isNotBlank() }
                        ?: sanitizedTx.deviceName?.takeIf { it.isNotBlank() }
                    val resolvedDeviceId = existingMissingUtr.deviceId?.takeIf { it.isNotBlank() }
                        ?: sanitizedTx.deviceId?.takeIf { it.isNotBlank() }
                    val mergedPayload = buildMergedPayload(
                        existingMissingUtr.payloadJson,
                        mergedSource,
                        existingMissingUtr.amount ?: incomingAmt,
                        mergedSender,
                        incomingUtr,
                        resolvedDeviceName,
                        resolvedDeviceId,
                        sanitizedTx
                    )

                    val values = ContentValues().apply {
                        put("source_app", mergedSource)
                        put("sender_name", mergedSender)
                        put("upi_ref_number", incomingUtr)
                        put("payload_json", mergedPayload)
                        if (resolvedDeviceName != null) put("device_name", resolvedDeviceName)
                        if (resolvedDeviceId != null) put("device_id", resolvedDeviceId)
                        // Previous row lacked a UTR -> re-send updated webhook once for this same row
                        put("status", STATUS_PENDING)
                        put("retry_count", 0)
                        putNull("last_error")
                    }
                    update(TABLE, values, "id = ?", arrayOf(existingMissingUtr.id.toString()))
                    EnqueueResult.MergedPending(existingMissingUtr.id)
                } else {
                    // 3) If incoming has NO UTR, check if a recent row with exact same amount already exists
                    val existingSameAmount = if (incomingUtr == null && incomingAmt != null) {
                        candidates.firstOrNull { rec ->
                            val recAmt = rec.amount ?: return@firstOrNull false
                            abs(recAmt - incomingAmt) < 0.01 &&
                                SmsUtrMatcher.areSendersCompatible(rec.senderName, sanitizedTx.senderName)
                        }
                    } else {
                        null
                    }

                    if (existingSameAmount != null) {
                        val betterSender = SmsUtrMatcher.chooseCleanerSenderName(
                            sanitizedTx.senderName,
                            existingSameAmount.senderName
                        )
                        val shouldUpdateSender = !betterSender.isNullOrBlank() &&
                            !betterSender.equals(existingSameAmount.senderName?.trim(), ignoreCase = false)
                        val shouldUpdateDevice = existingSameAmount.deviceName.isNullOrBlank() &&
                            !sanitizedTx.deviceName.isNullOrBlank()
                        if (shouldUpdateSender || shouldUpdateDevice) {
                            val values = ContentValues().apply {
                                if (shouldUpdateSender) {
                                    put("sender_name", betterSender)
                                    put(
                                        "payload_json",
                                        updatePayloadSenderName(
                                            existingSameAmount.payloadJson,
                                            betterSender
                                        )
                                    )
                                }
                                if (shouldUpdateDevice) {
                                    put("device_name", sanitizedTx.deviceName)
                                    sanitizedTx.deviceId?.let { put("device_id", it) }
                                }
                            }
                            update(
                                TABLE,
                                values,
                                "id = ?",
                                arrayOf(existingSameAmount.id.toString())
                            )
                        }
                        EnqueueResult.DeduplicatedSent(existingSameAmount.id)
                    } else {
                        // 4) Insert brand-new transaction row
                        val normalizedSender = SmsUtrMatcher.cleanNonGenericSenderName(sanitizedTx.senderName)
                        val normalizedTx = if (normalizedSender == sanitizedTx.senderName) {
                            sanitizedTx
                        } else {
                            sanitizedTx.copy(senderName = normalizedSender)
                        }
                        val values = ContentValues().apply {
                            put("source_app", normalizedTx.sourceApp)
                            put("amount", normalizedTx.amount)
                            put("sender_name", normalizedSender)
                            put("upi_ref_number", incomingUtr)
                            put("status", STATUS_PENDING)
                            put("created_at", nowMillis)
                            put("payload_json", normalizedTx.toJson())
                            put("retry_count", 0)
                            putNull("last_error")
                            putNull("matched_order")
                            put("device_name", normalizedTx.deviceName)
                            put("device_id", normalizedTx.deviceId)
                        }
                        val newId = insert(TABLE, null, values)
                        EnqueueResult.Inserted(newId)
                    }
                }
            }
        }
    }

    private fun findByUtrLocked(utr: String): TransactionRecord? {
        writableDatabase.query(
            TABLE,
            COLUMNS,
            "LOWER(TRIM(upi_ref_number)) = LOWER(?)",
            arrayOf(utr.trim()),
            null,
            null,
            "id DESC",
            "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    private fun findRecentWithUtrMatchingAmountLocked(
        amount: Double,
        senderName: String?,
        cutoffMillis: Long
    ): TransactionRecord? {
        writableDatabase.query(
            TABLE,
            COLUMNS,
            "created_at >= ? AND upi_ref_number IS NOT NULL AND TRIM(upi_ref_number) != ''",
            arrayOf(cutoffMillis.toString()),
            null,
            null,
            "id DESC",
            "20"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                val recAmt = rec.amount ?: continue
                if (abs(recAmt - amount) < 0.01 &&
                    SmsUtrMatcher.areSendersCompatible(rec.senderName, senderName)
                ) {
                    return rec
                }
            }
        }
        return null
    }

    private fun updatePayloadSenderName(jsonStr: String, senderName: String?): String {
        return try {
            JSONObject(jsonStr).apply {
                put("sender_name", senderName ?: JSONObject.NULL)
            }.toString()
        } catch (_: Exception) {
            jsonStr
        }
    }

    private fun buildMergedPayload(
        existingPayloadJson: String,
        mergedSource: String,
        mergedAmount: Double?,
        mergedSender: String?,
        mergedUtr: String?,
        deviceName: String?,
        deviceId: String?,
        incoming: TransactionData
    ): String {
        return try {
            JSONObject(existingPayloadJson).apply {
                put("source_app", mergedSource)
                put("amount", mergedAmount ?: JSONObject.NULL)
                put("sender_name", mergedSender ?: JSONObject.NULL)
                put("upi_ref_number", mergedUtr ?: JSONObject.NULL)
                if (!deviceName.isNullOrBlank()) {
                    put("device_name", deviceName)
                }
                if (!deviceId.isNullOrBlank()) {
                    put("device_id", deviceId)
                }
                if (incoming.sourceApp != TransactionParser.SOURCE_SMS) {
                    put("notification_title", incoming.title)
                    put("raw_message", incoming.rawMessage)
                }
            }.toString()
        } catch (_: Exception) {
            incoming.copy(
                sourceApp = mergedSource,
                amount = mergedAmount,
                senderName = mergedSender,
                upiRefNumber = mergedUtr,
                deviceName = deviceName,
                deviceId = deviceId
            ).toJson()
        }
    }

    fun markSent(id: Long, matchedOrder: String? = null) {
        val values = ContentValues().apply {
            put("status", STATUS_SENT)
            putNull("last_error")
            if (matchedOrder != null) {
                put("matched_order", matchedOrder)
            } else {
                putNull("matched_order")
            }
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
    }

    fun markFailed(id: Long, error: String?) {
        val values = ContentValues().apply {
            put("status", STATUS_FAILED)
            put("last_error", error)
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
    }

    fun markCapturedLocal(id: Long) {
        val values = ContentValues().apply {
            put("status", STATUS_CAPTURED)
            putNull("last_error")
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
    }

    fun updatePendingError(id: Long, error: String?) {
        val values = ContentValues().apply {
            put("last_error", error)
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
    }

    fun incrementRetryOrFail(id: Long, error: String?, maxRetries: Int) {
        writableDatabase.transaction {
            var currentRetries = 0
            query(
                TABLE,
                arrayOf("retry_count"),
                "id = ?",
                arrayOf(id.toString()),
                null,
                null,
                null
            ).use { cursor ->
                if (cursor.moveToFirst()) {
                    currentRetries = cursor.getInt(0)
                }
            }
            val nextRetries = currentRetries + 1
            val values = ContentValues().apply {
                put("retry_count", nextRetries)
                put("last_error", error)
                if (nextRetries >= maxRetries) {
                    put("status", STATUS_FAILED)
                }
            }
            update(TABLE, values, "id = ?", arrayOf(id.toString()))
        }
    }

    fun resetFailedToPending(): Int {
        val values = ContentValues().apply {
            put("status", STATUS_PENDING)
            put("retry_count", 0)
            putNull("last_error")
        }
        return writableDatabase.update(TABLE, values, "status = ?", arrayOf(STATUS_FAILED))
    }

    fun getPendingBatch(limit: Int = 50): List<TransactionRecord> {
        val list = mutableListOf<TransactionRecord>()
        readableDatabase.query(
            TABLE,
            COLUMNS,
            "status = ?",
            arrayOf(STATUS_PENDING),
            null,
            null,
            "id ASC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readRecord(cursor))
            }
        }
        return list
    }

    fun getAllTransactions(limit: Int = 100): List<TransactionRecord> {
        val list = mutableListOf<TransactionRecord>()
        readableDatabase.query(
            TABLE,
            COLUMNS,
            null,
            null,
            null,
            null,
            "id DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readRecord(cursor))
            }
        }
        return list
    }

    fun getTransactionById(id: Long): TransactionRecord? {
        readableDatabase.query(
            TABLE,
            COLUMNS,
            "id = ?",
            arrayOf(id.toString()),
            null,
            null,
            null,
            "1"
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    fun getStats(): TransactionStats {
        var total = 0
        var pending = 0
        var sent = 0
        var failed = 0
        var captured = 0
        var totalAmount = 0.0
        var upiCount = 0
        var smsCount = 0

        readableDatabase.rawQuery(
            "SELECT status, COUNT(*), COALESCE(SUM(amount), 0) FROM $TABLE GROUP BY status",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val status = cursor.getString(0)
                val count = cursor.getInt(1)
                val sum = cursor.getDouble(2)
                total += count
                totalAmount += sum
                when (status) {
                    STATUS_PENDING -> pending = count
                    STATUS_SENT -> sent = count
                    STATUS_FAILED -> failed = count
                    STATUS_CAPTURED -> captured = count
                }
            }
        }

        readableDatabase.rawQuery(
            "SELECT CASE WHEN LOWER(source_app) = ? THEN 'SMS' ELSE 'UPI' END, COUNT(*) FROM $TABLE GROUP BY 1",
            arrayOf(TransactionParser.SOURCE_SMS.lowercase())
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val bucket = cursor.getString(0)
                val count = cursor.getInt(1)
                if (bucket == "SMS") smsCount = count else upiCount = count
            }
        }

        var todayAmount = 0.0
        var todayCount = 0
        val startOfTodayMillis = java.time.LocalDate.now(java.time.ZoneId.systemDefault())
            .atStartOfDay(java.time.ZoneId.systemDefault())
            .toInstant()
            .toEpochMilli()

        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(amount), 0) FROM $TABLE WHERE created_at >= ?",
            arrayOf(startOfTodayMillis.toString())
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                todayCount = cursor.getInt(0)
                todayAmount = cursor.getDouble(1)
            }
        }

        return TransactionStats(total, pending, sent, failed, captured, totalAmount, upiCount, smsCount, todayAmount, todayCount)
    }

    fun pruneOldSentTransactions(
        retentionDays: Int = 14,
        nowMillis: Long = System.currentTimeMillis()
    ): Int {
        if (retentionDays <= 0) return 0
        val cutoff = nowMillis - retentionDays.toLong() * 24L * 60L * 60L * 1000L
        return writableDatabase.delete(
            TABLE,
            "(status = ? OR status = ?) AND created_at < ?",
            arrayOf(STATUS_SENT, STATUS_CAPTURED, cutoff.toString())
        )
    }

    fun updateDeviceNameForDeviceId(deviceId: String, newName: String) {
        val values = ContentValues().apply {
            put("device_name", newName)
            put("device_id", deviceId)
        }
        writableDatabase.update(
            TABLE,
            values,
            "device_id = ? OR device_id IS NULL",
            arrayOf(deviceId)
        )
    }

    fun clearAll() {
        writableDatabase.delete(TABLE, null, null)
    }

    private fun readRecord(cursor: Cursor): TransactionRecord {
        return TransactionRecord(
            id = cursor.getLong(0),
            sourceApp = cursor.getString(1),
            amount = if (cursor.isNull(2)) null else cursor.getDouble(2),
            senderName = cursor.getString(3),
            upiRefNumber = cursor.getString(4),
            status = cursor.getString(5),
            createdAt = cursor.getLong(6),
            payloadJson = cursor.getString(7),
            retryCount = cursor.getInt(8),
            lastError = cursor.getString(9),
            matchedOrder = cursor.getString(10),
            deviceName = cursor.getString(11),
            deviceId = cursor.getString(12)
        )
    }
}
