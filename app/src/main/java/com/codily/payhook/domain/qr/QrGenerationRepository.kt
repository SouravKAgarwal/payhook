package com.codily.payhook.domain.qr

import android.graphics.Bitmap
import com.codily.payhook.domain.model.MerchantProfileRecord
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

    suspend fun decodeQrFromUri(uriString: String): Result<ParsedUpiUri>
}
