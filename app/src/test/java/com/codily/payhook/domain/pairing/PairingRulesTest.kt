package com.codily.payhook.domain.pairing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairingRulesTest {

    @Test
    fun `pairing codec generates valid 130 bit tokens hashes and parses uris`() {
        val token = PairingTokenCodec.generatePairingToken()
        assertTrue(token.startsWith("PHK-"))
        assertEquals(30, token.length)

        val hash1 = PairingTokenCodec.hashPairingToken(token)
        val hash2 = PairingTokenCodec.hashPairingToken(token.lowercase())
        assertNotNull(hash1)
        assertEquals(64, hash1?.length)
        assertEquals(hash1, hash2)

        val uri = PairingTokenCodec.buildPairingUri(token, ownerUid = "owner-123")
        val parsed = PairingTokenCodec.parsePairingPayload(uri)
        val expected = PairingPayload(token = token, ownerUid = "owner-123")
        assertEquals(expected, parsed)
        assertEquals(token, PairingTokenCodec.parsePairingCode(uri))

        assertNull(PairingTokenCodec.parsePairingPayload("https://malicious.site/?token=$token"))
    }

    @Test
    fun `invitation rules accept active claim and reject expired revoked or self claims`() {
        val base = InvitationClaimSnapshot(
            tokenHash = "a".repeat(64),
            ownerUid = "owner-1",
            deviceId = "dev-2",
            deviceName = "Counter 2",
            role = "RELAY",
            status = "ACTIVE",
            createdAt = 1_000L,
            expiresAt = 301_000L,
            claimedBy = null,
        )

        val proceed = PairingInvitationRules.evaluateClaim(base, claimerUid = "anon-2", nowMillis = 10_000L)
        assertTrue(proceed is InvitationClaimDecision.ProceedToClaim)

        val sameClaimer = PairingInvitationRules.evaluateClaim(
            base.copy(status = "CLAIMED", claimedBy = "anon-2"),
            claimerUid = "anon-2",
            nowMillis = 10_000L,
        )
        assertTrue(sameClaimer is InvitationClaimDecision.AlreadyClaimedByCaller)

        assertTrue(
            PairingInvitationRules.evaluateClaim(base, claimerUid = "owner-1", nowMillis = 10_000L)
                is InvitationClaimDecision.Rejected,
        )
        assertTrue(
            PairingInvitationRules.evaluateClaim(
                base.copy(status = "REVOKED"),
                claimerUid = "anon-2",
                nowMillis = 10_000L,
            ) is InvitationClaimDecision.Rejected,
        )
        assertTrue(
            PairingInvitationRules.evaluateClaim(
                base,
                claimerUid = "anon-2",
                nowMillis = 302_000L,
            ) is InvitationClaimDecision.Rejected,
        )
    }
}
