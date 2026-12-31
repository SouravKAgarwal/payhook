package com.codily.payhook.data.capture

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.ContentProvider
import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.MatrixCursor
import android.database.sqlite.SQLiteDatabase
import android.net.Uri
import android.provider.Telephony
import android.service.notification.StatusBarNotification
import android.speech.tts.TextToSpeech
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import com.codily.payhook.PaytmNotificationListener
import com.codily.payhook.core.logging.LatencyMetric
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
import com.codily.payhook.data.local.db.PayHookDatabaseHelper
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.repository.DefaultEcosystemCoordinator
import com.codily.payhook.data.sync.FirebaseSyncWorker
import com.codily.payhook.data.sync.OutboxSyncManager
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.OutboxSyncStatus
import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.testing.FakeAuthRepository
import com.codily.payhook.testing.FakeDeviceRepository
import com.codily.payhook.testing.FakePreferencesRepository
import com.codily.payhook.testing.FakeSharedTransactionRepository
import com.codily.payhook.testing.FakeTransactionRepository
import com.google.firebase.database.DatabaseException
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowContentResolver
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SimultaneousPaymentsAndOutboxTest {

    companion object {
        private val dbSeq = AtomicInteger(0)
    }

    private lateinit var context: Context
    private lateinit var dbName: String
    private lateinit var helper: PayHookDatabaseHelper
    private lateinit var otherStore: PayHookDatabaseHelper
    private lateinit var dao: TransactionDao
    private lateinit var preferencesRepository: FakePreferencesRepository
    private lateinit var transactionRepository: FakeTransactionRepository
    private lateinit var sharedTransactionRepository: FakeSharedTransactionRepository
    private lateinit var authRepository: FakeAuthRepository
    private lateinit var firebaseClients: FirebaseClients
    private lateinit var alertNotifier: PaymentAlertNotifier
    private lateinit var outboxSyncManager: OutboxSyncManager
    private lateinit var captureCoordinator: PaymentCaptureCoordinator
    private lateinit var smsCoordinator: SmsEnrichmentCoordinator
    private lateinit var testDispatcher: TestDispatcher
    private lateinit var testScope: CoroutineScope

    @Before
    fun setUp() {
        PipelineMetrics.reset()
        context = ApplicationProvider.getApplicationContext()
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
        dbName = "sim_${dbSeq.incrementAndGet()}.db"
        helper = PayHookDatabaseHelper.createForTest(context, dbName)
        otherStore = PayHookDatabaseHelper.createForTest(context, "other_$dbName")
        dao = TransactionDao(helper, { authRepository.getActiveEcosystemOwnerUid() }) { uid ->
            if (uid == "owner-1") helper else otherStore
        }
        preferencesRepository = FakePreferencesRepository(
            deviceId = "dev-owner",
            deviceName = "Owner Counter",
        ).apply {
            setPaymentAlertsEnabled(true)
            setSoundboxEnabled(false)
            setSharedFeedPublishEnabled(true)
        }
        transactionRepository = FakeTransactionRepository()
        sharedTransactionRepository = FakeSharedTransactionRepository()
        authRepository = FakeAuthRepository(ownerAuthenticated = true, ownerUid = "owner-1")
        firebaseClients = mockk(relaxed = true)
        alertNotifier = PaymentAlertNotifier(context, preferencesRepository)

        testDispatcher = UnconfinedTestDispatcher()
        testScope = CoroutineScope(SupervisorJob() + testDispatcher)
        outboxSyncManager = OutboxSyncManager(
            context = context,
            transactionDao = dao,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            authRepository = authRepository,
            preferencesRepository = preferencesRepository,
            firebaseClients = firebaseClients,
            ioDispatcher = testDispatcher,
            appScope = testScope,
        ).apply {
            networkCheckOverride = { true }
        }
        captureCoordinator = PaymentCaptureCoordinator(
            context = context,
            transactionDao = dao,
            transactionRepository = transactionRepository,
            outboxSyncManager = outboxSyncManager,
            authRepository = authRepository,
            preferencesRepository = preferencesRepository,
            alertNotifier = alertNotifier,
            ioDispatcher = testDispatcher,
            appScope = testScope,
        )
        smsCoordinator = SmsEnrichmentCoordinator(
            context = context,
            preferencesRepository = preferencesRepository,
            captureCoordinator = captureCoordinator,
            ioDispatcher = testDispatcher,
            appScope = testScope,
        )
    }

    @After
    fun tearDown() {
        testScope.cancel()
        alertNotifier.shutdown()
        otherStore.close()
        context.deleteDatabase("other_$dbName")
        helper.close()
        context.deleteDatabase(dbName)
        PipelineMetrics.reset()
    }

    @Test
    fun `1_five distinct payments in one second are all persisted synced and notified`() {
        val baseTs = 1_765_100_000_000L
        repeat(5) { idx ->
            smsCoordinator.onNotificationReceived(
                packageName = TransactionParser.PKG_PAYTM,
                sbnKey = "0|net.one97.paytm|${100 + idx}|null|1000",
                postTimeMillis = baseTs + (idx * 150L),
                notificationWhenMillis = baseTs + (idx * 150L),
                title = "Payment Received",
                body = "Received ₹${100 + idx} from Payer $idx",
                sourceEventKey = "sbn:paytm:${100 + idx}:${baseTs + (idx * 150L)}",
                monotonicReceivedNanos = PipelineMetrics.monotonicNanos(),
            )
        }

        val rows = dao.getAllTransactions(20)
        assertEquals(5, rows.size)
        assertTrue(rows.all { it.syncStatus == TransactionStatus.SYNC_SYNCED })
        assertEquals(5, sharedTransactionRepository.publishedWrites.size)
        val nm = context.getSystemService(NotificationManager::class.java)
        assertEquals(5, Shadows.shadowOf(nm).allNotifications.size)
    }

    @Test
    fun `2_twenty payments in five seconds use bounded concurrency without drops`() = runBlocking {
        val activeInFlight = AtomicInteger(0)
        val maxInFlight = AtomicInteger(0)
        val dispatcher = Dispatchers.IO
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val concurrentOutbox = OutboxSyncManager(
            context = context,
            transactionDao = dao,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            authRepository = authRepository,
            preferencesRepository = preferencesRepository,
            firebaseClients = firebaseClients,
            ioDispatcher = dispatcher,
            appScope = scope,
        ).apply {
            networkCheckOverride = { true }
        }
        sharedTransactionRepository.transactionPublishHandler = { _, key, cb ->
            val nowActive = activeInFlight.incrementAndGet()
            maxInFlight.updateAndGet { prev -> maxOf(prev, nowActive) }
            scope.launch {
                delay(15.milliseconds)
                activeInFlight.decrementAndGet()
                cb(Result.success(key))
            }
        }

        val baseTs = 1_765_100_100_000L
        repeat(20) { idx ->
            dao.captureAndEnqueueOutbox(
                TransactionData(
                    capturedByUid = "owner-1",
                    sourceApp = if (idx % 2 == 0) "Paytm" else "PhonePe",
                    amount = 250.0,
                    senderName = "Customer ${idx % 3}",
                    upiRefNumber = "4000000000${10 + idx}",
                    transactionDateIso = "2026-12-26T10:00:00Z",
                    title = "Received ₹250",
                    rawMessage = "Received ₹250",
                    amountMinor = 25_000L,
                    transactionTimestampMillis = baseTs + (idx * 200L),
                    sourceEventKey = "sbn:burst20:$idx",
                ),
                nowMillis = baseTs + (idx * 200L),
                initialSyncStatus = TransactionStatus.SYNC_PENDING,
                enqueueOutbox = true,
            )
        }

        val outcome = concurrentOutbox.drainSync(callerTag = "burst20")
        assertEquals(OutboxSyncManager.DrainOutcome.Complete, outcome)
        assertEquals(20, dao.getAllTransactions(50).count { it.syncStatus == TransactionStatus.SYNC_SYNCED })
        assertTrue(maxInFlight.get() in 1..OutboxSyncManager.MAX_CONCURRENT_PUBLISHES)
    }

    @Test
    fun `3_fifty synthetic events in burst persist drain and report latency percentiles`() = runBlocking {
        PipelineMetrics.clockNanosProvider = System::nanoTime
        val baseTs = 1_765_100_200_000L
        repeat(50) { idx ->
            val startNanos = PipelineMetrics.monotonicNanos()
            PipelineMetrics.recordStage(PipelineStage.CALLBACK_RECEIVED)
            captureCoordinator.captureFromIo(
                TransactionData(
                    sourceApp = "Google Pay",
                    amount = 100.0 + idx,
                    senderName = "Customer $idx",
                    upiRefNumber = null,
                    transactionDateIso = "2026-12-26T10:05:00Z",
                    title = "Received ₹${100 + idx}",
                    rawMessage = "Received ₹${100 + idx} from Customer $idx",
                    amountMinor = (100L + idx) * 100L,
                    transactionTimestampMillis = baseTs,
                    sourceEventKey = "sbn:burst50:$idx",
                    monotonicReceivedNanos = startNanos,
                ),
            )
        }

        val drain = outboxSyncManager.drainSync(callerTag = "burst50")
        assertEquals(OutboxSyncManager.DrainOutcome.Complete, drain)
        assertEquals(50, dao.getAllTransactions(100).count { it.syncStatus == TransactionStatus.SYNC_SYNCED })

        val metrics = PipelineMetrics.snapshot()
        assertEquals(50L, metrics.stageCounts[PipelineStage.LOCAL_COMMITTED])
        assertEquals(50L, metrics.stageCounts[PipelineStage.FIREBASE_ACKED])
        assertEquals(0.0, metrics.failureRates["firebase_publish_failure_rate"] ?: -1.0, 0.0001)
        val commitStats = metrics.latencies[LatencyMetric.CAPTURE_TO_LOCAL_COMMIT]
        val ackStats = metrics.latencies[LatencyMetric.PUBLISH_START_TO_ACK]
        val e2eStats = metrics.latencies[LatencyMetric.CAPTURE_TO_FIREBASE_ACK]
        assertNotNull(commitStats)
        assertNotNull(ackStats)
        assertNotNull(e2eStats)
        assertEquals(50, commitStats?.sampleCount)
        assertEquals(50, e2eStats?.sampleCount)
        assertTrue((commitStats?.p99Ms ?: -1.0) >= (commitStats?.p50Ms ?: 0.0))
        println(
            "PIPELINE_LATENCY_50_BURST commit_p50=${commitStats?.p50Ms}ms commit_p95=${commitStats?.p95Ms}ms commit_p99=${commitStats?.p99Ms}ms " +
                "pub_p50=${ackStats?.p50Ms}ms pub_p95=${ackStats?.p95Ms}ms pub_p99=${ackStats?.p99Ms}ms " +
                "e2e_p50=${e2eStats?.p50Ms}ms e2e_p95=${e2eStats?.p95Ms}ms e2e_p99=${e2eStats?.p99Ms}ms",
        )
    }

    @Test
    fun `4_same amount and payer with distinct references remain distinct`() {
        val t0 = 1_765_100_300_000L
        val utrs = listOf("511122223331", "511122223332", "511122223333")
        utrs.forEachIndexed { idx, utr ->
            captureCoordinator.captureFromIo(
                TransactionData(
                    sourceApp = "Paytm",
                    amount = 500.0,
                    senderName = "Rahul Sharma",
                    upiRefNumber = utr,
                    transactionDateIso = "2026-12-26T10:10:00Z",
                    title = "Payment Received",
                    rawMessage = "Received ₹500 from Rahul Sharma. UTR: $utr",
                    amountMinor = 50_000L,
                    transactionTimestampMillis = t0 + idx,
                ),
            )
        }

        val all = dao.getAllTransactions(10)
        assertEquals(3, all.size)
        assertEquals(utrs.toSet(), all.mapNotNull { it.utr }.toSet())
        assertEquals(3, sharedTransactionRepository.publishedWrites.size)
    }

    @Test
    fun `5_multiple payments without references in same millisecond with identical text are all preserved`() {
        val t0 = 1_765_100_400_000L
        repeat(4) { idx ->
            smsCoordinator.onNotificationReceived(
                packageName = TransactionParser.PKG_PHONEPE,
                sbnKey = "0|com.phonepe.app|${200 + idx}|null|1000",
                postTimeMillis = t0,
                notificationWhenMillis = t0,
                title = "Money Received",
                body = "Received ₹100 from Rahul Sharma",
                sourceEventKey = "sbn:phonepe:${200 + idx}:$t0",
                monotonicReceivedNanos = PipelineMetrics.monotonicNanos(),
            )
        }

        val all = dao.getAllTransactions(10)
        assertEquals(4, all.size)
        assertTrue(all.all { it.amountMinor == 10_000L && it.senderName == "Rahul Sharma" })
        assertEquals(4, sharedTransactionRepository.publishedWrites.size)
    }

    @Test
    fun firstSourceAlertsImmediatelyAndSecondUpdatesTheSamePayment() {
        val t = System.currentTimeMillis()
        val notifications = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        fun sms(time: Long, ref: String) = smsCoordinator.processIncomingSmsFromIo(
            "Rs. 750.00 credited to A/c via UPI from Kiran Patel. $ref", time, "AD-HDFCBK",
        )
        fun app(time: Long, sender: String = "Kiran Patel") {
            val data = TransactionData(
                "Paytm", 750.0, sender, null, "2026", "Payment Received", "Received from $sender",
                amountMinor = 75000L, transactionTimestampMillis = time,
                sourceEventKey = "app:$time", notificationKey = "paytm", notificationWhenMillis = time,
            )
            smsCoordinator.onNotificationPayment(data, time)
        }

        sms(t, "Ref No 611122223333")
        val first = dao.getAllTransactions(10).single()
        assertEquals(1L, PipelineMetrics.snapshot().stageCounts[PipelineStage.ALERT_DISPATCHED])
        assertEquals(1, notifications.allNotifications.size)
        app(t + 150_000)
        val merged = dao.getAllTransactions(10).single()
        assertEquals(first.id, merged.id)
        assertEquals(first.firebaseKey, merged.firebaseKey)
        assertEquals("Paytm", merged.sourceApp)
        assertEquals(1, notifications.allNotifications.size)

        // The same payer pays the same amount again. The first SMS is already consumed.
        app(t + 151_000)
        assertEquals(2, notifications.allNotifications.size)
        val keys = dao.getAllTransactions(10).map { it.firebaseKey }.toSet()
        assertEquals(2, keys.size)
        sms(t + 152_000, "Ref No 611122223334")
        assertEquals(keys, dao.getAllTransactions(10).map { it.firebaseKey }.toSet())
        assertEquals(setOf("611122223333", "611122223334"), dao.getAllTransactions(10).map { it.utr }.toSet())
        assertEquals(2, notifications.allNotifications.size)
        assertEquals(2, dao.getOutboxEntries().size)
        assertEquals(2L, PipelineMetrics.snapshot().stageCounts[PipelineStage.ALERT_DISPATCHED])
    }

    @Test
    fun rejectUnverifiedOrFutureCreditsWithoutBankReferences() {
        val t = System.currentTimeMillis()
        val body = "Rs. 750.00 credited to A/c via UPI from Kiran Patel."
        smsCoordinator.processIncomingSmsFromIo(body, t, "+919876543210")
        smsCoordinator.processIncomingSmsFromIo(body.replace("credited", "will be credited"), t, "AD-HDFCBK")
        smsCoordinator.processIncomingSmsFromIo(body.replace("credited", "not credited"), t, "AD-HDFCBK")
        smsCoordinator.processIncomingSmsFromIo("Rs. 750.00 credited via UPI", t, "AD-HDFCBK")
        assertTrue(dao.getAllTransactions(10).isEmpty())
    }

    @Test
    fun namedUpiCreditsWithoutReferencesReconcileInEitherOrder() {
        val t = System.currentTimeMillis()
        val notifications = Shadows.shadowOf(context.getSystemService(NotificationManager::class.java))
        for (i in 0..1) {
            val time = t + i * 1_000L
            fun sms() = smsCoordinator.processIncomingSmsFromIo(
                "Rs. 750.00 credited to A/c via UPI from Kiran Patel.", time, "AD-HDFCBK",
            )
            fun app() = smsCoordinator.onNotificationPayment(
                TransactionData("Paytm", 750.0, "Kiran Patel", null, "2026", "T", "M",
                    transactionTimestampMillis = time, sourceEventKey = "app:$time",
                    notificationKey = "app", notificationWhenMillis = time),
                time,
            )
            if (i == 0) sms() else app()
            assertEquals(i + 1, notifications.allNotifications.size)
            if (i == 0) app() else sms()
            sms()
            app()
            assertEquals(i + 1, dao.getAllTransactions(10).size)
            assertEquals(i + 1, notifications.allNotifications.size)
        }
    }

    @Test
    fun differentFullNamesSharingFirstNameRemainSeparate() {
        val t = System.currentTimeMillis()
        smsCoordinator.processIncomingSmsFromIo(
            "Rs. 750.00 credited via UPI from Kiran Patel. Ref No 611122223333", t, "AD-HDFCBK",
        )
        smsCoordinator.onNotificationPayment(
            TransactionData("Paytm", 750.0, "Kiran Shah", null, "2026", "T", "M", transactionTimestampMillis = t),
            t,
        )
        assertEquals(2, dao.getAllTransactions(10).size)
    }

    @Test
    fun `6_sms before notification and notification before async sms inbox enrichment both work without second alert`() {
        val t0 = 1_765_100_500_000L
        // Case A: SMS arrives first, then notification arrives.
        smsCoordinator.processIncomingSmsFromIo(
            body = "Rs. 750.00 credited to A/c via UPI from Kiran Patel. Ref No 611122223333",
            timestampMillis = t0,
            senderAddress = "AD-HDFCBK",
        )
        smsCoordinator.onNotificationReceived(
            packageName = TransactionParser.PKG_PAYTM,
            sbnKey = "0|net.one97.paytm|301|null|1000",
            postTimeMillis = t0 + 1_000L,
            notificationWhenMillis = t0 + 1_000L,
            title = "Payment Received",
            body = "Received ₹750 from Kiran",
            sourceEventKey = "sbn:paytm:301:${t0 + 1_000L}",
            monotonicReceivedNanos = PipelineMetrics.monotonicNanos(),
        )
        val caseA = dao.getAllTransactions(10).single()
        assertEquals("Paytm", caseA.sourceApp)
        assertEquals("Kiran Patel", caseA.senderName)
        assertEquals("611122223333", caseA.utr)
        assertEquals(TransactionStatus.CAPTURE_ENRICHED, caseA.captureStatus)

        // Case B: Notification arrives first without UTR, SMS is in inbox for async enrichment.
        outboxSyncManager.nowMillisProvider = { t0 + 20_000L }
        preferencesRepository.setSmsAntiSpoofEnabled(true)
        Shadows.shadowOf(context as Application).grantPermissions(Manifest.permission.READ_SMS)
        val fakeSmsProvider = object : ContentProvider() {
            override fun onCreate(): Boolean = true
            override fun query(
                uri: Uri,
                projection: Array<out String>?,
                selection: String?,
                selectionArgs: Array<out String>?,
                sortOrder: String?,
            ): Cursor {
                return MatrixCursor(
                    arrayOf(Telephony.Sms.ADDRESS, Telephony.Sms.BODY, Telephony.Sms.DATE),
                ).apply {
                    addRow(
                        arrayOf<Any>(
                            "AD-ICICIB",
                            "INR 880.00 credited from Meera Nair UPI Ref 711122223333",
                            t0 + 20_500L,
                        ),
                    )
                }
            }
            override fun getType(uri: Uri): String? = null
            override fun insert(uri: Uri, values: ContentValues?): Uri? = null
            override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
            override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0
        }
        ShadowContentResolver.registerProviderInternal(
            Telephony.Sms.Inbox.CONTENT_URI.authority!!,
            fakeSmsProvider,
        )

        smsCoordinator.onNotificationReceived(
            packageName = TransactionParser.PKG_GPAY_BUSINESS,
            sbnKey = "0|com.google.android.apps.nbu.paisa.merchant|302|null|1000",
            postTimeMillis = t0 + 20_000L,
            notificationWhenMillis = t0 + 20_000L,
            title = "Meera paid ₹880",
            body = "Paid you ₹880",
            sourceEventKey = "sbn:gpay:302:${t0 + 20_000L}",
            monotonicReceivedNanos = PipelineMetrics.monotonicNanos(),
        )

        val rows = dao.getAllTransactions(10)
        assertEquals(2, rows.size)
        val enrichedB = rows.first { it.amountMinor == 88_000L }
        assertEquals("711122223333", enrichedB.utr)
        assertEquals("Meera Nair", enrichedB.senderName)
        assertEquals(TransactionStatus.CAPTURE_ENRICHED, enrichedB.captureStatus)
        assertEquals(2, enrichedB.payloadVersion)
        val writesForB = sharedTransactionRepository.publishedWrites.filter { it.first.id == enrichedB.id }
        assertTrue(writesForB.isNotEmpty())
        val nm = context.getSystemService(NotificationManager::class.java)
        assertEquals(2, Shadows.shadowOf(nm).allNotifications.size)
    }

    @Test
    fun `7_repeated callbacks and group summaries deduplicate while slot reuse captures new payments`() {
        val t0 = 1_765_100_600_000L
        // Repeated OS callback with identical sourceEventKey -> 1 record.
        repeat(3) {
            smsCoordinator.onNotificationReceived(
                packageName = TransactionParser.PKG_PAYTM,
                sbnKey = "0|net.one97.paytm|401|null|1000",
                postTimeMillis = t0,
                notificationWhenMillis = t0,
                title = "Payment Received",
                body = "Received ₹320 from Dev",
                sourceEventKey = "sbn:401:$t0",
                monotonicReceivedNanos = PipelineMetrics.monotonicNanos(),
            )
        }
        assertEquals(1, dao.getAllTransactions(10).size)

        // In-place notification update on same (notificationKey, notificationWhen) adding UTR -> still 1 record.
        smsCoordinator.onNotificationReceived(
            packageName = TransactionParser.PKG_PAYTM,
            sbnKey = "0|net.one97.paytm|401|null|1000",
            postTimeMillis = t0 + 300L,
            notificationWhenMillis = t0,
            title = "Payment Received",
            body = "Received ₹320 from Dev. UTR: 811122223333",
            sourceEventKey = "sbn:401:${t0 + 300L}:utr",
            monotonicReceivedNanos = PipelineMetrics.monotonicNanos(),
        )
        val afterUpdate = dao.getAllTransactions(10)
        assertEquals(1, afterUpdate.size)
        assertEquals("811122223333", afterUpdate[0].utr)

        // App reuses same sbnKey for a brand-new payment (new postTime & new notificationWhen) -> 2 records.
        smsCoordinator.onNotificationReceived(
            packageName = TransactionParser.PKG_PAYTM,
            sbnKey = "0|net.one97.paytm|401|null|1000",
            postTimeMillis = t0 + 1_000L,
            notificationWhenMillis = t0 + 1_000L,
            title = "Payment Received",
            body = "Received ₹320 from Dev",
            sourceEventKey = "sbn:401:${t0 + 1_000L}",
            monotonicReceivedNanos = PipelineMetrics.monotonicNanos(),
        )
        assertEquals(2, dao.getAllTransactions(10).size)

        // Group summary and ongoing notifications via PaytmNotificationListener are ignored.
        val listener = PaytmNotificationListener().apply {
            preferencesRepository = this@SimultaneousPaymentsAndOutboxTest.preferencesRepository
            smsEnrichmentCoordinator = smsCoordinator
        }
        val summaryNotif = Notification.Builder(context, "ch")
            .setContentTitle("2 payments received")
            .setContentText("Received ₹320 from Dev")
            .setGroupSummary(true)
            .build()
        val sbn = mockk<StatusBarNotification>(relaxed = true)
        every { sbn.packageName } returns TransactionParser.PKG_PAYTM
        every { sbn.notification } returns summaryNotif
        every { sbn.postTime } returns t0 + 2_000L
        listener.onNotificationPosted(sbn)
        assertEquals(2, dao.getAllTransactions(10).size)
    }

    @Test
    fun `8_concurrent insert and reconciliation races preserve every distinct payment`() = runBlocking {
        val baseTs = 1_765_100_700_000L
        val jobs = (0 until 8).map { idx ->
            async(Dispatchers.IO) {
                captureCoordinator.captureFromIo(
                    TransactionData(
                        sourceApp = "Paytm",
                        amount = 150.0,
                        senderName = "Concurrent User $idx",
                        upiRefNumber = "9000000000${10 + idx}",
                        transactionDateIso = "2026-12-26T10:15:00Z",
                        title = "Received ₹150",
                        rawMessage = "Received ₹150 from Concurrent User $idx",
                        amountMinor = 15_000L,
                        transactionTimestampMillis = baseTs + idx,
                        sourceEventKey = "sbn:conc:$idx",
                    ),
                )
            }
        }
        jobs.awaitAll()
        assertEquals(8, dao.getAllTransactions(20).size)
    }

    @Test
    fun `9_network failure during burst retains outbox and flushes on reconnect`() = runBlocking {
        val now = 1_765_100_800_000L
        var clock = now
        outboxSyncManager.nowMillisProvider = { clock }
        sharedTransactionRepository.nextPublishResult = Result.failure(IOException("Connection reset"))

        repeat(6) { idx ->
            dao.captureAndEnqueueOutbox(
                TransactionData(
                    capturedByUid = "owner-1",
                    sourceApp = "Paytm",
                    amount = 110.0 + idx,
                    senderName = "Offline Payer $idx",
                    upiRefNumber = null,
                    transactionDateIso = "2026-12-26T10:20:00Z",
                    title = "Received ₹${110 + idx}",
                    rawMessage = "Received ₹${110 + idx}",
                    amountMinor = (110L + idx) * 100L,
                    transactionTimestampMillis = now + idx,
                    sourceEventKey = "sbn:off:$idx",
                ),
                nowMillis = now + idx,
                initialSyncStatus = TransactionStatus.SYNC_PENDING,
                enqueueOutbox = true,
            )
        }

        val failedDrain = outboxSyncManager.drainSync(callerTag = "offline_burst")
        assertTrue(failedDrain is OutboxSyncManager.DrainOutcome.RetryNeeded)
        assertEquals(6, dao.getOutboxEntries().count { it.syncStatus == OutboxSyncStatus.FAILED_TRANSIENT })

        // Network returns: reset backoff and flush cleanly.
        sharedTransactionRepository.nextPublishResult = null
        clock += 500L
        dao.resetTransientBackoffForOnlineRetry("owner-1", clock)
        val recoveredDrain = outboxSyncManager.drainSync(callerTag = "online_burst")
        assertEquals(OutboxSyncManager.DrainOutcome.Complete, recoveredDrain)
        assertEquals(6, dao.getAllTransactions(20).count { it.syncStatus == TransactionStatus.SYNC_SYNCED })
    }

    @Test
    fun `10_process death after local commit recovers via worker on fresh instance`() = runTest(testDispatcher) {
        val now = 1_765_100_900_000L
        dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = "owner-1",
                sourceApp = "PhonePe",
                amount = 640.0,
                senderName = "Restart Payer",
                upiRefNumber = "444333222111",
                transactionDateIso = "2026-12-26T10:25:00Z",
                title = "Received ₹640",
                rawMessage = "Received ₹640",
                amountMinor = 64_000L,
                transactionTimestampMillis = now,
                sourceEventKey = "sbn:restart:1",
            ),
            nowMillis = now,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
            enqueueOutbox = true,
        )

        // Simulate new OS process with a brand new OutboxSyncManager opening the same DB.
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val newProcessOutbox = OutboxSyncManager(
            context = context,
            transactionDao = TransactionDao(helper),
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            authRepository = authRepository,
            preferencesRepository = preferencesRepository,
            firebaseClients = firebaseClients,
            ioDispatcher = dispatcher,
            appScope = CoroutineScope(SupervisorJob() + dispatcher),
        ).apply { networkCheckOverride = { true } }

        val res = FirebaseSyncWorker.executeWorkerSync(
            preferencesRepository = preferencesRepository,
            authRepository = authRepository,
            outboxSyncManager = newProcessOutbox,
        )
        assertEquals(ListenableWorker.Result.success(), res)
        assertEquals(TransactionStatus.SYNC_SYNCED, dao.getAllTransactions(10).single().syncStatus)
    }

    @Test
    fun `11_process death after remote write before ack recovers without duplicate alert and respects version fencing`() = runTest(testDispatcher) {
        val now = 1_765_101_000_000L
        val persist = dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = "owner-1",
                sourceApp = "Paytm",
                amount = 330.0,
                senderName = "Crash Payer",
                upiRefNumber = null,
                transactionDateIso = "2026-12-26T10:30:00Z",
                title = "Received ₹330",
                rawMessage = "Received ₹330",
                amountMinor = 33_000L,
                transactionTimestampMillis = now,
                sourceEventKey = "sbn:crash:1",
            ),
            nowMillis = now,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
            enqueueOutbox = true,
        )

        // Dead process claimed the item (IN_FLIGHT) and crashed after remote write before local ACK.
        val deadClaim = dao.claimOutboxBatch(
            accountUid = "owner-1",
            maxCount = 1,
            leaseOwner = "proc:deadproc99:imm:0:1",
            currentProcessPrefix = "proc:deadproc99:",
            nowMillis = now,
        )
        assertEquals(1, deadClaim.size)

        // Fresh process starts up: recovers dead lease immediately and syncs idempotently.
        val recoveredRes = outboxSyncManager.drainSync(callerTag = "recover")
        assertEquals(OutboxSyncManager.DrainOutcome.Complete, recoveredRes)
        assertEquals(1, sharedTransactionRepository.publishedWrites.size)
        assertEquals(TransactionStatus.SYNC_SYNCED, dao.getTransactionById(persist.record.id)?.syncStatus)

        // Version fencing: v1 claimed in-flight, enriched to v2 before ACK -> stays PENDING for v2 publish.
        val persist2 = dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = "owner-1",
                sourceApp = "Paytm",
                amount = 440.0,
                senderName = "Fence Payer",
                upiRefNumber = null,
                transactionDateIso = "2026-12-26T10:31:00Z",
                title = "Received ₹440",
                rawMessage = "Received ₹440",
                amountMinor = 44_000L,
                transactionTimestampMillis = now + 10_000L,
                sourceEventKey = "sbn:fence:1",
            ),
            nowMillis = now + 10_000L,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
            enqueueOutbox = true,
        )
        val v1Claim = dao.claimOutboxBatch(
            accountUid = "owner-1",
            maxCount = 1,
            leaseOwner = "proc:cur:imm:0:1",
            currentProcessPrefix = "proc:cur:",
            nowMillis = now + 10_000L,
        ).single()
        assertEquals(1, v1Claim.outbox.payloadVersion)

        dao.applyAsyncEnrichment(
            recordId = persist2.record.id,
            utr = "912345678901",
            smsSenderName = "Fence Payer Full",
            enqueueOutbox = true,
            nowMillis = now + 11_000L,
        )

        val fullySynced = dao.completeOutboxSuccess(
            eventId = v1Claim.outbox.eventId,
            leaseOwner = "proc:cur:imm:0:1",
            publishedVersion = 1,
            firebaseKey = v1Claim.outbox.firebaseKey,
            nowMillis = now + 12_000L,
        )
        assertFalse(fullySynced)
        assertEquals(OutboxSyncStatus.PENDING, dao.getOutboxEntryForTransaction(persist2.record.id)?.syncStatus)
        assertEquals(2, dao.getOutboxEntryForTransaction(persist2.record.id)?.payloadVersion)

        outboxSyncManager.drainSync(callerTag = "v2_drain")
        assertEquals(OutboxSyncStatus.SYNCED, dao.getOutboxEntryForTransaction(persist2.record.id)?.syncStatus)
    }

    @Test
    fun `12_13_immediate publisher worker overlap and slow payment isolation`() = runBlocking {
        val now = 1_765_101_100_000L
        val dispatcher = Dispatchers.IO
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val concurrentOutbox = OutboxSyncManager(
            context = context,
            transactionDao = dao,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            authRepository = authRepository,
            preferencesRepository = preferencesRepository,
            firebaseClients = firebaseClients,
            ioDispatcher = dispatcher,
            appScope = scope,
        ).apply { networkCheckOverride = { true } }

        val slowGate = CompletableDeferred<Unit>()
        val slowStarted = CompletableDeferred<Unit>()
        val completedKeys = CopyOnWriteArrayList<String>()
        sharedTransactionRepository.transactionPublishHandler = { record, key, cb ->
            if (record.amountMinor == 10_000L) {
                slowStarted.complete(Unit)
                scope.launch {
                    slowGate.await()
                    completedKeys.add(record.id)
                    cb(Result.success(key))
                }
            } else {
                completedKeys.add(record.id)
                cb(Result.success(key))
            }
        }

        val slowTx = dao.captureAndEnqueueOutbox(
            TransactionData("Paytm", 100.0, "Slow", null, "2026", "T", "M1", amountMinor = 10_000L, transactionTimestampMillis = now, sourceEventKey = "s1", capturedByUid = "owner-1"),
            nowMillis = now, initialSyncStatus = TransactionStatus.SYNC_PENDING, enqueueOutbox = true,
        ).record
        val fastTx = dao.captureAndEnqueueOutbox(
            TransactionData("Paytm", 200.0, "Fast", null, "2026", "T", "M2", amountMinor = 20_000L, transactionTimestampMillis = now + 10L, sourceEventKey = "s2", capturedByUid = "owner-1"),
            nowMillis = now + 10L, initialSyncStatus = TransactionStatus.SYNC_PENDING, enqueueOutbox = true,
        ).record

        // Immediate publisher claims slowTx and blocks on slowGate; meanwhile fastTx is picked up concurrently,
        // and overlapping worker cannot double-claim slowTx.
        val immJob = scope.launch { concurrentOutbox.drainSync(callerTag = "imm") }
        slowStarted.await()
        val wrkOutcome = concurrentOutbox.drainSync(callerTag = "wrk")
        assertTrue(wrkOutcome is OutboxSyncManager.DrainOutcome.RetryNeeded)
        assertTrue(fastTx.id in completedKeys)
        assertFalse(slowTx.id in completedKeys)

        slowGate.complete(Unit)
        immJob.join()
        assertTrue(slowTx.id in completedKeys)
        assertEquals(1, sharedTransactionRepository.publishedWrites.count { it.first.id == slowTx.id })
        assertEquals(OutboxSyncManager.DrainOutcome.Complete, concurrentOutbox.drainSync(callerTag = "final"))
    }

    @Test
    fun `14_15_multi device incremental delivery reconnect catchup and no duplicate alerts`() = runTest(testDispatcher) {
        val viewerPrefs = FakePreferencesRepository(
            deviceId = "dev-viewer",
            deviceName = "Cashier Tablet",
            pairedRole = "VIEWER",
            pairedOwnerUid = "owner-1",
        ).apply {
            setPaymentAlertsEnabled(true)
            setSoundboxEnabled(false)
        }
        val baseNow = 1_765_101_200_000L
        val viewerNotifier = PaymentAlertNotifier(context, viewerPrefs).apply {
            nowMillisProvider = { baseNow }
            resetBaseline()
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val coordinatorScope = CoroutineScope(SupervisorJob() + dispatcher)
        val arrivals = mutableListOf<String>()
        coordinatorScope.launch { viewerNotifier.paymentArrivals.collect { arrivals.add(it) } }
        val coordinator = DefaultEcosystemCoordinator(
            context = context,
            authRepository = FakeAuthRepository(ownerAuthenticated = false, ownerUid = "owner-1"),
            deviceRepository = FakeDeviceRepository(),
            sharedTransactionRepository = sharedTransactionRepository,
            transactionRepository = transactionRepository,
            preferencesRepository = viewerPrefs,
            appUpdateRepository = mockk(relaxed = true),
            alertNotifier = viewerNotifier,
            firebaseClients = firebaseClients,
            outboxSyncManager = outboxSyncManager,
            computeDispatcher = dispatcher,
            appScope = coordinatorScope,
        )
        coordinator.startIfNeeded()

        val nm = context.getSystemService(NotificationManager::class.java)
        nm.cancelAll()

        // 1. Initial history SnapshotLoaded (5 historical items) -> 0 alerts dispatched.
        val history = (1..5).map { i ->
            SharedTransactionItem(
                key = "tx_hist_$i",
                amount = 100.0 * i,
                senderName = "Hist $i",
                sourceApp = "Paytm",
                upiRefNumber = "10000000000$i",
                status = TransactionStatus.SYNC_SYNCED,
                createdAt = baseNow - 600_000L + i,
                deviceName = "Relay 1",
                deviceId = "dev-relay-1",
            )
        }
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.SnapshotLoaded(history))
        assertEquals(0, Shadows.shadowOf(nm).allNotifications.size)

        // 2. Two paired relay devices send simultaneous transaction events (deduped on re-emit).
        val relay1Item = SharedTransactionItem(
            key = "tx_r1_1", amount = 250.0, senderName = "Asha", sourceApp = "Paytm",
            upiRefNumber = "200000000001", status = TransactionStatus.SYNC_SYNCED,
            createdAt = baseNow + 1_000L, deviceName = "Relay 1", deviceId = "dev-relay-1",
        )
        val relay2Item = SharedTransactionItem(
            key = "tx_r2_1", amount = 250.0, senderName = "Asha", sourceApp = "PhonePe",
            upiRefNumber = "200000000002", status = TransactionStatus.SYNC_SYNCED,
            createdAt = baseNow + 1_000L, deviceName = "Relay 2", deviceId = "dev-relay-2",
        )
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.Added(relay1Item))
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.Added(relay1Item)) // must not double-alert!
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.Added(relay2Item))

        // Enrichment change event must not re-announce.
        sharedTransactionRepository.sharedEventsFlow.emit(
            RemoteFeedEvent.Changed(relay1Item.copy(senderName = "Asha Devi", captureStatus = TransactionStatus.CAPTURE_ENRICHED)),
        )
        assertEquals(2, Shadows.shadowOf(nm).allNotifications.size)

        // 3. Reconnect SnapshotLoaded brings 2 missed recent payments + old history -> only 2 new ones alert!
        val missed1 = SharedTransactionItem(
            key = "tx_missed_1", amount = 90.0, senderName = "Vikram", sourceApp = "GPay",
            upiRefNumber = "300000000001", status = TransactionStatus.SYNC_SYNCED,
            createdAt = baseNow + 2_000L, deviceName = "Relay 1", deviceId = "dev-relay-1",
        )
        val missed2 = SharedTransactionItem(
            key = "tx_missed_2", amount = 180.0, senderName = "Pooja", sourceApp = "Paytm",
            upiRefNumber = "300000000002", status = TransactionStatus.SYNC_SYNCED,
            createdAt = baseNow + 3_000L, deviceName = "Relay 2", deviceId = "dev-relay-2",
        )
        sharedTransactionRepository.sharedEventsFlow.emit(
            RemoteFeedEvent.SnapshotLoaded(history + listOf(relay1Item, relay2Item, missed1, missed2)),
        )
        assertEquals(4, Shadows.shadowOf(nm).allNotifications.size)
        assertEquals(9, coordinator.snapshot.value.mergedTransactions.size)
        assertEquals(listOf("shared_tx_r1_1", "shared_tx_r2_1", "shared_tx_missed_2"), arrivals)
        coordinatorScope.cancel()
        viewerNotifier.shutdown()
    }

    @Test
    fun `16_tts queues fifo with QUEUE_ADD preserves pre-init items and summarizes large bursts`() {
        preferencesRepository.setSoundboxEnabled(true)
        val ttsNotifier = PaymentAlertNotifier(context, preferencesRepository)

        // Before TTS is ready, 3 payments arrive -> all 3 preserved in FIFO pending queue (not overwritten!).
        repeat(3) { idx ->
            ttsNotifier.onLocalPaymentCaptured(
                com.codily.payhook.domain.model.TransactionRecord(
                    id = "pre_$idx",
                    amountMinor = (100L + idx) * 100L,
                    senderName = "Payer $idx",
                    sourceApp = "Paytm",
                    transactionTimestamp = 10_000L + idx,
                ),
            )
        }
        val queuedBeforeInit = ttsNotifier.getPendingSpeechQueueSnapshot()
        assertEquals(3, queuedBeforeInit.size)
        assertTrue(queuedBeforeInit[0].contains("one hundred"))
        assertTrue(queuedBeforeInit[2].contains("one hundred two"))

        // With active TTS sink: verify QUEUE_ADD mode and burst summary above 8 items in one batch.
        val spokenEvents = mutableListOf<Pair<String, Int>>()
        ttsNotifier.speechTestSink = { utterance, queueMode, _ ->
            spokenEvents.add(utterance to queueMode)
        }
        val now = 1_765_101_300_000L
        ttsNotifier.nowMillisProvider = { now }
        ttsNotifier.resetBaseline()
        ttsNotifier.onSharedFeedEvent(RemoteFeedEvent.SnapshotLoaded(emptyList()))

        val burst10 = (1..10).map { i ->
            SharedTransactionItem(
                key = "burst_tts_$i",
                amount = 50.0,
                senderName = "Buyer $i",
                sourceApp = "Paytm",
                upiRefNumber = "50000000000$i",
                status = TransactionStatus.SYNC_SYNCED,
                createdAt = now + i,
                deviceId = "dev-other",
            )
        }
        ttsNotifier.onSharedFeedEvent(RemoteFeedEvent.SnapshotLoaded(burst10))
        assertEquals(1, spokenEvents.size)
        assertEquals(TextToSpeech.QUEUE_ADD, spokenEvents[0].second)
        assertTrue(spokenEvents[0].first.contains("Received 10 payments totaling five hundred rupees"))
        ttsNotifier.shutdown()
    }

    @Test
    fun `17_permission denied marks permanent failure and revoked device clears pairing`() = runTest(testDispatcher) {
        val now = 1_765_101_400_000L
        val persist = dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = "owner-1",
                sourceApp = "Paytm",
                amount = 500.0,
                senderName = "Perm Payer",
                upiRefNumber = "666777888999",
                transactionDateIso = "2026-12-26T10:40:00Z",
                title = "Received ₹500",
                rawMessage = "Received ₹500",
                amountMinor = 50_000L,
                transactionTimestampMillis = now,
                sourceEventKey = "sbn:perm:1",
            ),
            nowMillis = now,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
            enqueueOutbox = true,
        )
        sharedTransactionRepository.nextPublishResult = Result.failure(DatabaseException("Permission denied"))
        val outcome = outboxSyncManager.drainSync(callerTag = "perm")
        // Permanent failure does NOT return RetryNeeded (no infinite retry loop).
        assertEquals(OutboxSyncManager.DrainOutcome.Complete, outcome)
        val outboxRow = dao.getOutboxEntryForTransaction(persist.record.id)
        assertEquals(OutboxSyncStatus.FAILED_PERMANENT, outboxRow?.syncStatus)
        assertEquals(TransactionStatus.SYNC_FAILED, dao.getTransactionById(persist.record.id)?.syncStatus)

        // Revoked device clears local pairing and emits revocation event.
        val relayPrefs = FakePreferencesRepository(
            deviceId = "dev-relay-revoked",
            pairedRole = "RELAY",
            pairedOwnerUid = "owner-1",
        )
        val devicesFlow = MutableStateFlow<List<ConnectedDeviceItem>>(emptyList())
        val fakeDevRepo = object : com.codily.payhook.domain.device.DeviceRepository by FakeDeviceRepository() {
            override fun observeDevices() = devicesFlow
        }
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val coordinatorScope = CoroutineScope(SupervisorJob() + dispatcher)
        val baseAuth = FakeAuthRepository(ownerAuthenticated = false, ownerUid = "owner-1")
        val relayAuth = object : com.codily.payhook.domain.auth.AuthRepository by baseAuth {
            override fun disconnectPairedStore(onComplete: () -> Unit) {
                relayPrefs.clearPairing()
                baseAuth.disconnectPairedStore(onComplete)
            }
        }
        val coordinator = DefaultEcosystemCoordinator(
            context = context,
            authRepository = relayAuth,
            deviceRepository = fakeDevRepo,
            sharedTransactionRepository = sharedTransactionRepository,
            transactionRepository = transactionRepository,
            preferencesRepository = relayPrefs,
            appUpdateRepository = mockk(relaxed = true),
            alertNotifier = alertNotifier,
            firebaseClients = firebaseClients,
            outboxSyncManager = outboxSyncManager,
            computeDispatcher = dispatcher,
            appScope = coordinatorScope,
        )
        coordinator.startIfNeeded()
        val revDeferred = async { coordinator.revocationEvents.first() }
        runCurrent()
        devicesFlow.value = listOf(
            ConnectedDeviceItem(
                deviceId = "dev-relay-revoked",
                deviceName = "Cashier",
                model = "Pixel",
                role = "RELAY",
                status = "REVOKED",
                ownerUid = "owner-1",
            ),
        )
        revDeferred.await()
        assertFalse(relayPrefs.isPairedUserDevice())
        coordinatorScope.cancel()
    }

    @Test
    fun v11UpgradePreservesPaymentIdentityWithoutGuessingAccount() {
        val name = "previous_$dbName"
        try {
            SQLiteDatabase.openOrCreateDatabase(context.getDatabasePath(name), null).use { old ->
                old.version = 11
                old.execSQL(
                    """
                    CREATE TABLE transactions (
                        id TEXT PRIMARY KEY, amount_minor INTEGER, currency TEXT, sender_name TEXT,
                        source_app TEXT, upi_reference TEXT, utr TEXT, notification_title TEXT,
                        notification_text TEXT, transaction_timestamp INTEGER, capture_status TEXT,
                        sync_status TEXT, device_name TEXT, device_id TEXT, firebase_key TEXT,
                        created_at INTEGER, updated_at INTEGER, source_event_key TEXT,
                        notification_key TEXT, notification_when INTEGER, payload_version INTEGER
                    )
                    """.trimIndent(),
                )
                old.execSQL(
                    """
                    INSERT INTO transactions (id, amount_minor, source_app, transaction_timestamp,
                        capture_status, sync_status, device_id, firebase_key, payload_version)
                    VALUES ('prior', 10000, 'SMS', 1234, 'CAPTURED', 'SYNCED', 'old', 'original-key', 2)
                    """.trimIndent(),
                )
            }
            PayHookDatabaseHelper.createForTest(context, name, currentDeviceId = "new").use { upgraded ->
                val row = TransactionDao(upgraded).getAllTransactions(10).single()
                assertEquals("prior", row.id)
                assertEquals("old", row.deviceId)
                assertEquals("original-key", row.firebaseKey)
                assertEquals(null, row.capturedByUid)
                assertEquals(null, row.capturedByEmail)
            }
        } finally {
            context.deleteDatabase(name)
        }
    }

    @Test
    fun `18_database migration from v9 and v10 to v12 normalizes IDs firebase keys drops live alert and backfills outbox`() = runTest(testDispatcher) {
        val v9DbName = "v9_upgrade_${dbSeq.incrementAndGet()}.db"
        val v9File = context.getDatabasePath(v9DbName)
        v9File.parentFile?.mkdirs()
        val v10DbName = "v10_upgrade_${dbSeq.incrementAndGet()}.db"
        val v10File = context.getDatabasePath(v10DbName)
        v10File.parentFile?.mkdirs()
        try {
            SQLiteDatabase.openOrCreateDatabase(v9File, null).use { v9Db ->
                v9Db.version = 9
                v9Db.execSQL(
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
                        capture_status TEXT NOT NULL,
                        sync_status TEXT NOT NULL,
                        device_name TEXT,
                        device_id TEXT,
                        firebase_key TEXT,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                v9Db.execSQL(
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
                fun insertV9Row(
                    id: String,
                    ts: Long,
                    deviceId: String,
                    firebaseKey: String,
                    syncStatus: String,
                    captureStatus: String,
                ) {
                    val cv = ContentValues().apply {
                        put("id", id)
                        put("amount_minor", 25_000L)
                        put("currency", "INR")
                        put("sender_name", "V9 Payer $id")
                        put("source_app", "Paytm")
                        put("utr", "99988877766$id")
                        put("transaction_timestamp", ts)
                        put("capture_status", captureStatus)
                        put("sync_status", syncStatus)
                        put("device_name", "Old Phone")
                        put("device_id", deviceId)
                        put("firebase_key", firebaseKey)
                        put("created_at", ts)
                        put("updated_at", ts)
                    }
                    v9Db.insertOrThrow("transactions", null, cv)
                }
                insertV9Row("1", 1_765_000_000_000L, "dev-old", "tx_1765000000000_dev-old_1", TransactionStatus.SYNC_PENDING, TransactionStatus.CAPTURE_CAPTURED)
                insertV9Row("2", 1_765_000_001_000L, "dev-old", "tx_1765000001000_dev-old_2", TransactionStatus.SYNC_FAILED, TransactionStatus.CAPTURE_CAPTURED)
                insertV9Row("6", 1_796_361_851_881L, "DEV-8F9FB6D6C4", "tx_1796361851881_DEV-8F9FB6D6C4_6", "SENT", TransactionStatus.CAPTURE_CAPTURED)
                insertV9Row("tx_cc05a2a404564ee4", 1_797_433_536_000L, "DEV-8F9FB6D6C4", "tx_1797433536000_DEV-8F9FB6D6C4_tx_cc05a2a404564ee4", TransactionStatus.SYNC_SYNCED, TransactionStatus.CAPTURE_CAPTURED)
                insertV9Row("4", 1_765_000_002_000L, "dev-old", "tx_1765000002000_dev-old_4", TransactionStatus.SYNC_PENDING, TransactionStatus.CAPTURE_UNMATCHED)
            }

            PayHookDatabaseHelper.createForTest(context, v9DbName, currentDeviceId = "DEV-A37AB42D3E").use { upgradedHelper ->
                val upgradedDao = TransactionDao(upgradedHelper)
                val all = upgradedDao.getAllTransactions(10)
                assertEquals(5, all.size)

                // Row "6" matches exact RTDB SHA-256 normalization & SENT -> SYNCED.
                val migrated6 = upgradedDao.getTransactionById("tx_638a14edc2da82d6")
                assertNotNull(migrated6)
                assertEquals("DEV-8F9FB6D6C4", migrated6?.deviceId)
                assertEquals(null, migrated6?.capturedByUid)
                assertEquals("tx_1796361851881_DEV-8F9FB6D6C4_tx_638a14edc2da82d6", migrated6?.firebaseKey)
                assertEquals(TransactionStatus.SYNC_SYNCED, migrated6?.syncStatus)

                // Existing normalized IDs retain the original device and key across installations.
                val keptHex = upgradedDao.getTransactionById("tx_cc05a2a404564ee4")
                assertNotNull(keptHex)
                assertEquals("DEV-8F9FB6D6C4", keptHex?.deviceId)
                assertEquals("tx_1797433536000_DEV-8F9FB6D6C4_tx_cc05a2a404564ee4", keptHex?.firebaseKey)

                val outboxEntries = upgradedDao.getOutboxEntries()
                assertEquals(2, outboxEntries.size) // Only rows 1 & 2 (pending/failed & syncable)
                assertTrue(outboxEntries.all { it.transactionId.matches(Regex("^tx_[0-9a-f]{16}$")) })
                val unmatched = all.first { it.captureStatus == TransactionStatus.CAPTURE_UNMATCHED }
                assertTrue(unmatched.id.matches(Regex("^tx_[0-9a-f]{16}$")))

                val dispatcher = UnconfinedTestDispatcher(testScheduler)
                val upgradedOutbox = OutboxSyncManager(
                    context = context,
                    transactionDao = upgradedDao,
                    transactionRepository = transactionRepository,
                    sharedTransactionRepository = sharedTransactionRepository,
                    authRepository = authRepository,
                    preferencesRepository = preferencesRepository,
                    firebaseClients = firebaseClients,
                    ioDispatcher = dispatcher,
                    appScope = CoroutineScope(SupervisorJob() + dispatcher),
                ).apply { networkCheckOverride = { true } }

                assertEquals(OutboxSyncManager.DrainOutcome.Complete, upgradedOutbox.drainSync("mig"))
                // Legacy payments have no capturing account. A new login cannot adopt them.
                assertTrue(sharedTransactionRepository.publishedWrites.isEmpty())
                assertEquals(outboxEntries, upgradedDao.getOutboxEntries())
                assertEquals(all, upgradedDao.getAllTransactions(10))
            }

            // Also verify v10 -> v11 rebuilds sync_outbox without include_live_alert and updates existing outbox keys.
            SQLiteDatabase.openOrCreateDatabase(v10File, null).use { v10Db ->
                v10Db.version = 10
                PayHookDatabaseHelper.createTransactionsTable(v10Db, PayHookDatabaseHelper.TABLE_TRANSACTIONS)
                PayHookDatabaseHelper.createMerchantProfileTable(v10Db)
                v10Db.execSQL(
                    """
                    CREATE TABLE sync_outbox (
                        event_id TEXT PRIMARY KEY,
                        transaction_id TEXT NOT NULL UNIQUE,
                        firebase_key TEXT NOT NULL,
                        sync_status TEXT NOT NULL,
                        payload_version INTEGER NOT NULL,
                        synced_version INTEGER NOT NULL,
                        include_live_alert INTEGER NOT NULL DEFAULT 1,
                        retry_count INTEGER NOT NULL,
                        next_attempt_at INTEGER NOT NULL,
                        lease_owner TEXT,
                        lease_expires_at INTEGER NOT NULL,
                        last_error_category TEXT,
                        created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL
                    )
                    """.trimIndent(),
                )
                v10Db.execSQL(
                    """
                    INSERT INTO transactions (
                        id, amount_minor, currency, sender_name, source_app, transaction_timestamp,
                        capture_status, sync_status, device_name, device_id, firebase_key, created_at, updated_at, payload_version
                    ) VALUES (
                        '6', 25000, 'INR', 'Payer', 'Paytm', 1796361851881,
                        'CAPTURED', 'PENDING', 'Old Phone', 'DEV-8F9FB6D6C4', 'tx_1796361851881_DEV-8F9FB6D6C4_6',
                        1796361851881, 1796361851881, 1
                    )
                    """.trimIndent(),
                )
                v10Db.execSQL(
                    """
                    INSERT INTO sync_outbox (
                        event_id, transaction_id, firebase_key, sync_status, payload_version, synced_version,
                        include_live_alert, retry_count, next_attempt_at, lease_owner, lease_expires_at,
                        last_error_category, created_at, updated_at
                    ) VALUES (
                        'evt_6', '6', 'tx_1796361851881_DEV-8F9FB6D6C4_6', 'PENDING', 1, 0,
                        1, 0, 0, NULL, 0, NULL, 1796361851881, 1796361851881
                    )
                    """.trimIndent(),
                )
            }

            PayHookDatabaseHelper.createForTest(context, v10DbName, currentDeviceId = "DEV-A37AB42D3E").use { helper11 ->
                val cols = PayHookDatabaseHelper.readColumnNames(helper11.readableDatabase, PayHookDatabaseHelper.TABLE_SYNC_OUTBOX)
                assertFalse("include_live_alert" in cols)
                val outbox = TransactionDao(helper11).getOutboxEntries()
                assertEquals(1, outbox.size)
                assertEquals("tx_638a14edc2da82d6", outbox.single().transactionId)
                assertEquals("evt_tx_638a14edc2da82d6", outbox.single().eventId)
                assertEquals("tx_1796361851881_DEV-8F9FB6D6C4_tx_638a14edc2da82d6", outbox.single().firebaseKey)
            }
        } finally {
            context.deleteDatabase(v9DbName)
            context.deleteDatabase(v10DbName)
        }
    }

    private fun captureOffline(idx: Int, status: String = TransactionStatus.SYNC_PENDING, uid: String? = "owner-1") {
        val now = 1_765_100_800_000L + idx
        dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = uid,
                sourceApp = "Paytm",
                amount = 110.0 + idx,
                senderName = "Offline Payer $idx",
                upiRefNumber = null,
                transactionDateIso = "2026-12-26T10:20:00Z",
                title = "Received payment",
                rawMessage = "Received payment",
                amountMinor = (110L + idx) * 100L,
                transactionTimestampMillis = now,
                sourceEventKey = "sbn:off:$idx",
            ),
            nowMillis = now,
            initialSyncStatus = status,
            enqueueOutbox = status == TransactionStatus.SYNC_PENDING,
        )
    }

    @Test
    fun sameStoreDrainLeavesOtherAccountsAndLegacyPaymentsUntouched() = runBlocking {
        captureOffline(0, uid = "relay")
        captureOffline(1, uid = null)
        captureOffline(2)
        assertEquals(OutboxSyncManager.DrainOutcome.Complete, outboxSyncManager.drainSync())
        assertEquals(listOf("owner-1"), sharedTransactionRepository.publishedWrites.map { it.first.capturedByUid })
        assertFalse(dao.hasPendingOrRetryableOutboxWork("owner-1"))
        assertEquals(null, dao.nextScheduledOutboxAttemptAt("owner-1"))
        assertTrue(dao.hasPendingOrRetryableOutboxWork("relay"))
        val claim = dao.claimOutboxBatch("relay", 10, "relay:1", "relay:").single()
        assertEquals("relay", claim.record.capturedByUid)
        assertEquals(0, claim.outbox.retryCount)
    }

    @Test
    fun reviewOwnerChange() = runBlocking {
        captureOffline(0)
        assertEquals("owner-1", authRepository.getActiveEcosystemOwnerUid())
        preferencesRepository.setSharedFeedPublishEnabled(false)
        authRepository.signOutOwner()
        authRepository.signIn("second@example.test", "test", false, joiningTeam = false) {}
        preferencesRepository.setSharedFeedPublishEnabled(true)
        assertEquals("owner-uid-1", authRepository.getActiveEcosystemOwnerUid())
        outboxSyncManager.drainSync()
        assertTrue(sharedTransactionRepository.publishedWrites.isEmpty())
        assertTrue(dao.getAllTransactions().isEmpty())
        assertEquals(1, dao.forOwner("owner-1").getOutboxEntries().size)
    }

    @Test
    fun reviewLateBatchAck() {
        captureOffline(0)
        val old = dao.getPendingSyncBatch(100).single()
        val enriched = requireNotNull(dao.applyAsyncEnrichment(old.id, "123456789012", null, true))
        assertTrue(enriched.record.payloadVersion > old.payloadVersion)
        dao.markSyncedBatch(listOf(Triple(old.id, sharedTransactionRepository.buildTransactionKey(old), old.payloadVersion)))
        assertEquals(1, dao.claimOutboxBatch("owner-1", 1, "test:1", "test:").size)
    }

    @Test
    fun `manual sync queues every eligible local payment beyond both old limits`() = runTest(testDispatcher) {
        repeat(205) { captureOffline(it, TransactionStatus.SYNC_LOCAL_ONLY) }
        outboxSyncManager.syncAllLocal()
        assertEquals(205, sharedTransactionRepository.publishedWrites.size)
        assertTrue(sharedTransactionRepository.publishedWrites.all { it.first.ownerUid == "owner-1" })
    }
}
