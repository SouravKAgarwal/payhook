# PayHook SQLite Database

Each authenticated owner or paired ecosystem uses its own `p-<store key>.db` file. The key is the first 16 bytes of the SHA-256 digest of the owner UID in hexadecimal. Claims and acknowledgements stay in that file for the whole upload. The standalone database `payhook.db` retains the merchant profile and pre-isolation payments. No previous owner is inferred from the user signed in during an upgrade.

Local persistence is implemented using Android SQLite in WAL mode (`db.enableWriteAheadLogging()`, foreign keys enabled) via [PayHookDatabaseHelper.kt](../app/src/main/java/com/codily/payhook/data/local/db/PayHookDatabaseHelper.kt) (`DB_NAME = "payhook.db"`, `DB_VERSION = 12`), separated cleanly into `TransactionDao`, `MerchantProfileDao`, and `LegacyDatabaseMigrator`.

---

## Schema (`DB_VERSION = 12`)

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
    captured_by_uid TEXT,
    captured_by_email TEXT,
    firebase_key TEXT,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL,
    source_event_key TEXT,
    notification_key TEXT,
    notification_when INTEGER,
    payload_version INTEGER NOT NULL DEFAULT 1
);
```

| Index | Definition | Purpose |
| --- | --- | --- |
| `idx_transactions_utr` | `transactions(utr COLLATE NOCASE)` | Fast exact UTR lookup during deduplication & enrichment |
| `idx_transactions_upi_ref` | `transactions(upi_reference COLLATE NOCASE)` | Case-insensitive fallback reference lookup |
| `idx_transactions_timestamp` | `transactions(transaction_timestamp DESC, id DESC)` | Deterministic newest-first pagination and time-window queries |
| `idx_transactions_capture_status` | `transactions(capture_status)` | Stats aggregation & `UNMATCHED` exclusion |
| `idx_transactions_sync_status` | `transactions(sync_status)` | Legacy sync filter lookup & pending fallback queries |
| `idx_transactions_device_id` | `transactions(device_id)` | Device rename propagation & device filtering |
| `idx_transactions_source_event_key` | `UNIQUE` on `transactions(source_event_key)` | Atomic deduplication of repeated OS notification/SMS delivery callbacks |
| `idx_transactions_notif_slot` | `transactions(notification_key, notification_when)` | Matches in-place updates on the same Android notification slot & event timestamp |

### `sync_outbox`

```sql
CREATE TABLE IF NOT EXISTS sync_outbox (
    event_id TEXT PRIMARY KEY,
    transaction_id TEXT NOT NULL UNIQUE,
    firebase_key TEXT NOT NULL,
    sync_status TEXT NOT NULL DEFAULT 'PENDING',
    payload_version INTEGER NOT NULL DEFAULT 1,
    synced_version INTEGER NOT NULL DEFAULT 0,
    retry_count INTEGER NOT NULL DEFAULT 0,
    next_attempt_at INTEGER NOT NULL DEFAULT 0,
    lease_owner TEXT,
    lease_expires_at INTEGER NOT NULL DEFAULT 0,
    last_error_category TEXT,
    created_at INTEGER NOT NULL,
    updated_at INTEGER NOT NULL
);
```

| Index | Definition | Purpose |
| --- | --- | --- |
| `idx_sync_outbox_ready` | `sync_outbox(sync_status, next_attempt_at, created_at)` | Claiming ready `PENDING` and elapsed `FAILED_TRANSIENT` items in FIFO order |
| `idx_sync_outbox_lease` | `sync_outbox(sync_status, lease_expires_at)` | Recovering expired `IN_FLIGHT` leases or claims from crashed/dead OS processes |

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

PayHook separates **capture/enrichment**, **transaction backup display**, and **durable outbox scheduling**:

| Column | Value | Meaning | Detail Sheet Label |
| --- | --- | --- | --- |
| `capture_status` | `CAPTURED` | Parsed directly from a UPI notification or bank credit SMS | `UPI notification` |
| `capture_status` | `ENRICHED` | Updated in-place with UTR, source app, or cleaner sender name from cross-source matching | `Notification + Bank SMS` |
| `capture_status` | `UNMATCHED` | Ambiguous late-UTR or SMS candidate match; retained for review and excluded from today's matched totals | `Needs review` |
| `capture_status` | `IGNORED` | Excluded event (never published to shared RTDB feed) | `Ignored` |
| `transactions.sync_status` | `LOCAL_ONLY` | Stored locally only (standalone mode or shared publish disabled) | `On this phone` |
| `transactions.sync_status` | `SYNC_PENDING` | Queued or re-queued in `sync_outbox` for Firebase RTDB publication | `Waiting to sync` |
| `transactions.sync_status` | `SYNCED` | Confirmed persisted to Firebase RTDB at current `payload_version` (`firebase_key` populated) | `Backed up` |
| `transactions.sync_status` | `SYNC_FAILED` | Outbox write failed transiently or permanently (`last_error_category` tracked on `sync_outbox`) | `Sync failed` |
| `sync_outbox.sync_status` | `PENDING` / `IN_FLIGHT` / `SYNCED` / `FAILED_TRANSIENT` / `FAILED_PERMANENT` | Governs atomic worker leases (`DEFAULT_OUTBOX_LEASE_MS = 30_000 ms`), exponential backoff with jitter, crash recovery, permanent error isolation (`PERMISSION_DENIED` / `VALIDATION` / exhausted non-network retries), and `payload_version` fencing | — |

`TransactionDao.getStatsForToday` aggregates `amount_minor` (integer paise) in SQL for records whose `capture_status` is `CAPTURED` or `ENRICHED`. In the UI layer, `PayHookAppShell`, `HomeViewModel`, and `ActivityViewModel` sum `amountMinor` while excluding `CAPTURE_UNMATCHED`, and `TransactionListGrouper` computes per-day section header totals (`tx.amount ?: 0.0`) excluding `CAPTURE_UNMATCHED`.

---

## Transactional Identity, Deduplication & Async Enrichment

`TransactionDao.captureAndEnqueueOutbox` commits and returns the persisted `TransactionRecord` + `OutboxEntry` inside one SQLite `transaction { ... }` block (eliminating redundant post-commit reads; `enqueueOrMerge` delegates to `captureAndEnqueueOutbox`):

1. **Exact OS / Source Event Deduplication (`idx_transactions_source_event_key`):**
   - If `source_event_key` matches an existing row, returns `EnqueueResult.Deduplicated` immediately.
2. **In-Place Notification Slot Update (`idx_transactions_notif_slot`):**
   - Matches `(notification_key, notification_when, amount_minor)` unless both existing and incoming have differing non-null UTRs, so notification updates adding a UTR enrich in-place (`EnqueueResult.Enriched`), while slot reuse for a new payment (different `notification_when`, amount, or UTR) creates a distinct transaction.
3. **Exact Reference / UTR Match (`findByUtrOrRefLocked`):**
   - Checks `utr` and `upi_reference` (`COLLATE NOCASE`, guarded for amount compatibility). Enriches metadata in-place without changing `id` or `transaction_timestamp`, bumping `payload_version` and re-enqueueing `sync_outbox` if remote fields changed (or when a UPI app notification upgrades an existing `SMS` row). Payments with **distinct UTRs** never merge.
4. **Bidirectional Opposite-Source Reconciliation (`findCounterpartsLocked`, `±180_000 ms`):**
   - Searches `±DEFAULT_LATE_MERGE_WINDOW_MS` (`±180 s`) for `CAPTURE_CAPTURED` counterparts from the **opposite source** (`SMS` vs non-`SMS`) sharing `amount_minor` and `captured_by_uid`, never combining conflicting non-null UTRs, requiring exact sender equality when neither side carries a UTR, and validating `SmsMatcherRules.areSendersCompatible` (strict token-set containment / exact normalized match — distinct full names like `"Kiran Patel"` vs `"Kiran Shah"` stay separate):
     - Single resolved match (unique named match or unique counterpart when one side has a sender) → enriches in-place (`EnqueueResult.Enriched`, marking `CAPTURE_ENRICHED` so that counterpart is consumed and cannot pair with a subsequent payment).
     - Ambiguous candidates (`> 1` unresolved) → inserts separately as `CAPTURE_UNMATCHED` (`EnqueueResult.UnmatchedInserted`, not queued to `sync_outbox`).
     - Zero candidates → inserts a new `CAPTURE_CAPTURED` record and outbox entry (`EnqueueResult.Inserted`).
5. **New Payment Preservation & Async Inbox Enrichment (`applyAsyncEnrichment`):**
   - Identical amounts, senders, templates, or millisecond timestamps without matching `source_event_key`, notification slot/when, UTR, or an unconsumed opposite-source counterpart are **always preserved** as independent transactions with distinct IDs and `sync_outbox` entries.
   - When a UTR-less UPI notification is committed first, `TransactionDao.applyAsyncEnrichment` can later enrich it asynchronously by stable `record.id`, setting `CAPTURE_ENRICHED` (preserving `CAPTURE_UNMATCHED` if unmatched), incrementing `payload_version`, and upserting `sync_outbox` without triggering a second local alert.

### Account-Isolated Outbox Work
`TransactionDao` scopes `claimOutboxBatch`, `resetTransientBackoffForOnlineRetry`, `enqueueAllSyncableToOutbox`, `hasPendingOrRetryableOutboxWork`, and `nextScheduledOutboxAttemptAt` by `captured_by_uid = ?` (`ACCOUNT_OUTBOX`). Each signed-in account only claims, retries, or schedules uploads for rows it captured; rows captured by another account or unattributed legacy rows (`captured_by_uid IS NULL`) are left untouched.

---

## Retention & Schema Migrations (`v5`–`v11` → `v12`)

### Automated Retention Pruning
`TransactionDao.pruneOldTransactions(retentionDays = TransactionRetentionPolicy.DEFAULT_DAYS)` deletes completed records and their orphaned outbox entries older than **30 days** (`TransactionRetentionPolicy.DEFAULT_DAYS = 30`) matching:
```sql
(sync_status = 'SYNCED' OR sync_status = 'LOCAL_ONLY')
  AND capture_status != 'UNMATCHED'
  AND transaction_timestamp < ?
```
Unsynced (`SYNC_PENDING`, `SYNC_FAILED`) and `UNMATCHED` rows are never pruned. Pruning runs on `DefaultEcosystemCoordinator` startup and every `12 hours` inside `KeepAliveService`.

### Safe Upgrade from `v8`–`v11` and Legacy `paytm_webhook_queue.db`
- **In-place `v11 → v12` upgrade (`PayHookDatabaseHelper.onUpgrade`):**
  - Calls `ensureTransactionsColumns` to append `captured_by_uid` and `captured_by_email` without rewriting existing rows.
- **In-place `v8`–`v10` → `v12` upgrade (`PayHookDatabaseHelper.onUpgrade` → `LegacyDatabaseMigrator.migrateSchemaToCurrent`):**
  - Ensures `transactions` columns/indexes (including `captured_by_uid` and `captured_by_email`) and rebuilds `sync_outbox` without legacy `include_live_alert`.
  - Normalizes legacy transaction `id` values to `tx_<16hex>` (`sha256(oldKey)[:16]`), preserves recorded device IDs and normalizes `firebase_key` (`tx_<timestamp>_<deviceId>_<id>`), converts legacy `SENT` status to `SYNCED`, and keeps `sync_outbox` (`event_id`, `transaction_id`, `firebase_key`) aligned.
  - Executes `backfillPendingOutboxRows` to enqueue existing `SYNC_PENDING` / `SYNC_FAILED` syncable transactions into `sync_outbox`.
- **Legacy `paytm_webhook_queue.db` (v5–v7) migration:**
  - `LegacyDatabaseMigrator.migrateIfNeeded` checkpoints legacy WAL, copies to `payhook.db.migrating`, drops `webhook_deliveries`, converts amounts to `amount_minor` paise with normalized IDs/keys, rebuilds `transactions` + `sync_outbox` + `merchant_profile` at `db.version = 12`, atomically swaps into `payhook.db`, and cleans up legacy files only after readiness verification.
