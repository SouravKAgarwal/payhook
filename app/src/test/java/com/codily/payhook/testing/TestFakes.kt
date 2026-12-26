package com.codily.payhook.testing

import android.graphics.Bitmap
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.EcosystemCapabilities
import com.codily.payhook.domain.model.EcosystemSnapshot
import com.codily.payhook.domain.model.MerchantProfileRecord
import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.RemoteTransactionPage
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionStats
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.qr.ParsedUpiUri
import com.codily.payhook.domain.qr.QrGenerationRepository
import com.codily.payhook.domain.qr.SharedQrRecord
import com.codily.payhook.domain.qr.SharedQrRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

class FakeEcosystemCoordinator(
    initialSnapshot: EcosystemSnapshot = EcosystemSnapshot(
        isLocalLoaded = true,
        myDeviceId = "dev-local",
        myDeviceName = "Counter 1",
    ),
) : EcosystemCoordinator {

    private val _snapshot = MutableStateFlow(initialSnapshot)
    override val snapshot: StateFlow<EcosystemSnapshot> = _snapshot.asStateFlow()

    private val _revocationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val revocationEvents: SharedFlow<Unit> = _revocationEvents.asSharedFlow()

    var reloadCalls = 0
    var identityRefreshCalls = 0
    var refreshCalls = 0
    var loadMoreCalls = 0
    val removedRequests = mutableListOf<Pair<String?, List<String>>>()
    var nextRemoteDeleteError: Throwable? = null

    override fun startIfNeeded() = Unit
    override fun refreshAll() { refreshCalls++ }
    override fun refreshIdentityAndPermissions() { identityRefreshCalls++ }
    override fun reloadLocalAndConfig() { reloadCalls++ }

    override fun setOnline(isOnline: Boolean) {
        _snapshot.update { it.copy(permissions = it.permissions.copy(isOnline = isOnline)) }
    }

    override fun registerOrUpdateCurrentDevice() = Unit

    fun setSnapshot(snapshot: EcosystemSnapshot) {
        _snapshot.value = snapshot
    }

    fun emitRevocation() {
        _revocationEvents.tryEmit(Unit)
    }

    override fun removeLocalAndRemoteTransactions(
        localId: String?,
        remoteKeys: List<String>,
        onRemoteError: (Throwable) -> Unit,
    ) {
        removedRequests.add(localId to remoteKeys)
        nextRemoteDeleteError?.let(onRemoteError)
    }

    override fun loadMoreTransactions() {
        loadMoreCalls++
    }
}

class FakePreferencesRepository(
    private var deviceId: String = "dev-local",
    private var deviceName: String = "Main Counter",
    private var pairedRole: String = "",
    private var pairedOwnerUid: String = "",
) : PreferencesRepository {

    private val _changed = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val preferencesChangedFlow: Flow<Unit> = _changed.asSharedFlow()

    private var onboardingComplete = true
    private var listenerPaused = false
    private var sharedFeedPublish = false
    private var smsAntiSpoof = true
    private var bankSms = true
    private var paymentAlerts = true
    private var soundbox = false
    private var biometricLock = false
    private var themeMode = ThemeHelper.MODE_SYSTEM
    private var lastUpdateVersionCode = 0L

    override fun getDeviceId(): String = deviceId
    override fun setDeviceId(deviceId: String) {
        this.deviceId = deviceId
    }

    override fun getDeviceName(): String = deviceName
    override fun setDeviceName(name: String) {
        this.deviceName = name
        notifyChanged()
    }

    override fun getPairedDeviceRole(): String = pairedRole
    override fun setPairedDeviceRole(role: String) {
        this.pairedRole = role
        notifyChanged()
    }

    override fun getPairedOwnerUid(): String = pairedOwnerUid
    override fun setPairedOwnerUid(ownerUid: String) {
        this.pairedOwnerUid = ownerUid
        notifyChanged()
    }

    override fun isPairedRelayDevice(): Boolean = (pairedOwnerUid.isNotBlank()) && (pairedRole == "RELAY")
    override fun isPairedUserDevice(): Boolean = pairedOwnerUid.isNotBlank()
    override fun isPairedViewerDevice(): Boolean = (pairedOwnerUid.isNotBlank()) && (pairedRole == "VIEWER")
    override fun canListenForPayments(): Boolean = !isPairedViewerDevice()

    override fun clearPairing() {
        pairedRole = ""
        pairedOwnerUid = ""
        notifyChanged()
    }

    override fun isOnboardingComplete(): Boolean = onboardingComplete
    override fun setOnboardingComplete(complete: Boolean) {
        onboardingComplete = complete
    }

    override fun isListenerPaused(): Boolean = listenerPaused
    override fun setListenerPaused(paused: Boolean) {
        listenerPaused = paused
        notifyChanged()
    }

    override fun isSharedFeedPublishEnabled(): Boolean = sharedFeedPublish
    override fun setSharedFeedPublishEnabled(enabled: Boolean) {
        sharedFeedPublish = enabled
        notifyChanged()
    }

    override fun isSmsAntiSpoofEnabled(): Boolean = smsAntiSpoof
    override fun setSmsAntiSpoofEnabled(enabled: Boolean) {
        smsAntiSpoof = enabled
        notifyChanged()
    }

    override fun isBankSmsEnabled(): Boolean = bankSms
    override fun setBankSmsEnabled(enabled: Boolean) {
        bankSms = enabled
        notifyChanged()
    }

    override fun isPaymentAlertsEnabled(): Boolean = paymentAlerts
    override fun setPaymentAlertsEnabled(enabled: Boolean) {
        paymentAlerts = enabled
        notifyChanged()
    }

    override fun isSoundboxEnabled(): Boolean = soundbox
    override fun setSoundboxEnabled(enabled: Boolean) {
        soundbox = enabled
        notifyChanged()
    }

    override fun isBiometricLockEnabled(): Boolean = biometricLock
    override fun setBiometricLockEnabled(enabled: Boolean) {
        biometricLock = enabled
        notifyChanged()
    }

    override fun getThemeMode(): String = themeMode
    override fun setThemeMode(mode: String) {
        themeMode = ThemeHelper.normalizeMode(mode)
        notifyChanged()
    }

    override fun getLastNotifiedUpdateVersionCode(): Long = lastUpdateVersionCode
    override fun setLastNotifiedUpdateVersionCode(versionCode: Long) {
        lastUpdateVersionCode = versionCode
    }

    override fun notifyChanged() {
        _changed.tryEmit(Unit)
    }
}

class FakeTransactionRepository(
    initialRecords: List<TransactionRecord> = emptyList(),
) : TransactionRepository {

    private val _dataChanged = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    override val dataChangedFlow: Flow<Unit> = _dataChanged.asSharedFlow()

    val records = initialRecords.toMutableList()
    var clearAllCalled = false

    override fun notifyDataChanged() {
        _dataChanged.tryEmit(Unit)
    }

    override suspend fun getAllTransactions(limit: Int): List<TransactionRecord> =
        records.sortedByDescending { it.transactionTimestamp }.take(limit)

    override suspend fun getTransactionsPage(
        limit: Int,
        beforeTimestamp: Long?,
        beforeId: String?,
    ): List<TransactionRecord> = getAllTransactions(limit)

    override suspend fun getStats(): TransactionStats {
        val captured = records.count { it.captureStatus == TransactionStatus.CAPTURE_CAPTURED }
        val enriched = records.count { it.captureStatus == TransactionStatus.CAPTURE_ENRICHED }
        val unmatched = records.count { it.captureStatus == TransactionStatus.CAPTURE_UNMATCHED }
        return TransactionStats(
            total = captured + enriched,
            captured = captured,
            enriched = enriched,
            unmatched = unmatched,
            synced = records.count { it.syncStatus == TransactionStatus.SYNC_SYNCED },
            syncPending = records.count { it.syncStatus == TransactionStatus.SYNC_PENDING },
            syncFailed = records.count { it.syncStatus == TransactionStatus.SYNC_FAILED },
            localOnly = records.count { it.syncStatus == TransactionStatus.SYNC_LOCAL_ONLY },
        )
    }

    override suspend fun pruneOldTransactions(retentionDays: Int) = Unit

    override suspend fun deleteTransaction(id: String) {
        records.removeAll { it.id == id }
    }

    override suspend fun getPendingSyncBatch(limit: Int): List<TransactionRecord> =
        records.filter {
            (it.syncStatus == TransactionStatus.SYNC_PENDING) ||
                (it.syncStatus == TransactionStatus.SYNC_FAILED)
        }.take(limit)

    override suspend fun markSyncedBatch(updates: List<Pair<String, String?>>) {
        val keyMap = updates.toMap()
        for (i in records.indices) {
            val rec = records[i]
            if (keyMap.containsKey(rec.id)) {
                records[i] = rec.copy(
                    syncStatus = TransactionStatus.SYNC_SYNCED,
                    firebaseKey = keyMap[rec.id] ?: rec.firebaseKey,
                )
            }
        }
    }

    override suspend fun clearAll() {
        clearAllCalled = true
        records.clear()
    }

    override suspend fun updateDeviceNameForDeviceId(deviceId: String, newName: String) {
        for (i in records.indices) {
            val rec = records[i]
            if (rec.deviceId == deviceId) {
                records[i] = rec.copy(deviceName = newName)
            }
        }
    }
}

class FakeQrGenerationRepository(
    initialProfile: MerchantProfileRecord? = null,
) : QrGenerationRepository {

    private val _merchantProfile = MutableStateFlow(initialProfile)
    override val merchantProfile: StateFlow<MerchantProfileRecord?> = _merchantProfile.asStateFlow()

    var generateBitmapCalls = 0
    var nextBitmap: Bitmap? = null
    var nextDecodeResult: Result<ParsedUpiUri> =
        Result.failure(IllegalArgumentException("No QR decoded"))

    override suspend fun loadMerchantProfile(): MerchantProfileRecord? = _merchantProfile.value

    override suspend fun saveMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        baseUpiUri: String?,
    ): MerchantProfileRecord {
        val now = System.currentTimeMillis()
        val record = MerchantProfileRecord(
            upiId = upiId,
            payeeName = payeeName,
            defaultNote = defaultNote,
            baseUpiUri = baseUpiUri,
            createdAt = _merchantProfile.value?.createdAt ?: now,
            updatedAt = now,
        )
        _merchantProfile.value = record
        return record
    }

    override suspend fun generateQrBitmap(upiUri: String, sizePx: Int): Bitmap? {
        generateBitmapCalls++
        return nextBitmap
    }

    override suspend fun decodeQrFromUri(uriString: String): Result<ParsedUpiUri> = nextDecodeResult
}

class FakeSharedQrRepository(
    initialRecord: SharedQrRecord? = null,
) : SharedQrRepository {

    private val sharedQrFlow = MutableStateFlow(initialRecord)
    val publishedRecords = mutableListOf<SharedQrRecord>()

    fun emitSharedQr(record: SharedQrRecord?) {
        sharedQrFlow.value = record
    }

    override fun observeSharedQr(ownerUid: String?): Flow<SharedQrRecord?> = sharedQrFlow

    override suspend fun publishSharedQr(record: SharedQrRecord): Result<Unit> {
        publishedRecords.add(record)
        sharedQrFlow.value = record
        return Result.success(Unit)
    }

    override suspend fun clearSharedQr(): Result<Unit> {
        sharedQrFlow.value = null
        return Result.success(Unit)
    }
}

class FakeSharedTransactionRepository : SharedTransactionRepository {

    val feed = MutableStateFlow<List<SharedTransactionItem>>(emptyList())
    val sharedEventsFlow = MutableSharedFlow<RemoteFeedEvent>(extraBufferCapacity = 64)
    val publishedBatches = mutableListOf<List<TransactionRecord>>()
    val publishedWrites = mutableListOf<Pair<TransactionRecord, String>>()
    var nextBatchResult: Result<Int>? = null
    var nextPublishResult: Result<String>? = null
    var publishHandler: ((TransactionRecord, (Result<String>) -> Unit) -> Unit)? = null
    var transactionPublishHandler: ((TransactionRecord, String, (Result<String>) -> Unit) -> Unit)? = null
    var olderPageHandler: ((Long, String, Int) -> Result<RemoteTransactionPage>)? = null

    override fun buildTransactionKey(record: TransactionRecord): String =
        record.firebaseKey ?: "tx_${record.transactionTimestamp}_${record.id}"

    override fun publishIfEnabled(
        record: TransactionRecord,
        onResult: ((Result<String>) -> Unit)?,
    ) {
        val handler = publishHandler
        if (handler != null) {
            handler.invoke(record) { result -> onResult?.invoke(result) }
            return
        }
        val result = nextPublishResult ?: Result.success(buildTransactionKey(record))
        onResult?.invoke(result)
    }

    override fun publishTransaction(
        record: TransactionRecord,
        firebaseKey: String,
        onResult: (Result<String>) -> Unit,
    ) {
        publishedWrites.add(record to firebaseKey)
        val handler = transactionPublishHandler
        if (handler != null) {
            handler.invoke(record, firebaseKey, onResult)
            return
        }
        val legacyHandler = publishHandler
        if (legacyHandler != null) {
            legacyHandler.invoke(record, onResult)
            return
        }
        onResult(nextPublishResult ?: Result.success(firebaseKey))
    }

    override fun publishBatch(
        records: List<TransactionRecord>,
        onResult: (Result<Int>) -> Unit,
    ) {
        publishedBatches.add(records)
        onResult(nextBatchResult ?: Result.success(records.size))
    }

    override fun deleteTransactions(
        keys: Collection<String>,
        onResult: (Result<Unit>) -> Unit,
    ) {
        onResult(Result.success(Unit))
    }

    override fun clearSharedFeed(onResult: (Result<Unit>) -> Unit) {
        feed.value = emptyList()
        onResult(Result.success(Unit))
    }

    override fun observeSharedTransactions(): Flow<List<SharedTransactionItem>> = feed

    override fun observeSharedTransactionEvents(): Flow<RemoteFeedEvent> = sharedEventsFlow

    override suspend fun fetchOlderTransactions(
        beforeCreatedAt: Long,
        beforeKey: String,
        limit: Int,
    ): Result<RemoteTransactionPage> {
        val handler = olderPageHandler
        if (handler != null) {
            return handler.invoke(beforeCreatedAt, beforeKey, limit)
        }
        return Result.success(RemoteTransactionPage(items = emptyList(), hasMore = false))
    }
}

class FakeAuthRepository(
    ownerAuthenticated: Boolean = false,
    ownerUid: String? = null,
    private val ownerEmail: String? = "owner@store.test",
) : AuthRepository {

    private val _activeOwnerUid = MutableStateFlow(ownerUid)
    override val activeOwnerUid: StateFlow<String?> = _activeOwnerUid.asStateFlow()

    var ownerSignedIn = ownerAuthenticated

    private val _currentUserUid = MutableStateFlow(
        if (ownerAuthenticated) ownerUid else "anon-uid",
    )
    override val currentUserUidFlow: StateFlow<String?> = _currentUserUid.asStateFlow()

    override fun isOwnerAuthenticated(): Boolean = ownerSignedIn
    override fun currentOwnerEmail(): String? = if (ownerSignedIn) ownerEmail else null
    override fun currentUserUid(): String? = if (ownerSignedIn) _activeOwnerUid.value else _currentUserUid.value
    override fun getActiveEcosystemOwnerUid(): String? = _activeOwnerUid.value
    override fun refreshSession() {
        _currentUserUid.value = currentUserUid()
    }
    override fun ensureViewerSignedIn(onReady: (Boolean) -> Unit) = onReady(true)
    override suspend fun awaitViewerSignedIn(): Boolean = true

    override fun signInOwner(
        email: String,
        password: String,
        createAccount: Boolean,
        onResult: (Result<String>) -> Unit,
    ) {
        ownerSignedIn = true
        _activeOwnerUid.value = "owner-uid-1"
        _currentUserUid.value = "owner-uid-1"
        onResult(Result.success(email))
    }

    override fun signOutOwner(onComplete: () -> Unit) {
        ownerSignedIn = false
        _activeOwnerUid.value = null
        _currentUserUid.value = "anon-uid"
        onComplete()
    }

    override fun disconnectPairedStore(onComplete: () -> Unit) {
        _activeOwnerUid.value = null
        onComplete()
    }
}

class FakeDeviceRepository(
    private val caps: EcosystemCapabilities = EcosystemCapabilities.resolve(false, "", ""),
) : DeviceRepository {

    private val devices = MutableStateFlow<List<ConnectedDeviceItem>>(emptyList())

    override fun getCapabilities(): EcosystemCapabilities = caps
    override fun registerOrUpdateCurrentDevice(onRevoked: (() -> Unit)?) = Unit
    override fun renameDevice(deviceId: String, newName: String, onResult: (Result<Unit>) -> Unit) =
        onResult(Result.success(Unit))
    override fun updateDeviceRole(device: ConnectedDeviceItem, newRole: String, onResult: (Result<Unit>) -> Unit) =
        onResult(Result.success(Unit))
    override fun revokeDevice(device: ConnectedDeviceItem, onResult: (Result<Unit>) -> Unit) =
        onResult(Result.success(Unit))
    override fun observeDevices(): Flow<List<ConnectedDeviceItem>> = devices
}

class FakePairingRepository : PairingRepository {
    override fun createPairingToken(
        deviceName: String,
        role: String,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        onResult(
            Result.success(
                ConnectedDeviceItem(
                    deviceId = "dev-new",
                    deviceName = deviceName,
                    model = "Pixel",
                    role = role,
                    status = "PENDING",
                    pairingCode = "PHK-ABCDEFGHJKLMNPQRSTUVWXYZ23",
                    ownerUid = "owner-uid-1",
                ),
            ),
        )
    }

    override fun claimPairingToken(
        rawToken: String,
        customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        onResult(
            Result.success(
                ConnectedDeviceItem(
                    deviceId = "dev-paired",
                    deviceName = customDeviceName ?: "Counter 2",
                    model = "Pixel",
                    role = "RELAY",
                    status = "ONLINE",
                    ownerUid = "owner-uid-1",
                ),
            ),
        )
    }
}
