package com.codily.payhook.core.common

import java.math.BigDecimal
import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * Thread-safe amount, date/time, and pairing-token formatters using pre-allocated
 * [DateTimeFormatter] instances and precompiled regular expressions.
 */
object Formatters {
    private val AMOUNT_SYMBOLS = DecimalFormatSymbols(Locale.US)
    private val TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("hh:mm a", Locale.US)
    private val DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy, hh:mm a", Locale.US)
    private val SHORT_DATE_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM, hh:mm a", Locale.US)
    private val DATE_HEADER_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("dd MMM yyyy", Locale.US)

    private val PAIRING_SEPARATOR_REGEX = Regex("""[\s-]""")

    // Unambiguous 32-character Base32 alphabet (5 bits/char; excludes I, O, 0, 1).
    private const val PAIRING_TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val MIN_PAIRING_TOKEN_BODY_LEN = 26 // 26 * 5 = 130 bits (>= 128 bits)
    private const val MAX_PAIRING_TOKEN_BODY_LEN = 40

    fun formatAmount(amount: Double): String {
        return DecimalFormat("#,##0.00", AMOUNT_SYMBOLS).format(amount)
    }

    fun formatAmountMinor(amountMinor: Long): String {
        val bd = BigDecimal.valueOf(amountMinor, 2)
        return DecimalFormat("#,##0.00", AMOUNT_SYMBOLS).format(bd)
    }

    fun formatTime(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMillis)
            .atZone(zone)
            .format(TIME_FORMATTER.withLocale(Locale.getDefault()))
    }

    fun formatDateTime(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMillis)
            .atZone(zone)
            .format(DATE_TIME_FORMATTER.withLocale(Locale.getDefault()))
    }

    fun formatShortDateTime(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): String {
        return Instant.ofEpochMilli(epochMillis)
            .atZone(zone)
            .format(SHORT_DATE_TIME_FORMATTER.withLocale(Locale.getDefault()))
    }

    fun formatDateHeader(date: LocalDate): String {
        return date.format(DATE_HEADER_FORMATTER.withLocale(Locale.getDefault()))
    }

    fun formatRelativeDate(
        date: LocalDate,
        today: LocalDate = LocalDate.now(),
    ): String {
        return when (date) {
            today -> "Today"
            today.minusDays(1) -> "Yesterday"
            else -> formatDateHeader(date)
        }
    }

    fun formatRelativeDate(
        epochMillis: Long,
        zone: ZoneId = ZoneId.systemDefault(),
        today: LocalDate = LocalDate.now(zone),
    ): String {
        return formatRelativeDate(toLocalDate(epochMillis, zone), today)
    }

    fun toLocalDate(epochMillis: Long, zone: ZoneId = ZoneId.systemDefault()): LocalDate {
        return Instant.ofEpochMilli(epochMillis).atZone(zone).toLocalDate()
    }

    fun startOfTodayMillis(zone: ZoneId = ZoneId.systemDefault()): Long {
        return LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    /**
     * Normalizes user-entered or QR-scanned pairing tokens into canonical `PHK-<BODY>`.
     * Rejects URLs, ambiguous characters, and weak tokens (< 128 bits entropy).
     */
    fun normalizePairingToken(rawInput: String?): String? {
        val trimmed = rawInput?.trim()?.uppercase(Locale.ROOT).orEmpty()
        if (trimmed.isEmpty() || trimmed.contains("://") || trimmed.contains('/')) return null
        val cleaned = trimmed
            .removePrefix("PHK-")
            .removePrefix("PHK")
            .replace(PAIRING_SEPARATOR_REGEX, "")
        if (cleaned.length !in MIN_PAIRING_TOKEN_BODY_LEN..MAX_PAIRING_TOKEN_BODY_LEN) {
            return null
        }
        if (!cleaned.all { it in PAIRING_TOKEN_ALPHABET }) {
            return null
        }
        return "PHK-$cleaned"
    }

    fun formatPairingTokenForDisplay(rawToken: String): String {
        val normalized = normalizePairingToken(rawToken) ?: return rawToken.trim()
        val body = normalized.removePrefix("PHK-")
        return "PHK-${body.chunked(4).joinToString("-")}"
    }
}
