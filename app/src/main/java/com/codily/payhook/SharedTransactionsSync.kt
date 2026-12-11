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
import java.util.Locale
import java.util.UUID

data class SharedObserverHandle(
    val query: Query,
    val listener: ValueEventListener
)

data class SharedTransactionItem(
    val key: String,
    val amount: Double,
    val senderName: String,
    val sourceApp: String,
    val upiRefNumber: String?,
    val matchedOrder: String?,
    val status: String,
    val createdAt: Long,
    val deviceName: String? = null,
    val deviceId: String? = null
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
    val lastSeenAt: Long = 0L
)

object SharedTransactionsSync {
    private const val TAG = "SharedTransactionsSync"
    private const val NODE_ECOSYSTEMS = "ecosystems"
    private const val NODE_DEVICES = "devices"
    private const val NODE_MEMBERS = "members"
    private const val NODE_TRANSACTIONS = "transactions"
    private const val NODE_PAIRING_CODES = "pairing_codes"
    private const val PAIRING_CODE_TTL_MS = 24L * 60L * 60L * 1000L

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

    private fun ecosystemRef(root: DatabaseReference, ownerUid: String): DatabaseReference {
        return root.child(NODE_ECOSYSTEMS).child(ownerUid)
    }

    data class EcosystemCapabilities(
        val canListen: Boolean,
        val canConfigureWebhooks: Boolean,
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
                canConfigureWebhooks = true,
                canPublishToEcosystem = true,
                canViewEcosystem = true,
                canManageDevices = true
            )
        }
        val hasOwner = pairedOwnerUid.isNotBlank()
        if (hasOwner && pairedRole == "RELAY") {
            return EcosystemCapabilities(
                canListen = true,
                canConfigureWebhooks = false,
                canPublishToEcosystem = true,
                canViewEcosystem = true,
                canManageDevices = false
            )
        }
        if (hasOwner && pairedRole == "VIEWER") {
            return EcosystemCapabilities(
                canListen = false,
                canConfigureWebhooks = false,
                canPublishToEcosystem = false,
                canViewEcosystem = true,
                canManageDevices = false
            )
        }
        return EcosystemCapabilities(
            canListen = true,
            canConfigureWebhooks = true,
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

    fun canCurrentDevicePublish(context: Context): Boolean {
        val appContext = context.applicationContext
        return isOwnerAuthenticated() || SecurePrefs.isPairedRelayDevice(appContext)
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
            SecurePrefs.setSharedFeedPublishEnabled(appContext, true)
            registerOrUpdateCurrentDevice(appContext)
            onResult(Result.success(userEmail))
        }.addOnFailureListener { e ->
            onResult(Result.failure(e))
        }
    }

    fun signOutOwner(context: Context, onComplete: () -> Unit = {}) {
        val appContext = context.applicationContext
        SecurePrefs.setSharedFeedPublishEnabled(appContext, false)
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
                if (remoteStatus == "REVOKED") {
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
                val createdAt = snap.child("createdAt").getValue(Long::class.java) ?: now
                val pairingCode = snap.child("pairingCode").getValue(String::class.java)
                    ?: SecurePrefs.getPairedCode(appContext).takeIf { it.isNotEmpty() }

                val update = hashMapOf<String, Any>(
                    "deviceId" to deviceId,
                    "deviceName" to effectiveName,
                    "model" to model,
                    "role" to remoteRole,
                    "status" to "ONLINE",
                    "authUid" to user.uid,
                    "ownerUid" to pairedOwnerUid,
                    "createdAt" to createdAt,
                    "lastSeenAt" to now
                )
                if (!pairingCode.isNullOrBlank()) {
                    update["pairingCode"] = pairingCode
                }
                devRef.setValue(update)
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Unable to verify paired device registration", e)
            }
    }

    fun createUserDeviceWithPairingCode(
        @Suppress("UNUSED_PARAMETER") context: Context,
        deviceName: String,
        role: String,
        onResult: (Result<ConnectedDeviceItem>) -> Unit
    ) {
        val user = authOrNull()?.currentUser
        if (user == null || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val cleanName = deviceName.trim().take(40)
        if (cleanName.isEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Enter a device name")))
            return
        }
        val cleanRole = if (role == "RELAY") "RELAY" else "VIEWER"
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }

        val now = System.currentTimeMillis()
        val newDeviceId = "DEV-${UUID.randomUUID().toString().replace("-", "").take(10).uppercase(Locale.US)}"
        val code = "PHK-${(1000..9999).random()}"

        val deviceMap = hashMapOf<String, Any>(
            "deviceId" to newDeviceId,
            "deviceName" to cleanName,
            "model" to "Pending pairing",
            "role" to cleanRole,
            "status" to "PENDING",
            "pairingCode" to code,
            "ownerUid" to user.uid,
            "createdAt" to now,
            "lastSeenAt" to 0L
        )
        val codeMap = hashMapOf<String, Any>(
            "code" to code,
            "deviceId" to newDeviceId,
            "deviceName" to cleanName,
            "role" to cleanRole,
            "ownerUid" to user.uid,
            "createdAt" to now,
            "expiresAt" to (now + PAIRING_CODE_TTL_MS),
            "claimed" to false
        )

        val updates = hashMapOf<String, Any>(
            "$NODE_ECOSYSTEMS/${user.uid}/$NODE_DEVICES/$newDeviceId" to deviceMap,
            "$NODE_PAIRING_CODES/$code" to codeMap
        )
        root.updateChildren(updates)
            .addOnSuccessListener {
                onResult(
                    Result.success(
                        ConnectedDeviceItem(
                            deviceId = newDeviceId,
                            deviceName = cleanName,
                            model = "Pending pairing",
                            role = cleanRole,
                            status = "PENDING",
                            pairingCode = code,
                            ownerUid = user.uid,
                            createdAt = now,
                            lastSeenAt = 0L
                        )
                    )
                )
            }
            .addOnFailureListener { e ->
                onResult(Result.failure(e))
            }
    }

    fun pairDeviceWithCode(
        context: Context,
        rawCode: String,
        customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit
    ) {
        val appContext = context.applicationContext
        val code = rawCode.trim().uppercase(Locale.US)
        if (!code.startsWith("PHK-") || code.length < 8) {
            onResult(Result.failure(IllegalArgumentException("Enter a valid pairing code (e.g. PHK-8492)")))
            return
        }

        ensureViewerSignedIn { ready ->
            val user = authOrNull()?.currentUser
            val root = dbRefOrNull()
            if (!ready || user == null || root == null) {
                onResult(Result.failure(IllegalStateException("Unable to connect to Firebase")))
                return@ensureViewerSignedIn
            }

            val codeRef = root.child(NODE_PAIRING_CODES).child(code)
            codeRef.get()
                .addOnSuccessListener { snap ->
                    if (!snap.exists()) {
                        onResult(Result.failure(IllegalStateException("Pairing code not found")))
                        return@addOnSuccessListener
                    }
                    val claimed = snap.child("claimed").getValue(Boolean::class.java) ?: false
                    if (claimed) {
                        onResult(Result.failure(IllegalStateException("Pairing code was already used")))
                        return@addOnSuccessListener
                    }
                    val expiresAt = snap.child("expiresAt").getValue(Long::class.java) ?: 0L
                    val now = System.currentTimeMillis()
                    if (expiresAt > 0L && now > expiresAt) {
                        onResult(Result.failure(IllegalStateException("Pairing code expired")))
                        return@addOnSuccessListener
                    }

                    val deviceId = snap.child("deviceId").getValue(String::class.java)?.trim()
                    val assignedName = snap.child("deviceName").getValue(String::class.java)?.trim()
                    val role = snap.child("role").getValue(String::class.java)?.trim() ?: "VIEWER"
                    val ownerUid = snap.child("ownerUid").getValue(String::class.java)?.trim()
                    if (deviceId.isNullOrEmpty() || ownerUid.isNullOrEmpty()) {
                        onResult(Result.failure(IllegalStateException("Malformed pairing record")))
                        return@addOnSuccessListener
                    }

                    val finalName = customDeviceName?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
                        ?: assignedName?.takeIf { it.isNotEmpty() }?.take(40)
                        ?: SecurePrefs.getDeviceName(appContext)
                    val model = (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android").take(40)
                    val createdAt = snap.child("createdAt").getValue(Long::class.java) ?: now

                    // Step 1: Claim pairing code so RTDB rules can verify claimedByUid on root
                    val claimUpdates = hashMapOf<String, Any>(
                        "claimed" to true,
                        "claimedByUid" to user.uid,
                        "claimedAt" to now
                    )
                    codeRef.updateChildren(claimUpdates)
                        .addOnSuccessListener {
                            // Step 2: Register membership & device inside the owner's isolated ecosystem
                            val memberMap = hashMapOf<String, Any>(
                                "deviceId" to deviceId,
                                "role" to role,
                                "status" to "ONLINE",
                                "pairingCode" to code
                            )
                            val deviceMap = hashMapOf<String, Any>(
                                "deviceId" to deviceId,
                                "deviceName" to finalName,
                                "model" to model,
                                "role" to role,
                                "status" to "ONLINE",
                                "pairingCode" to code,
                                "authUid" to user.uid,
                                "ownerUid" to ownerUid,
                                "createdAt" to createdAt,
                                "lastSeenAt" to now
                            )
                            val ecosystemUpdates = hashMapOf<String, Any>(
                                "$NODE_ECOSYSTEMS/$ownerUid/$NODE_MEMBERS/${user.uid}" to memberMap,
                                "$NODE_ECOSYSTEMS/$ownerUid/$NODE_DEVICES/$deviceId" to deviceMap
                            )
                            root.updateChildren(ecosystemUpdates)
                                .addOnSuccessListener {
                                    SecurePrefs.setDeviceId(appContext, deviceId)
                                    SecurePrefs.setDeviceName(appContext, finalName)
                                    SecurePrefs.setPairedOwnerUid(appContext, ownerUid)
                                    SecurePrefs.setPairedDeviceRole(appContext, role)
                                    SecurePrefs.setPairedCode(appContext, code)
                                    SecurePrefs.setSharedFeedPublishEnabled(appContext, role == "RELAY")

                                    onResult(
                                        Result.success(
                                            ConnectedDeviceItem(
                                                deviceId = deviceId,
                                                deviceName = finalName,
                                                model = model,
                                                role = role,
                                                status = "ONLINE",
                                                pairingCode = code,
                                                authUid = user.uid,
                                                ownerUid = ownerUid,
                                                createdAt = createdAt,
                                                lastSeenAt = now
                                            )
                                        )
                                    )
                                }
                                .addOnFailureListener { e ->
                                    onResult(Result.failure(e))
                                }
                        }
                        .addOnFailureListener { e ->
                            onResult(Result.failure(e))
                        }
                }
                .addOnFailureListener { e ->
                    onResult(Result.failure(e))
                }
        }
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
            TransactionQueueDb.getInstance(appContext).updateDeviceNameForDeviceId(deviceId, cleanName)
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
        val cleanRole = if (newRole == "RELAY") "RELAY" else "VIEWER"
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }

        val updates = hashMapOf<String, Any>(
            "$NODE_ECOSYSTEMS/${user.uid}/$NODE_DEVICES/${device.deviceId}/role" to cleanRole
        )
        val memberUid = device.authUid?.takeIf { it.isNotBlank() }
        if (memberUid != null) {
            updates["$NODE_ECOSYSTEMS/${user.uid}/$NODE_MEMBERS/$memberUid/role"] = cleanRole
        }
        val pairingCode = device.pairingCode?.takeIf { it.isNotBlank() }
        if (pairingCode != null && device.status == "PENDING") {
            updates["$NODE_PAIRING_CODES/$pairingCode/role"] = cleanRole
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
            "$NODE_ECOSYSTEMS/${user.uid}/$NODE_DEVICES/${device.deviceId}/status" to "REVOKED"
        )
        val memberUid = device.authUid?.takeIf { it.isNotBlank() }
        if (memberUid != null) {
            updates["$NODE_ECOSYSTEMS/${user.uid}/$NODE_MEMBERS/$memberUid"] = null
        }
        val pairingCode = device.pairingCode?.trim()?.takeIf { it.isNotEmpty() }
        if (pairingCode != null) {
            updates["$NODE_PAIRING_CODES/$pairingCode"] = null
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
                    onError(error.message)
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

    private fun parseDeviceSnapshot(child: DataSnapshot, fallbackOwnerUid: String): ConnectedDeviceItem? {
        if (!child.exists()) return null
        return try {
            val id = child.child("deviceId").getValue(String::class.java)
                ?: child.key
                ?: return null
            val name = child.child("deviceName").getValue(String::class.java) ?: id
            val model = child.child("model").getValue(String::class.java) ?: "Android"
            val role = child.child("role").getValue(String::class.java) ?: "VIEWER"
            val status = child.child("status").getValue(String::class.java) ?: "ONLINE"
            val pairingCode = child.child("pairingCode").getValue(String::class.java)
            val authUid = child.child("authUid").getValue(String::class.java)
            val devOwnerUid = child.child("ownerUid").getValue(String::class.java) ?: fallbackOwnerUid
            val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
            val lastSeenAt = child.child("lastSeenAt").getValue(Long::class.java) ?: 0L

            ConnectedDeviceItem(
                deviceId = id,
                deviceName = name,
                model = model,
                role = role,
                status = status,
                pairingCode = pairingCode,
                authUid = authUid,
                ownerUid = devOwnerUid,
                createdAt = createdAt,
                lastSeenAt = lastSeenAt
            )
        } catch (e: Exception) {
            Log.w(TAG, "Skipping malformed device record", e)
            null
        }
    }

    fun publishIfEnabled(context: Context, record: TransactionRecord) {
        val appContext = context.applicationContext
        if (!SecurePrefs.isSharedFeedPublishEnabled(appContext)) return
        val user = authOrNull()?.currentUser ?: return
        val canPublish = !user.isAnonymous || SecurePrefs.isPairedRelayDevice(appContext)
        if (!canPublish) return
        val ownerUid = getActiveEcosystemOwnerUid(appContext) ?: return
        val root = dbRefOrNull() ?: return

        val payload = buildPayloadMap(appContext, record, ownerUid) ?: return
        val deviceKey = sanitizeKey(record.deviceId ?: SecurePrefs.getDeviceId(appContext))
        val key = "tx_${record.createdAt}_${deviceKey}_${record.id}"
        ecosystemRef(root, ownerUid).child(NODE_TRANSACTIONS).child(key)
            .setValue(payload)
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to publish shared transaction #$key", e)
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
            val deviceKey = sanitizeKey(record.deviceId ?: SecurePrefs.getDeviceId(appContext))
            val key = "tx_${record.createdAt}_${deviceKey}_${record.id}"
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
                    try {
                        val key = child.key ?: continue
                        val amount = child.child("amount").getValue(Double::class.java)
                            ?: child.child("amount").getValue(Long::class.java)?.toDouble()
                            ?: continue
                        val senderName = child.child("senderName").getValue(String::class.java) ?: "Unknown"
                        val sourceApp = child.child("sourceApp").getValue(String::class.java) ?: "PayHook"
                        val utr = child.child("upiRefNumber").getValue(String::class.java)
                        val order = child.child("matchedOrder").getValue(String::class.java)
                        val status = child.child("status").getValue(String::class.java) ?: TransactionQueueDb.STATUS_SENT
                        val createdAt = child.child("createdAt").getValue(Long::class.java) ?: 0L
                        val deviceName = child.child("deviceName").getValue(String::class.java)
                        val deviceId = child.child("deviceId").getValue(String::class.java)

                        list.add(
                            SharedTransactionItem(
                                key = key,
                                amount = amount,
                                senderName = senderName,
                                sourceApp = sourceApp,
                                upiRefNumber = utr,
                                matchedOrder = order,
                                status = status,
                                createdAt = createdAt,
                                deviceName = deviceName,
                                deviceId = deviceId
                            )
                        )
                    } catch (e: Exception) {
                        Log.w(TAG, "Skipping malformed shared transaction entry", e)
                    }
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

    fun removeObserver(handle: SharedObserverHandle?) {
        if (handle == null) return
        handle.query.removeEventListener(handle.listener)
    }

    private fun buildPayloadMap(
        context: Context,
        record: TransactionRecord,
        ownerUid: String
    ): Map<String, Any>? {
        val amount = record.amount?.takeIf { it > 0.0 } ?: return null
        val syncStatus = when (record.status) {
            TransactionQueueDb.STATUS_CAPTURED -> TransactionQueueDb.STATUS_SENT
            else -> record.status
        }
        val resolvedDeviceName = record.deviceName?.trim()?.takeIf { it.isNotEmpty() }
            ?: SecurePrefs.getDeviceName(context)
        val resolvedDeviceId = record.deviceId?.trim()?.takeIf { it.isNotEmpty() }
            ?: SecurePrefs.getDeviceId(context)

        val map = hashMapOf<String, Any>(
            "amount" to amount,
            "senderName" to (record.senderName?.trim()?.takeIf { it.isNotEmpty() }?.take(80) ?: "Unknown"),
            "sourceApp" to record.sourceApp.trim().ifEmpty { "PayHook" }.take(40),
            "status" to syncStatus,
            "createdAt" to record.createdAt,
            "ownerUid" to ownerUid,
            "deviceName" to resolvedDeviceName.take(60),
            "deviceId" to resolvedDeviceId.take(40)
        )
        record.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["upiRefNumber"] = it.take(32)
        }
        record.matchedOrder?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["matchedOrder"] = it.take(40)
        }
        return map
    }

    private fun sanitizeKey(raw: String): String {
        return raw.replace(Regex("""[.#$\[\]/]"""), "_").take(32)
    }
}
