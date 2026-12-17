# PayHook

PayHook is a native Android application (Kotlin, XML, ViewBinding, Material 3, Hilt) for **UPI QR payment collection** and **payment-notification management**, backed by Firebase Authentication and Firebase Realtime Database (RTDB).

## What PayHook Does

1. **Collect (UPI QR Generator):** Configure a local merchant profile (`upi_id`, `payee_name`, optional default note), switch between **Open amount** and **Fixed amount** (validated with `BigDecimal`, up to `₹1,00,000.00`; fixed amounts stay on that device), preview high-contrast ZXing QR codes, share the merchant QR with connected devices, share payment cards as PNGs via `FileProvider`, or save them to the device gallery (`MediaStore` on Android 10+). QR generation never creates a transaction record or marks a payment received.
2. **Real-Time Payment Capture & SMS Enrichment:** Listens for incoming payment notifications from supported UPI apps (`PaytmNotificationListener`) and enriches records with 12-digit UTR/RRN references from verified bank credit SMS (`SmsReceiver`, `SmsUtrMatcher`). Ambiguous notifications are flagged as `UNMATCHED` instead of being auto-merged.
3. **Home & Activity:** Displays today's captured amount (`amount_minor` paise integer arithmetic), quick actions (`My QR`, `Activity`, `Devices`, `Export`), search, date/app/status filters, CSV/JSON export, and separated `capture_status` / `sync_status` transaction details.
4. **Device Ecosystem & Instant Pairing:** Syncs transactions and connected devices across an owner's ecosystem using Firebase Auth + RTDB security rules—no Cloud Functions, webhooks, or Node.js backend required.

## Tech Stack

- **Android:** `minSdk = 26`, `compileSdk = 37`, `targetSdk = 37`
- **UI:** XML layouts, ViewBinding, Material 3 (`DayNight` light/dark/system themes)
- **Architecture & DI:** MVVM (`HomeViewModel`, `ActivityViewModel`, `QrViewModel`, `DevicesViewModel`, `SettingsViewModel`), UI controllers, repositories, Hilt (`@HiltAndroidApp`, `@HiltWorker`)
- **Local Persistence:** SQLite (`payhook.db`, version 8)
- **Cloud Backend:** Firebase Auth (Email/Password for Owner, Anonymous Auth for joined devices) + Firebase RTDB (`database.rules.json`)
- **Background Work:** `KeepAliveService` (`specialUse` foreground service), `BootReceiver`, and `FirebaseSyncWorker` (`WorkManager`)
- **QR & Scanning:** ZXing Core (`3.5.4`) for generation, Google ML Kit Code Scanner (`16.1.0`) for invitation scanning
- **Security:** `BiometricLockController`, private `SharedPreferences` via `SecurePrefs` + biometric app lock, SHA-256 hashed 130-bit pairing invitations

## Quick Start

1. Place a valid `google-services.json` in `app/` matching your Firebase project.
2. Deploy RTDB rules (`database.rules.json`) and enable **Email/Password** and **Anonymous** sign-in providers in Firebase Auth.
3. Build and test:
   ```bash
   ./gradlew :app:testDebugUnitTest :app:assembleDebug
   ```
4. For release signing, provide `PAYHOOK_KEYSTORE_PATH`, `PAYHOOK_KEYSTORE_PASSWORD`, `PAYHOOK_KEY_ALIAS`, and `PAYHOOK_KEY_PASSWORD` (or a local `keystore.properties` file). `:app:verifyReleaseSigning` intentionally fails closed when signing credentials are absent.

## Documentation Map

- [ARCHITECTURE.md](docs/ARCHITECTURE.md) — Packages, layers, ViewModels, services, and background sync
- [DATABASE.md](docs/DATABASE.md) — `payhook.db` schema, indexes, deduplication rules, and v5–v7 → v8 migration
- [FIREBASE_SETUP.md](docs/FIREBASE_SETUP.md) — Firebase Auth, RTDB node structure, `database.rules.json`, and Emulator Suite
- [PAIRING.md](docs/PAIRING.md) — Cryptographic invitations, atomic RTDB claiming, idempotent retries, and security model
- [QR_PAYMENTS.md](docs/QR_PAYMENTS.md) — `upi://pay` URI builder, `BigDecimal` validation, sharing/saving, and separation rules
- [PERMISSIONS.md](docs/PERMISSIONS.md) — Notification listener, SMS, foreground service, biometric, and install permissions
- [TESTING.md](docs/TESTING.md) — Unit tests, Firebase Emulator security rules suite, lint, and manual device checklist
- [CHANGELOG.md](CHANGELOG.md) — Migration from legacy webhook relay architecture to PayHook UPI QR & capture manager
