package com.codily.payhook.data.repository

import android.util.Log
import com.codily.payhook.data.capture.PaymentAlertNotifier
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class FirebaseAuthRepository @Inject constructor(
    private val firebaseClients: FirebaseClients,
    private val preferencesRepository: PreferencesRepository,
    private val alertNotifier: PaymentAlertNotifier,
) : AuthRepository {

    companion object {
        private const val TAG = "FirebaseAuthRepository"
    }

    private val _activeOwnerUid = MutableStateFlow(computeActiveEcosystemOwnerUid())
    override val activeOwnerUid: StateFlow<String?> = _activeOwnerUid.asStateFlow()

    private val _currentUserUid = MutableStateFlow(currentUserUid())
    override val currentUserUidFlow: StateFlow<String?> = _currentUserUid.asStateFlow()

    init {
        try {
            firebaseClients.authOrNull()?.addAuthStateListener {
                refreshSession()
            }
        } catch (_: Exception) {
        }
    }

    override fun isOwnerAuthenticated(): Boolean {
        val user = firebaseClients.authOrNull()?.currentUser ?: return false
        return !user.isAnonymous
    }

    override fun currentOwnerEmail(): String? {
        val user = firebaseClients.authOrNull()?.currentUser ?: return null
        return if (user.isAnonymous) null else user.email
    }

    override fun currentUserUid(): String? {
        return firebaseClients.authOrNull()?.currentUser?.uid
    }

    override fun getActiveEcosystemOwnerUid(): String? = computeActiveEcosystemOwnerUid()

    override fun refreshSession() {
        _activeOwnerUid.value = computeActiveEcosystemOwnerUid()
        _currentUserUid.value = currentUserUid()
    }

    private fun computeActiveEcosystemOwnerUid(): String? {
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user != null) && !user.isAnonymous) {
            return user.uid
        }
        return preferencesRepository.getPairedOwnerUid().takeIf { it.isNotBlank() }
    }

    override fun ensureViewerSignedIn(onReady: (Boolean) -> Unit) {
        val auth = firebaseClients.authOrNull()
        if (auth == null) {
            onReady(false)
            return
        }
        if (auth.currentUser != null) {
            refreshSession()
            onReady(true)
            return
        }
        auth.signInAnonymously()
            .addOnSuccessListener {
                refreshSession()
                onReady(true)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Anonymous sign-in failed: ${e.javaClass.simpleName}")
                onReady(false)
            }
    }

    override suspend fun awaitViewerSignedIn(): Boolean = suspendCancellableCoroutine { cont ->
        ensureViewerSignedIn { ready ->
            if (cont.isActive) {
                cont.resume(ready)
            }
        }
    }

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
            val uid = result.user?.uid
            val userEmail = result.user?.email ?: email.trim()
            if (uid == null) {
                onResult(Result.failure(IllegalStateException("Missing user UID")))
                return@addOnSuccessListener
            }
            preferencesRepository.clearPairing()
            preferencesRepository.setSharedFeedPublishEnabled(enabled = true)
            refreshSession()
            onResult(Result.success(userEmail))
        }.addOnFailureListener { e ->
            onResult(Result.failure(e))
        }
    }

    override fun signOutOwner(onComplete: () -> Unit) {
        preferencesRepository.setSharedFeedPublishEnabled(enabled = false)
        preferencesRepository.clearPairing()
        alertNotifier.resetBaseline()
        val auth = firebaseClients.authOrNull()
        if (auth == null) {
            refreshSession()
            onComplete()
            return
        }
        auth.signOut()
        auth.signInAnonymously()
            .addOnCompleteListener {
                refreshSession()
                onComplete()
            }
    }

    override fun disconnectPairedStore(onComplete: () -> Unit) {
        preferencesRepository.clearPairing()
        preferencesRepository.setSharedFeedPublishEnabled(enabled = false)
        alertNotifier.resetBaseline()
        refreshSession()
        onComplete()
    }
}
