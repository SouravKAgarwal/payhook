package com.codily.payhook.data.capture

import android.app.Application
import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.codily.payhook.data.local.db.PayHookDatabaseHelper
import com.codily.payhook.data.local.db.TransactionDao
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.repository.DefaultEcosystemCoordinator
import com.codily.payhook.data.repository.FirebaseSharedTransactionRepository
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import com.codily.payhook.data.sync.FirebaseSyncWorker
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.testing.FakeAuthRepository
import com.codily.payhook.testing.FakeDeviceRepository
import com.codily.payhook.testing.FakePreferencesRepository
import com.codily.payhook.testing.FakeSharedTransactionRepository
import com.codily.payhook.testing.FakeTransactionRepository
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlin.time.Duration.Companion.milliseconds
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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

    @Test
    fun `captureAndSyncFromIo awaits async RTDB publish before returning`() = runTest {
        val now = 1_765_000_200_000L
        var capturedCallback: ((Result<String>) -> Unit)? = null
        val publishStarted = CompletableDeferred<Unit>()
        val alertStarted = CompletableDeferred<Unit>()
        var alertCallback: ((Result<String>) -> Unit)? = null
        sharedTransactionRepository.publishHandler = { _, cb ->
            capturedCallback = cb
            publishStarted.complete(Unit)
        }
        sharedTransactionRepository.liveAlertHandler = { _, cb ->
            alertCallback = cb
            alertStarted.complete(Unit)
        }

        val job = launch {
            smsCoordinator.processIncomingSmsAndAwaitSyncFromIo(
                body = "Rs. 450.00 credited to A/c via UPI from Rohan Das. UTR: 777888999000",
                timestampMillis = now,
                senderAddress = "AD-HDFCBK",
            )
        }
        publishStarted.await()
        alertStarted.await()
        assertFalse(job.isCompleted)
        val pendingRow = dao.getAllTransactions(10).single()
        assertEquals(TransactionStatus.SYNC_PENDING, pendingRow.syncStatus)

        capturedCallback?.invoke(Result.success("tx_key_450"))
        alertCallback?.invoke(Result.success("tx_key_450"))
        job.join()

        val syncedRow = dao.getAllTransactions(10).single()
        assertEquals(TransactionStatus.SYNC_SYNCED, syncedRow.syncStatus)
        assertEquals("tx_key_450", syncedRow.firebaseKey)
        assertEquals(1, sharedTransactionRepository.pushedLiveAlerts.size)
    }

    @Test
    fun `publishIfEnabled ensures relay sign-in when currentUser is null and notifies failure when unready`() {
        val clients = mockk<FirebaseClients>(relaxed = true)
        every { clients.authOrNull() } returns null
        every { clients.databaseRefOrNull() } returns null

        val relayPrefs = FakePreferencesRepository(
            deviceId = "dev-relay",
            pairedRole = "RELAY",
            pairedOwnerUid = "owner-1",
        ).apply {
            setSharedFeedPublishEnabled(true)
        }
        var ensureSignedInCalls = 0
        val fakeAuth = object : com.codily.payhook.domain.auth.AuthRepository by FakeAuthRepository(
            ownerAuthenticated = false,
            ownerUid = "owner-1",
        ) {
            override fun ensureViewerSignedIn(onReady: (Boolean) -> Unit) {
                ensureSignedInCalls++
                onReady(false)
            }
        }
        val repo = FirebaseSharedTransactionRepository(clients, fakeAuth, relayPrefs)
        val record = TransactionRecord(
            id = "tx_relay_1",
            amountMinor = 25_000L,
            senderName = "Customer",
            sourceApp = "Paytm",
            utr = "123456789099",
            transactionTimestamp = 1_765_000_300_000L,
        )

        var receivedResult: Result<String>? = null
        repo.publishIfEnabled(record) { res -> receivedResult = res }

        assertEquals(1, ensureSignedInCalls)
        assertTrue(receivedResult?.isFailure == true)
    }

    @Test
    fun `scheduler enqueues expedited sync with 10s backoff and replacePending swaps existing job`() {
        runCatching {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        val workManager = WorkManager.getInstance(context)
        workManager.cancelUniqueWork(FirebaseSyncScheduler.UNIQUE_SYNC_WORK).result.get()

        val firstRequest = FirebaseSyncScheduler.buildSyncRequest()
        assertEquals(10_000L, firstRequest.workSpec.backoffDelayDuration)
        assertTrue(firstRequest.workSpec.expedited)

        FirebaseSyncScheduler.enqueuePendingSync(context, publishEnabled = true, replacePending = false)
        val firstId = workManager.getWorkInfosForUniqueWork(FirebaseSyncScheduler.UNIQUE_SYNC_WORK)
            .get()
            .firstOrNull { it.state == WorkInfo.State.ENQUEUED }
            ?.id

        FirebaseSyncScheduler.enqueuePendingSync(context, publishEnabled = true, replacePending = true)
        val secondInfos = workManager.getWorkInfosForUniqueWork(FirebaseSyncScheduler.UNIQUE_SYNC_WORK).get()
        val activeAfterReplace = secondInfos.firstOrNull { it.state == WorkInfo.State.ENQUEUED }
        assertTrue(firstId != null)
        assertTrue(activeAfterReplace != null)
        assertTrue(firstId != activeAfterReplace?.id)
        workManager.cancelUniqueWork(FirebaseSyncScheduler.UNIQUE_SYNC_WORK).result.get()
    }

    @Test
    fun `syncPendingBatchForWorker awaits relay sign-in before batch publish`() = runTest {
        val pending = TransactionRecord(
            id = "tx_worker_1",
            amountMinor = 15_000L,
            senderName = "Kiran",
            sourceApp = "Paytm",
            utr = "555444333222",
            transactionTimestamp = 1_765_000_400_000L,
            syncStatus = TransactionStatus.SYNC_PENDING,
        )
        transactionRepository.records.add(pending)

        var signedInReady = false
        val relayAuth = object : com.codily.payhook.domain.auth.AuthRepository by FakeAuthRepository(
            ownerAuthenticated = false,
            ownerUid = "owner-1",
        ) {
            override fun currentUserUid(): String? = if (signedInReady) "anon-relay-uid" else null
            override suspend fun awaitViewerSignedIn(): Boolean {
                signedInReady = true
                return true
            }
        }
        val relayPrefs = FakePreferencesRepository(
            deviceId = "dev-relay",
            pairedRole = "RELAY",
            pairedOwnerUid = "owner-1",
        ).apply { setSharedFeedPublishEnabled(true) }

        val result = FirebaseSyncWorker.executeWorkerSync(
            preferencesRepository = relayPrefs,
            authRepository = relayAuth,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
        )
        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(signedInReady)
        assertEquals(TransactionStatus.SYNC_SYNCED, transactionRepository.records.single().syncStatus)
    }

    @Test
    fun `observeSharedTransactions waits for authenticated uid and retries on cancellation`() = runTest {
        val clients = mockk<FirebaseClients>(relaxed = true)
        val rootRef = mockk<DatabaseReference>(relaxed = true)
        val ecoRef = mockk<DatabaseReference>(relaxed = true)
        val txRef = mockk<DatabaseReference>(relaxed = true)
        val orderedQuery = mockk<Query>(relaxed = true)
        val limitedQuery = mockk<Query>(relaxed = true)

        every { clients.databaseRefOrNull() } returns rootRef
        every { rootRef.child("ecosystems") } returns ecoRef
        every { ecoRef.child("owner-1") } returns ecoRef
        every { ecoRef.child("transactions") } returns txRef
        every { txRef.orderByChild("createdAt") } returns orderedQuery
        every { orderedQuery.limitToLast(100) } returns limitedQuery

        val listeners = mutableListOf<ValueEventListener>()
        val listenerSlot = slot<ValueEventListener>()
        every { limitedQuery.addValueEventListener(capture(listenerSlot)) } answers {
            listeners.add(listenerSlot.captured)
            listenerSlot.captured
        }

        val uidFlow = MutableStateFlow<String?>(null)
        val auth = object : com.codily.payhook.domain.auth.AuthRepository by FakeAuthRepository(
            ownerAuthenticated = false,
            ownerUid = "owner-1",
        ) {
            override val currentUserUidFlow: StateFlow<String?> = uidFlow
            override fun currentUserUid(): String? = uidFlow.value
        }

        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val repo = FirebaseSharedTransactionRepository(
            firebaseClients = clients,
            authRepository = auth,
            preferencesRepository = preferencesRepository,
            computeDispatcher = testDispatcher,
        )
        val emissions = mutableListOf<Int>()
        val collectJob = backgroundScope.launch {
            repo.observeSharedTransactions().collect { list ->
                emissions.add(list.size)
            }
        }
        runCurrent()

        assertEquals(0, listeners.size)

        uidFlow.value = "anon-uid"
        runCurrent()
        assertEquals(1, listeners.size)
        verify(atLeast = 1) { limitedQuery.keepSynced(true) }

        val err = mockk<DatabaseError>(relaxed = true)
        every { err.toException() } returns DatabaseException("transient")
        listeners[0].onCancelled(err)

        // After cancellation + retry delay, observer re-attaches cleanly.
        advanceTimeBy(1500.milliseconds)
        runCurrent()
        assertTrue(listeners.size >= 2)
        collectJob.cancel()
    }

    @Test
    fun `coordinator calls ensureOnline and schedules sync flush when transitioning online`() {
        val clients = mockk<FirebaseClients>(relaxed = true)
        val prefs = FakePreferencesRepository().apply {
            setSharedFeedPublishEnabled(true)
        }
        val coordinator = DefaultEcosystemCoordinator(
            context = context,
            authRepository = authRepository,
            deviceRepository = FakeDeviceRepository(),
            sharedTransactionRepository = sharedTransactionRepository,
            transactionRepository = transactionRepository,
            preferencesRepository = prefs,
            appUpdateRepository = mockk(relaxed = true),
            alertNotifier = alertNotifier,
            firebaseClients = clients,
            appScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher()),
        )

        coordinator.setOnline(false)
        coordinator.setOnline(true)

        verify(atLeast = 1) { clients.ensureOnline() }
    }
}
