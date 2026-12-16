package com.codily.payhook.core.logging

import android.util.Log
import com.codily.payhook.SecurityRedactor
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
 * Bounded structured operational event logger for the Reliability & Diagnostics sheet.
 * All messages are sanitized before storage; raw SMS bodies, secrets, and auth headers
 * are never written to this buffer.
 */
object PayHookDiagnosticsLogger {
    private const val TAG = "PayHookDiagnostics"
    private const val MAX_EVENTS = 80

    private val lock = Any()
    private val buffer = ArrayDeque<DiagnosticEvent>(MAX_EVENTS + 1)

    private val _eventsFlow = MutableStateFlow<List<DiagnosticEvent>>(emptyList())
    val eventsFlow: StateFlow<List<DiagnosticEvent>> = _eventsFlow.asStateFlow()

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
            if (safeCategory == "CAPTURE" && severity != DiagnosticSeverity.WARNING && severity != DiagnosticSeverity.ERROR) {
                lastCaptureAtMillis = timestampMillis
            } else if (safeCategory == "DELIVERY" && severity == DiagnosticSeverity.INFO) {
                lastDeliveryAtMillis = timestampMillis
            } else if (safeCategory == "SYNC" && severity == DiagnosticSeverity.INFO) {
                lastSyncAtMillis = timestampMillis
            }

            if (buffer.size >= MAX_EVENTS) {
                buffer.removeLast()
            }
            buffer.addFirst(entry)
            _eventsFlow.value = buffer.toList()
        }

        try {
            when (severity) {
                DiagnosticSeverity.DEBUG -> Log.d(TAG, "[$safeCategory] $safeMessage")
                DiagnosticSeverity.INFO -> Log.i(TAG, "[$safeCategory] $safeMessage")
                DiagnosticSeverity.WARNING -> Log.w(TAG, "[$safeCategory] $safeMessage")
                DiagnosticSeverity.ERROR -> Log.e(TAG, "[$safeCategory] $safeMessage")
            }
        } catch (_: RuntimeException) {
            // Safe fallback when executing in plain JVM unit tests without android.util.Log stubbing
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
            _eventsFlow.value = emptyList()
        }
    }
}
