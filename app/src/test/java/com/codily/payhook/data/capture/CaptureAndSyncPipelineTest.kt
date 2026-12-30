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
import com.codily.payhook.data.repository.LocalTransactionRepository
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import com.codily.payhook.data.sync.FirebaseSyncWorker
import com.codily.payhook.data.sync.OutboxSyncManager
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.OutboxSyncStatus
import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.RemoteTransactionPage
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.testing.FakeAuthRepository
import com.codily.payhook.testing.FakeDeviceRepository
import com.codily.payhook.testing.FakePreferencesRepository
import com.codily.payhook.testing.FakeSharedTransactionRepository
import com.codily.payhook.testing.FakeTransactionRepository
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import com.codily.payhook.core.sharing.TransactionLogExporter
import io.mockk.every
import io.mockk.mockk
import io.mockk.slot
import io.mockk.verify
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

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
    private lateinit var firebaseClients: FirebaseClients
    private lateinit var alertNotifier: PaymentAlertNotifier
    private lateinit var outboxSyncManager: OutboxSyncManager
    private lateinit var captureCoordinator: PaymentCaptureCoordinator
    private lateinit var smsCoordinator: SmsEnrichmentCoordinator
    private lateinit var testDispatcher: TestDispatcher
    private lateinit var testScope: CoroutineScope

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
        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun notifEnrichesAndDedupesRepeatedSourceCallback() {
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
            sourceEventKey = "sbn:paytm|101:${now + 1_000L}",
            notificationKey = "paytm|101",
            notificationWhenMillis = now + 1_000L,
        )
        smsCoordinator.onNotificationPayment(notif, postTimeMillis = now + 1_000L)
        smsCoordinator.onNotificationPayment(notif, postTimeMillis = now + 1_500L)

        val all = dao.getAllTransactions(10)
        assertEquals(1, all.size)
        assertEquals("Paytm", all[0].sourceApp)
        assertEquals("612345678901", all[0].utr)
        assertEquals("Nisha Kapoor", all[0].senderName)
        assertEquals("owner-1", all.single().capturedByUid)
        assertEquals(null, all.single().capturedByEmail)
        val payload = com.codily.payhook.data.remote.FirebaseSchema.buildTransactionPayloadMap(
            all.single(), "owner-1", "replacement-device", "New phone",
        )
        assertEquals("owner-1", payload?.get("capturedByUid"))
        assertFalse(payload.orEmpty().containsKey("capturedByEmail"))
        val previous = all.single().copy(capturedByEmail = "owner@store.test")
        val retried = com.codily.payhook.data.remote.FirebaseSchema.buildTransactionPayloadMap(
            previous, "owner-1", "replacement-device", "New phone",
        )
        assertFalse(retried.orEmpty().containsKey("capturedByEmail"))
        val csv = TransactionLogExporter.toCsv(all)
        assertFalse(csv.contains("owner@store.test"))
        assertFalse(csv.contains("captured_by_email"))
        val exported = org.json.JSONArray(TransactionLogExporter.toJsonArrayString(all)).getJSONObject(0)
        assertFalse(exported.has("captured_by_uid"))
        assertFalse(exported.has("captured_by_email"))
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
    fun outboxSyncSuccessAndTransientRetryWithWorker() = runTest(testDispatcher) {
        val t0 = 1_765_000_150_000L
        outboxSyncManager.nowMillisProvider = { t0 }

        dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = "owner-1",
                sourceApp = "Paytm",
                amount = 100.0,
                senderName = "Buyer 1",
                upiRefNumber = "111111111111",
                transactionDateIso = "2026-11-15T10:00:00Z",
                title = "Received ₹100",
                rawMessage = "Received ₹100 from Buyer 1",
                amountMinor = 10_000L,
                transactionTimestampMillis = t0,
            ),
            nowMillis = t0,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
            enqueueOutbox = true,
        )
        dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = "owner-1",
                sourceApp = "PhonePe",
                amount = 200.0,
                senderName = "Buyer 2",
                upiRefNumber = "222222222222",
                transactionDateIso = "2026-11-15T10:00:01Z",
                title = "Received ₹200",
                rawMessage = "Received ₹200 from Buyer 2",
                amountMinor = 20_000L,
                transactionTimestampMillis = t0 + 1_000L,
            ),
            nowMillis = t0 + 1_000L,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
            enqueueOutbox = true,
        )

        sharedTransactionRepository.nextPublishResult = Result.failure(IOException("Network timeout"))
        val failResult = FirebaseSyncWorker.executeWorkerSync(
            preferencesRepository = preferencesRepository,
            authRepository = authRepository,
            outboxSyncManager = outboxSyncManager,
            firebaseClients = firebaseClients,
        )
        assertEquals(ListenableWorker.Result.retry(), failResult)
        assertTrue(dao.getAllTransactions(10).all { it.syncStatus == TransactionStatus.SYNC_FAILED })
        assertTrue(dao.getOutboxEntries().all { it.syncStatus == OutboxSyncStatus.FAILED_TRANSIENT })

        sharedTransactionRepository.nextPublishResult = null
        dao.resetTransientBackoffForOnlineRetry("owner-1", t0 + 5_000L)
        val successResult = FirebaseSyncWorker.executeWorkerSync(
            preferencesRepository = preferencesRepository,
            authRepository = authRepository,
            outboxSyncManager = outboxSyncManager,
            firebaseClients = firebaseClients,
        )
        assertEquals(ListenableWorker.Result.success(), successResult)
        assertTrue(dao.getAllTransactions(10).all { it.syncStatus == TransactionStatus.SYNC_SYNCED })
        assertTrue(dao.getOutboxEntries().all { it.syncStatus == OutboxSyncStatus.SYNCED })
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
    fun `captureAndSyncFromIo awaits atomic RTDB publish before returning`() = runTest(testDispatcher) {
        val now = 1_765_000_200_000L
        outboxSyncManager.nowMillisProvider = { now }
        var capturedCallback: ((Result<String>) -> Unit)? = null
        val publishStarted = CompletableDeferred<Unit>()
        sharedTransactionRepository.transactionPublishHandler = { _, _, cb ->
            capturedCallback = cb
            publishStarted.complete(Unit)
        }

        val job = launch {
            smsCoordinator.processIncomingSmsAndAwaitSyncFromIo(
                body = "Rs. 450.00 credited to A/c via UPI from Rohan Das. UTR: 777888999000",
                timestampMillis = now,
                senderAddress = "AD-HDFCBK",
            )
        }
        publishStarted.await()
        assertFalse(job.isCompleted)
        val pendingRow = dao.getAllTransactions(10).single()
        assertEquals(TransactionStatus.SYNC_PENDING, pendingRow.syncStatus)

        capturedCallback?.invoke(Result.success("tx_key_450"))
        job.join()

        val syncedRow = dao.getAllTransactions(10).single()
        assertEquals(TransactionStatus.SYNC_SYNCED, syncedRow.syncStatus)
        assertEquals("tx_key_450", syncedRow.firebaseKey)
        assertEquals(1, sharedTransactionRepository.publishedWrites.size)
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
    fun `publishTransaction always invokes callback when disabled or ineligible`() {
        val clients = mockk<FirebaseClients>(relaxed = true)
        val prefs = FakePreferencesRepository().apply {
            setSharedFeedPublishEnabled(false)
        }
        every { clients.authOrNull()?.currentUser?.uid } returns "owner-1"
        val repo = FirebaseSharedTransactionRepository(clients, authRepository, prefs)
        val valid = TransactionRecord(
            id = "tx_1",
            ownerUid = "owner-1",
            amountMinor = 10_000L,
            senderName = "A",
            sourceApp = "Paytm",
            transactionTimestamp = 1_000L,
        )
        var disabledResult: Result<String>? = null
        repo.publishTransaction(valid, "tx_k") { disabledResult = it }
        assertTrue(disabledResult?.isFailure == true)

        prefs.setSharedFeedPublishEnabled(true)
        val zeroAmount = valid.copy(amountMinor = 0L)
        var invalidResult: Result<String>? = null
        repo.publishTransaction(zeroAmount, "tx_k") { invalidResult = it }
        assertTrue(invalidResult?.isFailure == true)

        var legacy: Result<String>? = null
        repo.publishTransaction(valid, "tx_k") { legacy = it }
        assertEquals("Legacy payment has no verified account", legacy?.exceptionOrNull()?.message)

        var wrongAccount: Result<String>? = null
        repo.publishTransaction(valid.copy(capturedByUid = "other-team-member", capturedByEmail = "other@example.test"), "tx_k") { wrongAccount = it }
        assertEquals("Payment belongs to another account", wrongAccount?.exceptionOrNull()?.message)

        var switched: Result<String>? = null
        repo.publishTransaction(valid.copy(ownerUid = "other-owner"), "tx_k") { switched = it }
        assertEquals("Store changed during publish", switched?.exceptionOrNull()?.message)
        val root = requireNotNull(clients.databaseRefOrNull())
        verify(exactly = 0) { root.child(any()) }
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
    fun `worker sync awaits relay sign-in before draining outbox`() = runTest(testDispatcher) {
        val now = 1_765_000_400_000L
        val relayPrefs = FakePreferencesRepository(
            deviceId = "dev-relay",
            pairedRole = "RELAY",
            pairedOwnerUid = "owner-1",
        ).apply { setSharedFeedPublishEnabled(true) }

        dao.captureAndEnqueueOutbox(
            TransactionData(
                capturedByUid = "anon-relay-uid",
                sourceApp = "Paytm",
                amount = 150.0,
                senderName = "Kiran",
                upiRefNumber = "555444333222",
                transactionDateIso = "2026-11-15T10:00:00Z",
                title = "Received ₹150",
                rawMessage = "Received ₹150 from Kiran",
                amountMinor = 15_000L,
                transactionTimestampMillis = now,
            ),
            nowMillis = now,
            initialSyncStatus = TransactionStatus.SYNC_PENDING,
            enqueueOutbox = true,
        )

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
        val relayOutbox = OutboxSyncManager(
            context = context,
            transactionDao = dao,
            transactionRepository = transactionRepository,
            sharedTransactionRepository = sharedTransactionRepository,
            authRepository = relayAuth,
            preferencesRepository = relayPrefs,
            firebaseClients = firebaseClients,
            ioDispatcher = UnconfinedTestDispatcher(testScheduler),
            appScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher(testScheduler)),
        ).apply {
            networkCheckOverride = { true }
        }

        val result = FirebaseSyncWorker.executeWorkerSync(
            preferencesRepository = relayPrefs,
            authRepository = relayAuth,
            outboxSyncManager = relayOutbox,
        )
        assertEquals(ListenableWorker.Result.success(), result)
        assertTrue(signedInReady)
        assertEquals(TransactionStatus.SYNC_SYNCED, dao.getAllTransactions(10).single().syncStatus)
    }

    @Test
    fun `observeSharedTransactions uses child listeners waits for uid and retries on cancellation`() = runTest(testDispatcher) {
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

        val childListeners = mutableListOf<ChildEventListener>()
        val childSlot = slot<ChildEventListener>()
        every { limitedQuery.addChildEventListener(capture(childSlot)) } answers {
            childListeners.add(childSlot.captured)
            childSlot.captured
        }

        val baselineSlot = slot<ValueEventListener>()
        every { limitedQuery.addListenerForSingleValueEvent(capture(baselineSlot)) } answers {
            baselineSlot.captured
        }

        val uidFlow = MutableStateFlow<String?>(null)
        val auth = object : com.codily.payhook.domain.auth.AuthRepository by FakeAuthRepository(
            ownerAuthenticated = false,
            ownerUid = "owner-1",
        ) {
            override val currentUserUidFlow: StateFlow<String?> = uidFlow
            override fun currentUserUid(): String? = uidFlow.value
        }

        val testDispatcher = StandardTestDispatcher(testScheduler)
        val repo = FirebaseSharedTransactionRepository(
            firebaseClients = clients,
            authRepository = auth,
            preferencesRepository = preferencesRepository,
            computeDispatcher = testDispatcher,
        )
        val emissions = mutableListOf<Int>()
        val collectJob = backgroundScope.launch(testDispatcher) {
            repo.observeSharedTransactions().collect { list ->
                emissions.add(list.size)
            }
        }
        runCurrent()

        assertEquals(0, childListeners.size)

        uidFlow.value = "anon-uid"
        runCurrent()
        assertEquals(1, childListeners.size)
        verify(atLeast = 1) { limitedQuery.keepSynced(true) }

        val err = mockk<DatabaseError>(relaxed = true)
        every { err.toException() } returns DatabaseException("transient")
        childListeners[0].onCancelled(err)

        advanceTimeBy(1500.milliseconds)
        runCurrent()
        assertTrue(childListeners.size >= 2)

        // Block this test dispatcher while Firebase sends more events than the channel holds.
        val baseline = mockk<DataSnapshot>(relaxed = true)
        every { baseline.children } returns emptyList()
        baselineSlot.captured.onDataChange(baseline)
        val removed = mockk<DataSnapshot>(relaxed = true)
        every { removed.key } returns "evicted"
        val listener = childListeners.last()
        repeat(200) { listener.onChildRemoved(removed) }
        advanceTimeBy(3_000.milliseconds)
        runCurrent()
        assertTrue(childListeners.size >= 3)
        collectJob.cancel()
    }

    @Test
    fun `coordinator calls ensureOnline and wakes outbox when transitioning online`() {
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
            outboxSyncManager = outboxSyncManager,
            appScope = testScope,
        )

        coordinator.setOnline(false)
        coordinator.setOnline(true)

        verify(atLeast = 1) { clients.ensureOnline() }
    }

    @Test
    fun `fetchOlderTransactions orders timestamp ties by descending key before trimming`() = runTest(testDispatcher) {
        val clients = mockk<FirebaseClients>(relaxed = true)
        val rootRef = mockk<DatabaseReference>(relaxed = true)
        val ecoRef = mockk<DatabaseReference>(relaxed = true)
        val txRef = mockk<DatabaseReference>(relaxed = true)
        val orderedQuery = mockk<Query>(relaxed = true)
        val endBeforeQuery = mockk<Query>(relaxed = true)
        val limitedQuery = mockk<Query>(relaxed = true)

        every { clients.databaseRefOrNull() } returns rootRef
        every { rootRef.child("ecosystems") } returns ecoRef
        every { ecoRef.child("owner-1") } returns ecoRef
        every { ecoRef.child("transactions") } returns txRef
        every { txRef.orderByChild("createdAt") } returns orderedQuery
        every { orderedQuery.endBefore(10_000.0, "tx_10000_dev_b") } returns endBeforeQuery
        every { endBeforeQuery.limitToLast(3) } returns limitedQuery

        fun mockChildSnapshot(key: String, createdAt: Long, amount: Double): DataSnapshot {
            val emptyNode = mockk<DataSnapshot>(relaxed = true) {
                every { getValue(String::class.java) } returns null
                every { getValue(Long::class.java) } returns null
                every { getValue(Double::class.java) } returns null
            }
            val amountNode = mockk<DataSnapshot>(relaxed = true) {
                every { getValue(Double::class.java) } returns amount
            }
            val createdAtNode = mockk<DataSnapshot>(relaxed = true) {
                every { getValue(Long::class.java) } returns createdAt
            }
            val senderNode = mockk<DataSnapshot>(relaxed = true) {
                every { getValue(String::class.java) } returns "Payer $key"
            }
            val appNode = mockk<DataSnapshot>(relaxed = true) {
                every { getValue(String::class.java) } returns "Paytm"
            }
            val statusNode = mockk<DataSnapshot>(relaxed = true) {
                every { getValue(String::class.java) } returns TransactionStatus.SYNC_SYNCED
            }
            return mockk(relaxed = true) {
                every { this@mockk.key } returns key
                every { child(any()) } returns emptyNode
                every { child("amount") } returns amountNode
                every { child("createdAt") } returns createdAtNode
                every { child("senderName") } returns senderNode
                every { child("sourceApp") } returns appNode
                every { child("status") } returns statusNode
            }
        }

        val listenerSlot = slot<ValueEventListener>()
        every { limitedQuery.addListenerForSingleValueEvent(capture(listenerSlot)) } answers {
            val snap = mockk<DataSnapshot>(relaxed = true) {
                every { children } returns listOf(
                    mockChildSnapshot("tx_8000_dev_0", 8_000L, 100.0),
                    mockChildSnapshot("tx_8000_dev_a", 8_000L, 200.0),
                    mockChildSnapshot("tx_9000_dev_a", 9_000L, 300.0),
                    // Cursor boundary itself should be excluded if returned by mock.
                    mockChildSnapshot("tx_10000_dev_b", 10_000L, 400.0),
                )
            }
            listenerSlot.captured.onDataChange(snap)
            listenerSlot.captured
        }

        val repo = FirebaseSharedTransactionRepository(
            firebaseClients = clients,
            authRepository = authRepository,
            preferencesRepository = preferencesRepository,
            computeDispatcher = UnconfinedTestDispatcher(testScheduler),
        )
        val res = repo.fetchOlderTransactions(
            beforeCreatedAt = 10_000L,
            beforeKey = "tx_10000_dev_b",
            limit = 2,
        )
        assertTrue(res.isSuccess)
        val page = res.getOrThrow()
        assertTrue(page.hasMore)
        assertEquals(listOf("tx_9000_dev_a", "tx_8000_dev_a"), page.items.map { it.key })
    }

    @Test
    fun `historical pages export completely and retain live evictions`() = checkPaymentPages(today = false)

    @Test
    fun `daily totals cover every local and remote page without scrolling`() = checkPaymentPages(today = true)

    @Test
    fun livePaymentsArriveWhileHistoryIsBlocked() = checkPaymentPages(today = true, blockHistory = true)

    private fun checkPaymentPages(today: Boolean, blockHistory: Boolean = false) = runTest(
        testDispatcher,
    ) {
        val baseTs = com.codily.payhook.core.common.Formatters.startOfTodayMillis() + if (today) 1_000L else -500_000L
        repeat(205) { idx ->
            dao.captureAndEnqueueOutbox(
                TransactionData(
                    capturedByUid = "owner-1",
                    sourceApp = "Paytm",
                    amount = 100.0,
                    senderName = "Local $idx",
                    upiRefNumber = "50000000${1000 + idx}",
                    transactionDateIso = "2026-12-26T10:00:00Z",
                    title = "Received ₹100",
                    rawMessage = "Received ₹100",
                    amountMinor = 10_000L,
                    transactionTimestampMillis = baseTs + idx * 1_000L,
                    sourceEventKey = "sbn:page:$idx",
                ),
                nowMillis = baseTs + idx * 1_000L,
                initialSyncStatus = TransactionStatus.SYNC_SYNCED,
                enqueueOutbox = false,
            )
        }

        val remoteAll = (1..105).map { idx ->
            SharedTransactionItem(
                key = "tx_${baseTs + idx * 1_000L}_DEV-R_tx_${idx.toString().padStart(16, '0')}",
                amount = 200.0,
                senderName = "Remote $idx",
                sourceApp = "PhonePe",
                upiRefNumber = "60000000${1000 + idx}",
                status = TransactionStatus.SYNC_SYNCED,
                createdAt = baseTs + idx * 1_000L,
                deviceId = "DEV-R",
                deviceName = "Other Counter",
            )
        }.sortedByDescending { it.createdAt }

        val releaseHistory = kotlinx.coroutines.CompletableDeferred<Unit>()
        var olderCalls = 0
        sharedTransactionRepository.olderPageHandler = { beforeCreatedAt, beforeKey, limit ->
            olderCalls++
            if (blockHistory) releaseHistory.await()
            val older = remoteAll.filter { item ->
                (item.createdAt < beforeCreatedAt) ||
                    ((item.createdAt == beforeCreatedAt) && (item.key < beforeKey))
            }
            val page = older.take(limit)
            Result.success(RemoteTransactionPage(items = page, hasMore = older.size > limit))
        }

        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val coordScope = CoroutineScope(SupervisorJob() + dispatcher)
        val coordinator = DefaultEcosystemCoordinator(
            context = context,
            authRepository = authRepository,
            deviceRepository = FakeDeviceRepository(),
            sharedTransactionRepository = sharedTransactionRepository,
            transactionRepository = LocalTransactionRepository(dao, dispatcher),
            preferencesRepository = preferencesRepository,
            appUpdateRepository = mockk(relaxed = true),
            alertNotifier = alertNotifier,
            firebaseClients = firebaseClients,
            outboxSyncManager = outboxSyncManager,
            computeDispatcher = dispatcher,
            appScope = coordScope,
        )
        coordinator.startIfNeeded()
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.SnapshotLoaded(remoteAll.take(100)))

        if (blockHistory) {
            assertEquals(1, olderCalls)
            coordinator.setOnline(false)
            coordinator.setOnline(true)
            assertEquals(1, olderCalls)
            val live = remoteAll.first().copy(key = "live", createdAt = baseTs + 110_000L)
            sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.Added(live))
            assertTrue(coordinator.snapshot.value.sharedTransactions.any { it.key == live.key })
            releaseHistory.complete(Unit)
            assertEquals(106, coordinator.snapshot.value.sharedTransactions.size)

            var cancelled = false
            sharedTransactionRepository.olderPageHandler = { _, _, _ ->
                try {
                    kotlinx.coroutines.awaitCancellation()
                } finally {
                    cancelled = true
                }
            }
            sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.SnapshotLoaded(remoteAll.take(100)))
            authRepository.signOutOwner()
            assertTrue(cancelled)
            assertTrue(coordinator.snapshot.value.sharedTransactions.isEmpty())
            coordScope.cancel()
            return@runTest
        }

        val initial = coordinator.snapshot.value
        assertTrue(initial.isSharedLoaded)
        if (today) {
            assertEquals(310, initial.mergedTransactions.size)
            assertEquals(4_150_000L, initial.mergedTransactions.sumOf { it.amountMinor })
            assertFalse(initial.hasMoreTransactions)
            coordScope.cancel()
            return@runTest
        }
        assertEquals(200, initial.localTransactions.size)
        assertEquals(100, initial.sharedTransactions.size)
        assertTrue(initial.hasMoreTransactions)

        val vm = com.codily.payhook.features.activity.ActivityViewModel(coordinator, sharedTransactionRepository, dispatcher)
        assertEquals(310, vm.buildExportRecords().size)
        assertEquals(200, coordinator.snapshot.value.localTransactions.size)
        olderCalls = 0
        coordinator.loadMoreTransactions()

        val afterMore = coordinator.snapshot.value
        assertEquals(1, olderCalls)
        assertEquals(205, afterMore.localTransactions.size)
        assertEquals(105, afterMore.sharedTransactions.size)
        assertFalse(afterMore.hasMoreTransactions)

        // Evicting the bottom of the 100-item live window when a new live item arrives keeps older paged items.
        val newestRemote = SharedTransactionItem(
            key = "tx_${baseTs + 200_000L}_DEV-R_tx_ffffffffffffffff",
            amount = 999.0,
            senderName = "Live Arrival",
            sourceApp = "GPay",
            upiRefNumber = "700000009999",
            status = TransactionStatus.SYNC_SYNCED,
            createdAt = baseTs + 200_000L,
            deviceId = "DEV-R",
            deviceName = "Other Counter",
        )
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.Removed(remoteAll[99].key))
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.Added(newestRemote))

        assertEquals(106, coordinator.snapshot.value.sharedTransactions.size)
        sharedTransactionRepository.sharedEventsFlow.emit(RemoteFeedEvent.Removed(remoteAll[99].key, deleted = true))
        assertEquals(105, coordinator.snapshot.value.sharedTransactions.size)
        coordScope.cancel()
    }
}
