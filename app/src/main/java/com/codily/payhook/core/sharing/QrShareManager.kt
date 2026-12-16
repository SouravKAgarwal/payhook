package com.codily.payhook.core.sharing

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Typeface
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import androidx.core.graphics.createBitmap
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object QrShareManager {

    private const val QR_SHARES_DIR = "qr_shares"
    private const val STALE_MAX_AGE_MS = 60 * 60 * 1000L

    fun buildShareMessage(
        payeeName: String,
        upiId: String,
        formattedAmount: String?,
        note: String?,
    ): String {
        val sb = StringBuilder()
        if (!formattedAmount.isNullOrBlank()) {
            sb.append("Pay ₹").append(formattedAmount).append(" to ").append(payeeName)
        } else {
            sb.append("Pay ").append(payeeName)
        }
        sb.append("\nUPI ID: ").append(upiId)
        note?.trim()?.takeIf { it.isNotEmpty() }?.let {
            sb.append("\nNote: ").append(it)
        }
        return sb.toString()
    }

    fun renderShareCardBitmap(
        qrBitmap: Bitmap,
        payeeName: String,
        upiId: String,
        formattedAmount: String?,
    ): Bitmap {
        val width = 960
        val height = 1220
        val out = createBitmap(width, height)
        val canvas = Canvas(out)
        canvas.drawColor(Color.WHITE)

        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(15, 23, 42)
            textSize = 48f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val subtitlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(71, 85, 105)
            textSize = 32f
            textAlign = Paint.Align.CENTER
        }
        val amountBgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(224, 242, 254)
        }
        val amountTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(3, 105, 161)
            textSize = 40f
            textAlign = Paint.Align.CENTER
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val footerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.rgb(100, 116, 139)
            textSize = 26f
            textAlign = Paint.Align.CENTER
        }

        val cx = width / 2f
        canvas.drawText(payeeName.take(34), cx, 110f, titlePaint)
        canvas.drawText(upiId.take(44), cx, 165f, subtitlePaint)

        val qrTop = if (!formattedAmount.isNullOrBlank()) {
            val pillRect = RectF(cx - 210f, 195f, cx + 210f, 265f)
            canvas.drawRoundRect(pillRect, 35f, 35f, amountBgPaint)
            canvas.drawText("₹$formattedAmount", cx, 245f, amountTextPaint)
            310
        } else {
            240
        }

        val qrSize = 720
        val left = (width - qrSize) / 2
        canvas.drawBitmap(
            qrBitmap,
            null,
            Rect(left, qrTop, left + qrSize, qrTop + qrSize),
            Paint(Paint.FILTER_BITMAP_FLAG),
        )

        canvas.drawText("Scan with any UPI app", cx, 1135f, footerPaint)
        return out
    }

    fun createShareUri(
        context: Context,
        qrBitmap: Bitmap,
        payeeName: String,
        upiId: String,
        formattedAmount: String?,
    ): Uri {
        val dir = File(context.cacheDir, QR_SHARES_DIR).apply { mkdirs() }
        pruneOldShareFiles(dir)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val file = File(dir, "upi_qr_$ts.png")
        val cardBitmap = renderShareCardBitmap(qrBitmap, payeeName, upiId, formattedAmount)
        try {
            FileOutputStream(file).use { stream ->
                cardBitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            }
        } finally {
            cardBitmap.recycle()
        }
        return FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
    }

    fun buildShareIntent(
        context: Context,
        qrBitmap: Bitmap,
        payeeName: String,
        upiId: String,
        formattedAmount: String?,
        note: String?,
    ): Intent {
        val uri = createShareUri(context, qrBitmap, payeeName, upiId, formattedAmount)
        val text = buildShareMessage(payeeName, upiId, formattedAmount, note)
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, text)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return Intent.createChooser(sendIntent, "Share UPI QR").apply {
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun saveQrToGallery(
        context: Context,
        qrBitmap: Bitmap,
        payeeName: String,
        upiId: String,
        formattedAmount: String?,
    ): Result<String> {
        val cardBitmap = renderShareCardBitmap(qrBitmap, payeeName, upiId, formattedAmount)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = "PayHook_UPI_QR_$ts.png"
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/PayHook")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val itemUri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: return Result.failure(IllegalStateException("Unable to create image entry"))
                resolver.openOutputStream(itemUri)?.use { out ->
                    cardBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: return Result.failure(IllegalStateException("Unable to open gallery output stream"))

                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(itemUri, values, null, null)
                Result.success("Saved to Pictures/PayHook/$fileName")
            } else {
                val picturesDir = context.getExternalFilesDir(Environment.DIRECTORY_PICTURES)
                    ?: File(context.filesDir, "qr_saved")
                if (!picturesDir.exists()) picturesDir.mkdirs()
                val dest = File(picturesDir, fileName)
                FileOutputStream(dest).use { out ->
                    cardBitmap.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                Result.success("Saved QR image: $fileName")
            }
        } catch (e: Exception) {
            Result.failure(e)
        } finally {
            cardBitmap.recycle()
        }
    }

    private fun pruneOldShareFiles(dir: File) {
        val cutoff = System.currentTimeMillis() - STALE_MAX_AGE_MS
        dir.listFiles()?.forEach { f ->
            if (f.lastModified() < cutoff) f.delete()
        }
    }
}
