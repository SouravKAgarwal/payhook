# UPI QR Payments Module

PayHook's central **Collect** tab (`tab_collect.xml`, accessible via bottom navigation or the top header **My QR** shortcut from any main screen) lets an owner upload, scan, or generate a UPI QR code and automatically share it with all connected devices.

## Components

- **`domain/qr/UpiPaymentRequest.kt`:** Models `QrSourceType` (`GENERATED`, `UPLOADED`), `ParsedUpiUri`, `UpiPaymentRequest`, `QrValidationErrors`, and `UpiUriBuildResult`.
- **`domain/qr/UpiUriBuilder.kt`:**
  - Parses official `upi://pay?...` URIs from uploaded/scanned QRs or pasted links (`parseUpiUri`), preserving bank/NPCI merchant parameters (`pa`, `pn`, `mc`, `mode`, `orgid`, `purpose`, `mid`, `sign`, etc.).
  - Preserves unchanged signed uploaded URIs exactly so NPCI signatures (`sign=`) remain valid; unsigned open-amount URIs receive `mam=0.01`.
  - Validates VPA syntax (`^[A-Za-z0-9._-]{2,256}@[A-Za-z0-9.-]{2,64}$`), strips invisible whitespace (`\u200B`, `\u00A0`), validates payee name (`<= 80` chars), payment note (`<= 50` chars), and optional amounts strictly with `BigDecimal` (`> 0.00`, `<= ₹1,00,000.00`, max 2 decimal places).
- **`data/qr/UpiQrImageDecoder.kt`:** Decodes UPI QRs from gallery screenshots and posters across `HybridBinarizer`, `GlobalHistogramBinarizer`, inverted luminance (dark mode), and center-cropped passes.
- **`data/qr/ZxingQrGenerator.kt`:** Renders URIs into high-contrast black-on-white ZXing `Bitmap` QR matrices (`EncodeHintType.ERROR_CORRECTION = M`, quiet-zone margin `4`).
- **`data/qr/MerchantProfileRepository.kt` & `data/repository/FirebaseSharedQrRepository.kt`:**
  - Owner persists merchant UPI ID, payee name, optional note, and `base_upi_uri` locally in SQLite (`payhook.db` table `merchant_profile`, v9).
  - When signed in as Ecosystem Owner, the merchant QR publishes to `ecosystems/{ownerUid}/shared_qr` so connected `RELAY` and `VIEWER` devices receive it automatically (read-only on non-owner devices). Fixed amounts remain local to the device and are never included in the shared QR payload.
- **`core/sharing/QrShareManager.kt`:**
  - **Share PNG:** Renders a clean share card (Payee Name, UPI ID, crisp QR bitmap, optional `₹amount` pill **only when an amount is specified**—no `"Open Amount UPI QR"` pill), writes temporarily to `cacheDir/qr_shares/`, and opens Android Sharesheet via `FileProvider`.
  - **Save Image:** Uses scoped `MediaStore.Images.Media` (`RELATIVE_PATH = Pictures/PayHook`) on Android 10+ (API 29+) or app-scoped external `DIRECTORY_PICTURES/PayHook` on API 26–28.

## UPI Payment URI Format

- **No amount entered (customer enters amount in their UPI app):**
  - Generated: `upi://pay?pa=merchant@okicici&pn=Merchant%20Name&mam=0.01&cu=INR` (`mam` sets a ₹0.01 minimum while allowing the customer to enter an amount).
  - Unsigned uploaded QR: Preserves bank parameters and adds `mam=0.01` when rebuilding an open-amount URI.
  - Signed uploaded QR: Preserves the exact signed URI unchanged so its signature remains valid.
- **Optional fixed amount entered:**
  ```text
  upi://pay?pa=merchant@okicici&pn=Merchant%20Name&am=500.00&cu=INR
  ```
  (with `&tn=...` appended only when an optional payment note is non-blank)
- A fixed amount changes only the current device's generated QR. Connected devices receive the merchant QR without an amount, including when reading older shared records that contained a fixed amount.

## Important Product Boundary

**Generating, uploading, displaying, sharing, or saving a UPI QR code never writes to SQLite `transactions` or marks any payment as received.** Received payments continue to originate solely from payment notifications (`PaytmNotificationListener`) and bank credit SMS (`SmsReceiver`).
