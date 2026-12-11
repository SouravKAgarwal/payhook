package com.codily.payhook

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.Date
import java.util.Locale

object TransactionLogExporter {

    private const val EXPORTS_DIR = "exports"
    private const val STALE_EXPORT_MAX_AGE_MS = 60 * 60 * 1000L

    fun writeExportFile(
        context: Context,
        transactions: List<TransactionRecord>,
        asCsv: Boolean,
    ): Uri {
        val exportsDir = File(context.cacheDir, EXPORTS_DIR).apply { mkdirs() }
        pruneOldExportFiles(exportsDir)

        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val ext = if (asCsv) "csv" else "json"
        val file = File(exportsDir, "payhook_transactions_$timestamp.$ext")
        val content = if (asCsv) toCsv(transactions) else toJsonArrayString(transactions)
        file.writeText(content, Charsets.UTF_8)

        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file
        )
    }

    internal fun toCsv(transactions: List<TransactionRecord>): String {
        val sb = StringBuilder()
        sb.appendLine(
            "id,created_at_iso,source_app,amount,currency,sender_name,upi_ref_number,status,matched_order,retry_count,last_error,device_name"
        )
        for (tx in transactions) {
            val createdIso = Instant.ofEpochMilli(tx.createdAt)
                .truncatedTo(ChronoUnit.SECONDS)
                .toString()
            val amountStr = tx.amount?.let { "%.2f".format(Locale.US, it) } ?: ""
            val cells = listOf(
                tx.id.toString(),
                createdIso,
                csvCell(tx.sourceApp),
                amountStr,
                "INR",
                csvCell(tx.senderName.orEmpty()),
                csvCell(tx.upiRefNumber.orEmpty()),
                csvCell(tx.status),
                csvCell(tx.matchedOrder.orEmpty()),
                tx.retryCount.toString(),
                csvCell(tx.lastError.orEmpty()),
                csvCell(tx.deviceName.orEmpty())
            )
            sb.appendLine(cells.joinToString(","))
        }
        return sb.toString()
    }

    internal fun toJsonArrayString(transactions: List<TransactionRecord>): String {
        val sb = StringBuilder()
        sb.append("[\n")
        for (i in transactions.indices) {
            val tx = transactions[i]
            val createdIso = Instant.ofEpochMilli(tx.createdAt)
                .truncatedTo(ChronoUnit.SECONDS)
                .toString()
            sb.append("  {")
            sb.append("\"id\":").append(tx.id).append(',')
            sb.append("\"created_at\":").append(jsonString(createdIso)).append(',')
            sb.append("\"source_app\":").append(jsonString(tx.sourceApp)).append(',')
            sb.append("\"amount\":").append(tx.amount?.let { "%.2f".format(Locale.US, it) } ?: "null").append(',')
            sb.append("\"currency\":\"INR\",")
            sb.append("\"sender_name\":").append(tx.senderName?.let(::jsonString) ?: "null").append(',')
            sb.append("\"upi_ref_number\":").append(tx.upiRefNumber?.let(::jsonString) ?: "null").append(',')
            sb.append("\"status\":").append(jsonString(tx.status)).append(',')
            sb.append("\"matched_order\":").append(tx.matchedOrder?.let(::jsonString) ?: "null").append(',')
            sb.append("\"retry_count\":").append(tx.retryCount).append(',')
            sb.append("\"last_error\":").append(tx.lastError?.let(::jsonString) ?: "null").append(',')
            sb.append("\"device_name\":").append(tx.deviceName?.let(::jsonString) ?: "null")
            sb.append("}")
            if (i < transactions.lastIndex) sb.append(',')
            sb.append('\n')
        }
        sb.append(']')
        return sb.toString()
    }

    private fun csvCell(raw: String): String {
        val sanitized = neutralizeFormulaInjection(raw)
        val needsQuoting = sanitized.any { it in charArrayOf(',', '"', '\n', '\r') }
        return if (needsQuoting) {
            "\"${sanitized.replace("\"", "\"\"")}\""
        } else {
            sanitized
        }
    }

    private fun neutralizeFormulaInjection(raw: String): String {
        if (raw.isEmpty()) return raw
        val trimmedStart = raw.trimStart()
        val firstNonWs = trimmedStart.firstOrNull()
        return if (raw[0] in charArrayOf('=', '+', '-', '@', '\t', '\r') ||
            (firstNonWs != null && firstNonWs in charArrayOf('=', '+', '-', '@'))
        ) {
            "'$raw"
        } else {
            raw
        }
    }

    private fun jsonString(raw: String): String {
        val sb = StringBuilder(raw.length + 4)
        sb.append('"')
        for (ch in raw) {
            when (ch) {
                '"' -> sb.append("\\\"")
                '\\' -> sb.append("\\\\")
                '\b' -> sb.append("\\b")
                '\u000C' -> sb.append("\\f")
                '\n' -> sb.append("\\n")
                '\r' -> sb.append("\\r")
                '\t' -> sb.append("\\t")
                else -> {
                    if (ch.code < 0x20) {
                        sb.append("\\u%04x".format(ch.code))
                    } else {
                        sb.append(ch)
                    }
                }
            }
        }
        sb.append('"')
        return sb.toString()
    }

    private fun pruneOldExportFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - STALE_EXPORT_MAX_AGE_MS
        dir.listFiles()?.forEach { file ->
            if (file.isFile && file.lastModified() < cutoff) {
                file.delete()
            }
        }
    }
}
