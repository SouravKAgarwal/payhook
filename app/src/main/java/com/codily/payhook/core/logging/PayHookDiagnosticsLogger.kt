package com.codily.payhook.core.logging

import android.util.Log
import com.codily.payhook.core.security.SecurityRedactor
import java.util.ArrayDeque

enum class DiagnosticSeverity {
    DEBUG,
    INFO,
    WARNING,
    ERROR,
}

data class DiagnosticEvent(
    val timestampMillis: Long,
    val severity: DiagnosticSeverity,
    val category: String,
    val correlationId: String?,
    val message: String,
)

/**
 * Bounded structured operational event logger for capture and sync diagnostics.
 * Messages are sanitized before storage; raw SMS bodies and secrets are never persisted.
 */
object PayHookDiagnosticsLogger {
    private const val TAG = "PayHookDiagnostics"
    private const val MAX_EVENTS = 80

    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticEvent>(MAX_EVENTS + 1)

    @Volatile
    var verboseEnabled: Boolean = false

    @Volatile
    var lastCaptureAtMillis: Long? = null
        private set

    @Volatile
    var lastDeliveryAtMillis: Long? = null
        private set

    @Volatile
    var lastSyncAtMillis: Long? = null
        private set

    fun log(
        severity: DiagnosticSeverity,
        category: String,
        message: String,
        correlationId: String? = null,
        timestampMillis: Long = System.currentTimeMillis(),
    ) {
        if ((severity == DiagnosticSeverity.DEBUG) && !verboseEnabled) {
            return
        }
        val safeMessage = SecurityRedactor.redactSensitiveData(message, maxLength = 160)
        val safeCategory = category.trim().ifEmpty { "SYSTEM" }.take(24)
        val safeCorrelation = correlationId?.trim()?.takeIf { it.isNotEmpty() }?.take(36)
        val entry = DiagnosticEvent(
            timestampMillis = timestampMillis,
            severity = severity,
            category = safeCategory,
            correlationId = safeCorrelation,
            message = safeMessage,
        )

        synchronized(lock) {
            when {
                (safeCategory == "CAPTURE") &&
                    (severity != DiagnosticSeverity.WARNING) &&
                    (severity != DiagnosticSeverity.ERROR) -> lastCaptureAtMillis = timestampMillis
                (safeCategory == "DELIVERY") && (severity == DiagnosticSeverity.INFO) ->
                    lastDeliveryAtMillis = timestampMillis
                (safeCategory == "SYNC") && (severity == DiagnosticSeverity.INFO) ->
                    lastSyncAtMillis = timestampMillis
            }

            if (buffer.size >= MAX_EVENTS) {
                buffer.removeLast()
            }
            buffer.addFirst(entry)
        }

        try {
            when (severity) {
                DiagnosticSeverity.DEBUG -> Log.d(TAG, "[$safeCategory] $safeMessage")
                DiagnosticSeverity.INFO -> Log.i(TAG, "[$safeCategory] $safeMessage")
                DiagnosticSeverity.WARNING -> Log.w(TAG, "[$safeCategory] $safeMessage")
                DiagnosticSeverity.ERROR -> Log.e(TAG, "[$safeCategory] $safeMessage")
            }
        } catch (_: RuntimeException) {
            // Safe fallback when executing in plain JVM unit tests without android.util.Log stubbing.
        }
    }

    fun getRecentEvents(): List<DiagnosticEvent> {
        synchronized(lock) {
            return buffer.toList()
        }
    }

    fun clear() {
        synchronized(lock) {
            buffer.clear()
            lastCaptureAtMillis = null
            lastDeliveryAtMillis = null
            lastSyncAtMillis = null
        }
    }
}
