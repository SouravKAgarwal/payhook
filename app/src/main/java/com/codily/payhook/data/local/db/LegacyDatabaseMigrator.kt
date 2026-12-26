package com.codily.payhook.data.local.db

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.util.Log
import androidx.core.database.sqlite.transaction
import com.codily.payhook.domain.model.OutboxSyncStatus
import com.codily.payhook.domain.model.TransactionStatus
import org.json.JSONObject
import java.io.File
import java.math.BigDecimal
import java.math.RoundingMode
import java.security.MessageDigest
import java.util.Locale

/**
 * Safely and idempotently migrates legacy `paytm_webhook_queue.db` (v5–v7) and upgrades
 * `payhook.db` (v8–v10) to v11 using normalized transaction IDs, Firebase keys, and `sync_outbox`.
 */
object LegacyDatabaseMigrator {

    private const val TAG = "LegacyDatabaseMigrator"
    private const val TABLE_V8_TEMP = "transactions_v8_migrating"
    private const val TABLE_OUTBOX_MIGRATING = "sync_outbox_v11_migrating"
    private const val LEGACY_DELIVERIES_TABLE = "webhook_deliveries"
    private val UNSAFE_KEY_CHARS_REGEX = Regex("""[.#$\[\]/]""")
    private val NORMALIZED_ID_REGEX = Regex("""^tx_[0-9a-fA-F]{16}$""")

    fun migrateIfNeeded(
        context: Context,
        targetDbName: String = PayHookDatabaseHelper.DB_NAME,
        legacyDbName: String = PayHookDatabaseHelper.LEGACY_DB_NAME,
        currentDeviceId: String? = null,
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
                        migrateSchemaToCurrent(this, currentVersion, currentDeviceId)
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

    internal fun migrateSchemaToCurrent(
        db: SQLiteDatabase,
        oldVersion: Int,
        currentDeviceId: String? = null,
    ) {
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
            PayHookDatabaseHelper.ensureTransactionsColumns(db)
            PayHookDatabaseHelper.createTransactionsIndexes(db)
            rebuildOutboxWithoutLiveAlertIfNeeded(db)
            PayHookDatabaseHelper.createSyncOutboxTableAndIndexes(db)
            PayHookDatabaseHelper.createMerchantProfileTable(db)
            PayHookDatabaseHelper.ensureMerchantProfileColumns(db)
            normalizeExistingTransactionsAndOutbox(db, currentDeviceId)
            backfillPendingOutboxRows(db)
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

        val seenIds = HashSet<String>()
        db.rawQuery(
            "SELECT $selectCols FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}",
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
                val rowDeviceId = cursor.getString(8)?.trim()?.takeIf { it.isNotEmpty() }

                val (notifTitle, notifText) = extractNotificationMetadata(payloadJson)
                val legacyKey = rowDeviceId?.let {
                    "tx_${createdAt}_${sanitizeKeySegment(it)}_$oldId"
                }
                val normalized = normalizeRowIdentity(
                    oldId = oldId.toString(),
                    txTimestamp = createdAt,
                    rowDeviceId = rowDeviceId,
                    existingFirebaseKey = legacyKey,
                    currentDeviceId = currentDeviceId,
                    seenIds = seenIds,
                )

                val values = ContentValues().apply {
                    put("id", normalized.id)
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
                    if (normalized.deviceId != null) put("device_id", normalized.deviceId) else putNull("device_id")
                    if (normalized.firebaseKey != null) {
                        put("firebase_key", normalized.firebaseKey)
                    } else {
                        putNull("firebase_key")
                    }
                    put("created_at", createdAt)
                    put("updated_at", createdAt)
                    putNull("source_event_key")
                    putNull("notification_key")
                    putNull("notification_when")
                    put("payload_version", 1)
                }
                db.insertOrThrow(TABLE_V8_TEMP, null, values)
            }
        }

        db.execSQL("DROP TABLE ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}")
        db.execSQL("ALTER TABLE $TABLE_V8_TEMP RENAME TO ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}")
        PayHookDatabaseHelper.createTransactionsIndexes(db)
        PayHookDatabaseHelper.createSyncOutboxTableAndIndexes(db)
        PayHookDatabaseHelper.createMerchantProfileTable(db)
        PayHookDatabaseHelper.ensureMerchantProfileColumns(db)
    }

    private fun backfillPendingOutboxRows(db: SQLiteDatabase) {
        val now = System.currentTimeMillis()
        db.rawQuery(
            """
            SELECT id, transaction_timestamp, device_id, firebase_key, payload_version, created_at
            FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}
            WHERE sync_status IN (?, ?)
              AND capture_status NOT IN (?, ?)
              AND amount_minor > 0
            """.trimIndent(),
            arrayOf(
                TransactionStatus.SYNC_PENDING,
                TransactionStatus.SYNC_FAILED,
                TransactionStatus.CAPTURE_UNMATCHED,
                TransactionStatus.CAPTURE_IGNORED,
            ),
        ).use { cursor ->
            val values = ContentValues()
            while (cursor.moveToNext()) {
                val txId = cursor.getString(0) ?: continue
                val txTs = cursor.getLong(1)
                val deviceId = cursor.getString(2)
                val existingKey = cursor.getString(3)?.takeIf { it.isNotBlank() }
                val payloadVersion = cursor.getInt(4).coerceAtLeast(1)
                val createdAt = cursor.getLong(5)
                val safeDev = deviceId?.trim()?.takeIf { it.isNotEmpty() }
                    ?.replace(UNSAFE_KEY_CHARS_REGEX, "_")?.take(32) ?: "local"
                val fbKey = existingKey ?: "tx_${txTs}_${safeDev}_$txId"

                values.clear()
                values.put("event_id", "evt_$txId")
                values.put("transaction_id", txId)
                values.put("firebase_key", fbKey)
                values.put("sync_status", OutboxSyncStatus.PENDING)
                values.put("payload_version", payloadVersion)
                values.put("synced_version", 0)
                values.put("retry_count", 0)
                values.put("next_attempt_at", 0L)
                values.putNull("lease_owner")
                values.put("lease_expires_at", 0L)
                values.putNull("last_error_category")
                values.put("created_at", createdAt)
                values.put("updated_at", now)
                db.insertWithOnConflict(
                    PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
                    null,
                    values,
                    SQLiteDatabase.CONFLICT_IGNORE,
                )
            }
        }
    }

    private data class NormalizedRowIdentity(
        val id: String,
        val deviceId: String?,
        val firebaseKey: String?,
    )

    private fun normalizeRowIdentity(
        oldId: String,
        txTimestamp: Long,
        rowDeviceId: String?,
        existingFirebaseKey: String?,
        currentDeviceId: String?,
        seenIds: MutableSet<String>,
    ): NormalizedRowIdentity {
        val cleanCurrentDev = currentDeviceId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanRowDev = rowDeviceId?.trim()?.takeIf { it.isNotEmpty() }
        val cleanExistingKey = existingFirebaseKey?.trim()?.takeIf { it.isNotEmpty() }

        val resolvedDeviceId = cleanCurrentDev ?: cleanRowDev
        val oldKeyForHash = cleanExistingKey ?: run {
            val hashDev = cleanRowDev ?: cleanCurrentDev
            if (hashDev != null) {
                "tx_${txTimestamp}_${sanitizeKeySegment(hashDev)}_$oldId"
            } else {
                "tx_${txTimestamp}_local_$oldId"
            }
        }

        val baseId = if (NORMALIZED_ID_REGEX.matches(oldId)) {
            oldId
        } else {
            "tx_${sha256Hex16(oldKeyForHash)}"
        }
        var candidateId = baseId
        var suffix = 1
        while (!seenIds.add(candidateId)) {
            candidateId = "tx_${sha256Hex16("${oldKeyForHash}_$suffix")}"
            suffix++
        }

        val newFirebaseKey = when {
            resolvedDeviceId != null -> "tx_${txTimestamp}_${sanitizeKeySegment(resolvedDeviceId)}_$candidateId"
            cleanExistingKey != null -> "tx_${txTimestamp}_local_$candidateId"
            else -> null
        }

        return NormalizedRowIdentity(
            id = candidateId,
            deviceId = resolvedDeviceId,
            firebaseKey = newFirebaseKey,
        )
    }

    private fun rebuildOutboxWithoutLiveAlertIfNeeded(db: SQLiteDatabase) {
        if (!hasOutboxTable(db)) return
        val cols = PayHookDatabaseHelper.readColumnNames(db, PayHookDatabaseHelper.TABLE_SYNC_OUTBOX)
        if ("include_live_alert" !in cols) return

        db.execSQL("DROP TABLE IF EXISTS $TABLE_OUTBOX_MIGRATING")
        db.execSQL("DROP INDEX IF EXISTS idx_sync_outbox_ready")
        db.execSQL("DROP INDEX IF EXISTS idx_sync_outbox_lease")
        db.execSQL("ALTER TABLE ${PayHookDatabaseHelper.TABLE_SYNC_OUTBOX} RENAME TO $TABLE_OUTBOX_MIGRATING")
        PayHookDatabaseHelper.createSyncOutboxTableAndIndexes(db)
        db.execSQL(
            """
            INSERT INTO ${PayHookDatabaseHelper.TABLE_SYNC_OUTBOX} (
                event_id, transaction_id, firebase_key, sync_status,
                payload_version, synced_version, retry_count, next_attempt_at,
                lease_owner, lease_expires_at, last_error_category, created_at, updated_at
            )
            SELECT
                event_id, transaction_id, firebase_key, sync_status,
                payload_version, synced_version, retry_count, next_attempt_at,
                lease_owner, lease_expires_at, last_error_category, created_at, updated_at
            FROM $TABLE_OUTBOX_MIGRATING
            """.trimIndent(),
        )
        db.execSQL("DROP TABLE IF EXISTS $TABLE_OUTBOX_MIGRATING")
    }

    private fun normalizeExistingTransactionsAndOutbox(
        db: SQLiteDatabase,
        currentDeviceId: String?,
    ) {
        data class PendingMigrationRow(
            val oldId: String,
            val txTimestamp: Long,
            val oldDeviceId: String?,
            val oldFirebaseKey: String?,
            val oldSyncStatus: String?,
        )

        val rows = mutableListOf<PendingMigrationRow>()
        val existingNormalizedIds = HashSet<String>()
        db.rawQuery(
            """
            SELECT id, transaction_timestamp, device_id, firebase_key, sync_status
            FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}
            ORDER BY created_at ASC, rowid ASC
            """.trimIndent(),
            null,
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val id = cursor.getString(0) ?: continue
                rows.add(
                    PendingMigrationRow(
                        oldId = id,
                        txTimestamp = cursor.getLong(1),
                        oldDeviceId = cursor.getString(2),
                        oldFirebaseKey = cursor.getString(3),
                        oldSyncStatus = cursor.getString(4),
                    ),
                )
            }
        }
        if (rows.isEmpty()) return

        // Reserve already-normalized IDs first so legacy rows never collide if any coexist.
        for (row in rows) {
            if (NORMALIZED_ID_REGEX.matches(row.oldId)) {
                existingNormalizedIds.add(row.oldId)
            }
        }

        val now = System.currentTimeMillis()
        val seenIds = HashSet<String>()
        val txValues = ContentValues()
        val outboxValues = ContentValues()
        val hasOutbox = hasOutboxTable(db)

        for (row in rows) {
            val normalized = if (NORMALIZED_ID_REGEX.matches(row.oldId) && seenIds.add(row.oldId)) {
                val cleanCurrentDev = currentDeviceId?.trim()?.takeIf { it.isNotEmpty() }
                val cleanRowDev = row.oldDeviceId?.trim()?.takeIf { it.isNotEmpty() }
                val cleanExistingKey = row.oldFirebaseKey?.trim()?.takeIf { it.isNotEmpty() }
                val resolvedDev = cleanCurrentDev ?: cleanRowDev
                val newKey = when {
                    resolvedDev != null ->
                        "tx_${row.txTimestamp}_${sanitizeKeySegment(resolvedDev)}_${row.oldId}"
                    cleanExistingKey != null -> "tx_${row.txTimestamp}_local_${row.oldId}"
                    else -> null
                }
                NormalizedRowIdentity(
                    id = row.oldId,
                    deviceId = resolvedDev,
                    firebaseKey = newKey,
                )
            } else {
                // Temporarily exclude unrelated pre-reserved normalized IDs via combined set.
                val reservedAndSeen = HashSet<String>(existingNormalizedIds.size + seenIds.size).apply {
                    addAll(existingNormalizedIds)
                    addAll(seenIds)
                }
                val computed = normalizeRowIdentity(
                    oldId = row.oldId,
                    txTimestamp = row.txTimestamp,
                    rowDeviceId = row.oldDeviceId,
                    existingFirebaseKey = row.oldFirebaseKey,
                    currentDeviceId = currentDeviceId,
                    seenIds = reservedAndSeen,
                )
                seenIds.add(computed.id)
                computed
            }

            val targetSyncStatus = if (row.oldSyncStatus == "SENT") {
                TransactionStatus.SYNC_SYNCED
            } else {
                row.oldSyncStatus
            }

            val needsTxUpdate = (normalized.id != row.oldId) ||
                (normalized.deviceId != row.oldDeviceId) ||
                (normalized.firebaseKey != row.oldFirebaseKey) ||
                (targetSyncStatus != row.oldSyncStatus)

            if (needsTxUpdate) {
                txValues.clear()
                txValues.put("id", normalized.id)
                if (normalized.deviceId != null) {
                    txValues.put("device_id", normalized.deviceId)
                } else {
                    txValues.putNull("device_id")
                }
                if (normalized.firebaseKey != null) {
                    txValues.put("firebase_key", normalized.firebaseKey)
                } else {
                    txValues.putNull("firebase_key")
                }
                if (targetSyncStatus != null) {
                    txValues.put("sync_status", targetSyncStatus)
                }
                txValues.put("updated_at", now)
                db.update(
                    PayHookDatabaseHelper.TABLE_TRANSACTIONS,
                    txValues,
                    "id = ?",
                    arrayOf(row.oldId),
                )
            }

            if (hasOutbox &&
                ((normalized.id != row.oldId) ||
                    (normalized.firebaseKey != row.oldFirebaseKey) ||
                    (normalized.deviceId != row.oldDeviceId))
            ) {
                outboxValues.clear()
                outboxValues.put("event_id", "evt_${normalized.id}")
                outboxValues.put("transaction_id", normalized.id)
                val outboxKey = normalized.firebaseKey ?: run {
                    val safeDev = normalized.deviceId?.let(::sanitizeKeySegment) ?: "local"
                    "tx_${row.txTimestamp}_${safeDev}_${normalized.id}"
                }
                outboxValues.put("firebase_key", outboxKey)
                outboxValues.put("updated_at", now)
                db.update(
                    PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
                    outboxValues,
                    "transaction_id = ?",
                    arrayOf(row.oldId),
                )
            }
        }
    }

    private fun sanitizeKeySegment(raw: String): String {
        return raw.replace(UNSAFE_KEY_CHARS_REGEX, "_").take(32)
    }

    private fun sha256Hex16(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        val sb = StringBuilder(16)
        for (i in 0 until 8) {
            sb.append(String.format(Locale.US, "%02x", digest[i].toInt() and 0xFF))
        }
        return sb.toString()
    }

    private fun hasOutboxTable(db: SQLiteDatabase): Boolean {
        db.rawQuery(
            "SELECT 1 FROM sqlite_master WHERE type = 'table' AND name = ? LIMIT 1",
            arrayOf(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX),
        ).use { cursor ->
            return cursor.moveToFirst()
        }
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
