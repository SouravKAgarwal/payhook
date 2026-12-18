# PayHook Architecture

PayHook is structured as a single Android application module (`:app`) organized around clean architectural boundaries under `com.codily.payhook`: **`di/`**, **`core/`**, **`domain/`**, **`data/`**, and **`features/`**. Android Manifest entry points remain at the package root and delegate immediately into Hilt-injected coordinators, repositories, and ViewModels.

---

## High-Level System Topology

```mermaid
flowchart TD
    Entry["Manifest Entry Points<br/>(MainActivity, OnboardingActivity, PaytmNotificationListener,<br/>SmsReceiver, KeepAliveService, BootReceiver)"]
    Features["features/<br/>(Home, Activity, Collect QR, Devices, Settings,<br/>TransactionDetail, BiometricLock)"]
    Domain["domain/<br/>(Repository Interfaces, Pure Rules, Models)"]
    Capture["data/capture/ & data/sync/<br/>(SmsEnrichmentCoordinator, PaymentCaptureCoordinator,<br/>PaymentAlertNotifier, FirebaseSyncWorker)"]
    Local["data/local/ & data/qr/<br/>(PayHookDatabaseHelper, TransactionDao, MerchantProfileDao,<br/>SecurePreferencesStore, ZxingQrGenerator, UpiQrImageDecoder)"]
    Remote["data/remote/ & data/repository/<br/>(DefaultEcosystemCoordinator, Firebase*Repository,<br/>DefaultAppUpdateRepository)"]

    Entry --> Features
    Entry --> Capture
    Features --> Domain
    Capture --> Domain
    Capture --> Local
    Capture --> Remote
    Remote --> Domain
    Remote --> Local
```

---

## Package Breakdown (`app/src/main/java/com/codily/payhook`)

| Package / Layer | Key Components | Responsibilities |
| --- | --- | --- |
| **Root entry points** | `PayHookApplication`, `MainActivity`, `OnboardingActivity`, `PaytmNotificationListener`, `SmsReceiver`, `BootReceiver`, `KeepAliveService` | Hilt application & `HiltWorkerFactory` setup, role onboarding, edge-to-edge 5-tab shell, notification/SMS broadcast capture, reboot recovery, and `specialUse` foreground service lifecycle |
| **`di/`** | `CoroutinesModule`, `DatabaseModule`, `NetworkModule`, `RepositoryModule` | Hilt bindings for `@ApplicationScope`, `@IoDispatcher`, `@DefaultDispatcher`, `@MainDispatcher`, `PayHookDatabaseHelper`, TLS-modern `OkHttpClient`, and repository interfaces |
| **`core/`** | `BoundedTtlCache`, `Formatters`, `NetworkMonitor`, `ThemeHelper`, `PayHookDiagnosticsLogger`, `PermissionHelper`, `SecurityRedactor`, `QrShareManager`, `TransactionLogExporter` | Reusable concurrency-safe caches, minor-unit/date/token formatters, network callbacks, DayNight theming, masked diagnostics (`80` events max), CSV formula-injection neutralization, and PNG card export via `FileProvider` |
| **`domain/`** | `AuthRepository`, `DeviceRepository`, `EcosystemCoordinator`, `PairingRepository`, `PreferencesRepository`, `QrGenerationRepository`, `SharedQrRepository`, `SharedTransactionRepository`, `TransactionRepository`, `AppUpdateRepository`, `TransactionParser`, `SmsMatcherRules`, `TransactionMerger`, `UpiUriBuilder`, `PairingTokenCodec`, `PairingInvitationRules`, `AppUpdateRules`, `EcosystemModels`, `TransactionModels` | Pure Kotlin business models, repository contracts, payment notification/SMS parsing, DLT anti-spoofing, cross-source merging, NPCI `upi://pay` construction/validation, 130-bit pairing token rules, and HTTPS/SHA-256 update verification rules |
| **`data/local/`** | `PayHookDatabaseHelper`, `LegacyDatabaseMigrator`, `TransactionDao`, `MerchantProfileDao`, `SecurePreferencesStore` | `payhook.db` (v9, WAL mode) schema & atomic legacy migration, transactional UTR deduplication/enrichment, SQL stats aggregation, batch sync updates, and `Context.MODE_PRIVATE` `SharedPreferences` (`webhook_secure_prefs`) with volatile caching and cloud-backup exclusion |
| **`data/capture/`** | `SmsEnrichmentCoordinator`, `PaymentCaptureCoordinator`, `PaymentAlertNotifier` | Immediate notification & SMS capture without artificial hold timers, cross-source 12-digit UTR enrichment (with `READ_SMS` inbox fallback), payment notifications, and Indian-numbering-scale TTS (*Soundbox*) announcements |
| **`data/qr/`** | `ZxingQrGenerator`, `UpiQrImageDecoder`, `MerchantProfileRepository` | Off-main-thread ZXing QR rendering (`720×720`, `ErrorCorrectionLevel.M`, margin `4`), multi-pass gallery QR decoding, and `merchant_profile` persistence |
| **`data/remote/` & `data/sync/`** | `FirebaseClients`, `FirebaseSchema`, `FirebaseSyncScheduler`, `FirebaseSyncWorker` | Firebase Auth/RTDB wrappers, RTDB key sanitization/mapping, and WorkManager `@HiltWorker` flushing `SYNC_PENDING` / `SYNC_FAILED` batches (`limit = 50`, exponential 30s backoff) once connected |
| **`data/repository/`** | `DefaultEcosystemCoordinator`, `LocalTransactionRepository`, `SecurePreferencesRepository`, `FirebaseAuthRepository`, `FirebaseDeviceRepository`, `FirebasePairingRepository`, `FirebaseSharedQrRepository`, `FirebaseSharedTransactionRepository`, `DefaultAppUpdateRepository` | Reactive `StateFlow<EcosystemSnapshot>` single source of truth merging SQLite and RTDB feeds, Owner/Relay/Viewer capability resolution, device revocation handling, amount-free shared QR sync, and RTDB + OkHttp REST update checking/downloading |
| **`features/shell/`** | `BiometricLockController` | Full-screen biometric and device-credential (`PIN`/Pattern/Password) overlay with a `60,000 ms` background grace period and modality-aware prompt labels |
| **`features/home/`** | `HomeViewModel`, `HomeTabController` | Time-of-day device greeting (plain non-clickable text), today's matched total (`amount_minor`), 4 quick actions (`My QR`, `Activity`, `Devices`, `Export`), 5 recent payments, setup banner, and update banner |
| **`features/activity/`** | `ActivityViewModel`, `TransactionsTabController`, `UnifiedTransactionAdapter` | `250 ms` debounced search, `DateRangeFilter` & device filter bottom sheet, off-main-thread date grouping on `@DefaultDispatcher`, and relative `Today`/`Yesterday`/`dd MMM yyyy · hh:mm a` rows |
| **`features/qr/`** | `QrViewModel`, `QrScreenController`, `QrUiState` | Local merchant profile modal, Open vs. Fixed amount modal (`₹100`/`₹200`/`₹500`/`₹1,000` presets), QR scan/upload import, bitmap caching, PNG share sheet, and read-only team QR with local amount overrides |
| **`features/devices/`** | `DevicesViewModel`, `ConnectedDevicesController`, `ConnectedDeviceAdapter` | Owner account sign-in/out, bottom-sheet pairing drawer (`Join a store` / `Admin sign in` + `RELAY`/`VIEWER` invite generation), role editing, device renaming, revocation, shared feed auto-publish toggle, and `DevicesViewModel` batch sync / sync count state |
| **`features/settings/`** | `SettingsViewModel`, `SettingsTabController` | Notification/SMS/anti-spoof/alert/TTS/biometric switches, System/Light/Dark segmented appearance selector, Capture Permissions dialog trigger, onboarding re-entry, CSV/JSON export, and local log clearing |
| **`features/transactiondetail/`** | `TransactionDetailViewModel`, `TransactionDetailSheet` | Bottom sheet displaying formatted amount, sender, source app, receiving device, copyable UTR, separated **Detected via** / **Cloud backup** rows, and local/remote deletion |

---

## Shell, Navigation & Security Boundaries

`MainActivity` enables edge-to-edge system bars, applies `WindowManager.LayoutParams.FLAG_SECURE` (preventing screenshots/screen-sharing of payment records), configures `filterTouchesWhenObscured="true"` in `activity_main.xml`, and binds a 5-destination bottom navigation shell (`res/menu/bottom_nav_menu.xml`):

1. **`nav_home` (`tab_home.xml`)** — Daily collection summary, quick actions, update banner, and 5 most recent transactions.
2. **`nav_transactions` (`tab_transactions.xml`)** — Searchable, filterable, date-grouped payment feed opening `TransactionDetailSheet`.
3. **`nav_collect` (`tab_collect.xml`)** — Central UPI QR generator and share controls, also reachable from any other tab via the header **Open My UPI QR** button (`btnTopCollectQr`).
4. **`nav_devices` (`screen_connected_devices.xml`)** — Ecosystem pairing, device management, Owner account controls, auto-publish toggle, and shared feed management.
5. **`nav_system` (`tab_system.xml`)** — Listener, SMS, Soundbox, biometric lock, appearance, permissions, setup wizard, and log export/clear controls.

Back navigation follows a deterministic priority order in `MainActivity.resolveBackAction`:
1. If locked (`BiometricLockController`), exit the app immediately.
2. If on `Activity` with the search bar open, collapse search and clear the query.
3. If on any tab other than `Home`, return to `nav_home`.
4. Otherwise exit the app.

---

## Runtime Execution Lifecycles

### 1. Immediate Payment Capture & Cross-Source Enrichment
1. **Notification ingress (`PaytmNotificationListener`):** Filters against `TransactionParser.SUPPORTED_PAYMENT_PACKAGES`, extracts title/big-text/sub-text, parses incoming payment notifications (`TransactionParser.parse`), and dispatches to `SmsEnrichmentCoordinator.onNotificationPayment` (deduplicated for `60 s` via `BoundedTtlCache`). If the notification lacks a UTR, the coordinator checks recent in-memory SMS entries (`5 min` TTL) and falls back to `READ_SMS` inbox queries (`-120 s` to `+60 s`, max 25 rows) before persisting.
2. **SMS ingress (`SmsReceiver`):** Uses `goAsync()` with an `8 s` coroutine timeout (`withTimeoutOrNull(8.seconds)`) on `@IoDispatcher`. `SmsEnrichmentCoordinator.processIncomingSmsFromIo` enforces DLT anti-spoofing (`SmsMatcherRules.isAllowedSmsSender`) when enabled, deduplicates via `BoundedTtlCache`, records UTR-bearing SMS payloads for notification enrichment, and parses standalone credit SMS (`TransactionParser.parseCreditSms`).
3. **Atomic persistence & alerts (`PaymentCaptureCoordinator`):** Calls `TransactionDao.enqueueOrMerge` using minor units (`amount_minor`), fires `PaymentAlertNotifier.onLocalPaymentCaptured` for newly inserted records, notifies `TransactionRepository.dataChangedFlow`, and publishes immediately to RTDB if authorized—or schedules `FirebaseSyncScheduler.enqueuePendingSync` on failure/offline state.

### 2. Ecosystem State, Updates & Foreground Maintenance
- **`DefaultEcosystemCoordinator`:** Started once (`AtomicBoolean`) on `MainActivity` initialization; prunes records older than `TransactionRetentionPolicy.DEFAULT_DAYS` (`30`), merges local SQLite rows with RTDB `ecosystems/{ownerUid}/transactions` (`EcosystemSnapshot.sharedTransactions` via `TransactionMerger.merge`), monitors `NetworkMonitor`, handles remote device revocations (`onDeviceRevoked`), and observes `DefaultAppUpdateRepository.observeUpdates()` unconditionally alongside REST fallback checks (`checkForUpdateViaRest`, `30 s` cooldown).
- **`KeepAliveService` & `BootReceiver`:** `KeepAliveService` runs as a `specialUse` foreground service (`payhook_keepalive`), requests `NotificationListenerService.requestRebind` on start, and prunes expired local records every `12 hours`. `BootReceiver` restarts `KeepAliveService` (when capture is active and permission is granted) and enqueues `FirebaseSyncScheduler` on `ACTION_BOOT_COMPLETED` (its `AndroidManifest.xml` intent filter registers `BOOT_COMPLETED`; `BootReceiver.kt` also includes a branch for `ACTION_MY_PACKAGE_REPLACED`).
