package com.codily.payhook.domain.qr

import android.graphics.Bitmap
import com.codily.payhook.MerchantProfileRecord
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

interface QrGenerationRepository {
    val merchantProfile: StateFlow<MerchantProfileRecord?>

    suspend fun loadMerchantProfile(): MerchantProfileRecord?

    suspend fun saveMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        baseUpiUri: String? = null,
    ): MerchantProfileRecord

    suspend fun generateQrBitmap(upiUri: String, sizePx: Int = 720): Bitmap?
}

internal object EmptyQrGenerationRepository : QrGenerationRepository {
    override val merchantProfile: StateFlow<MerchantProfileRecord?> = MutableStateFlow(null)

    override suspend fun loadMerchantProfile(): MerchantProfileRecord? = null

    override suspend fun saveMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        baseUpiUri: String?,
    ): MerchantProfileRecord {
        val now = System.currentTimeMillis()
        return MerchantProfileRecord("default", upiId, payeeName, defaultNote, baseUpiUri, now, now)
    }

    override suspend fun generateQrBitmap(upiUri: String, sizePx: Int): Bitmap? = null
}
