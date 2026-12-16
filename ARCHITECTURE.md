# PayHook Architecture

PayHook preserves its proven native Kotlin + XML + ViewBinding + Material 3 + Hilt architecture and reorganizes code around payment collection, local transaction capture, and Firebase ecosystem sync.

## Package Structure (`app/src/main/java/com/codily/payhook/`)

| Package / Area | Key Components | Responsibility |
| --- | --- | --- |
| `ui/` & `MainActivity.kt` | `HomeTabController`, `TransactionsTabController`, `ConnectedDevicesController`, `SettingsTabController` | Bind XML views, dialogs, filters, and bottom navigation across 5 destinations (`Home`, `Activity`, `Collect`, `Devices`, `Settings`) |
| `features/home/` | `HomeViewModel` | Observes `SharedEcosystemCoordinator` and merchant profile for dashboard greeting, today's totals, recent payments, and service readiness |
| `features/activity/` | `ActivityViewModel`, `TransactionDetailViewModel` | Search, `DateRangeFilter` (`ALL`, `TODAY`, `LAST_7_DAYS`, `LAST_30_DAYS`), source app filter, CSV/JSON export |
| `features/qr/` | `QrViewModel`, `QrScreenController`, `QrUiState` | Central UPI QR collection workflow (Open vs Fixed amount, live validation, bitmap preview, Share/Save/Copy) |
| `features/devices/` | `DevicesViewModel` | Displays connected ecosystem devices, pending invitations, sync progress, and device revocation |
| `features/settings/` | `SettingsViewModel` | Manages merchant UPI profile, default QR mode, local log retention (`14`/`30`/`90` days), alerts, biometric lock, and appearance theme |
| `domain/` | `AuthRepository`, `DeviceRepository`, `PairingRepository`, `QrGenerationRepository`, `SharedTransactionRepository`, `TransactionRepository`, `PreferencesRepository` | Clean domain contracts and `UpiUriBuilder` |
| `data/qr/` | `ZxingQrGenerator`, `MerchantProfileRepository` | ZXing QR bitmap rendering and SQLite `merchant_profile` persistence |
| `data/repository/` | `FirebaseAuthRepository`, `FirebaseDeviceRepository`, `FirebasePairingRepository`, `FirebaseSharedTransactionRepository`, `LocalTransactionRepository`, `SecurePreferencesRepository`, `SharedEcosystemCoordinator` | Single source of truth synchronizing SQLite state, Firebase RTDB observers, and preferences |
| `data/remote/` | `FirebaseClients` | Firebase Auth + Realtime Database initialization and accessors |
| `data/sync/` | `FirebaseSyncWorker`, `FirebaseSyncScheduler` | WorkManager `HiltWorker` flushing `SYNC_PENDING` / `SYNC_FAILED` batches once `NetworkType.CONNECTED` |
| `core/` | `QrShareManager`, `ThemeHelper`, `PayHookDiagnosticsLogger` | PNG card rendering, `FileProvider` sharesheet / `MediaStore` export, `DayNight` theme application, masked diagnostics |
| Root capture & sync | `PaytmNotificationListener`, `SmsReceiver`, `SmsUtrMatcher`, `PaymentCaptureManager`, `TransactionQueueDb`, `TransactionParser`, `TransactionMerger`, `KeepAliveService`, `BootReceiver` | Real-time payment capture, 12-digit UTR matching, deduplication, SQLite storage, and foreground service lifecycle |

## Navigation Flow

`MainActivity` manages five bottom-navigation tabs (`res/menu/bottom_nav_menu.xml`):
1. `nav_home` (`tab_home.xml`) — Greeting, merchant profile banner (taps open Collect), today's collection hero card, quick actions (`My QR`, `Activity`, `Devices`, `Export`), capture/sync status, and recent payments.
2. `nav_transactions` (`tab_transactions.xml`) — Filter chips (`All`, `This device`, `Synced`, `Enriched`, `Needs review`), date/source-app filters, and full transaction list opening `TransactionDetailSheet`.
3. `nav_collect` (`tab_collect.xml`) — Central UPI QR generator and share/save controls, also directly accessible via the top header **My QR** shortcut from any main tab.
4. `nav_devices` (`screen_connected_devices.xml`) — Embedded connected-devices & pairing manager for generating/scanning invitation QRs and revoking devices.
5. `nav_system` (`tab_system.xml`) — Merchant profile editor, QR default mode, notification/SMS/biometric toggles, appearance theme, retention selector, CSV/JSON export, and permission disclosures.

## Background Execution Lifecycle

1. **Notification & SMS Capture:** `PaytmNotificationListener` and `SmsReceiver` run without needing a network connection and feed `PaymentCaptureManager` / `SmsUtrMatcher`.
2. **Local Persistence First:** `TransactionQueueDb` stores every transaction locally in minor units (`amount_minor`) with independent `capture_status` and `sync_status`.
3. **Resilient Sync:** `PaymentCaptureManager` triggers immediate Firebase RTDB publication when authorized and schedules `FirebaseSyncScheduler.enqueuePendingSync(...)` whenever `SYNC_PENDING` or `SYNC_FAILED` records exist. `KeepAliveService` (connectivity callback + start) and `BootReceiver` (`BOOT_COMPLETED`) re-trigger WorkManager sync and local retention pruning (`pruneOldTransactions`) without legacy webhook retry loops.
