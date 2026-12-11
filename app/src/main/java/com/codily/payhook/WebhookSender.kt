package com.codily.payhook

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.ConnectionSpec
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

object WebhookSender {
    private const val TAG = "WebhookSender"
    private const val MAX_RETRIES = 10

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val flushMutex = Mutex()
    private val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()

    private val _dataChangedFlow = MutableSharedFlow<Unit>(extraBufferCapacity = 1)
    val dataChangedFlow: SharedFlow<Unit> = _dataChangedFlow.asSharedFlow()

    private sealed interface DeliveryResult {
        data class Success(val matchedOrder: String? = null) : DeliveryResult
        data class TransientError(val reason: String) : DeliveryResult
        data class PermanentError(val reason: String) : DeliveryResult
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .writeTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS))
        .followRedirects(followRedirects = false)
        .followSslRedirects(followProtocolRedirects = false)
        .retryOnConnectionFailure(retryOnConnectionFailure = true)
        .build()

    fun isValidWebhookUrl(rawUrl: String): Boolean {
        val parsed = rawUrl.trim().toHttpUrlOrNull() ?: return false
        return parsed.isHttps &&
            parsed.host.isNotBlank() &&
            parsed.username.isEmpty() &&
            parsed.password.isEmpty()
    }

    /**
     * Saves the transaction to SQLite immediately, then attempts to flush the queue.
     */
    fun sendTransaction(context: Context, transaction: TransactionData) {
        val appContext = context.applicationContext
        if (!SecurePrefs.canListenForPayments(appContext)) return
        val enriched = enrichWithDevice(appContext, sanitizeTransaction(transaction))
        scope.launch {
            enqueueAndFlush(appContext, enriched)
        }
    }

    private suspend fun enqueueAndFlush(appContext: Context, transaction: TransactionData) {
        val db = TransactionQueueDb.getInstance(appContext)
        if (handleEnqueueResult(appContext, db, db.enqueueOrMerge(transaction))) {
            flushQueueInternal(appContext)
        }
    }

    /**
     * Synchronously inserts/merges into SQLite on the caller's IO thread, then triggers
     * an asynchronous queue flush so callers do not have a DB write race window.
     */
    internal fun sendTransactionFromIo(context: Context, transaction: TransactionData) {
        val appContext = context.applicationContext
        val db = TransactionQueueDb.getInstance(appContext)
        val enriched = enrichWithDevice(appContext, sanitizeTransaction(transaction))
        val shouldFlush = handleEnqueueResult(appContext, db, db.enqueueOrMerge(enriched))
        if (shouldFlush) {
            flushQueue(appContext)
        }
    }

    private fun enrichWithDevice(context: Context, transaction: TransactionData): TransactionData {
        val deviceName = transaction.deviceName?.takeIf { it.isNotBlank() }
            ?: SecurePrefs.getDeviceName(context)
        val deviceId = transaction.deviceId?.takeIf { it.isNotBlank() }
            ?: SecurePrefs.getDeviceId(context)
        return if (deviceName == transaction.deviceName && deviceId == transaction.deviceId) {
            transaction
        } else {
            transaction.copy(deviceName = deviceName, deviceId = deviceId)
        }
    }

    private fun sanitizeTransaction(transaction: TransactionData): TransactionData {
        val cleanedSender = cleanSenderName(transaction.senderName).ifEmpty { null }
        return if (cleanedSender == transaction.senderName) {
            transaction
        } else {
            transaction.copy(senderName = cleanedSender)
        }
    }

    private fun handleEnqueueResult(
        appContext: Context,
        db: TransactionQueueDb,
        result: TransactionQueueDb.EnqueueResult
    ): Boolean {
        return when (result) {
            is TransactionQueueDb.EnqueueResult.Inserted -> {
                Log.d(TAG, "Queued transaction #${result.id}")
                db.getTransactionById(result.id)?.let {
                    SharedTransactionsSync.publishIfEnabled(appContext, it)
                }
                notifyDataChanged()
                true
            }
            is TransactionQueueDb.EnqueueResult.MergedPending -> {
                Log.d(TAG, "Merged into transaction #${result.id}")
                db.getTransactionById(result.id)?.let {
                    SharedTransactionsSync.publishIfEnabled(appContext, it)
                }
                notifyDataChanged()
                true
            }
            is TransactionQueueDb.EnqueueResult.DeduplicatedSent -> {
                Log.d(TAG, "Deduplicated existing transaction #${result.id}")
                notifyDataChanged()
                false
            }
        }
    }

    /**
     * Triggered when the internet reconnects, config is saved, or the service starts.
     */
    fun flushQueue(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            flushQueueInternal(appContext)
        }
    }

    /**
     * Resets previously failed transactions back to PENDING and flushes the queue.
     */
    fun retryFailed(context: Context) {
        val appContext = context.applicationContext
        scope.launch {
            val resetCount = TransactionQueueDb.getInstance(appContext).resetFailedToPending()
            if (resetCount > 0) {
                notifyDataChanged()
            }
            flushQueueInternal(appContext)
        }
    }

    internal fun notifyDataChanged() {
        _dataChangedFlow.tryEmit(Unit)
    }

    private suspend fun flushQueueInternal(context: Context) {
        flushMutex.withLock {
            val url = if (SecurePrefs.canConfigureWebhooks(context)) {
                SecurePrefs.getWebhookUrl(context).trim()
            } else {
                ""
            }
            val secret = if (SecurePrefs.canConfigureWebhooks(context)) {
                SecurePrefs.getWebhookSecret(context).trim()
            } else {
                ""
            }
            val db = TransactionQueueDb.getInstance(context)

            if (url.isEmpty()) {
                while (true) {
                    val pending = db.getPendingBatch(limit = 50)
                    if (pending.isEmpty()) break
                    pending.forEach { (id) ->
                        db.markCapturedLocal(id)
                        db.getTransactionById(id)?.let {
                            SharedTransactionsSync.publishIfEnabled(context, it)
                        }
                    }
                    notifyDataChanged()
                }
                return
            }

            if (!isValidWebhookUrl(url)) {
                Log.w(TAG, "Invalid or non-HTTPS webhook URL configured.")
                val batch = db.getPendingBatch(limit = 50)
                for ((id) in batch) {
                    db.markFailed(id, "Invalid HTTPS webhook URL")
                }
                if (batch.isNotEmpty()) notifyDataChanged()
                return
            }

            while (true) {
                val batch = db.getPendingBatch(limit = 50)
                if (batch.isEmpty()) break

                var shouldStopBatch = false

                for (item in batch) {
                    when (val result = postPayload(url, secret, item.payloadJson)) {
                        is DeliveryResult.Success -> {
                            db.markSent(item.id, result.matchedOrder)
                            db.getTransactionById(item.id)?.let {
                                SharedTransactionsSync.publishIfEnabled(context, it)
                            }
                            Log.i(TAG, "Delivered queued item #${item.id}")
                        }
                        is DeliveryResult.TransientError -> {
                            db.incrementRetryOrFail(item.id, result.reason, MAX_RETRIES)
                            db.getTransactionById(item.id)?.let {
                                SharedTransactionsSync.publishIfEnabled(context, it)
                            }
                            shouldStopBatch = true
                        }
                        is DeliveryResult.PermanentError -> {
                            db.markFailed(item.id, result.reason)
                            db.getTransactionById(item.id)?.let {
                                SharedTransactionsSync.publishIfEnabled(context, it)
                            }
                        }
                    }
                    notifyDataChanged()
                    if (shouldStopBatch) break
                }

                if (shouldStopBatch) break
            }
        }
    }

    private fun postPayload(url: String, secret: String, payload: String): DeliveryResult {
        val timestamp = (System.currentTimeMillis() / 1000).toString()
        return try {
            val requestBuilder = Request.Builder()
                .url(url)
                .post(payload.toRequestBody(JSON_MEDIA))
                .addHeader("Content-Type", "application/json")
                .addHeader("x-webhook-timestamp", timestamp)

            if (secret.isNotEmpty()) {
                val signature = computeHmacSha256("$timestamp.$payload", secret)
                requestBuilder.addHeader("x-webhook-signature", signature)
            }

            client.newCall(requestBuilder.build()).execute().use { response ->
                val code = response.code
                val responseBody = response.body.string()
                when {
                    response.isSuccessful -> {
                        DeliveryResult.Success(parseMatchedOrder(responseBody))
                    }
                    (code == 408) || (code == 429) || (code in 500..599) -> {
                        Log.w(TAG, "Transient server error HTTP $code")
                        DeliveryResult.TransientError("HTTP $code")
                    }
                    else -> {
                        Log.w(TAG, "Server rejected webhook with HTTP $code")
                        DeliveryResult.PermanentError("HTTP $code")
                    }
                }
            }
        } catch (e: IOException) {
            Log.w(TAG, "Network/IO error while sending webhook: ${e.javaClass.simpleName}")
            DeliveryResult.TransientError(e.message ?: e.javaClass.simpleName)
        } catch (e: Exception) {
            Log.e(TAG, "Unexpected error while sending webhook: ${e.javaClass.simpleName}")
            DeliveryResult.PermanentError(e.message ?: e.javaClass.simpleName)
        }
    }

    internal fun parseMatchedOrder(responseBody: String?): String? {
        if (responseBody.isNullOrBlank()) return null
        return try {
            val json = JSONObject(responseBody)
            val autoMatched = json.optJSONObject("autoMatched") ?: return null
            autoMatched.optString("orderNumber", "").trim().ifEmpty { null }
        } catch (_: Exception) {
            null
        }
    }

    internal fun computeHmacSha256(data: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        val keySpec = SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256")
        mac.init(keySpec)
        return mac.doFinal(data.toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }
    }
}
