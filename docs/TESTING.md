# Testing & Verification Runbook

This guide documents PayHook's automated verification suites, CI/CD release gates, and pre-release hardware regression checklist.

---

## 1. Prerequisites

- **JDK:** Java 25 (used in GitHub Actions; Android bytecode targets Java 11).
- **Android SDK:** `compileSdk = 37`, `minSdk = 26`, `targetSdk = 37`, build-tools including `apksigner` and `aapt2`.
- **Node.js & Firebase CLI:** Node.js `>= 20` (`22` in CI) with `firebase-tests/node_modules` installed (`npm --prefix firebase-tests ci` or `npm install`).
- **`google-services.json`:** Excluded from Git via `app/.gitignore`. When running Gradle locally without `app/google-services.json`, pass `-x :app:processDebugGoogleServices` (matching [.github/workflows/ci.yml](../.github/workflows/ci.yml)).

---

## 2. Android Build, Lint & Unit Test Suite

### Full Verification Command (Windows PowerShell)

With `app/google-services.json` present:
```powershell
.\gradlew.bat :app:clean :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --rerun-tasks --console=plain --no-daemon
```

Without `app/google-services.json` (CI parity):
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug :app:assembleDebug -x :app:processDebugGoogleServices --rerun-tasks --console=plain --no-daemon
```

### Unit Test Inventory (`91` Tests Across `16` Suites)

| Suite | Tests | Scope Covered |
| --- | --- | --- |
| `KeepAliveServiceTest` | 8 | `KeepAliveService` foreground service startup, `requestRebind`, listener-paused stop flow, and periodic retention pruning |
| `core.CoreUtilitiesTest` | 5 | `BoundedTtlCache`, `Formatters` (minor units, dates, relative headers, pairing tokens), `SecurityRedactor`, `PayHookDiagnosticsLogger`, `TransactionLogExporter` (CSV formula neutralization & JSON escaping) |
| `domain.capture.PaymentCaptureRulesTest` | 4 | `TransactionParser` (UPI notifications, debit/outgoing/failed/pending/promo rejection, bank credit SMS), `SmsMatcherRules` (DLT sender anti-spoofing, cleaner sender selection), `TransactionMerger` (1-to-1 matching) |
| `domain.pairing.PairingRulesTest` | 2 | `PairingTokenCodec` (130-bit Base32 tokens, SHA-256 hashing, URI parsing) & `PairingInvitationRules` |
| `domain.qr.UpiUriBuilderTest` | 3 | VPA/payee/note/`BigDecimal` validation, `mam=0.01`, signed uploaded QR preservation & stripping on edits, URI scheme filtering |
| `domain.sdui.SduiSchemaAndEvaluatorTest` | 4 | Server-Driven UI bundle decoding, schema bounds, expression evaluation, and fallback guards |
| `domain.update.AppUpdateRulesTest` | 2 | HTTPS/credential URL checks, SHA-256 validation, update availability & `minSupportedVersionCode` mandatory threshold |
| `data.FirebaseSharedTransactionRepositoryTest` | 1 | Independent shared-feed state for each collector |
| `data.local.TransactionDatabaseTest` | 5 | Robolectric SQLite `payhook.db` schema, UTR enrichment, ambiguous `UNMATCHED` isolation, SQL stats aggregation, retention pruning, sync/outbox transitions, legacy migration |
| `data.capture.CaptureAndSyncPipelineTest` | 14 | Fast-path notification & SMS capture, DLT anti-spoofing, bounded RTDB publish, `FirebaseSyncWorker` retry/backoff, `ChildEventListener` reconnects, `fetchOlderTransactions` `endBefore` pagination, `DefaultEcosystemCoordinator` page limits + `loadMoreTransactions`, online wake-up, full daily totals, owner exports, callback overflow, timestamp ties and live evictions |
| `data.capture.SimultaneousPaymentsAndOutboxTest` | 19 | Store changes, delayed acknowledgements, 205-row manual sync, 5-in-1s & 20-in-5s & 50-burst captures + `PipelineMetrics` percentiles, identical-amount/UTR-less preservation, bidirectional SMS enrichment, group-summary/slot-reuse dedup, 8-thread IO race, offline burst recovery, process-death lease recovery & `payload_version` fencing, worker overlap & slow-payment isolation, multi-device catch-up, FIFO `QUEUE_ADD` TTS, `PERMISSION_DENIED` permanent failure + device revocation, and `v9`/`v10` -> `v11` DB upgrade |
| `data.sdui.FirebaseSduiRepositoryTest` | 2 | SDUI RTDB observation, caching and stale-version rejection |
| `features.ActivityAndHomeUiTest` | 8 | Compose/UI Home greeting, Activity filter bottom sheet (`DateRangeFilter` & device chips), relative `Today`/`Yesterday`/`Date · Time` row formatting |
| `features.FeatureViewModelsTest` | 9 | `HomeViewModel`, `ActivityViewModel`, `QrViewModel`, `DevicesViewModel`, `SettingsViewModel`, `TransactionDetailViewModel`, and shell lock/back/modality logic |
| `features.MainActivityLaunchTest` | 2 | Real `PayHookApplication` + Hilt startup for fresh-install onboarding redirect and onboarded shell tab binding |
| `features.sdui.SduiComposeUiTest` | 3 | Server-Driven UI Compose screen rendering & widget bindings |

The admin web CI job runs `npm ci`, `npm test`, `npm run typecheck`, `npm run lint` and `npm run build` in `admin-web`. The Firebase emulator suite also checks that stale publication attempts leave the draft and history unchanged.

Test doubles and coroutine dispatcher utilities live under `app/src/test/java/com/codily/payhook/testing/` (`TestFakes.kt`, `MainDispatcherRule.kt`).

### Instrumented Test Compilation & Execution
- `app/src/androidTest/java/com/codily/payhook/` contains:
  - `TransactionDatabaseInstrumentedTest` (on-device SQLite SMS-to-UPI enrichment, `MerchantProfileDao`, and today's stats aggregation)
  - `AppPreferencesInstrumentedTest` (`SecurePreferencesStore` role, theme persistence, and pairing cleanup)
- Compile checks run on every CI build (`:app:compileDebugAndroidTestKotlin`). To run on an attached Android device or emulator:
  ```powershell
  .\gradlew.bat :app:connectedDebugAndroidTest --console=plain --no-daemon
  ```

---

## 3. Firebase RTDB Security Rules Emulator Suite

Tested locally and in CI using `@firebase/rules-unit-testing` against Firebase Auth (`9099`) and Realtime Database (`9000`) emulators ([firebase.json](../firebase.json), [rtdb.rules.test.mjs](../firebase-tests/rtdb.rules.test.mjs)):

```powershell
npm --prefix firebase-tests install
npm --prefix firebase-tests run test:emulator
```

All **9** security suites must pass before deploying [database.rules.json](../database.rules.json):
1. `denies unauthenticated access and blocks anonymous clients from owner root`
2. `enforces invitation hash lookup, one-time email account claim, and prevents hijacking`
3. `prevents paired members from escalating roles and revokes access immediately`
4. `allows relay/owner transaction creation, SMS-to-UPI enrichment, and blocks tampering`
5. `enforces shared_qr owner-only writes and valid upi://pay schema`
6. `enforces global app_config/sdui developer-only writes and public published reads`
7. `anonymous sessions cannot look up invitations or reuse existing membership`
8. `two devices using one email share a feed and keep distinct device records`
9. `two team emails share immutable payment attribution across reinstall and device replacement`

---

## 4. Release Signing & APK Verification

```powershell
.\gradlew.bat :app:verifyReleaseSigning --console=plain --no-daemon
```

- `:app:verifyReleaseSigning` **fails closed** (non-zero exit) unless `PAYHOOK_KEYSTORE_PATH`, `PAYHOOK_KEYSTORE_PASSWORD`, `PAYHOOK_KEY_ALIAS`, and `PAYHOOK_KEY_PASSWORD` (or root `keystore.properties`) are configured.
- Once credentials and `app/google-services.json` are present, package and verify v1–v4 signatures:
  ```powershell
  .\gradlew.bat :app:assembleRelease --console=plain --no-daemon
  apksigner verify --verbose --min-sdk-version 21 --v4-signature-file app\build\outputs\apk\release\app-release.apk.idsig app\build\outputs\apk\release\app-release.apk
  ```

---

## 5. CI/CD Workflows Summary

| Workflow / Script | Trigger | Verification & Output |
| --- | --- | --- |
| [.github/workflows/ci.yml](../.github/workflows/ci.yml) | Pull requests & pushes to `main`/`master` | Runs `:app:testDebugUnitTest`, `:app:compileDebugAndroidTestKotlin`, `:app:lintDebug`, `:app:assembleDebug` (`-x :app:processDebugGoogleServices`), verifies `:app:verifyReleaseSigning` fails closed, and calls `rtdb-rules.yml` |
| [.github/workflows/rtdb-rules.yml](../.github/workflows/rtdb-rules.yml) | Reusable (`workflow_call`) | Caches emulator binaries and runs `rtdb.rules.test.mjs` with pinned `firebase-tools@16.0.0` on Node 22 + JDK 25 |
| [.github/workflows/release.yml](../.github/workflows/release.yml) + [firebase_rtdb.py](../.github/scripts/firebase_rtdb.py) | `v*` tags or manual `workflow_dispatch` | Gates on `rtdb-rules.yml`, enforces monotonic `versionCode`, builds signed release APK, verifies v1–v4 `apksigner` + `aapt2` badging + SHA-256, publishes GitHub Release via `gh`, and pushes `app_config/update` to Firebase RTDB |

---

## 6. On-Device Manual Regression Checklist

Run on physical Android hardware or an emulator prior to cutting a production release:
- [ ] Execute `.\gradlew.bat :app:connectedDebugAndroidTest` against a connected device/emulator
- [ ] Upgrade-install over an existing `paytm_webhook_queue.db` or `payhook.db` v9 installation and confirm `payhook.db` v11 migration preserves transaction totals, UTRs, and backfilled pending outbox rows
- [ ] Run the manual simultaneous-payment burst check (5 rapid receipts in 1s, 2 identical-amount UTR-less notifications + delayed bank SMS, airplane-mode burst -> kill -> reconnect recovery)
- [ ] Confirm `PipelineMetrics` reports zero unexplained drops or stalled `IN_FLIGHT` outbox leases after burst delivery
- [ ] Verify clean-install onboarding flow with email/password on both paths, QR/code pairing for Team and no guest access. Sign into two Admin devices with the same account and verify that a payment captured on either appears on both.
- [ ] Confirm real-time notification capture across supported UPI apps paired with bank SMS 12-digit UTR enrichment
- [ ] Capture offline transactions and verify `FirebaseSyncWorker` batch flush upon network recovery
- [ ] Revoke a paired device from the Owner phone and verify immediate remote denial and local pairing cleanup
- [ ] Verify Collect QR setup, `Scan QR`, `Upload QR`, fixed-amount presets, fullscreen tap preview, PNG `Share QR`, and read-only team sync with local amount override
- [ ] Test biometric/PIN lock (`60 s` grace period), battery optimization exemption link, System/Light/Dark appearance switching, and in-app update download/SHA-256 verification/install prompt
