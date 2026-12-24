package com.codily.payhook.data.repository

import android.util.Log
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
import com.codily.payhook.di.DefaultDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.ValueEventListener
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.retryWhen
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.time.Duration.Companion.milliseconds

@Singleton
class FirebaseSharedTransactionRepository @Inject constructor(
    private val firebaseClients: FirebaseClients,
    private val authRepository: AuthRepository,
    private val preferencesRepository: PreferencesRepository,
    @DefaultDispatcher private val computeDispatcher: CoroutineDispatcher,
) : SharedTransactionRepository {

    constructor(
        firebaseClients: FirebaseClients,
        authRepository: AuthRepository,
        preferencesRepository: PreferencesRepository,
    ) : this(firebaseClients, authRepository, preferencesRepository, Dispatchers.Default)

    companion object {
        private const val TAG = "SharedTxRepo"
    }

    override fun buildTransactionKey(record: TransactionRecord): String {
        return FirebaseSchema.buildTransactionKey(
            record = record,
            fallbackDeviceId = preferencesRepository.getDeviceId(),
        )
    }

    override fun publishIfEnabled(
        record: TransactionRecord,
        onResult: ((Result<String>) -> Unit)?,
    ) {
        publishNodeInternal(
            nodeName = FirebaseSchema.NODE_TRANSACTIONS,
            record = record,
            allowAuthBootstrap = true,
            payloadBuilder = { ownerUid, _ ->
                FirebaseSchema.buildTransactionPayloadMap(
                    record = record,
                    ownerUid = ownerUid,
                    fallbackDeviceId = preferencesRepository.getDeviceId(),
                    fallbackDeviceName = preferencesRepository.getDeviceName(),
                )
            },
            onResult = onResult,
        )
    }

    override fun pushLiveAlertIfEnabled(
        record: TransactionRecord,
        onResult: ((Result<String>) -> Unit)?,
    ) {
        publishNodeInternal(
            nodeName = FirebaseSchema.NODE_LIVE_ALERTS,
            record = record,
            allowAuthBootstrap = true,
            payloadBuilder = { ownerUid, key ->
                FirebaseSchema.buildLiveAlertPayloadMap(
                    record = record,
                    txKey = key,
                    ownerUid = ownerUid,
                    fallbackDeviceId = preferencesRepository.getDeviceId(),
                    fallbackDeviceName = preferencesRepository.getDeviceName(),
                )
            },
            onResult = onResult,
        )
    }

    private fun publishNodeInternal(
        nodeName: String,
        record: TransactionRecord,
        allowAuthBootstrap: Boolean,
        payloadBuilder: (ownerUid: String, key: String) -> Map<String, Any>?,
        onResult: ((Result<String>) -> Unit)?,
    ) {
        if (!preferencesRepository.isSharedFeedPublishEnabled()) return
        val ownerUid = authRepository.getActiveEcosystemOwnerUid()
        if (ownerUid.isNullOrBlank()) {
            onResult?.invoke(Result.failure(IllegalStateException("Store ecosystem unavailable")))
            return
        }
        val key = buildTransactionKey(record)
        val payload = payloadBuilder(ownerUid, key) ?: return

        val user = firebaseClients.authOrNull()?.currentUser
        if (user == null) {
            if (allowAuthBootstrap && preferencesRepository.isPairedRelayDevice()) {
                authRepository.ensureViewerSignedIn { ready ->
                    if (ready) {
                        publishNodeInternal(
                            nodeName = nodeName,
                            record = record,
                            allowAuthBootstrap = false,
                            payloadBuilder = payloadBuilder,
                            onResult = onResult,
                        )
                    } else {
                        onResult?.invoke(Result.failure(IllegalStateException("Relay authentication failed")))
                    }
                }
            } else {
                onResult?.invoke(Result.failure(IllegalStateException("Device authentication unavailable")))
            }
            return
        }

        val canPublish = !user.isAnonymous || preferencesRepository.isPairedRelayDevice()
        if (!canPublish) {
            onResult?.invoke(Result.failure(IllegalStateException("Device publishing not authorized")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult?.invoke(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }

        firebaseClients.ensureOnline()
        FirebaseSchema.ecosystemRef(root, ownerUid)
            .child(nodeName)
            .child(key)
            .setValue(payload)
            .addOnSuccessListener {
                onResult?.invoke(Result.success(key))
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Failed to write $nodeName/$key", e)
                onResult?.invoke(Result.failure(e))
            }
    }

    override fun publishBatch(
        records: List<TransactionRecord>,
        onResult: (Result<Int>) -> Unit,
    ) {
        val user = firebaseClients.authOrNull()?.currentUser
        val authorized = (user != null) &&
            (authRepository.isOwnerAuthenticated() || preferencesRepository.isPairedRelayDevice())
        if (!authorized) {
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

        val deviceId = preferencesRepository.getDeviceId()
        val deviceName = preferencesRepository.getDeviceName()
        val updates = hashMapOf<String, Any>()
        for (record in records) {
            val payload = FirebaseSchema.buildTransactionPayloadMap(
                record = record,
                ownerUid = ownerUid,
                fallbackDeviceId = deviceId,
                fallbackDeviceName = deviceName,
            ) ?: continue
            val key = buildTransactionKey(record)
            updates["${FirebaseSchema.NODE_ECOSYSTEMS}/$ownerUid/${FirebaseSchema.NODE_TRANSACTIONS}/$key"] = payload
        }
        if (updates.isEmpty()) {
            onResult(Result.success(0))
            return
        }

        firebaseClients.ensureOnline()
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
        if ((user == null) || user.isAnonymous) {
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
            updates["${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_TRANSACTIONS}/$key"] = null
        }
        root.updateChildren(updates)
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    override fun clearSharedFeed(onResult: (Result<Unit>) -> Unit) {
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || user.isAnonymous) {
            onResult(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onResult(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        FirebaseSchema.ecosystemRef(root, user.uid)
            .child(FirebaseSchema.NODE_TRANSACTIONS)
            .removeValue()
            .addOnSuccessListener { onResult(Result.success(Unit)) }
            .addOnFailureListener { e -> onResult(Result.failure(e)) }
    }

    override fun observeSharedTransactions(): Flow<List<SharedTransactionItem>> {
        return observeEcosystemNode(
            nodeName = FirebaseSchema.NODE_TRANSACTIONS,
            limitToLast = 100,
            mapper = FirebaseSchema::parseSharedTransactionSnapshot,
        )
    }

    override fun observeLiveAlerts(): Flow<List<SharedTransactionItem>> {
        return observeEcosystemNode(
            nodeName = FirebaseSchema.NODE_LIVE_ALERTS,
            limitToLast = 15,
            mapper = FirebaseSchema::parseLiveAlertSnapshot,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    private fun observeEcosystemNode(
        nodeName: String,
        limitToLast: Int,
        mapper: (DataSnapshot) -> SharedTransactionItem?,
    ): Flow<List<SharedTransactionItem>> {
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
                val query = FirebaseSchema.ecosystemRef(root, ownerUid)
                    .child(nodeName)
                    .orderByChild("createdAt")
                    .limitToLast(limitToLast)
                query.keepSynced(true)

                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        trySend(snapshot)
                    }

                    override fun onCancelled(error: DatabaseError) {
                        Log.w(TAG, "$nodeName listener cancelled: ${error.message}")
                        close(error.toException())
                    }
                }
                query.addValueEventListener(listener)
                awaitClose {
                    query.removeEventListener(listener)
                    query.keepSynced(false)
                }
            }.map { snapshot ->
                val list = mutableListOf<SharedTransactionItem>()
                for (child in snapshot.children) {
                    mapper(child)?.let { item ->
                        list.add(item)
                    }
                }
                list.sortByDescending { item -> item.createdAt }
                list.toList()
            }.flowOn(computeDispatcher).retryWhen { _, attempt ->
                val backoffMs = (1_000L shl attempt.toInt().coerceAtMost(4)).coerceAtMost(15_000L)
                delay(backoffMs.milliseconds)
                true
            }
        }
    }
}
