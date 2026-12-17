package com.codily.payhook

import android.content.Context
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.data.local.db.MerchantProfileDao
import com.codily.payhook.data.local.db.PayHookDatabaseHelper
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionStatus
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class TransactionDatabaseInstrumentedTest {

    private lateinit var targetContext: Context
    private lateinit var dbName: String
    private lateinit var helper: PayHookDatabaseHelper
    private lateinit var transactionDao: TransactionDao
    private lateinit var profileDao: MerchantProfileDao

    @Before
    fun setUp() {
        targetContext = InstrumentationRegistry.getInstrumentation().targetContext
        dbName = "instr_payhook_${UUID.randomUUID()}.db"
        helper = PayHookDatabaseHelper.createForTest(targetContext, dbName)
        transactionDao = TransactionDao(helper)
        profileDao = MerchantProfileDao(helper)
    }

    @After
    fun tearDown() {
        helper.close()
        targetContext.deleteDatabase(dbName)
    }

    @Test
    fun smsFirstTransactionIsEnrichedOnDeviceSqliteBySubsequentUpiNotification() {
        val now = Formatters.startOfTodayMillis() + 60_000L
        val sms = TransactionData(
            sourceApp = TransactionParser.SOURCE_SMS,
            amount = 750.0,
            senderName = "Customer",
            upiRefNumber = "600111222333",
            transactionDateIso = "2026-12-01T10:00:00Z",
            title = "Payment Credited (SMS)",
            rawMessage = "Rs. 750.00 credited Ref 600111222333",
            amountMinor = 75_000L,
            transactionTimestampMillis = now,
        )
        val first = transactionDao.enqueueOrMerge(
            transaction = sms,
            nowMillis = now,
            initialSyncStatus = TransactionStatus.SYNC_SYNCED,
        )
        assertTrue(first is TransactionDao.EnqueueResult.Inserted)
        val id = (first as TransactionDao.EnqueueResult.Inserted).id
        transactionDao.markSynced(id, "tx_${now}_local_$id")

        val upi = TransactionData(
            sourceApp = "Paytm",
            amount = 750.0,
            senderName = "Rohit Sen",
            upiRefNumber = null,
            transactionDateIso = "2026-12-01T10:00:05Z",
            title = "Payment Received",
            rawMessage = "Received ₹750 from Rohit Sen",
            amountMinor = 75_000L,
            transactionTimestampMillis = now + 5_000L,
        )
        val second = transactionDao.enqueueOrMerge(transaction = upi, nowMillis = now + 5_000L)
        assertTrue(second is TransactionDao.EnqueueResult.Enriched)

        val stored = transactionDao.getTransactionById(id)
        assertNotNull(stored)
        assertEquals("Paytm", stored?.sourceApp)
        assertEquals("Rohit Sen", stored?.senderName)
        assertEquals("600111222333", stored?.utr)
        assertEquals(TransactionStatus.CAPTURE_ENRICHED, stored?.captureStatus)
        assertEquals(TransactionStatus.SYNC_PENDING, stored?.syncStatus)
    }

    @Test
    fun merchantProfileRoundTripAndStatsAggregationWorkOnDeviceSqlite() {
        profileDao.upsertMerchantProfile(
            upiId = "desk@okaxis",
            payeeName = "Desk Store",
            defaultNote = "Counter",
        )
        val loaded = profileDao.getMerchantProfile()
        assertEquals("desk@okaxis", loaded?.upiId)
        assertEquals("Desk Store", loaded?.payeeName)

        val todayStart = Formatters.startOfTodayMillis()
        transactionDao.enqueueOrMerge(
            TransactionData(
                sourceApp = "Google Pay",
                amount = 199.50,
                senderName = "Meera",
                upiRefNumber = "700111222333",
                transactionDateIso = "2026-12-01T11:00:00Z",
                title = "Paid ₹199.50",
                rawMessage = "Meera paid ₹199.50",
                amountMinor = 19_950L,
                transactionTimestampMillis = todayStart + 10_000L,
            ),
            nowMillis = todayStart + 10_000L,
        )
        val stats = transactionDao.getStatsForToday(todayStart)
        assertEquals(1, stats.total)
        assertEquals(1, stats.todayCount)
        assertEquals(19_950L, stats.todayAmountMinor)
    }
}
