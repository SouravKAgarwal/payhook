package com.codily.payhook.data

import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.repository.FirebaseAuthRepository
import com.codily.payhook.testing.FakePreferencesRepository
import com.codily.payhook.data.repository.FirebasePairingRepository
import com.google.android.gms.tasks.OnSuccessListener
import com.google.android.gms.tasks.Task
import com.google.firebase.auth.AuthResult
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseReference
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
        preferences.setAdminUid("account")
        every { clients.authOrNull() } returns auth
        every { auth.currentUser } returns user
        every { user.uid } returns "account"
        every { user.email } returns "user@example.test"
        every { user.isAnonymous } returns false
        every { auth.signOut() } answers { every { auth.currentUser } returns null }
    }

    private fun <T> completed(value: T): Task<T> {
        val task = mockk<Task<T>>(relaxed = true)
        every { task.addOnSuccessListener(any<OnSuccessListener<T>>()) } answers {
            firstArg<OnSuccessListener<T>>().onSuccess(value)
            task
        }
        return task
    }

    @Test
    fun teamRegistrationNeverCreatesAnOwnerAndStaysUnpairedAcrossRestart() {
        val root = mockk<DatabaseReference>()
        every { clients.databaseRefOrNull() } returns root
        val result = mockk<AuthResult>()
        every { result.user } returns user
        every { auth.createUserWithEmailAndPassword(any(), any()) } returns completed(result)
        val repo = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        var success = false
        repo.signIn("team@example.test", "password", createAccount = true, joiningTeam = true) {
            success = it.isSuccess
        }
        assertTrue(success)
        assertFalse(repo.isOwnerAuthenticated())
        assertFalse(preferences.isOnboardingComplete())
        assertFalse(preferences.isSharedFeedPublishEnabled())
        val restarted = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        assertNull(restarted.activeOwnerUid.value)
        assertFalse(restarted.isOwnerAuthenticated())
        verify(exactly = 0) { root.child(any()) }
    }

    @Test
    fun teamLoginRestoresTheOriginalDeviceAndStoreWithoutAnOwnerWrite() {
        val root = mockk<DatabaseReference>(relaxed = true)
        every { clients.databaseRefOrNull() } returns root
        val result = mockk<AuthResult>()
        every { result.user } returns user
        every { auth.signInWithEmailAndPassword(any(), any()) } returns completed(result)
        val repo = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        repo.signIn("team@example.test", "password", false, joiningTeam = true) { it.getOrThrow() }
        assertNull(repo.activeOwnerUid.value)
        val link = mockk<DataSnapshot>()
        every { link.getValue(String::class.java) } returns "store"
        every { root.child("team_stores").child("account").get() } returns completed(link)
        val member = mockk<DataSnapshot>(relaxed = true)
        every { member.child("deviceId").getValue(String::class.java) } returns "original"
        every { member.child("role").value } returns "RELAY"
        every { member.child("status").value } returns "ONLINE"
        every { member.child("ownerUid").value } returns "store"
        every { member.child("uid").value } returns "account"
        val ecosystems = root.child("ecosystems")
        val store = ecosystems.child("store")
        every { store.child("members").child("account").get() } returns completed(member)
        val device = mockk<DataSnapshot>(relaxed = true)
        every { device.exists() } returns true
        val fields = mapOf(
            "deviceId" to "original", "deviceName" to "Counter", "ownerUid" to "store",
            "authUid" to "account", "role" to "RELAY", "status" to "ONLINE",
            "model" to "Phone", "invitationTokenHash" to "token",
        )
        for ((key, value) in fields) {
            every { device.child(key).getValue(String::class.java) } returns value
        }
        for (key in listOf("createdAt", "lastSeenAt", "expiresAt")) {
            every { device.child(key).getValue(Long::class.java) } returns 1L
        }
        every { store.child("devices").child("original").get() } returns completed(device)
        val pairing = FirebasePairingRepository(clients, repo, preferences)
        pairing.restoreTeamMembership { assertEquals("original", it?.deviceId) }
        assertEquals("store", repo.activeOwnerUid.value)
        assertEquals("original", preferences.getDeviceId())
        assertTrue(preferences.isSharedFeedPublishEnabled())
        assertFalse(repo.isOwnerAuthenticated())
        verify(exactly = 0) { ecosystems.child("account") }
    }

    @Test
    fun adminAccessStartsOnlyAfterOwnerDeviceRegistration() {
        val root = mockk<DatabaseReference>(relaxed = true)
        every { clients.databaseRefOrNull() } returns root
        val result = mockk<AuthResult>()
        every { result.user } returns user
        every { user.displayName } returns "Owner"
        every { auth.signInWithEmailAndPassword(any(), any()) } returns completed(result)
        val link = mockk<DataSnapshot>()
        every { link.exists() } returns false
        every { root.child("team_stores").child("account").get() } returns completed(link)
        val device = root.child("ecosystems").child("account").child("devices").child(preferences.getDeviceId())
        val snapshot = mockk<DataSnapshot>(relaxed = true)
        every { snapshot.child("createdAt").getValue(Long::class.java) } returns null
        every { device.get() } returns completed(snapshot)
        val write = mockk<Task<Void>>(relaxed = true)
        every { write.exception } returns null
        val callback = io.mockk.slot<com.google.android.gms.tasks.OnCompleteListener<Void>>()
        every { write.addOnCompleteListener(capture(callback)) } returns write
        every { device.setValue(any()) } returns write
        preferences.clearPairing()
        val repo = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        var success = false
        repo.signIn("owner@example.test", "password", false, joiningTeam = false) { success = it.isSuccess }
        assertFalse(repo.isOwnerAuthenticated())
        assertNull(repo.activeOwnerUid.value)
        callback.captured.onComplete(write)
        assertTrue(success)
        assertTrue(repo.isOwnerAuthenticated())
        assertEquals("account", repo.activeOwnerUid.value)
        assertTrue(preferences.isSharedFeedPublishEnabled())
    }

    @Test
    fun linkedTeamLoginCannotRegisterAsAdmin() {
        val root = mockk<DatabaseReference>(relaxed = true)
        every { clients.databaseRefOrNull() } returns root
        val result = mockk<AuthResult>()
        every { result.user } returns user
        every { auth.signInWithEmailAndPassword(any(), any()) } returns completed(result)
        val link = mockk<DataSnapshot>()
        every { link.exists() } returns true
        every { root.child("team_stores").child("account").get() } returns completed(link)
        val repo = FirebaseAuthRepository(clients, preferences, mockk(relaxed = true))
        var failed = false
        repo.signIn("team@example.test", "password", false, joiningTeam = false) {
            failed = it.isFailure
        }
        assertTrue(failed)
        assertNull(repo.activeOwnerUid.value)
        verify(exactly = 0) { root.child("ecosystems") }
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
        assertFalse(repo.isOwnerAuthenticated())
        assertNull(preferences.getAdminUid())
        assertNull(repo.activeOwnerUid.value)
        assertNull(repo.currentUserUidFlow.value)
        assertFalse(preferences.isSharedFeedPublishEnabled())
    }
}
