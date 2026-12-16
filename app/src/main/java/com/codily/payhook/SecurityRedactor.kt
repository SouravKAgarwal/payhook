package com.codily.payhook

/**
 * Redacts sensitive URLs, credentials, pairing tokens, and HMAC secrets
 * before strings are written to Android logs, SQLite `last_error`, or exported diagnostics.
 */
object SecurityRedactor {
    private val URL_REGEX = Regex("""(https?://)([^/\s"'<>]+)([^\s"'<>]*)""", RegexOption.IGNORE_CASE)
    private val PAIRING_TOKEN_REGEX = Regex("""\bPHK-[A-Z0-9-]{4,}\b""", RegexOption.IGNORE_CASE)
    private val BEARER_REGEX = Regex("""\bBearer\s+[A-Za-z0-9._\-+=]+""", RegexOption.IGNORE_CASE)
    private val SECRET_PREFIX_REGEX = Regex("""\bwhsec_[A-Za-z0-9._\-]+""", RegexOption.IGNORE_CASE)

    fun redactSensitiveData(input: String?, maxLength: Int = 200): String {
        val raw = input?.trim().orEmpty()
        if (raw.isEmpty()) return ""

        var sanitized = URL_REGEX.replace(raw) { match ->
            val scheme = match.groupValues[1]
            val authority = match.groupValues[2]
            val hostOnly = authority.substringAfter('@')
            val pathOrQuery = match.groupValues[3]
            if (pathOrQuery.isNotEmpty() && pathOrQuery != "/") {
                "$scheme$hostOnly/***"
            } else {
                "$scheme$hostOnly"
            }
        }
        sanitized = PAIRING_TOKEN_REGEX.replace(sanitized, "PHK-***")
        sanitized = BEARER_REGEX.replace(sanitized, "Bearer [REDACTED]")
        sanitized = SECRET_PREFIX_REGEX.replace(sanitized, "[REDACTED_SECRET]")

        return if (sanitized.length > maxLength) {
            sanitized.take(maxLength - 3) + "..."
        } else {
            sanitized
        }
    }

    fun sanitizeThrowableMessage(error: Throwable?, fallback: String = "Unexpected error"): String {
        if (error == null) return fallback
        val sanitized = redactSensitiveData(error.message)
        return sanitized.ifEmpty { error.javaClass.simpleName.ifEmpty { fallback } }
    }
}
