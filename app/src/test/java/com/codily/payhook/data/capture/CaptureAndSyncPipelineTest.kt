package com.codily.payhook.data.capture

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import com.codily.payhook.data.local.db.PayHookDatabaseHelper
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.data.sync.FirebaseSyncWorker
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.testing.FakeAuthRepository
import com.codily.payhook.testing.FakePreferencesRepository
import com.codily.payhook.testing.FakeSharedTransactionRepository
import com.codily.payhook.testing.FakeTransactionRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class CaptureAndSyncPipelineTest {

    companion object {
        private val dbSeq = AtomicInteger(0)
    }

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var helper: PayHookDatabaseHelper
    private lateinit var dao: TransactionDao
    private lateinit var preferencesRepository: FakePreferencesRepository
    private lateinit var transactionRepository: FakeTransactionRepository
    private lateinit var sharedTransactionRepository: FakeSharedTransactionRepository
    private lateinit var authRepository: FakeAuthRepository
    private lateinit var alertNotifier: PaymentAlertNotifier
    private lateinit var captureCoordinator: PaymentCaptureCoordinator
    private lateinit var smsCoordinator: SmsEnrichmentCoordinator

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        dbName = "cap_${dbSeq.incrementAndGet()}.db"
        helper = PayHookDatabaseHelper.createForTest(context, dbName)
        dao = TransactionDao(helper)
        preferencesRepository = FakePreferencesRepository().apply {
            setPaymentAlertsEnabled(false)
            setSoundboxEnabled(false)
            setSharedFeedPublishEnabled(true)
        }
        transactionRepository = FakeTransactionRepository()
        sharedTransactionRepository = FakeSharedTransactionRepository()
        authRepository = FakeAuthRepository(ownerAuthenticated = true, ownerUid = "owner-1")
        alertNotifier = PaymentAlertNotifier(context, preferencesRepository)

        val dispatcher = UnconfinedTestDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        captureCoordinator = PaymentCaptureCoordinator(
            context = context,
            transactionDao = dao,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            authRepository = authRepository,
            preferencesRepository = preferencesRepository,
            alertNotifier = alertNotifier,
            ioDispatcher = dispatcher,
            appScope = scope,
        )
        smsCoordinator = SmsEnrichmentCoordinator(
            context = context,
            preferencesRepository = preferencesRepository,
            captureCoordinator = captureCoordinator,
            ioDispatcher = dispatcher,
            appScope = scope,
        )
    }

    @After
    fun tearDown() {
        alertNotifier.shutdown()
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun notifEnrichesAndDedupes() {
        val now = 1_765_000_000_000L
        smsCoordinator.processIncomingSmsFromIo(
            body = "Rs. 625.00 credited to A/c via UPI from Nisha Kapoor. UTR: 612345678901",
            timestampMillis = now,
            senderAddress = "AD-HDFCBK",
        )

        val notif = TransactionData(
            sourceApp = "Paytm",
            amount = 625.0,
            senderName = "Nisha",
            upiRefNumber = null,
            transactionDateIso = "2026-11-15T10:00:00Z",
            title = "Received ₹625",
            rawMessage = "Received ₹625 from Nisha",
            amountMinor = 62_500L,
            transactionTimestampMillis = now + 1_000L,
        )
        smsCoordinator.onNotificationPayment(notif, postTimeMillis = now + 1_000L)
        smsCoordinator.onNotificationPayment(notif, postTimeMillis = now + 1_500L)

        val all = dao.getAllTransactions(10)
        assertEquals(1, all.size)
        assertEquals("Paytm", all[0].sourceApp)
        assertEquals("612345678901", all[0].utr)
        assertEquals("Nisha Kapoor", all[0].senderName)
        assertEquals(TransactionStatus.CAPTURE_ENRICHED, all[0].captureStatus)
        assertEquals(TransactionStatus.SYNC_SYNCED, all[0].syncStatus)
    }

    @Test
    fun antiSpoofAndSmsCapture() {
        val now = 1_765_000_100_000L
        preferencesRepository.setSmsAntiSpoofEnabled(true)
        preferencesRepository.setBankSmsEnabled(true)

        smsCoordinator.processIncomingSmsFromIo(
            body = "Rs. 999.00 credited via UPI from Fraudster. UTR: 999000111222",
            timestampMillis = now,
            senderAddress = "+919876543210",
        )
        assertEquals(0, dao.getAllTransactions(10).size)

        smsCoordinator.processIncomingSmsFromIo(
            body = "Rs. 999.00 credited to A/c via UPI from Amit Roy. UTR: 999000111223",
            timestampMillis = now + 1_000L,
            senderAddress = "JX-ICICIB-S",
        )
        val stored = dao.getAllTransactions(10)
        assertEquals(1, stored.size)
        assertEquals(TransactionParser.SOURCE_SMS, stored[0].sourceApp)
        assertEquals("999000111223", stored[0].utr)
    }

    @Test
    fun syncBatchSuccessAndRetry() = runTest {
        val records = listOf(
            TransactionRecord(
                id = "tx_1",
                amountMinor = 10_000L,
                senderName = "Buyer 1",
                sourceApp = "Paytm",
                utr = "111111111111",
                transactionTimestamp = 1_000L,
                syncStatus = TransactionStatus.SYNC_PENDING,
            ),
            TransactionRecord(
                id = "tx_2",
                amountMinor = 20_000L,
                senderName = "Buyer 2",
                sourceApp = "PhonePe",
                utr = "222222222222",
                transactionTimestamp = 2_000L,
                syncStatus = TransactionStatus.SYNC_PENDING,
            ),
        )
        transactionRepository.records.addAll(records)

        val failResult = FirebaseSyncWorker.syncPendingBatch(
            publishEnabled = true,
            isAuthorizedDevice = true,
            hasOwnerUid = true,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository.apply {
                nextBatchResult = Result.failure(IllegalStateException("Network timeout"))
            },
        )
        assertEquals(ListenableWorker.Result.retry(), failResult)
        assertTrue(transactionRepository.records.all { it.syncStatus == TransactionStatus.SYNC_FAILED })

        sharedTransactionRepository.nextBatchResult = Result.success(2)
        var syncedCallbackInvoked = false
        val successResult = FirebaseSyncWorker.syncPendingBatch(
            publishEnabled = true,
            isAuthorizedDevice = true,
            hasOwnerUid = true,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            onSynced = { syncedCallbackInvoked = true },
        )
        assertEquals(ListenableWorker.Result.success(), successResult)
        assertTrue(syncedCallbackInvoked)
        assertTrue(transactionRepository.records.all { it.syncStatus == TransactionStatus.SYNC_SYNCED })
    }

    @Test
    fun alertFormattingAndWords() {
        assertEquals(
            "Received one lakh two thousand three hundred forty five rupees and fifty paise from Priya",
            PaymentAlertNotifier.buildPaymentSpeechUtterance(102_345.50, "Priya"),
        )
        val (title, body) = PaymentAlertNotifier.buildNotificationContent(
            context = context,
            amount = 500.0,
            senderName = "Arjun",
            deviceName = "Desk Phone",
            utr = "123456789012",
        )
        assertTrue(title.contains("500.00"))
        assertTrue(title.contains("Arjun"))
        assertTrue(body.contains("Desk Phone"))
        assertTrue(body.contains("123456789012"))
    }
}
