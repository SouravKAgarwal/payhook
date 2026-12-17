# Testing & Verification

## 1. Automated Verification Commands

### Android Clean Build, Unit Tests, Instrumented Test Compile, Lint & Debug APK

```powershell
.\gradlew.bat :app:clean :app:compileDebugKotlin :app:compileDebugUnitTestKotlin :app:compileDebugAndroidTestKotlin :app:testDebugUnitTest :app:lintDebug :app:assembleDebug --rerun-tasks --console=plain --no-daemon
```

Latest verified run:
- `:app:compileDebugKotlin`, `:app:compileDebugUnitTestKotlin`, `:app:compileDebugAndroidTestKotlin`: compiled with **0 errors and 0 Kotlin compiler warnings**.
- `:app:testDebugUnitTest`: **36 passed, 0 failed, 0 skipped** across 10 suites:
  - `com.codily.payhook.core.CoreUtilitiesTest` (5/5): `BoundedTtlCache`, `SecurityRedactor`, `Formatters` (amounts, dates, relative `Today`/`Yesterday` date formatting, pairing tokens), `TransactionLogExporter`
  - `com.codily.payhook.domain.capture.PaymentCaptureRulesTest` (4/4): `TransactionParser`, `SmsMatcherRules`, `TransactionMerger` (dedup, device ID/name filtering)
  - `com.codily.payhook.domain.pairing.PairingRulesTest` (2/2): token normalization, SHA-256 hashing, URI parsing/building, role validation
  - `com.codily.payhook.domain.qr.UpiUriBuilderTest` (3/3): UPI URI validation, fixed/open `mam=0.01` generation, base URI preservation & rebuild, QR payload extraction
  - `com.codily.payhook.domain.update.AppUpdateRulesTest` (2/2): HTTPS/SHA-256 rules and release comparison
  - `com.codily.payhook.data.local.TransactionDatabaseTest` (5/5): Robolectric SQLite schema, UTR enrichment, ambiguous `UNMATCHED` handling, SQL stats aggregation, pagination/prune, batch sync state, legacy v7 migration
  - `com.codily.payhook.data.capture.CaptureAndSyncPipelineTest` (4/4): immediate `PaymentCaptureCoordinator` capture & enrichment, `SmsEnrichmentCoordinator` anti-spoof & capture, `FirebaseSyncWorker` batch sync/retry/revocation
  - `com.codily.payhook.features.ActivityAndHomeUiTest` (3/3): non-clickable Home greeting text, Activity Filter bottom sheet (`Date` + device-name chips), `(Today / Yesterday / Date) · time` subtitles without device name on Activity and Home recent payment rows
  - `com.codily.payhook.features.MainActivityLaunchTest` (2/2): real `PayHookApplication` + Hilt startup for onboarding redirect and onboarded tab binding
  - `com.codily.payhook.features.FeatureViewModelsTest` (6/6): `HomeViewModel`, `ActivityViewModel`, `QrViewModel`, `DevicesViewModel`, `SettingsViewModel`, `TransactionDetailViewModel`
- `:app:lintDebug`: **No issues found.** (`app/build/reports/lint-results-debug.txt`).
- `:app:compileDebugAndroidTestKotlin`: compiled cleanly (`TransactionDatabaseInstrumentedTest.kt`, `AppPreferencesInstrumentedTest.kt`; on-device execution requires a connected Android device/emulator).
- `:app:assembleDebug` + `apksigner verify -v --min-sdk-version 21 --v4-signature-file app/build/outputs/apk/debug/app-debug.apk.idsig app/build/outputs/apk/debug/app-debug.apk`: succeeded with **v1, v2, v3, and v4** signature schemes verified `true`.

### Firebase RTDB Security Rules Emulator Suite

Requires Node.js, Firebase CLI (`firebase-tools`), and `firebase-tests/node_modules`:

```powershell
cd firebase-tests; npm install; cd ..
npm --prefix firebase-tests run test:emulator
```

Latest verified run: **5 passed, 0 failed, 0 skipped**:
1. `denies unauthenticated access and blocks anonymous clients from owner root`
2. `enforces invitation hash lookup, one-time anonymous claim, and prevents hijacking`
3. `prevents paired members from escalating roles and revokes access immediately`
4. `allows relay/owner transaction creation, SMS-to-UPI enrichment, and blocks tampering`
5. `enforces shared_qr owner-only writes and valid upi://pay schema`

### Release Signing Gate

```powershell
.\gradlew.bat :app:verifyReleaseSigning --console=plain --no-daemon
```

Fails closed (exit code `1`) unless `PAYHOOK_KEYSTORE_PATH`, `PAYHOOK_KEYSTORE_PASSWORD`, `PAYHOOK_KEY_ALIAS`, and `PAYHOOK_KEY_PASSWORD` (or `keystore.properties`) are configured. To build a signed release APK once keystore credentials are set, run `.\gradlew.bat :app:assembleRelease` (configured with v1–v4 signing).

## 2. On-Device Manual Regression Checklist (Requires Physical Device / Emulator)

`adb devices` reported no attached devices in the development workspace; verify on target Android hardware before release:
- [ ] Connected Android instrumented run (`.\gradlew.bat :app:connectedDebugAndroidTest`)
- [ ] Upgrade install over an existing legacy `paytm_webhook_queue.db` installation
- [ ] Clean install & onboarding flow (owner login vs instant pairing scan/manual token)
- [ ] Immediate real-time payment capture (Paytm, PhonePe, GPay, BharatPe, BHIM) + bank SMS 12-digit UTR enrichment
- [ ] Offline capture followed by reconnect WorkManager batch flush via `FirebaseSyncWorker`
- [ ] Device revocation from owner device stopping relay/viewer writes and clearing paired session
- [ ] Fixed-amount and open-amount UPI QR scan, share PNG, and copy actions
- [ ] Battery optimization settings navigation (`Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`), biometric/device-credential lock, and light/dark appearance switching
