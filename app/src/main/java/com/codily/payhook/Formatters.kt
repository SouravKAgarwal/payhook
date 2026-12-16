package com.codily.payhook

import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.text.SimpleDateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Date
import java.util.Locale

object Formatters {
    private val amountSymbols = DecimalFormatSymbols(Locale.US)

    fun formatAmount(amount: Double): String {
        return DecimalFormat("#,##0.00", amountSymbols).format(amount)
    }

    fun formatAmountMinor(amountMinor: Long): String {
        val bd = BigDecimal.valueOf(amountMinor, 2)
        return DecimalFormat("#,##0.00", amountSymbols).format(bd)
    }

    fun formatTime(epochMillis: Long): String {
        return SimpleDateFormat("hh:mm a", Locale.getDefault()).format(Date(epochMillis))
    }

    fun formatDateTime(epochMillis: Long): String {
        return SimpleDateFormat("dd MMM yyyy, hh:mm a", Locale.getDefault()).format(Date(epochMillis))
    }

    fun formatShortDateTime(epochMillis: Long): String {
        return SimpleDateFormat("dd MMM, hh:mm a", Locale.getDefault()).format(Date(epochMillis))
    }

    fun formatDateHeader(date: LocalDate): String {
        return date.format(DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.getDefault()))
    }

    fun toLocalDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate {
        return Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
    }

    fun startOfTodayMillis(zone: ZoneId = ZoneId.systemDefault()): Long {
        return LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    // Unambiguous 32-character Base32 alphabet (5 bits/char; excludes I, O, 0, 1).
    private const val PAIRING_TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val MIN_PAIRING_TOKEN_BODY_LEN = 26 // 26 * 5 = 130 bits (>= 128 bits)
    private const val MAX_PAIRING_TOKEN_BODY_LEN = 40

    /**
     * Normalizes user-entered or QR-scanned pairing tokens into canonical `PHK-<BODY>`.
     * Rejects URLs, ambiguous characters, and legacy weak tokens (< 128 bits entropy).
     */
    fun normalizePairingToken(rawInput: String?): String? {
        val trimmed = rawInput?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (trimmed.isEmpty() || trimmed.contains("://") || trimmed.contains('/')) return null
        val cleaned = trimmed
            .removePrefix("PHK-")
            .removePrefix("PHK")
            .replace(Regex("""[\s-]"""), "")
        if (cleaned.length !in MIN_PAIRING_TOKEN_BODY_LEN..MAX_PAIRING_TOKEN_BODY_LEN) {
            return null
        }
        if (!cleaned.all { it in PAIRING_TOKEN_ALPHABET }) {
            return null
        }
        return "PHK-$cleaned"
    }

    fun normalizePairingCode(rawInput: String?): String? = normalizePairingToken(rawInput)

    fun formatPairingTokenForDisplay(rawToken: String): String {
        val normalized = normalizePairingToken(rawToken) ?: return rawToken.trim()
        val body = normalized.removePrefix("PHK-")
        return "PHK-${body.chunked(4).joinToString("-")}"
    }
}
