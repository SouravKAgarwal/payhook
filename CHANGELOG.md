# Changelog

All notable architectural and feature changes transforming PayHook from a webhook relay into a UPI QR collection and payment-notification manager.

## [Unreleased / Redesign] — `feat/payhook-qr-redesign`

### Breaking Changes
- **Webhooks removed completely:** Removed `WebhookDeliveryScheduler`, `WebhookDeliveryWorker`, `WebhookSender`, `WebhookRepository`, webhook tabs/settings/filters/logs/status badges, `ConfigQrParser`, and webhook OkHttp delivery code.
- **Cloud Functions removed completely:** Deleted `functions/` backend, Firebase Functions SDK dependency, and `createPairingToken` / `claimPairingToken` callables.
- **Database renamed & migrated (`paytm_webhook_queue.db` → `payhook.db` v8):** Dropped `webhook_deliveries` and webhook delivery columns while migrating all existing transaction IDs, amounts (to integer paise `amount_minor`), senders, source apps, UTRs, timestamps, notification payloads, and device IDs atomically.

### Added
- **Central UPI QR Generator (`Collect` tab + top header shortcut):**
  - Local `merchant_profile` table (`upi_id`, `payee_name`, `default_note`) editable in Collect or Settings.
  - Open amount and Fixed amount modes using `BigDecimal` money validation (`<= ₹1,00,000.00`, max 2 decimal places).
  - Live ZXing QR preview, Copy UPI ID, Reset Amount, branded PNG Sharesheet export via `FileProvider`, and `MediaStore` save without broad storage permissions.
- **Direct Firebase Auth + RTDB Instant Pairing:**
  - `130`-bit cryptographically random invitations stored as SHA-256 hashes with 5-minute TTL, single-use claiming, idempotent same-UID resume, and strict `database.rules.json` role enforcement (`RELAY` / `VIEWER` only).
  - 10-scenario Firebase Emulator rules test suite (`firebase-tests/rtdb.rules.test.mjs`).
- **WorkManager Firebase Sync Retry:**
  - Added `@HiltWorker` `FirebaseSyncWorker` + `FirebaseSyncScheduler` hooked into `PaymentCaptureManager`, `KeepAliveService`, and `BootReceiver`.
- **UI & Navigation Redesign:**
  - 5-tab navigation (`Home`, `Activity`, `Collect`, `Devices`, `Settings`), time-of-day Home greeting, `amountMinor` today summary, `Activity` date/source-app/capture-state filters, separated Capture/Sync status rows in `TransactionDetailSheet`, Settings QR preferences & `14`/`30`/`90`-day retention controls.

### Fixed
- Prevented false merging of distinct payments sharing sender name and amount when UTRs differ.
- Prevented late SMS enrichment from altering original transaction timestamps or auto-merging ambiguous UTR-less notifications (now retained as `CAPTURE_UNMATCHED`).
- Separated transaction capture states (`CAPTURED`, `ENRICHED`, `UNMATCHED`, `IGNORED`) from Firebase sync states (`LOCAL_ONLY`, `SYNC_PENDING`, `SYNCED`, `SYNC_FAILED`).
- Unified client token normalization and SHA-256 hashing across QR scan and manual code entry.
