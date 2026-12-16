package com.codily.payhook.features.qr

import android.graphics.Bitmap
import com.codily.payhook.domain.qr.QrSourceType
import com.codily.payhook.domain.qr.QrValidationErrors

data class QrUiState(
    val isProfileLoaded: Boolean = false,
    val upiId: String = "",
    val payeeName: String = "",
    val defaultNote: String = "",
    val baseUpiUri: String? = null,
    val sourceType: QrSourceType = QrSourceType.GENERATED,
    val isSignedQr: Boolean = false,
    val amountInput: String = "",
    val noteInput: String = "",
    val upiUri: String? = null,
    val formattedAmount: String? = null,
    val qrBitmap: Bitmap? = null,
    val isGenerating: Boolean = false,
    val isOwner: Boolean = false,
    val isPairedDevice: Boolean = false,
    val connectedDeviceCount: Int = 1,
    val isSyncingToDevices: Boolean = false,
    val sharedToDevicesAt: Long = 0L,
    val validationErrors: QrValidationErrors = QrValidationErrors(),
) {
    val isMerchantConfigured: Boolean
        get() = upiId.isNotBlank() && payeeName.isNotBlank()

    val isReadOnlySharedQr: Boolean
        get() = isPairedDevice && !isOwner
}
