package com.codily.payhook.data.local.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.codily.payhook.data.local.prefs.SecurePreferencesStore
import com.codily.payhook.domain.model.OutboxSyncStatus
import com.codily.payhook.domain.model.TransactionStatus

/**
 * Owns SQLite schema creation, WAL configuration, and schema upgrades for `payhook.db`.
 */
class PayHookDatabaseHelper private constructor(
    context: Context,
    dbName: String,
    private val currentDeviceId: String? = null,
) : SQLiteOpenHelper(context, dbName, null, DB_VERSION) {

    constructor(context: Context) : this(
        context = context,
        dbName = DB_NAME,
        currentDeviceId = SecurePreferencesStore.readStartupDeviceId(context),
    )

    companion object {
        internal const val DB_NAME = "payhook.db"
        internal const val LEGACY_DB_NAME = "paytm_webhook_queue.db"
        internal const val DB_VERSION = 12

        internal const val TABLE_TRANSACTIONS = "transactions"
        internal const val TABLE_SYNC_OUTBOX = "sync_outbox"
        internal const val TABLE_MERCHANT_PROFILE = "merchant_profile"

        fun createForProduction(context: Context): PayHookDatabaseHelper {
            val appContext = context.applicationContext
            val deviceId = SecurePreferencesStore.readStartupDeviceId(appContext)
            LegacyDatabaseMigrator.migrateIfNeeded(appContext, DB_NAME, LEGACY_DB_NAME, deviceId)
            return PayHookDatabaseHelper(appContext, DB_NAME, deviceId)
        }

        internal fun forOwner(context: Context, ownerUid: String): PayHookDatabaseHelper {
            val key = java.security.MessageDigest.getInstance("SHA-256")
                .digest(ownerUid.toByteArray()).take(16).joinToString("") { "%02x".format(it) }
            return PayHookDatabaseHelper(context, "p-$key.db", SecurePreferencesStore.readStartupDeviceId(context))
        }

        internal fun createForTest(
            context: Context,
            dbName: String,
            currentDeviceId: String? = null,
        ): PayHookDatabaseHelper {
            return PayHookDatabaseHelper(context.applicationContext, dbName, currentDeviceId)
        }

        internal fun createWithLegacyMigrationForTest(
            context: Context,
            dbName: String,
            legacyDbName: String,
            currentDeviceId: String? = null,
        ): PayHookDatabaseHelper {
            val appContext = context.applicationContext
            LegacyDatabaseMigrator.migrateIfNeeded(appContext, dbName, legacyDbName, currentDeviceId)
            return PayHookDatabaseHelper(appContext, dbName, currentDeviceId)
        }

        internal fun createAllTablesAndIndexes(db: SQLiteDatabase) {
            createTransactionsTable(db, TABLE_TRANSACTIONS)
            ensureTransactionsColumns(db)
            createTransactionsIndexes(db)
            createSyncOutboxTableAndIndexes(db)
            createMerchantProfileTable(db)
            ensureMerchantProfileColumns(db)
        }

        internal fun createTransactionsTable(db: SQLiteDatabase, tableName: String) {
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
                    capture_status TEXT NOT NULL DEFAULT '${TransactionStatus.CAPTURE_CAPTURED}',
                    sync_status TEXT NOT NULL DEFAULT '${TransactionStatus.SYNC_LOCAL_ONLY}',
                    device_name TEXT,
                    device_id TEXT,
                    firebase_key TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL,
                    source_event_key TEXT,
                    notification_key TEXT,
                    notification_when INTEGER,
                    captured_by_uid TEXT,
                    captured_by_email TEXT,
                    payload_version INTEGER NOT NULL DEFAULT 1
                )
                """.trimIndent(),
            )
        }

        internal fun ensureTransactionsColumns(db: SQLiteDatabase) {
            val cols = readColumnNames(db, TABLE_TRANSACTIONS)
            if ("source_event_key" !in cols) {
                db.execSQL("ALTER TABLE $TABLE_TRANSACTIONS ADD COLUMN source_event_key TEXT")
            }
            if ("notification_key" !in cols) {
                db.execSQL("ALTER TABLE $TABLE_TRANSACTIONS ADD COLUMN notification_key TEXT")
            }
            if ("notification_when" !in cols) {
                db.execSQL("ALTER TABLE $TABLE_TRANSACTIONS ADD COLUMN notification_when INTEGER")
            }
            if ("captured_by_uid" !in cols) {
                db.execSQL("ALTER TABLE $TABLE_TRANSACTIONS ADD COLUMN captured_by_uid TEXT")
            }
            if ("captured_by_email" !in cols) {
                db.execSQL("ALTER TABLE $TABLE_TRANSACTIONS ADD COLUMN captured_by_email TEXT")
            }
            if ("payload_version" !in cols) {
                db.execSQL("ALTER TABLE $TABLE_TRANSACTIONS ADD COLUMN payload_version INTEGER NOT NULL DEFAULT 1")
            }
        }

        internal fun createTransactionsIndexes(db: SQLiteDatabase) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_utr ON $TABLE_TRANSACTIONS(utr COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_upi_ref ON $TABLE_TRANSACTIONS(upi_reference COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_timestamp ON $TABLE_TRANSACTIONS(transaction_timestamp DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_capture_status ON $TABLE_TRANSACTIONS(capture_status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_sync_status ON $TABLE_TRANSACTIONS(sync_status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_device_id ON $TABLE_TRANSACTIONS(device_id)")
            db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS idx_transactions_source_event_key ON $TABLE_TRANSACTIONS(source_event_key)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_notif_slot ON $TABLE_TRANSACTIONS(notification_key, notification_when)")
        }

        internal fun createSyncOutboxTableAndIndexes(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_SYNC_OUTBOX (
                    event_id TEXT PRIMARY KEY,
                    transaction_id TEXT NOT NULL UNIQUE,
                    firebase_key TEXT NOT NULL,
                    sync_status TEXT NOT NULL DEFAULT '${OutboxSyncStatus.PENDING}',
                    payload_version INTEGER NOT NULL DEFAULT 1,
                    synced_version INTEGER NOT NULL DEFAULT 0,
                    retry_count INTEGER NOT NULL DEFAULT 0,
                    next_attempt_at INTEGER NOT NULL DEFAULT 0,
                    lease_owner TEXT,
                    lease_expires_at INTEGER NOT NULL DEFAULT 0,
                    last_error_category TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_sync_outbox_ready ON $TABLE_SYNC_OUTBOX(sync_status, next_attempt_at, created_at)",
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_sync_outbox_lease ON $TABLE_SYNC_OUTBOX(sync_status, lease_expires_at)",
            )
        }

        internal fun createMerchantProfileTable(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_MERCHANT_PROFILE (
                    id TEXT PRIMARY KEY,
                    upi_id TEXT NOT NULL,
                    payee_name TEXT NOT NULL,
                    default_note TEXT,
                    base_upi_uri TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }

        internal fun ensureMerchantProfileColumns(db: SQLiteDatabase) {
            val cols = readColumnNames(db, TABLE_MERCHANT_PROFILE)
            if ("base_upi_uri" !in cols) {
                db.execSQL("ALTER TABLE $TABLE_MERCHANT_PROFILE ADD COLUMN base_upi_uri TEXT")
            }
        }

        internal fun readColumnNames(db: SQLiteDatabase, tableName: String): Set<String> {
            val cols = mutableSetOf<String>()
            db.rawQuery("PRAGMA table_info($tableName)", null).use { cursor ->
                val idx = cursor.getColumnIndex("name")
                while (cursor.moveToNext()) {
                    if (idx >= 0) {
                        cols.add(cursor.getString(idx).lowercase())
                    }
                }
            }
            return cols
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
        db.enableWriteAheadLogging()
    }

    override fun onCreate(db: SQLiteDatabase) {
        createAllTablesAndIndexes(db)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion == 11) {
            ensureTransactionsColumns(db)
        } else if (oldVersion < DB_VERSION) {
            LegacyDatabaseMigrator.migrateSchemaToCurrent(db, oldVersion, currentDeviceId)
        }
    }
}
