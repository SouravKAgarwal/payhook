# PayHook Architecture

PayHook is structured as a single Android application module (`:app`) organized around clean architectural boundaries under `com.codily.payhook`: **`di/`**, **`core/`**, **`domain/`**, **`data/`**, and **`features/`**. Android Manifest entry points remain at the package root and delegate immediately into Hilt-injected coordinators, repositories, and ViewModels.

---

## High-Level System Topology

```mermaid
flowchart TD
    Entry["Manifest Entry Points<br/>(MainActivity, OnboardingActivity, PaytmNotificationListener,<br/>SmsReceiver, KeepAliveService, BootReceiver)"]
    Features["features/ & assets/sdui/<br/>(Compose SDUI Shell, Onboarding, Home, Activity, Collect QR,<br/>Devices, Settings, Modals, BiometricLockHelper)"]
    Domain["domain/<br/>(Repository Interfaces, Pure Rules, Models, SDUI Schema)"]
    Capture["data/capture/ & data/sync/<br/>(SmsEnrichmentCoordinator, PaymentCaptureCoordinator,<br/>PaymentAlertNotifier, OutboxSyncManager, FirebaseSyncWorker)"]
    Local["data/local/ & data/qr/<br/>(PayHookDatabaseHelper, TransactionDao, MerchantProfileDao,<br/>SecurePreferencesStore, ZxingQrGenerator, UpiQrImageDecoder)"]
    Remote["data/remote/, data/repository/ & data/sdui/<br/>(DefaultEcosystemCoordinator, Firebase*Repository,<br/>FirebaseSduiRepository, DefaultAppUpdateRepository)"]
    Studio["admin-web/<br/>(Next.js SDUI Studio -> app_config/sdui/*)"]

    Entry --> Features
    Entry --> Capture
    Features --> Domain
    Capture --> Domain
    Capture --> Local
    Capture --> Remote
    Remote --> Domain
    Remote --> Local
    Studio --> Remote
```

---

## Package Breakdown (`app/src/main/java/com/codily/payhook`)

| Package / Layer | Key Components | Responsibilities |
| --- | --- | --- |
| **Root entry points** | `PayHookApplication`, `MainActivity`, `OnboardingActivity`, `PaytmNotificationListener`, `SmsReceiver`, `BootReceiver`, `KeepAliveService` | Hilt application & `HiltWorkerFactory` setup, role onboarding, edge-to-edge Compose/SDUI 5-tab shell, notification/SMS broadcast capture, reboot/package-update recovery, and `specialUse` foreground service lifecycle |
| **`di/`** | `CoroutinesModule`, `DatabaseModule`, `NetworkModule`, `RepositoryModule`, `SduiModule` | Hilt bindings for `@ApplicationScope`, `@IoDispatcher`, `@DefaultDispatcher`, `@MainDispatcher`, per-store `TransactionDao` (`PayHookDatabaseHelper.forOwner`), TLS-modern `OkHttpClient`, kotlinx `Json`, and repository interfaces |
| **`core/`** | `BoundedTtlCache`, `Formatters`, `NetworkMonitor`, `ThemeHelper`, `SduiTheme` (`PayHookSduiTheme`), `SduiMotion`, `SduiFontRegistry`, `SduiVectorRenderer`, `PayHookDiagnosticsLogger`, `PipelineMetrics`, `PermissionHelper`, `SecurityRedactor`, `QrShareManager`, `TransactionLogExporter` | Concurrency-safe utility caches, minor-unit/date/token formatters, network callbacks, Compose theme/typography/vector rendering, masked diagnostics (`80` events max, `verboseEnabled` off by default), monotonic pipeline telemetry (`PipelineMetrics`), CSV formula-injection neutralization, and PNG card export via `FileProvider` |
| **`domain/`** | `AuthRepository`, `DeviceRepository`, `EcosystemCoordinator`, `PairingRepository`, `PreferencesRepository`, `QrGenerationRepository`, `SharedQrRepository`, `SharedTransactionRepository`, `TransactionRepository`, `AppUpdateRepository`, `SduiRepository`, `TransactionParser`, `SmsMatcherRules`, `TransactionMerger`, `UpiUriBuilder`, `PairingTokenCodec`, `PairingInvitationRules`, `AppUpdateRules`, `SduiModels`, `SduiValidator`, `SduiTemplateResolver`, `SduiConditionEvaluator`, `EcosystemModels`, `TransactionModels` | Pure Kotlin business models (`OutboxEntry`, `ClaimedOutboxWork`, `RemoteFeedEvent`, `TransactionRecord`, `SduiBundle`), repository contracts, payment notification/SMS parsing with rejection diagnostics, DLT anti-spoofing, 1-to-1 cross-source merging, NPCI `upi://pay` rules, 130-bit pairing token rules, SDUI validation/templating, and HTTPS/SHA-256 update verification rules |
| **`data/local/`** | `PayHookDatabaseHelper`, `LegacyDatabaseMigrator`, `TransactionDao`, `MerchantProfileDao`, `SecurePreferencesStore` | Per-store payment databases (`p-<store key>.db`) and standalone/legacy `payhook.db` (`DB_VERSION = 12`, WAL mode), `sync_outbox` queue, `captured_by_uid` account isolation (`ACCOUNT_OUTBOX`), atomic legacy/`v8`–`v11`→`v12` migration with deterministic ID/key normalization and outbox backfill, bidirectional SQLite SMS/UPI reconciliation (`findCounterpartsLocked`), SQL stats aggregation, and `Context.MODE_PRIVATE` `SharedPreferences` (`webhook_secure_prefs` including `admin_uid` and `@`-rejected device names) |
| **`data/capture/`** | `SmsEnrichmentCoordinator`, `PaymentCaptureCoordinator`, `PaymentAlertNotifier` | Binder-offloaded capture without in-memory SMS or content-similarity caches, immediate alert on first arriving source, non-blocking critical path commit + outbox wake-up, asynchronous `READ_SMS` inbox enrichment by `record.id`, per-event grouped notifications (`2100 + hash % 100_000`), unified alert dedup (`seenAlertEventKeys`), and bounded FIFO TTS queue (`QUEUE_ADD`) |
| **`data/qr/`** | `ZxingQrGenerator`, `UpiQrImageDecoder`, `MerchantProfileRepository` | Off-main-thread ZXing QR rendering (`720×720`, `ErrorCorrectionLevel.M`, margin `4`), multi-pass gallery QR decoding, and `merchant_profile` persistence |
| **`data/sdui/`** | `FirebaseSduiRepository`, `SduiDiskCache`, `BundledSduiLoader` | Observes `app_config/sdui/published` via RTDB + REST fallback (`30 s` cooldown), validates `minAppVersionCode` & sequential versions, caches atomically on disk, and falls back to `assets/sdui/default_bundle.json` |
| **`data/remote/` & `data/sync/`** | `FirebaseClients`, `FirebaseSchema`, `OutboxSyncManager`, `FirebaseSyncScheduler`, `FirebaseSyncWorker` | Firebase Auth/RTDB wrappers (`.info/serverTimeOffset` monitoring), UID-attributed RTDB schema mapping (omitting `capturedByEmail`), shared 4-worker bounded-concurrency account-isolated outbox publisher (`OutboxSyncManager`) with leases/backoff/version fencing, and `@HiltWorker` `FirebaseSyncWorker` recovery |
| **`data/repository/`** | `DefaultEcosystemCoordinator`, `LocalTransactionRepository`, `SecurePreferencesRepository`, `FirebaseAuthRepository`, `FirebaseDeviceRepository`, `FirebasePairingRepository`, `FirebaseSharedQrRepository`, `FirebaseSharedTransactionRepository`, `DefaultAppUpdateRepository` | Coalesced non-cancelling `StateFlow<EcosystemSnapshot>` (`isSharedLoaded` + 12s `isSharedLoadDelayed`), incremental `ChildEventListener` (`RemoteFeedEvent`) streams, keyset `endBefore` pagination (`fetchOlderTransactions`) & guarded `todayJob` backfill (`requestTodayRemote`), idempotent `transactions/{key}` writes, separated Admin/Team sign-in (`signIn`) & `team_stores` restoration, owner/team cross-role guards, device revocation handling, amount-free shared QR sync, and RTDB + OkHttp REST update checking/downloading |
| **`features/shell/`** | `PayHookAppShell`, `PayHookModals`, `BiometricLockHelper` | Responsive Compose/SDUI navigation shell (bottom bar on phones, `NavigationRail` at `>= 600.dp`), modal sheets/dialogs (`PayHookOverlayModal`), and full-screen biometric/device-credential lock overlay (`60,000 ms` grace period) |
| **`features/onboarding/` & `features/sdui/`** | `OnboardingScreen`, `SduiRenderer`, `SduiDomainWidgets`, `SduiPrimitiveWidgets` | Role-first onboarding (`Admin` vs `Team`, no standalone path), SDUI node/layout interpreter, width-aware `drawBehind` `SduiShimmerRow` skeletons (`recent`, `date`, `transaction`), and domain composite widgets |
| **`features/home/`** | `HomeViewModel`, `HomeGreetingFormatter` | Time-of-day device greeting, today's matched total (`amount_minor`) with synchronized loading placeholders (`—` / `Loading payments` / `Sync delayed`), quick actions (`My QR`, `Activity`, `Devices`, `Export`), 5 recent payments, setup banner, and update banner |
| **`features/activity/`** | `ActivityViewModel`, `TransactionListGrouper` | Synchronous `searchQuery` input with `250 ms` debounced list filtering, `DateRangeFilter` & device filter bottom sheet, off-main-thread date grouping on `@DefaultDispatcher`, and relative `Today`/`Yesterday`/`dd MMM yyyy · hh:mm a` rows |
| **`features/qr/`** | `QrViewModel`, `QrUiState` | Local merchant profile modal, Open vs. Fixed amount modal (`₹100`/`₹200`/`₹500`/`₹1,000` presets), QR scan/upload import, bitmap caching, PNG share sheet, and read-only team QR with local amount overrides |
| **`features/devices/`** | `DevicesViewModel`, `DeviceDisplayRules` | Owner account sign-in/out (`ownerName`, never email), pairing drawer (`Join a store` / `Admin sign in` + `RELAY`/`VIEWER` invite generation), role editing, device renaming (`@` rejected), revocation, shared feed auto-publish toggle, and manual outbox sync and sync counts |
| **`features/settings/`** | `SettingsViewModel` | Reactive preference flows (`preferencesChangedFlow`), notification/SMS/anti-spoof/alert/TTS/biometric switches, System/Light/Dark segmented appearance selector, Capture Permissions dialog trigger, onboarding re-entry, CSV/JSON export, and local log clearing |
| **`features/transactiondetail/`** | `TransactionDetailViewModel` | Drives `TransactionDetailBottomSheet` displaying formatted amount, sender, source app, receiving device name, copyable UTR, separated **Detected via** / **Cloud backup** rows, and owner-gated remote + local deletion |
| **`admin-web/`** | Next.js SDUI Studio (`src/app/studio/`, `src/lib/sdui/`, `src/lib/firebase/sduiStore.ts`) | Web workbench for editing all 19 SDUI screens, light/dark tokens, vector icons, and navigation bundles, saving drafts, and publishing sequential `bundleVersion` updates to `app_config/sdui/published` |

---

## Shell, Navigation & Security Boundaries

`MainActivity` enables edge-to-edge system bars, applies `WindowManager.LayoutParams.FLAG_SECURE` (preventing screenshots/screen-sharing of payment records), and renders `PayHookAppShell` from the active `SduiBundle`:

1. **`nav_home` (`tab_home`)** — Daily collection summary, quick actions, update banner, and 5 most recent transactions.
2. **`nav_transactions` (`tab_activity`)** — Searchable, filterable, date-grouped payment feed opening `TransactionDetailBottomSheet`.
3. **`nav_collect` (`tab_collect`)** — Central UPI QR generator and share controls, also reachable from any other tab via the `SduiTopHeader` **Open My UPI QR** shortcut.
4. **`nav_devices` (`tab_devices`)** — Ecosystem pairing, device management, Owner account controls, auto-publish toggle, and shared feed management.
5. **`nav_system` (`tab_settings`)** — Listener, SMS, Soundbox, biometric lock, appearance, permissions, setup wizard, and log export/clear controls.

Back navigation follows a deterministic priority order in `MainActivity.resolveBackAction`:
1. If locked (`BiometricLockHelper`), exit the app immediately.
2. If on `Activity` (`nav_transactions`) with the search bar open, collapse search and clear the query.
3. If on any tab other than `Home` (`nav_home`), return to `nav_home`.
4. Otherwise exit the app.

---

## Runtime Execution Lifecycles

### 1. Low-Latency Capture, Durable Outbox & SQLite Reconciliation
1. **Notification ingress (`PaytmNotificationListener`):** Ignores `FLAG_ONGOING_EVENT`, `FLAG_FOREGROUND_SERVICE`, and `FLAG_GROUP_SUMMARY` flags, filters against `TransactionParser.SUPPORTED_PAYMENT_PACKAGES`, extracts title/big-text/sub-text plus `sbn.key`, `sbn.postTime`, and `notification.when`, and immediately offloads to `@IoDispatcher` via `SmsEnrichmentCoordinator.onNotificationReceived`. Distinct payments sharing amounts or text are never suppressed by content-similarity caches.
2. **SMS ingress (`SmsReceiver`):** Uses `goAsync()` with an `8 s` coroutine timeout (`withTimeoutOrNull(8.seconds)`) on `@IoDispatcher`. `SmsEnrichmentCoordinator` enforces `SmsMatcherRules.isAllowedSmsSender` unconditionally when `utr == null` (and when SMS anti-spoofing is enabled), parses bank credits via `TransactionParser.parseCreditSmsWithDiagnostics` (rejecting `UNCONFIRMED_CREDIT` phrasing and requiring named, non-promotional `UPI` + `credited` messages when `utr == null`), and awaits bounded outbox flush via `captureAndSyncFromIo` (`5 s` bound).
3. **Atomic commit, immediate alert & SQLite reconciliation (`PaymentCaptureCoordinator`, `TransactionDao`):** `captureAndEnqueueOutbox` commits the `transactions` row + `sync_outbox` entry in one short SQLite WAL transaction, notifies local listeners, dispatches `PaymentAlertNotifier` immediately on whichever source arrives first (UPI notification or bank SMS), reconciles opposite sources 1-to-1 in SQLite (`findCounterpartsLocked` over `±180 s`, consuming the paired counterpart without a second alert), and signals `OutboxSyncManager.signalImmediateSync()`. When a newly inserted notification lacks a UTR, `SmsEnrichmentCoordinator` also runs `queryInboxForMatch` asynchronously (`-120 s` to `+60 s`, max 25 rows) off the critical path and enriches by stable `record.id` (`applyAsyncEnrichment`, bumping `payload_version` without triggering a second alert).
4. **Concurrent cloud relay (`OutboxSyncManager` & `FirebaseSyncWorker`):** `OutboxSyncManager` drains ready items captured by the active `accountUid` (`captured_by_uid`) across up to `4` concurrent workers using process-prefixed SQLite leases (`30 s`), `12 s` attempt timeouts, exponential backoff with jitter (`1.5 s`–`300 s`, max 12 non-network retries), permanent-failure isolation (`FAILED_PERMANENT` for `PERMISSION_DENIED` / `VALIDATION`), and `payload_version` fencing, writing idempotently to `transactions/{key}` (with `capturedByUid`, omitting `capturedByEmail`); offline/abandoned leases recover through `FirebaseSyncWorker` and `NetworkMonitor` callbacks.

### 2. Ecosystem State, Updates & Foreground Maintenance
- **`DefaultEcosystemCoordinator`:** Started once (`AtomicBoolean`) after onboarding completes and `getActiveEcosystemOwnerUid()` is non-null (eager `sduiRepository` observation starts in `MainActivity.onCreate()`); prunes records older than `TransactionRetentionPolicy.DEFAULT_DAYS` (`30`), consumes incremental `RemoteFeedEvent` child streams (`ChildEventListener` + initial baseline) from `FirebaseSharedTransactionRepository`, tracks `isSharedLoaded` and 12-second `isSharedLoadDelayed`, runs today-page backfill through a single guarded `CoroutineStart.LAZY` `todayJob` (`requestTodayRemote`) while keeping live `RemoteFeedEvent.Added` updates unblocked, coalesces local reloads and remote UI projections (`35 ms` windows) without `collectLatest` cancellation, wakes `OutboxSyncManager.onNetworkAvailable()` on reconnect, and handles remote device revocations (`onDeviceRevoked` -> `disconnectPairedStore()` -> `signOutOwner()`).
- **`KeepAliveService` & `BootReceiver`:** `KeepAliveService` runs as a `specialUse` foreground service (`payhook_keepalive`), requests `NotificationListenerService.requestRebind` on start, and prunes expired local records every `12 hours`. `BootReceiver` is registered in `AndroidManifest.xml` for both `ACTION_BOOT_COMPLETED` and `ACTION_MY_PACKAGE_REPLACED` to restart `KeepAliveService` (when active/viewer) and schedule pending `FirebaseSyncScheduler` recovery work when an authenticated ecosystem session exists.
