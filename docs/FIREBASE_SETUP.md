# Firebase Setup (Auth + Realtime Database Only)

PayHook uses **Firebase Authentication** and **Firebase Realtime Database (RTDB)** directly. All Cloud Functions, `functions/` source code, and Firebase Functions SDK dependencies have been removed.

## Enabled Auth Providers

Configured in Firebase Console (and `../firebase.json` for local emulator testing):
- **Email/Password:** Used by ecosystem **Owners**.
- **Anonymous:** Used automatically by **Joined Devices** (`RELAY` or `VIEWER`) so Firebase Auth provides a stable, unforgeable `auth.uid` for RTDB rule enforcement.

## Realtime Database Structure

```text
app_config/
  update/                             # Public read-only update metadata (contains no secrets)

invitation_lookup/
  {tokenHash}/                        # 64-char SHA-256 hex key (non-listable root)
    ownerUid: "<ownerUid>"
    expiresAt: <epochMs>

ecosystems/
  {ownerUid}/
    invitations/
      {tokenHash}/
        tokenHash: "<sha256Hex>"
        ownerUid: "<ownerUid>"
        deviceId: "<DEVICE_ID>"
        deviceName: "<Device Name>"
        role: "RELAY" | "VIEWER"
        status: "ACTIVE" | "CLAIMED" | "REVOKED"
        createdAt: <epochMs>
        expiresAt: <epochMs>          # <= createdAt + 300000 ms (5 min)
        claimedBy: "<memberUid>"      # Written on claim
        claimedAt: <epochMs>
    members/
      {memberUid}/
        uid: "<memberUid>"
        ownerUid: "<ownerUid>"
        deviceId: "<DEVICE_ID>"
        role: "RELAY" | "VIEWER"      # Never OWNER
        status: "ONLINE" | "REVOKED"
        invitationTokenHash: "<sha256Hex>"
    devices/
      {deviceId}/
        deviceId: "<DEVICE_ID>"
        deviceName: "<Device Name>"
        authUid: "<uid>"
        ownerUid: "<ownerUid>"
        role: "OWNER" | "RELAY" | "VIEWER"
        status: "ONLINE" | "OFFLINE" | "PENDING" | "REVOKED"
        createdAt: <epochMs>
        lastSeenAt: <epochMs>
        invitationTokenHash: "<sha256Hex>"
    transactions/
      {transactionKey}/
        ownerUid: "<ownerUid>"
        amount: <number>
        amountMinor: <paiseLong>
        currency: "INR"
        senderName: "<string>"
        sourceApp: "<string>"
        upiRefNumber: "<string>"
        upiReference: "<string>"
        captureStatus: "CAPTURED" | "ENRICHED" | "UNMATCHED" | "IGNORED"
        status: "SYNCED" | "SENT" | "PENDING" | "FAILED"
        deviceId: "<DEVICE_ID>"
        deviceName: "<Device Name>"
        createdAt: <epochMs>
    shared_qr/
      ownerUid: "<ownerUid>"
      upiId: "<vpa>"
      payeeName: "<string>"
      upiUri: "upi://pay?..."
      baseUpiUri: "upi://pay?..."
      note: "<optional>"
      sourceType: "UPLOADED" | "GENERATED"
      isSignedQr: <boolean>
      updatedByDeviceId: "<DEVICE_ID>"
      updatedByDeviceName: "<Device Name>"
      updatedAt: <epochMs>
```

`shared_qr` contains the amount-free merchant QR only. Older `amountMinor` fields are ignored by clients and omitted by new writes.

Legacy paths (`pairing_codes`, `pairing_tokens`, `rate_limits`) are permanently locked (`.read: false`, `.write: false`) in `../database.rules.json`.

## Security Rules Summary (`../database.rules.json`)

- All unauthenticated access is denied.
- Only non-anonymous owners (`auth.uid === $ownerUid && auth.token.firebase.sign_in_provider !== 'anonymous'`) can create invitations, list ecosystem devices/invitations, publish/clear `shared_qr`, delete transactions, or revoke devices.
- Connected active `RELAY` and `VIEWER` devices can read `ecosystems/{ownerUid}/shared_qr` in real time, while revoked or non-member users are denied.
- Joining devices can read only individual hashed `invitation_lookup/$tokenHash` entries (exact 64-hex hash required; listing `invitation_lookup` fails) and active invitations matching an active claim.
- Invitations allow `RELAY` or `VIEWER` only; client writes setting `OWNER` are rejected.
- Once `status === "REVOKED"` on a member or device, that UID/device immediately loses read/write access to `ecosystems/{ownerUid}/transactions`, `shared_qr`, and `devices/{deviceId}` and cannot un-revoke itself.
- `RELAY` members can write transactions only for their own bound `deviceId`; `VIEWER` members are strictly read-only.

## Deploying Rules

```bash
npx -y firebase-tools@latest deploy --only database
```

See [TESTING.md](TESTING.md) to run the mandatory 10-scenario Firebase Emulator security test suite before deploying.
