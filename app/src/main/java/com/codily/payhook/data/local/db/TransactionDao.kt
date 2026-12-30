package com.codily.payhook.data.local.db

import android.content.ContentValues
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import androidx.core.database.sqlite.transaction
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.domain.capture.SmsMatcherRules
import com.codily.payhook.domain.capture.TransactionParser
import com.codily.payhook.domain.model.ClaimedOutboxWork
import com.codily.payhook.domain.model.OutboxEntry
import com.codily.payhook.domain.model.OutboxErrorCategory
import com.codily.payhook.domain.model.OutboxSyncStatus
import com.codily.payhook.domain.model.TransactionData
import com.codily.payhook.domain.model.TransactionRecord
import com.codily.payhook.domain.model.TransactionRetentionPolicy
import com.codily.payhook.domain.model.TransactionStats
import com.codily.payhook.domain.model.TransactionStatus
import java.util.UUID

/** Each store has its own transaction and outbox tables. Unattributed legacy rows stay local. */
class TransactionDao(
    private val standalone: PayHookDatabaseHelper,
    private val activeOwner: () -> String? = { null },
    private val openStore: (String) -> PayHookDatabaseHelper = { standalone },
) {
    private val stores = mutableMapOf<String, PayHookDatabaseHelper>()
    private fun databaseFor(uid: String?): PayHookDatabaseHelper =
        if (uid.isNullOrBlank()) standalone else synchronized(stores) {
            stores.getOrPut(uid) { openStore(uid) }
        }

    private val helper get() = databaseFor(activeOwner())

    // Pin claims and acknowledgements to one database even if authentication changes mid-write.
    internal fun forOwner(uid: String): TransactionDao = TransactionDao(databaseFor(uid))

    companion object {
        const val DEFAULT_SMS_LOOKBACK_MS = 120_000L
        const val DEFAULT_LATE_MERGE_WINDOW_MS = 180_000L
        const val DEFAULT_OUTBOX_LEASE_MS = 30_000L
        private val UNSAFE_KEY_CHARS_REGEX = Regex("""[.#$\[\]/]""")

        private const val ACCOUNT_OUTBOX =
            "EXISTS (SELECT 1 FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS} t WHERE t.id = transaction_id AND t.captured_by_uid = ?)"

        private val TX_COLUMNS = arrayOf(
            "id",
            "amount_minor",
            "currency",
            "sender_name",
            "source_app",
            "upi_reference",
            "utr",
            "notification_title",
            "notification_text",
            "transaction_timestamp",
            "capture_status",
            "sync_status",
            "device_name",
            "device_id",
            "firebase_key",
            "created_at",
            "updated_at",
            "source_event_key",
            "notification_key",
            "notification_when",
            "payload_version",
            "captured_by_uid",
            "captured_by_email",
        )

        private val OUTBOX_COLUMNS = arrayOf(
            "event_id",
            "transaction_id",
            "firebase_key",
            "sync_status",
            "payload_version",
            "synced_version",
            "retry_count",
            "next_attempt_at",
            "lease_owner",
            "lease_expires_at",
            "last_error_category",
            "created_at",
            "updated_at",
        )
    }

    sealed interface EnqueueResult {
        data class Inserted(val id: String) : EnqueueResult
        data class Enriched(val id: String) : EnqueueResult
        data class Deduplicated(val id: String) : EnqueueResult
        data class UnmatchedInserted(val id: String) : EnqueueResult
    }

    data class CapturePersistResult(
        val outcome: EnqueueResult,
        val record: TransactionRecord,
        val outboxEvent: OutboxEntry?,
    )

    data class AsyncEnrichmentResult(
        val record: TransactionRecord,
        val outboxEvent: OutboxEntry?,
    )

    fun existsByUtr(utr: String?): Boolean {
        val normalized = utr?.trim()?.takeIf { it.isNotEmpty() } ?: return false
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            arrayOf("id"),
            "utr = ? COLLATE NOCASE OR upi_reference = ? COLLATE NOCASE",
            arrayOf(normalized, normalized),
            null,
            null,
            "transaction_timestamp DESC",
            "1",
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    /**
     * Inserts, deduplicates, or enriches a payment notification / bank SMS record atomically.
     * Never discards distinct payments solely because amount, payer, text, or rounded timestamp match.
     */
    fun enqueueOrMerge(
        transaction: TransactionData,
        nowMillis: Long = transaction.transactionTimestampMillis ?: System.currentTimeMillis(),
        initialSyncStatus: String = TransactionStatus.SYNC_LOCAL_ONLY,
    ): EnqueueResult {
        return captureAndEnqueueOutbox(
            transaction = transaction,
            nowMillis = nowMillis,
            initialSyncStatus = initialSyncStatus,
            enqueueOutbox = initialSyncStatus == TransactionStatus.SYNC_PENDING,
        ).outcome
    }

    /**
     * Atomically captures/reconciles [transaction], optionally creates/updates its durable outbox row,
     * and returns the persisted [TransactionRecord] and [OutboxEntry] without a second read query.
     */
    fun captureAndEnqueueOutbox(
        transaction: TransactionData,
        nowMillis: Long = transaction.transactionTimestampMillis ?: System.currentTimeMillis(),
        initialSyncStatus: String = TransactionStatus.SYNC_LOCAL_ONLY,
        enqueueOutbox: Boolean = initialSyncStatus == TransactionStatus.SYNC_PENDING,
    ): CapturePersistResult {
        val cleanedSender = SmsMatcherRules.cleanNonGenericSenderName(transaction.senderName)
        val incomingUtr = transaction.upiRefNumber?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val incomingRef = transaction.upiReference?.trim()?.uppercase()?.takeIf { it.isNotEmpty() }
        val incomingAmountMinor = transaction.resolvedAmountMinor()
        val txTimestamp = transaction.transactionTimestampMillis ?: nowMillis
        val sourceEventKey = transaction.sourceEventKey?.trim()?.takeIf { it.isNotEmpty() }
        val notifKey = transaction.notificationKey?.trim()?.takeIf { it.isNotEmpty() }
        val notifWhen = transaction.notificationWhenMillis?.takeIf { it > 0L }

        return helper.writableDatabase.transaction {
            // 1. Exact OS/source observation key deduplication.
            if (sourceEventKey != null) {
                findBySourceEventKeyLocked(this, sourceEventKey)?.let { existing ->
                    return@transaction CapturePersistResult(
                        outcome = EnqueueResult.Deduplicated(existing.id),
                        record = existing,
                        outboxEvent = null,
                    )
                }
            }

            // 2. Same Android notification slot & event timestamp (in-place notification update).
            if ((notifKey != null) && (notifWhen != null) && (incomingAmountMinor > 0L)) {
                findByNotificationSlotLocked(this, notifKey, notifWhen, incomingAmountMinor)?.let { existing ->
                    val updated = enrichExistingInPlaceLocked(
                        db = this,
                        existing = existing,
                        incoming = transaction,
                        incomingSender = cleanedSender,
                        incomingUtr = incomingUtr,
                        incomingRef = incomingRef,
                        sourceEventKey = sourceEventKey,
                        notifKey = notifKey,
                        notifWhen = notifWhen,
                        promoteUnmatched = false,
                        nowMillis = nowMillis,
                    )
                    if (updated != null) {
                        val outbox = if (enqueueOutbox || (updated.syncStatus == TransactionStatus.SYNC_PENDING)) {
                            upsertOutboxForRecordLocked(
                                db = this,
                                record = updated,
                                nowMillis = nowMillis,
                            )
                        } else {
                            null
                        }
                        return@transaction CapturePersistResult(
                            outcome = EnqueueResult.Enriched(updated.id),
                            record = updated,
                            outboxEvent = outbox,
                        )
                    }
                    return@transaction CapturePersistResult(
                        outcome = EnqueueResult.Deduplicated(existing.id),
                        record = existing,
                        outboxEvent = null,
                    )
                }
            }

            // 3. Exact UTR / UPI reference match (amount-compatibility guarded).
            val exactMatch = if ((incomingUtr != null) || (incomingRef != null)) {
                findByUtrOrRefLocked(this, incomingUtr, incomingRef, incomingAmountMinor)
            } else {
                null
            }
            if (exactMatch != null) {
                val updated = enrichExistingInPlaceLocked(
                    db = this,
                    existing = exactMatch,
                    incoming = transaction,
                    incomingSender = cleanedSender,
                    incomingUtr = incomingUtr,
                    incomingRef = incomingRef,
                    sourceEventKey = sourceEventKey,
                    notifKey = notifKey,
                    notifWhen = notifWhen,
                    promoteUnmatched = false,
                    nowMillis = nowMillis,
                )
                if (updated != null) {
                    val outbox = if (enqueueOutbox || (updated.syncStatus == TransactionStatus.SYNC_PENDING)) {
                        upsertOutboxForRecordLocked(
                            db = this,
                            record = updated,
                            nowMillis = nowMillis,
                        )
                    } else {
                        null
                    }
                    return@transaction CapturePersistResult(
                        outcome = EnqueueResult.Enriched(updated.id),
                        record = updated,
                        outboxEvent = outbox,
                    )
                }
                return@transaction CapturePersistResult(
                    outcome = EnqueueResult.Deduplicated(exactMatch.id),
                    record = exactMatch,
                    outboxEvent = null,
                )
            }

            // 4. Late UTR-bearing observation (e.g. bank SMS arriving after UTR-less notification).
            if ((incomingUtr != null) && (incomingAmountMinor > 0L)) {
                val minTs = txTimestamp - DEFAULT_LATE_MERGE_WINDOW_MS
                val maxTs = txTimestamp + DEFAULT_LATE_MERGE_WINDOW_MS
                val capturedCandidates = findMissingUtrCandidatesLocked(
                    db = this,
                    amountMinor = incomingAmountMinor,
                    senderName = cleanedSender,
                    minTs = minTs,
                    maxTs = maxTs,
                    captureStatusFilter = TransactionStatus.CAPTURE_CAPTURED,
                )
                val resolvedTarget: TransactionRecord?
                val shouldInsertAsUnmatched: Boolean
                when (capturedCandidates.size) {
                    1 -> {
                        resolvedTarget = capturedCandidates[0]
                        shouldInsertAsUnmatched = false
                    }
                    0 -> {
                        // Promote an UNMATCHED row ONLY when incoming sender is non-generic and matches explicitly.
                        val unmatchedMatches = if (!SmsMatcherRules.isGenericSender(cleanedSender)) {
                            findMissingUtrCandidatesLocked(
                                db = this,
                                amountMinor = incomingAmountMinor,
                                senderName = cleanedSender,
                                minTs = minTs,
                                maxTs = maxTs,
                                captureStatusFilter = TransactionStatus.CAPTURE_UNMATCHED,
                            ).filter { !SmsMatcherRules.isGenericSender(it.senderName) }
                        } else {
                            emptyList()
                        }
                        resolvedTarget = if (unmatchedMatches.size == 1) unmatchedMatches[0] else null
                        shouldInsertAsUnmatched = false
                    }
                    else -> {
                        val strictMatches = if (!SmsMatcherRules.isGenericSender(cleanedSender)) {
                            capturedCandidates.filter { !SmsMatcherRules.isGenericSender(it.senderName) }
                        } else {
                            emptyList()
                        }
                        if (strictMatches.size == 1) {
                            resolvedTarget = strictMatches[0]
                            shouldInsertAsUnmatched = false
                        } else {
                            resolvedTarget = null
                            shouldInsertAsUnmatched = true
                        }
                    }
                }

                if (resolvedTarget != null) {
                    val wasUnmatched = resolvedTarget.captureStatus == TransactionStatus.CAPTURE_UNMATCHED
                    val updated = enrichExistingInPlaceLocked(
                        db = this,
                        existing = resolvedTarget,
                        incoming = transaction,
                        incomingSender = cleanedSender,
                        incomingUtr = incomingUtr,
                        incomingRef = incomingRef,
                        sourceEventKey = sourceEventKey,
                        notifKey = notifKey,
                        notifWhen = notifWhen,
                        promoteUnmatched = wasUnmatched,
                        nowMillis = nowMillis,
                    ) ?: resolvedTarget
                    val outbox = if (enqueueOutbox || (updated.syncStatus == TransactionStatus.SYNC_PENDING)) {
                        upsertOutboxForRecordLocked(
                            db = this,
                            record = updated,
                            nowMillis = nowMillis,
                        )
                    } else {
                        null
                    }
                    return@transaction CapturePersistResult(
                        outcome = EnqueueResult.Enriched(updated.id),
                        record = updated,
                        outboxEvent = outbox,
                    )
                }

                val status = if (shouldInsertAsUnmatched) {
                    TransactionStatus.CAPTURE_UNMATCHED
                } else {
                    TransactionStatus.CAPTURE_CAPTURED
                }
                val inserted = insertNewRecordLocked(
                    db = this,
                    transaction = transaction,
                    amountMinor = incomingAmountMinor,
                    senderName = cleanedSender,
                    utr = incomingUtr,
                    upiReference = incomingRef,
                    txTimestamp = txTimestamp,
                    captureStatus = status,
                    syncStatus = initialSyncStatus,
                    sourceEventKey = sourceEventKey,
                    notifKey = notifKey,
                    notifWhen = notifWhen,
                    nowMillis = nowMillis,
                )
                val outbox = if (enqueueOutbox && !shouldInsertAsUnmatched && (inserted.amountMinor > 0L)) {
                    upsertOutboxForRecordLocked(
                        db = this,
                        record = inserted,
                        nowMillis = nowMillis,
                    )
                } else {
                    null
                }
                return@transaction CapturePersistResult(
                    outcome = if (shouldInsertAsUnmatched) {
                        EnqueueResult.UnmatchedInserted(inserted.id)
                    } else {
                        EnqueueResult.Inserted(inserted.id)
                    },
                    record = inserted,
                    outboxEvent = outbox,
                )
            }

            // 5. UTR-less notification arriving after standalone SMS record.
            if ((transaction.sourceApp != TransactionParser.SOURCE_SMS) && (incomingAmountMinor > 0L)) {
                val smsCandidates = findStandaloneSmsCandidatesLocked(
                    db = this,
                    amountMinor = incomingAmountMinor,
                    senderName = cleanedSender,
                    minTs = txTimestamp - DEFAULT_SMS_LOOKBACK_MS,
                    maxTs = txTimestamp + DEFAULT_SMS_LOOKBACK_MS,
                )
                when (smsCandidates.size) {
                    1 -> {
                        val smsRow = smsCandidates[0]
                        val updated = enrichExistingInPlaceLocked(
                            db = this,
                            existing = smsRow,
                            incoming = transaction,
                            incomingSender = cleanedSender,
                            incomingUtr = null,
                            incomingRef = incomingRef,
                            sourceEventKey = sourceEventKey,
                            notifKey = notifKey,
                            notifWhen = notifWhen,
                            promoteUnmatched = false,
                            nowMillis = nowMillis,
                        ) ?: smsRow
                        val outbox = if (enqueueOutbox || (updated.syncStatus == TransactionStatus.SYNC_PENDING)) {
                            upsertOutboxForRecordLocked(
                                db = this,
                                record = updated,
                                nowMillis = nowMillis,
                            )
                        } else {
                            null
                        }
                        return@transaction CapturePersistResult(
                            outcome = EnqueueResult.Enriched(updated.id),
                            record = updated,
                            outboxEvent = outbox,
                        )
                    }
                    0 -> {
                        val inserted = insertNewRecordLocked(
                            db = this,
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = null,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = TransactionStatus.CAPTURE_CAPTURED,
                            syncStatus = initialSyncStatus,
                            sourceEventKey = sourceEventKey,
                            notifKey = notifKey,
                            notifWhen = notifWhen,
                            nowMillis = nowMillis,
                        )
                        val outbox = if (enqueueOutbox && (inserted.amountMinor > 0L)) {
                            upsertOutboxForRecordLocked(
                                db = this,
                                record = inserted,
                                nowMillis = nowMillis,
                            )
                        } else {
                            null
                        }
                        return@transaction CapturePersistResult(
                            outcome = EnqueueResult.Inserted(inserted.id),
                            record = inserted,
                            outboxEvent = outbox,
                        )
                    }
                    else -> {
                        val inserted = insertNewRecordLocked(
                            db = this,
                            transaction = transaction,
                            amountMinor = incomingAmountMinor,
                            senderName = cleanedSender,
                            utr = null,
                            upiReference = incomingRef,
                            txTimestamp = txTimestamp,
                            captureStatus = TransactionStatus.CAPTURE_UNMATCHED,
                            syncStatus = initialSyncStatus,
                            sourceEventKey = sourceEventKey,
                            notifKey = notifKey,
                            notifWhen = notifWhen,
                            nowMillis = nowMillis,
                        )
                        return@transaction CapturePersistResult(
                            outcome = EnqueueResult.UnmatchedInserted(inserted.id),
                            record = inserted,
                            outboxEvent = null,
                        )
                    }
                }
            }

            // 6. Fallback direct insert (distinct payment).
            val inserted = insertNewRecordLocked(
                db = this,
                transaction = transaction,
                amountMinor = incomingAmountMinor,
                senderName = cleanedSender,
                utr = incomingUtr,
                upiReference = incomingRef,
                txTimestamp = txTimestamp,
                captureStatus = TransactionStatus.CAPTURE_CAPTURED,
                syncStatus = initialSyncStatus,
                sourceEventKey = sourceEventKey,
                notifKey = notifKey,
                notifWhen = notifWhen,
                nowMillis = nowMillis,
            )
            val outbox = if (enqueueOutbox && (inserted.amountMinor > 0L)) {
                upsertOutboxForRecordLocked(
                    db = this,
                    record = inserted,
                    nowMillis = nowMillis,
                )
            } else {
                null
            }
            CapturePersistResult(
                outcome = EnqueueResult.Inserted(inserted.id),
                record = inserted,
                outboxEvent = outbox,
            )
        }
    }

    /**
     * Applies asynchronous SMS UTR/sender enrichment onto an existing transaction by stable ID.
     * Never creates a duplicate transaction and never overwrites a UTR already owned by another record.
     */
    fun applyAsyncEnrichment(
        recordId: String,
        utr: String,
        smsSenderName: String?,
        enqueueOutbox: Boolean,
        nowMillis: Long = System.currentTimeMillis(),
    ): AsyncEnrichmentResult? {
        val cleanUtr = utr.trim().uppercase().takeIf { it.isNotEmpty() } ?: return null
        val cleanedSmsSender = SmsMatcherRules.cleanNonGenericSenderName(smsSenderName)

        return helper.writableDatabase.transaction {
            val existing = getTransactionByIdLocked(this, recordId) ?: return@transaction null
            if ((existing.captureStatus == TransactionStatus.CAPTURE_IGNORED) ||
                !existing.utr.isNullOrBlank()
            ) {
                return@transaction null
            }

            val utrOwner = findByUtrOrRefLocked(this, cleanUtr, null, existing.amountMinor)
            if ((utrOwner != null) && (utrOwner.id != recordId)) {
                return@transaction null
            }

            val mergedSender = SmsMatcherRules.chooseCleanerSenderName(
                primarySender = existing.senderName,
                secondarySender = cleanedSmsSender,
            )
            val nextVersion = existing.payloadVersion + 1
            val nextSyncStatus = if (enqueueOutbox && (existing.syncStatus == TransactionStatus.SYNC_SYNCED)) {
                TransactionStatus.SYNC_PENDING
            } else {
                existing.syncStatus
            }
            val nextCaptureStatus = if (existing.captureStatus == TransactionStatus.CAPTURE_UNMATCHED) {
                existing.captureStatus
            } else {
                TransactionStatus.CAPTURE_ENRICHED
            }

            val values = ContentValues().apply {
                put("utr", cleanUtr)
                if (mergedSender != null) put("sender_name", mergedSender) else putNull("sender_name")
                put("capture_status", nextCaptureStatus)
                put("sync_status", nextSyncStatus)
                put("payload_version", nextVersion)
                put("updated_at", nowMillis)
            }
            update(PayHookDatabaseHelper.TABLE_TRANSACTIONS, values, "id = ?", arrayOf(recordId))

            val updated = existing.copy(
                utr = cleanUtr,
                senderName = mergedSender,
                captureStatus = nextCaptureStatus,
                syncStatus = nextSyncStatus,
                payloadVersion = nextVersion,
                updatedAt = nowMillis,
            )

            val outbox = if (enqueueOutbox &&
                (updated.amountMinor > 0L) &&
                (updated.captureStatus != TransactionStatus.CAPTURE_UNMATCHED) &&
                (updated.captureStatus != TransactionStatus.CAPTURE_IGNORED)
            ) {
                upsertOutboxForRecordLocked(
                    db = this,
                    record = updated,
                    nowMillis = nowMillis,
                )
            } else {
                null
            }
            AsyncEnrichmentResult(record = updated, outboxEvent = outbox)
        }
    }

    /**
     * Recovers abandoned `IN_FLIGHT` leases from expired claims or dead OS processes.
     */
    fun recoverAbandonedOutboxLeases(
        currentProcessPrefix: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int {
        return helper.writableDatabase.transaction {
            recoverAbandonedLeasesLocked(this, currentProcessPrefix, nowMillis)
        }
    }

    /**
     * Atomically claims up to [maxCount] ready outbox records under [leaseOwner].
     */
    fun claimOutboxBatch(
        accountUid: String,
        maxCount: Int,
        leaseOwner: String,
        currentProcessPrefix: String,
        leaseDurationMs: Long = DEFAULT_OUTBOX_LEASE_MS,
        nowMillis: Long = System.currentTimeMillis(),
    ): List<ClaimedOutboxWork> {
        val safeMax = maxCount.coerceIn(1, 32)
        val leaseExpiresAt = nowMillis + leaseDurationMs

        return helper.writableDatabase.transaction {
            recoverAbandonedLeasesLocked(this, currentProcessPrefix, nowMillis)

            val candidates = mutableListOf<OutboxEntry>()
            query(
                PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
                OUTBOX_COLUMNS,
                "$ACCOUNT_OUTBOX AND (sync_status = ? OR (sync_status = ? AND next_attempt_at <= ?))",
                arrayOf(
                    accountUid,
                    OutboxSyncStatus.PENDING,
                    OutboxSyncStatus.FAILED_TRANSIENT,
                    nowMillis.toString(),
                ),
                null,
                null,
                "created_at ASC, retry_count ASC",
                safeMax.toString(),
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    candidates.add(readOutboxEntry(cursor))
                }
            }

            if (candidates.isEmpty()) return@transaction emptyList()

            val claimed = ArrayList<ClaimedOutboxWork>(candidates.size)
            val updateValues = ContentValues()
            for (entry in candidates) {
                val tx = getTransactionByIdLocked(this, entry.transactionId)
                if (tx == null) {
                    delete(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX, "event_id = ?", arrayOf(entry.eventId))
                    continue
                }
                updateValues.clear()
                updateValues.put("sync_status", OutboxSyncStatus.IN_FLIGHT)
                updateValues.put("lease_owner", leaseOwner)
                updateValues.put("lease_expires_at", leaseExpiresAt)
                updateValues.put("updated_at", nowMillis)
                val rows = update(
                    PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
                    updateValues,
                    "event_id = ? AND (sync_status = ? OR (sync_status = ? AND next_attempt_at <= ?))",
                    arrayOf(
                        entry.eventId,
                        OutboxSyncStatus.PENDING,
                        OutboxSyncStatus.FAILED_TRANSIENT,
                        nowMillis.toString(),
                    ),
                )
                if (rows == 1) {
                    claimed.add(
                        ClaimedOutboxWork(
                            outbox = entry.copy(
                                syncStatus = OutboxSyncStatus.IN_FLIGHT,
                                leaseOwner = leaseOwner,
                                leaseExpiresAt = leaseExpiresAt,
                                updatedAt = nowMillis,
                            ),
                            record = tx,
                        ),
                    )
                }
            }
            claimed
        }
    }

    /**
     * Marks an outbox event synced only if [leaseOwner] still holds the lease and
     * no newer payload_version was committed while the network write was in-flight.
     * Returns true if the event is now fully synced, or false if a newer version needs re-publish.
     */
    fun completeOutboxSuccess(
        eventId: String,
        leaseOwner: String,
        publishedVersion: Int,
        firebaseKey: String,
        nowMillis: Long = System.currentTimeMillis(),
    ): Boolean {
        return helper.writableDatabase.transaction {
            val current = getOutboxByEventIdLocked(this, eventId) ?: return@transaction false
            if (current.leaseOwner != leaseOwner) return@transaction false

            val nextSyncedVersion = maxOf(current.syncedVersion, publishedVersion)
            val hasNewerPayload = current.payloadVersion > publishedVersion

            val outboxValues = ContentValues().apply {
                put("synced_version", nextSyncedVersion)
                put("sync_status", if (hasNewerPayload) OutboxSyncStatus.PENDING else OutboxSyncStatus.SYNCED)
                put("next_attempt_at", 0L)
                putNull("lease_owner")
                put("lease_expires_at", 0L)
                putNull("last_error_category")
                put("updated_at", nowMillis)
            }
            update(
                PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
                outboxValues,
                "event_id = ? AND lease_owner = ?",
                arrayOf(eventId, leaseOwner),
            )

            val txValues = ContentValues().apply {
                put(
                    "sync_status",
                    if (hasNewerPayload) TransactionStatus.SYNC_PENDING else TransactionStatus.SYNC_SYNCED,
                )
                if (firebaseKey.isNotBlank()) {
                    put("firebase_key", firebaseKey)
                }
                put("updated_at", nowMillis)
            }
            update(
                PayHookDatabaseHelper.TABLE_TRANSACTIONS,
                txValues,
                "id = ?",
                arrayOf(current.transactionId),
            )
            !hasNewerPayload
        }
    }

    fun completeOutboxFailure(
        eventId: String,
        leaseOwner: String,
        permanent: Boolean,
        errorCategory: String,
        nextAttemptAt: Long,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        helper.writableDatabase.transaction {
            val current = getOutboxByEventIdLocked(this, eventId) ?: return@transaction
            if (current.leaseOwner != leaseOwner) return@transaction

            val nextRetry = current.retryCount + 1
            val nextStatus = if (permanent) {
                OutboxSyncStatus.FAILED_PERMANENT
            } else {
                OutboxSyncStatus.FAILED_TRANSIENT
            }
            val outboxValues = ContentValues().apply {
                put("sync_status", nextStatus)
                put("retry_count", nextRetry)
                put("next_attempt_at", if (permanent) Long.MAX_VALUE else nextAttemptAt)
                putNull("lease_owner")
                put("lease_expires_at", 0L)
                put("last_error_category", errorCategory.take(32))
                put("updated_at", nowMillis)
            }
            update(
                PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
                outboxValues,
                "event_id = ? AND lease_owner = ?",
                arrayOf(eventId, leaseOwner),
            )

            val txValues = ContentValues().apply {
                put("sync_status", TransactionStatus.SYNC_FAILED)
                put("updated_at", nowMillis)
            }
            update(
                PayHookDatabaseHelper.TABLE_TRANSACTIONS,
                txValues,
                "id = ?",
                arrayOf(current.transactionId),
            )
        }
    }

    fun resetTransientBackoffForOnlineRetry(accountUid: String, nowMillis: Long = System.currentTimeMillis()): Int {
        return helper.writableDatabase.transaction {
            val values = ContentValues().apply {
                put("next_attempt_at", 0L)
                put("updated_at", nowMillis)
            }
            update(
                PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
                values,
                "$ACCOUNT_OUTBOX AND sync_status = ? AND (last_error_category IS NULL OR last_error_category IN (?, ?, ?, ?))",
                arrayOf(
                    accountUid,
                    OutboxSyncStatus.FAILED_TRANSIENT,
                    OutboxErrorCategory.NETWORK,
                    OutboxErrorCategory.TIMEOUT,
                    OutboxErrorCategory.TRANSIENT,
                    OutboxErrorCategory.AUTH_PENDING,
                ),
            )
        }
    }

    fun enqueueAllSyncableToOutbox(
        accountUid: String,
        includeLocalOnly: Boolean = false,
        includePermanentFailures: Boolean = false,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int {
        return helper.writableDatabase.transaction {
            val allowedStatuses = buildList {
                add(TransactionStatus.SYNC_PENDING)
                add(TransactionStatus.SYNC_FAILED)
                if (includeLocalOnly) add(TransactionStatus.SYNC_LOCAL_ONLY)
            }
            val placeholders = allowedStatuses.joinToString(",") { "?" }
            val args = allowedStatuses.toTypedArray() + arrayOf(
                TransactionStatus.CAPTURE_UNMATCHED,
                TransactionStatus.CAPTURE_IGNORED,
            )
            var count = 0
            query(
                PayHookDatabaseHelper.TABLE_TRANSACTIONS,
                TX_COLUMNS,
                "sync_status IN ($placeholders) AND capture_status NOT IN (?, ?) AND amount_minor > 0 AND captured_by_uid = ?",
                args + accountUid,
                null,
                null,
                "transaction_timestamp ASC",
            ).use { cursor ->
                while (cursor.moveToNext()) {
                    val tx = readRecord(cursor)
                    val existing = getOutboxByTransactionIdLocked(this, tx.id)
                    if (existing == null) {
                        upsertOutboxForRecordLocked(
                            db = this,
                            record = tx,
                            nowMillis = nowMillis,
                        )
                        if (tx.syncStatus == TransactionStatus.SYNC_LOCAL_ONLY) {
                            val txVals = ContentValues().apply {
                                put("sync_status", TransactionStatus.SYNC_PENDING)
                                put("updated_at", nowMillis)
                            }
                            update(PayHookDatabaseHelper.TABLE_TRANSACTIONS, txVals, "id = ?", arrayOf(tx.id))
                        }
                        count++
                    } else if ((existing.syncStatus == OutboxSyncStatus.FAILED_TRANSIENT) ||
                        (includePermanentFailures && (existing.syncStatus == OutboxSyncStatus.FAILED_PERMANENT))
                    ) {
                        val vals = ContentValues().apply {
                            put("sync_status", OutboxSyncStatus.PENDING)
                            put("next_attempt_at", 0L)
                            putNull("last_error_category")
                            put("updated_at", nowMillis)
                        }
                        update(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX, vals, "event_id = ?", arrayOf(existing.eventId))
                        count++
                    }
                }
            }
            count
        }
    }

    fun hasPendingOrRetryableOutboxWork(accountUid: String): Boolean {
        helper.readableDatabase.rawQuery(
            "SELECT 1 FROM ${PayHookDatabaseHelper.TABLE_SYNC_OUTBOX} WHERE $ACCOUNT_OUTBOX AND sync_status IN (?, ?, ?) LIMIT 1",
            arrayOf(
                accountUid,
                OutboxSyncStatus.PENDING,
                OutboxSyncStatus.IN_FLIGHT,
                OutboxSyncStatus.FAILED_TRANSIENT,
            ),
        ).use { cursor ->
            return cursor.moveToFirst()
        }
    }

    fun nextScheduledOutboxAttemptAt(accountUid: String): Long? {
        helper.readableDatabase.rawQuery(
            """
            SELECT MIN(next_attempt_at) FROM ${PayHookDatabaseHelper.TABLE_SYNC_OUTBOX}
            WHERE $ACCOUNT_OUTBOX AND sync_status IN (?, ?)
            """.trimIndent(),
            arrayOf(accountUid, OutboxSyncStatus.PENDING, OutboxSyncStatus.FAILED_TRANSIENT),
        ).use { cursor ->
            if (!cursor.moveToFirst() || cursor.isNull(0)) return null
            return cursor.getLong(0)
        }
    }

    fun getOutboxEntryForTransaction(transactionId: String): OutboxEntry? {
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
            OUTBOX_COLUMNS,
            "transaction_id = ?",
            arrayOf(transactionId),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readOutboxEntry(cursor) else null
        }
    }

    fun getOutboxEntries(): List<OutboxEntry> {
        val list = mutableListOf<OutboxEntry>()
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
            OUTBOX_COLUMNS,
            null,
            null,
            null,
            null,
            "created_at ASC",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readOutboxEntry(cursor))
            }
        }
        return list
    }

    fun markSynced(
        id: String,
        firebaseKey: String? = null,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        val version = getTransactionById(id)?.payloadVersion ?: return
        markSyncedBatch(listOf(Triple(id, firebaseKey, version)), nowMillis)
    }

    fun markSyncedBatch(
        updates: List<Triple<String, String?, Int>>,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (updates.isEmpty()) return
        helper.writableDatabase.transaction {
            val values = ContentValues()
            val outboxValues = ContentValues()
            for ((id, firebaseKey, version) in updates) {
                if (getTransactionByIdLocked(this, id)?.payloadVersion != version) continue
                values.clear()
                values.put("sync_status", TransactionStatus.SYNC_SYNCED)
                if (!firebaseKey.isNullOrBlank()) {
                    values.put("firebase_key", firebaseKey)
                }
                values.put("updated_at", nowMillis)
                update(PayHookDatabaseHelper.TABLE_TRANSACTIONS, values, "id = ?", arrayOf(id))

                outboxValues.clear()
                outboxValues.put("sync_status", OutboxSyncStatus.SYNCED)
                outboxValues.put("synced_version", version)
                outboxValues.put("next_attempt_at", 0L)
                outboxValues.putNull("lease_owner")
                outboxValues.put("lease_expires_at", 0L)
                outboxValues.putNull("last_error_category")
                if (!firebaseKey.isNullOrBlank()) {
                    outboxValues.put("firebase_key", firebaseKey)
                }
                outboxValues.put("updated_at", nowMillis)
                update(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX, outboxValues, "transaction_id = ?", arrayOf(id))
            }
        }
    }

    fun markSyncFailedBatch(
        ids: List<String>,
        nowMillis: Long = System.currentTimeMillis(),
    ) {
        if (ids.isEmpty()) return
        helper.writableDatabase.transaction {
            val values = ContentValues()
            val outboxValues = ContentValues()
            for (id in ids) {
                values.clear()
                values.put("sync_status", TransactionStatus.SYNC_FAILED)
                values.put("updated_at", nowMillis)
                update(PayHookDatabaseHelper.TABLE_TRANSACTIONS, values, "id = ?", arrayOf(id))

                outboxValues.clear()
                outboxValues.put("sync_status", OutboxSyncStatus.FAILED_TRANSIENT)
                outboxValues.putNull("lease_owner")
                outboxValues.put("lease_expires_at", 0L)
                outboxValues.put("updated_at", nowMillis)
                update(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX, outboxValues, "transaction_id = ?", arrayOf(id))
            }
        }
    }

    fun getPendingSyncBatch(limit: Int = 50): List<TransactionRecord> {
        val list = mutableListOf<TransactionRecord>()
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            "(sync_status = ? OR sync_status = ?) AND capture_status != ? AND capture_status != ?",
            arrayOf(
                TransactionStatus.SYNC_PENDING,
                TransactionStatus.SYNC_FAILED,
                TransactionStatus.CAPTURE_UNMATCHED,
                TransactionStatus.CAPTURE_IGNORED,
            ),
            null,
            null,
            "transaction_timestamp ASC",
            limit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readRecord(cursor))
            }
        }
        return list
    }

    fun getAllTransactions(limit: Int = 200): List<TransactionRecord> {
        return getTransactionsPage(limit = limit, beforeTimestamp = null, beforeId = null)
    }

    fun getTransactionsPage(
        limit: Int = 100,
        beforeTimestamp: Long? = null,
        beforeId: String? = null,
    ): List<TransactionRecord> {
        val safeLimit = limit.coerceIn(1, 500)
        val selection: String?
        val args: Array<String>?
        if ((beforeTimestamp != null) && (beforeId != null)) {
            selection = "(transaction_timestamp < ?) OR (transaction_timestamp = ? AND id < ?)"
            args = arrayOf(beforeTimestamp.toString(), beforeTimestamp.toString(), beforeId)
        } else if (beforeTimestamp != null) {
            selection = "transaction_timestamp < ?"
            args = arrayOf(beforeTimestamp.toString())
        } else {
            selection = null
            args = null
        }

        val list = mutableListOf<TransactionRecord>()
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            selection,
            args,
            null,
            null,
            "transaction_timestamp DESC, id DESC",
            safeLimit.toString(),
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(readRecord(cursor))
            }
        }
        return list
    }

    fun getTransactionById(id: String): TransactionRecord? {
        helper.readableDatabase.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            "id = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    fun getStats(): TransactionStats {
        return getStatsForToday(Formatters.startOfTodayMillis())
    }

    fun getStatsForToday(startOfTodayMillis: Long): TransactionStats {
        val sql = """
            SELECT
                COALESCE(SUM(CASE WHEN capture_status = '${TransactionStatus.CAPTURE_CAPTURED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status = '${TransactionStatus.CAPTURE_ENRICHED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status = '${TransactionStatus.CAPTURE_UNMATCHED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') THEN amount_minor ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_LOCAL_ONLY}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_PENDING}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_SYNCED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN sync_status = '${TransactionStatus.SYNC_FAILED}' THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') AND LOWER(source_app) = ? THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') AND LOWER(source_app) != ? THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN transaction_timestamp >= ? AND capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') THEN 1 ELSE 0 END), 0),
                COALESCE(SUM(CASE WHEN transaction_timestamp >= ? AND capture_status IN ('${TransactionStatus.CAPTURE_CAPTURED}', '${TransactionStatus.CAPTURE_ENRICHED}') THEN amount_minor ELSE 0 END), 0)
            FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}
        """.trimIndent()
        val smsLower = TransactionParser.SOURCE_SMS.lowercase()
        val todayStr = startOfTodayMillis.toString()

        helper.readableDatabase.rawQuery(sql, arrayOf(smsLower, smsLower, todayStr, todayStr)).use { cursor ->
            if (!cursor.moveToFirst()) {
                return TransactionStats(total = 0)
            }
            val captured = cursor.getInt(0)
            val enriched = cursor.getInt(1)
            val unmatched = cursor.getInt(2)
            val totalAmountMinor = cursor.getLong(3)
            val localOnly = cursor.getInt(4)
            val syncPending = cursor.getInt(5)
            val synced = cursor.getInt(6)
            val syncFailed = cursor.getInt(7)
            val smsCount = cursor.getInt(8)
            val upiCount = cursor.getInt(9)
            val todayCount = cursor.getInt(10)
            val todayAmountMinor = cursor.getLong(11)

            return TransactionStats(
                total = captured + enriched,
                captured = captured,
                enriched = enriched,
                unmatched = unmatched,
                localOnly = localOnly,
                syncPending = syncPending,
                synced = synced,
                syncFailed = syncFailed,
                totalAmountMinor = totalAmountMinor,
                upiCount = upiCount,
                smsCount = smsCount,
                todayAmountMinor = todayAmountMinor,
                todayCount = todayCount,
            )
        }
    }

    fun pruneOldTransactions(
        retentionDays: Int = TransactionRetentionPolicy.DEFAULT_DAYS,
        nowMillis: Long = System.currentTimeMillis(),
    ): Int {
        if (retentionDays <= 0) return 0
        val cutoff = nowMillis - (retentionDays.toLong() * 24L * 60L * 60L * 1000L)
        return helper.writableDatabase.transaction {
            execSQL(
                """
                DELETE FROM ${PayHookDatabaseHelper.TABLE_SYNC_OUTBOX}
                WHERE transaction_id IN (
                    SELECT id FROM ${PayHookDatabaseHelper.TABLE_TRANSACTIONS}
                    WHERE (sync_status = ? OR sync_status = ?)
                      AND capture_status != ?
                      AND transaction_timestamp < ?
                )
                """.trimIndent(),
                arrayOf(
                    TransactionStatus.SYNC_SYNCED,
                    TransactionStatus.SYNC_LOCAL_ONLY,
                    TransactionStatus.CAPTURE_UNMATCHED,
                    cutoff.toString(),
                ),
            )
            delete(
                PayHookDatabaseHelper.TABLE_TRANSACTIONS,
                "(sync_status = ? OR sync_status = ?) AND capture_status != ? AND transaction_timestamp < ?",
                arrayOf(
                    TransactionStatus.SYNC_SYNCED,
                    TransactionStatus.SYNC_LOCAL_ONLY,
                    TransactionStatus.CAPTURE_UNMATCHED,
                    cutoff.toString(),
                ),
            )
        }
    }

    fun updateDeviceNameForDeviceId(deviceId: String, newName: String) {
        val values = ContentValues().apply {
            put("device_name", newName)
            put("updated_at", System.currentTimeMillis())
        }
        helper.writableDatabase.update(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            values,
            "device_id = ?",
            arrayOf(deviceId),
        )
    }

    fun deleteById(id: String): Int {
        return helper.writableDatabase.transaction {
            delete(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX, "transaction_id = ?", arrayOf(id))
            delete(PayHookDatabaseHelper.TABLE_TRANSACTIONS, "id = ?", arrayOf(id))
        }
    }

    fun clearAll() {
        helper.writableDatabase.transaction {
            delete(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX, null, null)
            delete(PayHookDatabaseHelper.TABLE_TRANSACTIONS, null, null)
        }
    }

    private fun enrichExistingInPlaceLocked(
        db: SQLiteDatabase,
        existing: TransactionRecord,
        incoming: TransactionData,
        incomingSender: String?,
        incomingUtr: String?,
        incomingRef: String?,
        sourceEventKey: String?,
        notifKey: String?,
        notifWhen: Long?,
        promoteUnmatched: Boolean,
        nowMillis: Long,
    ): TransactionRecord? {
        val mergedSource = when {
            existing.sourceApp != TransactionParser.SOURCE_SMS -> existing.sourceApp
            incoming.sourceApp != TransactionParser.SOURCE_SMS -> incoming.sourceApp
            else -> existing.sourceApp
        }
        val mergedSender = SmsMatcherRules.chooseCleanerSenderName(
            primarySender = if (existing.sourceApp != TransactionParser.SOURCE_SMS) {
                existing.senderName
            } else {
                incomingSender
            },
            secondarySender = if (incoming.sourceApp == TransactionParser.SOURCE_SMS) {
                incomingSender
            } else {
                existing.senderName
            },
        )
        val mergedUtr = existing.utr?.takeIf { it.isNotBlank() } ?: incomingUtr
        val mergedRef = existing.upiReference?.takeIf { it.isNotBlank() } ?: incomingRef
        val isUpgradeFromSms = (existing.sourceApp == TransactionParser.SOURCE_SMS) &&
            (incoming.sourceApp != TransactionParser.SOURCE_SMS)
        val mergedTitle = if (isUpgradeFromSms) {
            incoming.title.takeIf { it.isNotBlank() } ?: existing.notificationTitle
        } else {
            existing.notificationTitle ?: incoming.title.takeIf { it.isNotBlank() }
        }
        val mergedText = if (isUpgradeFromSms) {
            incoming.rawMessage.takeIf { it.isNotBlank() } ?: existing.notificationText
        } else {
            existing.notificationText ?: incoming.rawMessage.takeIf { it.isNotBlank() }
        }
        val mergedDeviceName = existing.deviceName?.takeIf { it.isNotBlank() }
            ?: incoming.deviceName?.takeIf { it.isNotBlank() }
        val mergedDeviceId = existing.deviceId?.takeIf { it.isNotBlank() }
            ?: incoming.deviceId?.takeIf { it.isNotBlank() }
        val mergedNotifKey = existing.notificationKey ?: notifKey
        val mergedNotifWhen = existing.notificationWhenMillis ?: notifWhen
        val mergedSourceEventKey = existing.sourceEventKey ?: sourceEventKey

        val changed = (mergedSource != existing.sourceApp) ||
            (mergedSender != existing.senderName) ||
            (mergedUtr != existing.utr) ||
            (mergedRef != existing.upiReference) ||
            (mergedTitle != existing.notificationTitle) ||
            (mergedText != existing.notificationText) ||
            (mergedDeviceName != existing.deviceName) ||
            (mergedDeviceId != existing.deviceId) ||
            promoteUnmatched

        if (!changed) return null

        val nextSyncStatus = if ((existing.syncStatus == TransactionStatus.SYNC_SYNCED) ||
            (promoteUnmatched && (existing.syncStatus == TransactionStatus.SYNC_LOCAL_ONLY))
        ) {
            TransactionStatus.SYNC_PENDING
        } else {
            existing.syncStatus
        }
        val nextCaptureStatus = if ((existing.captureStatus == TransactionStatus.CAPTURE_CAPTURED) ||
            (existing.captureStatus == TransactionStatus.CAPTURE_ENRICHED) ||
            promoteUnmatched
        ) {
            TransactionStatus.CAPTURE_ENRICHED
        } else {
            existing.captureStatus
        }
        val nextVersion = existing.payloadVersion + 1

        val values = ContentValues().apply {
            put("source_app", mergedSource)
            if (mergedSender != null) put("sender_name", mergedSender) else putNull("sender_name")
            if (mergedUtr != null) put("utr", mergedUtr) else putNull("utr")
            if (mergedRef != null) put("upi_reference", mergedRef) else putNull("upi_reference")
            if (mergedTitle != null) put("notification_title", mergedTitle) else putNull("notification_title")
            if (mergedText != null) put("notification_text", mergedText) else putNull("notification_text")
            if (mergedDeviceName != null) put("device_name", mergedDeviceName) else putNull("device_name")
            if (mergedDeviceId != null) put("device_id", mergedDeviceId) else putNull("device_id")
            if (mergedNotifKey != null) put("notification_key", mergedNotifKey) else putNull("notification_key")
            if (mergedNotifWhen != null) put("notification_when", mergedNotifWhen) else putNull("notification_when")
            if ((mergedSourceEventKey != null) && (existing.sourceEventKey == null)) {
                // Only set if not already occupied by another row.
                val conflict = findBySourceEventKeyLocked(db, mergedSourceEventKey)
                if ((conflict == null) || (conflict.id == existing.id)) {
                    put("source_event_key", mergedSourceEventKey)
                }
            }
            put("capture_status", nextCaptureStatus)
            put("sync_status", nextSyncStatus)
            put("payload_version", nextVersion)
            put("updated_at", nowMillis)
        }
        db.update(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            values,
            "id = ?",
            arrayOf(existing.id),
        )
        return existing.copy(
            sourceApp = mergedSource,
            senderName = mergedSender,
            utr = mergedUtr,
            upiReference = mergedRef,
            notificationTitle = mergedTitle,
            notificationText = mergedText,
            deviceName = mergedDeviceName,
            deviceId = mergedDeviceId,
            captureStatus = nextCaptureStatus,
            syncStatus = nextSyncStatus,
            sourceEventKey = mergedSourceEventKey ?: existing.sourceEventKey,
            notificationKey = mergedNotifKey,
            notificationWhenMillis = mergedNotifWhen,
            payloadVersion = nextVersion,
            updatedAt = nowMillis,
        )
    }

    private fun insertNewRecordLocked(
        db: SQLiteDatabase,
        transaction: TransactionData,
        amountMinor: Long,
        senderName: String?,
        utr: String?,
        upiReference: String?,
        txTimestamp: Long,
        captureStatus: String,
        syncStatus: String,
        sourceEventKey: String?,
        notifKey: String?,
        notifWhen: Long?,
        nowMillis: Long,
    ): TransactionRecord {
        val newId = "tx_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val resolvedDevId = transaction.deviceId?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedDevName = transaction.deviceName?.trim()?.takeIf { it.isNotEmpty() }
        val safeDev = resolvedDevId?.replace(UNSAFE_KEY_CHARS_REGEX, "_")?.take(32) ?: "local"
        val firebaseKey = "tx_${txTimestamp}_${safeDev}_$newId"
        val title = transaction.title.takeIf { it.isNotBlank() }
        val text = transaction.rawMessage.takeIf { it.isNotBlank() }

        val values = ContentValues().apply {
            put("id", newId)
            put("amount_minor", amountMinor)
            put("currency", "INR")
            if (senderName != null) put("sender_name", senderName) else putNull("sender_name")
            put("source_app", transaction.sourceApp)
            if (upiReference != null) put("upi_reference", upiReference) else putNull("upi_reference")
            if (utr != null) put("utr", utr) else putNull("utr")
            if (title != null) put("notification_title", title) else putNull("notification_title")
            if (text != null) put("notification_text", text) else putNull("notification_text")
            put("transaction_timestamp", txTimestamp)
            put("capture_status", captureStatus)
            put("sync_status", syncStatus)
            if (resolvedDevName != null) put("device_name", resolvedDevName) else putNull("device_name")
            if (resolvedDevId != null) put("device_id", resolvedDevId) else putNull("device_id")
            put("firebase_key", firebaseKey)
            put("created_at", nowMillis)
            put("updated_at", nowMillis)
            if (sourceEventKey != null) put("source_event_key", sourceEventKey) else putNull("source_event_key")
            if (notifKey != null) put("notification_key", notifKey) else putNull("notification_key")
            if (notifWhen != null) put("notification_when", notifWhen) else putNull("notification_when")
            put("captured_by_uid", transaction.capturedByUid)
            put("captured_by_email", transaction.capturedByEmail)
            put("payload_version", 1)
        }
        db.insertOrThrow(PayHookDatabaseHelper.TABLE_TRANSACTIONS, null, values)
        return TransactionRecord(
            id = newId,
            amountMinor = amountMinor,
            currency = "INR",
            senderName = senderName,
            sourceApp = transaction.sourceApp,
            upiReference = upiReference,
            utr = utr,
            notificationTitle = title,
            notificationText = text,
            transactionTimestamp = txTimestamp,
            captureStatus = captureStatus,
            syncStatus = syncStatus,
            deviceName = resolvedDevName,
            deviceId = resolvedDevId,
            capturedByUid = transaction.capturedByUid,
            capturedByEmail = transaction.capturedByEmail,
            firebaseKey = firebaseKey,
            createdAt = nowMillis,
            updatedAt = nowMillis,
            sourceEventKey = sourceEventKey,
            notificationKey = notifKey,
            notificationWhenMillis = notifWhen,
            payloadVersion = 1,
        )
    }

    private fun upsertOutboxForRecordLocked(
        db: SQLiteDatabase,
        record: TransactionRecord,
        nowMillis: Long,
    ): OutboxEntry {
        val existing = getOutboxByTransactionIdLocked(db, record.id)
        val firebaseKey = record.firebaseKey?.takeIf { it.isNotBlank() } ?: run {
            val safeDev = record.deviceId?.trim()?.takeIf { it.isNotEmpty() }
                ?.replace(UNSAFE_KEY_CHARS_REGEX, "_")?.take(32) ?: "local"
            "tx_${record.transactionTimestamp}_${safeDev}_${record.id}"
        }

        if (existing == null) {
            val entry = OutboxEntry(
                eventId = "evt_${record.id}",
                transactionId = record.id,
                firebaseKey = firebaseKey,
                syncStatus = OutboxSyncStatus.PENDING,
                payloadVersion = record.payloadVersion,
                syncedVersion = 0,
                retryCount = 0,
                nextAttemptAt = 0L,
                leaseOwner = null,
                leaseExpiresAt = 0L,
                lastErrorCategory = null,
                createdAt = nowMillis,
                updatedAt = nowMillis,
            )
            val values = ContentValues().apply {
                put("event_id", entry.eventId)
                put("transaction_id", entry.transactionId)
                put("firebase_key", entry.firebaseKey)
                put("sync_status", entry.syncStatus)
                put("payload_version", entry.payloadVersion)
                put("synced_version", entry.syncedVersion)
                put("retry_count", 0)
                put("next_attempt_at", 0L)
                putNull("lease_owner")
                put("lease_expires_at", 0L)
                putNull("last_error_category")
                put("created_at", entry.createdAt)
                put("updated_at", entry.updatedAt)
            }
            db.insertOrThrow(PayHookDatabaseHelper.TABLE_SYNC_OUTBOX, null, values)
            return entry
        }

        val isInFlight = existing.syncStatus == OutboxSyncStatus.IN_FLIGHT
        val values = ContentValues().apply {
            put("payload_version", record.payloadVersion)
            put("firebase_key", firebaseKey)
            put("updated_at", nowMillis)
            if (!isInFlight) {
                put("sync_status", OutboxSyncStatus.PENDING)
                put("next_attempt_at", 0L)
                put("retry_count", 0)
                putNull("last_error_category")
            }
        }
        db.update(
            PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
            values,
            "event_id = ?",
            arrayOf(existing.eventId),
        )
        return existing.copy(
            firebaseKey = firebaseKey,
            payloadVersion = record.payloadVersion,
            syncStatus = if (isInFlight) existing.syncStatus else OutboxSyncStatus.PENDING,
            nextAttemptAt = if (isInFlight) existing.nextAttemptAt else 0L,
            retryCount = if (isInFlight) existing.retryCount else 0,
            lastErrorCategory = if (isInFlight) existing.lastErrorCategory else null,
            updatedAt = nowMillis,
        )
    }

    private fun recoverAbandonedLeasesLocked(
        db: SQLiteDatabase,
        currentProcessPrefix: String,
        nowMillis: Long,
    ): Int {
        val values = ContentValues().apply {
            put("sync_status", OutboxSyncStatus.PENDING)
            putNull("lease_owner")
            put("lease_expires_at", 0L)
            put("next_attempt_at", 0L)
            put("last_error_category", "LEASE_RECOVERED")
            put("updated_at", nowMillis)
        }
        return db.update(
            PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
            values,
            "sync_status = ? AND (lease_expires_at <= ? OR lease_owner IS NULL OR lease_owner NOT LIKE ?)",
            arrayOf(
                OutboxSyncStatus.IN_FLIGHT,
                nowMillis.toString(),
                "$currentProcessPrefix%",
            ),
        )
    }

    private fun getTransactionByIdLocked(db: SQLiteDatabase, id: String): TransactionRecord? {
        db.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            "id = ?",
            arrayOf(id),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    private fun getOutboxByEventIdLocked(db: SQLiteDatabase, eventId: String): OutboxEntry? {
        db.query(
            PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
            OUTBOX_COLUMNS,
            "event_id = ?",
            arrayOf(eventId),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readOutboxEntry(cursor) else null
        }
    }

    private fun getOutboxByTransactionIdLocked(db: SQLiteDatabase, txId: String): OutboxEntry? {
        db.query(
            PayHookDatabaseHelper.TABLE_SYNC_OUTBOX,
            OUTBOX_COLUMNS,
            "transaction_id = ?",
            arrayOf(txId),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readOutboxEntry(cursor) else null
        }
    }

    private fun findBySourceEventKeyLocked(db: SQLiteDatabase, sourceEventKey: String): TransactionRecord? {
        db.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            "source_event_key = ?",
            arrayOf(sourceEventKey),
            null,
            null,
            null,
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    private fun findByNotificationSlotLocked(
        db: SQLiteDatabase,
        notifKey: String,
        notifWhen: Long,
        amountMinor: Long,
    ): TransactionRecord? {
        db.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            "notification_key = ? AND notification_when = ? AND amount_minor = ?",
            arrayOf(notifKey, notifWhen.toString(), amountMinor.toString()),
            null,
            null,
            "transaction_timestamp DESC",
            "1",
        ).use { cursor ->
            return if (cursor.moveToFirst()) readRecord(cursor) else null
        }
    }

    private fun findByUtrOrRefLocked(
        db: SQLiteDatabase,
        utr: String?,
        upiRef: String?,
        incomingAmountMinor: Long,
    ): TransactionRecord? {
        val clauses = mutableListOf<String>()
        val args = mutableListOf<String>()
        if (!utr.isNullOrBlank()) {
            val trimmed = utr.trim()
            clauses.add("utr = ? COLLATE NOCASE")
            args.add(trimmed)
            clauses.add("upi_reference = ? COLLATE NOCASE")
            args.add(trimmed)
        }
        if (!upiRef.isNullOrBlank() && !upiRef.equals(utr, ignoreCase = true)) {
            val trimmedRef = upiRef.trim()
            clauses.add("upi_reference = ? COLLATE NOCASE")
            args.add(trimmedRef)
            clauses.add("utr = ? COLLATE NOCASE")
            args.add(trimmedRef)
        }
        if (clauses.isEmpty()) return null

        db.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            clauses.joinToString(" OR "),
            args.toTypedArray(),
            null,
            null,
            "transaction_timestamp DESC",
            "10",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if ((incomingAmountMinor <= 0L) || (rec.amountMinor <= 0L) || (rec.amountMinor == incomingAmountMinor)) {
                    return rec
                }
            }
        }
        return null
    }

    private fun findMissingUtrCandidatesLocked(
        db: SQLiteDatabase,
        amountMinor: Long,
        senderName: String?,
        minTs: Long,
        maxTs: Long,
        captureStatusFilter: String,
    ): List<TransactionRecord> {
        val matches = mutableListOf<TransactionRecord>()
        db.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            "transaction_timestamp BETWEEN ? AND ? AND amount_minor = ? AND (utr IS NULL OR TRIM(utr) = '') AND capture_status = ?",
            arrayOf(minTs.toString(), maxTs.toString(), amountMinor.toString(), captureStatusFilter),
            null,
            null,
            "transaction_timestamp DESC",
            "20",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if (SmsMatcherRules.areSendersCompatible(rec.senderName, senderName)) {
                    matches.add(rec)
                }
            }
        }
        return matches
    }

    private fun findStandaloneSmsCandidatesLocked(
        db: SQLiteDatabase,
        amountMinor: Long,
        senderName: String?,
        minTs: Long,
        maxTs: Long,
    ): List<TransactionRecord> {
        val matches = mutableListOf<TransactionRecord>()
        db.query(
            PayHookDatabaseHelper.TABLE_TRANSACTIONS,
            TX_COLUMNS,
            "transaction_timestamp BETWEEN ? AND ? AND amount_minor = ? AND source_app = ? AND capture_status = ? AND utr IS NOT NULL AND TRIM(utr) != ''",
            arrayOf(
                minTs.toString(),
                maxTs.toString(),
                amountMinor.toString(),
                TransactionParser.SOURCE_SMS,
                TransactionStatus.CAPTURE_CAPTURED,
            ),
            null,
            null,
            "transaction_timestamp DESC",
            "20",
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val rec = readRecord(cursor)
                if (SmsMatcherRules.areSendersCompatible(rec.senderName, senderName)) {
                    matches.add(rec)
                }
            }
        }
        return matches
    }

    private fun readRecord(cursor: Cursor): TransactionRecord {
        val notifWhenIdx = 19
        return TransactionRecord(
            id = cursor.getString(0),
            amountMinor = cursor.getLong(1),
            currency = cursor.getString(2) ?: "INR",
            senderName = cursor.getString(3),
            sourceApp = cursor.getString(4),
            upiReference = cursor.getString(5),
            utr = cursor.getString(6),
            notificationTitle = cursor.getString(7),
            notificationText = cursor.getString(8),
            transactionTimestamp = cursor.getLong(9),
            captureStatus = cursor.getString(10),
            syncStatus = cursor.getString(11),
            deviceName = cursor.getString(12)?.takeUnless { '@' in it },
            deviceId = cursor.getString(13),
            firebaseKey = cursor.getString(14),
            createdAt = cursor.getLong(15),
            updatedAt = cursor.getLong(16),
            sourceEventKey = cursor.getString(17),
            notificationKey = cursor.getString(18),
            notificationWhenMillis = if (cursor.isNull(notifWhenIdx)) null else cursor.getLong(notifWhenIdx),
            payloadVersion = cursor.getInt(20).coerceAtLeast(1),
            capturedByUid = cursor.getString(21),
            capturedByEmail = cursor.getString(22),
        )
    }

    private fun readOutboxEntry(cursor: Cursor): OutboxEntry {
        return OutboxEntry(
            eventId = cursor.getString(0),
            transactionId = cursor.getString(1),
            firebaseKey = cursor.getString(2),
            syncStatus = cursor.getString(3),
            payloadVersion = cursor.getInt(4).coerceAtLeast(1),
            syncedVersion = cursor.getInt(5),
            retryCount = cursor.getInt(6),
            nextAttemptAt = cursor.getLong(7),
            leaseOwner = cursor.getString(8),
            leaseExpiresAt = cursor.getLong(9),
            lastErrorCategory = cursor.getString(10),
            createdAt = cursor.getLong(11),
            updatedAt = cursor.getLong(12),
        )
    }
}
