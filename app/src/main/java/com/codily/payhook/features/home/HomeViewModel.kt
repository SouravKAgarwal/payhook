package com.codily.payhook.features.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.AppUpdateInfo
import com.codily.payhook.DisplayTransaction
import com.codily.payhook.TransactionStats
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import com.codily.payhook.domain.qr.EmptyQrGenerationRepository
import com.codily.payhook.domain.qr.EmptySharedQrRepository
import com.codily.payhook.domain.qr.QrGenerationRepository
import com.codily.payhook.domain.qr.SharedQrRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import javax.inject.Inject

data class HomeUiState(
    val isLoading: Boolean = true,
    val mergedTransactions: List<DisplayTransaction> = emptyList(),
    val stats: TransactionStats = TransactionStats(total = 0),
    val isOwner: Boolean = false,
    val isPairedUser: Boolean = false,
    val canListen: Boolean = true,
    val notifGranted: Boolean = true,
    val isListenerPaused: Boolean = false,
    val deviceCount: Int = 1,
    val myDeviceName: String = "",
    val merchantPayeeName: String = "",
    val merchantUpiId: String = "",
    val isOnline: Boolean = true,
    val availableUpdate: AppUpdateInfo? = null,
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class HomeViewModel @Inject constructor(
    private val coordinator: SharedEcosystemCoordinator,
    private val qrRepository: QrGenerationRepository,
    private val sharedQrRepository: SharedQrRepository,
) : ViewModel() {

    constructor(coordinator: SharedEcosystemCoordinator) : this(
        coordinator = coordinator,
        qrRepository = EmptyQrGenerationRepository,
        sharedQrRepository = EmptySharedQrRepository,
    )

    constructor(
        coordinator: SharedEcosystemCoordinator,
        qrRepository: QrGenerationRepository,
    ) : this(
        coordinator = coordinator,
        qrRepository = qrRepository,
        sharedQrRepository = EmptySharedQrRepository,
    )

    init {
        viewModelScope.launch {
            qrRepository.loadMerchantProfile()
        }
    }

    private val sharedQrFlow = coordinator.snapshot
        .map { it.ownerUid }
        .distinctUntilChanged()
        .flatMapLatest { ownerUid ->
            if (ownerUid.isNullOrBlank()) flowOf(null)
            else sharedQrRepository.observeSharedQr(ownerUid)
        }

    val uiState: StateFlow<HomeUiState> = combine(
        coordinator.snapshot,
        qrRepository.merchantProfile,
        sharedQrFlow,
    ) { snap, profile, sharedQr ->
        val useShared = snap.isPairedUser && !snap.isOwner
        HomeUiState(
            isLoading = !snap.isLocalLoaded,
            mergedTransactions = snap.mergedTransactions,
            stats = snap.stats,
            isOwner = snap.isOwner,
            isPairedUser = snap.isPairedUser,
            canListen = snap.capabilities.canListen,
            notifGranted = snap.permissions.notifGranted,
            isListenerPaused = snap.isListenerPaused,
            deviceCount = snap.deviceCount,
            myDeviceName = snap.myDeviceName,
            merchantPayeeName = if (useShared) sharedQr?.payeeName.orEmpty() else profile?.payeeName.orEmpty(),
            merchantUpiId = if (useShared) sharedQr?.upiId.orEmpty() else profile?.upiId.orEmpty(),
            isOnline = snap.permissions.isOnline,
            availableUpdate = snap.availableUpdate,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000L),
        initialValue = HomeUiState(),
    )

    fun refresh() {
        coordinator.refreshAll()
    }
}
