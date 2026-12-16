package com.codily.payhook.features.devices

import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.ConnectedDeviceItem
import com.codily.payhook.SharedTransactionsSync
import com.codily.payhook.TransactionQueueDb
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DevicesUiState(
    val isLoading: Boolean = true,
    val devices: List<ConnectedDeviceItem> = emptyList(),
    val myDeviceId: String = "",
    val myDeviceName: String = "",
    val myDeviceModel: String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android",
    val isOwner: Boolean = false,
    val ownerEmail: String? = null,
    val isPairedUser: Boolean = false,
    val capabilities: SharedTransactionsSync.EcosystemCapabilities =
        SharedTransactionsSync.resolveCapabilities(false, "", ""),
    val isPublishEnabled: Boolean = false,
    val isOnline: Boolean = true,
    val pendingSyncCount: Int = 0,
    val syncedCount: Int = 0,
)

@HiltViewModel
class DevicesViewModel @Inject constructor(
    private val coordinator: SharedEcosystemCoordinator,
    private val authRepository: AuthRepository,
    private val pairingRepository: PairingRepository,
    private val deviceRepository: DeviceRepository,
    private val sharedTransactionRepository: SharedTransactionRepository,
    private val transactionRepository: TransactionRepository,
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    val revocationEvents: SharedFlow<Unit> = coordinator.revocationEvents

    private val _syncMessages = MutableSharedFlow<Pair<String, Boolean>>(extraBufferCapacity = 4)
    val syncMessages: SharedFlow<Pair<String, Boolean>> = _syncMessages.asSharedFlow()

    val uiState: StateFlow<DevicesUiState> = coordinator.snapshot
        .map { snap ->
            DevicesUiState(
                isLoading = !snap.isLocalLoaded,
                devices = snap.connectedDevices,
                myDeviceId = snap.myDeviceId,
                myDeviceName = snap.myDeviceName,
                isOwner = snap.isOwner,
                ownerEmail = snap.ownerEmail,
                isPairedUser = snap.isPairedUser,
                capabilities = snap.capabilities,
                isPublishEnabled = snap.isSharedPublishEnabled,
                isOnline = snap.permissions.isOnline,
                pendingSyncCount = snap.stats.syncPending + snap.stats.syncFailed,
                syncedCount = snap.stats.synced,
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DevicesUiState(),
        )

    fun refresh() {
        coordinator.refreshAll()
    }

    fun registerOrUpdateCurrentDevice() {
        coordinator.registerOrUpdateCurrentDevice()
    }

    fun setSharedFeedPublishEnabled(enabled: Boolean) {
        preferencesRepository.setSharedFeedPublishEnabled(enabled)
    }

    fun createPairingToken(
        deviceName: String,
        role: String,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        pairingRepository.createPairingToken(deviceName, role, onResult)
    }

    fun claimPairingToken(
        rawCode: String,
        customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        pairingRepository.claimPairingToken(rawCode, customDeviceName) { result ->
            result.onSuccess {
                coordinator.refreshIdentityAndPermissions()
            }
            onResult(result)
        }
    }

    fun signInOwner(
        email: String,
        password: String,
        createAccount: Boolean,
        onResult: (Result<String>) -> Unit,
    ) {
        authRepository.signInOwner(email, password, createAccount) { result ->
            result.onSuccess {
                deviceRepository.registerOrUpdateCurrentDevice()
                coordinator.refreshAll()
            }
            onResult(result)
        }
    }

    fun signOutOwner(onComplete: () -> Unit) {
        authRepository.signOutOwner {
            coordinator.refreshAll()
            onComplete()
        }
    }

    fun disconnectPairedStore(onComplete: () -> Unit) {
        authRepository.disconnectPairedStore {
            coordinator.refreshAll()
            onComplete()
        }
    }

    fun renameDevice(
        deviceId: String,
        newName: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        deviceRepository.renameDevice(deviceId, newName) { result ->
            result.onSuccess {
                coordinator.refreshIdentityAndPermissions()
                coordinator.reloadLocalAndConfig()
            }
            onResult(result)
        }
    }

    fun updateDeviceRole(
        device: ConnectedDeviceItem,
        newRole: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        deviceRepository.updateDeviceRole(device, newRole, onResult)
    }

    fun revokeDevice(
        device: ConnectedDeviceItem,
        onResult: (Result<Unit>) -> Unit,
    ) {
        deviceRepository.revokeDevice(device, onResult)
    }

    fun clearSharedFeed(onResult: (Result<Unit>) -> Unit) {
        sharedTransactionRepository.clearSharedFeed(onResult)
    }

    fun syncAllLocalToSharedFeed() {
        viewModelScope.launch {
            val candidates = transactionRepository.getPendingSyncBatch(limit = 100)
                .ifEmpty { transactionRepository.getAllTransactions(limit = 100) }
            val syncable = candidates.filter {
                it.captureStatus != TransactionQueueDb.CAPTURE_UNMATCHED &&
                    it.captureStatus != TransactionQueueDb.CAPTURE_IGNORED
            }
            if (syncable.isEmpty()) {
                _syncMessages.tryEmit("All captured transactions are already up to date" to false)
                return@launch
            }
            sharedTransactionRepository.publishBatch(syncable) { result ->
                result.onSuccess { count ->
                    viewModelScope.launch {
                        for (record in syncable) {
                            val key = sharedTransactionRepository.buildTransactionKey(record)
                            transactionRepository.markSynced(record.id, key)
                        }
                        coordinator.reloadLocalAndConfig()
                        _syncMessages.tryEmit("Synced $count transactions" to false)
                    }
                }.onFailure { err ->
                    _syncMessages.tryEmit((err.message ?: "Sync failed") to true)
                }
            }
        }
    }
}
