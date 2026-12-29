package com.codily.payhook.domain.ecosystem

import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.EcosystemSnapshot
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Coordinates local persistence, Firebase RTDB synchronization, device status,
 * permissions, and app update state across all feature ViewModels.
 */
interface EcosystemCoordinator {
    val snapshot: StateFlow<EcosystemSnapshot>
    val revocationEvents: SharedFlow<Unit>

    fun startIfNeeded()

    suspend fun syncAllLocal()

    fun refreshAll()

    fun refreshIdentityAndPermissions()

    fun reloadLocalAndConfig()

    fun setOnline(isOnline: Boolean)

    fun registerOrUpdateCurrentDevice()

    fun removeLocalAndRemoteTransactions(
        localId: String?,
        remoteKeys: List<String>,
        onRemoteError: (Throwable) -> Unit,
    )

    suspend fun exportHistory(): List<DisplayTransaction>

    fun loadMoreTransactions()
}
