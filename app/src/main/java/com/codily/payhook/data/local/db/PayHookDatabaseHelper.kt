package com.codily.payhook.data.local.db

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.codily.payhook.domain.model.TransactionStatus

/**
 * Owns SQLite schema creation, WAL configuration, and schema upgrades for `payhook.db`.
 */
class PayHookDatabaseHelper private constructor(
    context: Context,
    dbName: String,
) : SQLiteOpenHelper(context, dbName, null, DB_VERSION) {

    constructor(context: Context) : this(context, DB_NAME)

    companion object {
        internal const val DB_NAME = "payhook.db"
        internal const val LEGACY_DB_NAME = "paytm_webhook_queue.db"
        internal const val DB_VERSION = 9

        internal const val TABLE_TRANSACTIONS = "transactions"
        internal const val TABLE_MERCHANT_PROFILE = "merchant_profile"

        fun createForProduction(context: Context): PayHookDatabaseHelper {
            val appContext = context.applicationContext
            LegacyDatabaseMigrator.migrateIfNeeded(appContext, DB_NAME, LEGACY_DB_NAME)
            return PayHookDatabaseHelper(appContext, DB_NAME)
        }

        internal fun createForTest(context: Context, dbName: String): PayHookDatabaseHelper {
            return PayHookDatabaseHelper(context.applicationContext, dbName)
        }

        internal fun createWithLegacyMigrationForTest(
            context: Context,
            dbName: String,
            legacyDbName: String,
        ): PayHookDatabaseHelper {
            val appContext = context.applicationContext
            LegacyDatabaseMigrator.migrateIfNeeded(appContext, dbName, legacyDbName)
            return PayHookDatabaseHelper(appContext, dbName)
        }

        internal fun createAllTablesAndIndexes(db: SQLiteDatabase) {
            createTransactionsTable(db, TABLE_TRANSACTIONS)
            createTransactionsIndexes(db)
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
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
        }

        internal fun createTransactionsIndexes(db: SQLiteDatabase) {
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_utr ON $TABLE_TRANSACTIONS(utr COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_upi_ref ON $TABLE_TRANSACTIONS(upi_reference COLLATE NOCASE)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_timestamp ON $TABLE_TRANSACTIONS(transaction_timestamp DESC, id DESC)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_capture_status ON $TABLE_TRANSACTIONS(capture_status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_sync_status ON $TABLE_TRANSACTIONS(sync_status)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_transactions_device_id ON $TABLE_TRANSACTIONS(device_id)")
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
        if (oldVersion < DB_VERSION) {
            LegacyDatabaseMigrator.migrateSchemaToCurrent(db, oldVersion)
        }
    }
}
