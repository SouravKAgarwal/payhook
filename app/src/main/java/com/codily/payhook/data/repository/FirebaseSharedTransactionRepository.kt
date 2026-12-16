package com.codily.payhook.data.repository

import android.content.Context
import android.util.Log
import com.codily.payhook.SecurePrefs
import com.codily.payhook.SharedTransactionItem
import com.codily.payhook.SharedTransactionsSync
import com.codily.payhook.TransactionRecord
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class FirebaseSharedTransactionRepository @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val firebaseClients: FirebaseClients,
    private val authRepository: AuthRepository,
) : SharedTransactionRepository {

    companion object {
        private const val TAG = "SharedTxRepo"
    }

    override fun buildTransactionKey(record: TransactionRecord): String {
        return SharedTransactionsSync.buildTransactionKey(context, record)
    }

    override fun publishIfEnabled(record: TransactionRecord) {
        if (!SecurePrefs.isSharedFeedPublishEnabled(context)) return
        val user = firebaseClients.authOrNull()?.currentUser ?: return
        val canPublish = !user.isAnonymous || SecurePrefs.isPairedRelayDevice(context)
        if (!canPublish) return
        val ownerUid = authRepository.getActiveEcosystemOwnerUid() ?: return
        val root = firebaseClients.databaseRefOrNull() ?: return

        val payload = SharedTransactionsSync.buildPayloadMap(context, record, ownerUid) ?: return
        val key = buildTransactionKey(record)
        SharedTransactionsSync.ecosystemRef(root, ownerUid)
            .child(SharedTransactionsSync.NODE_TRANSACTIONS)
            .child(key)
            .setValue(payload)
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to publish shared transaction #$key", e)
            }
    }

    override fun publishBatch(
        records: List<TransactionRecord>,
        onResult: (Result<Int>) -> Unit,
    ) {
        val user = firebaseClients.authOrNull()?.currentUser
        if (user == null || (!authRepository.isOwnerAuthenticated() && !SecurePrefs.isPairedRelayDevice(context))) {
            onResult(Result.failure(IllegalStateException("Device publishing not authorized")))
            return
        }
        val ownerUid = authRepository.getActiveEcosystemOwnerUid()
        if (ownerUid.isNullOrBlank()) {
            onResult(Result.failure(IllegalStateException("Store ecosystem unavailable")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }

        val updates = hashMapOf<String, Any>()
        for (record in records) {
            val payload = SharedTransactionsSync.buildPayloadMap(context, record, ownerUid) ?: continue
            val key = buildTransactionKey(record)
            updates["${SharedTransactionsSync.NODE_ECOSYSTEMS}/$ownerUid/${SharedTransactionsSync.NODE_TRANSACTIONS}/$key"] = payload
        }
        if (updates.isEmpty()) {
            onResult(Result.success(0))
            return
        }

        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(updates.size)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    override fun deleteTransactions(
        keys: Collection<String>,
        onResult: (Result<Unit>) -> Unit,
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
        val user = firebaseClients.authOrNull()?.currentUser
        if (user == null || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Admin sign-in required")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val updates = hashMapOf<String, Any?>()
        for (key in cleanKeys) {
            updates["${SharedTransactionsSync.NODE_ECOSYSTEMS}/${user.uid}/${SharedTransactionsSync.NODE_TRANSACTIONS}/$key"] = null
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    override fun clearSharedFeed(onResult: (Result<Unit>) -> Unit) {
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
        SharedTransactionsSync.ecosystemRef(root, user.uid)
            .child(SharedTransactionsSync.NODE_TRANSACTIONS)
            .removeValue()
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSharedTransactions(): Flow<List<SharedTransactionItem>> {
        return authRepository.activeOwnerUid.flatMapLatest { ownerUid ->
            if (ownerUid.isNullOrBlank()) {
                return@flatMapLatest flowOf(emptyList())
            }
            val root = firebaseClients.databaseRefOrNull()
                ?: return@flatMapLatest flowOf(emptyList())

            callbackFlow {
                val query = SharedTransactionsSync.ecosystemRef(root, ownerUid)
                    .child(SharedTransactionsSync.NODE_TRANSACTIONS)
                    .orderByChild("createdAt")
                    .limitToLast(100)

                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val list = mutableListOf<SharedTransactionItem>()
                        for (child in snapshot.children) {
                            SharedTransactionsSync.parseSharedTransactionSnapshot(child)?.let {
                                list.add(it)
                            }
                        }
                        list.sortByDescending { it.createdAt }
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
