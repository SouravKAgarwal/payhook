package com.codily.payhook.domain.auth

import kotlinx.coroutines.flow.StateFlow

/**
 * Manages Firebase email identity and the active store ecosystem UID.
 */
interface AuthRepository {
    val activeOwnerUid: StateFlow<String?>
    val currentUserUidFlow: StateFlow<String?>

    fun isOwnerAuthenticated(): Boolean

    fun currentOwnerName(): String?

    fun currentUserUid(): String?

    fun getActiveEcosystemOwnerUid(): String?

    fun refreshSession()

    fun ensureViewerSignedIn(onReady: (Boolean) -> Unit)

    suspend fun awaitViewerSignedIn(): Boolean

    fun signIn(
        email: String,
        password: String,
        createAccount: Boolean,
        joiningTeam: Boolean,
        onResult: (Result<String>) -> Unit,
    )

    fun signOutOwner(onComplete: () -> Unit = {})

    fun disconnectPairedStore(onComplete: () -> Unit = {})
}
