package com.codily.payhook.core.sharing

import android.content.Context
import android.net.Uri
import androidx.core.content.FileProvider
import com.codily.payhook.domain.model.TransactionRecord
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit
import java.util.Locale

object TransactionLogExporter {

    private const val EXPORTS_DIR = "exports"
    private const val STALE_EXPORT_MAX_AGE_MS = 60 * 60 * 1000L
    private val FILE_TS_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyyMMdd_HHmmss", Locale.US)

    fun writeExportFile(
        context: Context,
        transactions: List<TransactionRecord>,
        asCsv: Boolean,
    ): Uri {
        val exportsDir = File(context.cacheDir, EXPORTS_DIR).apply { mkdirs() }
        pruneOldExportFiles(exportsDir)

        val timestamp = Instant.now().atZone(ZoneId.systemDefault()).format(FILE_TS_FORMATTER)
        val ext = if (asCsv) "csv" else "json"
        val file = File(exportsDir, "payhook_transactions_$timestamp.$ext")
        val content = if (asCsv) toCsv(transactions) else toJsonArrayString(transactions)
        file.writeText(content, Charsets.UTF_8)

        return FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            file,
        )
    }

    internal fun toCsv(transactions: List<TransactionRecord>): String {
        val sb = StringBuilder(transactions.size * 128)
        sb.appendLine(
            "id,transaction_timestamp_iso,source_app,amount,currency,sender_name,utr,upi_reference,capture_status,sync_status,device_name",
        )
        for (tx in transactions) {
            val timestampIso = Instant.ofEpochMilli(tx.transactionTimestamp)
                .truncatedTo(ChronoUnit.SECONDS)
                .toString()
            val amountStr = tx.amount?.let { "%.2f".format(Locale.US, it) }.orEmpty()
            val cells = listOf(
                csvCell(tx.id),
                timestampIso,
                csvCell(tx.sourceApp),
                amountStr,
                csvCell(tx.currency.ifBlank { "INR" }),
                csvCell(tx.senderName.orEmpty()),
                csvCell(tx.utr.orEmpty()),
                csvCell(tx.upiReference.orEmpty()),
                csvCell(tx.captureStatus),
                csvCell(tx.syncStatus),
                csvCell(tx.deviceName.orEmpty()),
            )
            sb.appendLine(cells.joinToString(","))
        }
        return sb.toString()
    }

    internal fun toJsonArrayString(transactions: List<TransactionRecord>): String {
        val sb = StringBuilder(transactions.size * 192)
        sb.append("[\n")
        for (i in transactions.indices) {
            val tx = transactions[i]
            val timestampIso = Instant.ofEpochMilli(tx.transactionTimestamp)
                .truncatedTo(ChronoUnit.SECONDS)
                .toString()
            sb.append("  {")
            sb.append("\"id\":").append(jsonString(tx.id)).append(',')
            sb.append("\"transaction_timestamp\":").append(jsonString(timestampIso)).append(',')
            sb.append("\"source_app\":").append(jsonString(tx.sourceApp)).append(',')
            sb.append("\"amount\":").append(tx.amount?.let { "%.2f".format(Locale.US, it) } ?: "null").append(',')
            sb.append("\"currency\":").append(jsonString(tx.currency.ifBlank { "INR" })).append(',')
            sb.append("\"sender_name\":").append(tx.senderName?.let(::jsonString) ?: "null").append(',')
            sb.append("\"utr\":").append(tx.utr?.let(::jsonString) ?: "null").append(',')
            sb.append("\"upi_reference\":").append(tx.upiReference?.let(::jsonString) ?: "null").append(',')
            sb.append("\"capture_status\":").append(jsonString(tx.captureStatus)).append(',')
            sb.append("\"sync_status\":").append(jsonString(tx.syncStatus)).append(',')
            sb.append("\"device_name\":").append(tx.deviceName?.let(::jsonString) ?: "null")
            sb.append('}')
            if (i < transactions.lastIndex) sb.append(',')
            sb.append('\n')
        }
        sb.append(']')
        return sb.toString()
    }

    private fun csvCell(raw: String): String {
        val sanitized = neutralizeFormulaInjection(raw)
        val needsQuoting = sanitized.any { (it == ',') || (it == '"') || (it == '\n') || (it == '\r') }
        return if (needsQuoting) {
            "\"${sanitized.replace("\"", "\"\"")}\""
        } else {
            sanitized
        }
    }

    private fun neutralizeFormulaInjection(raw: String): String {
        if (raw.isEmpty()) return raw
        val first = raw[0]
        val firstNonWs = raw.trimStart().firstOrNull()
        val dangerousLead = (first == '=') || (first == '+') || (first == '-') ||
            (first == '@') || (first == '\t') || (first == '\r')
        val dangerousTrimmed = (firstNonWs != null) &&
            ((firstNonWs == '=') || (firstNonWs == '+') || (firstNonWs == '-') || (firstNonWs == '@'))
        return if (dangerousLead || dangerousTrimmed) {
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
            if (file.isFile && (file.lastModified() < cutoff)) {
                file.delete()
            }
        }
    }
}
