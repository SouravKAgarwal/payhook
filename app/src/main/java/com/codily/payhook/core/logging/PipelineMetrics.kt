package com.codily.payhook.core.logging

import android.os.SystemClock
import java.util.EnumMap
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.ceil

enum class PipelineStage {
    CALLBACK_RECEIVED,
    PARSED,
    PARSE_REJECTED,
    DEDUP_DECISION,
    LOCAL_COMMITTED,
    OUTBOX_QUEUED,
    PUBLISH_STARTED,
    FIREBASE_ACKED,
    FIREBASE_FAILED,
    RECEIVER_RECEIVED,
    RECEIVER_APPLIED,
    ALERT_DISPATCHED,
    UI_UPDATED,
}

enum class LatencyMetric(val label: String) {
    CAPTURE_TO_LOCAL_COMMIT("capture_to_local_commit_ms"),
    LOCAL_COMMIT_TO_PUBLISH_START("commit_to_publish_start_ms"),
    PUBLISH_START_TO_ACK("publish_start_to_ack_ms"),
    CAPTURE_TO_FIREBASE_ACK("capture_to_firebase_ack_ms"),
    CAPTURE_TO_ALERT("capture_to_alert_ms"),
    RECEIVER_TO_UI("receiver_to_ui_ms"),
    CROSS_DEVICE_ESTIMATED("cross_device_estimated_ms"),
}

data class LatencyPercentiles(
    val sampleCount: Int,
    val p50Ms: Double,
    val p95Ms: Double,
    val p99Ms: Double,
    val minMs: Double,
    val maxMs: Double,
)

data class PipelineDiagnosticsSnapshot(
    val stageCounts: Map<PipelineStage, Long>,
    val failureRates: Map<String, Double>,
    val latencies: Map<LatencyMetric, LatencyPercentiles>,
    val rejectionReasons: Map<String, Long>,
    val serverTimeOffsetMs: Long,
)

/**
 * Privacy-preserving, bounded, monotonic-clock pipeline telemetry for capture, outbox sync,
 * receiver delivery, alert dispatch, and UI updates. Never records PII or raw payloads.
 */
object PipelineMetrics {
    private const val MAX_SAMPLES_PER_METRIC = 512

    private val lock = Any()
    private val stageCounts = EnumMap<PipelineStage, Long>(PipelineStage::class.java)
    private val rejectionReasons = LinkedHashMap<String, Long>()
    private val latencySamples = EnumMap<LatencyMetric, DoubleArray>(LatencyMetric::class.java)
    private val latencyWriteIndex = EnumMap<LatencyMetric, Int>(LatencyMetric::class.java)
    private val latencyCounts = EnumMap<LatencyMetric, Int>(LatencyMetric::class.java)
    private val captureStartNanosByTxId = LinkedHashMap<String, Long>(64)
    private val serverOffsetMs = AtomicLong(0L)

    @Volatile
    internal var clockNanosProvider: () -> Long = { defaultMonotonicNanos() }

    private fun defaultMonotonicNanos(): Long {
        return try {
            SystemClock.elapsedRealtimeNanos()
        } catch (_: RuntimeException) {
            System.nanoTime()
        }
    }

    fun monotonicNanos(): Long = clockNanosProvider()

    fun markCaptureStart(txId: String, startNanos: Long) {
        synchronized(lock) {
            if (captureStartNanosByTxId.size >= MAX_SAMPLES_PER_METRIC) {
                val iter = captureStartNanosByTxId.entries.iterator()
                if (iter.hasNext()) {
                    iter.next()
                    iter.remove()
                }
            }
            captureStartNanosByTxId[txId] = startNanos
        }
    }

    fun recordCaptureToAck(txId: String, endNanos: Long = monotonicNanos()) {
        val startNanos = synchronized(lock) { captureStartNanosByTxId.remove(txId) } ?: return
        recordDurationNanos(LatencyMetric.CAPTURE_TO_FIREBASE_ACK, endNanos - startNanos)
    }

    fun clearCaptureStart(txId: String) {
        synchronized(lock) {
            captureStartNanosByTxId.remove(txId)
        }
    }

    fun updateServerTimeOffsetMs(offsetMs: Long) {
        serverOffsetMs.set(offsetMs)
    }

    fun getServerTimeOffsetMs(): Long = serverOffsetMs.get()

    fun recordStage(stage: PipelineStage, reason: String? = null) {
        synchronized(lock) {
            stageCounts[stage] = (stageCounts[stage] ?: 0L) + 1L
            if (!reason.isNullOrBlank()) {
                val safeReason = reason.trim().take(40)
                rejectionReasons[safeReason] = (rejectionReasons[safeReason] ?: 0L) + 1L
            }
        }
    }

    fun recordDurationNanos(metric: LatencyMetric, durationNanos: Long) {
        if (durationNanos < 0L) return
        recordDurationMs(metric, durationNanos.toDouble() / 1_000_000.0)
    }

    fun recordDurationMs(metric: LatencyMetric, durationMs: Double) {
        if (!durationMs.isFinite() || durationMs < 0.0) return
        synchronized(lock) {
            val ring = latencySamples.getOrPut(metric) { DoubleArray(MAX_SAMPLES_PER_METRIC) }
            val idx = latencyWriteIndex[metric] ?: 0
            ring[idx] = durationMs
            latencyWriteIndex[metric] = (idx + 1) % MAX_SAMPLES_PER_METRIC
            val count = (latencyCounts[metric] ?: 0)
            if (count < MAX_SAMPLES_PER_METRIC) {
                latencyCounts[metric] = count + 1
            }
        }
    }

    /**
     * Records estimated cross-device delivery latency using the receiver's Firebase RTDB
     * `.info/serverTimeOffset` to correct receiver wall-clock skew relative to Firebase server time.
     * Note: sender `createdAt` comes from device wall clock (`postTime`), so residual sender clock
     * drift cannot be eliminated without adding extra remote payload fields.
     */
    fun recordCrossDeviceDeliveryLatency(
        senderCreatedAtWallMs: Long,
        receiverWallNowMs: Long = System.currentTimeMillis(),
    ) {
        if (senderCreatedAtWallMs <= 0L) return
        val adjustedReceiverMs = receiverWallNowMs + serverOffsetMs.get()
        val deltaMs = (adjustedReceiverMs - senderCreatedAtWallMs).toDouble()
        if (deltaMs >= 0.0 && deltaMs <= 3_600_000.0) {
            recordDurationMs(LatencyMetric.CROSS_DEVICE_ESTIMATED, deltaMs)
        }
    }

    fun snapshot(): PipelineDiagnosticsSnapshot {
        synchronized(lock) {
            val countsCopy = LinkedHashMap<PipelineStage, Long>()
            for ((k, v) in stageCounts) countsCopy[k] = v

            val reasonsCopy = LinkedHashMap<String, Long>(rejectionReasons)

            val latenciesCopy = LinkedHashMap<LatencyMetric, LatencyPercentiles>()
            for ((metric, ring) in latencySamples) {
                val count = latencyCounts[metric] ?: 0
                if (count <= 0) continue
                val values = DoubleArray(count) { i -> ring[i] }
                values.sort()
                latenciesCopy[metric] = LatencyPercentiles(
                    sampleCount = count,
                    p50Ms = percentile(values, 50.0),
                    p95Ms = percentile(values, 95.0),
                    p99Ms = percentile(values, 99.0),
                    minMs = values.first(),
                    maxMs = values.last(),
                )
            }

            val publishTotal = (countsCopy[PipelineStage.FIREBASE_ACKED] ?: 0L) +
                (countsCopy[PipelineStage.FIREBASE_FAILED] ?: 0L)
            val publishFailRate = if (publishTotal > 0L) {
                (countsCopy[PipelineStage.FIREBASE_FAILED] ?: 0L).toDouble() / publishTotal.toDouble()
            } else {
                0.0
            }

            val parseTotal = (countsCopy[PipelineStage.PARSED] ?: 0L) +
                (countsCopy[PipelineStage.PARSE_REJECTED] ?: 0L)
            val parseRejectRate = if (parseTotal > 0L) {
                (countsCopy[PipelineStage.PARSE_REJECTED] ?: 0L).toDouble() / parseTotal.toDouble()
            } else {
                0.0
            }

            return PipelineDiagnosticsSnapshot(
                stageCounts = countsCopy,
                failureRates = mapOf(
                    "firebase_publish_failure_rate" to publishFailRate,
                    "parse_rejection_rate" to parseRejectRate,
                ),
                latencies = latenciesCopy,
                rejectionReasons = reasonsCopy,
                serverTimeOffsetMs = serverOffsetMs.get(),
            )
        }
    }

    fun reset() {
        synchronized(lock) {
            stageCounts.clear()
            rejectionReasons.clear()
            latencySamples.clear()
            latencyWriteIndex.clear()
            latencyCounts.clear()
            captureStartNanosByTxId.clear()
            serverOffsetMs.set(0L)
            clockNanosProvider = { defaultMonotonicNanos() }
        }
    }

    private fun percentile(sorted: DoubleArray, p: Double): Double {
        if (sorted.isEmpty()) return 0.0
        if (sorted.size == 1) return sorted[0]
        val rank = ceil((p / 100.0) * sorted.size).toInt().coerceIn(1, sorted.size)
        return sorted[rank - 1]
    }
}
