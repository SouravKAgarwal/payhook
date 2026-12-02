package com.codily.paymentwebhook

import java.net.URI
import java.net.URLDecoder

data class ImportedWebhookConfig(
    val url: String,
    val secret: String?,
    val heartbeatUrl: String? = null,
)

object ConfigQrParser {

    /**
     * Parses QR payloads in any of these formats:
     * 1) JSON: {"url":"https://...","secret":"...","heartbeat_url":"https://..."}
     *    (also supports webhook_url / webhookUrl, webhook_secret / webhookSecret / secretKey)
     * 2) Deep-link URI: payhook://config?url=https%3A%2F%2F...&secret=...&heartbeat_url=...
     * 3) Bare HTTPS URL: https://yourdomain.com/api/webhooks/paytm
     */
    fun parse(rawPayload: String?): ImportedWebhookConfig? {
        val trimmed = rawPayload?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("{")) {
            return parseJson(trimmed)
        }

        if (trimmed.startsWith("payhook://", ignoreCase = true)) {
            return parseConfigUri(trimmed)
        }

        if (WebhookSender.isValidWebhookUrl(trimmed)) {
            return ImportedWebhookConfig(url = trimmed, secret = null)
        }

        return null
    }

    private fun parseJson(json: String): ImportedWebhookConfig? {
        val url = extractJsonString(json, listOf("url", "webhook_url", "webhookUrl"))
            ?.trim()
            ?.takeIf { WebhookSender.isValidWebhookUrl(it) }
            ?: return null

        val secret = extractJsonString(
            json,
            listOf("secret", "webhook_secret", "webhookSecret", "secretKey", "PAYTM_WEBHOOK_SECRET")
        )?.trim()?.ifEmpty { null }

        val heartbeatUrl = extractJsonString(
            json,
            listOf("heartbeat_url", "heartbeatUrl")
        )?.trim()?.takeIf { WebhookSender.isValidWebhookUrl(it) }

        return ImportedWebhookConfig(
            url = url,
            secret = secret,
            heartbeatUrl = heartbeatUrl
        )
    }

    private fun parseConfigUri(rawUri: String): ImportedWebhookConfig? {
        return try {
            val uri = URI(rawUri)
            val query = uri.rawQuery ?: return null
            val params = LinkedHashMap<String, String>()
            for (pair in query.split('&')) {
                val idx = pair.indexOf('=')
                if (idx <= 0) continue
                val key = URLDecoder.decode(pair.substring(0, idx), "UTF-8")
                val value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                params[key] = value
            }

            val url = (params["url"] ?: params["webhook_url"] ?: params["webhookUrl"])
                ?.trim()
                ?.takeIf { WebhookSender.isValidWebhookUrl(it) }
                ?: return null

            val secret = (params["secret"] ?: params["webhook_secret"] ?: params["secretKey"])
                ?.trim()
                ?.ifEmpty { null }

            val heartbeatUrl = (params["heartbeat_url"] ?: params["heartbeatUrl"])
                ?.trim()
                ?.takeIf { WebhookSender.isValidWebhookUrl(it) }

            ImportedWebhookConfig(url = url, secret = secret, heartbeatUrl = heartbeatUrl)
        } catch (_: Exception) {
            null
        }
    }

    // Pure-Kotlin JSON string extractor so unit tests run on host JVM without android.jar mocks
    private fun extractJsonString(json: String, keys: List<String>): String? {
        for (key in keys) {
            val regex = Regex(""""${Regex.escape(key)}"\s*:\s*"((?:\\.|[^"\\])*)"""")
            val match = regex.find(json) ?: continue
            val rawVal = match.groupValues[1]
            return unescapeJsonString(rawVal)
        }
        return null
    }

    private fun unescapeJsonString(raw: String): String {
        val sb = StringBuilder(raw.length)
        var i = 0
        while (i < raw.length) {
            val ch = raw[i]
            if ((ch == '\\') && (i + 1 < raw.length)) {
                when (val next = raw[i + 1]) {
                    '"', '\\', '/' -> sb.append(next)
                    'n' -> sb.append('\n')
                    'r' -> sb.append('\r')
                    't' -> sb.append('\t')
                    else -> sb.append(next)
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }
}
