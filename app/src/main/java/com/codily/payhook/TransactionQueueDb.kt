package com.codily.payhook

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import androidx.core.database.sqlite.transaction
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.UUID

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
    val captureStatus: String = TransactionQueueDb.CAPTURE_CAPTURED,
    val syncStatus: String = TransactionQueueDb.SYNC_LOCAL_ONLY,
    val deviceName: String? = null,
    val deviceId: String? = null,
    val firebaseKey: String? = null,
    val createdAt: Long = transactionTimestamp,
    val updatedAt: Long = transactionTimestamp,
) {
    val amount: Double?
        get() = if (amountMinor > 0L) BigDecimal.valueOf(amountMinor, 2).toDouble() else null

    val upiRefNumber: String?
        get() = utr?.takeIf { it.isNotBlank() } ?: upiReference?.takeIf { it.isNotBlank() }

    val status: String
        get() = captureStatus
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
) {
    val totalAmount: Double
        get() = BigDecimal.valueOf(totalAmountMinor, 2).toDouble()

    val todayAmount: Double
        get() = BigDecimal.valueOf(todayAmountMinor, 2).toDouble()
}

class TransactionQueueDb private constructor(
    context: Context,
    dbName: String,
) : SQLiteOpenHelper(context, dbName, null, DB_VERSION) {

    constructor(context: Context) : this(context, DB_NAME)

    companion object {
        private const val TAG = "TransactionQueueDb"
        internal const val DB_NAME = "payhook.db"
        internal const val LEGACY_DB_NAME = "paytm_webhook_queue.db"
        private const val DB_VERSION = 9

        private const val TABLE = "transactions"
        private const val TABLE_V8_TEMP = "transactions_v8_migrating"
        private const val MERCHANT_PROFILE_TABLE = "merchant_profile"
        private const val LEGACY_DELIVERIES_TABLE = "webhook_deliveries"

        // Capture statuses (Section 5.2)
        const val CAPTURE_CAPTURED = "CAPTURED"
        const val CAPTURE_ENRICHED = "ENRICHED"
        const val CAPTURE_UNMATCHED = "UNMATCHED"
        const val CAPTURE_IGNORED = "IGNORED"

        // Sync statuses (Section 5.2)
        const val SYNC_LOCAL_ONLY = "LOCAL_ONLY"
        const val SYNC_PENDING = "SYNC_PENDING"
        const val SYNC_SYNCED = "SYNCED"
        const val SYNC_FAILED = "SYNC_FAILED"

        const val DEFAULT_SMS_LOOKBACK_MS = 120_000L
        const val DEFAULT_LATE_MERGE_WINDOW_MS = 180_000L
        private const val DUPLICATE_NOTIF_WINDOW_MS = 20_000L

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

        @Volatile
        private var instance: TransactionQueueDb? = null

        fun getInstance(context: Context): TransactionQueueDb {
            return instance ?: synchronized(this) {
                instance ?: run {
                    val appContext = context.applicationContext
                    migrateLegacyDatabaseIfNeeded(appContext, DB_NAME, LEGACY_DB_NAME)
                    TransactionQueueDb(appContext, DB_NAME).also { instance = it }
                }
            }
        }

        internal fun createForTest(context: Context, dbName: String): TransactionQueueDb {
            return TransactionQueueDb(context.applicationContext, dbName)
        }

        internal fun createWithLegacyMigrationForTest(
            context: Context,
            dbName: String,
            legacyDbName: String,
        ): TransactionQueueDb {
            val appContext = context.applicationContext
            migrateLegacyDatabaseIfNeeded(appContext, dbName, legacyDbName)
            return TransactionQueueDb(appContext, dbName)
        }

        /**
         * Safely and idempotently migrates legacy `paytm_webhook_queue.db` to `payhook.db`
         * using a temporary migrating copy before atomic rename so interrupted migrations
         * recover cleanly without data loss.
         */
        internal fun migrateLegacyDatabaseIfNeeded(
            context: Context,
            targetDbName: String = DB_NAME,
            legacyDbName: String = LEGACY_DB_NAME,
        ) {
            val legacyFile = context.getDatabasePath(legacyDbName)
            val targetFile = context.getDatabasePath(targetDbName)
            val migratingFile = context.getDatabasePath("$targetDbName.migrating")

            if (!legacyFile.exists()) {
                migratingFile.delete()
                return
            }

            if (targetFile.exists()) {
                // Target already exists; verify it opens at v8 before cleaning legacy leftover.
                if (isDatabaseAtVersion(targetFile, DB_VERSION)) {
                    deleteDatabaseFiles(legacyFile)
                    migratingFile.delete()
                    return
                }
            }

            try {
                targetFile.parentFile?.mkdirs()
                checkpointLegacyWal(legacyFile)
                migratingFile.delete()
                legacyFile.copyTo(migratingFile, overwrite = true)

                SQLiteDatabase.openDatabase(migratingFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    val currentVersion = db.version
                    if (currentVersion < DB_VERSION) {
                        db.transaction {
                            migrateSchemaToV8(this, currentVersion)
                            version = DB_VERSION
                        }
                    }
                }

                if (targetFile.exists()) {
                    deleteDatabaseFiles(targetFile)
                }
                if (!migratingFile.renameTo(targetFile)) {
                    migratingFile.copyTo(targetFile, overwrite = true)
                    migratingFile.delete()
                }
                if (isDatabaseAtVersion(targetFile, DB_VERSION)) {
                    deleteDatabaseFiles(legacyFile)
                }
            } catch (e: Exception) {
                Log.e(TAG, "Legacy database migration failed; preserving legacy db for retry", e)
                migratingFile.delete()
            }
        }

        private fun checkpointLegacyWal(legacyFile: File) {
            try {
                SQLiteDatabase.openDatabase(legacyFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                    db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
                }
            } catch (_: Exception) {
                // Legacy DB may not use WAL; safe to proceed with file copy.
            }
        }

        private fun isDatabaseAtVersion(dbFile: File, expectedVersion: Int): Boolean {
            return try {
                SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                    db.version >= expectedVersion && tableExistsStatic(db, TABLE)
                }
            } catch (_: Exception) {
                false
            }
        }

        private fun deleteDatabaseFiles(dbFile: File) {
            dbFile.delete()
            File("${dbFile.absolutePath}-wal").delete()
            File("${dbFile.absolutePath}-shm").delete()
            File("${dbFile.absolutePath}-journal").delete()
        }

        private fun tableExistsStatic(db: SQLiteDatabase, tableName: String): Boolean {
            db.rawQuery(
                "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1",
                arrayOf(tableName)
            ).use { cursor ->
                return cursor.moveToFirst()
            }
        }

        internal fun migrateSchemaToV8(db: SQLiteDatabase, oldVersion: Int) {
            db.execSQL("DROP TABLE IF EXISTS $LEGACY_DELIVERIES_TABLE")
            db.execSQL("DROP INDEX IF EXISTS idx_deliveries_tx_id")
            db.execSQL("DROP INDEX IF EXISTS idx_deliveries_status_retry")
            db.execSQL("DROP INDEX IF EXISTS idx_transactions_utr")
            db.execSQL("DROP INDEX IF EXISTS idx_transactions_utr_nocase")
            db.execSQL("DROP INDEX IF EXISTS idx_transactions_status")
            db.execSQL("DROP INDEX IF EXISTS idx_transactions_status_created")
            db.execSQL("DROP INDEX IF EXISTS idx_transactions_created_at")

            val hasTransactions = tableExistsStatic(db, TABLE)
            if (!hasTransactions) {
                if (oldVersion < 2) {
                    db.execSQL("DROP TABLE IF EXISTS pending_transactions")
                }
                createV8TablesAndIndexes(db, TABLE)
                return
            }

            // Already migrated to v8+ transaction schema if amount_minor & capture_status exist
            val existingCols = readColumnNames(db, TABLE)
            if ("amount_minor" in existingCols && "capture_status" in existingCols && "sync_status" in existingCols) {
                createMerchantProfileTable(db)
                ensureMerchantProfileColumns(db)
                createTransactionsIndexes(db)
                return
            }

            db.execSQL("DROP TABLE IF EXISTS $TABLE_V8_TEMP")
            createTransactionsTable(db, TABLE_V8_TEMP)

            val hasDeviceName = "device_name" in existingCols
            val hasDeviceId = "device_id" in existingCols
            val hasPayloadJson = "payload_json" in existingCols
            val hasUpiRef = "upi_ref_number" in existingCols

            val selectCols = buildList {
                add("id")
                add("source_app")
                add("amount")
                add("sender_name")
                if (hasUpiRef) add("upi_ref_number") else add("NULL AS upi_ref_number")
                add("created_at")
                if (hasPayloadJson) add("payload_json") else add("NULL AS payload_json")
                if (hasDeviceName) add("device_name") else add("NULL AS device_name")
                if (hasDeviceId) add("device_id") else add("NULL AS device_id")
            }.joinToString(", ")

            db.rawQuery("SELECT $selectCols FROM $TABLE ORDER BY id ASC", null).use { cursor ->
                while (cursor.moveToNext()) {
                    val oldId = cursor.getLong(0)
                    val sourceApp = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: "PayHook"
                    val amountDouble = if (cursor.isNull(2)) null else cursor.getDouble(2)
                    val amountMinor = amountDouble
                        ?.takeIf { it > 0.0 }
                        ?.let { BigDecimal.valueOf(it).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong() }
                        ?: 0L
                    val senderName = cursor.getString(3)?.trim()?.takeIf { it.isNotEmpty() }
                    val utr = cursor.getString(4)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                    val createdAt = cursor.getLong(5)
                    val payloadJson = cursor.getString(6)
                    val deviceName = cursor.getString(7)?.trim()?.takeIf { it.isNotEmpty() }
                    val deviceId = cursor.getString(8)?.trim()?.takeIf { it.isNotEmpty() }

                    val (notifTitle, notifText) = extractNotificationMetadata(payloadJson)
                    val firebaseKey = if (!deviceId.isNullOrBlank()) {
                        val safeDev = deviceId.replace(Regex("""[.#$\[\]/]"""), "_").take(32)
                        "tx_${createdAt}_${safeDev}_$oldId"
                    } else {
                        null
                    }

                    val values = ContentValues().apply {
                        put("id", oldId.toString())
                        put("amount_minor", amountMinor)
                        put("currency", "INR")
                        if (senderName != null) put("sender_name", senderName) else putNull("sender_name")
                        put("source_app", sourceApp)
                        putNull("upi_reference")
                        if (utr != null) put("utr", utr) else putNull("utr")
                        if (notifTitle != null) put("notification_title", notifTitle) else putNull("notification_title")
                        if (notifText != null) put("notification_text", notifText) else putNull("notification_text")
                        put("transaction_timestamp", createdAt)
                        put("capture_status", CAPTURE_CAPTURED)
                        put("sync_status", SYNC_LOCAL_ONLY)
                        if (deviceName != null) put("device_name", deviceName) else putNull("device_name")
                        if (deviceId != null) put("device_id", deviceId) else putNull("device_id")
                        if (firebaseKey != null) put("firebase_key", firebaseKey) else putNull("firebase_key")
                        put("created_at", createdAt)
                        put("updated_at", createdAt)
                    }
                    db.insertOrThrow(TABLE_V8_TEMP, null, values)
                }
            }

            db.execSQL("DROP TABLE $TABLE")
            db.execSQL("ALTER TABLE $TABLE_V8_TEMP RENAME TO $TABLE")
            createTransactionsIndexes(db)
            createMerchantProfileTable(db)
            ensureMerchantProfileColumns(db)
        }

        private fun extractNotificationMetadata(payloadJson: String?): Pair<String?, String?> {
            if (payloadJson.isNullOrBlank()) return null to null
            return try {
                val obj = JSONObject(payloadJson)
                val title = obj.optString("notification_title", "").trim().ifEmpty { null }
                val text = obj.optString("raw_message", "").trim().ifEmpty { null }
                title to text
            } catch (_: Exception) {
                null to null
            }
        }

        private fun readColumnNames(db: SQLiteDatabase, tableName: String): Set<String> {
            val cols = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
                val idx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (idx >= 0) cols.add(cursor.getString(idx).lowercase())
                }
            }
            return cols
        }

        private fun createV8TablesAndIndexes(db: SQLiteDatabase, tableName: String) {
            createTransactionsTable(db, tableName)
            createTransactionsIndexes(db)
            createMerchantProfileTable(db)
            ensureMerchantProfileColumns(db)
        }

        private fun createTransactionsTable(db: SQLiteDatabase, tableName: String) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $tableName (
                    id TEXT PRIMARY KEY,
                    amount_minor INTEGER NOT NULL,
                    currency TEXT NOT NULL DEFAULT 'INR',
                    sender_name TEXT,
                    source_app TEXT NOT NULL,
                    upi_reference TEXT,
                    utr TEXT,
                    notification_title TEXT,
                    notification_text TEXT,
                    transaction_timestamp INTEGER NOT NULL,
                    capture_status TEXT NOT NULL DEFAULT '$CAPTURE_CAPTURED',
                    sync_status TEXT NOT NULL DEFAULT '$SYNC_LOCAL_ONLY',
                    device_name TEXT,
                    device_id TEXT,
                    firebase_key TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }

        private fun createTransactionsIndexes(db: SQLiteDatabase) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_utr ON $TABLE(utr COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_upi_ref ON $TABLE(upi_reference COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_timestamp ON $TABLE(transaction_timestamp DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_capture_status ON $TABLE(capture_status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_sync_status ON $TABLE(sync_status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_device_id ON $TABLE(device_id)")
        }

        private fun createMerchantProfileTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $MERCHANT_PROFILE_TABLE (
                    id TEXT PRIMARY KEY,
                    upi_id TEXT NOT NULL,
                    payee_name TEXT NOT NULL,
                    default_note TEXT,
                    base_upi_uri TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent()
            )
        }

        private fun ensureMerchantProfileColumns(db: SQLiteDatabase) {
            val cols = readColumnNames(db, MERCHANT_PROFILE_TABLE)
            if ("base_upi_uri" !in cols) {
                db.execSQL("ALTER TABLE $MERCHANT_PROFILE_TABLE ADD COLUMN base_upi_uri TEXT")
            }
        }
    }

    sealed interface EnqueueResult {
        data class Inserted(val id: String) : EnqueueResult
        data class Enriched(val id: String) : EnqueueResult
        data class Deduplicated(val id: String) : EnqueueResult
        data class UnmatchedInserted(val id: String) : EnqueueResult
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        createV8TablesAndIndexes(db, TABLE)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < DB_VERSION) {
            migrateSchemaToV8(db, oldVersion)
        }
    }

    fun existsByUtr(utr: String?): Boolean {
        val normalized = utr?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        readableDatabase.query(
            TABLE,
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
     * Checks whether a standalone un-merged SMS record with the same exact amount and compatible
     * sender arrived within [windowMs]. Only matches un-merged SMS rows (`source_app = 'SMS'` and
     * `capture_status = 'CAPTURED'`) so a second separate payment is never wrongly dropped.
     */
    fun findAndEnrichStandaloneSmsMatch(
        paytmTx: TransactionData,
        windowMs: Long = DEFAULT_SMS_LOOKBACK_MS,
        nowMillis: Long = paytmTx.transactionTimestampMillis ?: System.currentTimeMillis(),
    ): Boolean {
        val amountMinor = paytmTx.resolvedAmountMinor().takeIf { it > 0L } ?: return false
        val minTs = nowMillis - windowMs
        val maxTs = nowMillis + windowMs

        return writableDatabase.transaction {
            val matches = findStandaloneSmsCandidatesLocked(amountMinor, paytmTx.senderName, minTs, maxTs)
            if (matches.size != 1) {
                false
            } else {
                val existing = matches[0]
                val betterSender = SmsUtrMatcher.chooseCleanerSenderName(paytmTx.senderName, existing.senderName)
                val nextSync = if (existing.syncStatus == SYNC_SYNCED) SYNC_PENDING else existing.syncStatus
                val values = ContentValues().apply {
                    put("source_app", paytmTx.sourceApp)
                    if (betterSender != null) put("sender_name", betterSender)
                    if (paytmTx.title.isNotBlank()) put("notification_title", paytmTx.title)
                    if (paytmTx.rawMessage.isNotBlank()) put("notification_text", paytmTx.rawMessage)
                    put("capture_status", CAPTURE_ENRICHED)
                    put("sync_status", nextSync)
                    put("updated_at", System.currentTimeMillis())
                }
                update(TABLE, values, "id = ?", arrayOf(existing.id))
                true
            }
        }
    }

    fun enrichSenderByUtrIfBetter(utr: String?, candidateSender: String?): Boolean {
        val normalizedUtr = utr?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        val incomingSender = candidateSender?.trim()?.takeIf { it.isNotEmpty() } ?: return false

        return writableDatabase.transaction {
            val existing = findByUtrOrRefLocked(normalizedUtr, null) ?: return@transaction false
            val betterSender = SmsUtrMatcher.chooseCleanerSenderName(incomingSender, existing.senderName)
            if (betterSender.isNullOrBlank() ||
                betterSender.equals(existing.senderName?.trim(), ignoreCase = false)
            ) {
                false
            } else {
                val nextSync = if (existing.syncStatus == SYNC_SYNCED) SYNC_PENDING else existing.syncStatus
                val values = ContentValues().apply {
                    put("sender_name", betterSender)
                    put("capture_status", CAPTURE_ENRICHED)
                    put("sync_status", nextSync)
                    put("updated_at", System.currentTimeMillis())
                }
                update(TABLE, values, "id = ?", arrayOf(existing.id))
                true
            }
        }
    }

    fun hasRecentMissingUtrMatch(
        amountMinor: Long,
        senderName: String?,
        windowMs: Long = DEFAULT_LATE_MERGE_WINDOW_MS,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        if (amountMinor <= 0L) return false
        val cutoff = nowMillis - windowMs
        readableDatabase.query(
            TABLE,
            COLUMNS,
            "transaction_timestamp >= ? AND amount_minor = ? AND (utr IS NULL OR TRIM(utr) = '') AND capture_status != ?",
            arrayOf(cutoff.toString(), amountMinor.toString(), CAPTURE_IGNORED),
            null,
            null,
            "transaction_timestamp DESC",
            "20",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if (SmsUtrMatcher.areSendersCompatible(rec.senderName, senderName)) {
                    return true
                }
            }
        }
        return false
    }

    /**
     * Inserts, deduplicates, or enriches a payment notification / bank SMS record using:
     * 1) Exact UTR / UPI reference match
     * 2) Strong unambiguous match on exact minor amount, compatible sender, and time window
     * 3) Ambiguous matches retained with `UNMATCHED` capture status rather than auto-merged
     */
    fun enqueueOrMerge(
        transaction: TransactionData,
        nowMillis: Long = transaction.transactionTimestampMillis ?: System.currentTimeMillis(),
        initialSyncStatus: String = SYNC_LOCAL_ONLY,
    ): EnqueueResult {
        val cleanedSender = SmsUtrMatcher.cleanNonGenericSenderName(transaction.senderName)
        val incomingUtr = transaction.upiRefNumber?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val incomingRef = transaction.upiReference?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val incomingAmountMinor = transaction.resolvedAmountMinor()
        val txTimestamp = transaction.transactionTimestampMillis ?: nowMillis

        return writableDatabase.transaction {
            // 1. Exact UTR / UPI reference match
            val exactMatch = if (incomingUtr != null || incomingRef != null) {
                findByUtrOrRefLocked(incomingUtr, incomingRef)
            } else {
                null
            }
            if (exactMatch != null) {
                val enrichResult = enrichExistingInPlaceLocked(
                    existing = exactMatch,
                    incoming = transaction,
                    incomingSender = cleanedSender,
                    incomingUtr = incomingUtr,
                    incomingRef = incomingRef,
                    nowMillis = System.currentTimeMillis(),
                )
                if (enrichResult) EnqueueResult.Enriched(exactMatch.id) else EnqueueResult.Deduplicated(exactMatch.id)
            } else if (incomingUtr != null && incomingAmountMinor > 0L) {
                // 2a. Incoming has UTR -> check for UTR-less notification within merge window
                val minTs = txTimestamp - DEFAULT_LATE_MERGE_WINDOW_MS
                val maxTs = txTimestamp + DEFAULT_LATE_MERGE_WINDOW_MS
                val candidates = findMissingUtrCandidatesLocked(incomingAmountMinor, cleanedSender, minTs, maxTs)

                when (candidates.size) {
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
                    0 -> {
                        val newId = insertNewRecordLocked(
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = incomingUtr,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = CAPTURE_CAPTURED,
                            syncStatus = initialSyncStatus,
                            nowMillis = nowMillis,
                        )
                        EnqueueResult.Inserted(newId)
                    }
                    else -> {
                        // Ambiguous match (> 1 UTR-less candidate): retain for review instead of guessing
                        val newId = insertNewRecordLocked(
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = incomingUtr,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = CAPTURE_UNMATCHED,
                            syncStatus = initialSyncStatus,
                            nowMillis = nowMillis,
                        )
                        EnqueueResult.UnmatchedInserted(newId)
                    }
                }
            } else {
                // 2b. Incoming has NO UTR
                // First guard against identical re-posted Android notification within 20s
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
                } else if (transaction.sourceApp != TransactionParser.SOURCE_SMS && incomingAmountMinor > 0L) {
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
                        0 -> {
                            val newId = insertNewRecordLocked(
                                transaction = transaction,
                                amountMinor = incomingAmountMinor,
                                senderName = cleanedSender,
                                utr = null,
                                upiReference = incomingRef,
                                txTimestamp = txTimestamp,
                                captureStatus = CAPTURE_CAPTURED,
                                syncStatus = initialSyncStatus,
                                nowMillis = nowMillis,
                            )
                            EnqueueResult.Inserted(newId)
                        }
                        else -> {
                            val newId = insertNewRecordLocked(
                                transaction = transaction,
                                amountMinor = incomingAmountMinor,
                                senderName = cleanedSender,
                                utr = null,
                                upiReference = incomingRef,
                                txTimestamp = txTimestamp,
                                captureStatus = CAPTURE_UNMATCHED,
                                syncStatus = initialSyncStatus,
                                nowMillis = nowMillis,
                            )
                            EnqueueResult.UnmatchedInserted(newId)
                        }
                    }
                } else {
                    val newId = insertNewRecordLocked(
                        transaction = transaction,
                        amountMinor = incomingAmountMinor,
                        senderName = cleanedSender,
                        utr = null,
                        upiReference = incomingRef,
                        txTimestamp = txTimestamp,
                        captureStatus = CAPTURE_CAPTURED,
                        syncStatus = initialSyncStatus,
                        nowMillis = nowMillis,
                    )
                    EnqueueResult.Inserted(newId)
                }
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
        val mergedSender = SmsUtrMatcher.chooseCleanerSenderName(
            paytmSender = if (existing.sourceApp != TransactionParser.SOURCE_SMS) existing.senderName else incomingSender,
            smsSender = if (incoming.sourceApp == TransactionParser.SOURCE_SMS) incomingSender else existing.senderName,
        )
        val mergedUtr = existing.utr?.takeIf { it.isNotBlank() } ?: incomingUtr
        val mergedRef = existing.upiReference?.takeIf { it.isNotBlank() } ?: incomingRef
        val mergedTitle = if (existing.sourceApp == TransactionParser.SOURCE_SMS && incoming.sourceApp != TransactionParser.SOURCE_SMS) {
            incoming.title.takeIf { it.isNotBlank() } ?: existing.notificationTitle
        } else {
            existing.notificationTitle ?: incoming.title.takeIf { it.isNotBlank() }
        }
        val mergedText = if (existing.sourceApp == TransactionParser.SOURCE_SMS && incoming.sourceApp != TransactionParser.SOURCE_SMS) {
            incoming.rawMessage.takeIf { it.isNotBlank() } ?: existing.notificationText
        } else {
            existing.notificationText ?: incoming.rawMessage.takeIf { it.isNotBlank() }
        }
        val mergedDeviceName = existing.deviceName?.takeIf { it.isNotBlank() } ?: incoming.deviceName?.takeIf { it.isNotBlank() }
        val mergedDeviceId = existing.deviceId?.takeIf { it.isNotBlank() } ?: incoming.deviceId?.takeIf { it.isNotBlank() }

        val changed = mergedSource != existing.sourceApp ||
            mergedSender != existing.senderName ||
            mergedUtr != existing.utr ||
            mergedRef != existing.upiReference ||
            mergedTitle != existing.notificationTitle ||
            mergedText != existing.notificationText ||
            mergedDeviceName != existing.deviceName ||
            mergedDeviceId != existing.deviceId

        if (!changed) return false

        // Preserve original id, transaction_timestamp, created_at, and do not reset unrelated state.
        // Only transition SYNCED -> SYNC_PENDING when new enriched metadata needs pushing.
        val nextSyncStatus = if (existing.syncStatus == SYNC_SYNCED) SYNC_PENDING else existing.syncStatus
        val nextCaptureStatus = if (existing.captureStatus == CAPTURE_CAPTURED || existing.captureStatus == CAPTURE_ENRICHED) {
            CAPTURE_ENRICHED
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
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(existing.id))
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
            ?.replace(Regex("""[.#$\[\]/]"""), "_")?.take(32) ?: "local"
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
        writableDatabase.insertOrThrow(TABLE, null, values)
        return newId
    }

    private fun findByUtrOrRefLocked(utr: String?, upiRef: String?): TransactionRecord? {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!utr.isNullOrBlank()) {
            clauses.add("utr = ? COLLATE NOCASE")
            args.add(utr.trim())
            clauses.add("upi_reference = ? COLLATE NOCASE")
            args.add(utr.trim())
        }
        if (!upiRef.isNullOrBlank() && !upiRef.equals(utr, ignoreCase = true)) {
            clauses.add("upi_reference = ? COLLATE NOCASE")
            args.add(upiRef.trim())
            clauses.add("utr = ? COLLATE NOCASE")
            args.add(upiRef.trim())
        }
        if (clauses.isEmpty()) return null

        writableDatabase.query(
            TABLE,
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
        writableDatabase.query(
            TABLE,
            COLUMNS,
            "transaction_timestamp BETWEEN ? AND ? AND amount_minor = ? AND (utr IS NULL OR TRIM(utr) = '') AND capture_status != ?",
            arrayOf(minTs.toString(), maxTs.toString(), amountMinor.toString(), CAPTURE_IGNORED),
            null,
            null,
            "transaction_timestamp DESC",
            "20",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if (SmsUtrMatcher.areSendersCompatible(rec.senderName, senderName)) {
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
        writableDatabase.query(
            TABLE,
            COLUMNS,
            "transaction_timestamp BETWEEN ? AND ? AND amount_minor = ? AND source_app = ? AND capture_status = ? AND utr IS NOT NULL AND TRIM(utr) != ''",
            arrayOf(
                minTs.toString(),
                maxTs.toString(),
                amountMinor.toString(),
                TransactionParser.SOURCE_SMS,
                CAPTURE_CAPTURED,
            ),
            null,
            null,
            "transaction_timestamp DESC",
            "20",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if (SmsUtrMatcher.areSendersCompatible(rec.senderName, senderName)) {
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
        writableDatabase.query(
            TABLE,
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
                val sameSender = rec.senderName.orEmpty().trim().equals(senderName.orEmpty().trim(), ignoreCase = true)
                if (sameText && sameSender) {
                    return rec
                }
            }
        }
        return null
    }

    fun markSyncPending(id: String, nowMillis: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("sync_status", SYNC_PENDING)
            put("updated_at", nowMillis)
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id))
    }

    fun markSynced(
        id: String,
        firebaseKey: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val values = ContentValues().apply {
            put("sync_status", SYNC_SYNCED)
            if (!firebaseKey.isNullOrBlank()) {
                put("firebase_key", firebaseKey)
            }
            put("updated_at", nowMillis)
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id))
    }

    fun markSyncFailed(id: String, nowMillis: Long = System.currentTimeMillis()) {
        val values = ContentValues().apply {
            put("sync_status", SYNC_FAILED)
            put("updated_at", nowMillis)
        }
        writableDatabase.update(TABLE, values, "id = ?", arrayOf(id))
    }

    fun getPendingSyncBatch(limit: Int = 50): List<TransactionRecord> {
        val list = mutableListOf<TransactionRecord>()
        readableDatabase.query(
            TABLE,
            COLUMNS,
            "sync_status = ? OR sync_status = ?",
            arrayOf(SYNC_PENDING, SYNC_FAILED),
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
        if (beforeTimestamp != null && beforeId != null) {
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
        readableDatabase.query(
            TABLE,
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
        readableDatabase.query(
            TABLE,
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
        val startOfToday = Formatters.startOfTodayMillis()
        return getStatsForToday(startOfToday)
    }

    fun getStatsForToday(startOfTodayMillis: Long): TransactionStats {
        var total = 0
        var captured = 0
        var enriched = 0
        var unmatched = 0
        var totalAmountMinor = 0L

        readableDatabase.rawQuery(
            "SELECT capture_status, COUNT(*), COALESCE(SUM(amount_minor), 0) FROM $TABLE GROUP BY capture_status",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val status = cursor.getString(0)
                val count = cursor.getInt(1)
                val sum = cursor.getLong(2)
                when (status) {
                    CAPTURE_CAPTURED -> {
                        captured = count
                        total += count
                        totalAmountMinor += sum
                    }
                    CAPTURE_ENRICHED -> {
                        enriched = count
                        total += count
                        totalAmountMinor += sum
                    }
                    CAPTURE_UNMATCHED -> unmatched = count
                }
            }
        }

        var localOnly = 0
        var syncPending = 0
        var synced = 0
        var syncFailed = 0
        readableDatabase.rawQuery(
            "SELECT sync_status, COUNT(*) FROM $TABLE GROUP BY sync_status",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val sync = cursor.getString(0)
                val count = cursor.getInt(1)
                when (sync) {
                    SYNC_LOCAL_ONLY -> localOnly = count
                    SYNC_PENDING -> syncPending = count
                    SYNC_SYNCED -> synced = count
                    SYNC_FAILED -> syncFailed = count
                }
            }
        }

        var upiCount = 0
        var smsCount = 0
        readableDatabase.rawQuery(
            "SELECT CASE WHEN LOWER(source_app) = ? THEN 'SMS' ELSE 'UPI' END, COUNT(*) FROM $TABLE WHERE capture_status IN (?, ?) GROUP BY 1",
            arrayOf(TransactionParser.SOURCE_SMS.lowercase(), CAPTURE_CAPTURED, CAPTURE_ENRICHED),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val bucket = cursor.getString(0)
                val count = cursor.getInt(1)
                if (bucket == "SMS") smsCount = count else upiCount = count
            }
        }

        var todayAmountMinor = 0L
        var todayCount = 0
        readableDatabase.rawQuery(
            "SELECT COUNT(*), COALESCE(SUM(amount_minor), 0) FROM $TABLE WHERE transaction_timestamp >= ? AND capture_status IN (?, ?)",
            arrayOf(startOfTodayMillis.toString(), CAPTURE_CAPTURED, CAPTURE_ENRICHED),
        ).use { cursor ->
            if (cursor.moveToFirst()) {
                todayCount = cursor.getInt(0)
                todayAmountMinor = cursor.getLong(1)
            }
        }

        return TransactionStats(
            total = total,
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

    fun pruneOldTransactions(
        retentionDays: Int = 30,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int {
        if (retentionDays <= 0) return 0
        val cutoff = nowMillis - retentionDays.toLong() * 24L * 60L * 60L * 1000L
        return writableDatabase.delete(
            TABLE,
            "(sync_status = ? OR sync_status = ?) AND capture_status != ? AND transaction_timestamp < ?",
            arrayOf(SYNC_SYNCED, SYNC_LOCAL_ONLY, CAPTURE_UNMATCHED, cutoff.toString()),
        )
    }

    fun updateDeviceNameForDeviceId(deviceId: String, newName: String) {
        val values = ContentValues().apply {
            put("device_name", newName)
            put("updated_at", System.currentTimeMillis())
        }
        writableDatabase.update(TABLE, values, "device_id = ?", arrayOf(deviceId))
    }

    fun deleteById(id: String): Int {
        return writableDatabase.delete(TABLE, "id = ?", arrayOf(id))
    }

    fun clearAll() {
        writableDatabase.transaction {
            delete(TABLE, null, null)
        }
    }

    // Merchant profile persistence (local storage)
    fun getMerchantProfile(profileId: String = "default"): MerchantProfileRecord? {
        readableDatabase.query(
            MERCHANT_PROFILE_TABLE,
            arrayOf("id", "upi_id", "payee_name", "default_note", "base_upi_uri", "created_at", "updated_at"),
            "id = ?",
            arrayOf(profileId),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            if (!cursor.moveToFirst()) return null
            return MerchantProfileRecord(
                id = cursor.getString(0),
                upiId = cursor.getString(1),
                payeeName = cursor.getString(2),
                defaultNote = cursor.getString(3),
                baseUpiUri = cursor.getString(4),
                createdAt = cursor.getLong(5),
                updatedAt = cursor.getLong(6),
            )
        }
    }

    fun upsertMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        baseUpiUri: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
        profileId: String = "default",
    ): MerchantProfileRecord {
        return writableDatabase.transaction {
            val existing = getMerchantProfile(profileId)
            val createdAt = existing?.createdAt ?: nowMillis
            val cleanNote = defaultNote?.trim()?.takeIf { it.isNotEmpty() }
            val cleanBaseUri = baseUpiUri?.trim()?.takeIf { it.isNotEmpty() }
            val values = ContentValues().apply {
                put("id", profileId)
                put("upi_id", upiId.trim())
                put("payee_name", payeeName.trim())
                if (cleanNote != null) put("default_note", cleanNote) else putNull("default_note")
                if (cleanBaseUri != null) put("base_upi_uri", cleanBaseUri) else putNull("base_upi_uri")
                put("created_at", createdAt)
                put("updated_at", nowMillis)
            }
            insertWithOnConflict(MERCHANT_PROFILE_TABLE, null, values, SQLiteDatabase.CONFLICT_REPLACE)
            MerchantProfileRecord(
                id = profileId,
                upiId = upiId.trim(),
                payeeName = payeeName.trim(),
                defaultNote = cleanNote,
                baseUpiUri = cleanBaseUri,
                createdAt = createdAt,
                updatedAt = nowMillis,
            )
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
