package com.codily.payhook.data.local

import android.app.Application
import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.data.local.db.MerchantProfileDao
import com.codily.payhook.data.local.db.PayHookDatabaseHelper
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class TransactionDatabaseTest {

    companion object {
        private val dbSeq = AtomicInteger(0)
    }

    private lateinit var context: Context
    private lateinit var helper: PayHookDatabaseHelper
    private lateinit var dao: TransactionDao
    private lateinit var profileDao: MerchantProfileDao
    private var dbName: String = ""

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "t${dbSeq.incrementAndGet()}.db"
        helper = PayHookDatabaseHelper.createForTest(context, dbName)
        dao = TransactionDao(helper)
        profileDao = MerchantProfileDao(helper)
    }

    @After
    fun tearDown() {
        helper.close()
        if (dbName.isNotEmpty()) {
            context.deleteDatabase(dbName)
        }
    }

    @Test
    fun upiThenSmsEnrichment() {
        val t0 = Formatters.startOfTodayMillis() + 60_000L
        val notif = TransactionData(
            sourceApp = "Paytm",
            amount = 450.0,
            senderName = "Rohan Das",
            upiRefNumber = null,
            transactionDateIso = "2026-11-15T10:00:00Z",
            title = "Payment Received",
            rawMessage = "Received ₹450 from Rohan Das",
            amountMinor = 45_000L,
            transactionTimestampMillis = t0,
        )
        val first = dao.enqueueOrMerge(notif, nowMillis = t0, initialSyncStatus = TransactionStatus.SYNC_PENDING)
        assertTrue(first is TransactionDao.EnqueueResult.Inserted)

        val sms = TransactionData(
            sourceApp = TransactionParser.SOURCE_SMS,
            amount = 450.0,
            senderName = "ROHAN DAS",
            upiRefNumber = "401122334455",
            transactionDateIso = "2026-11-15T10:00:05Z",
            title = "Payment Credited (SMS)",
            rawMessage = "Rs 450.00 credited from Rohan Das Ref No 401122334455",
            amountMinor = 45_000L,
            transactionTimestampMillis = t0 + 5_000L,
        )
        val second = dao.enqueueOrMerge(sms, nowMillis = t0 + 5_000L)
        assertTrue(second is TransactionDao.EnqueueResult.Enriched)
        val txId = (first as TransactionDao.EnqueueResult.Inserted).id
        assertEquals(txId, (second as TransactionDao.EnqueueResult.Enriched).id)

        val stored = dao.getTransactionById(txId)
        assertNotNull(stored)
        assertEquals("Paytm", stored?.sourceApp)
        assertEquals("401122334455", stored?.utr)
        assertEquals(TransactionStatus.CAPTURE_ENRICHED, stored?.captureStatus)
        assertTrue(dao.existsByUtr("401122334455"))
    }

    @Test
    fun smsThenUpiSourceUpgrade() {
        val t0 = Formatters.startOfTodayMillis() + 120_000L
        val sms = TransactionData(
            sourceApp = TransactionParser.SOURCE_SMS,
            amount = 1200.0,
            senderName = "upi user",
            upiRefNumber = "555666777888",
            transactionDateIso = "2026-11-15T11:00:00Z",
            title = "Payment Credited (SMS)",
            rawMessage = "INR 1200.00 credited Ref 555666777888",
            amountMinor = 120_000L,
            transactionTimestampMillis = t0,
        )
        val first = dao.enqueueOrMerge(sms, nowMillis = t0, initialSyncStatus = TransactionStatus.SYNC_SYNCED)
        assertTrue(first is TransactionDao.EnqueueResult.Inserted)
        val txId = (first as TransactionDao.EnqueueResult.Inserted).id
        dao.markSynced(txId, "tx_${t0}_local_$txId")

        val notif = TransactionData(
            sourceApp = "PhonePe Business",
            amount = 1200.0,
            senderName = "Anita Rao",
            upiRefNumber = null,
            transactionDateIso = "2026-11-15T11:00:04Z",
            title = "Payment Received",
            rawMessage = "Received ₹1200 from Anita Rao",
            amountMinor = 120_000L,
            transactionTimestampMillis = t0 + 4_000L,
        )
        val second = dao.enqueueOrMerge(notif, nowMillis = t0 + 4_000L)
        assertTrue(second is TransactionDao.EnqueueResult.Enriched)

        val stored = dao.getTransactionById(txId)
        assertNotNull(stored)
        assertEquals("PhonePe Business", stored?.sourceApp)
        assertEquals("Anita Rao", stored?.senderName)
        assertEquals(TransactionStatus.CAPTURE_ENRICHED, stored?.captureStatus)
        assertEquals(TransactionStatus.SYNC_PENDING, stored?.syncStatus)
    }

    @Test
    fun ambiguousCandidatesUnmatched() {
        val t0 = Formatters.startOfTodayMillis() + 200_000L
        val notif1 = TransactionData(
            sourceApp = "Paytm",
            amount = 100.0,
            senderName = null,
            upiRefNumber = null,
            transactionDateIso = "2026-11-15T12:00:00Z",
            title = "Paid ₹100",
            rawMessage = "Received ₹100 #1",
            amountMinor = 10_000L,
            transactionTimestampMillis = t0,
        )
        val notif2 = notif1.copy(
            rawMessage = "Received ₹100 #2",
            transactionTimestampMillis = t0 + 1_000L,
        )
        dao.enqueueOrMerge(notif1, nowMillis = t0)
        dao.enqueueOrMerge(notif2, nowMillis = t0 + 1_000L)

        val smsWithUtr = TransactionData(
            sourceApp = TransactionParser.SOURCE_SMS,
            amount = 100.0,
            senderName = "Karan",
            upiRefNumber = "777888999000",
            transactionDateIso = "2026-11-15T12:00:05Z",
            title = "Credit SMS",
            rawMessage = "INR 100.00 credited Ref 777888999000",
            amountMinor = 10_000L,
            transactionTimestampMillis = t0 + 5_000L,
        )
        val res = dao.enqueueOrMerge(smsWithUtr, nowMillis = t0 + 5_000L)
        assertTrue(res is TransactionDao.EnqueueResult.UnmatchedInserted)
        val stats = dao.getStatsForToday(Formatters.startOfTodayMillis())
        assertEquals(1, stats.unmatched)
        assertEquals(20_000L, stats.totalAmountMinor)
    }

    @Test
    fun batchSyncStatsPaginationPrune() {
        val todayStart = Formatters.startOfTodayMillis()
        val oldTs = todayStart - (35L * 24L * 60L * 60L * 1000L)

        dao.enqueueOrMerge(
            TransactionData(
                sourceApp = "Paytm",
                amount = 150.0,
                senderName = "Old Payer",
                upiRefNumber = "111000111001",
                transactionDateIso = "2026-10-01T10:00:00Z",
                title = "Old",
                rawMessage = "Old msg",
                amountMinor = 15_000L,
                transactionTimestampMillis = oldTs,
            ),
            nowMillis = oldTs,
            initialSyncStatus = TransactionStatus.SYNC_LOCAL_ONLY,
        )

        val r1 = dao.enqueueOrMerge(
            TransactionData(
                sourceApp = "Google Pay",
                amount = 300.0,
                senderName = "Today A",
                upiRefNumber = "222000222001",
                transactionDateIso = "2026-11-15T09:00:00Z",
                title = "A",
                rawMessage = "Msg A",
                amountMinor = 30_000L,
                transactionTimestampMillis = todayStart + 1_000L,
            ),
            nowMillis = todayStart + 1_000L,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
        ) as TransactionDao.EnqueueResult.Inserted

        val r2 = dao.enqueueOrMerge(
            TransactionData(
                sourceApp = TransactionParser.SOURCE_SMS,
                amount = 200.0,
                senderName = "Today B",
                upiRefNumber = "333000333001",
                transactionDateIso = "2026-11-15T09:05:00Z",
                title = "B",
                rawMessage = "Msg B",
                amountMinor = 20_000L,
                transactionTimestampMillis = todayStart + 2_000L,
            ),
            nowMillis = todayStart + 2_000L,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
        ) as TransactionDao.EnqueueResult.Inserted

        dao.markSyncedBatch(listOf(Triple(r1.id, "fb_key_1", 1)))
        dao.markSyncFailedBatch(listOf(r2.id))

        val stats = dao.getStatsForToday(todayStart)
        assertEquals(3, stats.total)
        assertEquals(2, stats.todayCount)
        assertEquals(50_000L, stats.todayAmountMinor)
        assertEquals(1, stats.synced)
        assertEquals(1, stats.syncFailed)
        assertEquals(1, stats.localOnly)
        assertEquals(1, stats.smsCount)
        assertEquals(2, stats.upiCount)

        val pruned = dao.pruneOldTransactions(retentionDays = 30, nowMillis = todayStart)
        assertEquals(1, pruned)

        val page1 = dao.getTransactionsPage(limit = 1)
        assertEquals(listOf(r2.id), page1.map { it.id })
        val page2 = dao.getTransactionsPage(
            limit = 5,
            beforeTimestamp = page1.last().transactionTimestamp,
            beforeId = page1.last().id,
        )
        assertEquals(listOf(r1.id), page2.map { it.id })
    }

    @Test
    fun profileAndLegacyMigration() {
        val saved = profileDao.upsertMerchantProfile(
            upiId = "merchant@okicici",
            payeeName = "City Mart",
            defaultNote = "Bill",
            baseUpiUri = "upi://pay?pa=merchant@okicici&pn=City%20Mart",
        )
        assertEquals(saved, profileDao.getMerchantProfile())

        val seq = dbSeq.incrementAndGet()
        val legacyName = "leg_$seq.db"
        val migratedName = "mig_$seq.db"
        try {
            val legacyFile = context.getDatabasePath(legacyName)
            legacyFile.parentFile?.mkdirs()
            SQLiteDatabase.openOrCreateDatabase(legacyFile, null).use { legacyDb ->
                legacyDb.version = 6
                legacyDb.execSQL(
                    """
                    CREATE TABLE pending_transactions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        amount REAL,
                        sender_name TEXT,
                        utr TEXT,
                        source_app TEXT,
                        raw_text TEXT,
                        status TEXT,
                        timestamp INTEGER
                    )
                    """.trimIndent(),
                )
                legacyDb.execSQL(
                    """
                    CREATE TABLE transactions (
                        id INTEGER PRIMARY KEY AUTOINCREMENT,
                        payload_json TEXT NOT NULL,
                        status TEXT NOT NULL,
                        amount REAL,
                        sender_name TEXT,
                        source_app TEXT,
                        utr TEXT,
                        created_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                val row = ContentValues().apply {
                    put("payload_json", "{\"amount\":500.0}")
                    put("status", "SENT")
                    put("amount", 500.0)
                    put("sender_name", "Legacy Payer")
                    put("source_app", "Paytm")
                    put("utr", "999111222333")
                    put("created_at", 1_765_000_000_000L)
                }
                legacyDb.insertOrThrow("transactions", null, row)
            }

            PayHookDatabaseHelper.createWithLegacyMigrationForTest(
                context = context,
                dbName = migratedName,
                legacyDbName = legacyName,
            ).use { migratedHelper ->
                val migratedDao = TransactionDao(migratedHelper)
                val list = migratedDao.getAllTransactions(10)
                assertEquals(1, list.size)
                assertEquals(50_000L, list.first().amountMinor)
                assertEquals("Legacy Payer", list.first().senderName)
                assertEquals("999111222333", list.first().utr)
                assertFalse(context.getDatabasePath(legacyName).exists())
            }
        } finally {
            context.deleteDatabase(legacyName)
            context.deleteDatabase(migratedName)
        }
    }
}
