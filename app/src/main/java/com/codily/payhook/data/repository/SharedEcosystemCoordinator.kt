package com.codily.payhook.data.repository

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.codily.payhook.AppUpdateInfo
import com.codily.payhook.AppUpdateManager
import com.codily.payhook.ConnectedDeviceItem
import com.codily.payhook.DisplayTransaction
import com.codily.payhook.PaymentAlertNotifier
import com.codily.payhook.PermissionHelper
import com.codily.payhook.SharedObserverHandle
import com.codily.payhook.SharedTransactionItem
import com.codily.payhook.SharedTransactionsSync
import com.codily.payhook.TransactionMerger
import com.codily.payhook.TransactionRecord
import com.codily.payhook.TransactionStats
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

data class SystemPermissionsSnapshot(
    val notifGranted: Boolean = false,
    val smsGranted: Boolean = false,
    val batteryIgnored: Boolean = false,
    val isOnline: Boolean = true,
)

data class EcosystemSnapshot(
    val isLocalLoaded: Boolean = false,
    val localTransactions: List<TransactionRecord> = emptyList(),
    val sharedTransactions: List<SharedTransactionItem> = emptyList(),
    val mergedTransactions: List<DisplayTransaction> = emptyList(),
    val connectedDevices: List<ConnectedDeviceItem> = emptyList(),
    val stats: TransactionStats = TransactionStats(total = 0),
    val permissions: SystemPermissionsSnapshot = SystemPermissionsSnapshot(),
    val availableUpdate: AppUpdateInfo? = null,
    val isOwner: Boolean = false,
    val ownerUid: String? = null,
    val ownerEmail: String? = null,
    val isPairedUser: Boolean = false,
    val isViewer: Boolean = false,
    val capabilities: SharedTransactionsSync.EcosystemCapabilities =
        SharedTransactionsSync.resolveCapabilities(false, "", ""),
    val isListenerPaused: Boolean = false,
    val isSharedPublishEnabled: Boolean = false,
    val myDeviceId: String = "",
    val myDeviceName: String = "",
    val deviceCount: Int = 1,
)

/**
 * Single source of truth coordinating local SQLite state, Firebase RTDB feeds,
 * and device permissions across all screen ViewModels.
 */
@Singleton
class SharedEcosystemCoordinator @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val deviceRepository: DeviceRepository,
    private val sharedTransactionRepository: SharedTransactionRepository,
    private val transactionRepository: TransactionRepository,
    private val preferencesRepository: PreferencesRepository,
) {

    companion object {
        private const val TAG = "EcosystemCoordinator"
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _snapshot = MutableStateFlow(buildInitialSnapshot())
    val snapshot: StateFlow<EcosystemSnapshot> = _snapshot.asStateFlow()

    private val _revocationEvents = MutableSharedFlow<Unit>(extraBufferCapacity = 2)
    val revocationEvents: SharedFlow<Unit> = _revocationEvents.asSharedFlow()

    private var initialized = false
    private var updateObserver: SharedObserverHandle? = null

    private fun buildInitialSnapshot(): EcosystemSnapshot {
        val isOwner = authRepository.isOwnerAuthenticated()
        return EcosystemSnapshot(
            isOwner = isOwner,
            ownerUid = authRepository.getActiveEcosystemOwnerUid(),
            ownerEmail = authRepository.currentOwnerEmail(),
            isPairedUser = preferencesRepository.isPairedUserDevice(),
            isViewer = preferencesRepository.isPairedViewerDevice(),
            capabilities = deviceRepository.getCapabilities(),
            isListenerPaused = preferencesRepository.isListenerPaused(),
            isSharedPublishEnabled = preferencesRepository.isSharedFeedPublishEnabled(),
            myDeviceId = preferencesRepository.getDeviceId(),
            myDeviceName = preferencesRepository.getDeviceName(),
            permissions = readPermissionsSnapshot(currentOnline = isNetworkAvailable()),
        )
    }

    fun startIfNeeded() {
        if (initialized) return
        initialized = true

        scope.launch {
            transactionRepository.pruneOldTransactions(preferencesRepository.getRetentionDays())
            reloadLocalAndConfig()
        }

        scope.launch {
            transactionRepository.dataChangedFlow.collect {
                reloadLocalAndConfig()
            }
        }

        scope.launch {
            preferencesRepository.preferencesChangedFlow.collect {
                refreshIdentityAndPermissions()
            }
        }

        scope.launch {
            authRepository.activeOwnerUid.collect {
                refreshIdentityAndPermissions()
            }
        }

        scope.launch {
            sharedTransactionRepository.observeSharedTransactions().collect { items ->
                PaymentAlertNotifier.onSharedFeedUpdated(context, items)
                if (items.isNotEmpty()) {
                    PayHookDiagnosticsLogger.log(
                        DiagnosticSeverity.INFO,
                        "SYNC",
                        "Synced ${items.size} ecosystem transaction(s)",
                    )
                }
                updateMerged { it.copy(sharedTransactions = items) }
            }
        }

        scope.launch {
            deviceRepository.observeDevices().collect { devices ->
                handleRemoteDevicesUpdate(devices)
            }
        }

        // App update metadata is public Firebase configuration. Observe it regardless
        // of whether the user has signed in or completed device pairing.
        startUpdateObserver(forceRestCheck = true)

        authRepository.ensureViewerSignedIn { ready ->
            refreshIdentityAndPermissions()
            if (ready) {
                registerOrUpdateCurrentDevice()
            }
        }
    }

    private fun handleUpdateMetadataResult(info: AppUpdateInfo?) {
        Log.d(
            TAG,
            "Update metadata result: ${info?.latestVersionName ?: "no applicable update"}",
        )
        _snapshot.update { it.copy(availableUpdate = info) }
    }

    @Synchronized
    private fun startUpdateObserver(forceRestCheck: Boolean = false) {
        if (updateObserver == null) {
            updateObserver = AppUpdateManager.observeUpdates(
                context = context,
                onCancelled = {
                    synchronized(this@SharedEcosystemCoordinator) {
                        AppUpdateManager.removeObserver(updateObserver)
                        updateObserver = null
                    }
                },
                onUpdate = ::handleUpdateMetadataResult,
            )

            if (updateObserver == null) {
                Log.w(TAG, "Update observer could not be created; check Firebase initialization")
            }
        }

        AppUpdateManager.checkForUpdateViaRest(
            context = context,
            force = forceRestCheck,
            onResult = ::handleUpdateMetadataResult,
        )
    }

    fun reloadLocalAndConfig() {
        scope.launch {
            val local = transactionRepository.getTransactionsPage(
                limit = 200,
                beforeTimestamp = null,
                beforeId = null,
            )
            val stats = transactionRepository.getStats()
            val perms = readPermissionsSnapshot(currentOnline = isNetworkAvailable())
            updateMerged { current ->
                current.copy(
                    isLocalLoaded = true,
                    localTransactions = local,
                    stats = stats,
                    permissions = perms,
                    isOwner = authRepository.isOwnerAuthenticated(),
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
    }

    fun refreshIdentityAndPermissions() {
        val perms = readPermissionsSnapshot(currentOnline = isNetworkAvailable())
        val isOwner = authRepository.isOwnerAuthenticated()
        val email = authRepository.currentOwnerEmail()
        val isPaired = preferencesRepository.isPairedUserDevice()
        val isViewer = preferencesRepository.isPairedViewerDevice()
        val caps = deviceRepository.getCapabilities()
        val paused = preferencesRepository.isListenerPaused()
        val publish = preferencesRepository.isSharedFeedPublishEnabled()
        val myId = preferencesRepository.getDeviceId()
        val myName = preferencesRepository.getDeviceName()

        _snapshot.update { current ->
            val deviceChanged = current.myDeviceId != myId
            val isOwner = authRepository.isOwnerAuthenticated()
            val updated = current.copy(
                permissions = perms,
                isOwner = isOwner,
                ownerUid = authRepository.getActiveEcosystemOwnerUid(),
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
                    )
                )
            } else {
                updated
            }
        }
    }

    fun setOnline(isOnline: Boolean) {
        val wasOnline = _snapshot.value.permissions.isOnline
        _snapshot.update { current ->
            current.copy(permissions = current.permissions.copy(isOnline = isOnline))
        }
        if (!wasOnline && isOnline) {
            startUpdateObserver(forceRestCheck = _snapshot.value.availableUpdate == null)
        }
    }

    fun registerOrUpdateCurrentDevice() {
        deviceRepository.registerOrUpdateCurrentDevice {
            onDeviceRevoked()
        }
    }

    fun refreshAll() {
        registerOrUpdateCurrentDevice()
        reloadLocalAndConfig()
        startUpdateObserver(forceRestCheck = false)
    }

    fun removeLocalAndRemoteTransactions(
        localId: String?,
        remoteKeys: List<String>,
        onRemoteError: (Throwable) -> Unit,
    ) {
        scope.launch {
            if (!localId.isNullOrBlank()) {
                transactionRepository.deleteTransaction(localId)
            }
            if (remoteKeys.isNotEmpty()) {
                val keySet = remoteKeys.toSet()
                updateMerged { current ->
                    current.copy(
                        sharedTransactions = current.sharedTransactions.filterNot { it.key in keySet }
                    )
                }
                sharedTransactionRepository.deleteTransactions(remoteKeys) { result ->
                    result.onFailure { onRemoteError(it) }
                }
            }
            reloadLocalAndConfig()
        }
    }

    private fun handleRemoteDevicesUpdate(devices: List<ConnectedDeviceItem>) {
        val myId = preferencesRepository.getDeviceId()
        val isOwner = authRepository.isOwnerAuthenticated()
        val myRemote = devices.firstOrNull { it.deviceId == myId }

        if (!isOwner && preferencesRepository.isPairedUserDevice()) {
            val wasRevoked = (myRemote?.status == "REVOKED") ||
                (devices.isNotEmpty() && myRemote == null)
            if (wasRevoked) {
                onDeviceRevoked()
                return
            } else if (myRemote != null) {
                if (myRemote.role != com.codily.payhook.SecurePrefs.getPairedDeviceRole(context)) {
                    com.codily.payhook.SecurePrefs.setPairedDeviceRole(context, myRemote.role)
                    preferencesRepository.setSharedFeedPublishEnabled(myRemote.role == "RELAY")
                }
                if (myRemote.deviceName != preferencesRepository.getDeviceName()) {
                    com.codily.payhook.SecurePrefs.setDeviceName(context, myRemote.deviceName)
                    scope.launch {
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
        val activeRemote = devices.count { it.status != "REVOKED" }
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

    private fun isNetworkAvailable(): Boolean {
        return try {
            val cm = context.getSystemService(ConnectivityManager::class.java) ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }
}
