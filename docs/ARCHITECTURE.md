# PayHook Architecture

PayHook is structured as a single Android application module (`:app`) organized around clean architectural boundaries under `com.codily.payhook`: **`di/`**, **`core/`**, **`domain/`**, **`data/`**, and **`features/`**. Android Manifest entry points remain at the package root and delegate immediately into Hilt-injected coordinators, repositories, and ViewModels.

---

## High-Level System Topology

```mermaid
flowchart TD
    Entry["Manifest Entry Points<br/>(MainActivity, OnboardingActivity, PaytmNotificationListener,<br/>SmsReceiver, KeepAliveService, BootReceiver)"]
    Features["features/<br/>(Home, Activity, Collect QR, Devices, Settings,<br/>TransactionDetail, BiometricLock)"]
    Domain["domain/<br/>(Repository Interfaces, Pure Rules, Models)"]
    Capture["data/capture/ & data/sync/<br/>(SmsEnrichmentCoordinator, PaymentCaptureCoordinator,<br/>PaymentAlertNotifier, OutboxSyncManager, FirebaseSyncWorker)"]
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
| **`core/`** | `BoundedTtlCache`, `Formatters`, `NetworkMonitor`, `ThemeHelper`, `PayHookDiagnosticsLogger`, `PipelineMetrics`, `PermissionHelper`, `SecurityRedactor`, `QrShareManager`, `TransactionLogExporter` | Concurrency-safe utility caches, minor-unit/date/token formatters, network callbacks, theme mode normalization, masked diagnostics (`80` events max, `verboseEnabled` off by default), monotonic pipeline telemetry (`PipelineMetrics`), CSV formula-injection neutralization, and PNG card export via `FileProvider` |
| **`domain/`** | `AuthRepository`, `DeviceRepository`, `EcosystemCoordinator`, `PairingRepository`, `PreferencesRepository`, `QrGenerationRepository`, `SharedQrRepository`, `SharedTransactionRepository`, `TransactionRepository`, `AppUpdateRepository`, `TransactionParser`, `SmsMatcherRules`, `TransactionMerger`, `UpiUriBuilder`, `PairingTokenCodec`, `PairingInvitationRules`, `AppUpdateRules`, `EcosystemModels`, `TransactionModels` | Pure Kotlin business models (`OutboxEntry`, `ClaimedOutboxWork`, `RemoteFeedEvent`, `TransactionRecord`), repository contracts, payment notification/SMS parsing with rejection diagnostics, DLT anti-spoofing, 1-to-1 cross-source merging, NPCI `upi://pay` rules, 130-bit pairing token rules, and HTTPS/SHA-256 update verification rules |
| **`data/local/`** | `PayHookDatabaseHelper`, `LegacyDatabaseMigrator`, `TransactionDao`, `MerchantProfileDao`, `SecurePreferencesStore` | `payhook.db` (v11, WAL mode) schema, `sync_outbox` queue, atomic legacy/`v8`–`v10`→`v11` migration with deterministic ID/key normalization and outbox backfill, transactional capture/enrichment & lease management, SQL stats aggregation, and `Context.MODE_PRIVATE` `SharedPreferences` (`webhook_secure_prefs`) |
| **`data/capture/`** | `SmsEnrichmentCoordinator`, `PaymentCaptureCoordinator`, `PaymentAlertNotifier` | Binder-offloaded capture without content-similarity suppression caches, non-blocking critical path commit + outbox wake-up, asynchronous `READ_SMS` inbox enrichment by `record.id`, per-event grouped notifications (`2100 + hash % 100_000`), unified alert dedup (`seenAlertEventKeys`), and bounded FIFO TTS queue (`QUEUE_ADD`) |
| **`data/qr/`** | `ZxingQrGenerator`, `UpiQrImageDecoder`, `MerchantProfileRepository` | Off-main-thread ZXing QR rendering (`720×720`, `ErrorCorrectionLevel.M`, margin `4`), multi-pass gallery QR decoding, and `merchant_profile` persistence |
| **`data/remote/` & `data/sync/`** | `FirebaseClients`, `FirebaseSchema`, `OutboxSyncManager`, `FirebaseSyncScheduler`, `FirebaseSyncWorker` | Firebase Auth/RTDB wrappers (`.info/serverTimeOffset` monitoring), RTDB schema mapping, shared 4-worker bounded-concurrency outbox publisher (`OutboxSyncManager`) with leases/backoff/version fencing, and `@HiltWorker` `FirebaseSyncWorker` recovery |
| **`data/repository/`** | `DefaultEcosystemCoordinator`, `LocalTransactionRepository`, `SecurePreferencesRepository`, `FirebaseAuthRepository`, `FirebaseDeviceRepository`, `FirebasePairingRepository`, `FirebaseSharedQrRepository`, `FirebaseSharedTransactionRepository`, `DefaultAppUpdateRepository` | Coalesced non-cancelling `StateFlow<EcosystemSnapshot>`, incremental `ChildEventListener` (`RemoteFeedEvent`) streams, keyset `endBefore` pagination (`fetchOlderTransactions`), idempotent `transactions/{key}` writes, Owner/Relay/Viewer capability resolution, device revocation handling, amount-free shared QR sync, and RTDB + OkHttp REST update checking/downloading |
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

### 1. Low-Latency Capture, Durable Outbox & Async Enrichment
1. **Notification ingress (`PaytmNotificationListener`):** Ignores `FLAG_ONGOING_EVENT`, `FLAG_FOREGROUND_SERVICE`, and `FLAG_GROUP_SUMMARY` flags, filters against `TransactionParser.SUPPORTED_PAYMENT_PACKAGES`, extracts title/big-text/sub-text plus `sbn.key`, `sbn.postTime`, and `notification.when`, and immediately offloads to `@IoDispatcher` via `SmsEnrichmentCoordinator.onNotificationReceived`. Distinct payments sharing amounts or text are never suppressed by content-similarity caches.
2. **SMS ingress (`SmsReceiver`):** Uses `goAsync()` with an `8 s` coroutine timeout (`withTimeoutOrNull(8.seconds)`) on `@IoDispatcher`. `SmsEnrichmentCoordinator` enforces DLT anti-spoofing (`SmsMatcherRules.isAllowedSmsSender`) when enabled, parses bank credits via `TransactionParser.parseCreditSmsWithDiagnostics`, caches recent UTR-bearing SMS (`5 min` TTL, max 64) for fast in-memory matching, and awaits bounded outbox flush via `captureAndSyncFromIo` (`5 s` bound).
3. **Atomic commit, alerts & outbox sync (`PaymentCaptureCoordinator`, `OutboxSyncManager`):** `captureAndEnqueueOutbox` commits the `transactions` row + `sync_outbox` entry in one short SQLite WAL transaction, notifies local listeners and triggers `PaymentAlertNotifier` on newly inserted records, and signals `OutboxSyncManager.signalImmediateSync()`. When a newly inserted notification lacks a UTR, `SmsEnrichmentCoordinator` runs `queryInboxForMatch` asynchronously (`-120 s` to `+60 s`, max 25 rows) off the critical path and enriches by stable `record.id` (`applyAsyncEnrichment`, bumping `payload_version` without triggering a second alert).
4. **Concurrent cloud relay (`OutboxSyncManager` & `FirebaseSyncWorker`):** `OutboxSyncManager` drains pending items across up to `4` concurrent workers using process-prefixed SQLite leases (`30 s`), `12 s` attempt timeouts, exponential backoff with jitter (`1.5 s`–`300 s`, max 12 non-network retries), permanent-failure isolation (`FAILED_PERMANENT` for `PERMISSION_DENIED` / `VALIDATION`), and `payload_version` fencing, writing idempotently to `transactions/{key}`; offline/abandoned leases recover through `FirebaseSyncWorker` and `NetworkMonitor` callbacks.

### 2. Ecosystem State, Updates & Foreground Maintenance
- **`DefaultEcosystemCoordinator`:** Started once (`AtomicBoolean`) after onboarding completes (eager `sduiRepository` observation is deferred from cold background starts to Activity UI entry); prunes records older than `TransactionRetentionPolicy.DEFAULT_DAYS` (`30`), consumes incremental `RemoteFeedEvent` child streams (`ChildEventListener` + initial baseline) from `FirebaseSharedTransactionRepository`, coalesces local reloads and remote UI projections (`35 ms` windows) without `collectLatest` cancellation, wakes `OutboxSyncManager.onNetworkAvailable()` on reconnect, and handles remote device revocations (`onDeviceRevoked`).
- **`KeepAliveService` & `BootReceiver`:** `KeepAliveService` runs as a `specialUse` foreground service (`payhook_keepalive`), requests `NotificationListenerService.requestRebind` on start, and prunes expired local records every `12 hours`. `BootReceiver` is registered in `AndroidManifest.xml` for both `ACTION_BOOT_COMPLETED` and `ACTION_MY_PACKAGE_REPLACED` to restart `KeepAliveService` and schedule pending `FirebaseSyncScheduler` recovery work.
