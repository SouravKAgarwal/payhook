package com.codily.payhook

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase3DatabaseMigrationAndDedupTest {

    private lateinit var context: Context
    private val legacyDbName = "test_legacy_paytm_webhook_queue.db"
    private val targetDbName = "test_payhook.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        cleanupDbFiles()
    }

    @After
    fun tearDown() {
        cleanupDbFiles()
    }

    private fun cleanupDbFiles() {
        listOf(
            legacyDbName,
            "$legacyDbName-wal",
            "$legacyDbName-shm",
            targetDbName,
            "$targetDbName-wal",
            "$targetDbName-shm",
            "$targetDbName.migrating",
        ).forEach { name ->
            context.getDatabasePath(name).delete()
        }
    }

    private fun seedLegacyV5Database(dbFile: File) {
        dbFile.parentFile?.mkdirs()
        val db = SQLiteDatabase.openOrCreateDatabase(dbFile, null)
        db.version = 5
        db.execSQL(
            """
            CREATE TABLE transactions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                source_app TEXT NOT NULL,
                amount REAL,
                sender_name TEXT,
                upi_ref_number TEXT,
                status TEXT NOT NULL DEFAULT 'PENDING',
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
        db.execSQL(
            """
            INSERT INTO transactions (
                id, source_app, amount, sender_name, upi_ref_number, status, created_at,
                payload_json, retry_count, last_error, matched_order, device_name, device_id
            ) VALUES
            (
                1,
                'Paytm for Business',
                1850.0,
                'Ananya Sen',
                '412345678901',
                'SENT',
                1765700000000,
                '{"source_app":"Paytm for Business","amount":1850,"currency":"INR","sender_name":"Ananya Sen","upi_ref_number":"412345678901","transaction_date":"2025-12-14T08:13:20Z","notification_title":"Payment Received","raw_message":"Received Rs. 1850.00 from Ananya Sen via UPI | UPI Ref No: 412345678901","device_name":"Counter Phone 1","device_id":"DEV-COUNTER01"}',
                0,
                NULL,
                'ORD-1042',
                'Counter Phone 1',
                'DEV-COUNTER01'
            ),
            (
                2,
                'SMS',
                900.0,
                'SUBASH DAS',
                '629717080596',
                'PENDING',
                1765700600000,
                '{"source_app":"SMS","amount":900,"currency":"INR","sender_name":"SUBASH DAS","upi_ref_number":"629717080596","transaction_date":"2025-12-14T08:23:20Z","notification_title":"Payment Credited (SMS)","raw_message":"Your A/c *9070 is credited with Rs.900.00 on 14-12-25 by SUBASH DAS. RRN 629717080596.","device_name":"Counter Phone 1","device_id":"DEV-COUNTER01"}',
                2,
                'HTTP 503',
                NULL,
                'Counter Phone 1',
                'DEV-COUNTER01'
            ),
            (
                3,
                'Google Pay for Business',
                450.5,
                'Priya Nair',
                NULL,
                'FAILED',
                1765701200000,
                '{"source_app":"Google Pay for Business","amount":450.5,"currency":"INR","sender_name":"Priya Nair","upi_ref_number":null,"transaction_date":"2025-12-14T08:33:20Z","notification_title":"Payment received","raw_message":"Received ₹450.50 from Priya Nair","device_name":"Owner Pixel","device_id":"DEV-OWNER0001"}',
                1,
                'HTTP 401',
                NULL,
                'Owner Pixel',
                'DEV-OWNER0001'
            )
            """.trimIndent()
        )
        db.close()
    }

    private fun seedLegacyV7Database(dbFile: File) {
        seedLegacyV5Database(dbFile)
        val db = SQLiteDatabase.openDatabase(dbFile.absolutePath, null, SQLiteDatabase.OPEN_READWRITE)
        db.version = 7
        db.execSQL(
            """
            CREATE TABLE webhook_deliveries (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                transaction_id INTEGER NOT NULL,
                event_id TEXT NOT NULL,
                status TEXT NOT NULL DEFAULT 'PENDING',
                attempt_count INTEGER NOT NULL DEFAULT 0,
                next_retry_at INTEGER NOT NULL DEFAULT 0,
                last_http_status INTEGER,
                last_error TEXT,
                matched_order TEXT,
                created_at INTEGER NOT NULL,
                updated_at INTEGER NOT NULL,
                delivered_at INTEGER
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            INSERT INTO webhook_deliveries (transaction_id, event_id, status, attempt_count, created_at, updated_at)
            VALUES (1, 'phk_evt_1', 'SENT', 1, 1765700000000, 1765700001000)
            """.trimIndent()
        )
        db.close()
    }

    @Test
    fun `migrates legacy v7 database to payhook db preserving records and dropping webhook schema`() {
        val legacyFile = context.getDatabasePath(legacyDbName)
        seedLegacyV7Database(legacyFile)

        val migratedDb = TransactionQueueDb.createWithLegacyMigrationForTest(
            context = context,
            dbName = targetDbName,
            legacyDbName = legacyDbName,
        )

        val records = migratedDb.getAllTransactions(limit = 50)
        assertEquals(3, records.size)

        val tx1 = records.first { it.id == "1" }
        assertEquals(185000L, tx1.amountMinor)
        assertEquals("INR", tx1.currency)
        assertEquals("Ananya Sen", tx1.senderName)
        assertEquals("Paytm for Business", tx1.sourceApp)
        assertEquals("412345678901", tx1.utr)
        assertEquals("Payment Received", tx1.notificationTitle)
        assertEquals("Received Rs. 1850.00 from Ananya Sen via UPI | UPI Ref No: 412345678901", tx1.notificationText)
        assertEquals(1765700000000L, tx1.transactionTimestamp)
        assertEquals(TransactionQueueDb.CAPTURE_CAPTURED, tx1.captureStatus)
        assertEquals(TransactionQueueDb.SYNC_LOCAL_ONLY, tx1.syncStatus)
        assertEquals("Counter Phone 1", tx1.deviceName)
        assertEquals("DEV-COUNTER01", tx1.deviceId)
        assertEquals("tx_1765700000000_DEV-COUNTER01_1", tx1.firebaseKey)

        val tx3 = records.first { it.id == "3" }
        assertEquals(45050L, tx3.amountMinor)
        assertNull(tx3.utr)
        assertEquals(TransactionQueueDb.CAPTURE_CAPTURED, tx3.captureStatus)
        assertEquals(TransactionQueueDb.SYNC_LOCAL_ONLY, tx3.syncStatus)

        // Verify webhook_deliveries table and webhook columns are completely removed
        val raw = migratedDb.readableDatabase
        val tables = mutableSetOf<String>()
        raw.rawQuery("SELECT name FROM sqlite_master WHERE type = 'table'", null).use { c ->
            while (c.moveToNext()) tables.add(c.getString(0))
        }
        assertFalse(tables.contains("webhook_deliveries"))
        assertTrue(tables.contains("transactions"))
        assertTrue(tables.contains("merchant_profile"))

        val columns = mutableSetOf<String>()
        raw.rawQuery("PRAGMA table_info(transactions)", null).use { c ->
            val idx = c.getColumnIndex("name")
            while (c.moveToNext()) columns.add(c.getString(idx))
        }
        assertFalse(columns.contains("retry_count"))
        assertFalse(columns.contains("last_error"))
        assertFalse(columns.contains("matched_order"))
        assertFalse(columns.contains("payload_json"))
        assertTrue(columns.contains("amount_minor"))
        assertTrue(columns.contains("capture_status"))
        assertTrue(columns.contains("sync_status"))

        migratedDb.close()
    }

    @Test
    fun `interrupted migration temp file does not crash or lose legacy records on retry`() {
        val legacyFile = context.getDatabasePath(legacyDbName)
        seedLegacyV5Database(legacyFile)

        // Simulate crashed prior attempt leaving corrupt .migrating file
        val migratingFile = context.getDatabasePath("$targetDbName.migrating")
        migratingFile.writeText("corrupt-partial-bytes")

        val db = TransactionQueueDb.createWithLegacyMigrationForTest(
            context = context,
            dbName = targetDbName,
            legacyDbName = legacyDbName,
        )
        assertEquals(3, db.getAllTransactions().size)
        assertFalse(migratingFile.exists())
        db.close()
    }

    @Test
    fun `two payments from same sender and amount with different UTRs are NOT merged`() {
        val db = TransactionQueueDb.createWithLegacyMigrationForTest(
            context = context,
            dbName = targetDbName,
            legacyDbName = legacyDbName,
        )
        val now = 1_765_700_000_000L

        val txA = TransactionData(
            sourceApp = "Paytm for Business",
            amount = 500.0,
            senderName = "Rahul",
            upiRefNumber = "123456123456",
            transactionDateIso = "2025-12-14T08:13:20Z",
            title = "Payment Received",
            rawMessage = "Received Rs. 500 from Rahul UTR 123456123456",
            amountMinor = 50000L,
        )
        val txB = txA.copy(
            upiRefNumber = "789012789012",
            rawMessage = "Received Rs. 500 from Rahul UTR 789012789012",
        )

        val r1 = db.enqueueOrMerge(txA, nowMillis = now)
        val r2 = db.enqueueOrMerge(txB, nowMillis = now + 2_000L)

        assertTrue(r1 is TransactionQueueDb.EnqueueResult.Inserted)
        assertTrue(r2 is TransactionQueueDb.EnqueueResult.Inserted)
        val all = db.getAllTransactions()
        assertEquals(2, all.size)
        assertNotEquals(all[0].id, all[1].id)
        db.close()
    }

    @Test
    fun `late SMS enriches single UTR-less payment preserving id, timestamp, and unrelated sync state`() {
        val db = TransactionQueueDb.createWithLegacyMigrationForTest(
            context = context,
            dbName = targetDbName,
            legacyDbName = legacyDbName,
        )
        val t0 = 1_765_700_000_000L
        val paytmNoUtr = TransactionParser.parse(
            packageName = TransactionParser.PKG_PAYTM_BUSINESS,
            title = "Payment Received",
            text = "You have received Rs. 900.00",
            postTimeMillis = t0,
        )!!

        val inserted = db.enqueueOrMerge(paytmNoUtr, nowMillis = t0) as TransactionQueueDb.EnqueueResult.Inserted
        db.markSynced(inserted.id, "tx_remote_key_1")

        // Late SMS arrives 45s later
        val lateSms = TransactionParser.parseCreditSms(
            "Your A/c *9070 is credited with Rs.900.00 on 14-12-25 by SUBASH DAS. RRN 629717080596.",
            t0 + 45_000L,
        )!!
        val enrichedResult = db.enqueueOrMerge(lateSms, nowMillis = t0 + 45_000L)
        assertTrue(enrichedResult is TransactionQueueDb.EnqueueResult.Enriched)
        assertEquals(inserted.id, (enrichedResult as TransactionQueueDb.EnqueueResult.Enriched).id)

        val all = db.getAllTransactions()
        assertEquals(1, all.size)
        val updated = all[0]
        assertEquals(inserted.id, updated.id)
        assertEquals(t0, updated.transactionTimestamp)
        assertEquals("629717080596", updated.utr)
        assertEquals("SUBASH DAS", updated.senderName)
        assertEquals("Paytm for Business", updated.sourceApp)
        assertEquals(TransactionQueueDb.CAPTURE_ENRICHED, updated.captureStatus)
        assertEquals(TransactionQueueDb.SYNC_PENDING, updated.syncStatus)

        // Duplicate SMS with same UTR must deduplicate without creating a second row
        val dup = db.enqueueOrMerge(lateSms, nowMillis = t0 + 120_000L)
        assertTrue(dup is TransactionQueueDb.EnqueueResult.Deduplicated)
        assertEquals(1, db.getAllTransactions().size)
        db.close()
    }

    @Test
    fun `ambiguous UTR-less candidates are retained as UNMATCHED instead of auto-merged`() {
        val db = TransactionQueueDb.createWithLegacyMigrationForTest(
            context = context,
            dbName = targetDbName,
            legacyDbName = legacyDbName,
        )
        val t0 = 1_765_700_000_000L
        val notif1 = TransactionParser.parse(
            TransactionParser.PKG_PAYTM_BUSINESS,
            "Payment Received",
            "Received Rs. 500.00 from Rahul",
            t0,
        )!!
        val notif2 = TransactionParser.parse(
            TransactionParser.PKG_PAYTM_BUSINESS,
            "Payment Received",
            "Received Rs. 500.00 from Rahul",
            t0 + 30_000L,
        )!!

        val r1 = db.enqueueOrMerge(notif1, nowMillis = t0)
        val r2 = db.enqueueOrMerge(notif2, nowMillis = t0 + 30_000L)
        assertTrue(r1 is TransactionQueueDb.EnqueueResult.Inserted)
        assertTrue(r2 is TransactionQueueDb.EnqueueResult.Inserted)
        assertEquals(2, db.getAllTransactions().size)

        // One SMS arrives matching both UTR-less ₹500 Rahul notifications -> ambiguous!
        val sms = TransactionParser.parseCreditSms(
            "Your A/c *9070 is credited with Rs.500.00 on 14-12-25 by Rahul. RRN 629717080596.",
            t0 + 40_000L,
        )!!
        val r3 = db.enqueueOrMerge(sms, nowMillis = t0 + 40_000L)
        assertTrue(r3 is TransactionQueueDb.EnqueueResult.UnmatchedInserted)

        val all = db.getAllTransactions()
        assertEquals(3, all.size)
        assertEquals(1, all.count { it.captureStatus == TransactionQueueDb.CAPTURE_UNMATCHED })
        // Stats todayCount & todayAmountMinor exclude UNMATCHED
        val stats = db.getStatsForToday(startOfTodayMillis = t0 - 10_000L)
        assertEquals(2, stats.todayCount)
        assertEquals(100_000L, stats.todayAmountMinor)
        db.close()
    }
}
