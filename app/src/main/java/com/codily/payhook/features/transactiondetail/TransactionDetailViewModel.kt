package com.codily.payhook.features.transactiondetail

import androidx.lifecycle.ViewModel
import com.codily.payhook.domain.ecosystem.EcosystemCoordinator
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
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
    private val coordinator: EcosystemCoordinator,
    private val sharedTransactionRepository: SharedTransactionRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TransactionDetailUiState())
    val uiState: StateFlow<TransactionDetailUiState> = _uiState.asStateFlow()

    fun loadDetails(tx: DisplayTransaction) {
        _uiState.value = TransactionDetailUiState(transaction = tx)
    }

    fun delete(
        tx: DisplayTransaction,
        matchingRemoteKeys: List<String>,
        isOwner: Boolean,
        onRemoteError: (Throwable) -> Unit,
    ) {
        val keys = if (isOwner) {
            val allKeys = LinkedHashSet<String>()
            allKeys.addAll(matchingRemoteKeys)
            tx.sharedItem?.key?.takeIf { it.isNotBlank() }?.let { allKeys.add(it) }
            tx.localRecord?.let { allKeys.add(sharedTransactionRepository.buildTransactionKey(it)) }
            allKeys.toList()
        } else {
            emptyList()
        }
        coordinator.removeLocalAndRemoteTransactions(
            localId = tx.localRecord?.id,
            remoteKeys = keys,
            onRemoteError = onRemoteError,
        )
    }
}
