# PayHook SQLite Database (`payhook.db`)

Local persistence is implemented using Android SQLite in WAL mode (`db.enableWriteAheadLogging()`, foreign keys enabled) via [PayHookDatabaseHelper.kt](../app/src/main/java/com/codily/payhook/data/local/db/PayHookDatabaseHelper.kt) (`DB_NAME = "payhook.db"`, `DB_VERSION = 9`), separated cleanly into `TransactionDao`, `MerchantProfileDao`, and `LegacyDatabaseMigrator`.

---

## Schema (`DB_VERSION = 9`)

### `transactions`

```sql
CREATE TABLE IF NOT EXISTS transactions (
    id TEXT PRIMARY KEY,
    amount_minor INTEGER NOT NULL,
    currency TEXT NOT NULL DEFAULT 'INR',
    sender_name TEXT,
    source_app TEXT NOT NULL,
    upi_reference TEXT,
    utr TEXT,
    notification_title TEXT,
    notification_text TEXT,
    transaction_timestamp INTEGER NOT NULL,
    capture_status TEXT NOT NULL DEFAULT 'CAPTURED',
    sync_status TEXT NOT NULL DEFAULT 'LOCAL_ONLY',
    device_name TEXT,
    device_id TEXT,
    firebase_key TEXT,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);
```

| Index | Definition | Purpose |
| --- | --- | --- |
| `idx_transactions_utr` | `transactions(utr COLLATE NOCASE)` | Fast exact UTR lookup during deduplication & enrichment |
| `idx_transactions_upi_ref` | `transactions(upi_reference COLLATE NOCASE)` | Case-insensitive fallback reference lookup |
| `idx_transactions_timestamp` | `transactions(transaction_timestamp DESC, id DESC)` | Deterministic newest-first pagination and time-window queries |
| `idx_transactions_capture_status` | `transactions(capture_status)` | Stats aggregation & `UNMATCHED` exclusion |
| `idx_transactions_sync_status` | `transactions(sync_status)` | Batch selection of `SYNC_PENDING` / `SYNC_FAILED` rows |
| `idx_transactions_device_id` | `transactions(device_id)` | Device rename propagation & device filtering |

### `merchant_profile`

```sql
CREATE TABLE IF NOT EXISTS merchant_profile (
    id TEXT PRIMARY KEY,
    upi_id TEXT NOT NULL,
    payee_name TEXT NOT NULL,
    default_note TEXT,
    base_upi_uri TEXT,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);
```

`MerchantProfileDao` persists the active merchant profile under `id = "default"`. `PayHookDatabaseHelper.ensureMerchantProfileColumns` safely appends `base_upi_uri` when upgrading earlier schemas that lack it.

---

## Decoupled Status Lifecycles

PayHook strictly separates **capture/enrichment** from **cloud synchronization** (`TransactionStatus`):

| Column | Value | Meaning | Detail Sheet Label |
| --- | --- | --- | --- |
| `capture_status` | `CAPTURED` | Parsed directly from a UPI notification or bank credit SMS | `UPI notification` |
| `capture_status` | `ENRICHED` | Updated in-place with UTR, source app, or cleaner sender name from cross-source matching | `Notification + Bank SMS` |
| `capture_status` | `UNMATCHED` | Ambiguous match (multiple UTR-less or SMS candidates); retained for review and excluded from today's matched totals | `Needs review` |
| `capture_status` | `IGNORED` | Excluded event (never published to shared RTDB feed) | `Ignored` |
| `sync_status` | `LOCAL_ONLY` | Stored locally only (standalone mode or shared publish disabled) | `On this phone` |
| `sync_status` | `SYNC_PENDING` | Queued for Firebase RTDB write or re-publish after in-place enrichment | `Waiting to sync` |
| `sync_status` | `SYNCED` | Confirmed persisted to Firebase RTDB (retains `firebase_key`) | `Backed up` |
| `sync_status` | `SYNC_FAILED` | Transient failure; retried in batches by `FirebaseSyncWorker` | `Sync failed` |

`TransactionDao.getStatsForToday` aggregates `amount_minor` (integer paise) in SQL for records whose `capture_status` is `CAPTURED` or `ENRICHED`. In the UI layer, `HomeTabController` and `ActivityViewModel` sum `amountMinor` while excluding `CAPTURE_UNMATCHED`, and `TransactionListGrouper` computes per-day section header totals (`tx.amount ?: 0.0`) excluding `CAPTURE_UNMATCHED`.

---

## Transactional Deduplication & Cross-Source Enrichment

`TransactionDao.enqueueOrMerge` executes inside a single SQLite `transaction { ... }` block with four ordered stages:

1. **Exact Reference / UTR Match (`findByUtrOrRefLocked`):**
   - When an incoming event has a non-blank `utr` or `upi_reference`, SQLite checks both `utr` and `upi_reference` (`COLLATE NOCASE`).
   - If found, `enrichExistingInPlaceLocked` fills missing metadata (upgrading `source_app` from `SMS` to the UPI app name, selecting the cleaner non-generic sender via `SmsMatcherRules.chooseCleanerSenderName`, and preserving the original `id` and `transaction_timestamp`). If `SYNCED` fields changed, `sync_status` transitions to `SYNC_PENDING` for re-publication.
   - Payments with **distinct UTRs** are never merged even when sender name and amount match.
2. **Late UTR Enrichment (`DEFAULT_LATE_MERGE_WINDOW_MS = 180_000 ms`):**
   - If a UTR-bearing event (e.g., delayed bank SMS) finds no exact UTR match, `findMissingUtrCandidatesLocked` searches `±180 s` for UTR-less non-`IGNORED` records with identical `amount_minor` and compatible sender (`SmsMatcherRules.areSendersCompatible`).
   - Exactly `1` candidate → enriched in-place (`EnqueueResult.Enriched`), preserving the original notification timestamp.
   - `0` candidates → inserted as `CAPTURED` (`EnqueueResult.Inserted`).
   - `> 1` ambiguous candidates → inserted separately as `UNMATCHED` (`EnqueueResult.UnmatchedInserted`) rather than guessing.
3. **Identical Notification Window (`DUPLICATE_NOTIF_WINDOW_MS = 20_000 ms`):**
   - UTR-less duplicate notifications matching `source_app`, `amount_minor`, `sender_name`, and `notification_text` within `±20 s` return `EnqueueResult.Deduplicated`.
4. **Notification-to-Standalone-SMS Merge (`DEFAULT_SMS_LOOKBACK_MS = 120_000 ms`):**
   - When a UTR-less UPI notification arrives after a standalone `SMS` record already landed, `findStandaloneSmsCandidatesLocked` scans `±120 s`: `1` match upgrades the SMS record in-place (`Enriched`), `0` inserts `CAPTURED`, and `> 1` inserts `UNMATCHED`.

---

## Retention & Atomic Legacy Migration

### Automated Retention Pruning
`TransactionDao.pruneOldTransactions(retentionDays = TransactionRetentionPolicy.DEFAULT_DAYS)` removes records older than **30 days** (`TransactionRetentionPolicy.DEFAULT_DAYS = 30`) matching:
```sql
(sync_status = 'SYNCED' OR sync_status = 'LOCAL_ONLY')
  AND capture_status != 'UNMATCHED'
  AND transaction_timestamp < ?
```
Unsynced (`SYNC_PENDING`, `SYNC_FAILED`) and `UNMATCHED` rows are never pruned. Pruning runs on `DefaultEcosystemCoordinator` startup and every `12 hours` inside `KeepAliveService`.

### Safe Migration from Legacy `paytm_webhook_queue.db`
On production initialization (`PayHookDatabaseHelper.createForProduction`), `LegacyDatabaseMigrator.migrateIfNeeded` performs a crash-safe migration whenever `paytm_webhook_queue.db` is present and `payhook.db` is not yet ready (`db.version >= 9` with `transactions`):
1. Checkpoints any legacy WAL (`PRAGMA wal_checkpoint(TRUNCATE)`).
2. Copies `paytm_webhook_queue.db` to a staging file `payhook.db.migrating`.
3. Inside an atomic SQLite transaction (`migrateSchemaToCurrent`):
   - Drops `webhook_deliveries` and legacy webhook indexes/columns (`payload_json`, retry counters, error strings, etc.).
   - Rebuilds `transactions`, converting legacy floating-point `amount` values to `amount_minor` paise with `BigDecimal` (`RoundingMode.HALF_UP`), normalizing `upi_ref_number` → `utr`, extracting `notification_title` / `raw_message` from `payload_json`, generating deterministic `firebase_key` values when `device_id` exists, and setting `capture_status = 'CAPTURED'` and `sync_status = 'LOCAL_ONLY'`.
   - Creates all v9 indexes and `merchant_profile` (with `base_upi_uri`).
   - Sets `db.version = 9`.
4. Atomically moves `payhook.db.migrating` into `payhook.db` and deletes the legacy database + journal/WAL files only after verifying `isDatabaseReady(targetFile)`. Any interrupted migration leaves the untouched legacy database ready for automatic retry on next launch.
