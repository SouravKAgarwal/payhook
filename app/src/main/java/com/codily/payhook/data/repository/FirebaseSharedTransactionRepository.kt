package com.codily.payhook.data.repository

import android.util.Log
import com.codily.payhook.data.remote.FirebaseClients
import com.codily.payhook.data.remote.FirebaseSchema
import com.codily.payhook.di.DefaultDispatcher
import com.codily.payhook.domain.auth.AuthRepository
import com.codily.payhook.domain.model.RemoteFeedEvent
import com.codily.payhook.domain.model.RemoteTransactionPage
import com.codily.payhook.domain.model.SharedTransactionItem
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.preferences.PreferencesRepository
import com.codily.payhook.domain.synchronization.SharedTransactionRepository
import com.google.firebase.database.ChildEventListener
import com.google.firebase.database.DataSnapshot
import com.google.firebase.database.DatabaseError
import com.google.firebase.database.DatabaseException
import com.google.firebase.database.DatabaseReference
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
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.retryWhen
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withTimeoutOrNull
import java.net.SocketTimeoutException
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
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
        private val newestFirst = compareByDescending<SharedTransactionItem> { it.createdAt }
            .thenByDescending { it.key }
        const val TRANSACTIONS_LIMIT = 100
        private const val OLDER_FETCH_TIMEOUT_MS = 15_000L

        internal fun isPermissionDeniedError(error: Throwable?): Boolean {
            if (error == null) return false
            if (error is DatabaseException &&
                error.message?.contains("permission", ignoreCase = true) == true
            ) {
                return true
            }
            val msg = error.message.orEmpty()
            return msg.contains("permission denied", ignoreCase = true) ||
                msg.contains("permission_denied", ignoreCase = true)
        }
    }

    private data class ReadyAuthContext(
        val ownerUid: String,
        val root: DatabaseReference,
    )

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
        val key = buildTransactionKey(record)
        publishTransactionInternal(
            record = record,
            firebaseKey = key,
            onResult = onResult ?: {},
        )
    }

    override fun publishTransaction(
        record: TransactionRecord,
        firebaseKey: String,
        onResult: (Result<String>) -> Unit,
    ) {
        publishTransactionInternal(
            record = record,
            firebaseKey = firebaseKey,
            onResult = onResult,
        )
    }

    private fun publishTransactionInternal(
        record: TransactionRecord,
        firebaseKey: String,
        onResult: (Result<String>) -> Unit,
    ) {
        val callback = wrapCallbackOnce(onResult)
        if (!preferencesRepository.isSharedFeedPublishEnabled()) {
            callback(Result.failure(IllegalStateException("Shared feed publishing disabled")))
            return
        }
        withAuthorizedContext(
            allowAuthBootstrap = true,
            onFailure = { callback(Result.failure(it)) },
        ) { ctx ->
            if (record.ownerUid != ctx.ownerUid) {
                callback(Result.failure(IllegalStateException("Store changed during publish")))
                return@withAuthorizedContext
            }
            if (record.capturedByUid.isNullOrBlank() || record.capturedByEmail.isNullOrBlank()) {
                callback(Result.failure(IllegalArgumentException("Legacy payment has no verified account")))
                return@withAuthorizedContext
            }
            if (record.capturedByUid != authRepository.currentUserUid() ||
                record.capturedByEmail != authRepository.currentUserEmail()
            ) {
                callback(Result.failure(IllegalStateException("Payment belongs to another account")))
                return@withAuthorizedContext
            }
            val deviceId = preferencesRepository.getDeviceId()
            val deviceName = preferencesRepository.getDeviceName()
            val txPayload = FirebaseSchema.buildTransactionPayloadMap(
                record = record,
                ownerUid = ctx.ownerUid,
                fallbackDeviceId = deviceId,
                fallbackDeviceName = deviceName,
            )
            if (txPayload == null) {
                callback(Result.failure(IllegalArgumentException("Transaction not eligible for remote publish")))
                return@withAuthorizedContext
            }

            firebaseClients.ensureOnline()
            FirebaseSchema.ecosystemRef(ctx.root, ctx.ownerUid)
                .child(FirebaseSchema.NODE_TRANSACTIONS)
                .child(firebaseKey)
                .setValue(txPayload)
                .addOnSuccessListener { callback(Result.success(firebaseKey)) }
                .addOnFailureListener { e ->
                    Log.w(TAG, "Failed to write transactions/$firebaseKey", e)
                    callback(Result.failure(e))
                }
        }
    }

    private fun withAuthorizedContext(
        allowAuthBootstrap: Boolean,
        onFailure: (Throwable) -> Unit,
        onReady: (ReadyAuthContext) -> Unit,
    ) {
        val ownerUid = authRepository.getActiveEcosystemOwnerUid()
        if (ownerUid.isNullOrBlank()) {
            onFailure(IllegalStateException("Store ecosystem unavailable"))
            return
        }
        val user = firebaseClients.authOrNull()?.currentUser
        if (user == null) {
            if (allowAuthBootstrap && preferencesRepository.isPairedRelayDevice()) {
                authRepository.ensureViewerSignedIn { ready ->
                    if (ready) {
                        withAuthorizedContext(
                            allowAuthBootstrap = false,
                            onFailure = onFailure,
                            onReady = onReady,
                        )
                    } else {
                        onFailure(IllegalStateException("Relay authentication failed"))
                    }
                }
            } else {
                onFailure(IllegalStateException("Device authentication unavailable"))
            }
            return
        }

        val canPublish = authRepository.currentUserUid() == user.uid &&
            (authRepository.isOwnerAuthenticated() || preferencesRepository.isPairedRelayDevice())
        if (!canPublish) {
            onFailure(IllegalStateException("Device publishing not authorized"))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            onFailure(IllegalStateException("Firebase Database unavailable"))
            return
        }
        onReady(ReadyAuthContext(ownerUid = ownerUid, root = root))
    }

    override fun deleteTransactions(
        keys: Collection<String>,
        onResult: (Result<Unit>) -> Unit,
    ) {
        val callback = wrapCallbackOnce(onResult)
        val cleanKeys = keys.asSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .toList()
        if (cleanKeys.isEmpty()) {
            callback(Result.success(Unit))
            return
        }
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || !authRepository.isOwnerAuthenticated()) {
            callback(Result.failure(IllegalStateException("Admin sign-in required")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            callback(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        val updates = hashMapOf<String, Any?>()
        for (key in cleanKeys) {
            updates["${FirebaseSchema.NODE_ECOSYSTEMS}/${user.uid}/${FirebaseSchema.NODE_TRANSACTIONS}/$key"] = null
        }
        root.updateChildren(updates)
            .addOnSuccessListener { callback(Result.success(Unit)) }
            .addOnFailureListener { e -> callback(Result.failure(e)) }
    }

    override fun clearSharedFeed(onResult: (Result<Unit>) -> Unit) {
        val callback = wrapCallbackOnce(onResult)
        val user = firebaseClients.authOrNull()?.currentUser
        if ((user == null) || !authRepository.isOwnerAuthenticated()) {
            callback(Result.failure(IllegalStateException("Owner sign-in required")))
            return
        }
        val root = firebaseClients.databaseRefOrNull()
        if (root == null) {
            callback(Result.failure(IllegalStateException("Firebase Database unavailable")))
            return
        }
        FirebaseSchema.ecosystemRef(root, user.uid)
            .child(FirebaseSchema.NODE_TRANSACTIONS)
            .removeValue()
            .addOnSuccessListener { callback(Result.success(Unit)) }
            .addOnFailureListener { e -> callback(Result.failure(e)) }
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    override fun observeSharedTransactionEvents(): Flow<RemoteFeedEvent> {
        return combine(
            authRepository.activeOwnerUid,
            authRepository.currentUserUidFlow,
        ) { ownerUid, authUid ->
            ownerUid to authUid
        }.distinctUntilChanged().flatMapLatest { (ownerUid, authUid) ->
            if (ownerUid.isNullOrBlank() || authUid.isNullOrBlank()) {
                return@flatMapLatest flowOf(ownerUid to RemoteFeedEvent.SnapshotLoaded(emptyList()))
            }
            val root = firebaseClients.databaseRefOrNull()
                ?: return@flatMapLatest flowOf(ownerUid to RemoteFeedEvent.SnapshotLoaded(emptyList()))

            firebaseClients.ensureServerTimeOffsetObserved()

            callbackFlow<Pair<String, RemoteFeedEvent>> {
                fun deliver(event: RemoteFeedEvent) {
                    if (trySend(ownerUid to event).isFailure) {
                        // Reattach with a fresh baseline instead of dropping an update on overflow.
                        close(IllegalStateException("Shared feed needs resynchronization"))
                    }
                }

                val query = FirebaseSchema.ecosystemRef(root, ownerUid)
                    .child(FirebaseSchema.NODE_TRANSACTIONS)
                    .orderByChild("createdAt")
                    .limitToLast(TRANSACTIONS_LIMIT)
                query.keepSynced(true)

                var baselineDone = false
                val initialBuffer = LinkedHashMap<String, SharedTransactionItem>()

                val childListener = object : ChildEventListener {
                    override fun onChildAdded(snapshot: DataSnapshot, previousChildName: String?) {
                        val item = FirebaseSchema.parseSharedTransactionSnapshot(snapshot) ?: return
                        if (!baselineDone) {
                            initialBuffer[item.key] = item
                        } else {
                            deliver(RemoteFeedEvent.Added(item))
                        }
                    }

                    override fun onChildChanged(snapshot: DataSnapshot, previousChildName: String?) {
                        val item = FirebaseSchema.parseSharedTransactionSnapshot(snapshot) ?: return
                        if (!baselineDone) {
                            initialBuffer[item.key] = item
                        } else {
                            deliver(RemoteFeedEvent.Changed(item))
                        }
                    }

                    override fun onChildRemoved(snapshot: DataSnapshot) {
                        val key = snapshot.key ?: return
                        if (!baselineDone) {
                            initialBuffer.remove(key)
                        } else {
                            // A limited query also removes rows when they leave its window.
                            deliver(RemoteFeedEvent.Removed(key))
                            snapshot.ref.get().addOnSuccessListener { current ->
                                if (!current.exists()) deliver(RemoteFeedEvent.Removed(key, deleted = true))
                            }.addOnFailureListener { close(it) }
                        }
                    }

                    override fun onChildMoved(snapshot: DataSnapshot, previousChildName: String?) = Unit

                    override fun onCancelled(error: DatabaseError) {
                        Log.w(TAG, "transactions child listener cancelled: ${error.message}")
                        close(error.toException())
                    }
                }

                val baselineListener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        if (!baselineDone) {
                            for (child in snapshot.children) {
                                FirebaseSchema.parseSharedTransactionSnapshot(child)?.let {
                                    initialBuffer[it.key] = it
                                }
                            }
                            baselineDone = true
                            deliver(
                                RemoteFeedEvent.SnapshotLoaded(
                                    initialBuffer.values.sortedWith(newestFirst),
                                ),
                            )
                            initialBuffer.clear()
                        }
                    }

                    override fun onCancelled(error: DatabaseError) {
                        Log.w(TAG, "transactions baseline listener cancelled: ${error.message}")
                        close(error.toException())
                    }
                }

                query.addChildEventListener(childListener)
                query.addListenerForSingleValueEvent(baselineListener)
                awaitClose {
                    query.removeEventListener(childListener)
                    query.removeEventListener(baselineListener)
                    query.keepSynced(false)
                }
            }.flowOn(computeDispatcher).retryWhen { _, attempt ->
                val backoffMs = (1_000L shl attempt.toInt().coerceAtMost(4)).coerceAtMost(15_000L)
                delay(backoffMs.milliseconds)
                true
            }
        }.mapNotNull { (uid, event) ->
            event.takeIf { uid == authRepository.getActiveEcosystemOwnerUid() }
        }
    }

    override fun observeSharedTransactions(): Flow<List<SharedTransactionItem>> {
        return projectListFromEvents(observeSharedTransactionEvents())
    }

    override suspend fun fetchOlderTransactions(
        beforeCreatedAt: Long,
        beforeKey: String,
        limit: Int,
    ): Result<RemoteTransactionPage> {
        val ownerUid = authRepository.getActiveEcosystemOwnerUid()
        val authUid = authRepository.currentUserUid()
        if (ownerUid.isNullOrBlank() || authUid.isNullOrBlank()) {
            return Result.success(RemoteTransactionPage(items = emptyList(), hasMore = false))
        }
        val root = firebaseClients.databaseRefOrNull()
            ?: return Result.failure(IllegalStateException("Firebase Database unavailable"))

        val safeLimit = limit.coerceIn(1, 200)
        firebaseClients.ensureOnline()

        val query = FirebaseSchema.ecosystemRef(root, ownerUid)
            .child(FirebaseSchema.NODE_TRANSACTIONS)
            .orderByChild("createdAt")
            .endBefore(beforeCreatedAt.toDouble(), beforeKey)
            .limitToLast(safeLimit + 1)

        val result = withTimeoutOrNull(OLDER_FETCH_TIMEOUT_MS.milliseconds) {
            suspendCancellableCoroutine<Result<RemoteTransactionPage>> { cont ->
                val listener = object : ValueEventListener {
                    override fun onDataChange(snapshot: DataSnapshot) {
                        val parsed = snapshot.children
                            .mapNotNull { FirebaseSchema.parseSharedTransactionSnapshot(it) }
                            .filter { item ->
                                (item.createdAt < beforeCreatedAt) ||
                                    ((item.createdAt == beforeCreatedAt) && (item.key < beforeKey))
                            }
                            .sortedWith(newestFirst)
                        val hasMore = parsed.size > safeLimit
                        val items = if (hasMore) parsed.take(safeLimit) else parsed
                        if (cont.isActive) {
                            cont.resume(Result.success(RemoteTransactionPage(items = items, hasMore = hasMore)))
                        }
                    }

                    override fun onCancelled(error: DatabaseError) {
                        if (cont.isActive) {
                            cont.resume(Result.failure(error.toException()))
                        }
                    }
                }
                query.addListenerForSingleValueEvent(listener)
                cont.invokeOnCancellation {
                    query.removeEventListener(listener)
                }
            }
        }
        return result ?: Result.failure(SocketTimeoutException("Timed out loading older transactions"))
    }

    internal fun projectListFromEvents(events: Flow<RemoteFeedEvent>): Flow<List<SharedTransactionItem>> {
        return flow {
            val state = LinkedHashMap<String, SharedTransactionItem>()
            emit(emptyList())
            events.collect { event ->
                when (event) {
                    is RemoteFeedEvent.SnapshotLoaded -> {
                        state.clear()
                        for (item in event.items) {
                            state[item.key] = item
                        }
                    }
                    is RemoteFeedEvent.Added -> {
                        state[event.item.key] = event.item
                    }
                    is RemoteFeedEvent.Changed -> {
                        state[event.item.key] = event.item
                    }
                    is RemoteFeedEvent.Removed -> {
                        state.remove(event.key)
                    }
                }
                emit(state.values.sortedWith(newestFirst))
            }
        }.flowOn(computeDispatcher)
    }

    private fun <T> wrapCallbackOnce(delegate: ((Result<T>) -> Unit)?): (Result<T>) -> Unit {
        val invoked = AtomicBoolean(false)
        return { result ->
            if (invoked.compareAndSet(false, true)) {
                delegate?.invoke(result)
            }
        }
    }
}
