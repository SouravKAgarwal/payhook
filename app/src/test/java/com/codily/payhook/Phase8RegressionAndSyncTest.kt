package com.codily.payhook

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import com.codily.payhook.data.repository.LocalTransactionRepository
import com.codily.payhook.data.sync.FirebaseSyncWorker
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase8RegressionAndSyncTest {

    private lateinit var context: Context
    private lateinit var db: TransactionQueueDb
    private val dbName = "phase8_payhook_test.db"
    private val legacyName = "phase8_legacy_test.db"

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        cleanupDb()
        db = TransactionQueueDb.createWithLegacyMigrationForTest(
            context = context,
            dbName = dbName,
            legacyDbName = legacyName,
        )
    }

    @After
    fun tearDown() {
        db.close()
        cleanupDb()
    }

    private fun cleanupDb() {
        listOf(dbName, "$dbName-wal", "$dbName-shm", "$dbName.migrating", legacyName).forEach {
            context.getDatabasePath(it).delete()
        }
    }

    private fun sampleTx(
        amountMinor: Long,
        sender: String,
        utr: String?,
        sourceApp: String = "GPay",
        timestampMillis: Long,
    ): TransactionData = TransactionData(
        sourceApp = sourceApp,
        amount = amountMinor / 100.0,
        senderName = sender,
        upiRefNumber = utr,
        transactionDateIso = "2025-12-14T10:00:00Z",
        title = "Payment Received",
        rawMessage = "Received Rs.${amountMinor / 100.0} from $sender",
        deviceName = "Counter Phone",
        deviceId = "DEV-LOCAL",
        amountMinor = amountMinor,
        transactionTimestampMillis = timestampMillis,
    )

    @Test
    fun `offline pending transactions flush cleanly via FirebaseSyncWorker`() = runTest {
        val now = 1_765_700_000_000L
        val enqueue = db.enqueueOrMerge(
            sampleTx(49950L, "Neha", "512345678901", timestampMillis = now),
            nowMillis = now,
            initialSyncStatus = TransactionQueueDb.SYNC_PENDING,
        )
        assertTrue(enqueue is TransactionQueueDb.EnqueueResult.Inserted)
        val pendingBefore = db.getPendingSyncBatch(limit = 50)
        assertEquals(1, pendingBefore.size)

        val localRepo = LocalTransactionRepository(db)
        val sharedRepo = mockk<SharedTransactionRepository>()
        every { sharedRepo.buildTransactionKey(any()) } answers {
            val rec = firstArg<TransactionRecord>()
            "tx_key_${rec.id}"
        }
        every { sharedRepo.publishBatch(any(), any()) } answers {
            val records = firstArg<List<TransactionRecord>>()
            val callback = secondArg<(Result<Int>) -> Unit>()
            callback(Result.success(records.size))
        }

        var notified = false
        val result = FirebaseSyncWorker.syncPendingBatch(
            publishEnabled = true,
            isAuthorizedDevice = true,
            hasOwnerUid = true,
            transactionRepository = localRepo,
            sharedTransactionRepository = sharedRepo,
            onSynced = { notified = true },
        )

        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(notified)
        assertTrue(db.getPendingSyncBatch(limit = 50).isEmpty())
        val updated = db.getTransactionById(pendingBefore.first().id)
        assertNotNull(updated)
        assertEquals(TransactionQueueDb.SYNC_SYNCED, updated?.syncStatus)
        assertEquals("tx_key_${pendingBefore.first().id}", updated?.firebaseKey)
        verify(exactly = 1) { sharedRepo.publishBatch(any(), any()) }
    }

    @Test
    fun `transient sync failure marks record SYNC_FAILED and schedules retry`() = runTest {
        val now = 1_765_700_000_000L
        val enqueue = db.enqueueOrMerge(
            sampleTx(25000L, "Rohan", "598765432109", sourceApp = "PhonePe", timestampMillis = now),
            nowMillis = now,
            initialSyncStatus = TransactionQueueDb.SYNC_PENDING,
        )
        val txId = (enqueue as TransactionQueueDb.EnqueueResult.Inserted).id

        val localRepo = LocalTransactionRepository(db)
        val sharedRepo = mockk<SharedTransactionRepository>()
        every { sharedRepo.publishBatch(any(), any()) } answers {
            val callback = secondArg<(Result<Int>) -> Unit>()
            callback(Result.failure(IOException("Network unavailable")))
        }

        val result = FirebaseSyncWorker.syncPendingBatch(
            publishEnabled = true,
            isAuthorizedDevice = true,
            hasOwnerUid = true,
            transactionRepository = localRepo,
            sharedTransactionRepository = sharedRepo,
        )

        assertEquals(ListenableWorker.Result.retry(), result)
        val updated = db.getTransactionById(txId)
        assertEquals(TransactionQueueDb.SYNC_FAILED, updated?.syncStatus)
        // SYNC_FAILED records remain eligible for the next retry batch
        assertEquals(1, db.getPendingSyncBatch(limit = 50).size)
    }

    @Test
    fun `revoked or signed out device fails sync without publishing`() = runTest {
        val now = 1_765_700_000_000L
        db.enqueueOrMerge(
            sampleTx(10000L, "Karan", "511122223333", sourceApp = "Paytm for Business", timestampMillis = now),
            nowMillis = now,
            initialSyncStatus = TransactionQueueDb.SYNC_PENDING,
        )
        val sharedRepo = mockk<SharedTransactionRepository>()
        val result = FirebaseSyncWorker.syncPendingBatch(
            publishEnabled = true,
            isAuthorizedDevice = false,
            hasOwnerUid = true,
            transactionRepository = LocalTransactionRepository(db),
            sharedTransactionRepository = sharedRepo,
        )

        assertEquals(ListenableWorker.Result.failure(), result)
        verify(exactly = 0) { sharedRepo.publishBatch(any(), any()) }
    }

    @Test
    fun `retention pruning respects configured days and protects pending and unmatched records`() {
        val now = 2_000_000_000_000L
        val twentyDaysAgo = now - 20L * 24L * 60L * 60L * 1000L
        val fiveDaysAgo = now - 5L * 24L * 60L * 60L * 1000L

        val oldSyncedId = (db.enqueueOrMerge(
            sampleTx(10000L, "A", "100000000001", timestampMillis = twentyDaysAgo),
            nowMillis = twentyDaysAgo,
            initialSyncStatus = TransactionQueueDb.SYNC_SYNCED,
        ) as TransactionQueueDb.EnqueueResult.Inserted).id

        val oldPendingId = (db.enqueueOrMerge(
            sampleTx(20000L, "B", "100000000002", timestampMillis = twentyDaysAgo),
            nowMillis = twentyDaysAgo,
            initialSyncStatus = TransactionQueueDb.SYNC_PENDING,
        ) as TransactionQueueDb.EnqueueResult.Inserted).id

        // Two UTR-less notifications >20s apart + one ambiguous SMS produce CAPTURE_UNMATCHED
        db.enqueueOrMerge(
            sampleTx(30000L, "Rahul", null, sourceApp = "Paytm for Business", timestampMillis = twentyDaysAgo),
            nowMillis = twentyDaysAgo,
            initialSyncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY,
        )
        db.enqueueOrMerge(
            sampleTx(30000L, "Rahul", null, sourceApp = "Paytm for Business", timestampMillis = twentyDaysAgo + 30_000L),
            nowMillis = twentyDaysAgo + 30_000L,
            initialSyncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY,
        )
        val sms = TransactionParser.parseCreditSms(
            "Your A/c *9070 is credited with Rs.300.00 on 14-12-25 by Rahul. RRN 629717080599.",
            twentyDaysAgo + 40_000L,
        )!!
        val oldUnmatchedId = (db.enqueueOrMerge(
            sms,
            nowMillis = twentyDaysAgo + 40_000L,
            initialSyncStatus = TransactionQueueDb.SYNC_LOCAL_ONLY,
        ) as TransactionQueueDb.EnqueueResult.UnmatchedInserted).id

        val recentSyncedId = (db.enqueueOrMerge(
            sampleTx(40000L, "C", "100000000003", timestampMillis = fiveDaysAgo),
            nowMillis = fiveDaysAgo,
            initialSyncStatus = TransactionQueueDb.SYNC_SYNCED,
        ) as TransactionQueueDb.EnqueueResult.Inserted).id

        // With 30-day retention, nothing should be deleted yet
        assertEquals(0, db.pruneOldTransactions(retentionDays = 30, nowMillis = now))

        // With 14-day retention, oldSyncedId + notif1 + notif2 are pruned (3 rows),
        // while oldPendingId (SYNC_PENDING), oldUnmatchedId (CAPTURE_UNMATCHED), and recentSyncedId survive.
        val deleted = db.pruneOldTransactions(retentionDays = 14, nowMillis = now)
        assertEquals(3, deleted)
        assertNull(db.getTransactionById(oldSyncedId))
        assertNotNull(db.getTransactionById(oldPendingId))
        assertNotNull(db.getTransactionById(oldUnmatchedId))
        assertNotNull(db.getTransactionById(recentSyncedId))
    }

    @Test
    fun `upgrades existing v8 database safely to v9 adding base_upi_uri while preserving records`() {
        val v8Name = "phase8_v8_upgrade.db"
        val dbFile = context.getDatabasePath(v8Name)
        dbFile.delete()
        SQLiteDatabase.openOrCreateDatabase(dbFile, null).use { raw ->
            raw.version = 8
            raw.execSQL(
                """
                CREATE TABLE transactions (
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
                    capture_status TEXT NOT NULL DEFAULT 'CAPTURED',
                    sync_status TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
                    device_name TEXT,
                    device_id TEXT,
                    firebase_key TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                CREATE TABLE merchant_profile (
                    id TEXT PRIMARY KEY,
                    upi_id TEXT NOT NULL,
                    payee_name TEXT NOT NULL,
                    default_note TEXT,
                    created_at INTEGER NOT NULL,
                    updated_at INTEGER NOT NULL
                )
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO transactions (id, amount_minor, currency, sender_name, source_app, utr, transaction_timestamp, capture_status, sync_status, created_at, updated_at)
                VALUES ('v8_tx_1', 75000, 'INR', 'Asha', 'GPay', '512345678999', 1765700000000, 'CAPTURED', 'SYNCED', 1765700000000, 1765700000000)
                """.trimIndent(),
            )
            raw.execSQL(
                """
                INSERT INTO merchant_profile (id, upi_id, payee_name, default_note, created_at, updated_at)
                VALUES ('default', 'asha@okaxis', 'Asha Mart', 'Bill', 1765700000000, 1765700000000)
                """.trimIndent(),
            )
        }

        val upgraded = TransactionQueueDb.createForTest(context, v8Name)
        val preservedTx = upgraded.getTransactionById("v8_tx_1")
        assertNotNull(preservedTx)
        assertEquals(75000L, preservedTx?.amountMinor)
        assertEquals("512345678999", preservedTx?.utr)

        val profile = upgraded.getMerchantProfile()
        assertNotNull(profile)
        assertEquals("asha@okaxis", profile?.upiId)
        assertNull(profile?.baseUpiUri)

        // Saving uploaded base_upi_uri works on upgraded v9 schema
        upgraded.upsertMerchantProfile(
            upiId = "asha@okaxis",
            payeeName = "Asha Mart",
            defaultNote = "Bill",
            baseUpiUri = "upi://pay?pa=asha@okaxis&pn=Asha%20Mart&mc=5411&cu=INR",
        )
        assertEquals(
            "upi://pay?pa=asha@okaxis&pn=Asha%20Mart&mc=5411&cu=INR",
            upgraded.getMerchantProfile()?.baseUpiUri,
        )
        upgraded.close()
        context.deleteDatabase(v8Name)
    }
}
