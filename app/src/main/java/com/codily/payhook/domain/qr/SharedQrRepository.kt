package com.codily.payhook.domain.qr

import kotlinx.coroutines.flow.Flow

data class SharedQrRecord(
    val ownerUid: String,
    val upiId: String,
    val payeeName: String,
    val upiUri: String,
    val baseUpiUri: String? = null,
    val note: String? = null,
    val amountMinor: Long? = null,
    val sourceType: QrSourceType = QrSourceType.GENERATED,
    val isSignedQr: Boolean = false,
    val updatedByDeviceId: String = "",
    val updatedByDeviceName: String = "",
    val updatedAt: Long = 0L,
)

interface SharedQrRepository {
    fun observeSharedQr(ownerUid: String?): Flow<SharedQrRecord?>

    suspend fun publishSharedQr(record: SharedQrRecord): Result<Unit>

    suspend fun clearSharedQr(): Result<Unit>
}
