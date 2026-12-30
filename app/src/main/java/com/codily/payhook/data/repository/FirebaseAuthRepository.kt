package com.codily.payhook.data.repository

import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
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
        !preferencesRepository.isPairedUserDevice() &&
            currentUserUid()?.let { it == preferencesRepository.getAdminUid() } == true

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
            uid.takeIf { it == preferencesRepository.getAdminUid() }
        }
    }

    override fun ensureViewerSignedIn(onReady: (Boolean) -> Unit) {
        refreshSession()
        onReady(currentUserUid() != null)
    }

    override suspend fun awaitViewerSignedIn(): Boolean = currentUserUid() != null

    override fun signIn(
        email: String,
        password: String,
        createAccount: Boolean,
        joiningTeam: Boolean,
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
            preferencesRepository.setOnboardingComplete(false)
            refreshSession()
            // A Firebase account alone is not a store. Team access starts only after
            // restoring the existing membership or successfully claiming an invitation.
            if (joiningTeam) {
                onResult(Result.success(preferencesRepository.getDeviceName()))
                return@addOnSuccessListener
            }

            fun fail(error: Exception) {
                if (user.uid == currentUserUid()) signOutOwner()
                onResult(Result.failure(error))
            }
            root.child(FirebaseSchema.NODE_TEAM_STORES).child(user.uid).get()
                .addOnSuccessListener lookup@{ link ->
                    if (user.uid != currentUserUid()) {
                        return@lookup fail(IllegalStateException("Account changed"))
                    }
                    if (link.exists()) {
                        return@lookup fail(IllegalStateException("This account belongs to a team. Choose Team to sign in."))
                    }
                    registerOwnerDevice(root, user, preferencesRepository) { error ->
                        if (user.uid != currentUserUid()) {
                            fail(IllegalStateException("Account changed"))
                        } else if (error != null) {
                            fail(IllegalStateException("Device sync failed. Sign in again to retry.", error))
                        } else {
                            preferencesRepository.setAdminUid(user.uid)
                            preferencesRepository.setSharedFeedPublishEnabled(enabled = true)
                            refreshSession()
                            onResult(Result.success(currentOwnerName() ?: "Admin"))
                        }
                    }
                }
                .addOnFailureListener { fail(it) }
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

    override fun disconnectPairedStore(onComplete: () -> Unit) = signOutOwner(onComplete)
}
