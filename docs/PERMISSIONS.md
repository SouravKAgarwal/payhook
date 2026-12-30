# Permissions, Background Services & Security Hardening

PayHook follows strict least-privilege principles: **no broad storage permissions** (`READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, `MANAGE_EXTERNAL_STORAGE`) and **no extra permissions** for UPI QR generation or sharing are declared.

---

## Manifest Permissions & System Capabilities

| Permission / Declaration | Governing Components | Purpose |
| --- | --- | --- |
| `BIND_NOTIFICATION_LISTENER_SERVICE` | `PaytmNotificationListener` | Reads incoming credit alerts from supported UPI apps (`Paytm`, `Paytm for Business`, `PhonePe`, `PhonePe Business`, `Google Pay`, `Google Pay for Business`, `BharatPe`, `BharatPe Merchant`, `BHIM`) when capture is permitted and not paused |
| `RECEIVE_SMS`, `READ_SMS` (`uses-feature` `android.hardware.telephony` `required="false"`) | `SmsReceiver`, `SmsEnrichmentCoordinator`, `SmsMatcherRules` | Reads bank credit SMS (`goAsync()`, `8 s` timeout) and queries recent inbox rows (`-120 s` to `+60 s`, max 25 rows) asynchronously off the notification capture path to extract 12-digit UTR/RRN references when notifications omit them; optional on tablets/Wi-Fi devices |
| `INTERNET`, `ACCESS_NETWORK_STATE` | `FirebaseClients`, `NetworkMonitor`, `FirebaseSyncWorker`, `DefaultAppUpdateRepository` | Firebase Auth/RTDB synchronization, connectivity monitoring, and optional HTTPS APK update metadata/downloads via `OkHttpClient` (`ConnectionSpec.MODERN_TLS`) |
| `WAKE_LOCK` | `PaymentCaptureCoordinator` | Holds a short `8_000 ms` partial wake lock (`PayHook:CaptureSync`) during SMS `goAsync()` persistence and bounded outbox flush |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` | `KeepAliveService` | Maintains notification capture responsiveness (`PROPERTY_SPECIAL_USE_FGS_SUBTYPE`: *"Background UPI payment notification capture and device sync"*), requests `NotificationListenerService.requestRebind`, keeps viewer feeds alive, and runs 12-hour retention pruning |
| `POST_NOTIFICATIONS` | `KeepAliveService`, `PaymentAlertNotifier`, `DefaultAppUpdateRepository` | Posts the foreground service notification, high-priority payment alerts, and deduplicated app update notifications on Android 13+ (API 33+) |
| `RECEIVE_BOOT_COMPLETED` | `BootReceiver` | Registered in `AndroidManifest.xml` for both `ACTION_BOOT_COMPLETED` and `ACTION_MY_PACKAGE_REPLACED` to restart `KeepAliveService` (when capture is active and listener access is granted) and enqueue pending `FirebaseSyncScheduler` recovery work after reboots or app updates |
| `USE_BIOMETRIC` | `BiometricLockHelper` | Optional app lock supporting biometric authentication (`BIOMETRIC_STRONG` / `BIOMETRIC_WEAK`) and device credential (`PIN`/Pattern/Password) unlock with a `60 s` background grace period |
| `REQUEST_INSTALL_PACKAGES` | `DefaultAppUpdateRepository`, `PermissionHelper` | Prompts for *Allow from this source* (`ACTION_MANAGE_UNKNOWN_APP_SOURCES`) and launches `FileProvider` APK installs after SHA-256 verification |
| `Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS` | `PermissionHelper` | Guides users to exempt PayHook from aggressive OEM background process termination during payment capture |

---

## Notification Channels

| Channel ID | Importance | Owner | Purpose |
| --- | --- | --- | --- |
| `payhook_keepalive` | `IMPORTANCE_LOW` | `KeepAliveService` | Persistent foreground notification (`NOTIFICATION_ID = 1001`) while capture listener is active |
| `payhook_payment_alerts` | `IMPORTANCE_HIGH` | `PaymentAlertNotifier` | Per-event grouped payment alerts (`NOTIFICATION_ID_BASE = 2100`, group `payhook_payments`) paired with FIFO `TextToSpeech.QUEUE_ADD` announcements (summarized when bursts exceed 8 events) |
| `payhook_app_updates` | `IMPORTANCE_DEFAULT` | `DefaultAppUpdateRepository` | Deduplicated once-per-`latestVersionCode` notification (`UPDATE_NOTIF_ID = 2002`) when a verified newer APK is published to `app_config/update` |

---

## Scoped File Sharing (`FileProvider`)

`androidx.core.content.FileProvider` (`${applicationId}.fileprovider`) exposes only three temporary subdirectories inside `context.cacheDir` via [file_paths.xml](../app/src/main/res/xml/file_paths.xml):

| Path Alias | Cache Subdirectory | Producer & Cleanup |
| --- | --- | --- |
| `exports` | `cacheDir/exports/` | `TransactionLogExporter` — CSV (formula-injection neutralized) and JSON exports; files older than 1 hour are pruned automatically |
| `qr_shares` | `cacheDir/qr_shares/` | `QrShareManager` — branded `960×1220` PNG UPI QR share cards; files older than 1 hour are pruned automatically |
| `updates` | `cacheDir/updates/` | `DefaultAppUpdateRepository` — SHA-256 verified release APKs (`payhook-v{versionCode}.apk`); stale versions cleaned up on `MainActivity` launch |

---

## Application Security Hardening

- **Screen Protection:** `MainActivity` and `OnboardingActivity` apply `WindowManager.LayoutParams.FLAG_SECURE` to prevent screenshots or screen recording of transaction amounts, UTRs, and authentication screens.
- **Transport Security:** `android:usesCleartextTraffic="false"` in [AndroidManifest.xml](../app/src/main/AndroidManifest.xml), `ConnectionSpec.MODERN_TLS` in `NetworkModule`, and `AppUpdateRules.isValidApkUrl` rejecting non-HTTPS URLs or embedded credentials.
- **No Unencrypted Cloud/Device Backups:** `android:allowBackup="false"` paired with [backup_rules.xml](../app/src/main/res/xml/backup_rules.xml) and [data_extraction_rules.xml](../app/src/main/res/xml/data_extraction_rules.xml) explicitly excludes both `sharedpref` (`webhook_secure_prefs`) and `database` (`payhook.db` and per-store `p-<store key>.db` SQLite databases) from Android cloud backups and device-to-device transfers.
- **Custom WorkManager Initialization:** `AndroidManifest.xml` disables the default `WorkManagerInitializer` (`tools:node="remove"`) so `PayHookApplication` supplies `HiltWorkerFactory` for `@HiltWorker` `FirebaseSyncWorker`.
