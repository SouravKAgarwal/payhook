package com.codily.payhook.data.qr

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.graphics.scale
import com.codily.payhook.domain.qr.ParsedUpiUri
import com.codily.payhook.domain.qr.UpiUriBuilder
import com.google.zxing.BarcodeFormat
import com.google.zxing.BinaryBitmap
import com.google.zxing.DecodeHintType
import com.google.zxing.LuminanceSource
import com.google.zxing.MultiFormatReader
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.GlobalHistogramBinarizer
import com.google.zxing.common.HybridBinarizer
import kotlin.math.max
import kotlin.math.roundToInt

/**
 * Decodes UPI QR payloads from uploaded gallery images/screenshots using ZXing
 * across normal, high-contrast, inverted (dark mode), and center-cropped passes.
 */
object UpiQrImageDecoder {

    private const val MAX_DECODE_DIMENSION_PX = 1280

    private val decodeHints: Map<DecodeHintType, Any> = mapOf(
        DecodeHintType.TRY_HARDER to true,
        DecodeHintType.POSSIBLE_FORMATS to listOf(BarcodeFormat.QR_CODE),
        DecodeHintType.CHARACTER_SET to "UTF-8",
    )

    fun decodeFromUri(context: Context, uri: Uri): Result<ParsedUpiUri> {
        return try {
            val bitmap = loadScaledBitmap(context, uri)
                ?: return Result.failure(IllegalArgumentException("Unable to read the selected image"))
            try {
                decodeFromBitmap(bitmap)
            } finally {
                bitmap.recycle()
            }
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun decodeFromBitmap(bitmap: Bitmap): Result<ParsedUpiUri> {
        val scaled = scaleDownIfNeeded(bitmap)
        try {
            val candidates = buildList {
                add(scaled)
                // Center crop helps isolate QR codes inside PhonePe/Paytm/GPay downloaded posters
                val minSide = minOf(scaled.width, scaled.height)
                if (minSide >= 160 && (scaled.width != scaled.height || minSide > 280)) {
                    val cropSize = (minSide * 0.72f).roundToInt().coerceAtLeast(120)
                    val left = ((scaled.width - cropSize) / 2).coerceAtLeast(0)
                    val top = ((scaled.height - cropSize) / 2).coerceAtLeast(0)
                    add(Bitmap.createBitmap(scaled, left, top, cropSize, cropSize))
                }
            }
            for ((index, bmp) in candidates.withIndex()) {
                val decodedText = tryDecodeRawText(bmp)
                if (index > 0) {
                    bmp.recycle()
                }
                if (decodedText != null) {
                    val parsed = UpiUriBuilder.parseUpiUri(decodedText)
                        ?: return Result.failure(
                            IllegalArgumentException("This QR is not a valid UPI payment code"),
                        )
                    return Result.success(parsed)
                }
            }
            return Result.failure(
                IllegalArgumentException("No QR code detected in the selected image. Try a clearer crop or Scan QR."),
            )
        } finally {
            if (scaled !== bitmap) {
                scaled.recycle()
            }
        }
    }

    private fun tryDecodeRawText(bitmap: Bitmap): String? {
        val width = bitmap.width
        val height = bitmap.height
        if (width <= 0 || height <= 0) return null
        val pixels = IntArray(width * height)
        bitmap.getPixels(pixels, 0, width, 0, 0, width, height)
        val source: LuminanceSource = RGBLuminanceSource(width, height, pixels)
        val reader = MultiFormatReader().apply { setHints(decodeHints) }

        val attempts = sequenceOf(
            BinaryBitmap(HybridBinarizer(source)),
            BinaryBitmap(GlobalHistogramBinarizer(source)),
            BinaryBitmap(HybridBinarizer(source.invert())),
            BinaryBitmap(GlobalHistogramBinarizer(source.invert())),
        )
        for (binary in attempts) {
            try {
                val result = reader.decodeWithState(binary)
                val text = result.text?.trim()
                if (!text.isNullOrEmpty()) return text
            } catch (_: Exception) {
                reader.reset()
            }
        }
        return null
    }

    private fun loadScaledBitmap(context: Context, uri: Uri): Bitmap? {
        val resolver = context.contentResolver
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, bounds)
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

        var sampleSize = 1
        val maxDim = max(bounds.outWidth, bounds.outHeight)
        while (maxDim / sampleSize > MAX_DECODE_DIMENSION_PX * 2) {
            sampleSize *= 2
        }
        val opts = BitmapFactory.Options().apply {
            inSampleSize = sampleSize
            inPreferredConfig = Bitmap.Config.ARGB_8888
        }
        val decoded = resolver.openInputStream(uri)?.use { stream ->
            BitmapFactory.decodeStream(stream, null, opts)
        } ?: return null
        val scaled = scaleDownIfNeeded(decoded)
        if (scaled !== decoded) {
            decoded.recycle()
        }
        return scaled
    }

    private fun scaleDownIfNeeded(bitmap: Bitmap): Bitmap {
        val maxDim = max(bitmap.width, bitmap.height)
        if (maxDim <= MAX_DECODE_DIMENSION_PX) return bitmap
        val ratio = MAX_DECODE_DIMENSION_PX.toFloat() / maxDim.toFloat()
        val newW = (bitmap.width * ratio).roundToInt().coerceAtLeast(1)
        val newH = (bitmap.height * ratio).roundToInt().coerceAtLeast(1)
        return bitmap.scale(newW, newH)
    }
}
