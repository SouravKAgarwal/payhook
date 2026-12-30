# Firebase Setup (Auth & Realtime Database)

PayHook connects directly to **Firebase Authentication** and **Firebase Realtime Database (RTDB)** with zero custom backend code—no Cloud Functions, Node.js services, or `functions/` directory are used.

---

## Authentication Providers & Client Config

1. **Firebase Console Providers** (configured in [firebase.json](../firebase.json) for local emulators):
   - Enable **Email/Password** for owners and team members. Disable **Anonymous** in the Firebase console. Store rules require `auth.token.firebase.sign_in_provider === 'password'`.
   - Register once and choose Admin with the same credentials on additional owner phones. Each installation writes its Firebase UID and device ID to `ecosystems/{uid}/devices/{deviceId}`. Payments share `ecosystems/{uid}/transactions`.
   - Use a separate account per restricted team device. Sign in and pair again after upgrading from anonymous access.
2. **Android Client Config:**
   - Place your Firebase project's `google-services.json` inside `app/` (`app/google-services.json` is excluded in [app/.gitignore](../app/.gitignore)).
   - Project alias configuration is stored in [.firebaserc](../.firebaserc) (default project: `payhook-shared-20261203`).

---

## Realtime Database Data Model

```text
app_config/
  update/                             # Public read-only APK update metadata (no secrets)
    latestVersionCode: <number>
    latestVersionName: "<versionName>"
    minSupportedVersionCode: <number>
    apkUrl: "https://..."
    sha256: "<64-char hex>"
    releaseNotes: "<string>"
    publishedAt: <epochMs>
  developer_admins/                   # Self-readable allowlist for SDUI Studio access
    {uid}: true
  sdui/
    published/                        # Public read; sequential bundleVersion updates only
    draft/                            # Developer-admin draft workspace
    history/                          # Published version snapshots (indexed on publishedAt)

team_stores/                          # Non-listable per-member store pointer (read/create own UID only)
  {memberUid}: "<ownerUid>"           # Points to active ONLINE store; cannot delete or point if user owns an ecosystem

invitation_lookup/                    # Non-listable root (.read: false)
  {tokenHash}/                        # 64-char lowercase SHA-256 hex key
    ownerUid: "<ownerUid>"
    expiresAt: <epochMs>

ecosystems/
  {ownerUid}/
    invitations/
      {tokenHash}/
        tokenHash: "<sha256Hex>"
        ownerUid: "<ownerUid>"
        deviceId: "<DEV-...>"
        deviceName: "<Device Name>"   # 1..40 chars
        role: "RELAY" | "VIEWER"      # Never OWNER
        status: "ACTIVE" | "CLAIMED" | "REVOKED"
        createdAt: <epochMs>
        expiresAt: <epochMs>          # > createdAt and <= createdAt + 300000 (5 min)
        claimedBy: "<memberUid>"      # Written atomically on claim
        claimedAt: <epochMs>
    members/
      {memberUid}/
        uid: "<memberUid>"
        ownerUid: "<ownerUid>"
        deviceId: "<DEV-...>"
        role: "RELAY" | "VIEWER"      # Never OWNER
        status: "ONLINE" | "REVOKED"
        invitationTokenHash: "<sha256Hex>"
        joinedAt: <epochMs>
    devices/
      {deviceId}/
        deviceId: "<DEV-...>"
        deviceName: "<Device Name>"   # 1..40 chars (never contains '@')
        model: "<Build.MODEL>"
        authUid: "<uid>"
        ownerUid: "<ownerUid>"
        role: "OWNER" | "RELAY" | "VIEWER"
        status: "ONLINE" | "OFFLINE" | "PENDING" | "REVOKED"
        createdAt: <epochMs>
        lastSeenAt: <epochMs>
        invitationTokenHash: <sha256Hex>
        expiresAt: <epochMs>          # Present on PENDING devices
    transactions/                     # Indexed on createdAt
      {transactionKey}/               # tx_{timestamp}_{sanitizedDeviceId}_{id}
        ownerUid: "<ownerUid>"
        capturedByUid: "<uid>"        # Required; immutable and matches auth.uid on create
        amount: <number>              # > 0
        amountMinor: <paiseLong>      # > 0
        currency: "INR"
        senderName: "<string>"        # 1..80 chars
        sourceApp: "<string>"         # 1..40 chars (e.g. "Paytm", "SMS")
        upiRefNumber: "<string>"      # <= 32 chars (optional)
        upiReference: "<string>"      # <= 64 chars (optional)
        captureStatus: "CAPTURED" | "ENRICHED" | "UNMATCHED" | "IGNORED"
        status: "SYNCED" | "SENT" | "PENDING" | "FAILED"
        deviceId: "<DEV-...>"
        deviceName: "<Device Name>"
        createdAt: <epochMs>
    shared_qr/
      ownerUid: "<ownerUid>"
      upiId: "<vpa>"                  # 1..120 chars
      payeeName: "<string>"           # 1..80 chars
      upiUri: "upi://pay?..."         # Must start with upi://pay?, <= 2048 chars
      baseUpiUri: "upi://pay?..."     # Optional uploaded base payload
      note: "<string>"                # Optional, <= 80 chars
      sourceType: "UPLOADED" | "GENERATED"
      isSignedQr: <boolean>
      updatedByDeviceId: "<DEV-...>"
      updatedByDeviceName: "<Device Name>"
      updatedAt: <epochMs>
```

*Legacy roots (`pairing_codes`, `pairing_tokens`, `rate_limits`) are permanently locked (`.read: false`, `.write: false`) in [database.rules.json](../database.rules.json).*  
*`shared_qr` publishes only the amount-free merchant QR (`FirebaseSharedQrRepository.toPayloadMap`); any historical `amountMinor` fields are ignored by clients.*

---

## Security Rules Enforcement ([database.rules.json](../database.rules.json))

| Path | Read Access | Write Access & Invariants |
| --- | --- | --- |
| `app_config/update` | Public (`true`) for pre-auth update checks (`DefaultAppUpdateRepository`) | Locked (`false`) for all clients; updated only via Admin/CI service account |
| `app_config/developer_admins/$uid` | Authenticated `$uid` self-read (`auth.uid === $uid`) | Locked (`false`) for all clients; provisioned via `admin-web` seed script / service account |
| `app_config/sdui/published` | Public (`true`) for app layout/theme fetch | Non-anonymous developer admin (`appDeveloper` claim or `developer_admins/$uid === true`); enforces `newData.exists()` and sequential `bundleVersion === data.bundleVersion + 1` |
| `app_config/sdui/draft` & `history` | Non-anonymous developer admin only | Non-anonymous developer admin only (`history` indexed on `publishedAt`) |
| `team_stores/$uid` | Email/password user `$uid` self-read (`auth.uid === $uid`) | Email/password user `$uid` create/update only (`newData.exists()`, cannot remove), blocked if `ecosystems/$uid` exists; target store must have `members/$uid/status === 'ONLINE'` |
| `invitation_lookup/$tokenHash` | Any email/password user given exact 64-hex hash (root listing denied) | Email/password owner matching `ownerUid === auth.uid` only |
| `ecosystems/$ownerUid/invitations/$tokenHash` | Email/password owner (including list), or claimant when `ACTIVE` (unexpired) or `claimedBy === auth.uid` | Owner create/revoke (blocked if `team_stores/$ownerUid` exists); non-owner without an existing `ecosystems/{auth.uid}` store may only transition `ACTIVE` → `CLAIMED` (or re-confirm own `CLAIMED` state) with immutable fields and `expiresAt <= createdAt + 300000` |
| `ecosystems/$ownerUid/members/$uid` | Owner, or the active (`status !== 'REVOKED'`) member `$uid` | Owner (unless linked in `team_stores/$ownerUid`; cannot mint `OWNER`), or self-registration matching a `CLAIMED` invitation's `claimedBy`, `role`, and `deviceId` |
| `ecosystems/$ownerUid/devices/$deviceId` | Owner, or active device matching `authUid === auth.uid` and `ONLINE` member binding | Owner (unless linked in `team_stores/$ownerUid`; cannot assign `OWNER` to another UID; omits `email`), joining device matching `CLAIMED` invitation, or active device heartbeat/update keeping `role`/`deviceId`/`ownerUid`/`createdAt` immutable |
| `ecosystems/$ownerUid/transactions/$txId` | Owner, or active non-revoked `RELAY`/`VIEWER` member | Owner (unless linked in `team_stores/$ownerUid`) or active `RELAY` matching bound `deviceId`; `VIEWER` is strictly read-only. Requires `capturedByUid === auth.uid` (optional legacy `capturedByEmail === auth.token.email` validated only if present); updates preserve `ownerUid`, `capturedByUid`, `amount`, `createdAt`, `deviceId`, and existing `upiRefNumber`; `sourceApp` can only change from `'SMS'` (for SMS-to-UPI enrichment) |
| `ecosystems/$ownerUid/shared_qr` | Owner, or active non-revoked `RELAY`/`VIEWER` member | Email/password owner only (unless linked in `team_stores/$ownerUid`); requires `upiUri` starting with `upi://pay?` |

Paired devices subscribe incrementally using `ChildEventListener` (`limitToLast(100)` on `transactions`) plus an initial baseline snapshot, `.info/serverTimeOffset` clock-skew monitoring, and keyset pagination (`endBefore`) when scrolling older history.

Once a member or device is marked `REVOKED`, all reads and writes across `transactions`, `shared_qr`, `devices`, and `members` are denied immediately by RTDB rules.

---

## Testing, Deployment & CI Release Automation

### Local Emulator Rules Suite & Deployment
Run the 9-test security rules suite ([rtdb.rules.test.mjs](../firebase-tests/rtdb.rules.test.mjs)) against local Auth (`9099`) and Database (`9000`) emulators before deploying rule updates:

```powershell
npm --prefix firebase-tests install
npm --prefix firebase-tests run test:emulator
npx -y firebase-tools@latest deploy --only database
```

### GitHub Actions Integration
- **[.github/workflows/rtdb-rules.yml](../.github/workflows/rtdb-rules.yml):** Reusable workflow (called by both `ci.yml` and `release.yml`) running `rtdb.rules.test.mjs` with Node 22, JDK 25, cached emulator binaries, and pinned `firebase-tools@16.0.0`.
- **[.github/scripts/firebase_rtdb.py](../.github/scripts/firebase_rtdb.py):** Shared CI/release helper using a Firebase Service Account (`FIREBASE_SERVICE_ACCOUNT_JSON`) to mint OAuth2 JWT tokens, enforce monotonic `latestVersionCode` resolution (`resolve-meta`), validate `aapt2` APK badging (`verify-badging`), and publish `app_config/update` metadata (`push-update`) after GitHub Release upload.
