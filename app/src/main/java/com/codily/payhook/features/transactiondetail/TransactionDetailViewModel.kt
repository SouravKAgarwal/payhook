package com.codily.payhook.features.transactiondetail

import androidx.lifecycle.ViewModel
import com.codily.payhook.DisplayTransaction
import com.codily.payhook.data.repository.SharedEcosystemCoordinator
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject

data class TransactionDetailUiState(
    val transaction: DisplayTransaction? = null,
)

@HiltViewModel
class TransactionDetailViewModel @Inject constructor(
    private val coordinator: SharedEcosystemCoordinator,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TransactionDetailUiState())
    val uiState: StateFlow<TransactionDetailUiState> = _uiState.asStateFlow()

    fun loadDetails(tx: DisplayTransaction) {
        _uiState.value = TransactionDetailUiState(transaction = tx)
    }

    fun delete(
        localId: String?,
        remoteKeys: List<String>,
        isOwner: Boolean,
        onRemoteError: (Throwable) -> Unit,
    ) {
        val keys = if (isOwner) remoteKeys else emptyList()
        coordinator.removeLocalAndRemoteTransactions(
            localId = localId,
            remoteKeys = keys,
            onRemoteError = onRemoteError,
        )
    }
}
