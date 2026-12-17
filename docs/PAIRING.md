# Device Pairing & Ecosystem Security

PayHook supports **instant device pairing** directly via Firebase Auth + RTDB without Cloud Functions.

## Invitation Specification

Implemented in `PairingQrHelper.kt` (`PairingInvitationRules`) and `FirebasePairingRepository.kt`:
- **Secret Generation:** `16` bytes (`128` bits raw / `130`-bit Base32 uppercase format) from `SecureRandom`, formatted cleanly (`PHK-XXXX-XXXX-XXXX-XXXX-XXXXXX`) — always high-entropy, normalized by stripping whitespace/hyphens and uppercasing.
- **Storage & Lookup:** Only the SHA-256 hex digest (`hashPairingToken`) is stored in Firebase RTDB (`ecosystems/{ownerUid}/invitations/{tokenHash}` and `invitation_lookup/{tokenHash}`). The plaintext secret travels strictly inside the QR URI (`payhook://pair?owner={ownerUid}&token={code}`) or manual pairing code.
- **Expiry:** Strictly `5 minutes` (`INVITATION_TTL_MS = 300_000L`), enforced both client-side and by RTDB `.validate` (`expiresAt <= createdAt + 300000`) and `.write` (`expiresAt >= now`).
- **Allowed Roles:** `RELAY` (capture & sync transactions + view shared feed) or `VIEWER` (read-only shared feed). `OWNER` can never be assigned via invitation.

## Instant Pairing & Idempotent Claim Flow

1. **Owner creates invitation (`FirebasePairingRepository.createPairingToken`):**
   - Generates a fresh `128+`-bit secret and computes `tokenHash = SHA-256(normalizedToken)`.
   - Atomically writes three paths in one RTDB `updateChildren`:
     - `ecosystems/{ownerUid}/invitations/{tokenHash}` (`status = "ACTIVE"`, `role`, `deviceId`, `expiresAt`)
     - `invitation_lookup/{tokenHash}` (`ownerUid`, `expiresAt`)
     - `ecosystems/{ownerUid}/devices/{deviceId}` (`status = "PENDING"`, `role`)
2. **Joining device claims invitation (`FirebasePairingRepository.claimPairingToken`):**
   - Signs in anonymously if needed (`FirebaseAuth.signInAnonymously()`).
   - Accepts either a scanned `payhook://pair?owner=...&token=...` QR URI or a manual pairing code (`normalizeToken` resolves `ownerUid` from `invitation_lookup/{tokenHash}`).
   - **Step A (Atomic claim transaction):** Executes `runTransaction` on `ecosystems/{ownerUid}/invitations/{tokenHash}` transition:
     - `ACTIVE` (unexpired, `claimedBy == null`) → `CLAIMED` (`claimedBy = auth.uid`, `claimedAt = ServerValue.TIMESTAMP`).
     - If already `CLAIMED` by **the same `auth.uid`** (e.g., network drop after claim), idempotently resumes to Step B.
     - If claimed by another UID, expired, or `REVOKED`, RTDB rejects the write (`Permission denied` / mapped error) and claiming aborts.
   - **Step B (Authorized membership & device write):** Writes `members/{auth.uid}` (`role` matching invitation, `invitationTokenHash`) and `devices/{deviceId}` (`authUid = auth.uid`, `status = "ONLINE"`). RTDB rules cross-verify every field (`role`, `deviceId`, `claimedBy === auth.uid`, `status === 'CLAIMED'`) against the claimed invitation before accepting the write.

## Client-Only Security Trade-offs

Because PayHook uses zero server code (Spark/free-tier compatible):
- RTDB cannot execute multi-path server transactions spanning `invitations`, `members`, and `devices` atomically inside one backend function.
- A network loss strictly between Step A (claim) and Step B (member/device registration) leaves the invitation `CLAIMED` by `auth.uid` with no completed `members/{uid}` entry yet; retrying with the same device (`auth.uid`) resumes Step B idempotently, while no other user can hijack the invitation.
- Security rules prevent any joining user from reading unhashed lookups, minting `OWNER` roles, modifying immutable invitation/transaction attributes, or accessing data after revocation.

## Device Revocation

When an owner revokes a device (`FirebaseDeviceRepository.revokeDevice`):
- Marks `devices/{deviceId}/status = "REVOKED"` and `members/{authUid}/status = "REVOKED"` (and revokes pending invitations / removes `invitation_lookup/{tokenHash}`).
- Active clients listening via `SharedEcosystemCoordinator` detect `REVOKED` status (`onDeviceRevoked`), clear pairing state, disable publishing, and stop shared listeners while preserving historical local records. Even if a compromised client skips client cleanup, RTDB rules immediately deny further reads/writes.
