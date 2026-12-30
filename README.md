# PayHook

**PayHook** is a native Android application for **UPI QR payment collection** and **real-time payment alert management**, synchronized across multi-device store setups directly via Firebase Authentication and Firebase Realtime Database (RTDB)—with no Cloud Functions or custom backend server required.

---

## Core Capabilities

1. **Collect (UPI QR Generator & Sharing)**
   - Configure a local merchant profile (`upi_id`, `payee_name`, optional default note) manually, by pasting a `upi://pay?...` link, by scanning a QR with ML Kit Code Scanner, or by importing an existing QR image/poster (`UpiQrImageDecoder`).
   - Switch between **Open amount** (`mam=0.01`, preserving original NPCI signatures on unmodified uploaded QRs) and **Fixed amount** (validated strictly with `BigDecimal` up to `₹1,00,000.00`, max 2 decimal places).
   - Tap the QR for a fullscreen preview, share a branded `960×1220` PNG payment card via Android Sharesheet (`QrShareManager` + `FileProvider`), and publish the **amount-free merchant QR** from an Admin/Owner phone to all connected `RELAY` and `VIEWER` devices (while allowing local temporary amount overrides per device).
   - Generating, importing, or displaying a QR code **never** writes a transaction or marks a payment received.

2. **Real-Time Payment Capture, Durable Outbox & Async SMS Enrichment**
   - `PaytmNotificationListener` filters group-summary/ongoing flags, captures incoming credit alerts from Paytm, Paytm for Business, PhonePe, PhonePe Business, Google Pay, Google Pay for Business, BharatPe, BharatPe Merchant, and BHIM, and offloads parsing off the binder thread via `SmsEnrichmentCoordinator` (never dropping distinct simultaneous payments based on amount or template text similarity).
   - `SmsReceiver` (`goAsync()`, 8-second timeout) and `SmsEnrichmentCoordinator` validate bank SMS sender headers against Indian DLT anti-spoofing rules (`SmsMatcherRules` — always enforced when a credit SMS lacks a UTR), extract 12-digit UTR/RRN numbers (allowing UTR-less SMS only for named, non-promotional UPI credit alerts), alert immediately on the first arriving source, and reconcile SMS and UPI notifications 1-to-1 in SQLite (`TransactionDao.findCounterpartsLocked` / `applyAsyncEnrichment`, `payload_version` fenced, zero duplicate alert).
   - `PaymentCaptureCoordinator` atomically commits the `transactions` row (attributed via `captured_by_uid`) and a `sync_outbox` entry inside per-store SQLite (`p-<store key>.db` / standalone `payhook.db`, `DB_VERSION = 12`, WAL mode), dispatches `PaymentAlertNotifier` (per-event grouped notifications + FIFO `TextToSpeech.QUEUE_ADD` queue with burst summaries), and wakes `OutboxSyncManager` for 4-worker account-isolated publishing while `PipelineMetrics` captures monotonic stage counts and p50/p95/p99 latencies.

3. **Home Dashboard, Activity & Export**
   - **Home:** Time-of-day device greeting, today's matched total (`amount_minor` paise integer arithmetic) with synchronized loading placeholders (`—` / `Loading payments` / `Sync delayed` after 12 seconds), quick actions (**My QR**, **Activity**, **Devices**, **Export** for CSV/JSON export via `TransactionLogExporter`), 5 most recent payments, setup readiness banner, and in-app update banner.
   - **Activity:** Debounced search (`250 ms`), Date (`All dates`, `Today`, `Last 7 days`, `Last 30 days`) and Device filter bottom sheet, date-grouped transaction list with synchronized loading skeletons (`Waiting for store payments` on 12-second delay) and infinite scrolling across local SQLite (`200`/page) and Firebase RTDB (`100`/page via `endBefore`), relative subtitles (`Today` / `Yesterday` / `dd MMM yyyy · hh:mm a`), and detailed inspection sheet (`TransactionDetailBottomSheet`) separating **Detected via** (`capture_status`) from **Cloud backup** (`sync_status`). Totals automatically load today’s pages in the background without blocking live payment alerts. Owner exports include deduplicated local and shared history across all pages. Other roles export only local history.

4. **Multi-Device Ecosystem & Serverless Updates**
   - **Instant Pairing:** Owners generate 130-bit Base32 invitations (`PHK-...`) stored exclusively as SHA-256 hashes with a 5-minute TTL (`PairingTokenCodec`, `FirebasePairingRepository`) and claimed atomically by `RELAY` or `VIEWER` devices via QR scan or manual code entry.
   - **Resilient Outbox & Incremental Cloud Sync:** `OutboxSyncManager` drains `sync_outbox` concurrently (4 workers, 30s leases, exponential backoff with jitter, process-death lease recovery, and idempotent `transactions/{key}` RTDB writes), backed by `FirebaseSyncWorker` (`@HiltWorker`), `NetworkMonitor`, and `ChildEventListener` incremental streams + keyset pagination on paired receivers.
   - **Self-Hosted APK Updates:** `DefaultAppUpdateRepository` observes `app_config/update` via RTDB (with a cooldown-guarded OkHttp REST fallback), verifies downloaded APKs by SHA-256, and hands off installation via `FileProvider`.

---

## Technology Stack

| Layer | Technology / Version |
| --- | --- |
| **Platform** | Android `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37` |
| **Language & Build** | Kotlin `2.5.0` (`KOTLIN_2_4`), Gradle `9.9.3`, AGP `9.5.3`, KSP `2.3.15`, Java `11` bytecode (JDK `25` in CI) |
| **UI** | Jetpack Compose, Material 3, and Server-Driven UI (`app_config/sdui/published`, bundled fallback, and Next.js `admin-web` SDUI Studio) with System/Light/Dark themes |
| **Architecture & DI** | Layered MVVM (`di/`, `core/`, `domain/`, `data/`, `features/`), Hilt `2.61`, Coroutines `1.11.0`, Lifecycle `2.11.1` |
| **Local Persistence** | SQLite (per-store payment files `p-<store key>.db` and standalone/legacy `payhook.db`, `DB_VERSION = 12`, WAL mode + `sync_outbox`) + `SecurePreferencesStore` (`Context.MODE_PRIVATE`, backup-excluded) |
| **Cloud Backend** | Firebase BOM `35.3.0` (Firebase Auth Email/Password, Firebase Realtime Database + `database.rules.json`) |
| **Background & Networking** | WorkManager `2.12.0` (`androidx.hilt:hilt-work` `1.4.0`), `KeepAliveService` (`specialUse`), `BootReceiver`, OkHttp `5.5.1` |
| **QR & Security** | ZXing Core `3.6.0`, ML Kit Code Scanner `16.1.0`, AndroidX Biometric `1.4.0`, `FLAG_SECURE`, SHA-256 hashed pairing tokens |
| **Testing** | JUnit 4, Robolectric `4.18.1`, MockK `1.14.13`, `kotlinx-coroutines-test`, Espresso, `@firebase/rules-unit-testing` `^3.0.4`, Vitest (`admin-web`), Python `unittest` (`.github/scripts`) |

---

## Quick Start

### Upgrading an existing store

After upgrading from a version that treated unpaired accounts as owners, existing unpaired users must confirm their role once. Store owners choose Admin and sign in. Staff choose Team. A linked team account cannot register an Admin store or publish outside its paired store, and existing store owners cannot claim team invitations. Disconnecting signs out.

Choose Team with a different email for each team member. All active members share the store history and see device names in Activity. After reinstall, choose Team and sign in with the same email to restore the last active pairing. A fresh invitation is needed if no recovery link was saved.

Every new upload requires the signed-in Firebase UID, and outbox retries are isolated to rows captured by the active UID. New clients omit email addresses from payments and device records. Older UID-based builds can still send a matching email. Upgrade all capturing phones. Existing payments without verified account details remain unattributed and cannot be uploaded by the new account. Uninstalling removes unsynced local data.

Payments and pending uploads are isolated by store. Older databases do not record the owner of each payment. Export local-only history before upgrading. Unassigned rows stay on the phone and are excluded from the signed-in feed and automatic uploads. Deploy the updated database rules with the admin studio to enforce sequential publishing.

### 1. Firebase Configuration
1. Place a valid `google-services.json` inside `app/` (`app/google-services.json` is gitignored).
2. In your Firebase project, enable **Email/Password** and disable **Anonymous** in Firebase Authentication. Choose Admin on each trusted device and use the same email and password to share payment history. Each installation has its own device ID and full owner access. For restricted access choose Team, sign in with a separate email and pair with a fresh invitation. Existing anonymous team devices must pair again.
3. Verify and deploy RTDB security rules ([database.rules.json](database.rules.json)):
   ```powershell
   npm --prefix firebase-tests install
   npm --prefix firebase-tests run test:emulator
   npx -y firebase-tools@latest deploy --only database
   ```

### 2. Build & Test Locally (Windows PowerShell)
If `app/google-services.json` is present locally:
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug :app:assembleDebug --console=plain --no-daemon
```

If running CI-parity verification **without** `app/google-services.json` (matching [.github/workflows/ci.yml](.github/workflows/ci.yml)):
```powershell
.\gradlew.bat :app:testDebugUnitTest :app:compileDebugAndroidTestKotlin :app:lintDebug :app:assembleDebug -x :app:processDebugGoogleServices --console=plain --no-daemon
```

### 3. Release Signing & CI/CD
Release builds fail closed via `:app:verifyReleaseSigning` unless signing credentials are supplied via environment variables (`PAYHOOK_KEYSTORE_PATH`, `PAYHOOK_KEYSTORE_PASSWORD`, `PAYHOOK_KEY_ALIAS`, `PAYHOOK_KEY_PASSWORD`) or a root `keystore.properties` file.

Tagging `v*` (or dispatching [.github/workflows/release.yml](.github/workflows/release.yml)) runs the RTDB rules emulator gate, unit tests, `androidTest` compilation, Lint, signed release APK build with v1–v4 `apksigner` and `aapt2` badging verification, GitHub Release publishing via `gh`, and `app_config/update` publication via [.github/scripts/firebase_rtdb.py](.github/scripts/firebase_rtdb.py).

---

## Documentation

| Document | Scope |
| --- | --- |
| [ARCHITECTURE.md](docs/ARCHITECTURE.md) | Package layout, Compose/SDUI shell, MVVM/Hilt boundaries, capture/sync flows, and `admin-web` studio |
| [DATABASE.md](docs/DATABASE.md) | `payhook.db` v12 schema, per-store `p-<store key>.db` isolation, `sync_outbox`, indexes, capture/enrichment rules, and migrations |
| [FIREBASE_SETUP.md](docs/FIREBASE_SETUP.md) | Firebase Auth, RTDB data model (`transactions`, `devices`, `shared_qr`, `team_stores`, `app_config/sdui`), `database.rules.json`, and CI helper |
| [PAIRING.md](docs/PAIRING.md) | 130-bit invitations, SHA-256 hashing, atomic RTDB claim flow, team restore, and revocation |
| [QR_PAYMENTS.md](docs/QR_PAYMENTS.md) | `UpiUriBuilder`, `BigDecimal` validation, QR decoding, sharing cards, and team QR sync |
| [PERMISSIONS.md](docs/PERMISSIONS.md) | Manifest permissions, foreground service channels, `FileProvider`, and app hardening |
| [TESTING.md](docs/TESTING.md) | `112` Android unit tests, `9` Firebase Emulator RTDB rules tests, `16` `admin-web` tests, CI gates, and device checklist |
| [CHANGELOG.md](CHANGELOG.md) | Chronological release history (`v1.1.000` baseline through `v2.3.009`) |
