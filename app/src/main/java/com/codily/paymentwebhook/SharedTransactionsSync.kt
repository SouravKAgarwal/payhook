package com.codily.paymentwebhook

import android.content.Context
import android.util.Log
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseReference
import com.google.firebase.database.FirebaseDatabase
import com.google.firebase.database.Query
import com.google.firebase.database.ValueEventListener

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
    val createdAt: Long
)

object SharedTransactionsSync {
    private const val TAG = "SharedTransactionsSync"
    private const val NODE_SHARED_TX = "shared_transactions"
    private const val NODE_SHARED_META = "shared_meta"
    private const val KEY_OWNER_UID = "ownerUid"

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

    fun isOwnerAuthenticated(): Boolean {
        val user = authOrNull()?.currentUser ?: return false
        return !user.isAnonymous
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
            .addOnSuccessListener { onReady(true) }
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
            claimOrVerifyOwnerUid(context, uid, userEmail, onResult)
        }.addOnFailureListener { e ->
            onResult(Result.failure(e))
        }
    }

    private fun claimOrVerifyOwnerUid(
        context: Context,
        uid: String,
        email: String,
        onResult: (Result<String>) -> Unit
    ) {
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val ownerRef = root.child(NODE_SHARED_META).child(KEY_OWNER_UID)
        ownerRef.get()
            .addOnSuccessListener { snapshot ->
                val existingOwner = snapshot.getValue(String::class.java)
                when {
                    existingOwner.isNullOrBlank() -> {
                        ownerRef.setValue(uid)
                            .addOnSuccessListener {
                                SecurePrefs.setSharedFeedPublishEnabled(context, true)
                                onResult(Result.success(email))
                            }
                            .addOnFailureListener { e ->
                                signOutOwner(context) {
                                    onResult(Result.failure(e))
                                }
                            }
                    }
                    existingOwner == uid -> {
                        SecurePrefs.setSharedFeedPublishEnabled(context, true)
                        onResult(Result.success(email))
                    }
                    else -> {
                        signOutOwner(context) {
                            onResult(
                                Result.failure(
                                    IllegalStateException("Another owner account already claimed publishing")
                                )
                            )
                        }
                    }
                }
            }
            .addOnFailureListener { e ->
                onResult(Result.failure(e))
            }
    }

    fun signOutOwner(context: Context, onComplete: () -> Unit = {}) {
        SecurePrefs.setSharedFeedPublishEnabled(context, false)
        val auth = authOrNull()
        if (auth == null) {
            onComplete()
            return
        }
        auth.signOut()
        auth.signInAnonymously()
            .addOnCompleteListener { onComplete() }
    }

    fun publishIfEnabled(context: Context, record: TransactionRecord) {
        val appContext = context.applicationContext
        if (!SecurePrefs.isSharedFeedPublishEnabled(appContext)) return
        val user = authOrNull()?.currentUser ?: return
        if (user.isAnonymous) return
        val root = dbRefOrNull() ?: return

        val payload = buildPayloadMap(record, user.uid) ?: return
        val key = "tx_${record.createdAt}_${record.id}"
        root.child(NODE_SHARED_TX).child(key)
            .setValue(payload)
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to publish shared transaction #$key", e)
            }
    }

    fun publishBatch(
        @Suppress("UNUSED_PARAMETER") context: Context,
        records: List<TransactionRecord>,
        onResult: (Result<Int>) -> Unit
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

        val updates = hashMapOf<String, Any>()
        for (record in records) {
            val payload = buildPayloadMap(record, user.uid) ?: continue
            val key = "tx_${record.createdAt}_${record.id}"
            updates["$NODE_SHARED_TX/$key"] = payload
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
        if (!isOwnerAuthenticated()) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = dbRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        root.child(NODE_SHARED_TX).removeValue()
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    fun observeSharedTransactions(
        onData: (List<SharedTransactionItem>) -> Unit,
        onError: (String) -> Unit
    ): SharedObserverHandle? {
        val root = dbRefOrNull()
        if (root == null) {
            onError("Firebase Database unavailable")
            return null
        }
        val query = root.child(NODE_SHARED_TX)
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

                        list.add(
                            SharedTransactionItem(
                                key = key,
                                amount = amount,
                                senderName = senderName,
                                sourceApp = sourceApp,
                                upiRefNumber = utr,
                                matchedOrder = order,
                                status = status,
                                createdAt = createdAt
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

    private fun buildPayloadMap(record: TransactionRecord, uid: String): Map<String, Any>? {
        val amount = record.amount?.takeIf { it > 0.0 } ?: return null
        val syncStatus = when (record.status) {
            TransactionQueueDb.STATUS_CAPTURED -> TransactionQueueDb.STATUS_SENT
            else -> record.status
        }
        val map = hashMapOf<String, Any>(
            "amount" to amount,
            "senderName" to (record.senderName?.trim()?.takeIf { it.isNotEmpty() }?.take(80) ?: "Unknown"),
            "sourceApp" to record.sourceApp.trim().ifEmpty { "PayHook" }.take(40),
            "status" to syncStatus,
            "createdAt" to record.createdAt,
            "ownerUid" to uid
        )
        record.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["upiRefNumber"] = it.take(32)
        }
        record.matchedOrder?.trim()?.takeIf { it.isNotEmpty() }?.let {
            map["matchedOrder"] = it.take(40)
        }
        return map
    }
}
