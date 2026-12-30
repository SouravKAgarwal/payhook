package com.codily.payhook.data.repository

import android.os.Build
import android.util.Log
import com.codily.payhook.core.security.SecurityRedactor
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
import com.codily.payhook.di.ApplicationScope
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.model.EcosystemCapabilities
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.transaction.TransactionRepository
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

internal fun registerOwnerDevice(
    root: DatabaseReference,
    user: FirebaseUser,
    preferences: PreferencesRepository,
    onComplete: (Exception?) -> Unit,
) {
    val deviceId = preferences.getDeviceId()
    val ref = FirebaseSchema.ecosystemRef(root, user.uid)
        .child(FirebaseSchema.NODE_DEVICES)
        .child(deviceId)
    ref.get().addOnSuccessListener { snapshot ->
        val now = System.currentTimeMillis()
        val payload = mapOf(
            "deviceId" to deviceId,
            "deviceName" to preferences.getDeviceName().ifBlank { "Android" }.take(40),
            "model" to (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android").take(40),
            "role" to "OWNER",
            "status" to "ONLINE",
            "authUid" to user.uid,
            "ownerUid" to user.uid,
            "createdAt" to (snapshot.child("createdAt").getValue(Long::class.java) ?: now),
            "lastSeenAt" to now,
        )
        ref.setValue(payload).addOnCompleteListener { onComplete(it.exception) }
    }.addOnFailureListener { onComplete(it) }
}

@Singleton
class FirebaseDeviceRepository @Inject constructor(
    private val firebaseClients: FirebaseClients,
    private val authRepository: AuthRepository,
    private val transactionRepository: TransactionRepository,
    private val preferencesRepository: PreferencesRepository,
    @ApplicationScope private val appScope: CoroutineScope,
) : DeviceRepository {

    companion object {
        private const val TAG = "FirebaseDeviceRepo"
    }

    override fun getCapabilities(): EcosystemCapabilities {
        return EcosystemCapabilities.resolve(
            isOwnerSignedIn = authRepository.isOwnerAuthenticated(),
            pairedRole = preferencesRepository.getPairedDeviceRole(),
            pairedOwnerUid = preferencesRepository.getPairedOwnerUid(),
        )
    }

    override fun registerOrUpdateCurrentDevice(onRevoked: (() -> Unit)?) {
        val user = firebaseClients.authOrNull()?.currentUser ?: return
        val root = firebaseClients.databaseRefOrNull() ?: return
        if (authRepository.currentUserUid() != user.uid) return
        if (authRepository.isOwnerAuthenticated()) {
            registerOwnerDevice(root, user, preferencesRepository) { error ->
                if (error != null) Log.w(TAG, "Device registration failed: ${error.javaClass.simpleName}")
            }
            return
        }
        val deviceId = preferencesRepository.getDeviceId()
        val deviceName = preferencesRepository.getDeviceName().take(40)
        val model = (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android").take(40)
        val now = System.currentTimeMillis()

        val pairedOwnerUid = preferencesRepository.getPairedOwnerUid()
        if (pairedOwnerUid.isBlank() || !preferencesRepository.isPairedUserDevice()) return

        val devRef = FirebaseSchema.ecosystemRef(root, pairedOwnerUid)
            .child(FirebaseSchema.NODE_DEVICES)
            .child(deviceId)
        devRef.get()
            .addOnSuccessListener { snap ->
                if (authRepository.currentUserUid() != user.uid ||
                    preferencesRepository.getPairedOwnerUid() != pairedOwnerUid ||
                    preferencesRepository.getDeviceId() != deviceId
                ) return@addOnSuccessListener
                if (!snap.exists()) {
                    if (onRevoked != null) onRevoked() else authRepository.disconnectPairedStore()
                    return@addOnSuccessListener
                }
                val remoteStatus = snap.child("status").getValue(String::class.java)
                val remoteAuthUid = snap.child("authUid").getValue(String::class.java)
                if ((remoteStatus == "REVOKED") || ((remoteAuthUid != null) && (remoteAuthUid != user.uid))) {
                    if (onRevoked != null) onRevoked() else authRepository.disconnectPairedStore()
                    return@addOnSuccessListener
                }
                val remoteRole = snap.child("role").getValue(String::class.java)
                    ?: preferencesRepository.getPairedDeviceRole().ifEmpty { "VIEWER" }
                if (remoteRole != preferencesRepository.getPairedDeviceRole()) {
                    preferencesRepository.setPairedDeviceRole(remoteRole)
                    preferencesRepository.setSharedFeedPublishEnabled(remoteRole == "RELAY")
                }

                val remoteName = snap.child("deviceName").getValue(String::class.java)
                    ?.trim()?.takeIf { it.isNotEmpty() && '@' !in it }
                if ((remoteName != null) && (remoteName != deviceName)) {
                    preferencesRepository.setDeviceName(remoteName)
                }
                val effectiveName = remoteName ?: deviceName

                val update = hashMapOf<String, Any>(
                    "deviceName" to effectiveName,
                    "model" to model,
                    "lastSeenAt" to now,
                )
                devRef.updateChildren(update)
                // Upgrade existing email-based pairings for recovery after a reinstall.
                root.child(FirebaseSchema.NODE_TEAM_STORES).child(user.uid).setValue(pairedOwnerUid)
            }
            .addOnFailureListener { e ->
                if (authRepository.currentUserUid() != user.uid ||
                    preferencesRepository.getPairedOwnerUid() != pairedOwnerUid ||
                    preferencesRepository.getDeviceId() != deviceId
                ) return@addOnFailureListener
                if (e.message?.contains("Permission denied", ignoreCase = true) == true) {
                    if (onRevoked != null) onRevoked() else authRepository.disconnectPairedStore()
                } else {
                    Log.w(
                        TAG,
                        "Unable to verify paired device registration: ${SecurityRedactor.sanitizeThrowableMessage(e)}",
                    )
                }
            }
    }

    override fun renameDevice(
        deviceId: String,
        newName: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val cleanName = newName.trim().take(40)
        if (cleanName.isEmpty() || '@' in newName) {
            onResult(Result.failure(IllegalArgumentException("Enter a device name without an email address")))
            return
        }

        val isLocalDevice = (deviceId == preferencesRepository.getDeviceId())
        if (isLocalDevice) {
            preferencesRepository.setDeviceName(cleanName)
            appScope.launch {
                transactionRepository.updateDeviceNameForDeviceId(deviceId, cleanName)
            }
        }

        val root = firebaseClients.databaseRefOrNull()
        val user = firebaseClients.authOrNull()?.currentUser
        val ownerUid = authRepository.getActiveEcosystemOwnerUid()
        if ((root == null) || (user == null) || ownerUid.isNullOrBlank()) {
            onResult(Result.success(Unit))
            return
        }

        val devRef = FirebaseSchema.ecosystemRef(root, ownerUid)
            .child(FirebaseSchema.NODE_DEVICES)
            .child(deviceId)
        devRef.get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    if (isLocalDevice && authRepository.isOwnerAuthenticated()) {
                        registerOrUpdateCurrentDevice()
                    }
                    onResult(Result.success(Unit))
                    return@addOnSuccessListener
                }
                val canWriteRemote = authRepository.isOwnerAuthenticated() ||
                    (snap.child("authUid").getValue(String::class.java) == user.uid)
                if (!canWriteRemote) {
                    onResult(Result.success(Unit))
                    return@addOnSuccessListener
                }
                val updates = hashMapOf<String, Any>("deviceName" to cleanName)
                if (isLocalDevice) {
                    updates["lastSeenAt"] = System.currentTimeMillis()
                }
                devRef.updateChildren(updates)
                    .addOnSuccessListener { onResult(Result.success(Unit)) }
                    .addOnFailureListener { e -> onResult(Result.failure(e)) }
            }
            .addOnFailureListener { e ->
                if (isLocalDevice) onResult(Result.success(Unit)) else onResult(Result.failure(e))
            }
    }

    override fun updateDeviceRole(
        device: ConnectedDeviceItem,
        newRole: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || !authRepository.isOwnerAuthenticated()) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val cleanRole = if (newRole == "RELAY") "RELAY" else "VIEWER"
        val updates = hashMapOf<String, Any>(
            "${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_DEVICES}/${device.deviceId}/role" to cleanRole,
        )
        device.authUid?.takeIf { it.isNotBlank() }?.let { memberUid ->
            updates["${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_MEMBERS}/$memberUid/role"] = cleanRole
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    override fun revokeDevice(
        device: ConnectedDeviceItem,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || !authRepository.isOwnerAuthenticated()) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val updates = hashMapOf<String, Any?>(
            "${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_DEVICES}/${device.deviceId}/status" to "REVOKED",
        )
        device.authUid?.takeIf { it.isNotBlank() }?.let { memberUid ->
            updates["${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_MEMBERS}/$memberUid/status"] = "REVOKED"
        }
        device.tokenHash?.takeIf { it.isNotBlank() }?.let { tokenHash ->
            updates["${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_INVITATIONS}/$tokenHash/status"] = "REVOKED"
            updates["${FirebaseSchema.NODE_INVITATION_LOOKUP}/$tokenHash"] = null
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeDevices(): Flow<List<ConnectedDeviceItem>> {
        return combine(
            authRepository.activeOwnerUid,
            authRepository.currentUserUidFlow,
        ) { ownerUid, authUid ->
            ownerUid to authUid
        }.distinctUntilChanged().flatMapLatest { (ownerUid, authUid) ->
            if (ownerUid.isNullOrBlank() || authUid.isNullOrBlank()) {
                return@flatMapLatest flowOf(emptyList())
            }
            val root = firebaseClients.databaseRefOrNull()
                ?: return@flatMapLatest flowOf(emptyList())

            callbackFlow {
                val isOwner = authRepository.isOwnerAuthenticated()
                if (!isOwner) {
                    val myDeviceId = preferencesRepository.getDeviceId()
                    val query = FirebaseSchema.ecosystemRef(root, ownerUid)
                        .child(FirebaseSchema.NODE_DEVICES)
                        .child(myDeviceId)
                    val listener = object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            val item = FirebaseSchema.parseDeviceSnapshot(snapshot, ownerUid)
                            if (item == null) {
                                trySend(
                                    listOf(
                                        ConnectedDeviceItem(
                                            deviceId = myDeviceId,
                                            deviceName = preferencesRepository.getDeviceName(),
                                            model = Build.MODEL ?: "Android",
                                            role = preferencesRepository.getPairedDeviceRole().ifEmpty { "VIEWER" },
                                            status = "ONLINE",
                                            ownerUid = ownerUid,
                                        ),
                                    ),
                                )
                            } else {
                                trySend(listOf(item))
                            }
                        }

                        override fun onCancelled(error: DatabaseError) {
                            close(error.toException())
                        }
                    }
                    query.addValueEventListener(listener)
                    awaitClose { query.removeEventListener(listener) }
                } else {
                    val query = FirebaseSchema.ecosystemRef(root, ownerUid)
                        .child(FirebaseSchema.NODE_DEVICES)
                    val listener = object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            val list = mutableListOf<ConnectedDeviceItem>()
                            for (child in snapshot.children) {
                                FirebaseSchema.parseDeviceSnapshot(child, ownerUid)?.let { item ->
                                    list.add(item)
                                }
                            }
                            list.sortWith(
                                compareBy<ConnectedDeviceItem> { device ->
                                    when (device.role) {
                                        "OWNER" -> 0
                                        "RELAY" -> 1
                                        else -> 2
                                    }
                                }.thenByDescending { device -> device.lastSeenAt }
                                    .thenBy { device -> device.createdAt },
                            )
                            trySend(list)
                        }

                        override fun onCancelled(error: DatabaseError) {
                            close(error.toException())
                        }
                    }
                    query.addValueEventListener(listener)
                    awaitClose { query.removeEventListener(listener) }
                }
            }.retryWhen { _, attempt ->
                val backoffMs = (1_000L shl attempt.toInt().coerceAtMost(4)).coerceAtMost(15_000L)
                delay(backoffMs.milliseconds)
                true
            }
        }
    }
}
