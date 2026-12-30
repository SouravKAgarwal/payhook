package com.codily.payhook.features.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.AppUpdateInfo
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStats
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import javax.inject.Inject

data class HomeUiState(
    val isLoading: Boolean = true,
    val isSyncDelayed: Boolean = false,
    val mergedTransactions: List<DisplayTransaction> = emptyList(),
    val stats: TransactionStats = TransactionStats(total = 0),
    val isOwner: Boolean = false,
    val isPairedUser: Boolean = false,
    val canListen: Boolean = true,
    val notifGranted: Boolean = true,
    val isListenerPaused: Boolean = false,
    val deviceCount: Int = 1,
    val myDeviceName: String = "",
    val isOnline: Boolean = true,
    val availableUpdate: AppUpdateInfo? = null,
)

@HiltViewModel
class HomeViewModel @Inject constructor(
    coordinator: EcosystemCoordinator,
) : ViewModel() {

    val uiState: StateFlow<HomeUiState> = coordinator.snapshot
        .map { snap ->
            HomeUiState(
                isLoading = snap.isLoadingTransactions,
                isSyncDelayed = snap.waitingForSharedPayments && snap.isSharedLoadDelayed,
                mergedTransactions = snap.mergedTransactions,
                stats = snap.stats,
                isOwner = snap.isOwner,
                isPairedUser = snap.isPairedUser,
                canListen = snap.capabilities.canListen,
                notifGranted = snap.permissions.notifGranted,
                isListenerPaused = snap.isListenerPaused,
                deviceCount = snap.deviceCount,
                myDeviceName = snap.myDeviceName,
                isOnline = snap.permissions.isOnline,
                availableUpdate = snap.availableUpdate,
            )
        }.stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = HomeUiState(),
        )
}
