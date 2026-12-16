package com.codily.payhook.data.repository

import android.content.Context
import android.os.Build
import android.util.Log
import com.codily.payhook.ConnectedDeviceItem
import com.codily.payhook.SecurePrefs
import com.codily.payhook.SecurityRedactor
import com.codily.payhook.SharedTransactionsSync
import com.codily.payhook.TransactionQueueDb
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.device.DeviceRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebaseDeviceRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val firebaseClients: FirebaseClients,
    private val authRepository: AuthRepository,
    private val transactionQueueDb: TransactionQueueDb,
) : DeviceRepository {

    companion object {
        private const val TAG = "FirebaseDeviceRepo"
    }

    private val ioScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun getCapabilities(): SharedTransactionsSync.EcosystemCapabilities {
        return SharedTransactionsSync.resolveCapabilities(
            isOwnerSignedIn = authRepository.isOwnerAuthenticated(),
            pairedRole = SecurePrefs.getPairedDeviceRole(context),
            pairedOwnerUid = SecurePrefs.getPairedOwnerUid(context),
        )
    }

    override fun registerOrUpdateCurrentDevice(onRevoked: (() -> Unit)?) {
        val user = firebaseClients.authOrNull()?.currentUser ?: return
        val root = firebaseClients.databaseRefOrNull() ?: return
        val deviceId = SecurePrefs.getDeviceId(context)
        val deviceName = SecurePrefs.getDeviceName(context).take(40)
        val model = (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android").take(40)
        val now = System.currentTimeMillis()

        if (!user.isAnonymous) {
            val devRef = SharedTransactionsSync.ecosystemRef(root, user.uid)
                .child(SharedTransactionsSync.NODE_DEVICES)
                .child(deviceId)
            devRef.get().addOnSuccessListener { snap ->
                val createdAt = snap.child("createdAt").getValue(Long::class.java) ?: now
                val payload = hashMapOf<String, Any>(
                    "deviceId" to deviceId,
                    "deviceName" to deviceName,
                    "model" to model,
                    "role" to "OWNER",
                    "status" to "ONLINE",
                    "authUid" to user.uid,
                    "ownerUid" to user.uid,
                    "createdAt" to createdAt,
                    "lastSeenAt" to now,
                )
                devRef.setValue(payload)
            }
            return
        }

        val pairedOwnerUid = SecurePrefs.getPairedOwnerUid(context)
        if (pairedOwnerUid.isBlank() || !SecurePrefs.isPairedUserDevice(context)) return

        val devRef = SharedTransactionsSync.ecosystemRef(root, pairedOwnerUid)
            .child(SharedTransactionsSync.NODE_DEVICES)
            .child(deviceId)
        devRef.get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    SecurePrefs.clearPairing(context)
                    authRepository.refreshSession()
                    onRevoked?.invoke()
                    return@addOnSuccessListener
                }
                val remoteStatus = snap.child("status").getValue(String::class.java)
                val remoteAuthUid = snap.child("authUid").getValue(String::class.java)
                if (remoteStatus == "REVOKED" || (remoteAuthUid != null && remoteAuthUid != user.uid)) {
                    SecurePrefs.clearPairing(context)
                    authRepository.refreshSession()
                    onRevoked?.invoke()
                    return@addOnSuccessListener
                }
                val remoteRole = snap.child("role").getValue(String::class.java)
                    ?: SecurePrefs.getPairedDeviceRole(context).ifEmpty { "VIEWER" }
                if (remoteRole != SecurePrefs.getPairedDeviceRole(context)) {
                    SecurePrefs.setPairedDeviceRole(context, remoteRole)
                    SecurePrefs.setSharedFeedPublishEnabled(context, remoteRole == "RELAY")
                }

                val remoteName = snap.child("deviceName").getValue(String::class.java)?.trim()?.takeIf { it.isNotEmpty() }
                if (remoteName != null && remoteName != deviceName) {
                    SecurePrefs.setDeviceName(context, remoteName)
                }
                val effectiveName = remoteName ?: deviceName

                val update = hashMapOf<String, Any>(
                    "deviceName" to effectiveName,
                    "model" to model,
                    "lastSeenAt" to now,
                )
                devRef.updateChildren(update)
            }
            .addOnFailureListener { e ->
                if (e.message?.contains("Permission denied", ignoreCase = true) == true) {
                    SecurePrefs.clearPairing(context)
                    authRepository.refreshSession()
                    onRevoked?.invoke()
                } else {
                    Log.w(TAG, "Unable to verify paired device registration: ${SecurityRedactor.sanitizeThrowableMessage(e)}")
                }
            }
    }

    override fun renameDevice(
        deviceId: String,
        newName: String,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val cleanName = newName.trim().take(40)
        if (cleanName.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Device name cannot be empty")))
            return
        }

        val isLocalDevice = (deviceId == SecurePrefs.getDeviceId(context))
        if (isLocalDevice) {
            SecurePrefs.setDeviceName(context, cleanName)
            ioScope.launch {
                transactionQueueDb.updateDeviceNameForDeviceId(deviceId, cleanName)
            }
        }

        val root = firebaseClients.databaseRefOrNull()
        val user = firebaseClients.authOrNull()?.currentUser
        val ownerUid = authRepository.getActiveEcosystemOwnerUid()
        if (root == null || user == null || ownerUid.isNullOrBlank()) {
            onResult(Result.success(Unit))
            return
        }

        val devRef = SharedTransactionsSync.ecosystemRef(root, ownerUid)
            .child(SharedTransactionsSync.NODE_DEVICES)
            .child(deviceId)
        devRef.get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    if (isLocalDevice && !user.isAnonymous) {
                        registerOrUpdateCurrentDevice()
                    }
                    onResult(Result.success(Unit))
                    return@addOnSuccessListener
                }
                val canWriteRemote = !user.isAnonymous ||
                    snap.child("authUid").getValue(String::class.java) == user.uid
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
        if (user == null || user.isAnonymous) {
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
            "${SharedTransactionsSync.NODE_ECOSYSTEMS}/${user.uid}/${SharedTransactionsSync.NODE_DEVICES}/${device.deviceId}/role" to cleanRole,
        )
        device.authUid?.takeIf { it.isNotBlank() }?.let { memberUid ->
            updates["${SharedTransactionsSync.NODE_ECOSYSTEMS}/${user.uid}/members/$memberUid/role"] = cleanRole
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
        if (user == null || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val updates = hashMapOf<String, Any?>(
            "${SharedTransactionsSync.NODE_ECOSYSTEMS}/${user.uid}/${SharedTransactionsSync.NODE_DEVICES}/${device.deviceId}/status" to "REVOKED",
        )
        device.authUid?.takeIf { it.isNotBlank() }?.let { memberUid ->
            updates["${SharedTransactionsSync.NODE_ECOSYSTEMS}/${user.uid}/members/$memberUid/status"] = "REVOKED"
        }
        device.tokenHash?.takeIf { it.isNotBlank() }?.let { tokenHash ->
            updates["${SharedTransactionsSync.NODE_ECOSYSTEMS}/${user.uid}/invitations/$tokenHash/status"] = "REVOKED"
            updates["invitation_lookup/$tokenHash"] = null
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeDevices(): Flow<List<ConnectedDeviceItem>> {
        return authRepository.activeOwnerUid.flatMapLatest { ownerUid ->
            if (ownerUid.isNullOrBlank()) {
                return@flatMapLatest flowOf(emptyList())
            }
            val root = firebaseClients.databaseRefOrNull()
                ?: return@flatMapLatest flowOf(emptyList())

            callbackFlow {
                val isOwner = authRepository.isOwnerAuthenticated()
                if (!isOwner) {
                    val myDeviceId = SecurePrefs.getDeviceId(context)
                    val query = SharedTransactionsSync.ecosystemRef(root, ownerUid)
                        .child(SharedTransactionsSync.NODE_DEVICES)
                        .child(myDeviceId)
                    val listener = object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            val item = SharedTransactionsSync.parseDeviceSnapshot(snapshot, ownerUid)
                            if (item == null) {
                                trySend(
                                    listOf(
                                        ConnectedDeviceItem(
                                            deviceId = myDeviceId,
                                            deviceName = SecurePrefs.getDeviceName(context),
                                            model = Build.MODEL ?: "Android",
                                            role = SecurePrefs.getPairedDeviceRole(context).ifEmpty { "VIEWER" },
                                            status = "ONLINE",
                                            ownerUid = ownerUid,
                                        )
                                    )
                                )
                            } else {
                                trySend(listOf(item))
                            }
                        }

                        override fun onCancelled(error: DatabaseError) {
                            trySend(emptyList())
                        }
                    }
                    query.addValueEventListener(listener)
                    awaitClose { query.removeEventListener(listener) }
                } else {
                    val query = SharedTransactionsSync.ecosystemRef(root, ownerUid)
                        .child(SharedTransactionsSync.NODE_DEVICES)
                    val listener = object : ValueEventListener {
                        override fun onDataChange(snapshot: DataSnapshot) {
                            val list = mutableListOf<ConnectedDeviceItem>()
                            for (child in snapshot.children) {
                                SharedTransactionsSync.parseDeviceSnapshot(child, ownerUid)?.let {
                                    list.add(it)
                                }
                            }
                            list.sortWith(
                                compareBy<ConnectedDeviceItem> {
                                    when (it.role) {
                                        "OWNER" -> 0
                                        "RELAY" -> 1
                                        else -> 2
                                    }
                                }.thenByDescending { it.lastSeenAt }.thenBy { it.createdAt }
                            )
                            trySend(list)
                        }

                        override fun onCancelled(error: DatabaseError) {
                            trySend(emptyList())
                        }
                    }
                    query.addValueEventListener(listener)
                    awaitClose { query.removeEventListener(listener) }
                }
            }
        }
    }
}
