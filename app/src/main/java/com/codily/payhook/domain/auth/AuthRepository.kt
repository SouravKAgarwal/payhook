package com.codily.payhook.domain.auth

import kotlinx.coroutines.flow.StateFlow

/**
 * Manages Firebase user/anonymous identity and the active store ecosystem UID.
 */
interface AuthRepository {
    val activeOwnerUid: StateFlow<String?>
    val currentUserUidFlow: StateFlow<String?>

    fun isOwnerAuthenticated(): Boolean

    fun currentOwnerEmail(): String?

    fun currentUserUid(): String?

    fun getActiveEcosystemOwnerUid(): String?

    fun refreshSession()

    fun ensureViewerSignedIn(onReady: (Boolean) -> Unit)

    suspend fun awaitViewerSignedIn(): Boolean

    fun signInOwner(
        email: String,
        password: String,
        createAccount: Boolean,
        onResult: (Result<String>) -> Unit,
    )

    fun signOutOwner(onComplete: () -> Unit = {})

    fun disconnectPairedStore(onComplete: () -> Unit = {})
}
