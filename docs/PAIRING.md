# Device Pairing & Ecosystem Security

PayHook implements **serverless instant device pairing** directly over Firebase Authentication and Firebase Realtime Database (RTDB), governed by [PairingModels.kt](../app/src/main/java/com/codily/payhook/domain/pairing/PairingModels.kt), [FirebasePairingRepository.kt](../app/src/main/java/com/codily/payhook/data/repository/FirebasePairingRepository.kt), and [database.rules.json](../database.rules.json).

---

## Invitation Specification

- **Token Generation (`PairingTokenCodec`):**
  - Draws `26` characters from a 32-symbol unambiguous Base32 alphabet (`ABCDEFGHJKLMNPQRSTUVWXYZ23456789`, excluding `I`, `O`, `0`, `1`) using `SecureRandom` → **`130` bits of entropy** (`26 × 5`).
  - Formatted for display in `Formatters.formatPairingTokenForDisplay` as `PHK-XXXX-XXXX-XXXX-XXXX-XXXX-XXXX-XX`.
  - Encoded into QR URIs as `payhook://pair?owner={ownerUid}&token={normalizedToken}` (`PairingTokenCodec.buildPairingUri`).
- **Token Normalization & Hashing (`Formatters.normalizePairingToken`, `PairingTokenCodec.hashPairingToken`):**
  - Strips whitespace/hyphens, validates length (`26..40` body chars) and alphabet, rejects URLs/paths, and computes a 64-char lowercase **SHA-256** hex digest (`tokenHash`).
  - **The plaintext token is never stored in Firebase RTDB**—only `tokenHash` is persisted.
- **Expiry & Roles (`PairingInvitationRules`):**
  - Invitations expire after **`INVITATION_TTL_MS = 300_000 ms` (5 minutes)**, enforced both client-side and by RTDB `.validate` / `.write` rules (`expiresAt <= createdAt + 300000` and `expiresAt >= now`).
  - Permitted invitation roles are **`RELAY`** (captures & publishes transactions + views shared feed/QR) and **`VIEWER`** (strictly read-only shared feed/QR; capture listener disabled). `OWNER` cannot be granted via invitation.

---

## Instant Pairing & Idempotent Claim Flow

```mermaid
sequenceDiagram
    autonumber
    actor Owner as Owner Device
    participant RTDB as Firebase RTDB
    actor Team as Team Device (RELAY / VIEWER)

    Owner->>RTDB: updateChildren(invitations/{hash}=ACTIVE,<br/>invitation_lookup/{hash}, devices/{devId}=PENDING)
    Owner-->>Team: Show QR (payhook://pair?owner=...&token=...) or code
    Team->>Team: Sign in with a separate team email and password
    Team->>RTDB: Check team_stores/{uid} and validate the member and device
    Note over Team,RTDB: Restore an active membership without a new invitation. Otherwise continue pairing.
    alt Manual code without owner hint
        Team->>RTDB: Read invitation_lookup/{hash} -> ownerUid
    end
    Team->>RTDB: Step A: runTransaction(invitations/{hash})<br/>ACTIVE -> CLAIMED (claimedBy = auth.uid)
    RTDB-->>Team: Committed (or AlreadyClaimedByCaller on retry)
    Team->>RTDB: Step B: updateChildren(members/{uid}=ONLINE,<br/>devices/{devId}=ONLINE)
    RTDB-->>Team: Rules cross-verify claimed invitation -> Success
```

### Flow Breakdown

1. **Owner Creates Invitation (`FirebasePairingRepository.createPairingToken`):**
   - Validates email/password Owner authentication (`isOwnerAuthenticated()`, requiring `currentUserUid() == admin_uid`) and a non-empty device name (`<= 40` chars, rejecting `@`).
   - Generates a fresh `130`-bit token, hashes it (`tokenHash`), allocates `DEV-<12 hex chars>`, and writes `ecosystems/{ownerUid}/invitations/{tokenHash}`, `invitation_lookup/{tokenHash}`, and `ecosystems/{ownerUid}/devices/{deviceId}` (`status = "PENDING"`) in one multi-path `updateChildren`.
2. **Joining Device Authenticates, Checks Existing Store & Resolves Owner:**
   - Triggered either from `OnboardingActivity` (*Team* setup via `AuthRepository.signIn(..., joiningTeam = true)`) or `Devices` tab (`PairingDrawerBottomSheet` in `PayHookModals.kt` via ML Kit Code Scanner or manual entry).
   - Signing in with `joiningTeam = true` never creates an `ecosystems/{uid}` owner store or sets `admin_uid`. `OnboardingActivity` first calls `FirebasePairingRepository.restoreTeamMembership` to check `team_stores/{uid}` and cross-verify `members/{uid}` (`status = "ONLINE"`, valid `ownerUid`/`uid`/`role`) and `devices/{deviceId}` (not `REVOKED`), restoring active membership after reinstall without a new invitation.
   - Conversely, signing in as Admin (`joiningTeam = false`) rejects accounts already linked under `team_stores/{uid}`, and `claimPairingToken` rejects accounts that already own devices under `ecosystems/{uid}/devices` (enforced client-side and in `database.rules.json`).
   - When claiming an invitation, checks for an existing email session via `AuthRepository.ensureViewerSignedIn`. If the payload lacks `owner`, resolves `ownerUid` from `invitation_lookup/{tokenHash}` and verifies it has not expired.
3. **Step A — Atomic Claim (`runTransaction`):**
   - Transitions `invitations/{tokenHash}` from `ACTIVE` to `CLAIMED`, setting `claimedBy = auth.uid` and `claimedAt = ServerValue.TIMESTAMP`.
   - `PairingInvitationRules.evaluateClaim` rejects self-claims (`ownerUid == claimerUid`), invalid roles, `REVOKED` invites, expired invites, or invites claimed by another UID.
   - If the invitation is already `CLAIMED` with `claimedBy == claimerUid` (`AlreadyClaimedByCaller`), Step A succeeds so the caller can safely resume Step B after a transient network interruption.
4. **Step B — Member & Device Registration:**
   - Writes `members/{auth.uid}` (`status = "ONLINE"`, `role`, `deviceId`, `invitationTokenHash`, `joinedAt`), updates `devices/{deviceId}` (`status = "ONLINE"`, `authUid = auth.uid`, `model`, `lastSeenAt`), and links `team_stores/{auth.uid} = ownerUid`.
   - RTDB security rules verify that every attribute matches the `CLAIMED` invitation before committing, then `SecurePreferencesRepository` persists `deviceId`, `deviceName`, `pairedDeviceRole`, `pairedOwnerUid`, and `sharedFeedPublishEnabled = (role == "RELAY")`.

---

## Role Management, Revocation & Security Trade-Offs

### Owner Management & Immediate Revocation
- Owners can rename devices (`FirebaseDeviceRepository.renameDevice`, rejecting `@`), toggle roles between `RELAY` and `VIEWER` (`updateDeviceRole`), or revoke devices (`revokeDevice`) from the **Devices** tab.
- `revokeDevice` atomically sets `devices/{deviceId}/status = "REVOKED"`, `members/{authUid}/status = "REVOKED"`, and `invitations/{tokenHash}/status = "REVOKED"`, and deletes `invitation_lookup/{tokenHash}`.
- On active clients, `DefaultEcosystemCoordinator` detects `REVOKED` status (or device removal) via RTDB listeners, executes `onDeviceRevoked()`, calls `disconnectPairedStore()` (which delegates to `signOutOwner()`, clearing `admin_uid` and local pairing preferences while signing out), stops remote feeds, and keeps historical local SQLite records intact. Simultaneously, RTDB rules reject all further remote reads/writes from the revoked `auth.uid` / `deviceId`.

### Serverless Trade-Off
Because PayHook avoids Cloud Functions, RTDB cannot execute Step A (`invitations`) and Step B (`members` + `devices`) inside one server-side atomic function. If connectivity drops strictly between Step A and Step B, no other client can hijack the invitation (since `claimedBy === auth.uid`), and retrying the same code/QR from that device completes Step B idempotently.
