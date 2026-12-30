package com.codily.payhook.data.repository

import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebaseAuthRepository @Inject constructor(
    private val firebaseClients: FirebaseClients,
    private val preferencesRepository: PreferencesRepository,
    private val alertNotifier: PaymentAlertNotifier,
) : AuthRepository {

    private val _activeOwnerUid = MutableStateFlow(computeActiveEcosystemOwnerUid())
    override val activeOwnerUid: StateFlow<String?> = _activeOwnerUid.asStateFlow()

    private val _currentUserUid = MutableStateFlow(currentUserUid())
    override val currentUserUidFlow: StateFlow<String?> = _currentUserUid.asStateFlow()

    init {
        val auth = firebaseClients.authOrNull()
        if (auth?.currentUser?.isAnonymous == true) {
            signOutOwner()
        }
        try {
            auth?.addAuthStateListener {
                refreshSession()
            }
        } catch (_: Exception) {
        }
    }

    private fun emailUser() = firebaseClients.authOrNull()?.currentUser?.takeIf {
        !it.isAnonymous && !it.email.isNullOrBlank()
    }

    override fun isOwnerAuthenticated(): Boolean =
        emailUser() != null && !preferencesRepository.isPairedUserDevice()

    override fun currentOwnerName(): String? {
        if (!isOwnerAuthenticated()) return null
        return emailUser()?.displayName?.trim()?.takeIf { it.isNotEmpty() && '@' !in it }
            ?: preferencesRepository.getDeviceName().takeIf { it.isNotBlank() && '@' !in it }
    }

    override fun currentUserUid(): String? = emailUser()?.uid

    override fun getActiveEcosystemOwnerUid(): String? = computeActiveEcosystemOwnerUid()

    override fun refreshSession() {
        _activeOwnerUid.value = computeActiveEcosystemOwnerUid()
        _currentUserUid.value = currentUserUid()
    }

    private fun computeActiveEcosystemOwnerUid(): String? {
        val uid = currentUserUid() ?: return null
        return if (preferencesRepository.isPairedUserDevice()) {
            preferencesRepository.getPairedOwnerUid().takeIf { it.isNotBlank() }
        } else {
            uid
        }
    }

    override fun ensureViewerSignedIn(onReady: (Boolean) -> Unit) {
        refreshSession()
        onReady(currentUserUid() != null)
    }

    override suspend fun awaitViewerSignedIn(): Boolean = currentUserUid() != null

    override fun signInOwner(
        email: String,
        password: String,
        createAccount: Boolean,
        onResult: (Result<String>) -> Unit,
    ) {
        val auth = firebaseClients.authOrNull()
        if (auth == null) {
            onResult(Result.failure(IllegalStateException("Firebase not initialized")))
            return
        }

        val task = if (createAccount) {
            auth.createUserWithEmailAndPassword(email.trim(), password)
        } else {
            auth.signInWithEmailAndPassword(email.trim(), password)
        }

        task.addOnSuccessListener { result ->
            val user = result.user
            val root = firebaseClients.databaseRefOrNull()
            if (user == null || root == null || user.uid != currentUserUid()) {
                if (user != null && user.uid == currentUserUid()) signOutOwner()
                onResult(Result.failure(IllegalStateException("Account or database unavailable")))
                return@addOnSuccessListener
            }
            preferencesRepository.clearPairing()
            preferencesRepository.setSharedFeedPublishEnabled(enabled = true)
            refreshSession()
            registerOwnerDevice(root, user, preferencesRepository) { error ->
                if (user.uid != currentUserUid()) {
                    onResult(Result.failure(IllegalStateException("Account changed")))
                } else if (error != null) {
                    signOutOwner()
                    onResult(Result.failure(IllegalStateException("Device sync failed. Sign in again to retry.", error)))
                } else {
                    onResult(Result.success(currentOwnerName() ?: "Admin"))
                }
            }
        }.addOnFailureListener { e ->
            onResult(Result.failure(e))
        }
    }

    override fun signOutOwner(onComplete: () -> Unit) {
        preferencesRepository.setOnboardingComplete(false)
        firebaseClients.authOrNull()?.signOut()
        preferencesRepository.clearPairing()
        alertNotifier.resetBaseline()
        refreshSession()
        onComplete()
    }

    override fun disconnectPairedStore(onComplete: () -> Unit) {
        preferencesRepository.clearPairing()
        preferencesRepository.setSharedFeedPublishEnabled(enabled = isOwnerAuthenticated())
        alertNotifier.resetBaseline()
        refreshSession()
        onComplete()
    }
}
