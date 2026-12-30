# UPI QR Collection Module

PayHook's **Collect** tab (`nav_collect` / `tab_collect`, also accessible from any screen via the `SduiTopHeader` **Open My UPI QR** icon button) lets store Owners configure, import, customize, display, and share a UPI payment QR code—while automatically synchronizing the **amount-free merchant QR** to all paired team devices.

---

## Module Architecture

| Component | Package / File | Responsibility |
| --- | --- | --- |
| **Domain Models** | [UpiPaymentRequest.kt](../app/src/main/java/com/codily/payhook/domain/qr/UpiPaymentRequest.kt) | Defines `QrSourceType` (`GENERATED`, `UPLOADED`), `ParsedUpiUri`, `UpiPaymentRequest`, `QrValidationErrors`, and `UpiUriBuildResult` |
| **UPI URI Engine** | [UpiUriBuilder.kt](../app/src/main/java/com/codily/payhook/domain/qr/UpiUriBuilder.kt) | Parses `upi://pay?...` links, sanitizes invisible characters, validates VPA/payee/note/amount via `BigDecimal`, and constructs NPCI-compliant URIs |
| **Image QR Decoder** | [UpiQrImageDecoder.kt](../app/src/main/java/com/codily/payhook/data/qr/UpiQrImageDecoder.kt) | Decodes gallery images/posters (scaled to `<= 1280 px`) across `HybridBinarizer`, `GlobalHistogramBinarizer`, inverted dark-mode luminance, and a 72% center crop |
| **QR Bitmap Renderer** | [ZxingQrGenerator.kt](../app/src/main/java/com/codily/payhook/data/qr/ZxingQrGenerator.kt) | Renders `720×720` black-on-white ZXing QR bitmaps (`ErrorCorrectionLevel.M`, quiet-zone `margin = 4`) off the main thread |
| **Local & Shared Stores** | `MerchantProfileRepository`, `FirebaseSharedQrRepository` | Persists `merchant_profile` in `payhook.db` (`DB_VERSION = 12`) and syncs amount-free `shared_qr` payloads to `ecosystems/{ownerUid}/shared_qr` |
| **Share Card Exporter** | [QrShareManager.kt](../app/src/main/java/com/codily/payhook/core/sharing/QrShareManager.kt) | Composites a `960×1220` PNG card (`payeeName`, `upiId`, optional `₹amount` badge, QR bitmap) into `cacheDir/qr_shares/` for Android Sharesheet via `FileProvider` |
| **UI & State** | `QrViewModel`, `QrUiState`, `SduiDomainWidgets`, `PayHookModals` | Drives setup/edit modal (`MerchantProfileDialog`), Set Amount modal (`SetAmountDialog`), fullscreen QR viewer (`FullscreenQrDialog`), bitmap caching, and role-based read-only team state |

---

## Validation Rules & `upi://pay` URI Behavior

`UpiUriBuilder` enforces strict sanitization and NPCI formatting rules:

- **Invisible Character Stripping:** Removes zero-width and non-breaking spaces (`\u200B-\u200D`, `\uFEFF`, `\u00A0`) before validation.
- **Field Constraints:**
  - **VPA (`pa`):** Matches `^[A-Za-z0-9._-]{2,256}@[A-Za-z0-9.-]{2,64}$` with no internal whitespace (also supports pasting a full `upi://pay?...` URI into the UPI ID field).
  - **Payee Name (`pn`):** Required, `<= 80` characters (`MAX_PAYEE_NAME_LENGTH`).
  - **Payment Note (`tn`):** Optional, `<= 50` characters (`MAX_NOTE_LENGTH`).
  - **Fixed Amount (`am`):** Optional `BigDecimal` strictly `> 0.00` and `<= ₹1,00,000.00` (`MAX_UPI_AMOUNT_INR`), rejecting inputs with more than `2` decimal places and formatting strictly via `RoundingMode.UNNECESSARY`.
- **Signed QR Preservation vs. Rebuilding:**
  - **Unmodified uploaded QR:** When `payeeName`, `amount`, and `note` match the scanned/uploaded base payload and the payload already has an NPCI signature (`sign=`) or `mam=0.01`, `UpiUriBuilder.buildFromBaseUri` returns the **exact original URI verbatim** so bank/merchant signatures stay valid.
  - **Modified or generated QR:** Strips stale `sign` parameters when fields change, preserves extra merchant parameters (`mc`, `mode`, `orgid`, `purpose`, `mid`, etc.), sets `mam=0.01` (`MIN_EDITABLE_AMOUNT`), ensures `cu=INR`, and includes `&am=...` only when a fixed amount is active.

### Examples
- **Open amount (customer enters amount):**
  ```text
  upi://pay?pa=merchant@okicici&pn=Merchant%20Name&mam=0.01&cu=INR
  ```
- **Fixed amount (`₹500.00` with optional note):**
  ```text
  upi://pay?pa=merchant@okicici&pn=Merchant%20Name&am=500.00&mam=0.01&cu=INR&tn=Counter%201
  ```

---

## Collect Workflows & Multi-Device Sync

1. **Merchant Setup & Import (Owner / Standalone):**
   - Users enter business UPI details manually via `MerchantProfileDialog`, scan a live QR with ML Kit (`Scan QR`), or pick a screenshot/poster with `PickVisualMedia` (`Upload QR`).
   - `QrViewModel` caches the most recent generated `Bitmap` for identical URIs (`cachedQrUri` / `cachedQrBitmap`) and debounces Owner `shared_qr` RTDB publication by `300 ms`.
2. **Amount Customization, Fullscreen Preview & Sharing:**
   - **Set Amount (`SetAmountDialog`):** Supports custom amounts, quick presets (`₹100`, `₹200`, `₹500`, `₹1,000`), and **Clear** to revert to open amount.
   - **Fullscreen Preview (`FullscreenQrDialog`):** Tapping the QR bitmap expands it into a high-contrast fullscreen dialog for customer scanning.
   - **Share QR (`QrShareManager.buildShareIntent`):** Writes a PNG share card to `cacheDir/qr_shares/` (pruning files `> 1 hour` old) and launches `Intent.ACTION_SEND` via `FileProvider` with formatted payment text (`Pay ₹500.00 to ...` or `Pay ...`). The `₹amount` pill renders **only** when a fixed amount is set.
3. **Owner-to-Team Synchronization (`FirebaseSharedQrRepository`):**
   - Whenever an authenticated Owner saves/updates a merchant profile, `QrViewModel` publishes an **amount-free** `SharedQrRecord` to `ecosystems/{ownerUid}/shared_qr` using an RTDB `runTransaction` guarded by `hasSameQrContent` (preventing redundant writes).
   - Paired `RELAY` and `VIEWER` devices receive the merchant QR read-only (cannot edit the store's UPI profile), strip any legacy `amountMinor` field, and can apply **temporary local fixed-amount overrides** on their own screen (automatically cleared if the Owner updates `shared_qr`).

---

## Product Boundary

> [!IMPORTANT]
> **QR actions never create payment records.** Generating, importing, previewing, or sharing a UPI QR code never writes to SQLite `transactions` or Firebase `ecosystems/{ownerUid}/transactions`. Transaction records originate strictly from incoming payment app notifications (`PaytmNotificationListener`) and verified bank credit SMS (`SmsReceiver`).
