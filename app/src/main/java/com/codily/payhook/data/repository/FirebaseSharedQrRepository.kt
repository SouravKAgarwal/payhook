package com.codily.payhook.data.repository

import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.qr.QrSourceType
import com.codily.payhook.domain.qr.SharedQrRecord
import com.codily.payhook.domain.qr.SharedQrRepository
import com.codily.payhook.domain.qr.UpiUriBuilder
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.MutableData
import com.google.firebase.database.Transaction
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.suspendCancellableCoroutine
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

@Singleton
class FirebaseSharedQrRepository @Inject constructor(
    private val firebaseClients: FirebaseClients,
    private val authRepository: AuthRepository,
    private val preferencesRepository: PreferencesRepository,
) : SharedQrRepository {

    companion object {
        private val QR_CONTENT_FIELDS = listOf(
            "ownerUid",
            "upiId",
            "payeeName",
            "upiUri",
            "baseUpiUri",
            "note",
            "amountMinor",
            "sourceType",
            "isSignedQr",
        )

        internal fun hasSameQrContent(existing: Map<*, *>?, payload: Map<String, Any>): Boolean {
            return (existing != null) && QR_CONTENT_FIELDS.all { key -> existing[key] == payload[key] }
        }

        internal fun toPayloadMap(
            record: SharedQrRecord,
            ownerUid: String,
            deviceId: String,
            deviceName: String,
        ): Map<String, Any> {
            val sharedQr = UpiUriBuilder.validateAndBuild(
                rawUpiId = record.upiId,
                rawPayeeName = record.payeeName,
                rawAmount = "",
                rawNote = record.note,
                baseUpiUri = record.baseUpiUri ?: record.upiUri,
            )
            require(sharedQr.isValid) { "Cannot share an invalid merchant QR" }
            val sharedUri = requireNotNull(sharedQr.uri) { "Cannot share a merchant QR without a URI" }
            val sharedRequest = requireNotNull(sharedQr.request) { "Cannot share a merchant QR without payment details" }
            val map = linkedMapOf<String, Any>(
                "ownerUid" to ownerUid,
                "upiId" to sharedRequest.upiId.trim(),
                "payeeName" to sharedRequest.payeeName.trim().take(80),
                "upiUri" to sharedUri.trim().take(2048),
                "sourceType" to sharedRequest.sourceType.name,
                "isSignedQr" to sharedRequest.isSignedQr,
                "updatedByDeviceId" to deviceId,
                "updatedByDeviceName" to deviceName.take(60),
                "updatedAt" to (if (record.updatedAt > 0L) record.updatedAt else System.currentTimeMillis()),
            )
            sharedUri.takeIf {
                (sharedRequest.sourceType == QrSourceType.UPLOADED) && (it.length <= 2048)
            }?.let { uri ->
                map["baseUpiUri"] = uri
            }
            sharedRequest.note?.trim()?.takeIf { it.isNotEmpty() }?.let { cleanNote ->
                map["note"] = cleanNote.take(80)
            }
            return map
        }

        internal fun parseSnapshot(snapshot: DataSnapshot, fallbackOwnerUid: String): SharedQrRecord? {
            if (!snapshot.exists()) return null
            val upiId = snapshot.child("upiId").getValue(String::class.java)?.trim().orEmpty()
            val payeeName = snapshot.child("payeeName").getValue(String::class.java)?.trim().orEmpty()
            val upiUri = snapshot.child("upiUri").getValue(String::class.java)?.trim().orEmpty()
            if (upiId.isEmpty() || payeeName.isEmpty() || !upiUri.startsWith("upi://pay?")) {
                return null
            }
            val ownerUid = snapshot.child("ownerUid").getValue(String::class.java)?.trim()
                ?.takeIf { it.isNotEmpty() } ?: fallbackOwnerUid
            val baseUpiUri = snapshot.child("baseUpiUri").getValue(String::class.java)?.trim()
                ?.takeIf { it.startsWith("upi://pay?") }
            val note = snapshot.child("note").getValue(String::class.java)?.trim()
                ?.takeIf { it.isNotEmpty() }
            val amountMinor = snapshot.child("amountMinor").getValue(Long::class.java)
                ?.takeIf { it > 0L }
            val sourceType = when (snapshot.child("sourceType").getValue(String::class.java)) {
                QrSourceType.UPLOADED.name -> QrSourceType.UPLOADED
                else -> QrSourceType.GENERATED
            }
            val isSignedQr = snapshot.child("isSignedQr").getValue(Boolean::class.java) ?: false
            val updatedByDeviceId = snapshot.child("updatedByDeviceId").getValue(String::class.java).orEmpty()
            val updatedByDeviceName = snapshot.child("updatedByDeviceName").getValue(String::class.java).orEmpty()
            val updatedAt = snapshot.child("updatedAt").getValue(Long::class.java) ?: 0L

            return SharedQrRecord(
                ownerUid = ownerUid,
                upiId = upiId,
                payeeName = payeeName,
                upiUri = upiUri,
                baseUpiUri = baseUpiUri,
                note = note,
                amountMinor = amountMinor,
                sourceType = sourceType,
                isSignedQr = isSignedQr,
                updatedByDeviceId = updatedByDeviceId,
                updatedByDeviceName = updatedByDeviceName,
                updatedAt = updatedAt,
            )
        }
    }

    override fun observeSharedQr(ownerUid: String?): Flow<SharedQrRecord?> {
        val cleanOwnerUid = ownerUid?.trim()?.takeIf { it.isNotEmpty() } ?: return flowOf(null)
        val root = firebaseClients.databaseRefOrNull() ?: return flowOf(null)
        return callbackFlow {
            val ref = FirebaseSchema.ecosystemRef(root, cleanOwnerUid)
                .child(FirebaseSchema.NODE_SHARED_QR)
            val listener = object : ValueEventListener {
                override fun onDataChange(snapshot: DataSnapshot) {
                    trySend(parseSnapshot(snapshot, cleanOwnerUid))
                }

                override fun onCancelled(error: DatabaseError) {
                    trySend(null)
                }
            }
            ref.addValueEventListener(listener)
            awaitClose { ref.removeEventListener(listener) }
        }
    }

    override suspend fun publishSharedQr(record: SharedQrRecord): Result<Unit> {
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || user.isAnonymous || !authRepository.isOwnerAuthenticated()) {
            return Result.failure(IllegalStateException("Only ecosystem owner can share a QR"))
        }
        val root = firebaseClients.databaseRefOrNull()
            ?: return Result.failure(IllegalStateException("Firebase Database unavailable"))

        val payload = toPayloadMap(
            record = record,
            ownerUid = user.uid,
            deviceId = preferencesRepository.getDeviceId(),
            deviceName = preferencesRepository.getDeviceName(),
        )
        return suspendCancellableCoroutine { cont ->
            val ref = FirebaseSchema.ecosystemRef(root, user.uid).child(FirebaseSchema.NODE_SHARED_QR)
            ref.runTransaction(
                object : Transaction.Handler {
                    override fun doTransaction(currentData: MutableData): Transaction.Result {
                        val existing = currentData.value as? Map<*, *>
                        if (hasSameQrContent(existing, payload)) return Transaction.abort()
                        currentData.value = payload
                        return Transaction.success(currentData)
                    }

                    override fun onComplete(
                        error: DatabaseError?,
                        committed: Boolean,
                        currentData: DataSnapshot?,
                    ) {
                        if (!cont.isActive) return
                        val unchanged = currentData?.value
                            ?.let { hasSameQrContent(it as? Map<*, *>, payload) } == true
                        when {
                            error != null -> cont.resume(Result.failure(error.toException()))
                            committed || unchanged -> cont.resume(Result.success(Unit))
                            else -> cont.resume(Result.failure(IllegalStateException("Unable to publish shared QR")))
                        }
                    }
                },
            )
        }
    }

    override suspend fun clearSharedQr(): Result<Unit> {
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || user.isAnonymous || !authRepository.isOwnerAuthenticated()) {
            return Result.failure(IllegalStateException("Only ecosystem owner can clear shared QR"))
        }
        val root = firebaseClients.databaseRefOrNull()
            ?: return Result.failure(IllegalStateException("Firebase Database unavailable"))

        return suspendCancellableCoroutine { cont ->
            FirebaseSchema.ecosystemRef(root, user.uid)
                .child(FirebaseSchema.NODE_SHARED_QR)
                .removeValue()
                .addOnSuccessListener {
                    if (cont.isActive) cont.resume(Result.success(Unit))
                }
                .addOnFailureListener { e ->
                    if (cont.isActive) cont.resume(Result.failure(e))
                }
        }
    }
}
