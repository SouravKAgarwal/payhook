package com.codily.payhook.data.repository

import android.content.Context
import android.util.Log
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.common.NetworkMonitor
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.LatencyMetric
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.logging.PipelineMetrics
import com.codily.payhook.core.logging.PipelineStage
import com.codily.payhook.core.security.PermissionHelper
import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.sync.OutboxSyncManager
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.di.DefaultDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.capture.TransactionMerger
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.EcosystemSnapshot
import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionRetentionPolicy
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import com.codily.payhook.domain.update.AppUpdateRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

/**
 * Single source of truth coordinating local SQLite state, incremental Firebase RTDB feeds,
 * app update checks, and device permissions across all screen ViewModels without conflating
 * incoming payment events or cancelling in-flight reloads.
 */
@Singleton
class DefaultEcosystemCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val deviceRepository: DeviceRepository,
    private val sharedTransactionRepository: SharedTransactionRepository,
    private val transactionRepository: TransactionRepository,
    private val preferencesRepository: PreferencesRepository,
    private val appUpdateRepository: AppUpdateRepository,
    private val alertNotifier: PaymentAlertNotifier,
    private val firebaseClients: FirebaseClients,
    private val outboxSyncManager: OutboxSyncManager,
    @DefaultDispatcher private val computeDispatcher: CoroutineDispatcher,
    @ApplicationScope private val appScope: CoroutineScope,
) : EcosystemCoordinator {

    constructor(
        context: Context,
        authRepository: AuthRepository,
        deviceRepository: DeviceRepository,
        sharedTransactionRepository: SharedTransactionRepository,
        transactionRepository: TransactionRepository,
        preferencesRepository: PreferencesRepository,
        appUpdateRepository: AppUpdateRepository,
        alertNotifier: PaymentAlertNotifier,
        firebaseClients: FirebaseClients,
        outboxSyncManager: OutboxSyncManager,
        appScope: CoroutineScope,
    ) : this(
        context = context,
        authRepository = authRepository,
        deviceRepository = deviceRepository,
        sharedTransactionRepository = sharedTransactionRepository,
        transactionRepository = transactionRepository,
        preferencesRepository = preferencesRepository,
        appUpdateRepository = appUpdateRepository,
        alertNotifier = alertNotifier,
        firebaseClients = firebaseClients,
        outboxSyncManager = outboxSyncManager,
        computeDispatcher = Dispatchers.Default,
        appScope = appScope,
    )

    companion object {
        private const val TAG = "EcosystemCoordinator"
        private const val BURST_RELOAD_COALESCE_MS = 35L
        private const val REMOTE_UI_COALESCE_MS = 35L
        private const val LOCAL_PAGE_SIZE = 200
        private const val REMOTE_PAGE_SIZE = 100
    }

    private val _snapshot = MutableStateFlow(buildInitialSnapshot())
    override val snapshot: StateFlow<EcosystemSnapshot> = _snapshot.asStateFlow()

    private val _revocationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    override val revocationEvents: SharedFlow<Unit> = _revocationEvents.asSharedFlow()

    private val started = AtomicBoolean(false)
    private val localReloadRequested = AtomicBoolean(false)
    private val localReloadRunning = AtomicBoolean(false)
    private val includePermissionsInReload = AtomicBoolean(true)

    private val localPageLock = Any()
    private var latestLocalHead: List<TransactionRecord> = emptyList()
    private val olderLocalTransactionsMap = LinkedHashMap<String, TransactionRecord>()
    private var hasMoreLocal = false

    private val sharedMapLock = Any()
    private var currentRemoteOwnerUid: String? = null
    private var baselineOwnerUid: String? = null
    private val sharedTransactionsMap = LinkedHashMap<String, SharedTransactionItem>()
    private val olderSharedTransactionsMap = LinkedHashMap<String, SharedTransactionItem>()
    private var hasMoreRemote = false
    private var todayJob: Job? = null

    private val remoteRefreshRequested = AtomicBoolean(false)
    private val remoteRefreshRunning = AtomicBoolean(false)
    private val loadingMore = AtomicBoolean(false)

    private fun buildInitialSnapshot(): EcosystemSnapshot {
        return EcosystemSnapshot(
            isOwner = authRepository.isOwnerAuthenticated(),
            ownerUid = authRepository.getActiveEcosystemOwnerUid(),
            ownerName = authRepository.currentOwnerName(),
            isPairedUser = preferencesRepository.isPairedUserDevice(),
            isViewer = preferencesRepository.isPairedViewerDevice(),
            capabilities = deviceRepository.getCapabilities(),
            isListenerPaused = preferencesRepository.isListenerPaused(),
            isSharedPublishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
            myDeviceId = preferencesRepository.getDeviceId(),
            myDeviceName = preferencesRepository.getDeviceName(),
        )
    }

    override fun startIfNeeded() {
        if (!started.compareAndSet(false, true)) return

        alertNotifier.warmUpTtsIfEnabled()
        setOnline(NetworkMonitor.isNetworkAvailable(context))
        NetworkMonitor.registerInternetCallback(
            context = context,
            onAvailable = { setOnline(isOnline = true) },
            onLost = { setOnline(NetworkMonitor.isNetworkAvailable(context)) },
        )

        appScope.launch {
            transactionRepository.pruneOldTransactions(TransactionRetentionPolicy.DEFAULT_DAYS)
            scheduleLocalReload(refreshPermissions = true)
            outboxSyncManager.signalImmediateSync()
        }

        appScope.launch {
            transactionRepository.dataChangedFlow.collect {
                scheduleLocalReload(refreshPermissions = false)
            }
        }

        appScope.launch {
            preferencesRepository.preferencesChangedFlow.collect {
                refreshIdentityAndPermissions()
            }
        }

        appScope.launch {
            authRepository.activeOwnerUid.collect { uid ->
                if (uid != _snapshot.value.ownerUid) {
                    synchronized(localPageLock) {
                        latestLocalHead = emptyList()
                        olderLocalTransactionsMap.clear()
                        hasMoreLocal = false
                    }
                    synchronized(sharedMapLock) {
                        if (currentRemoteOwnerUid != uid) {
                            cancelTodayLocked()
                            currentRemoteOwnerUid = uid
                            baselineOwnerUid = null
                            sharedTransactionsMap.clear()
                            olderSharedTransactionsMap.clear()
                            hasMoreRemote = false
                        }
                    }
                    _snapshot.value = buildInitialSnapshot()
                    scheduleRemoteUiProjection(PipelineMetrics.monotonicNanos())
                    scheduleLocalReload(refreshPermissions = true)
                }
                refreshIdentityAndPermissions()
            }
        }

        appScope.launch {
            snapshot.map { if (it.waitingForSharedPayments) it.ownerUid else null }
                .distinctUntilChanged()
                .collectLatest { owner ->
                    if (owner != null) delay(12_000L)
                    _snapshot.update { current ->
                        current.copy(isSharedLoadDelayed = owner != null && current.ownerUid == owner && current.waitingForSharedPayments)
                    }
                }
        }

        appScope.launch {
            sharedTransactionRepository.observeSharedTransactionEvents().collect { event ->
                val receivedNanos = PipelineMetrics.monotonicNanos()
                val ownerUid = authRepository.getActiveEcosystemOwnerUid()
                val authUid = authRepository.currentUserUid()
                if (!ownerUid.isNullOrBlank() && !authUid.isNullOrBlank()) {
                    if (event is RemoteFeedEvent.Added) {
                        PipelineMetrics.recordStage(PipelineStage.RECEIVER_RECEIVED)
                    }
                    alertNotifier.onSharedFeedEvent(event)
                }
                applyIncrementalRemoteEvent(event, ownerUid, authUid, receivedNanos)
                if (event is RemoteFeedEvent.SnapshotLoaded && event.items.size >= REMOTE_PAGE_SIZE) {
                    requestTodayRemote(ownerUid)
                }
            }
        }

        appScope.launch {
            deviceRepository.observeDevices().collect { devices ->
                handleRemoteDevicesUpdate(devices)
            }
        }

        appScope.launch {
            appUpdateRepository.observeUpdates().collect { info ->
                _snapshot.update { current -> current.copy(availableUpdate = info) }
            }
        }

        authRepository.ensureViewerSignedIn { ready ->
            refreshIdentityAndPermissions()
            if (ready) {
                registerOrUpdateCurrentDevice()
                if (preferencesRepository.isSharedFeedPublishEnabled()) {
                    outboxSyncManager.signalImmediateSync()
                }
            }
        }
    }

    override fun reloadLocalAndConfig() {
        scheduleLocalReload(refreshPermissions = true)
    }

    private fun scheduleLocalReload(refreshPermissions: Boolean) {
        if (refreshPermissions) {
            includePermissionsInReload.set(true)
        }
        localReloadRequested.set(true)
        if (localReloadRunning.compareAndSet(false, true)) {
            appScope.launch {
                runCoalescedLocalReloadLoop()
            }
        }
    }

    private suspend fun runCoalescedLocalReloadLoop() {
        try {
            var firstPass = true
            while (localReloadRequested.getAndSet(false)) {
                if (!firstPass) {
                    delay(BURST_RELOAD_COALESCE_MS.milliseconds)
                    localReloadRequested.set(false)
                }
                firstPass = false
                performLocalReload(refreshPermissions = includePermissionsInReload.getAndSet(false))
            }
        } finally {
            localReloadRunning.set(false)
            if (localReloadRequested.get() && localReloadRunning.compareAndSet(false, true)) {
                appScope.launch {
                    runCoalescedLocalReloadLoop()
                }
            }
        }
    }

    private suspend fun performLocalReload(refreshPermissions: Boolean) {
        val uid = authRepository.getActiveEcosystemOwnerUid()
        val (headPage, moreLocal) = readLocalHistory(Formatters.startOfTodayMillis())
        if (uid != authRepository.getActiveEcosystemOwnerUid()) return
        val combinedLocal = synchronized(localPageLock) {
            if (uid != authRepository.getActiveEcosystemOwnerUid()) return
            val previousHead = latestLocalHead
            latestLocalHead = headPage
            if (!moreLocal) {
                olderLocalTransactionsMap.clear()
                hasMoreLocal = false
            } else {
                val headIds = headPage.mapTo(HashSet(headPage.size)) { it.id }
                for (id in headIds) {
                    olderLocalTransactionsMap.remove(id)
                }
                if (olderLocalTransactionsMap.isNotEmpty()) {
                    val oldestHead = headPage.last()
                    for (prev in previousHead) {
                        val isOlderThanHead = (prev.transactionTimestamp < oldestHead.transactionTimestamp) ||
                            ((prev.transactionTimestamp == oldestHead.transactionTimestamp) && (prev.id < oldestHead.id))
                        if ((prev.id !in headIds) && isOlderThanHead) {
                            olderLocalTransactionsMap[prev.id] = prev
                        }
                    }
                } else {
                    hasMoreLocal = true
                }
            }
            combinedLocalLocked()
        }
        val hasMore = computeHasMoreTransactions()
        val stats = transactionRepository.getStats()
        val perms = if (refreshPermissions || !_snapshot.value.isLocalLoaded) {
            readPermissionsSnapshot(currentOnline = NetworkMonitor.isNetworkAvailable(context))
        } else {
            _snapshot.value.permissions
        }
        withContext(computeDispatcher) {
            if (uid != authRepository.getActiveEcosystemOwnerUid()) return@withContext
            updateMerged { current ->
                if (current.ownerUid != uid) return@updateMerged current
                current.copy(
                    isLocalLoaded = true,
                    localTransactions = combinedLocal,
                    stats = stats,
                    permissions = perms,
                    isOwner = authRepository.isOwnerAuthenticated(),
                    ownerName = authRepository.currentOwnerName(),
                    isPairedUser = preferencesRepository.isPairedUserDevice(),
                    isViewer = preferencesRepository.isPairedViewerDevice(),
                    capabilities = deviceRepository.getCapabilities(),
                    isListenerPaused = preferencesRepository.isListenerPaused(),
                    isSharedPublishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                    myDeviceId = preferencesRepository.getDeviceId(),
                    myDeviceName = preferencesRepository.getDeviceName(),
                    hasMoreTransactions = hasMore,
                )
            }
        }
        PipelineMetrics.recordStage(PipelineStage.UI_UPDATED)
    }

    private fun applyIncrementalRemoteEvent(
        event: RemoteFeedEvent,
        ownerUid: String?,
        authUid: String?,
        receivedNanos: Long,
    ) {
        synchronized(sharedMapLock) {
            val activeRemote = !ownerUid.isNullOrBlank() && !authUid.isNullOrBlank()
            when (event) {
                is RemoteFeedEvent.SnapshotLoaded -> {
                    cancelTodayLocked()
                    currentRemoteOwnerUid = ownerUid
                    baselineOwnerUid = ownerUid
                    sharedTransactionsMap.clear()
                    olderSharedTransactionsMap.clear()
                    for (item in event.items) sharedTransactionsMap[item.key] = item
                    hasMoreRemote = activeRemote && event.items.size >= REMOTE_PAGE_SIZE
                }
                is RemoteFeedEvent.Added -> {
                    sharedTransactionsMap[event.item.key] = event.item
                    olderSharedTransactionsMap.remove(event.item.key)
                    PipelineMetrics.recordStage(PipelineStage.RECEIVER_APPLIED)
                }
                is RemoteFeedEvent.Changed -> {
                    sharedTransactionsMap[event.item.key] = event.item
                    olderSharedTransactionsMap.remove(event.item.key)
                }
                is RemoteFeedEvent.Removed -> {
                    val removed = sharedTransactionsMap.remove(event.key)
                    if ((removed != null) &&
                        !event.deleted &&
                        (olderSharedTransactionsMap.isNotEmpty() || removed.createdAt >= Formatters.startOfTodayMillis())
                    ) {
                        olderSharedTransactionsMap[removed.key] = removed
                    } else {
                        olderSharedTransactionsMap.remove(event.key)
                    }
                    if ((sharedTransactionsMap.size >= REMOTE_PAGE_SIZE) && olderSharedTransactionsMap.isEmpty()) {
                        hasMoreRemote = true
                    }
                }
            }
        }

        if ((event is RemoteFeedEvent.SnapshotLoaded) && event.items.isNotEmpty()) {
            PayHookDiagnosticsLogger.log(
                DiagnosticSeverity.INFO,
                "SYNC",
                "Synced ${event.items.size} ecosystem transaction(s)",
            )
        }
        scheduleRemoteUiProjection(receivedNanos)
    }

    private fun scheduleRemoteUiProjection(triggerNanos: Long) {
        remoteRefreshRequested.set(true)
        if (remoteRefreshRunning.compareAndSet(false, true)) {
            appScope.launch(computeDispatcher) {
                try {
                    var firstPass = true
                    while (remoteRefreshRequested.getAndSet(false)) {
                        if (!firstPass) {
                            delay(REMOTE_UI_COALESCE_MS.milliseconds)
                            remoteRefreshRequested.set(false)
                        }
                        firstPass = false
                        val (uid, list, loaded) = synchronized(sharedMapLock) {
                            Triple(currentRemoteOwnerUid, combinedSharedLocked(), baselineOwnerUid == currentRemoteOwnerUid)
                        }
                        val hasMore = computeHasMoreTransactions()
                        updateMerged { current ->
                            if (current.ownerUid != uid) return@updateMerged current
                            current.copy(
                                isSharedLoaded = loaded,
                                sharedTransactions = list,
                                hasMoreTransactions = hasMore,
                            )
                        }
                        PipelineMetrics.recordStage(PipelineStage.UI_UPDATED)
                        PipelineMetrics.recordDurationNanos(
                            LatencyMetric.RECEIVER_TO_UI,
                            PipelineMetrics.monotonicNanos() - triggerNanos,
                        )
                    }
                } finally {
                    remoteRefreshRunning.set(false)
                    if (remoteRefreshRequested.get() && remoteRefreshRunning.compareAndSet(false, true)) {
                        scheduleRemoteUiProjection(PipelineMetrics.monotonicNanos())
                    }
                }
            }
        }
    }

    override fun refreshIdentityAndPermissions() {
        appScope.launch {
            val perms = readPermissionsSnapshot(currentOnline = NetworkMonitor.isNetworkAvailable(context))
            val isOwner = authRepository.isOwnerAuthenticated()
            val ownerName = authRepository.currentOwnerName()
            val ownerUid = authRepository.getActiveEcosystemOwnerUid()
            val isPaired = preferencesRepository.isPairedUserDevice()
            val isViewer = preferencesRepository.isPairedViewerDevice()
            val caps = deviceRepository.getCapabilities()
            val paused = preferencesRepository.isListenerPaused()
            val publish = preferencesRepository.isSharedFeedPublishEnabled()
            val myId = preferencesRepository.getDeviceId()
            val myName = preferencesRepository.getDeviceName()

            _snapshot.update { current ->
                if (current.ownerUid != ownerUid) return@update current
                val deviceChanged = current.myDeviceId != myId
                val updated = current.copy(
                    permissions = perms,
                    isOwner = isOwner,
                    ownerName = ownerName,
                    isPairedUser = isPaired,
                    isViewer = isViewer,
                    capabilities = caps,
                    isListenerPaused = paused,
                    isSharedPublishEnabled = publish,
                    myDeviceId = myId,
                    myDeviceName = myName,
                    deviceCount = computeDeviceCount(isOwner, current.connectedDevices),
                )
                if (deviceChanged) {
                    updated.copy(
                        mergedTransactions = TransactionMerger.merge(
                            localRecords = updated.localTransactions,
                            sharedItems = updated.sharedTransactions,
                            currentDeviceId = myId,
                        ),
                    )
                } else {
                    updated
                }
            }
        }
    }

    override fun setOnline(isOnline: Boolean) {
        val wasOnline = _snapshot.value.permissions.isOnline
        _snapshot.update { current ->
            current.copy(permissions = current.permissions.copy(isOnline = isOnline))
        }
        if (isOnline) {
            firebaseClients.ensureOnline()
        }
        if (!wasOnline && isOnline) {
            requestTodayRemote(authRepository.getActiveEcosystemOwnerUid())
            if (preferencesRepository.isSharedFeedPublishEnabled()) {
                outboxSyncManager.onNetworkAvailable()
            }
            if (_snapshot.value.availableUpdate == null) {
                appScope.launch {
                    val info = appUpdateRepository.checkForUpdateViaRest(force = false)
                    if (info != null) {
                        _snapshot.update { current -> current.copy(availableUpdate = info) }
                    }
                }
            }
        }
    }

    override fun registerOrUpdateCurrentDevice() {
        deviceRepository.registerOrUpdateCurrentDevice {
            onDeviceRevoked()
        }
    }

    override suspend fun syncAllLocal() = outboxSyncManager.syncAllLocal()

    override fun refreshAll() {
        if (NetworkMonitor.isNetworkAvailable(context)) {
            firebaseClients.ensureOnline()
            if (preferencesRepository.isSharedFeedPublishEnabled()) {
                outboxSyncManager.signalImmediateSync()
            }
        }
        registerOrUpdateCurrentDevice()
        reloadLocalAndConfig()
        appScope.launch {
            val info = appUpdateRepository.checkForUpdateViaRest(force = false)
            if (info != null) {
                _snapshot.update { current -> current.copy(availableUpdate = info) }
            }
        }
    }

    // Keep the first page plus all of today. Older history remains paginated.
    private suspend fun readLocalHistory(cutoff: Long): Pair<List<TransactionRecord>, Boolean> {
        val records = mutableListOf<TransactionRecord>()
        while (true) {
            val cursor = records.lastOrNull()
            val page = transactionRepository.getTransactionsPage(
                LOCAL_PAGE_SIZE + 1, cursor?.transactionTimestamp, cursor?.id,
            )
            records.addAll(page.take(LOCAL_PAGE_SIZE))
            if (page.size <= LOCAL_PAGE_SIZE) return records to false
            if (page.last().transactionTimestamp < cutoff) return records to true
        }
    }

    private fun cancelTodayLocked() {
        todayJob?.cancel()
        todayJob = null
    }

    private fun requestTodayRemote(uid: String?) {
        if (uid == null) return
        val job = synchronized(sharedMapLock) {
            if (currentRemoteOwnerUid != uid || !hasMoreRemote || todayJob?.isCompleted == false) return
            appScope.launch(start = CoroutineStart.LAZY) { loadTodayRemote(uid) }.also { todayJob = it }
        }
        job.start()
    }

    private suspend fun loadTodayRemote(uid: String) {
        val cutoff = Formatters.startOfTodayMillis()
        while (uid == authRepository.getActiveEcosystemOwnerUid()) {
            val cursor = synchronized(sharedMapLock) {
                if (!hasMoreRemote || currentRemoteOwnerUid != uid) return
                combinedSharedLocked().lastOrNull() ?: return
            }
            if (cursor.createdAt < cutoff) return
            val page = sharedTransactionRepository.fetchOlderTransactions(
                cursor.createdAt, cursor.key, REMOTE_PAGE_SIZE,
            ).getOrElse {
                Log.w(TAG, "Could not finish today's payments", it)
                return
            }
            val context = currentCoroutineContext()
            synchronized(sharedMapLock) {
                context.ensureActive()
                if (currentRemoteOwnerUid != uid) return
                for (item in page.items) {
                    if (item.key !in sharedTransactionsMap) olderSharedTransactionsMap[item.key] = item
                }
                hasMoreRemote = page.hasMore
            }
            scheduleRemoteUiProjection(PipelineMetrics.monotonicNanos())
            if (page.items.isEmpty()) return
        }
    }

    override suspend fun exportHistory(): List<DisplayTransaction> {
        val uid = authRepository.getActiveEcosystemOwnerUid()
        val (local, _) = readLocalHistory(Long.MIN_VALUE)
        val remote = mutableListOf<SharedTransactionItem>()
        if (authRepository.isOwnerAuthenticated()) {
            check(uid != null)
            do {
                check(uid == authRepository.getActiveEcosystemOwnerUid()) { "Store changed during export" }
                val cursor = remote.lastOrNull()
                val page = sharedTransactionRepository.fetchOlderTransactions(
                    cursor?.createdAt ?: Long.MAX_VALUE, cursor?.key ?: "end", 200,
                ).getOrThrow()
                remote.addAll(page.items)
            } while (page.hasMore && page.items.isNotEmpty())
        }
        check(uid == authRepository.getActiveEcosystemOwnerUid()) { "Store changed during export" }
        return TransactionMerger.merge(local, remote, preferencesRepository.getDeviceId())
    }

    override fun loadMoreTransactions() {
        val localCursor = synchronized(localPageLock) {
            if (hasMoreLocal) {
                combinedLocalLocked().lastOrNull()?.let { it.transactionTimestamp to it.id }
            } else {
                null
            }
        }

        val remoteOwnerUid = authRepository.getActiveEcosystemOwnerUid()
        val remoteCursor = synchronized(sharedMapLock) {
            val remoteActive = hasMoreRemote &&
                !remoteOwnerUid.isNullOrBlank() &&
                !authRepository.currentUserUid().isNullOrBlank()
            if (remoteActive) {
                combinedSharedLocked().lastOrNull()?.let { it.createdAt to it.key }
            } else {
                null
            }
        }

        if ((localCursor == null) && (remoteCursor == null)) return
        if (!loadingMore.compareAndSet(false, true)) return

        _snapshot.update { current ->
            current.copy(
                isLoadingMoreTransactions = true,
                hasMoreTransactions = computeHasMoreTransactions(),
            )
        }

        appScope.launch {
            try {
                var loadedNewLocal = false
                var loadedNewRemote = false

                if (localCursor != null) {
                    val (beforeLocalTs, beforeLocalId) = localCursor
                    val nextLocalRaw = transactionRepository.getTransactionsPage(
                        limit = LOCAL_PAGE_SIZE + 1,
                        beforeTimestamp = beforeLocalTs,
                        beforeId = beforeLocalId,
                    )
                    if (remoteOwnerUid != authRepository.getActiveEcosystemOwnerUid()) return@launch
                    val moreLocal = nextLocalRaw.size > LOCAL_PAGE_SIZE
                    val page = if (moreLocal) nextLocalRaw.take(LOCAL_PAGE_SIZE) else nextLocalRaw
                    synchronized(localPageLock) {
                        if (remoteOwnerUid != authRepository.getActiveEcosystemOwnerUid()) return@launch
                        for (rec in page) {
                            olderLocalTransactionsMap[rec.id] = rec
                        }
                        hasMoreLocal = moreLocal
                        loadedNewLocal = page.isNotEmpty()
                    }
                }

                if (remoteCursor != null) {
                    val (beforeRemoteCreatedAt, beforeRemoteKey) = remoteCursor
                    val remoteResult = sharedTransactionRepository.fetchOlderTransactions(
                        beforeCreatedAt = beforeRemoteCreatedAt,
                        beforeKey = beforeRemoteKey,
                        limit = REMOTE_PAGE_SIZE,
                    )
                    remoteResult.onSuccess { page ->
                        synchronized(sharedMapLock) {
                            if (currentRemoteOwnerUid == remoteOwnerUid) {
                                for (item in page.items) {
                                    if (!sharedTransactionsMap.containsKey(item.key)) {
                                        olderSharedTransactionsMap[item.key] = item
                                    }
                                }
                                hasMoreRemote = page.hasMore
                                loadedNewRemote = page.items.isNotEmpty()
                            }
                        }
                    }.onFailure { err ->
                        Log.w(TAG, "Failed to load older remote transactions: ${err.message}")
                    }
                }

                withContext(computeDispatcher) {
                    if (remoteOwnerUid != authRepository.getActiveEcosystemOwnerUid()) return@withContext
                    val combinedLocal = if (loadedNewLocal) synchronized(localPageLock) { combinedLocalLocked() } else null
                    val combinedShared = if (loadedNewRemote) synchronized(sharedMapLock) { combinedSharedLocked() } else null
                    val hasMore = computeHasMoreTransactions()
                    updateMerged { current ->
                        if (current.ownerUid != remoteOwnerUid) return@updateMerged current
                        current.copy(
                            localTransactions = combinedLocal ?: current.localTransactions,
                            sharedTransactions = combinedShared ?: current.sharedTransactions,
                            hasMoreTransactions = hasMore,
                            isLoadingMoreTransactions = false,
                        )
                    }
                }
            } finally {
                loadingMore.set(false)
                if (_snapshot.value.isLoadingMoreTransactions) {
                    _snapshot.update { current ->
                        current.copy(
                            isLoadingMoreTransactions = false,
                            hasMoreTransactions = computeHasMoreTransactions(),
                        )
                    }
                }
            }
        }
    }

    override fun removeLocalAndRemoteTransactions(
        localId: String?,
        remoteKeys: List<String>,
        onRemoteError: (Throwable) -> Unit,
    ) {
        appScope.launch {
            if (!localId.isNullOrBlank()) {
                synchronized(localPageLock) {
                    olderLocalTransactionsMap.remove(localId)
                }
                transactionRepository.deleteTransaction(localId)
            } else {
                reloadLocalAndConfig()
            }
            if (remoteKeys.isNotEmpty()) {
                val keySet = remoteKeys.toSet()
                val updatedShared = synchronized(sharedMapLock) {
                    keySet.forEach { key ->
                        sharedTransactionsMap.remove(key)
                        olderSharedTransactionsMap.remove(key)
                    }
                    combinedSharedLocked()
                }
                val hasMore = computeHasMoreTransactions()
                updateMerged { current ->
                    current.copy(
                        sharedTransactions = updatedShared,
                        hasMoreTransactions = hasMore,
                    )
                }
                sharedTransactionRepository.deleteTransactions(remoteKeys) { result ->
                    result.onFailure(onRemoteError)
                }
            }
        }
    }

    private fun handleRemoteDevicesUpdate(devices: List<ConnectedDeviceItem>) {
        val myId = preferencesRepository.getDeviceId()
        val isOwner = authRepository.isOwnerAuthenticated()
        val myRemote = devices.firstOrNull { device -> device.deviceId == myId }

        if (!isOwner && preferencesRepository.isPairedUserDevice()) {
            val wasRevoked = (myRemote?.status == "REVOKED") ||
                (devices.isNotEmpty() && (myRemote == null))
            if (wasRevoked) {
                onDeviceRevoked()
                return
            } else if (myRemote != null) {
                if (myRemote.role != preferencesRepository.getPairedDeviceRole()) {
                    preferencesRepository.setPairedDeviceRole(myRemote.role)
                    preferencesRepository.setSharedFeedPublishEnabled(myRemote.role == "RELAY")
                }
                if (myRemote.deviceName != preferencesRepository.getDeviceName()) {
                    preferencesRepository.setDeviceName(myRemote.deviceName)
                    appScope.launch {
                        transactionRepository.updateDeviceNameForDeviceId(myId, myRemote.deviceName)
                    }
                }
            }
        }

        updateMerged { current ->
            current.copy(
                connectedDevices = devices,
                deviceCount = computeDeviceCount(isOwner, devices),
                isOwner = isOwner,
                ownerName = authRepository.currentOwnerName(),
                isPairedUser = preferencesRepository.isPairedUserDevice(),
                isViewer = preferencesRepository.isPairedViewerDevice(),
                capabilities = deviceRepository.getCapabilities(),
                myDeviceName = preferencesRepository.getDeviceName(),
            )
        }
    }

    private fun onDeviceRevoked() {
        PayHookDiagnosticsLogger.log(
            DiagnosticSeverity.WARNING,
            "SECURITY",
            "Device pairing revoked by store Admin",
        )
        synchronized(sharedMapLock) {
            sharedTransactionsMap.clear()
            olderSharedTransactionsMap.clear()
            hasMoreRemote = false
            cancelTodayLocked()
            currentRemoteOwnerUid = null
            baselineOwnerUid = null
        }
        authRepository.disconnectPairedStore()
        _revocationEvents.tryEmit(Unit)
        reloadLocalAndConfig()
    }

    private fun combinedLocalLocked(): List<TransactionRecord> {
        if (olderLocalTransactionsMap.isEmpty()) return latestLocalHead
        val combined = LinkedHashMap<String, TransactionRecord>(latestLocalHead.size + olderLocalTransactionsMap.size)
        for (rec in latestLocalHead) {
            combined[rec.id] = rec
        }
        for ((id, rec) in olderLocalTransactionsMap) {
            combined.putIfAbsent(id, rec)
        }
        return combined.values.sortedWith(
            compareByDescending<TransactionRecord> { it.transactionTimestamp }
                .thenByDescending { it.id },
        )
    }

    private fun combinedSharedLocked(): List<SharedTransactionItem> {
        if (olderSharedTransactionsMap.isEmpty()) {
            return sharedTransactionsMap.values.sortedWith(
                compareByDescending<SharedTransactionItem> { it.createdAt }.thenByDescending { it.key },
            )
        }
        val combined = LinkedHashMap<String, SharedTransactionItem>(
            sharedTransactionsMap.size + olderSharedTransactionsMap.size,
        )
        for ((key, item) in sharedTransactionsMap) {
            combined[key] = item
        }
        for ((key, item) in olderSharedTransactionsMap) {
            combined.putIfAbsent(key, item)
        }
        return combined.values.sortedWith(
            compareByDescending<SharedTransactionItem> { it.createdAt }
                .thenByDescending { it.key },
        )
    }

    private fun computeHasMoreTransactions(): Boolean {
        val localMore = synchronized(localPageLock) { hasMoreLocal }
        val remoteMore = synchronized(sharedMapLock) { hasMoreRemote }
        return localMore || remoteMore
    }

    private inline fun updateMerged(transform: (EcosystemSnapshot) -> EcosystemSnapshot) {
        _snapshot.update { current ->
            val updated = transform(current)
            val merged = TransactionMerger.merge(
                localRecords = updated.localTransactions,
                sharedItems = updated.sharedTransactions,
                currentDeviceId = updated.myDeviceId,
            )
            updated.copy(
                mergedTransactions = merged,
                deviceCount = computeDeviceCount(updated.isOwner, updated.connectedDevices),
            )
        }
    }

    private fun computeDeviceCount(
        isOwner: Boolean,
        devices: List<ConnectedDeviceItem>,
    ): Int {
        if (!isOwner) return 1
        val activeRemote = devices.count { device -> device.status != "REVOKED" }
        return maxOf(1, activeRemote)
    }

    private fun readPermissionsSnapshot(currentOnline: Boolean): SystemPermissionsSnapshot {
        return try {
            SystemPermissionsSnapshot(
                notifGranted = PermissionHelper.isNotificationAccessGranted(context),
                smsGranted = PermissionHelper.hasSmsPermissions(context),
                batteryIgnored = PermissionHelper.isBatteryOptimizationIgnored(context),
                isOnline = currentOnline,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Unable to read permissions snapshot: ${e.javaClass.simpleName}")
            SystemPermissionsSnapshot(isOnline = currentOnline)
        }
    }
}
