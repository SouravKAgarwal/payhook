# Changelog

All notable changes to **PayHook** are documented in this file.

The format follows [Keep a Changelog](https://keepachangelog.com/en/1.1.0/) conventions. Version headings `v2.2.751`–`v2.3.001` correspond to Git release tags on `main`; `v1.1.000` documents the untagged initial repository baseline (`15c96c7`).

---

## [Unreleased]

### Documentation
- Rewrote [README.md](README.md) and all technical guides under [docs/](docs/ARCHITECTURE.md) (`ARCHITECTURE.md`, `DATABASE.md`, `FIREBASE_SETUP.md`, `PAIRING.md`, `PERMISSIONS.md`, `QR_PAYMENTS.md`, `TESTING.md`) to match the `v2.3.001` layered codebase, current UI flows, CI/CD pipelines, and verified test inventory.
- Updated `CHANGELOG.md` with release history from the `v1.1.000` baseline (`15c96c7`) through `v2.3.001` (`9ba569f`).

---

## [v2.3.001] — 2026-12-17

### Fixed
- Resolved a startup crash in `MainActivity.onCreate()` where Hilt-injected `preferencesRepository` was read before `super.onCreate(savedInstanceState)` completed dependency injection.
- Guarded `MainActivity.onResume()` against uninitialized `lockController` when redirecting fresh installs early to `OnboardingActivity`.

### Changed
- Replaced `softprops/action-gh-release@v2` in [.github/workflows/release.yml](.github/workflows/release.yml) with `gh release` CLI publishing (`gh release view` / `upload --clobber` / `create`), adding automatic fallback creation without `--generate-notes` when GitHub note generation fails.

### Tests
- Added `MainActivityLaunchTest` exercising real `PayHookApplication` and Hilt startup for both onboarding redirect and onboarded shell launch (bringing `:app:testDebugUnitTest` to 36 tests across 10 suites).

---

## [v2.3.000] — 2026-12-17

### Changed
- **Layered Architecture Refactor:** Reorganized `com.codily.payhook` into explicit `di/`, `core/`, `domain/`, `data/`, and `features/` packages while retaining thin Android Manifest entry points (`PayHookApplication`, `MainActivity`, `OnboardingActivity`, `PaytmNotificationListener`, `SmsReceiver`, `BootReceiver`, `KeepAliveService`) at the package root.
- **Database Decomposition (`payhook.db` v9):** Split the monolithic `TransactionQueueDb` into `PayHookDatabaseHelper`, `LegacyDatabaseMigrator`, `TransactionDao`, and `MerchantProfileDao`, consolidating SQL stats aggregation into a single query and adding batch sync status updates (`markSyncedBatch`, `markSyncFailedBatch`).
- **Immediate Capture & Enrichment:** Replaced artificial notification/SMS hold timers with immediate capture and transactional SQLite merging across `PaymentCaptureCoordinator` and `SmsEnrichmentCoordinator` (replacing `PaymentCaptureManager` and `SmsUtrMatcher`).
- **Consolidated Repositories & Utilities:** Replaced `PairingQrHelper`, `SharedEcosystemCoordinator`, `AppUpdateManager`, and `SecurePrefs` with `PairingTokenCodec` / `PairingInvitationRules`, `DefaultEcosystemCoordinator`, `DefaultAppUpdateRepository` / `AppUpdateRules`, and `SecurePreferencesStore`.
- **UI & UPI URI Refinements:**
  - Enforced `mam=0.01` on generated and rebuilt unsigned `upi://pay` URIs in `UpiUriBuilder`.
  - Simplified Home greeting (`tvHomeGreeting`) to non-clickable plain text.
  - Moved Activity date-range (`All dates`, `Today`, `Last 7 days`, `Last 30 days`) and device-name filtering into `bottom_sheet_activity_filters.xml` beside search.
  - Formatted Home and Activity transaction subtitles as relative date + time (`Today` / `Yesterday` / `dd MMM yyyy · hh:mm a`) without device names.
- **Signing & Build Quality:** Enabled APK v1–v4 signing on `debug` and `release` configs and eliminated all Kotlin compiler, Android Lint, and IDE warnings without suppressions.
- **CI & Release Optimization:**
  - Extracted reusable [.github/workflows/rtdb-rules.yml](.github/workflows/rtdb-rules.yml) with Firebase Emulator caching and pinned `firebase-tools@16.0.0`.
  - Consolidated Firebase OAuth JWT minting, RTDB version resolution, `aapt2` badging checks, and `app_config/update` publishing into [.github/scripts/firebase_rtdb.py](.github/scripts/firebase_rtdb.py).
  - Added `apksigner` v1–v4 verification (`--min-sdk-version 21 --v4-signature-file`), `:app:compileDebugAndroidTestKotlin` gating, workflow concurrency guards, timeouts, and least-privilege permissions across CI and release workflows.

### Removed & Rewritten
- Removed dead UI helpers, legacy XML selectors, and old phase test files (`Phase1*`–`Phase8*`, `TransactionParserAndWebhookTest`, `UiFlowsAndRedesignTest`).
- Rewrote unit and instrumented tests into package-aligned suites (`core/`, `domain/`, `data/`, `features/`, `testing/`) and consolidated `firebase-tests/rtdb.rules.test.mjs` into 5 comprehensive security rules suites.

---

## [v2.2.757] — 2026-12-17

### Added
- Added OkHttp REST fallback (`checkForUpdateViaRest`, `buildUpdateMetadataUrl`, `parseUpdateJson`) for `app_config/update.json` checks with a 30-second cooldown and atomic concurrency guard, triggered on startup, reconnect, and `refreshAll()`.
- Added `onCancelled` callback handling to reset the RTDB update observer on transient cancellations.
- Bumped `defaultConfig.versionCode` to `100` (`2.2.757-dev`), enforced strictly monotonic `versionCode` progression in release CI, and verified built APK `versionCode` / `versionName` via `aapt2 dump badging`.

### Fixed
- Guarded `HomeTabController.renderUpdateBanner` with `isUpdateAvailable` so stale or lower-version metadata never renders an update banner.

---

## [v2.2.756] — 2026-12-17

### Fixed
- Started the public Firebase RTDB update observer unconditionally via a dedicated `startUpdateObserver()` path regardless of authentication or pairing status.
- Added structured diagnostic logging and explicit per-field validation errors when parsing `app_config/update` snapshots.

---

## [v2.2.755] — 2026-12-17

### Fixed
- Adjusted update observer startup sequencing in the ecosystem coordinator around viewer authentication state changes.

---

## [v2.2.754] — 2026-12-17

### Fixed
- Opened Firebase RTDB rules (`database.rules.json`) for `app_config/update` to public read-only (`.read: true`, `.write: false`) so update checks succeed before authentication.
- Triggered update notification re-evaluation during `MainActivity.onResume()`.

---

## [v2.2.753] — 2026-12-17

### Added
- Prevented redundant `ecosystems/{ownerUid}/shared_qr` RTDB writes by comparing semantic QR content (`hasSameQrContent`) inside an RTDB transaction before committing updates.
- Added `mam=0.01` (minimum editable amount) to open-amount UPI URIs and updated open-amount QR assertions.

### Fixed
- Updated the CI RTDB emulator job to run with JDK 25 (`temurin`) for `firebase-tools` compatibility.

---

## [v2.2.752] — 2026-12-16

### Changed
- Enforced amount-free merchant QR sharing across connected devices: owner-published `shared_qr` payloads omit fixed amounts, clients strip legacy `amountMinor` values on read, and fixed amounts stay strictly local to the issuing device.
- Centered the Collect tab QR preview card (`include_qr_preview.xml`).

---

## [v2.2.751] — 2026-12-16

### Changed
- **Navigation & Tab Redesign:**
  - Replaced inline Collect profile/amount forms with modal dialogs (`Merchant profile` and `Set amount`), adding local amount overrides on paired team devices.
  - Replaced the pairing `AlertDialog` with a `BottomSheetDialog` (`include_connected_pairing_drawer.xml`) featuring `RELAY` / `VIEWER` role cards, a two-stage invite/QR flow, and a `Join a store` / `Admin sign in` segmented switcher.
  - Added `MainActivity` back-press routing (collapse Activity search -> navigate to Home -> exit app), a Capture Permissions dialog, and removed the top bar refresh button.
  - Expanded Home recent payments and loading skeletons from 3 to 5 rows, personalized the greeting with the device name, and removed redundant Home status cards.
  - Replaced Settings appearance chips with a segmented System/Light/Dark selector, added the Capture Permissions row, and moved listener pause state into `SettingsViewModel`.
  - Updated Activity header summary, banners, and classified device types in the Connected Devices list.
- **CI & Configuration:** Excluded `:app:processDebugGoogleServices` in `.github/workflows/ci.yml`, decoded `GOOGLE_SERVICES_JSON_BASE64` during release builds in `.github/workflows/release.yml`, and gitignored `app/google-services.json` in `app/.gitignore`.

### Added
- Added Indian numbering-scale spoken English TTS alerts (`amountToSpokenWords`, e.g., lakh/crore formatting) and improved payment notification formatting in `PaymentAlertNotifier`.
- Added deduplicated in-app update notifications (once per `latestVersionCode`) on a dedicated `payhook_app_updates` channel, observed continuously via `KeepAliveService` / ecosystem lifecycle.

---

## [v1.1.000] — 2026-12-16 (Initial Redesign Baseline)

*Recorded at untagged initial repository commit (`15c96c7`, `versionName = "1.1.000"` in `app/build.gradle.kts`, formerly headed `[Unreleased / Redesign] — feat/payhook-qr-redesign`). Several internal class names and UI controls introduced here were subsequently refined in `v2.2.751`–`v2.3.000`.*

### Breaking Changes
- **Webhooks removed:** Removed `WebhookDeliveryScheduler`, `WebhookDeliveryWorker`, `WebhookSender`, `WebhookRepository`, webhook tabs/settings/filters/logs/status badges, `ConfigQrParser`, and webhook OkHttp delivery paths.
- **Cloud Functions removed:** Deleted the `functions/` backend, Firebase Functions SDK dependency, and `createPairingToken` / `claimPairingToken` callables.
- **Database renamed & migrated (`paytm_webhook_queue.db` → `payhook.db` v9):** Dropped `webhook_deliveries` and webhook delivery columns while atomically migrating transaction IDs, amounts (converted to integer paise `amount_minor`), senders, source apps, UTRs, timestamps, notification metadata, and device IDs, and creating `merchant_profile` (including `base_upi_uri`).

### Added
- **Central UPI QR Generator (`Collect` tab + header shortcut):**
  - Local `merchant_profile` table (`upi_id`, `payee_name`, `default_note`, `base_upi_uri`).
  - Open-amount and fixed-amount generation using `BigDecimal` validation (`<= ₹1,00,000.00`, max 2 decimal places).
  - Live ZXing QR preview and PNG share cards via `FileProvider` (`QrShareManager`). *(Note: standalone `Copy UPI ID`, `Reset Amount`, and `MediaStore` save actions from early drafts were superseded by the `v2.2.751` dialog redesign.)*
- **Direct Firebase Auth + RTDB Instant Pairing:**
  - `130`-bit cryptographically random invitations stored as SHA-256 hashes with a 5-minute TTL, single-use claiming, idempotent same-UID resume, and strict `database.rules.json` role enforcement (`RELAY` / `VIEWER` only).
  - Firebase Emulator security rules test suite (`firebase-tests/rtdb.rules.test.mjs`).
- **WorkManager Firebase Sync Retry:**
  - `@HiltWorker` `FirebaseSyncWorker` + `FirebaseSyncScheduler` wired into capture and boot recovery paths.
- **5-Tab Navigation & Detail Sheet:**
  - `Home`, `Activity`, `Collect`, `Devices`, and `Settings` tabs; separated capture and sync status rows in `TransactionDetailSheet`; Light/Dark/System theme controls.

### Fixed
- Prevented false merging of distinct payments sharing sender name and amount when UTRs differ.
- Prevented late SMS enrichment from mutating original transaction timestamps or auto-merging ambiguous UTR-less notifications (retained as `UNMATCHED` for user review).
- Separated capture lifecycle (`CAPTURED`, `ENRICHED`, `UNMATCHED`, `IGNORED`) from cloud sync lifecycle (`LOCAL_ONLY`, `SYNC_PENDING`, `SYNCED`, `SYNC_FAILED`).
- Unified client token normalization and SHA-256 hashing across QR scan and manual code entry.
