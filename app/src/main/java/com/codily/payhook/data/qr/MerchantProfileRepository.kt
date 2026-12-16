package com.codily.payhook.data.qr

import android.graphics.Bitmap
import com.codily.payhook.MerchantProfileRecord
import com.codily.payhook.TransactionQueueDb
import com.codily.payhook.domain.qr.QrGenerationRepository
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MerchantProfileRepository private constructor(
    private val db: TransactionQueueDb,
    private val qrGenerator: ZxingQrGenerator,
    private val ioDispatcher: CoroutineDispatcher,
    private val computeDispatcher: CoroutineDispatcher,
    dummyForTestMarker: Boolean = true,
) : QrGenerationRepository {

    @Inject
    constructor(
        db: TransactionQueueDb,
        qrGenerator: ZxingQrGenerator,
    ) : this(
        db = db,
        qrGenerator = qrGenerator,
        ioDispatcher = Dispatchers.IO,
        computeDispatcher = Dispatchers.Default,
        dummyForTestMarker = false,
    )

    companion object {
        internal operator fun invoke(
            db: TransactionQueueDb,
            qrGenerator: ZxingQrGenerator,
            ioDispatcher: CoroutineDispatcher,
            computeDispatcher: CoroutineDispatcher,
        ): MerchantProfileRepository = MerchantProfileRepository(
            db = db,
            qrGenerator = qrGenerator,
            ioDispatcher = ioDispatcher,
            computeDispatcher = computeDispatcher,
            dummyForTestMarker = true,
        )
    }

    private val _merchantProfile = MutableStateFlow<MerchantProfileRecord?>(null)
    override val merchantProfile: StateFlow<MerchantProfileRecord?> = _merchantProfile.asStateFlow()

    override suspend fun loadMerchantProfile(): MerchantProfileRecord? = withContext(ioDispatcher) {
        val loaded = db.getMerchantProfile()
        _merchantProfile.value = loaded
        loaded
    }

    override suspend fun saveMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        baseUpiUri: String?,
    ): MerchantProfileRecord = withContext(ioDispatcher) {
        val cleanVpa = upiId.trim()
        val cleanName = payeeName.trim()
        val cleanNote = defaultNote?.trim()?.takeIf { it.isNotEmpty() }
        val cleanBaseUri = baseUpiUri?.trim()?.takeIf { it.isNotEmpty() }
        val saved = db.upsertMerchantProfile(
            upiId = cleanVpa,
            payeeName = cleanName,
            defaultNote = cleanNote,
            baseUpiUri = cleanBaseUri,
        )
        _merchantProfile.value = saved
        saved
    }

    override suspend fun generateQrBitmap(upiUri: String, sizePx: Int): Bitmap? =
        withContext(computeDispatcher) {
            qrGenerator.generate(upiUri, sizePx)
        }
}
