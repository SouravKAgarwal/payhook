# PayHook SQLite Database (`payhook.db`)

PayHook uses local SQLite (`TransactionQueueDb.kt`, `DB_VERSION = 9`) stored in `payhook.db`.

## Schema (Version 9)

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

Indexes:
- `idx_transactions_utr` on `transactions(utr COLLATE NOCASE)`
- `idx_transactions_upi_ref` on `transactions(upi_reference COLLATE NOCASE)`
- `idx_transactions_timestamp` on `transactions(transaction_timestamp DESC, id DESC)`
- `idx_transactions_capture_status` on `transactions(capture_status)`
- `idx_transactions_sync_status` on `transactions(sync_status)`
- `idx_transactions_device_id` on `transactions(device_id)`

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

## Separated Status Lifecycles

PayHook strictly decouples **capture/enrichment** from **cloud synchronization**:

- **`capture_status`**:
  - `CAPTURED` — Parsed from UPI app notification or bank credit SMS.
  - `ENRICHED` — Updated in-place with UTR/sender details from a matching SMS.
  - `UNMATCHED` — Ambiguous candidate (for example, multiple UTR-less payments with identical sender and amount) retained for user review rather than auto-merged; excluded from confirmed hero totals.
  - `IGNORED` — Excluded event.
- **`sync_status`**:
  - `LOCAL_ONLY` — Stored only on device (standalone device or sync disabled).
  - `SYNC_PENDING` — Queued for Firebase RTDB publication.
  - `SYNCED` — Confirmed written to Firebase RTDB (retains `firebase_key`).
  - `SYNC_FAILED` — Transient failure; remains eligible in `getPendingSyncBatch()` for `FirebaseSyncWorker` retry.

## Safe Migration from Legacy `paytm_webhook_queue.db`

On initialization (`TransactionQueueDb.migrateLegacyDatabaseIfNeeded`), if `paytm_webhook_queue.db` exists:
1. Checkpoints any legacy WAL (`PRAGMA wal_checkpoint(TRUNCATE)`).
2. Copies the legacy database to `payhook.db.migrating`.
3. Inside an atomic SQLite transaction (`migrateSchemaToV8`):
   - Drops `webhook_deliveries` and webhook indexes/columns (`payload_json`, `retry_count`, `last_error`, `matched_order`, etc.).
   - Preserves `id`, converts double `amount` safely to `amount_minor` paise via `BigDecimal` (`HALF_UP`), preserves `sender_name`, `source_app`, `upi_ref_number` → `utr`, notification title/text extracted from `payload_json`, `device_name`, `device_id`, and `created_at` → `transaction_timestamp` / `created_at`.
   - Creates `merchant_profile` and v8 indexes.
4. Atomically promotes `payhook.db.migrating` to `payhook.db` and cleans up legacy files only after confirming `db.version >= 8`. If interrupted mid-migration, the untouched legacy database remains intact for automatic retry on next launch.

## Deduplication & Enrichment Rules

1. **Exact reference / UTR match:** If a non-blank `utr` (or `upi_reference`) already exists in `transactions`, identical amount+UTR updates enrich blank fields (`sender_name`, `utr`, `upi_reference`) without creating a duplicate row. Distinct UTRs with the same sender and amount (e.g., two `₹500` payments from `Rahul` with UTR `123456123456` vs `789012789012`) are **always** kept separate.
2. **Late SMS enrichment:** A UTR-bearing SMS matching a **single** unambiguous UTR-less payment within `DEFAULT_LATE_MERGE_WINDOW_MS` (180s) updates that record in-place (`capture_status = ENRICHED`), preserving its original `id`, `transaction_timestamp`, `source_app`, and `sync_status` (if `LOCAL_ONLY` or `SYNCED` needs re-publish, `PaymentCaptureManager` triggers Firebase update).
3. **Ambiguous candidates:** When multiple UTR-less candidates could match a late SMS, the SMS is inserted separately with `capture_status = UNMATCHED` instead of guessing.
4. **Retention cleanup:** `pruneOldTransactions(retentionDays)` deletes only `(sync_status = SYNCED OR LOCAL_ONLY) AND capture_status != UNMATCHED` older than the configured cutoff (`14`, `30`, or `90` days), protecting unsynced (`SYNC_PENDING` / `SYNC_FAILED`) and `UNMATCHED` records.
