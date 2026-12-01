package com.codily.paymentwebhook

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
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
    val matchedOrder: String? = null
)

data class TransactionStats(
    val total: Int,
    val pending: Int,
    val sent: Int,
    val failed: Int
)

class TransactionQueueDb(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "paytm_webhook_queue.db"
        private const val DB_VERSION = 4
        private const val TABLE = "transactions"

        const val STATUS_PENDING = "PENDING"
        const val STATUS_SENT = "SENT"
        const val STATUS_FAILED = "FAILED"

        private const val MERGE_WINDOW_MS = 3 * 60 * 1000L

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
            "matched_order"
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
                matched_order TEXT
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion in 2..3 && newVersion >= 4) {
            if (oldVersion < 3) {
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN retry_count INTEGER NOT NULL DEFAULT 0")
                db.execSQL("ALTER TABLE $TABLE ADD COLUMN last_error TEXT")
            }
            db.execSQL("ALTER TABLE $TABLE ADD COLUMN matched_order TEXT")
        } else {
            db.execSQL("DROP TABLE IF EXISTS pending_transactions")
            db.execSQL("DROP TABLE IF EXISTS $TABLE")
            onCreate(db)
        }
    }

    fun enqueue(transaction: TransactionData): Long {
        val values = ContentValues().apply {
            put("source_app", transaction.sourceApp)
            put("amount", transaction.amount)
            put("sender_name", transaction.senderName)
            put("upi_ref_number", transaction.upiRefNumber)
            put("status", STATUS_PENDING)
            put("created_at", System.currentTimeMillis())
            put("payload_json", transaction.toJson())
            put("retry_count", 0)
            putNull("last_error")
            putNull("matched_order")
        }
        return writableDatabase.insert(TABLE, null, values)
    }

    /**
     * Inserts a transaction, or merges/deduplicates it into an existing matching record
     * from within the merge window (e.g. combining a Paytm notification and bank SMS
     * for the same payment into a single record).
     */
    fun enqueueOrMerge(transaction: TransactionData): EnqueueResult {
        val now = System.currentTimeMillis()
        val cutoff = now - MERGE_WINDOW_MS

        writableDatabase.beginTransaction()
        try {
            val candidates = mutableListOf<TransactionRecord>()
            writableDatabase.query(
                TABLE,
                COLUMNS,
                "created_at >= ?",
                arrayOf(cutoff.toString()),
                null,
                null,
                "id DESC",
                "20"
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    candidates.add(readRecord(cursor))
                }
            }

            val existing = candidates.firstOrNull { isMatchingTransaction(it, transaction) }
            if (existing == null) {
                val values = ContentValues().apply {
                    put("source_app", transaction.sourceApp)
                    put("amount", transaction.amount)
                    put("sender_name", transaction.senderName)
                    put("upi_ref_number", transaction.upiRefNumber)
                    put("status", STATUS_PENDING)
                    put("created_at", now)
                    put("payload_json", transaction.toJson())
                    put("retry_count", 0)
                    putNull("last_error")
                    putNull("matched_order")
                }
                val newId = writableDatabase.insert(TABLE, null, values)
                writableDatabase.setTransactionSuccessful()
                return EnqueueResult.Inserted(newId)
            }

            // Merge fields: prefer Paytm/non-SMS sourceApp and non-blank amount/sender/UTR
            val mergedSource = when {
                existing.sourceApp != TransactionParser.SOURCE_SMS -> existing.sourceApp
                transaction.sourceApp != TransactionParser.SOURCE_SMS -> transaction.sourceApp
                else -> existing.sourceApp
            }
            val mergedAmount = existing.amount ?: transaction.amount
            val mergedSender = existing.senderName?.takeIf { it.isNotBlank() }
                ?: transaction.senderName?.takeIf { it.isNotBlank() }
            val mergedUtr = existing.upiRefNumber?.takeIf { it.isNotBlank() }
                ?: transaction.upiRefNumber?.takeIf { it.isNotBlank() }

            val mergedPayload = buildMergedPayload(
                existing.payloadJson,
                mergedSource,
                mergedAmount,
                mergedSender,
                mergedUtr,
                transaction
            )

            val gainedNewInfo = (existing.upiRefNumber.isNullOrBlank() && !mergedUtr.isNullOrBlank()) ||
                (existing.senderName.isNullOrBlank() && !mergedSender.isNullOrBlank())

            val values = ContentValues().apply {
                put("source_app", mergedSource)
                put("amount", mergedAmount)
                put("sender_name", mergedSender)
                put("upi_ref_number", mergedUtr)
                put("payload_json", mergedPayload)
                if (existing.status == STATUS_FAILED && gainedNewInfo) {
                    put("status", STATUS_PENDING)
                    put("retry_count", 0)
                    putNull("last_error")
                }
            }
            writableDatabase.update(TABLE, values, "id = ?", arrayOf(existing.id.toString()))
            writableDatabase.setTransactionSuccessful()

            return when {
                existing.status == STATUS_SENT && !gainedNewInfo -> EnqueueResult.DeduplicatedSent(existing.id)
                existing.status == STATUS_SENT -> {
                    // Re-send once if an incomplete SENT record just gained missing UTR/sender from SMS
                    val resetValues = ContentValues().apply {
                        put("status", STATUS_PENDING)
                        put("retry_count", 0)
                        putNull("last_error")
                    }
                    writableDatabase.update(TABLE, resetValues, "id = ?", arrayOf(existing.id.toString()))
                    EnqueueResult.MergedPending(existing.id)
                }
                else -> EnqueueResult.MergedPending(existing.id)
            }
        } finally {
            writableDatabase.endTransaction()
        }
    }

    private fun isMatchingTransaction(existing: TransactionRecord, incoming: TransactionData): Boolean {
        val existingUtr = existing.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }
        val incomingUtr = incoming.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }

        if (existingUtr != null && incomingUtr != null) {
            return existingUtr.equals(incomingUtr, ignoreCase = true)
        }

        val existingAmt = existing.amount ?: return false
        val incomingAmt = incoming.amount ?: return false
        if (abs(existingAmt - incomingAmt) >= 0.01) return false

        val complementarySources = (existing.sourceApp == TransactionParser.SOURCE_SMS) !=
            (incoming.sourceApp == TransactionParser.SOURCE_SMS)
        if (!complementarySources) return false

        return SmsUtrMatcher.areSendersCompatible(existing.senderName, incoming.senderName)
    }

    private fun buildMergedPayload(
        existingPayloadJson: String,
        mergedSource: String,
        mergedAmount: Double?,
        mergedSender: String?,
        mergedUtr: String?,
        incoming: TransactionData
    ): String {
        return try {
            JSONObject(existingPayloadJson).apply {
                put("source_app", mergedSource)
                put("amount", mergedAmount ?: JSONObject.NULL)
                put("sender_name", mergedSender ?: JSONObject.NULL)
                put("upi_ref_number", mergedUtr ?: JSONObject.NULL)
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
                upiRefNumber = mergedUtr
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

    fun updatePendingError(id: Long, error: String?) {
        val values = ContentValues().apply {
            put("last_error", error)
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
    }

    fun incrementRetryOrFail(id: Long, error: String?, maxRetries: Int) {
        writableDatabase.beginTransaction()
        try {
            var currentRetries = 0
            writableDatabase.query(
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
            writableDatabase.update(TABLE, values, "id = ?", arrayOf(id.toString()))
            writableDatabase.setTransactionSuccessful()
        } finally {
            writableDatabase.endTransaction()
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

    fun getStats(): TransactionStats {
        var total = 0
        var pending = 0
        var sent = 0
        var failed = 0

        readableDatabase.rawQuery(
            "SELECT status, COUNT(*) FROM $TABLE GROUP BY status", null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val status = cursor.getString(0)
                val count = cursor.getInt(1)
                total += count
                when (status) {
                    STATUS_PENDING -> pending = count
                    STATUS_SENT -> sent = count
                    STATUS_FAILED -> failed = count
                }
            }
        }
        return TransactionStats(total, pending, sent, failed)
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
            matchedOrder = cursor.getString(10)
        )
    }
}
