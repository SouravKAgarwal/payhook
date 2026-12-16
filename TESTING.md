# Testing & Verification

## 1. Automated Verification Commands

### Android Unit Tests, Instrumented Test Compile & Debug APK Build

```bash
./gradlew :app:clean :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:assembleDebug
```

Latest verified run on `main`:
- `:app:testDebugUnitTest`: **75 passed, 0 skipped, 0 failed**
  - `BaselineContractTest`, `Phase1SecurityTest`, `Phase2ReliabilityTest`
  - `Phase3DatabaseMigrationAndDedupTest` (v5–v7 → v8+ migration preserving amounts/UTRs and dropping `webhook_deliveries`, non-merged duplicate sender+amount with distinct UTRs, late SMS enrichment preserving ID/timestamp, ambiguous `UNMATCHED` retention)
  - `Phase3ViewModelTest`, `TransactionParserAndWebhookTest` (parser & notification extraction)
  - `Phase4DesignSystemAndDiagnosticsTest`, `Phase4PairingTest` (token normalization, SHA-256 hashing, 5-min expiry, non-OWNER validation, idempotent same-UID claim rules)
  - `Phase5And6HardeningTest`, `Phase5DevicesTest` (device classification, `REVOKED` / `EXPIRED` states, pending sync progress)
  - `Phase6UpiQrTest` (`UpiUriBuilder` optional/fixed amount & official base URI preservation, `BigDecimal` validation, `UpiQrImageDecoder`, ZXing round-trip, amount-free owner `shared_qr` sync and legacy amount handling, Share PNG without `"Open Amount"` pill, zero-transaction-on-QR assertion)
  - `Phase7RedesignTest` (greeting by hour, `HomeViewModel` merchant subtitle, `ActivityViewModel` date/source filters, `SettingsViewModel` merchant/retention state)
  - `Phase8RegressionAndSyncTest` (`FirebaseSyncWorker.syncPendingBatch` offline flush, transient retry, revoked stop-retry, `14`/`30`-day retention, v8 → v9 `merchant_profile.base_upi_uri` upgrade)
- `:app:compileDebugAndroidTestKotlin`: compiled cleanly (`ExampleInstrumentedTest.kt` on-device v5→v8 SQLite upgrade & queue tests require a connected Android device/emulator)
- `:app:assembleDebug`: succeeded

### Android Lint

Run separately from `:app:clean`:

```bash
./gradlew :app:lintDebug
```

Latest verified run: **0 errors, 6 warnings**.

### Firebase RTDB Security Rules Emulator Suite

Requires Node.js + Firebase CLI (`firebase-tools`) + installed `firebase-tests/node_modules`:

```bash
cd firebase-tests && npm install && cd ..
npx -y firebase-tools@latest emulators:exec --only auth,database --project payhook-shared-20261203 "node --test firebase-tests/rtdb.rules.test.mjs"
```

Latest verified run: **12 passed, 0 failed**:
1. Unauthenticated invitation creation and reads are denied
2. Authenticated owner creates invitation and lookup entry
3. Joining user claims valid invitation and registers authorized member and device
4. Different user cannot claim or read an already consumed invitation
5. Expired invitation cannot be claimed
6. Joining user cannot grant itself `OWNER` role or escalate beyond `VIEWER`/`RELAY`
7. Revoked device loses access to ecosystem transactions and cannot un-revoke itself
8. Unauthorized user cannot read or write another owner's ecosystem
9. Existing authorized `RELAY` member syncs transaction while `VIEWER` member is read-only
10. Same user retries interrupted claim idempotently and succeeds
11. Owner publishes `shared_qr` and connected `RELAY`/`VIEWER` devices read it read-only
12. Revoked device cannot read `shared_qr` and non-UPI payload is rejected

### Release Signing Gate

```bash
./gradlew :app:verifyReleaseSigning
```

Intentionally fails closed unless `PAYHOOK_KEYSTORE_PATH`, `PAYHOOK_KEYSTORE_PASSWORD`, `PAYHOOK_KEY_ALIAS`, and `PAYHOOK_KEY_PASSWORD` (or `keystore.properties`) are configured. To produce a signed release APK once keystore credentials are set, run `./gradlew :app:assembleRelease`.

## 2. On-Device Manual Regression Checklist (Requires Physical Device / Emulator)

`adb devices -l` reported no connected Android devices in the development workspace; execute these checks on target Android hardware before Play/production rollout:
- [ ] Upgrade install over an existing legacy `paytm_webhook_queue.db` release build (verify all transactions appear, webhook UI/tables are absent)
- [ ] Clean install & onboarding flow (owner login vs instant pairing scan/manual code)
- [ ] Real notification capture from Paytm, PhonePe, GPay, BharatPe, and BHIM + bank SMS 12-digit UTR enrichment
- [ ] Offline notification capture → airplane mode off → WorkManager `FirebaseSyncWorker` syncs pending records to Firebase RTDB
- [ ] Device revocation from owner device stops member writes immediately and clears member session
- [ ] Scan generated fixed-amount and open-amount UPI QRs in GPay/PhonePe/Paytm apps + share QR PNG via Android Sharesheet + save to Pictures
- [ ] Reboot device (`BOOT_COMPLETED`) and verify `KeepAliveService` / `FirebaseSyncScheduler` recovery
- [ ] Biometric lock prompt, Light/Dark mode contrast (`values-night/`), and TalkBack labels
