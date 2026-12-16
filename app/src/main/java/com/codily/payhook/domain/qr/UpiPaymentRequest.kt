package com.codily.payhook.domain.qr

enum class QrSourceType {
    GENERATED,
    UPLOADED,
}

data class ParsedUpiUri(
    val rawUri: String,
    val upiId: String,
    val payeeName: String? = null,
    val note: String? = null,
    val formattedAmount: String? = null,
    val hasSignature: Boolean = false,
    val params: Map<String, String> = emptyMap(),
)

data class UpiPaymentRequest(
    val upiId: String,
    val payeeName: String,
    val amountMinor: Long? = null,
    val note: String? = null,
    val currency: String = "INR",
    val baseUpiUri: String? = null,
    val isSignedQr: Boolean = false,
    val sourceType: QrSourceType = QrSourceType.GENERATED,
)

data class QrValidationErrors(
    val upiIdError: String? = null,
    val payeeNameError: String? = null,
    val amountError: String? = null,
    val noteError: String? = null,
) {
    val hasErrors: Boolean
        get() = upiIdError != null || payeeNameError != null || amountError != null || noteError != null
}

data class UpiUriBuildResult(
    val isValid: Boolean,
    val uri: String?,
    val request: UpiPaymentRequest?,
    val formattedAmount: String?,
    val errors: QrValidationErrors,
)
