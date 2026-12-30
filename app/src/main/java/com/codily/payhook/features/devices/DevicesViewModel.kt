package com.codily.payhook.features.devices

import android.graphics.Bitmap
import android.os.Build
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.data.qr.ZxingQrGenerator
import com.codily.payhook.di.DefaultDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.EcosystemCapabilities
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import javax.inject.Inject

data class DevicesUiState(
    val isLoading: Boolean = true,
    val devices: List<ConnectedDeviceItem> = emptyList(),
    val myDeviceId: String = "",
    val myDeviceName: String = "",
    val myDeviceModel: String = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android",
    val isOwner: Boolean = false,
    val ownerName: String? = null,
    val isPairedUser: Boolean = false,
    val capabilities: EcosystemCapabilities = EcosystemCapabilities.resolve(
        isOwnerSignedIn = false,
        pairedRole = "",
        pairedOwnerUid = "",
    ),
    val isPublishEnabled: Boolean = false,
    val isOnline: Boolean = true,
    val pendingSyncCount: Int = 0,
    val syncedCount: Int = 0,
)

@HiltViewModel
class DevicesViewModel @Inject constructor(
    private val coordinator: EcosystemCoordinator,
    private val authRepository: AuthRepository,
    private val pairingRepository: PairingRepository,
    private val deviceRepository: DeviceRepository,
    private val sharedTransactionRepository: SharedTransactionRepository,
    private val preferencesRepository: PreferencesRepository,
    private val qrGenerator: ZxingQrGenerator,
    private val alertNotifier: PaymentAlertNotifier,
    @DefaultDispatcher private val computeDispatcher: CoroutineDispatcher,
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
                myDeviceModel = Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android",
                isOwner = snap.isOwner,
                ownerName = snap.ownerName,
                isPairedUser = snap.isPairedUser,
                capabilities = snap.capabilities,
                isPublishEnabled = snap.isSharedPublishEnabled,
                isOnline = snap.permissions.isOnline,
                pendingSyncCount = snap.stats.syncPending + snap.stats.syncFailed + snap.stats.localOnly,
                syncedCount = snap.stats.synced,
            )
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = DevicesUiState(),
        )

    fun setSharedFeedPublishEnabled(enabled: Boolean) {
        preferencesRepository.setSharedFeedPublishEnabled(enabled)
        coordinator.refreshIdentityAndPermissions()
    }

    fun generatePairingQrBitmap(payload: String, onReady: (Bitmap?) -> Unit) {
        viewModelScope.launch {
            val bitmap = withContext(computeDispatcher) {
                qrGenerator.generate(payload = payload, sizePx = 720, margin = 2)
            }
            onReady(bitmap)
        }
    }

    fun resetAlertBaseline() {
        alertNotifier.resetBaseline()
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
            if (result.isSuccess) {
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
        authRepository.signIn(email, password, createAccount, joiningTeam = false) { result ->
            if (result.isSuccess) {
                preferencesRepository.setOnboardingComplete(true)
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
            if (result.isSuccess) {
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
            try {
                coordinator.syncAllLocal()
                _syncMessages.tryEmit("Payment sync requested" to false)
            } catch (e: IllegalStateException) {
                _syncMessages.tryEmit((e.message ?: "Sync unavailable") to true)
            }
        }
    }
}
