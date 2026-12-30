package com.codily.payhook.data.repository

import android.os.Build
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.model.ConnectedDeviceItem
import com.codily.payhook.domain.pairing.InvitationClaimDecision
import com.codily.payhook.domain.pairing.InvitationClaimSnapshot
import com.codily.payhook.domain.pairing.PairingInvitationRules
import com.codily.payhook.domain.pairing.PairingRepository
import com.codily.payhook.domain.pairing.PairingTokenCodec
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.MutableData
import com.google.firebase.database.ServerValue
import com.google.firebase.database.Transaction
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebasePairingRepository @Inject constructor(
    private val firebaseClients: FirebaseClients,
    private val authRepository: AuthRepository,
    private val preferencesRepository: PreferencesRepository,
) : PairingRepository {

    override fun restoreTeamMembership(onResult: (ConnectedDeviceItem?) -> Unit) {
        val uid = authRepository.currentUserUid() ?: return onResult(null)
        val root = firebaseClients.databaseRefOrNull() ?: return onResult(null)
        // The private lookup is only a hint. Check the current membership and device before restoring.
        root.child(FirebaseSchema.NODE_TEAM_STORES).child(uid).get().addOnSuccessListener lookup@{ link ->
            val owner = link.getValue(String::class.java) ?: return@lookup onResult(null)
            if (owner == uid || owner.isBlank()) return@lookup onResult(null)
            val store = FirebaseSchema.ecosystemRef(root, owner)
            store.child(FirebaseSchema.NODE_MEMBERS).child(uid).get().addOnSuccessListener member@{ membership ->
                val id = membership.child("deviceId").getValue(String::class.java) ?: return@member onResult(null)
                val role = membership.child("role").value
                if (membership.child("ownerUid").value != owner || membership.child("uid").value != uid ||
                    membership.child("status").value != "ONLINE" || (role != "RELAY" && role != "VIEWER")
                ) {
                    return@member onResult(null)
                }
                store.child(FirebaseSchema.NODE_DEVICES).child(id).get().addOnSuccessListener device@{ snapshot ->
                    val item = FirebaseSchema.parseDeviceSnapshot(snapshot, owner)
                    if (item == null || item.status == "REVOKED" || item.authUid != uid ||
                        item.ownerUid != owner || item.deviceId != id || item.role != role ||
                        authRepository.currentUserUid() != uid
                    ) return@device onResult(null)
                    saveMembership(owner, id, item.deviceName, item.role)
                    onResult(item)
                }.addOnFailureListener { onResult(null) }
            }.addOnFailureListener { onResult(null) }
        }.addOnFailureListener { onResult(null) }
    }

    private fun saveMembership(owner: String, id: String, name: String, role: String) {
        preferencesRepository.clearPairing()
        preferencesRepository.setDeviceId(id)
        preferencesRepository.setDeviceName(name)
        preferencesRepository.setPairedDeviceRole(role)
        preferencesRepository.setPairedOwnerUid(owner)
        preferencesRepository.setSharedFeedPublishEnabled(role == "RELAY")
        authRepository.refreshSession()
    }

    override fun createPairingToken(
        deviceName: String,
        role: String,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || !authRepository.isOwnerAuthenticated()) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val cleanName = deviceName.trim().take(40)
        if (cleanName.isEmpty() || '@' in deviceName) {
            onResult(Result.failure(IllegalArgumentException("Enter a device name")))
            return
        }
        val cleanRole = if (role == "RELAY") "RELAY" else "VIEWER"
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }

        val rawToken = PairingTokenCodec.generatePairingToken()
        val tokenHash = PairingTokenCodec.hashPairingToken(rawToken)
            ?: run {
                onResult(Result.failure(IllegalStateException("Unable to hash pairing token")))
                return
            }
        val deviceId = "DEV-${UUID.randomUUID().toString().replace("-", "").take(12).uppercase(Locale.US)}"
        val now = System.currentTimeMillis()
        val expiresAt = now + PairingInvitationRules.INVITATION_TTL_MS

        val invitationPayload = hashMapOf<String, Any>(
            "tokenHash" to tokenHash,
            "ownerUid" to user.uid,
            "deviceId" to deviceId,
            "deviceName" to cleanName,
            "role" to cleanRole,
            "status" to "ACTIVE",
            "createdAt" to now,
            "expiresAt" to expiresAt,
        )
        val lookupPayload = hashMapOf<String, Any>(
            "ownerUid" to user.uid,
            "expiresAt" to expiresAt,
        )
        val devicePayload = hashMapOf<String, Any>(
            "deviceId" to deviceId,
            "deviceName" to cleanName,
            "model" to "Pending pairing",
            "role" to cleanRole,
            "status" to "PENDING",
            "ownerUid" to user.uid,
            "invitationTokenHash" to tokenHash,
            "expiresAt" to expiresAt,
            "createdAt" to now,
        )

        val updates = hashMapOf<String, Any>(
            "${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_INVITATIONS}/$tokenHash" to invitationPayload,
            "${FirebaseSchema.NODE_INVITATION_LOOKUP}/$tokenHash" to lookupPayload,
            "${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_DEVICES}/$deviceId" to devicePayload,
        )

        root.updateChildren(updates)
            .addOnSuccessListener {
                onResult(
                    Result.success(
                        ConnectedDeviceItem(
                            deviceId = deviceId,
                            deviceName = cleanName,
                            model = "Pending pairing",
                            role = cleanRole,
                            status = "PENDING",
                            pairingCode = rawToken,
                            ownerUid = user.uid,
                            createdAt = now,
                            tokenHash = tokenHash,
                            expiresAt = expiresAt,
                        ),
                    ),
                )
            }
            .addOnFailureListener { err ->
                onResult(Result.failure(err))
            }
    }

    override fun claimPairingToken(
        rawToken: String,
        customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        if ('@' in customDeviceName.orEmpty()) {
            onResult(Result.failure(IllegalArgumentException("Enter a device name without an email address")))
            return
        }
        val payload = PairingTokenCodec.parsePairingPayload(rawToken)
        val tokenHash = payload?.token?.let { PairingTokenCodec.hashPairingToken(it) }
        if ((payload == null) || (tokenHash == null)) {
            onResult(Result.failure(IllegalArgumentException("Enter a valid pairing token or scan the pairing QR code")))
            return
        }

        authRepository.ensureViewerSignedIn { ready ->
            val user = firebaseClients.authOrNull()?.currentUser
            val root = firebaseClients.databaseRefOrNull()
            if (!ready || (user == null) || (root == null)) {
                onResult(Result.failure(IllegalStateException("Unable to connect to Firebase")))
                return@ensureViewerSignedIn
            }

            resolveOwnerUid(root, tokenHash, payload.ownerUid) { ownerResult ->
                ownerResult.onSuccess { ownerUid ->
                    if (ownerUid == user.uid) {
                        onResult(Result.failure(IllegalStateException("Use a separate team account or sign in as the store owner")))
                        return@onSuccess
                    }
                    FirebaseSchema.ecosystemRef(root, user.uid).child(FirebaseSchema.NODE_DEVICES)
                        .limitToFirst(1).get()
                        .addOnSuccessListener { devices ->
                            if (devices.exists()) {
                                onResult(Result.failure(IllegalStateException("This account owns a store. Sign in as Admin.")))
                            } else if (user.uid != authRepository.currentUserUid()) {
                                onResult(Result.failure(IllegalStateException("Account changed")))
                            } else {
                                claimAgainstOwner(
                                    root = root,
                                    ownerUid = ownerUid,
                                    tokenHash = tokenHash,
                                    claimerUid = user.uid,
                                    customDeviceName = customDeviceName,
                                    onResult = onResult,
                                )
                            }
                        }
                        .addOnFailureListener { onResult(Result.failure(it)) }
                }.onFailure { err ->
                    onResult(Result.failure(err))
                }
            }
        }
    }

    private fun resolveOwnerUid(
        root: DatabaseReference,
        tokenHash: String,
        hintOwnerUid: String?,
        onResult: (Result<String>) -> Unit,
    ) {
        val cleanHint = hintOwnerUid?.trim()?.takeIf { it.isNotEmpty() }
        if (cleanHint != null) {
            onResult(Result.success(cleanHint))
            return
        }
        root.child(FirebaseSchema.NODE_INVITATION_LOOKUP).child(tokenHash).get()
            .addOnSuccessListener { snap ->
                val ownerUid = snap.child("ownerUid").getValue(String::class.java)?.trim()
                val expiresAt = snap.child("expiresAt").getValue(Long::class.java) ?: 0L
                when {
                    ownerUid.isNullOrEmpty() ->
                        onResult(Result.failure(IllegalStateException("Pairing invitation not found or expired")))
                    (expiresAt > 0L) && (expiresAt < System.currentTimeMillis()) ->
                        onResult(Result.failure(IllegalStateException("This pairing invitation has expired")))
                    else -> onResult(Result.success(ownerUid))
                }
            }
            .addOnFailureListener { err ->
                onResult(Result.failure(err))
            }
    }

    private fun claimAgainstOwner(
        root: DatabaseReference,
        ownerUid: String,
        tokenHash: String,
        claimerUid: String,
        customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        val invRef = FirebaseSchema.ecosystemRef(root, ownerUid)
            .child(FirebaseSchema.NODE_INVITATIONS)
            .child(tokenHash)

        var rejectionReason: String? = null
        var sawRealSnapshot = false

        invRef.runTransaction(
            object : Transaction.Handler {
                override fun doTransaction(currentData: MutableData): Transaction.Result {
                    rejectionReason = null
                    if (currentData.value == null) {
                        sawRealSnapshot = false
                        return Transaction.success(currentData)
                    }
                    sawRealSnapshot = true
                    val snapshot = parseMutableInvitation(tokenHash, ownerUid, currentData)
                    if (snapshot == null) {
                        rejectionReason = "Malformed pairing invitation"
                        return Transaction.abort()
                    }
                    val decision = PairingInvitationRules.evaluateClaim(
                        snapshot = snapshot,
                        claimerUid = claimerUid,
                        nowMillis = System.currentTimeMillis(),
                    )
                    return when (decision) {
                        is InvitationClaimDecision.ProceedToClaim -> {
                            currentData.child("status").value = "CLAIMED"
                            currentData.child("claimedBy").value = claimerUid
                            currentData.child("claimedAt").value = ServerValue.TIMESTAMP
                            Transaction.success(currentData)
                        }
                        is InvitationClaimDecision.AlreadyClaimedByCaller -> {
                            Transaction.success(currentData)
                        }
                        is InvitationClaimDecision.Rejected -> {
                            rejectionReason = decision.reason
                            Transaction.abort()
                        }
                    }
                }

                override fun onComplete(
                    error: DatabaseError?,
                    committed: Boolean,
                    currentData: DataSnapshot?,
                ) {
                    if (error != null) {
                        val friendly = if (error.code == DatabaseError.PERMISSION_DENIED) {
                            IllegalStateException("Pairing invitation not found, expired, or already claimed")
                        } else {
                            error.toException()
                        }
                        onResult(Result.failure(friendly))
                        return
                    }
                    val reason = rejectionReason
                    if (!committed) {
                        onResult(Result.failure(IllegalStateException(reason ?: "Unable to claim invitation")))
                        return
                    }
                    if (!sawRealSnapshot && ((currentData == null) || !currentData.exists())) {
                        onResult(Result.failure(IllegalStateException("Pairing invitation not found")))
                        return
                    }
                    val finalInv = currentData?.let { parseSnapshotInvitation(tokenHash, ownerUid, it) }
                    if (finalInv == null) {
                        onResult(Result.failure(IllegalStateException("Pairing invitation disappeared")))
                        return
                    }
                    completeMembershipAndDeviceRegistration(
                        root = root,
                        invitation = finalInv,
                        claimerUid = claimerUid,
                        customDeviceName = customDeviceName,
                        onResult = onResult,
                    )
                }
            },
        )
    }

    private fun completeMembershipAndDeviceRegistration(
        root: DatabaseReference,
        invitation: InvitationClaimSnapshot,
        claimerUid: String,
        customDeviceName: String?,
        onResult: (Result<ConnectedDeviceItem>) -> Unit,
    ) {
        val now = System.currentTimeMillis()
        val effectiveName = customDeviceName?.trim()?.takeIf { it.isNotEmpty() }?.take(40)
            ?: invitation.deviceName.takeIf { it.isNotBlank() && '@' !in it }?.take(40)
            ?: preferencesRepository.getDeviceName().take(40)
        val model = (Build.MODEL?.takeIf { it.isNotBlank() } ?: "Android").take(40)
        val ownerUid = invitation.ownerUid
        val deviceId = invitation.deviceId
        val role = if (invitation.role == "RELAY") "RELAY" else "VIEWER"

        val memberPayload = hashMapOf<String, Any>(
            "uid" to claimerUid,
            "ownerUid" to ownerUid,
            "role" to role,
            "status" to "ONLINE",
            "deviceId" to deviceId,
            "invitationTokenHash" to invitation.tokenHash,
            "joinedAt" to now,
        )
        val devicePayload = hashMapOf<String, Any>(
            "deviceId" to deviceId,
            "deviceName" to effectiveName,
            "model" to model,
            "role" to role,
            "status" to "ONLINE",
            "authUid" to claimerUid,
            "ownerUid" to ownerUid,
            "invitationTokenHash" to invitation.tokenHash,
            "createdAt" to (invitation.createdAt.takeIf { it > 0L } ?: now),
            "lastSeenAt" to now,
        )

        val updates = hashMapOf<String, Any>(
            "${FirebaseSchema.NODE_TEAM_STORES}/$claimerUid" to ownerUid,
            "${FirebaseSchema.NODE_ECOSYSTEMS}/$ownerUid/${FirebaseSchema.NODE_MEMBERS}/$claimerUid" to memberPayload,
            "${FirebaseSchema.NODE_ECOSYSTEMS}/$ownerUid/${FirebaseSchema.NODE_DEVICES}/$deviceId" to devicePayload,
        )

        root.updateChildren(updates)
            .addOnSuccessListener {
                if (authRepository.currentUserUid() != claimerUid) {
                    onResult(Result.failure(IllegalStateException("Account changed")))
                    return@addOnSuccessListener
                }
                saveMembership(ownerUid, deviceId, effectiveName, role)

                onResult(
                    Result.success(
                        ConnectedDeviceItem(
                            deviceId = deviceId,
                            deviceName = effectiveName,
                            model = model,
                            role = role,
                            status = "ONLINE",
                            authUid = claimerUid,
                            ownerUid = ownerUid,
                            createdAt = invitation.createdAt,
                            lastSeenAt = now,
                            tokenHash = invitation.tokenHash,
                        ),
                    ),
                )
            }
            .addOnFailureListener { err ->
                onResult(Result.failure(err))
            }
    }

    private fun parseMutableInvitation(
        tokenHash: String,
        fallbackOwnerUid: String,
        data: MutableData,
    ): InvitationClaimSnapshot? {
        val map = data.value as? Map<*, *> ?: return null
        val ownerUid = (map["ownerUid"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: fallbackOwnerUid
        val deviceId = (map["deviceId"] as? String)?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val deviceName = (map["deviceName"] as? String)?.trim().orEmpty()
        val role = (map["role"] as? String)?.trim().orEmpty()
        val status = (map["status"] as? String)?.trim().orEmpty()
        val createdAt = (map["createdAt"] as? Number)?.toLong() ?: 0L
        val expiresAt = (map["expiresAt"] as? Number)?.toLong() ?: 0L
        val claimedBy = (map["claimedBy"] as? String)?.trim()?.takeIf { it.isNotEmpty() }
        return InvitationClaimSnapshot(
            tokenHash = tokenHash,
            ownerUid = ownerUid,
            deviceId = deviceId,
            deviceName = deviceName,
            role = role,
            status = status,
            createdAt = createdAt,
            expiresAt = expiresAt,
            claimedBy = claimedBy,
        )
    }

    private fun parseSnapshotInvitation(
        tokenHash: String,
        fallbackOwnerUid: String,
        snap: DataSnapshot,
    ): InvitationClaimSnapshot? {
        val ownerUid = snap.child("ownerUid").getValue(String::class.java)?.trim()?.takeIf { it.isNotEmpty() }
            ?: fallbackOwnerUid
        val deviceId = snap.child("deviceId").getValue(String::class.java)?.trim()?.takeIf { it.isNotEmpty() }
            ?: return null
        val deviceName = snap.child("deviceName").getValue(String::class.java)?.trim().orEmpty()
        val role = snap.child("role").getValue(String::class.java)?.trim().orEmpty()
        val status = snap.child("status").getValue(String::class.java)?.trim().orEmpty()
        val createdAt = snap.child("createdAt").getValue(Long::class.java) ?: 0L
        val expiresAt = snap.child("expiresAt").getValue(Long::class.java) ?: 0L
        val claimedBy = snap.child("claimedBy").getValue(String::class.java)?.trim()?.takeIf { it.isNotEmpty() }
        return InvitationClaimSnapshot(
            tokenHash = tokenHash,
            ownerUid = ownerUid,
            deviceId = deviceId,
            deviceName = deviceName,
            role = role,
            status = status,
            createdAt = createdAt,
            expiresAt = expiresAt,
            claimedBy = claimedBy,
        )
    }
}
