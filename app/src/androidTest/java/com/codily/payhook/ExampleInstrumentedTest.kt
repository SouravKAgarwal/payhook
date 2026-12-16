package com.codily.payhook

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ExampleInstrumentedTest {
    @Test
    fun useAppContext() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        assertEquals("com.codily.payhook", appContext.packageName)
    }

    @Test
    fun transactionDataSerializesExpectedJsonFields() {
        val tx = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "Received Rs. 1850.00 from Ananya Sen via UPI | UPI Ref No: 412345678901",
            postTimeMillis = 1_796_072_400_000L,
        )!!

        val json = JSONObject(tx.toJson())
        assertEquals("Paytm for Business", json.getString("source_app"))
        assertEquals(1850.0, json.getDouble("amount"), 0.001)
        assertEquals("INR", json.getString("currency"))
        assertEquals("Ananya Sen", json.getString("sender_name"))
        assertEquals("412345678901", json.getString("upi_ref_number"))
        assertEquals("Payment Received", json.getString("notification_title"))
    }

    @Test
    fun enqueueOrMergeCombinesSmsAndIncompletePaytmIntoSingleRecord() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val paytmIncomplete = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "You have received Rs. 900.00",
            postTimeMillis = System.currentTimeMillis()
        )!!
        val smsComplete = TransactionParser.parseCreditSms(
            "Your A/c *9070 is credited with Rs.900.00 on 24-10-26 by SUBASH DAS. RRN 629717080596.",
            System.currentTimeMillis()
        )!!

        val r1 = db.enqueueOrMerge(paytmIncomplete)
        assertTrue(r1 is TransactionQueueDb.EnqueueResult.Inserted)

        val r2 = db.enqueueOrMerge(smsComplete)
        assertTrue(r2 is TransactionQueueDb.EnqueueResult.Enriched)

        val all = db.getAllTransactions()
        assertEquals(1, all.size)
        assertEquals("Paytm for Business", all[0].sourceApp)
        assertEquals("SUBASH DAS", all[0].senderName)
        assertEquals("629717080596", all[0].upiRefNumber)
        assertEquals(900_00L, all[0].amountMinor)
        db.clearAll()
    }

    @Test
    fun lateSmsUpdatesSyncedPaytmRowInPlaceAndDeduplicatesExactUtr() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val t0 = System.currentTimeMillis()
        val paytmNoUtr = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "You have received Rs. 900.00",
            postTimeMillis = t0
        )!!

        val first = db.enqueueOrMerge(paytmNoUtr, nowMillis = t0)
        assertTrue(first is TransactionQueueDb.EnqueueResult.Inserted)
        val rowId = (first as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markSynced(rowId, firebaseKey = "tx_remote_1")

        // Late SMS arrives 25s later (>18s buffer)
        val lateSms = TransactionParser.parseCreditSms(
            "Your A/c *9070 is credited with Rs.900.00 on 24-10-26 by SUBASH DAS. RRN 629717080596.",
            t0 + 25_000L
        )!!
        val merged = db.enqueueOrMerge(lateSms, nowMillis = t0 + 25_000L)
        assertTrue(merged is TransactionQueueDb.EnqueueResult.Enriched)
        assertEquals(rowId, (merged as TransactionQueueDb.EnqueueResult.Enriched).id)

        val rowsAfterMerge = db.getAllTransactions()
        assertEquals(1, rowsAfterMerge.size)
        assertEquals("Paytm for Business", rowsAfterMerge[0].sourceApp)
        assertEquals("SUBASH DAS", rowsAfterMerge[0].senderName)
        assertEquals("629717080596", rowsAfterMerge[0].upiRefNumber)
        assertEquals(TransactionQueueDb.CAPTURE_ENRICHED, rowsAfterMerge[0].captureStatus)
        assertEquals(TransactionQueueDb.SYNC_PENDING, rowsAfterMerge[0].syncStatus)

        // Strict UTR deduplication even well after 180s
        db.markSynced(rowId, firebaseKey = "tx_remote_1")
        val duplicateLater = db.enqueueOrMerge(lateSms, nowMillis = t0 + 600_000L)
        assertTrue(duplicateLater is TransactionQueueDb.EnqueueResult.Deduplicated)
        assertEquals(1, db.getAllTransactions().size)
        db.clearAll()
    }

    @Test
    fun smsFirstDropsDuplicatePaytmWithoutUtrAndEnrichesSender() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val t0 = System.currentTimeMillis()
        val smsShortSender = TransactionData(
            sourceApp = TransactionParser.SOURCE_SMS,
            amount = 1850.0,
            senderName = "Ananya S",
            upiRefNumber = "412345678901",
            transactionDateIso = "2026-12-02T15:00:00Z",
            title = "Payment Credited (SMS)",
            rawMessage = "Rs. 1850.00 credited by Ananya S RRN 412345678901"
        )
        val inserted = db.enqueueOrMerge(smsShortSender, nowMillis = t0)
        assertTrue(inserted is TransactionQueueDb.EnqueueResult.Inserted)

        val paytmNoUtr = TransactionParser.parse(
            packageName = "com.paytm.business",
            title = "Payment Received",
            text = "Received Rs. 1850.00 from Ananya Sen via UPI",
            postTimeMillis = t0 + 5_000L
        )!!
        val matched = db.findAndEnrichStandaloneSmsMatch(
            paytmNoUtr,
            windowMs = 120_000L,
            nowMillis = t0 + 5_000L
        )
        assertTrue(matched)

        val all = db.getAllTransactions()
        assertEquals(1, all.size)
        assertEquals("Ananya Sen", all[0].senderName)
        assertEquals("412345678901", all[0].upiRefNumber)
        db.clearAll()
    }

    @Test
    fun pruneOldTransactionsDeletesOnlyOldNonPendingRows() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val now = 2_000_000_000_000L
        val fifteenDaysAgo = now - (15L * 24L * 60L * 60L * 1000L)
        val fiveDaysAgo = now - (5L * 24L * 60L * 60L * 1000L)

        val oldSyncedTx = TransactionData("Paytm", 100.0, "Old Synced", "111111111111", "2026-01-01T00:00:00Z", "Payment", "msg1")
        val oldPendingTx = TransactionData("Paytm", 200.0, "Old Pending", "222222222222", "2026-01-01T00:00:00Z", "Payment", "msg2")
        val oldFailedTx = TransactionData("Paytm", 300.0, "Old Failed", "333333333333", "2026-01-01T00:00:00Z", "Payment", "msg3")
        val recentSyncedTx = TransactionData("Paytm", 400.0, "Recent Synced", "444444444444", "2026-01-10T00:00:00Z", "Payment", "msg4")

        val oldSyncedId = (db.enqueueOrMerge(oldSyncedTx, nowMillis = fifteenDaysAgo) as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markSynced(oldSyncedId, firebaseKey = "k1")

        db.enqueueOrMerge(
            oldPendingTx,
            nowMillis = fifteenDaysAgo,
            initialSyncStatus = TransactionQueueDb.SYNC_PENDING,
        )

        val oldFailedId = (db.enqueueOrMerge(oldFailedTx, nowMillis = fifteenDaysAgo) as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markSyncFailed(oldFailedId)

        val recentSyncedId = (db.enqueueOrMerge(recentSyncedTx, nowMillis = fiveDaysAgo) as TransactionQueueDb.EnqueueResult.Inserted).id
        db.markSynced(recentSyncedId, firebaseKey = "k4")

        val deleted = db.pruneOldTransactions(retentionDays = 14, nowMillis = now)
        assertEquals(1, deleted)

        val remainingUtrs = db.getAllTransactions().asSequence().mapNotNull { it.utr }.toSet()
        assertEquals(setOf("222222222222", "333333333333", "444444444444"), remainingUtrs)
        db.clearAll()
    }

    @Test
    fun upgradesV5DatabaseNonDestructivelyToV8AndDropsWebhookColumns() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val testDbName = "payhook_v5_migration_test.db"
        appContext.deleteDatabase(testDbName)

        val v5Helper = object : android.database.sqlite.SQLiteOpenHelper(appContext, testDbName, null, 5) {
            override fun onCreate(db: android.database.sqlite.SQLiteDatabase) {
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
            }

            override fun onUpgrade(db: android.database.sqlite.SQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
        }

        v5Helper.writableDatabase.use { rawDb ->
            rawDb.execSQL(
                """
                INSERT INTO transactions (
                    id, source_app, amount, sender_name, upi_ref_number, status, created_at, payload_json,
                    retry_count, last_error, matched_order, device_name, device_id
                ) VALUES (
                    101, 'Paytm for Business', 1850.0, 'Ananya Sen', '412345678901', 'SENT', 1700000000000,
                    '{}', 1, NULL, 'AUR-1042', 'Owner Pixel', 'DEV-OWNER'
                )
                """.trimIndent()
            )
            rawDb.execSQL(
                """
                INSERT INTO transactions (
                    id, source_app, amount, sender_name, upi_ref_number, status, created_at, payload_json,
                    retry_count, last_error, matched_order, device_name, device_id
                ) VALUES (
                    102, 'SMS', 900.0, 'SUBASH DAS', '629717080596', 'PENDING', 1700000010000,
                    '{}', 2, 'HTTP 503', NULL, 'Counter Tab', 'DEV-COUNTER'
                )
                """.trimIndent()
            )
        }
        v5Helper.close()

        val upgradedDb = TransactionQueueDb.createForTest(appContext, testDbName)
        try {
            val rows = upgradedDb.getAllTransactions()
            assertEquals(2, rows.size)
            assertEquals(1850_00L, rows.first { it.id == "101" }.amountMinor)
            assertEquals("412345678901", rows.first { it.id == "101" }.utr)
            assertEquals(900_00L, rows.first { it.id == "102" }.amountMinor)
        } finally {
            upgradedDb.close()
            appContext.deleteDatabase(testDbName)
        }
    }

    @Test
    fun pendingSyncBatchReturnsPendingAndFailedTransactionsInChronologicalOrder() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val now = 1_700_000_000_000L
        val tx1 = TransactionData("Paytm", 100.0, "User 1", "111111111111", "2026-01-01T00:00:00Z", "Payment", "m1")
        val tx2 = TransactionData("Paytm", 200.0, "User 2", "222222222222", "2026-01-01T00:00:01Z", "Payment", "m2")

        val id1 = (db.enqueueOrMerge(tx1, nowMillis = now, initialSyncStatus = TransactionQueueDb.SYNC_PENDING) as TransactionQueueDb.EnqueueResult.Inserted).id
        val id2 = (db.enqueueOrMerge(tx2, nowMillis = now + 1_000L, initialSyncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY) as TransactionQueueDb.EnqueueResult.Inserted).id

        db.markSyncFailed(id2)
        val batch = db.getPendingSyncBatch(limit = 10)
        assertEquals(listOf(id1, id2), batch.map { it.id })

        db.markSynced(id1, firebaseKey = "k_1")
        val afterSync = db.getPendingSyncBatch(limit = 10)
        assertEquals(listOf(id2), afterSync.map { it.id })

        db.clearAll()
    }

    @Test
    fun updateDeviceNameForDeviceIdDoesNotModifyNullDeviceRows() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val withDevice = TransactionData(
            sourceApp = "Paytm",
            amount = 500.0,
            senderName = "Alice",
            upiRefNumber = "333333333333",
            transactionDateIso = "2026-01-01T00:00:00Z",
            title = "Payment",
            rawMessage = "m1",
            deviceName = "Old Name",
            deviceId = "DEV-1"
        )
        val withoutDevice = TransactionData(
            sourceApp = "Paytm",
            amount = 600.0,
            senderName = "Bob",
            upiRefNumber = "444444444444",
            transactionDateIso = "2026-01-01T00:00:00Z",
            title = "Payment",
            rawMessage = "m2",
            deviceName = null,
            deviceId = null
        )

        val idWith = (db.enqueueOrMerge(withDevice) as TransactionQueueDb.EnqueueResult.Inserted).id
        val idWithout = (db.enqueueOrMerge(withoutDevice) as TransactionQueueDb.EnqueueResult.Inserted).id

        db.updateDeviceNameForDeviceId("DEV-1", "New Counter Name")
        assertEquals("New Counter Name", db.getTransactionById(idWith)?.deviceName)
        assertNull(db.getTransactionById(idWithout)?.deviceName)

        db.clearAll()
    }

    @Test
    fun getTransactionsPagePaginatesCleanlyAndNormalizedUtrIndexesExist() {
        val appContext = InstrumentationRegistry.getInstrumentation().targetContext
        val db = TransactionQueueDb.getInstance(appContext)
        db.clearAll()

        val id1 = (db.enqueueOrMerge(TransactionData("Paytm", 10.0, "A", "111111111111", "2026-01-01T00:00:00Z", "P", "m1"), nowMillis = 1_000L) as TransactionQueueDb.EnqueueResult.Inserted).id
        val id2 = (db.enqueueOrMerge(TransactionData("Paytm", 20.0, "B", "222222222222", "2026-01-01T00:00:01Z", "P", "m2"), nowMillis = 2_000L) as TransactionQueueDb.EnqueueResult.Inserted).id
        val id3 = (db.enqueueOrMerge(TransactionData("Paytm", 30.0, "C", "333333333333", "2026-01-01T00:00:02Z", "P", "m3"), nowMillis = 3_000L) as TransactionQueueDb.EnqueueResult.Inserted).id

        val page1 = db.getTransactionsPage(limit = 2, beforeTimestamp = null, beforeId = null)
        assertEquals(listOf(id3, id2), page1.map { it.id })

        val page2 = db.getTransactionsPage(limit = 2, beforeTimestamp = page1.last().transactionTimestamp, beforeId = page1.last().id)
        assertEquals(listOf(id1), page2.map { it.id })

        assertTrue(db.existsByUtr("222222222222"))
        assertTrue(db.existsByUtr("  222222222222  "))

        val indexNames = mutableSetOf<String>()
        db.readableDatabase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type = 'index' AND tbl_name = 'transactions'",
            null
        ).use { cursor ->
            while (cursor.moveToNext()) {
                indexNames.add(cursor.getString(0))
            }
        }
        assertTrue(indexNames.contains("idx_transactions_utr_nocase"))
        assertTrue(indexNames.contains("idx_transactions_capture_status"))
        assertTrue(indexNames.contains("idx_transactions_sync_status"))

        db.clearAll()
    }
}
