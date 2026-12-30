package com.codily.payhook.data

import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.repository.FirebaseAuthRepository
import com.codily.payhook.testing.FakePreferencesRepository
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FirebaseAuthRepositoryTest {
    private val clients = mockk<FirebaseClients>()
    private val auth = mockk<FirebaseAuth>(relaxed = true)
    private val user = mockk<FirebaseUser>()
    private val preferences = FakePreferencesRepository()

    init {
        every { clients.authOrNull() } returns auth
        every { auth.currentUser } returns user
        every { user.uid } returns "account"
        every { user.email } returns "user@example.test"
        every { user.isAnonymous } returns false
        every { auth.signOut() } answers { every { auth.currentUser } returns null }
    }

    @Test
    fun ownerLabelUsesNameAndNeverFallsBackToAnEmail() {
        val repo = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        every { user.displayName } returns "Asha"
        assertEquals("Asha", repo.currentOwnerName())
        every { user.displayName } returns "user@example.test"
        preferences.setDeviceName("Counter 1")
        assertEquals("Counter 1", repo.currentOwnerName())
        preferences.setDeviceName("counter@example.test")
        assertNull(repo.currentOwnerName())
    }

    @Test
    fun legacyGuestCannotRestorePairingOrReadStore() {
        every { user.isAnonymous } returns true
        preferences.setPairedOwnerUid("store")
        preferences.setPairedDeviceRole("RELAY")
        val repo = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        verify { auth.signOut() }
        assertNull(repo.currentUserUid())
        assertNull(repo.getActiveEcosystemOwnerUid())
        assertFalse(preferences.isOnboardingComplete())
        repo.ensureViewerSignedIn { assertFalse(it) }
    }

    @Test
    fun emailSessionUsesPairedStoreOnlyUntilDisconnected() {
        val repo = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        assertTrue(repo.isOwnerAuthenticated())
        assertEquals("account", repo.getActiveEcosystemOwnerUid())
        preferences.setPairedOwnerUid("store")
        preferences.setPairedDeviceRole("VIEWER")
        repo.refreshSession()
        assertEquals("account", repo.currentUserUid())
        assertEquals("store", repo.activeOwnerUid.value)
        assertFalse(repo.isOwnerAuthenticated())
        assertNull(repo.currentOwnerName())
        repo.disconnectPairedStore()
        assertEquals("account", repo.activeOwnerUid.value)
        assertTrue(preferences.isSharedFeedPublishEnabled())
        repo.signOutOwner()
        assertNull(repo.activeOwnerUid.value)
        assertNull(repo.currentUserUidFlow.value)
        assertFalse(preferences.isSharedFeedPublishEnabled())
    }
}
