# PayHook Architecture

PayHook uses a single `:app` module structured cleanly by architectural layer and feature package (`core/`, `domain/`, `data/`, `di/`, `features/`) around native Kotlin, XML/ViewBinding, Material 3, Hilt, and Coroutines/Flow, with Android Manifest components kept thin at the package root (`com.codily.payhook`).

## Package Structure (`../app/src/main/java/com/codily/payhook`)

| Package / Area | Key Components | Responsibility |
| --- | --- | --- |
| Root entry points | `PayHookApplication`, `MainActivity`, `OnboardingActivity`, `PaytmNotificationListener`, `SmsReceiver`, `BootReceiver`, `KeepAliveService` | Manifest-pinned Android entry points delegating capture, onboarding, navigation, sync, and foreground service lifecycle into coordinators and ViewModels |
| `di/` | `CoroutinesModule`, `DatabaseModule`, `NetworkModule`, `RepositoryModule` | Hilt bindings for `@ApplicationScope`, `@IoDispatcher`, `@DefaultDispatcher`, SQLite DAOs/helper, Firebase clients, and repository interfaces |
| `core/` | `BoundedTtlCache`, `Formatters`, `NetworkMonitor`, `ThemeHelper`, `PayHookDiagnosticsLogger`, `PermissionHelper`, `SecurityRedactor`, `QrShareManager`, `TransactionLogExporter` | Reusable utilities, DayNight theming, masked diagnostics, redaction, PNG card export/share, and CSV/JSON export |
| `domain/` | `AuthRepository`, `DeviceRepository`, `EcosystemCoordinator`, `PairingRepository`, `PreferencesRepository`, `QrGenerationRepository`, `SharedQrRepository`, `SharedTransactionRepository`, `TransactionRepository`, `AppUpdateRepository`, `TransactionParser`, `SmsMatcherRules`, `TransactionMerger`, `UpiUriBuilder`, `AppUpdateRules` | Pure business models, repository contracts, UPI parsing/validation, payment extraction, SMS matching, and merge/update rules |
| `data/local/` | `PayHookDatabaseHelper`, `LegacyDatabaseMigrator`, `TransactionDao`, `MerchantProfileDao`, `SecurePreferencesStore` | Decomposed SQLite schema/migration, indexed transaction queries, SQL stats aggregation, batch sync updates, and encrypted preferences |
| `data/capture/` | `PaymentCaptureCoordinator`, `SmsEnrichmentCoordinator`, `PaymentAlertNotifier` | Immediate zero-hold notification & SMS capture, UTR deduplication/enrichment, and payment alert/TTS triggers |
| `data/qr/` | `ZxingQrGenerator`, `UpiQrImageDecoder`, `MerchantProfileRepository` | Off-main-thread ZXing QR bitmap rendering/decoding and local `merchant_profile` storage |
| `data/remote/` & `data/sync/` | `FirebaseClients`, `FirebaseSchema`, `FirebaseSyncWorker`, `FirebaseSyncScheduler` | Firebase Auth/RTDB adapters, schema mapping, and WorkManager `HiltWorker` batch flushing when connected |
| `data/repository/` | `DefaultEcosystemCoordinator`, `LocalTransactionRepository`, `SecurePreferencesRepository`, `FirebaseAuthRepository`, `FirebaseDeviceRepository`, `FirebasePairingRepository`, `FirebaseSharedQrRepository`, `FirebaseSharedTransactionRepository`, `DefaultAppUpdateRepository` | Reactive single source of truth coordinating SQLite state, RTDB listeners, pairing, shared QR publishing, and optional APK updates |
| `features/shell/` | `BiometricLockController` | Full-screen biometric/device-credential lock overlay |
| `features/home/` | `HomeViewModel`, `HomeTabController` | Dashboard greeting, today's totals, recent payments, update card, and service readiness |
| `features/activity/` | `ActivityViewModel`, `TransactionsTabController`, `UnifiedTransactionAdapter` | Debounced search, date & device-name filter sheet, off-main-thread date grouping, and CSV/JSON export |
| `features/qr/` | `QrViewModel`, `QrScreenController`, `QrUiState` | Central UPI QR collection workflow (Open vs Fixed amount, validation, bitmap caching, Share/Copy/Owner sync) |
| `features/devices/` | `DevicesViewModel`, `ConnectedDevicesController`, `ConnectedDeviceAdapter` | Connected ecosystem devices, invitation token generation/claiming, offline pending batch sync, and device revocation |
| `features/settings/` | `SettingsViewModel`, `SettingsTabController` | Listener, bank SMS, anti-spoof, alert/TTS, biometric lock, appearance theme controls, log clearing, and permission entry points |
| `features/transactiondetail/` | `TransactionDetailViewModel`, `TransactionDetailSheet` | Transaction bottom-sheet inspection, UTR copy, and local/shared record deletion |

## Navigation Flow

`MainActivity` hosts five bottom-navigation tabs (`res/menu/bottom_nav_menu.xml`):
1. `nav_home` (`tab_home.xml`) — Plain time-of-day greeting, today's collection card, quick actions, capture/sync readiness, and recent payments.
2. `nav_transactions` (`tab_transactions.xml`) — Debounced search with filter sheet beside search (date & device name) and grouped transaction feed opening `TransactionDetailSheet`.
3. `nav_collect` (`tab_collect.xml`) — Central UPI QR generator and share/copy controls, also accessible via the header **My QR** shortcut.
4. `nav_devices` (`screen_connected_devices.xml`) — Ecosystem status, pairing invitation drawer/scanner, offline sync queue controls, and device list.
5. `nav_system` (`tab_system.xml`) — Notification/SMS/alert/biometric switches, Light/Dark/System theme selector, permission links, log export/clear, and version label.

## Background Execution Lifecycle

1. **Immediate Notification & SMS Capture:** `PaytmNotificationListener` and `SmsReceiver` (with `goAsync()` and an 8-second timeout) dispatch directly into `SmsEnrichmentCoordinator` and `PaymentCaptureCoordinator` without hold timers.
2. **Local Persistence First:** `TransactionDao` persists transactions in minor units (`amount_minor`) inside SQLite transactions, performing exact UTR lookup, single-candidate amount/sender matching, and ambiguous `UNMATCHED` preservation.
3. **Resilient Sync:** Authorized devices publish immediately to Firebase RTDB when online and schedule `FirebaseSyncScheduler.enqueuePendingSync(...)` so `FirebaseSyncWorker` flushes `SYNC_PENDING` / `SYNC_FAILED` batches in one WorkManager pass when connectivity returns.
