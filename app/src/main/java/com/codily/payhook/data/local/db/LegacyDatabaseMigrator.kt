package com.codily.payhook.data.local.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.core.database.sqlite.transaction
import com.codily.payhook.domain.model.TransactionStatus
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode

/**
 * Safely and idempotently migrates legacy `paytm_webhook_queue.db` (v5–v7) to `payhook.db` (v9)
 * using an atomic `.migrating` staging copy before swap so interrupted migrations recover cleanly.
 */
object LegacyDatabaseMigrator {

    private const val TAG = "LegacyDatabaseMigrator"
    private const val TABLE_V8_TEMP = "transactions_v8_migrating"
    private const val LEGACY_DELIVERIES_TABLE = "webhook_deliveries"
    private val UNSAFE_KEY_CHARS_REGEX = Regex("""[.#$\[\]/]""")

    fun migrateIfNeeded(
        context: Context,
        targetDbName: String = PayHookDatabaseHelper.DB_NAME,
        legacyDbName: String = PayHookDatabaseHelper.LEGACY_DB_NAME,
    ) {
        val legacyFile = context.getDatabasePath(legacyDbName)
        val targetFile = context.getDatabasePath(targetDbName)
        val migratingFile = context.getDatabasePath("$targetDbName.migrating")

        if (!legacyFile.exists()) {
            migratingFile.delete()
            return
        }

        if (targetFile.exists() && isDatabaseReady(targetFile)) {
            deleteDatabaseFiles(legacyFile)
            migratingFile.delete()
            return
        }

        try {
            targetFile.parentFile?.mkdirs()
            checkpointLegacyWal(legacyFile)
            migratingFile.delete()
            legacyFile.copyTo(migratingFile, overwrite = true)

            SQLiteDatabase.openDatabase(migratingFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                val currentVersion = db.version
                if (currentVersion < PayHookDatabaseHelper.DB_VERSION) {
                    db.transaction {
                        migrateSchemaToCurrent(this, currentVersion)
                        version = PayHookDatabaseHelper.DB_VERSION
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
            if (isDatabaseReady(targetFile)) {
                deleteDatabaseFiles(legacyFile)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Legacy database migration failed; preserving legacy db for retry", e)
            migratingFile.delete()
        }
    }

    internal fun migrateSchemaToCurrent(db: SQLiteDatabase, oldVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $LEGACY_DELIVERIES_TABLE")
        db.execSQL("DROP INDEX IF EXISTS idx_deliveries_tx_id")
        db.execSQL("DROP INDEX IF EXISTS idx_deliveries_status_retry")
        db.execSQL("DROP INDEX IF EXISTS idx_transactions_utr")
        db.execSQL("DROP INDEX IF EXISTS idx_transactions_utr_nocase")
        db.execSQL("DROP INDEX IF EXISTS idx_transactions_status")
        db.execSQL("DROP INDEX IF EXISTS idx_transactions_status_created")
        db.execSQL("DROP INDEX IF EXISTS idx_transactions_created_at")

        if (!hasTransactionsTable(db)) {
            if (oldVersion < 2) {
                db.execSQL("DROP TABLE IF EXISTS pending_transactions")
            }
            PayHookDatabaseHelper.createAllTablesAndIndexes(db)
            return
        }

        val existingCols = PayHookDatabaseHelper.readColumnNames(db, PayHookDatabaseHelper.TABLE_TRANSACTIONS)
        if (("amount_minor" in existingCols) &&
            ("capture_status" in existingCols) &&
            ("sync_status" in existingCols)
        ) {
            PayHookDatabaseHelper.createMerchantProfileTable(db)
            PayHookDatabaseHelper.ensureMerchantProfileColumns(db)
            PayHookDatabaseHelper.createTransactionsIndexes(db)
            return
        }

        db.execSQL("DROP TABLE IF EXISTS $TABLE_V8_TEMP")
        PayHookDatabaseHelper.createTransactionsTable(db, TABLE_V8_TEMP)

        val hasDeviceName = "device_name" in existingCols
        val hasDeviceId = "device_id" in existingCols
        val hasPayloadJson = "payload_json" in existingCols
        val utrSelectCol = when {
            "upi_ref_number" in existingCols -> "upi_ref_number"
            "utr" in existingCols -> "utr AS upi_ref_number"
            else -> "NULL AS upi_ref_number"
        }

        val selectCols = buildList {
            add("id")
            add("source_app")
            add("amount")
            add("sender_name")
            add(utrSelectCol)
            add("created_at")
            if (hasPayloadJson) add("payload_json") else add("NULL AS payload_json")
            if (hasDeviceName) add("device_name") else add("NULL AS device_name")
            if (hasDeviceId) add("device_id") else add("NULL AS device_id")
        }.joinToString(", ")

        db.rawQuery(
            "SELECT $selectCols FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS} ORDER BY id ASC",
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val oldId = cursor.getLong(0)
                val sourceApp = cursor.getString(1)?.takeIf { it.isNotBlank() } ?: "PayHook"
                val amountDouble = if (cursor.isNull(2)) null else cursor.getDouble(2)
                val amountMinor = amountDouble
                    ?.takeIf { it > 0.0 }
                    ?.let {
                        BigDecimal.valueOf(it)
                            .movePointRight(2)
                            .setScale(0, RoundingMode.HALF_UP)
                            .toLong()
                    }
                    ?: 0L
                val senderName = cursor.getString(3)?.trim()?.takeIf { it.isNotEmpty() }
                val utr = cursor.getString(4)?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
                val createdAt = cursor.getLong(5)
                val payloadJson = cursor.getString(6)
                val deviceName = cursor.getString(7)?.trim()?.takeIf { it.isNotEmpty() }
                val deviceId = cursor.getString(8)?.trim()?.takeIf { it.isNotEmpty() }

                val (notifTitle, notifText) = extractNotificationMetadata(payloadJson)
                val firebaseKey = if (!deviceId.isNullOrBlank()) {
                    val safeDev = deviceId.replace(UNSAFE_KEY_CHARS_REGEX, "_").take(32)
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
                    put("capture_status", TransactionStatus.CAPTURE_CAPTURED)
                    put("sync_status", TransactionStatus.SYNC_LOCAL_ONLY)
                    if (deviceName != null) put("device_name", deviceName) else putNull("device_name")
                    if (deviceId != null) put("device_id", deviceId) else putNull("device_id")
                    if (firebaseKey != null) put("firebase_key", firebaseKey) else putNull("firebase_key")
                    put("created_at", createdAt)
                    put("updated_at", createdAt)
                }
                db.insertOrThrow(TABLE_V8_TEMP, null, values)
            }
        }

        db.execSQL("DROP TABLE ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}")
        db.execSQL("ALTER TABLE $TABLE_V8_TEMP RENAME TO ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}")
        PayHookDatabaseHelper.createTransactionsIndexes(db)
        PayHookDatabaseHelper.createMerchantProfileTable(db)
        PayHookDatabaseHelper.ensureMerchantProfileColumns(db)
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

    private fun checkpointLegacyWal(legacyFile: File) {
        try {
            SQLiteDatabase.openDatabase(legacyFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE).use { db ->
                db.rawQuery("PRAGMA wal_checkpoint(TRUNCATE)", null).use { it.moveToFirst() }
            }
        } catch (_: Exception) {
            // Legacy DB may not use WAL; safe to proceed with file copy.
        }
    }

    private fun isDatabaseReady(dbFile: File): Boolean {
        return try {
            SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READONLY).use { db ->
                (db.version >= PayHookDatabaseHelper.DB_VERSION) && hasTransactionsTable(db)
            }
        } catch (_: Exception) {
            false
        }
    }

    private fun hasTransactionsTable(db: SQLiteDatabase): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1",
            arrayOf(PayHookDatabaseHelper.TABLE_TRANSACTIONS),
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    private fun deleteDatabaseFiles(dbFile: File) {
        dbFile.delete()
        File("${dbFile.absolutePath}-wal").delete()
        File("${dbFile.absolutePath}-shm").delete()
        File("${dbFile.absolutePath}-journal").delete()
    }
}
