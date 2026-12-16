package com.codily.payhook

import android.graphics.Bitmap
import android.graphics.Color
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import java.net.URI
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale

data class PairingPayload(
    val token: String,
    val ownerUid: String? = null,
)

data class InvitationClaimSnapshot(
    val tokenHash: String,
    val ownerUid: String,
    val deviceId: String,
    val deviceName: String,
    val role: String,
    val status: String,
    val createdAt: Long,
    val expiresAt: Long,
    val claimedBy: String?,
)

sealed interface InvitationClaimDecision {
    data class ProceedToClaim(val snapshot: InvitationClaimSnapshot) : InvitationClaimDecision
    data class AlreadyClaimedByCaller(val snapshot: InvitationClaimSnapshot) : InvitationClaimDecision
    data class Rejected(val reason: String) : InvitationClaimDecision
}

object PairingInvitationRules {
    const val INVITATION_TTL_MS = 5 * 60 * 1000L

    fun evaluateClaim(
        snapshot: InvitationClaimSnapshot,
        claimerUid: String,
        nowMillis: Long,
    ): InvitationClaimDecision {
        if (claimerUid.isBlank()) {
            return InvitationClaimDecision.Rejected("Authentication required before claiming an invitation")
        }
        if (snapshot.ownerUid == claimerUid) {
            return InvitationClaimDecision.Rejected("Owner device already manages this ecosystem")
        }
        if (snapshot.role != "RELAY" && snapshot.role != "VIEWER") {
            return InvitationClaimDecision.Rejected("Invalid invitation role")
        }
        if (snapshot.status == "REVOKED") {
            return InvitationClaimDecision.Rejected("This invitation was revoked by the owner")
        }
        if (snapshot.status == "CLAIMED") {
            return if (snapshot.claimedBy == claimerUid) {
                InvitationClaimDecision.AlreadyClaimedByCaller(snapshot)
            } else {
                InvitationClaimDecision.Rejected("This invitation has already been claimed")
            }
        }
        if (snapshot.status != "ACTIVE") {
            return InvitationClaimDecision.Rejected("This invitation is no longer active")
        }
        if (snapshot.expiresAt < nowMillis) {
            return InvitationClaimDecision.Rejected("This invitation has expired; ask the owner for a new code")
        }
        return InvitationClaimDecision.ProceedToClaim(snapshot)
    }
}

object PairingQrHelper {

    private const val TOKEN_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private const val TOKEN_BODY_LEN = 26 // 26 * 5 = 130 bits >= 128 bits
    private val secureRandom = SecureRandom()

    fun generatePairingToken(): String {
        val sb = StringBuilder(4 + TOKEN_BODY_LEN)
        sb.append("PHK-")
        repeat(TOKEN_BODY_LEN) {
            sb.append(TOKEN_ALPHABET[secureRandom.nextInt(TOKEN_ALPHABET.length)])
        }
        return sb.toString()
    }

    fun hashPairingToken(rawInput: String?): String? {
        val normalized = Formatters.normalizePairingToken(rawInput) ?: return null
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(normalized.toByteArray(Charsets.UTF_8))
        return buildString(digest.size * 2) {
            for (b in digest) {
                val hex = (b.toInt() and 0xFF).toString(16)
                if (hex.length == 1) append('0')
                append(hex)
            }
        }
    }

    fun buildPairingUri(token: String, ownerUid: String? = null): String {
        val normalized = Formatters.normalizePairingToken(token) ?: token.trim()
        val cleanOwner = ownerUid?.trim()?.takeIf { it.isNotEmpty() }
        return if (cleanOwner != null) {
            val encodedOwner = URLEncoder.encode(cleanOwner, "UTF-8")
            "payhook://pair?owner=$encodedOwner&token=$normalized"
        } else {
            "payhook://pair?token=$normalized"
        }
    }

    fun parsePairingPayload(rawPayload: String?): PairingPayload? {
        val trimmed = rawPayload?.trim().orEmpty()
        if (trimmed.isEmpty()) return null

        if (trimmed.startsWith("payhook://", ignoreCase = true)) {
            return try {
                val uri = URI(trimmed)
                if (!uri.host.equals("pair", ignoreCase = true)) return null
                val query = uri.rawQuery ?: return null
                var token: String? = null
                var ownerUid: String? = null
                for (pair in query.split('&')) {
                    val idx = pair.indexOf('=')
                    if (idx <= 0) continue
                    val key = URLDecoder.decode(pair.substring(0, idx), "UTF-8").lowercase(Locale.ROOT)
                    val value = URLDecoder.decode(pair.substring(idx + 1), "UTF-8")
                    when (key) {
                        "token", "code" -> token = Formatters.normalizePairingToken(value)
                        "owner", "owneruid" -> ownerUid = value.trim().takeIf { it.isNotEmpty() }
                    }
                }
                val resolvedToken = token ?: return null
                PairingPayload(token = resolvedToken, ownerUid = ownerUid)
            } catch (_: Exception) {
                null
            }
        }

        if (trimmed.contains("://")) return null
        val normalized = Formatters.normalizePairingToken(trimmed) ?: return null
        return PairingPayload(token = normalized, ownerUid = null)
    }

    fun parsePairingCode(rawPayload: String?): String? {
        return parsePairingPayload(rawPayload)?.token
    }

    fun generateQrBitmap(content: String, sizePx: Int = 420): Bitmap? {
        if (content.isBlank() || sizePx <= 0) return null
        return try {
            val hints = mapOf(EncodeHintType.MARGIN to 1)
            val matrix = QRCodeWriter().encode(content, BarcodeFormat.QR_CODE, sizePx, sizePx, hints)
            val pixels = IntArray(sizePx * sizePx)
            for (y in 0 until sizePx) {
                val offset = y * sizePx
                for (x in 0 until sizePx) {
                    pixels[offset + x] = if (matrix[x, y]) Color.BLACK else Color.WHITE
                }
            }
            Bitmap.createBitmap(pixels, sizePx, sizePx, Bitmap.Config.ARGB_8888)
        } catch (_: Exception) {
            null
        }
    }
}
