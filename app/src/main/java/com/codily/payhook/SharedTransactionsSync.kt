package com.codily.payhook

import android.content.Context
import android.os.Build
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener
import java.math.BigDecimal
import java.math.RoundingMode
import java.util.Locale

data class SharedObserverHandle(
    val query: Query,
    val listener: ValueEventListener,
)

data class SharedTransactionItem(
    val key: String,
    val amount: Double,
    val senderName: String,
    val sourceApp: String,
    val upiRefNumber: String?,
    val status: String,
    val createdAt: Long,
    val deviceName: String? = null,
    val deviceId: String? = null,
    val amountMinor: Long = if (amount > 0.0) {
        BigDecimal.valueOf(amount).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
    } else 0L,
    val captureStatus: String = TransactionQueueDb.CAPTURE_CAPTURED,
    val syncStatus: String = TransactionQueueDb.SYNC_SYNCED,
    val upiReference: String? = upiRefNumber,
)

data class ConnectedDeviceItem(
    val deviceId: String,
    val deviceName: String,
    val model: String,
    val role: String, // "OWNER", "RELAY", "VIEWER"
    val status: String, // "ONLINE", "PENDING", "REVOKED"
    val pairingCode: String? = null,
    val authUid: String? = null,
    val ownerUid: String? = null,
    val createdAt: Long = 0L,
    val lastSeenAt: Long = 0L,
    val tokenHash: String? = null,
    val expiresAt: Long = 0L,
)

object SharedTransactionsSync {
    private const val TAG = "SharedTransactionsSync"
    internal const val NODE_ECOSYSTEMS = "ecosystems"
    internal const val NODE_DEVICES = "devices"
    internal const val NODE_TRANSACTIONS = "transactions"

    private fun authOrNull(): FirebaseAuth? {
        return try {
            FirebaseAuth.getInstance()
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseAuth unavailable: ${e.javaClass.simpleName}")
            null
        }
    }

    private fun dbRefOrNull(): DatabaseReference? {
        return try {
            FirebaseDatabase.getInstance().reference
        } catch (e: Exception) {
            Log.w(TAG, "FirebaseDatabase unavailable: ${e.javaClass.simpleName}")
            null
        }
    }

    internal fun ecosystemRef(root: DatabaseReference, ownerUid: String): DatabaseReference {
        return root.child(NODE_ECOSYSTEMS).child(ownerUid)
    }

    data class EcosystemCapabilities(
        val canListen: Boolean,
        val canPublishToEcosystem: Boolean,
        val canViewEcosystem: Boolean,
        val canManageDevices: Boolean
    )

    fun resolveCapabilities(
        isOwnerSignedIn: Boolean,
        pairedRole: String,
        pairedOwnerUid: String
    ): EcosystemCapabilities {
        if (isOwnerSignedIn) {
            return EcosystemCapabilities(
                canListen = true,
                canPublishToEcosystem = true,
                canViewEcosystem = true,
                canManageDevices = true
            )
        }
        val hasOwner = pairedOwnerUid.isNotBlank()
        if (hasOwner && (pairedRole == "RELAY")) {
            return EcosystemCapabilities(
                canListen = true,
                canPublishToEcosystem = true,
                canViewEcosystem = true,
                canManageDevices = false
            )
        }
        if (hasOwner && pairedRole == "VIEWER") {
            return EcosystemCapabilities(
                canListen = false,
                canPublishToEcosystem = false,
                canViewEcosystem = true,
                canManageDevices = false
            )
        }
        return EcosystemCapabilities(
            canListen = true,
            canPublishToEcosystem = false,
            canViewEcosystem = false,
            canManageDevices = false
        )
    }

    fun isOwnerAuthenticated(): Boolean {
        val user = authOrNull()?.currentUser ?: return false
        return !user.isAnonymous
    }

    fun getActiveEcosystemOwnerUid(context: Context): String? {
        val user = authOrNull()?.currentUser
        if (user != null && !user.isAnonymous) {
            return user.uid
        }
        return SecurePrefs.getPairedOwnerUid(context.applicationContext).takeIf { it.isNotBlank() }
    }

    fun currentOwnerEmail(): String? {
        val user = authOrNull()?.currentUser ?: return null
        return if (user.isAnonymous) null else user.email
    }

    fun ensureViewerSignedIn(onReady: (Boolean) -> Unit) {
        val auth = authOrNull()
        if (auth == null) {
            onReady(false)
            return
        }
        if (auth.currentUser != null) {
            onReady(true)
            return
        }
        auth.signInAnonymously()
            .addOnSuccessListener {
                onReady(true)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Anonymous sign-in failed", e)
                onReady(false)
            }
    }

    fun signInOwner(
        context: Context,
        email: String,
        password: String,
        createAccount: Boolean,
        onResult: (Result<String>) -> Unit
    ) {
        val appContext = context.applicationContext
        val auth = authOrNull()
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
            SecurePrefs.clearPairing(appContext)
            SecurePrefs.setSharedFeedPublishEnabled(appContext, enabled = true)
            registerOrUpdateCurrentDevice(appContext)
            onResult(Result.success(userEmail))
        }.addOnFailureListener { e ->
            onResult(Result.failure(e))
        }
    }

    fun signOutOwner(context: Context, onComplete: () -> Unit = {}) {
        val appContext = context.applicationContext
        SecurePrefs.setSharedFeedPublishEnabled(appContext, enabled = false)
        SecurePrefs.clearPairing(appContext)
        val auth = authOrNull()
        if (auth == null) {
            onComplete()
            return
        }
        auth.signOut()
        auth.signInAnonymously()
            .addOnCompleteListener { onComplete() }
    }

    fun registerOrUpdateCurrentDevice(
        context: Context,
        onRevoked: (() -> Unit)? = null
    ) {
        val appContext = context.applicationContext
        val user = authOrNull()?.currentUser ?: return
        val root = dbRefOrNull() ?: return
        val deviceId = SecurePrefs.getDeviceId(appContext)
        val deviceName = SecurePrefs.getDeviceName(appContext).take(40)
        val model = (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android").take(40)
        val now = System.currentTimeMillis()

        if (!user.isAnonymous) {
            val devRef = ecosystemRef(root, user.uid).child(NODE_DEVICES).child(deviceId)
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
                    "lastSeenAt" to now
                )
                devRef.setValue(payload)
            }
            return
        }

        val pairedOwnerUid = SecurePrefs.getPairedOwnerUid(appContext)
        if (pairedOwnerUid.isBlank() || !SecurePrefs.isPairedUserDevice(appContext)) return

        val devRef = ecosystemRef(root, pairedOwnerUid).child(NODE_DEVICES).child(deviceId)
        devRef.get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    SecurePrefs.clearPairing(appContext)
                    onRevoked?.invoke()
                    return@addOnSuccessListener
                }
                val remoteStatus = snap.child("status").getValue(String::class.java)
                val remoteAuthUid = snap.child("authUid").getValue(String::class.java)
                if (remoteStatus == "REVOKED" || (remoteAuthUid != null && remoteAuthUid != user.uid)) {
                    SecurePrefs.clearPairing(appContext)
                    onRevoked?.invoke()
                    return@addOnSuccessListener
                }
                val remoteRole = snap.child("role").getValue(String::class.java)
                    ?: SecurePrefs.getPairedDeviceRole(appContext).ifEmpty { "VIEWER" }
                if (remoteRole != SecurePrefs.getPairedDeviceRole(appContext)) {
                    SecurePrefs.setPairedDeviceRole(appContext, remoteRole)
                    SecurePrefs.setSharedFeedPublishEnabled(appContext, remoteRole == "RELAY")
                }

                val remoteName = snap.child("deviceName").getValue(String::class.java)?.trim()?.takeIf { it.isNotEmpty() }
                if (remoteName != null && remoteName != deviceName) {
                    SecurePrefs.setDeviceName(appContext, remoteName)
                }
                val effectiveName = remoteName ?: deviceName

                // Paired devices may only update mutable heartbeat/identity fields;
                // role, status, authUid, ownerUid, and createdAt are protected by RTDB rules.
                val update = hashMapOf<String, Any>(
                    "deviceName" to effectiveName,
                    "model" to model,
                    "lastSeenAt" to now
                )
                devRef.updateChildren(update)
            }
            .addOnFailureListener { e ->
                if (e.message?.contains("Permission denied", ignoreCase = true) == true) {
                    SecurePrefs.clearPairing(appContext)
                    onRevoked?.invoke()
                } else {
                    Log.w(TAG, "Unable to verify paired device registration: ${SecurityRedactor.sanitizeThrowableMessage(e)}")
                }
            }
    }

    fun createUserDeviceWithPairingCode(
        @Suppress("UNUSED_PARAMETER") context: Context,
        deviceName: String,
        role: String,
        onResult: (Result<ConnectedDeviceItem>) -> Unit
    ) {
        onResult(Result.failure(IllegalStateException("Use PairingRepository for RTDB pairing ($deviceName, $role)")))
    }

    fun pairDeviceWithCode(
        @Suppress("UNUSED_PARAMETER") context: Context,
        @Suppress("UNUSED_PARAMETER") rawCode: String,
        @Suppress("UNUSED_PARAMETER") customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit
    ) {
        onResult(Result.failure(IllegalStateException("Use PairingRepository for RTDB pairing")))
    }

    fun renameDevice(
        context: Context,
        deviceId: String,
        newName: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val appContext = context.applicationContext
        val cleanName = newName.trim().take(40)
        if (cleanName.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Device name cannot be empty")))
            return
        }

        val isLocalDevice = (deviceId == SecurePrefs.getDeviceId(appContext))
        if (isLocalDevice) {
            SecurePrefs.setDeviceName(appContext, cleanName)
            Thread {
                TransactionQueueDb.getInstance(appContext).updateDeviceNameForDeviceId(deviceId, cleanName)
            }.start()
        }

        val root = dbRefOrNull()
        val user = authOrNull()?.currentUser
        val ownerUid = getActiveEcosystemOwnerUid(appContext)
        if (root == null || user == null || ownerUid.isNullOrBlank()) {
            onResult(Result.success(Unit))
            return
        }

        val devRef = ecosystemRef(root, ownerUid).child(NODE_DEVICES).child(deviceId)
        devRef.get()
            .addOnSuccessListener { snap ->
                if (!snap.exists()) {
                    if (isLocalDevice && !user.isAnonymous) {
                        registerOrUpdateCurrentDevice(appContext)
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

    fun updateDeviceRole(
        device: ConnectedDeviceItem,
        newRole: String,
        onResult: (Result<Unit>) -> Unit
    ) {
        val user = authOrNull()?.currentUser
        if (user == null || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val cleanRole = if (newRole == "RELAY") "RELAY" else "VIEWER"
        val updates = hashMapOf<String, Any>(
            "$NODE_ECOSYSTEMS/${user.uid}/$NODE_DEVICES/${device.deviceId}/role" to cleanRole,
        )
        device.authUid?.takeIf { it.isNotBlank() }?.let { memberUid ->
            updates["$NODE_ECOSYSTEMS/${user.uid}/members/$memberUid/role"] = cleanRole
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    fun removeDevice(
        device: ConnectedDeviceItem,
        onResult: (Result<Unit>) -> Unit
    ) {
        val user = authOrNull()?.currentUser
        if (user == null || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val updates = hashMapOf<String, Any?>(
            "$NODE_ECOSYSTEMS/${user.uid}/$NODE_DEVICES/${device.deviceId}/status" to "REVOKED",
        )
        device.authUid?.takeIf { it.isNotBlank() }?.let { memberUid ->
            updates["$NODE_ECOSYSTEMS/${user.uid}/members/$memberUid/status"] = "REVOKED"
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    fun observeDevices(
        context: Context,
        onData: (List<ConnectedDeviceItem>) -> Unit,
        onError: (String) -> Unit
    ): SharedObserverHandle? {
        val ownerUid = getActiveEcosystemOwnerUid(context)
        if (ownerUid.isNullOrBlank()) {
            onData(emptyList())
            return null
        }
        val root = dbRefOrNull()
        if (root == null) {
            onError("Firebase Database unavailable")
            return null
        }

        if (!isOwnerAuthenticated()) {
            val myDeviceId = SecurePrefs.getDeviceId(context)
            val query = ecosystemRef(root, ownerUid).child(NODE_DEVICES).child(myDeviceId)
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    val item = parseDeviceSnapshot(snapshot, ownerUid)
                    if (item == null) {
                        onData(
                            listOf(
                                ConnectedDeviceItem(
                                    deviceId = myDeviceId,
                                    deviceName = SecurePrefs.getDeviceName(context),
                                    model = Build.MODEL ?: "Android",
                                    role = SecurePrefs.getPairedDeviceRole(context).ifEmpty { "VIEWER" },
                                    status = "REVOKED",
                                    ownerUid = ownerUid
                                )
                            )
                        )
                    } else {
                        onData(listOf(item))
                    }
                }

                override fun onCancelled(error: DatabaseError) {
                    if (error.code == DatabaseError.PERMISSION_DENIED) {
                        onData(
                            listOf(
                                ConnectedDeviceItem(
                                    deviceId = myDeviceId,
                                    deviceName = SecurePrefs.getDeviceName(context),
                                    model = Build.MODEL ?: "Android",
                                    role = SecurePrefs.getPairedDeviceRole(context).ifEmpty { "VIEWER" },
                                    status = "REVOKED",
                                    ownerUid = ownerUid
                                )
                            )
                        )
                    } else {
                        onError(SecurityRedactor.redactSensitiveData(error.message))
                    }
                }
            }
            query.addValueEventListener(listener)
            return SharedObserverHandle(query, listener)
        }

        val query = ecosystemRef(root, ownerUid).child(NODE_DEVICES)
        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = mutableListOf<ConnectedDeviceItem>()
                for (child in snapshot.children) {
                    parseDeviceSnapshot(child, ownerUid)?.let { list.add(it) }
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
                onData(list)
            }

            override fun onCancelled(error: DatabaseError) {
                onError(error.message)
            }
        }
        query.addValueEventListener(listener)
        return SharedObserverHandle(query, listener)
    }

    internal fun parseDeviceSnapshot(child: DataSnapshot, fallbackOwnerUid: String): ConnectedDeviceItem? {
        if (!child.exists()) return null
        return try {
            val id = child.child("deviceId").getValue(String::class.java)
                ?: child.key
                ?: return null
            val name = child.child("deviceName").getValue(String::class.java) ?: id
            val model = child.child("model").getValue(String::class.java) ?: "Android"
            val role = child.child("role").getValue(String::class.java) ?: "VIEWER"
            val status = child.child("status").getValue(String::class.java) ?: "ONLINE"
            val authUid = child.child("authUid").getValue(String::class.java)
            val devOwnerUid = child.child("ownerUid").getValue(String::class.java) ?: fallbackOwnerUid
            val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
            val lastSeenAt = child.child("lastSeenAt").getValue(Long::class.java) ?: 0L
            val tokenHash = child.child("invitationTokenHash").getValue(String::class.java)
            val expiresAt = child.child("expiresAt").getValue(Long::class.java) ?: 0L

            ConnectedDeviceItem(
                deviceId = id,
                deviceName = name,
                model = model,
                role = role,
                status = status,
                authUid = authUid,
                ownerUid = devOwnerUid,
                createdAt = createdAt,
                lastSeenAt = lastSeenAt,
                tokenHash = tokenHash,
                expiresAt = expiresAt,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Skipping malformed device record", e)
            null
        }
    }

    fun buildTransactionKey(context: Context, record: TransactionRecord): String {
        record.firebaseKey?.takeIf { it.isNotBlank() }?.let { return it }
        val deviceKey = sanitizeKey(record.deviceId ?: SecurePrefs.getDeviceId(context.applicationContext))
        return "tx_${record.transactionTimestamp}_${deviceKey}_${record.id}"
    }

    fun publishIfEnabled(
        context: Context,
        record: TransactionRecord,
        onResult: ((Result<String>) -> Unit)? = null,
    ) {
        val appContext = context.applicationContext
        if (!SecurePrefs.isSharedFeedPublishEnabled(appContext)) return
        val user = authOrNull()?.currentUser ?: return
        val canPublish = !user.isAnonymous || SecurePrefs.isPairedRelayDevice(appContext)
        if (!canPublish) return
        val ownerUid = getActiveEcosystemOwnerUid(appContext) ?: return
        val root = dbRefOrNull() ?: return

        val payload = buildPayloadMap(appContext, record, ownerUid) ?: return
        val key = buildTransactionKey(appContext, record)
        ecosystemRef(root, ownerUid).child(NODE_TRANSACTIONS).child(key)
            .setValue(payload)
            .addOnSuccessListener {
                onResult?.invoke(Result.success(key))
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to publish shared transaction #$key", e)
                onResult?.invoke(Result.failure(e))
            }
    }

    fun publishBatch(
        context: Context,
        records: List<TransactionRecord>,
        onResult: (Result<Int>) -> Unit
    ) {
        val appContext = context.applicationContext
        val user = authOrNull()?.currentUser
        if (user == null || (!isOwnerAuthenticated() && !SecurePrefs.isPairedRelayDevice(appContext))) {
            onResult(Result.failure(IllegalStateException("Device publishing not authorized")))
            return
        }
        val ownerUid = getActiveEcosystemOwnerUid(appContext)
        if (ownerUid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Store ecosystem unavailable")))
            return
        }
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }

        val updates = hashMapOf<String, Any>()
        for (record in records) {
            val payload = buildPayloadMap(appContext, record, ownerUid) ?: continue
            val key = buildTransactionKey(appContext, record)
            updates["$NODE_ECOSYSTEMS/$ownerUid/$NODE_TRANSACTIONS/$key"] = payload
        }
        if (updates.isEmpty()) {
            onResult(Result.success(0))
            return
        }

        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(updates.size)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    fun deleteTransactions(
        keys: Collection<String>,
        onResult: (Result<Unit>) -> Unit
    ) {
        val cleanKeys = keys.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (cleanKeys.isEmpty()) {
            onResult(Result.success(Unit))
            return
        }
        val user = authOrNull()?.currentUser
        if (user == null || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Admin sign-in required")))
            return
        }
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val updates = hashMapOf<String, Any?>()
        for (key in cleanKeys) {
            updates["$NODE_ECOSYSTEMS/${user.uid}/$NODE_TRANSACTIONS/$key"] = null
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    fun clearSharedFeed(onResult: (Result<Unit>) -> Unit) {
        val user = authOrNull()?.currentUser
        if (user == null || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        ecosystemRef(root, user.uid).child(NODE_TRANSACTIONS).removeValue()
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    fun observeSharedTransactions(
        context: Context,
        onData: (List<SharedTransactionItem>) -> Unit,
        onError: (String) -> Unit
    ): SharedObserverHandle? {
        val ownerUid = getActiveEcosystemOwnerUid(context)
        if (ownerUid.isNullOrBlank()) {
            onData(emptyList())
            return null
        }
        val root = dbRefOrNull()
        if (root == null) {
            onError("Firebase Database unavailable")
            return null
        }
        val query = ecosystemRef(root, ownerUid).child(NODE_TRANSACTIONS)
            .orderByChild("createdAt")
            .limitToLast(100)

        val listener = object : ValueEventListener {
            override fun onDataChange(snapshot: DataSnapshot) {
                val list = mutableListOf<SharedTransactionItem>()
                for (child in snapshot.children) {
                    parseSharedTransactionSnapshot(child)?.let { list.add(it) }
                }
                list.sortByDescending { it.createdAt }
                onData(list)
            }

            override fun onCancelled(error: DatabaseError) {
                onError(error.message)
            }
        }
        query.addValueEventListener(listener)
        return SharedObserverHandle(query, listener)
    }

    internal fun parseSharedTransactionSnapshot(child: DataSnapshot): SharedTransactionItem? {
        return try {
            val key = child.key ?: return null
            val rawMinor = child.child("amountMinor").getValue(Long::class.java)
            val amount = child.child("amount").getValue(Double::class.java)
                ?: child.child("amount").getValue(Long::class.java)?.toDouble()
                ?: rawMinor?.let { BigDecimal.valueOf(it, 2).toDouble() }
                ?: return null
            val resolvedMinor = rawMinor
                ?: if (amount > 0.0) {
                    BigDecimal.valueOf(amount).movePointRight(2).setScale(0, RoundingMode.HALF_UP).toLong()
                } else {
                    0L
                }
            val senderName = child.child("senderName").getValue(String::class.java) ?: "Unknown"
            val sourceApp = child.child("sourceApp").getValue(String::class.java) ?: "PayHook"
            val utr = child.child("upiRefNumber").getValue(String::class.java)
                ?: child.child("utr").getValue(String::class.java)
            val upiReference = child.child("upiReference").getValue(String::class.java) ?: utr
            val status = child.child("status").getValue(String::class.java) ?: TransactionQueueDb.SYNC_SYNCED
            val captureStatus = child.child("captureStatus").getValue(String::class.java)
                ?: TransactionQueueDb.CAPTURE_CAPTURED
            val createdAt = child.child("createdAt").getValue(Long::class.java)
                ?: child.child("timestamp").getValue(Long::class.java)
                ?: 0L
            val deviceName = child.child("deviceName").getValue(String::class.java)
            val deviceId = child.child("deviceId").getValue(String::class.java)

            SharedTransactionItem(
                key = key,
                amount = amount,
                senderName = senderName,
                sourceApp = sourceApp,
                upiRefNumber = utr,
                status = status,
                createdAt = createdAt,
                deviceName = deviceName,
                deviceId = deviceId,
                amountMinor = resolvedMinor,
                captureStatus = captureStatus,
                syncStatus = TransactionQueueDb.SYNC_SYNCED,
                upiReference = upiReference,
            )
        } catch (e: Exception) {
            Log.w(TAG, "Skipping malformed shared transaction entry", e)
            null
        }
    }

    fun removeObserver(handle: SharedObserverHandle?) {
        if (handle == null) return
        handle.query.removeEventListener(handle.listener)
    }

    internal fun buildPayloadMap(
        context: Context,
        record: TransactionRecord,
        ownerUid: String
    ): Map<String, Any>? {
        if (record.amountMinor <= 0L) return null
        if (record.captureStatus == TransactionQueueDb.CAPTURE_UNMATCHED ||
            record.captureStatus == TransactionQueueDb.CAPTURE_IGNORED
        ) {
            return null
        }
        val amount = BigDecimal.valueOf(record.amountMinor, 2).toDouble()
        val resolvedDeviceName = record.deviceName?.trim()?.takeIf { it.isNotEmpty() }
            ?: SecurePrefs.getDeviceName(context)
        val resolvedDeviceId = record.deviceId?.trim()?.takeIf { it.isNotEmpty() }
            ?: SecurePrefs.getDeviceId(context)

        val map = hashMapOf<String, Any>(
            "amount" to amount,
            "amountMinor" to record.amountMinor,
            "currency" to record.currency.ifBlank { "INR" },
            "senderName" to (record.senderName?.trim()?.takeIf { it.isNotEmpty() }?.take(80) ?: "Unknown"),
            "sourceApp" to record.sourceApp.trim().ifEmpty { "PayHook" }.take(40),
            "status" to TransactionQueueDb.SYNC_SYNCED,
            "captureStatus" to record.captureStatus,
            "createdAt" to record.transactionTimestamp,
            "ownerUid" to ownerUid,
            "deviceName" to resolvedDeviceName.take(60),
            "deviceId" to resolvedDeviceId.take(40)
        )
        record.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["upiRefNumber"] = it.take(32)
        }
        record.upiReference?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["upiReference"] = it.take(64)
        }
        return map
    }

    private fun sanitizeKey(raw: String): String {
        return raw.replace(Regex("""[.#$\[\]/]"""), "_").take(32)
    }
}
