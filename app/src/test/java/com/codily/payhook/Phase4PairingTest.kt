package com.codily.payhook

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Phase4PairingTest {

    @Test
    fun `generated pairing tokens have at least 128 bits entropy and normalize consistently`() {
        val token1 = PairingQrHelper.generatePairingToken()
        val token2 = PairingQrHelper.generatePairingToken()

        assertNotEquals(token1, token2)
        assertTrue(token1.startsWith("PHK-"))
        val body = token1.removePrefix("PHK-")
        assertTrue("Expected >= 26 Base32 chars (130 bits), got ${body.length}", body.length >= 26)
        assertEquals(token1, Formatters.normalizePairingToken(token1))
        assertEquals(token1, Formatters.normalizePairingToken(" ${token1.lowercase()} "))
        assertEquals(token1, Formatters.normalizePairingToken(Formatters.formatPairingTokenForDisplay(token1)))
    }

    @Test
    fun `sha256 hash normalizes token whitespace hyphenation and case before hashing`() {
        val token = "PHK-ABCDEFGHJKLMNPQRSTUVWXYZ23"
        val formatted = Formatters.formatPairingTokenForDisplay(token).lowercase()
        val bodyOnly = token.removePrefix("PHK-")

        val hash1 = PairingQrHelper.hashPairingToken(token)
        val hash2 = PairingQrHelper.hashPairingToken(formatted)
        val hash3 = PairingQrHelper.hashPairingToken(bodyOnly)

        assertNotNull(hash1)
        assertEquals(64, hash1!!.length)
        assertTrue(hash1.all { it in '0'..'9' || it in 'a'..'f' })
        assertEquals(hash1, hash2)
        assertEquals(hash1, hash3)
        assertNull(PairingQrHelper.hashPairingToken("PHK-TOO-SHORT"))
    }

    @Test
    fun `pairing qr helper encodes and parses ownerUid and token cleanly`() {
        val token = "PHK-ABCDEFGHJKLMNPQRSTUVWXYZ23"
        val uriWithOwner = PairingQrHelper.buildPairingUri(token, ownerUid = "owner_abc_123")
        val parsed = PairingQrHelper.parsePairingPayload(uriWithOwner)

        assertNotNull(parsed)
        assertEquals(token, parsed!!.token)
        assertEquals("owner_abc_123", parsed.ownerUid)
        assertEquals(token, PairingQrHelper.parsePairingCode(uriWithOwner))

        val legacyUri = PairingQrHelper.buildPairingUri(token)
        val parsedLegacy = PairingQrHelper.parsePairingPayload(legacyUri)
        assertEquals(token, parsedLegacy?.token)
        assertNull(parsedLegacy?.ownerUid)

        assertNull(PairingQrHelper.parsePairingPayload("https://evil.example.com/pair?token=$token"))
        assertNull(PairingQrHelper.parsePairingPayload("payhook://pay?pa=merchant@upi"))
    }

    @Test
    fun `invitation claim evaluation enforces expiry one-time claim role bounds and same-uid resume`() {
        val now = 1_700_000_000_000L
        val valid = InvitationClaimSnapshot(
            tokenHash = "a".repeat(64),
            ownerUid = "owner-1",
            deviceId = "DEV-101",
            deviceName = "Front Counter",
            role = "RELAY",
            status = "ACTIVE",
            createdAt = now - 60_000L,
            expiresAt = now + 240_000L,
            claimedBy = null,
        )

        val ok = PairingInvitationRules.evaluateClaim(valid, claimerUid = "join-uid-1", nowMillis = now)
        assertTrue(ok is InvitationClaimDecision.ProceedToClaim)

        // Same user resuming after partial write succeeds idempotently
        val claimedSame = valid.copy(status = "CLAIMED", claimedBy = "join-uid-1")
        val resume = PairingInvitationRules.evaluateClaim(claimedSame, claimerUid = "join-uid-1", nowMillis = now + 5_000L)
        assertTrue(resume is InvitationClaimDecision.AlreadyClaimedByCaller)

        // Different user attempting claimed token fails
        val otherUser = PairingInvitationRules.evaluateClaim(claimedSame, claimerUid = "join-uid-2", nowMillis = now + 5_000L)
        assertTrue(otherUser is InvitationClaimDecision.Rejected)

        // Expired token fails
        val expired = valid.copy(expiresAt = now - 1_000L)
        val expiredDecision = PairingInvitationRules.evaluateClaim(expired, claimerUid = "join-uid-1", nowMillis = now)
        assertTrue(expiredDecision is InvitationClaimDecision.Rejected)

        // Revoked token fails even for same UID
        val revoked = claimedSame.copy(status = "REVOKED")
        val revokedDecision = PairingInvitationRules.evaluateClaim(revoked, claimerUid = "join-uid-1", nowMillis = now)
        assertTrue(revokedDecision is InvitationClaimDecision.Rejected)

        // Owner role in invitation cannot be claimed
        val ownerRole = valid.copy(role = "OWNER")
        val ownerRoleDecision = PairingInvitationRules.evaluateClaim(ownerRole, claimerUid = "join-uid-1", nowMillis = now)
        assertTrue(ownerRoleDecision is InvitationClaimDecision.Rejected)

        // Owner UID cannot join itself as a paired member
        val selfJoin = PairingInvitationRules.evaluateClaim(valid, claimerUid = "owner-1", nowMillis = now)
        assertTrue(selfJoin is InvitationClaimDecision.Rejected)
        assertFalse(ok == resume)
    }
}
