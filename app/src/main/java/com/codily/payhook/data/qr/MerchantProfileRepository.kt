package com.codily.payhook.data.qr

import android.content.Context
import android.graphics.Bitmap
import androidx.core.net.toUri
import com.codily.payhook.data.local.db.MerchantProfileDao
import com.codily.payhook.di.DefaultDispatcher
import com.codily.payhook.di.IoDispatcher
import com.codily.payhook.domain.model.MerchantProfileRecord
import com.codily.payhook.domain.qr.ParsedUpiUri
import com.codily.payhook.domain.qr.QrGenerationRepository
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class MerchantProfileRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val profileDao: MerchantProfileDao,
    private val qrGenerator: ZxingQrGenerator,
    @IoDispatcher private val ioDispatcher: CoroutineDispatcher,
    @DefaultDispatcher private val computeDispatcher: CoroutineDispatcher,
) : QrGenerationRepository {

    private val loadMutex = Mutex()
    private var loadedOnce = false

    private val _merchantProfile = MutableStateFlow<MerchantProfileRecord?>(null)
    override val merchantProfile: StateFlow<MerchantProfileRecord?> = _merchantProfile.asStateFlow()

    override suspend fun loadMerchantProfile(): MerchantProfileRecord? = withContext(ioDispatcher) {
        loadMutex.withLock {
            if (loadedOnce) {
                return@withLock _merchantProfile.value
            }
            val loaded = profileDao.getMerchantProfile()
            _merchantProfile.value = loaded
            loadedOnce = true
            loaded
        }
    }

    override suspend fun saveMerchantProfile(
        upiId: String,
        payeeName: String,
        defaultNote: String?,
        baseUpiUri: String?,
    ): MerchantProfileRecord = withContext(ioDispatcher) {
        loadMutex.withLock {
            val saved = profileDao.upsertMerchantProfile(
                upiId = upiId,
                payeeName = payeeName,
                defaultNote = defaultNote,
                baseUpiUri = baseUpiUri,
            )
            _merchantProfile.value = saved
            loadedOnce = true
            saved
        }
    }

    override suspend fun generateQrBitmap(upiUri: String, sizePx: Int): Bitmap? =
        withContext(computeDispatcher) {
            qrGenerator.generate(upiUri, sizePx)
        }

    override suspend fun decodeQrFromUri(uriString: String): Result<ParsedUpiUri> =
        withContext(computeDispatcher) {
            UpiQrImageDecoder.decodeFromUri(context, uriString.toUri())
        }
}
