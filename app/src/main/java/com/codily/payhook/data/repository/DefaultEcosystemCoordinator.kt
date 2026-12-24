package com.codily.payhook.data.repository

import android.content.Context
import android.util.Log
import com.codily.payhook.core.common.NetworkMonitor
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.core.security.PermissionHelper
import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.capture.TransactionMerger
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.EcosystemSnapshot
import com.codily.payhook.domain.model.SystemPermissionsSnapshot
import com.codily.payhook.domain.model.TransactionRetentionPolicy
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import com.codily.payhook.domain.update.AppUpdateRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Single source of truth coordinating local SQLite state, Firebase RTDB feeds,
 * app update checks, and device permissions across all screen ViewModels.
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
    @ApplicationScope private val appScope: CoroutineScope,
) : EcosystemCoordinator {

    companion object {
        private const val TAG = "EcosystemCoordinator"
    }

    private val _snapshot = MutableStateFlow(buildInitialSnapshot())
    override val snapshot: StateFlow<EcosystemSnapshot> = _snapshot.asStateFlow()

    private val _revocationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    override val revocationEvents: SharedFlow<Unit> = _revocationEvents.asSharedFlow()

    private val reloadTriggers = MutableSharedFlow<Unit>(
        extraBufferCapacity = 1,
        onBufferOverflow = BufferOverflow.DROP_OLDEST,
    )
    private val started = AtomicBoolean(false)

    private fun buildInitialSnapshot(): EcosystemSnapshot {
        return EcosystemSnapshot(
            isOwner = authRepository.isOwnerAuthenticated(),
            ownerUid = authRepository.getActiveEcosystemOwnerUid(),
            ownerEmail = authRepository.currentOwnerEmail(),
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
            performLocalReload()
        }

        appScope.launch {
            merge(transactionRepository.dataChangedFlow, reloadTriggers).collectLatest {
                performLocalReload()
            }
        }

        appScope.launch {
            preferencesRepository.preferencesChangedFlow.collect {
                refreshIdentityAndPermissions()
            }
        }

        appScope.launch {
            authRepository.activeOwnerUid.collect {
                refreshIdentityAndPermissions()
            }
        }

        appScope.launch {
            sharedTransactionRepository.observeLiveAlerts().collect { alerts ->
                if (!authRepository.getActiveEcosystemOwnerUid().isNullOrBlank() &&
                    !authRepository.currentUserUid().isNullOrBlank()
                ) {
                    alertNotifier.onLiveAlertsUpdated(alerts)
                }
            }
        }

        appScope.launch {
            sharedTransactionRepository.observeSharedTransactions().collect { items ->
                if (!authRepository.getActiveEcosystemOwnerUid().isNullOrBlank() &&
                    !authRepository.currentUserUid().isNullOrBlank()
                ) {
                    alertNotifier.onSharedFeedUpdated(items)
                }
                if (items.isNotEmpty()) {
                    PayHookDiagnosticsLogger.log(
                        DiagnosticSeverity.INFO,
                        "SYNC",
                        "Synced ${items.size} ecosystem transaction(s)",
                    )
                }
                updateMerged { current -> current.copy(sharedTransactions = items) }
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

        appScope.launch {
            val restUpdate = appUpdateRepository.checkForUpdateViaRest(force = true)
            if (restUpdate != null) {
                _snapshot.update { current -> current.copy(availableUpdate = restUpdate) }
            }
        }

        authRepository.ensureViewerSignedIn { ready ->
            refreshIdentityAndPermissions()
            if (ready) {
                registerOrUpdateCurrentDevice()
            }
        }
    }

    override fun reloadLocalAndConfig() {
        reloadTriggers.tryEmit(Unit)
    }

    private suspend fun performLocalReload() {
        val local = transactionRepository.getTransactionsPage(
            limit = 200,
            beforeTimestamp = null,
            beforeId = null,
        )
        val stats = transactionRepository.getStats()
        val perms = readPermissionsSnapshot(currentOnline = NetworkMonitor.isNetworkAvailable(context))
        updateMerged { current ->
            current.copy(
                isLocalLoaded = true,
                localTransactions = local,
                stats = stats,
                permissions = perms,
                isOwner = authRepository.isOwnerAuthenticated(),
                ownerUid = authRepository.getActiveEcosystemOwnerUid(),
                ownerEmail = authRepository.currentOwnerEmail(),
                isPairedUser = preferencesRepository.isPairedUserDevice(),
                isViewer = preferencesRepository.isPairedViewerDevice(),
                capabilities = deviceRepository.getCapabilities(),
                isListenerPaused = preferencesRepository.isListenerPaused(),
                isSharedPublishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                myDeviceId = preferencesRepository.getDeviceId(),
                myDeviceName = preferencesRepository.getDeviceName(),
            )
        }
    }

    override fun refreshIdentityAndPermissions() {
        appScope.launch {
            val perms = readPermissionsSnapshot(currentOnline = NetworkMonitor.isNetworkAvailable(context))
            val isOwner = authRepository.isOwnerAuthenticated()
            val email = authRepository.currentOwnerEmail()
            val ownerUid = authRepository.getActiveEcosystemOwnerUid()
            val isPaired = preferencesRepository.isPairedUserDevice()
            val isViewer = preferencesRepository.isPairedViewerDevice()
            val caps = deviceRepository.getCapabilities()
            val paused = preferencesRepository.isListenerPaused()
            val publish = preferencesRepository.isSharedFeedPublishEnabled()
            val myId = preferencesRepository.getDeviceId()
            val myName = preferencesRepository.getDeviceName()

            _snapshot.update { current ->
                val deviceChanged = current.myDeviceId != myId
                val updated = current.copy(
                    permissions = perms,
                    isOwner = isOwner,
                    ownerUid = ownerUid,
                    ownerEmail = email,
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
            if (preferencesRepository.isSharedFeedPublishEnabled()) {
                FirebaseSyncScheduler.enqueuePendingSync(
                    context = context,
                    publishEnabled = true,
                    replacePending = true,
                )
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

    override fun refreshAll() {
        if (NetworkMonitor.isNetworkAvailable(context)) {
            firebaseClients.ensureOnline()
            FirebaseSyncScheduler.enqueuePendingSync(
                context = context,
                publishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
                replacePending = false,
            )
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

    override fun removeLocalAndRemoteTransactions(
        localId: String?,
        remoteKeys: List<String>,
        onRemoteError: (Throwable) -> Unit,
    ) {
        appScope.launch {
            if (!localId.isNullOrBlank()) {
                transactionRepository.deleteTransaction(localId)
            } else {
                reloadLocalAndConfig()
            }
            if (remoteKeys.isNotEmpty()) {
                val keySet = remoteKeys.toSet()
                updateMerged { current ->
                    current.copy(
                        sharedTransactions = current.sharedTransactions.filterNot { item -> item.key in keySet },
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
                ownerEmail = authRepository.currentOwnerEmail(),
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
        authRepository.disconnectPairedStore()
        _revocationEvents.tryEmit(Unit)
        reloadLocalAndConfig()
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
