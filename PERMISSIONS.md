# Permissions & Background Services

PayHook requests only the permissions required for payment alert capture, bank SMS UTR enrichment, reliable background sync, app updates, and biometric lock. **No permissions were added for UPI QR generation or sharing.**

## AndroidManifest Permissions

| Permission / Component | Used By | Purpose |
| --- | --- | --- |
| `BIND_NOTIFICATION_LISTENER_SERVICE` (`PaytmNotificationListener`) | Payment capture | Reads incoming payment notifications from supported UPI apps (`Paytm`, `Paytm for Business`, `PhonePe`, `PhonePe Business`, `GPay`, `GPay for Business`, `BharatPe`, `BharatPe Merchant`, `BHIM`) while not paused |
| `RECEIVE_SMS` / `READ_SMS` (`SmsReceiver`, `SmsUtrMatcher`) | Bank SMS enrichment | Reads verified bank credit SMS to extract 12-digit UTR/RRN references and enrich matching UPI payment notifications |
| `INTERNET`, `ACCESS_NETWORK_STATE` | Firebase Auth/RTDB, `AppUpdateManager`, `FirebaseSyncWorker` | Syncs connected ecosystem transactions/devices and checks optional app update metadata |
| `FOREGROUND_SERVICE`, `FOREGROUND_SERVICE_SPECIAL_USE` (`KeepAliveService`) | Background capture & sync | Keeps notification capture responsive, triggers `FirebaseSyncScheduler` when connectivity returns, and runs local log retention pruning (`specialUse` subtype: `"Background UPI payment notification capture and device sync"`) |
| `POST_NOTIFICATIONS` | `KeepAliveService`, `PaymentAlertNotifier` | Displays foreground service notification (`payhook_capture_channel`) and payment alert notifications on Android 13+ |
| `RECEIVE_BOOT_COMPLETED` (`BootReceiver`) | Device reboot recovery | Enqueues pending `FirebaseSyncWorker` sync and restarts `KeepAliveService` after reboot if listener access is active |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Settings readiness | Prompts user to exempt PayHook from aggressive OEM background process killing when capturing alerts |
| `USE_BIOMETRIC` | `BiometricLockController` | Optional app lock on launch |
| `REQUEST_INSTALL_PACKAGES` | `AppUpdateManager` | Installs signed APK updates downloaded from verified update releases when user triggers update |

## Scoped File Sharing (`FileProvider`)

`res/xml/file_paths.xml` exposes only:
- `cache-path` `exports/` — CSV/JSON transaction log exports
- `cache-path` `qr_shares/` — temporary PNG payment QR cards shared via Android Sharesheet
- `cache-path` `updates/` — downloaded APK update packages

No `READ_EXTERNAL_STORAGE`, `WRITE_EXTERNAL_STORAGE`, or `MANAGE_EXTERNAL_STORAGE` permissions are declared.
