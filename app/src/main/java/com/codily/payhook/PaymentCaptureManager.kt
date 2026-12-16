package com.codily.payhook

import android.content.Context
import android.util.Log
import com.codily.payhook.core.logging.DiagnosticSeverity
import com.codily.payhook.core.logging.PayHookDiagnosticsLogger
import com.codily.payhook.data.sync.FirebaseSyncScheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch

/**
 * Coordinates local persistence, notification alerts, and optional Firebase ecosystem
 * publication for captured payment notifications and enriched bank SMS records.
 */
object PaymentCaptureManager {
    private const val TAG = "PaymentCaptureManager"

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val _dataChangedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val dataChangedFlow: SharedFlow<Unit> = _dataChangedFlow.asSharedFlow()

    fun notifyDataChanged() {
        _dataChangedFlow.tryEmit(Unit)
    }

    fun captureTransaction(context: Context, transaction: TransactionData) {
        val appContext = context.applicationContext
        if (!SecurePrefs.canListenForPayments(appContext)) return
        val enriched = enrichWithDevice(appContext, sanitizeTransaction(transaction))
        scope.launch {
            captureTransactionFromIo(appContext, enriched)
        }
    }

    internal fun captureTransactionFromIo(context: Context, transaction: TransactionData) {
        val appContext = context.applicationContext
        if (!SecurePrefs.canListenForPayments(appContext)) return
        val db = TransactionQueueDb.getInstance(appContext)
        val enriched = enrichWithDevice(appContext, sanitizeTransaction(transaction))
        val shouldQueueSync = SecurePrefs.isSharedFeedPublishEnabled(appContext) &&
            !SharedTransactionsSync.getActiveEcosystemOwnerUid(appContext).isNullOrBlank() &&
            (SharedTransactionsSync.isOwnerAuthenticated() || SecurePrefs.isPairedRelayDevice(appContext))
        val initialSyncStatus = if (shouldQueueSync) {
            TransactionQueueDb.SYNC_PENDING
        } else {
            TransactionQueueDb.SYNC_LOCAL_ONLY
        }
        val changed = handleEnqueueResult(
            appContext = appContext,
            db = db,
            result = db.enqueueOrMerge(enriched, initialSyncStatus = initialSyncStatus),
        )
        if (changed) {
            notifyDataChanged()
        }
    }

    private fun handleEnqueueResult(
        appContext: Context,
        db: TransactionQueueDb,
        result: TransactionQueueDb.EnqueueResult,
    ): Boolean {
        return when (result) {
            is TransactionQueueDb.EnqueueResult.Inserted -> {
                db.getTransactionById(result.id)?.let { inserted ->
                    PayHookDiagnosticsLogger.log(
                        DiagnosticSeverity.INFO,
                        "CAPTURE",
                        "Captured ${inserted.sourceApp} transaction",
                        correlationId = "tx_${inserted.id}",
                    )
                    PaymentAlertNotifier.onLocalPaymentCaptured(appContext, inserted)
                    publishRecordIfEnabled(appContext, db, inserted)
                }
                true
            }
            is TransactionQueueDb.EnqueueResult.Enriched -> {
                db.getTransactionById(result.id)?.let { updated ->
                    PayHookDiagnosticsLogger.log(
                        DiagnosticSeverity.INFO,
                        "CAPTURE",
                        "Enriched ${updated.sourceApp} transaction with UTR",
                        correlationId = "tx_${updated.id}",
                    )
                    publishRecordIfEnabled(appContext, db, updated)
                }
                true
            }
            is TransactionQueueDb.EnqueueResult.UnmatchedInserted -> {
                db.getTransactionById(result.id)?.let { unmatched ->
                    PayHookDiagnosticsLogger.log(
                        DiagnosticSeverity.WARNING,
                        "UNMATCHED",
                        "Retained ambiguous ${unmatched.sourceApp} notification for review",
                        correlationId = "tx_${unmatched.id}",
                    )
                }
                true
            }
            is TransactionQueueDb.EnqueueResult.Deduplicated -> {
                Log.d(TAG, "Deduplicated duplicate transaction #${result.id}")
                false
            }
        }
    }

    private fun publishRecordIfEnabled(
        appContext: Context,
        db: TransactionQueueDb,
        record: TransactionRecord,
    ) {
        if (record.syncStatus == TransactionQueueDb.SYNC_PENDING) {
            FirebaseSyncScheduler.enqueuePendingSync(appContext)
        }
        SharedTransactionsSync.publishIfEnabled(appContext, record) { result ->
            scope.launch {
                result.onSuccess { firebaseKey ->
                    db.markSynced(record.id, firebaseKey)
                    notifyDataChanged()
                }.onFailure {
                    db.markSyncFailed(record.id)
                    FirebaseSyncScheduler.enqueuePendingSync(appContext)
                    notifyDataChanged()
                }
            }
        }
    }

    private fun sanitizeTransaction(transaction: TransactionData): TransactionData {
        val cleanedSender = cleanSenderName(transaction.senderName).ifEmpty { null }
        val cleanedUtr = transaction.upiRefNumber?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanedSender == transaction.senderName && cleanedUtr == transaction.upiRefNumber) {
            transaction
        } else {
            transaction.copy(senderName = cleanedSender, upiRefNumber = cleanedUtr)
        }
    }

    private fun enrichWithDevice(context: Context, transaction: TransactionData): TransactionData {
        val devName = transaction.deviceName?.takeIf { it.isNotBlank() } ?: SecurePrefs.getDeviceName(context)
        val devId = transaction.deviceId?.takeIf { it.isNotBlank() } ?: SecurePrefs.getDeviceId(context)
        return transaction.copy(deviceName = devName, deviceId = devId)
    }
}
