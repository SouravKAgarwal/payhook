package com.codily.payhook

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.core.sharing.QrShareManager
import com.codily.payhook.data.qr.MerchantProfileRepository
import com.codily.payhook.data.qr.UpiQrImageDecoder
import com.codily.payhook.data.qr.ZxingQrGenerator
import com.codily.payhook.data.repository.FirebaseSharedQrRepository
import com.codily.payhook.domain.qr.QrSourceType
import com.codily.payhook.domain.qr.SharedQrRecord
import com.codily.payhook.domain.qr.SharedQrRepository
import com.codily.payhook.domain.qr.UpiUriBuilder
import com.codily.payhook.features.qr.QrViewModel
import com.google.zxing.BinaryBitmap
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.google.zxing.qrcode.QRCodeReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URLDecoder

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class Phase6UpiQrTest {

    private lateinit var context: Context
    private val testDispatcher = StandardTestDispatcher()

    private fun hasQueryParameter(uri: String?, name: String): Boolean =
        uri?.substringAfter('?', "")
            ?.substringBefore('#')
            ?.split('&')
            ?.any { it.substringBefore('=') == name } == true

    private class FakeSharedQrRepository : SharedQrRepository {
        val state = MutableStateFlow<SharedQrRecord?>(null)
        val publishedHistory = mutableListOf<SharedQrRecord>()

        override fun observeSharedQr(ownerUid: String?): Flow<SharedQrRecord?> = state

        override suspend fun publishSharedQr(record: SharedQrRecord): Result<Unit> {
            publishedHistory += record
            state.value = record
            return Result.success(Unit)
        }

        override suspend fun clearSharedQr(): Result<Unit> {
            state.value = null
            return Result.success(Unit)
        }
    }

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        Dispatchers.setMain(testDispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        context.deleteDatabase("phase6_qr_test.db")
    }

    @Test
    fun `upiUriBuilder builds optional and fixed amount URIs with proper encoding`() {
        val fixed = UpiUriBuilder.validateAndBuild(
            rawUpiId = "  merchant@okicici  ",
            rawPayeeName = "  Merchant Name  ",
            rawAmount = "500",
            rawNote = null,
        )
        assertTrue(fixed.isValid)
        assertEquals("upi://pay?pa=merchant@okicici&pn=Merchant%20Name&am=500.00&cu=INR", fixed.uri)
        assertEquals("500.00", fixed.formattedAmount)

        val decimalFixed = UpiUriBuilder.validateAndBuild(
            rawUpiId = "shop@okaxis",
            rawPayeeName = "Rama & Sons",
            rawAmount = "125.5",
            rawNote = "Order #12 / Table 4",
        )
        assertTrue(decimalFixed.isValid)
        val uriStr = decimalFixed.uri!!
        assertTrue(uriStr.contains("am=125.50"))
        assertTrue(uriStr.contains("cu=INR"))
        assertTrue(URLDecoder.decode(uriStr, "UTF-8").contains("pn=Rama & Sons"))
        assertTrue(URLDecoder.decode(uriStr, "UTF-8").contains("tn=Order #12 / Table 4"))

        // Blank amount builds clean URI without &am=
        val blankAmount = UpiUriBuilder.validateAndBuild(
            rawUpiId = "merchant@okicici",
            rawPayeeName = "Merchant Name",
            rawAmount = "",
            rawNote = "   ",
        )
        assertTrue(blankAmount.isValid)
        assertEquals(
            "upi://pay?pa=merchant@okicici&pn=Merchant%20Name&mam=0.01&cu=INR",
            blankAmount.uri,
        )
        assertNull(blankAmount.formattedAmount)
    }

    @Test
    fun `upiUriBuilder preserves uploaded official QR parameters and signature when unmodified`() {
        val officialSignedQr =
            "upi://pay?pa=paytmqr281005050101abc@paytm&pn=Sunrise%20Foods&mc=5499&mode=02&orgid=000000&sign=MEUCIQDemoSig=="

        // Blank amount + matching payee preserves exact signed official payload untouched
        val preserved = UpiUriBuilder.validateAndBuild(
            rawUpiId = "paytmqr281005050101abc@paytm",
            rawPayeeName = "Sunrise Foods",
            rawAmount = "",
            rawNote = "",
            baseUpiUri = officialSignedQr,
        )
        assertTrue(preserved.isValid)
        assertEquals(officialSignedQr, preserved.uri)
        assertEquals(QrSourceType.UPLOADED, preserved.request?.sourceType)
        assertTrue(preserved.request?.isSignedQr == true)

        // Adding a fixed amount keeps mc/mode/orgid while stripping invalid signature
        val withAmount = UpiUriBuilder.validateAndBuild(
            rawUpiId = "paytmqr281005050101abc@paytm",
            rawPayeeName = "Sunrise Foods",
            rawAmount = "250",
            rawNote = "",
            baseUpiUri = officialSignedQr,
        )
        assertTrue(withAmount.isValid)
        val updatedUri = withAmount.uri!!
        assertTrue(updatedUri.contains("mc=5499"))
        assertTrue(updatedUri.contains("mode=02"))
        assertTrue(updatedUri.contains("am=250.00"))
        assertFalse(updatedUri.contains("sign="))
    }

    @Test
    fun `upiUriBuilder rejects invalid VPAs, missing names, and invalid amounts`() {
        listOf("", "   ", "invalidvpa", "@upi", "merchant@", "bad vpa@upi").forEach { badVpa ->
            val res = UpiUriBuilder.validateAndBuild(badVpa, "Store", "", null)
            assertFalse("Expected invalid VPA '$badVpa'", res.isValid)
            assertNotNull(res.errors.upiIdError)
            assertNull(res.uri)
        }

        val badName = UpiUriBuilder.validateAndBuild("shop@upi", "   ", "", null)
        assertFalse(badName.isValid)
        assertNotNull(badName.errors.payeeNameError)

        listOf("0", "0.00", "-50", "12.345", "12abc", "100000.01").forEach { badAmt ->
            val res = UpiUriBuilder.validateAndBuild("shop@upi", "Shop", badAmt, null)
            assertFalse("Expected invalid amount '$badAmt'", res.isValid)
            assertNotNull(res.errors.amountError)
            assertNull(res.uri)
        }
    }

    @Test
    fun `shared QR payload strips amount from URI and base URI`() {
        val fixedUri = "upi://pay?pa=shop@okaxis&pn=Shop&am=500.00&cu=INR"
        val payload = FirebaseSharedQrRepository.toPayloadMap(
            record = SharedQrRecord(
                ownerUid = "owner-1",
                upiId = "shop@okaxis",
                payeeName = "Shop",
                upiUri = fixedUri,
                baseUpiUri = fixedUri,
                amountMinor = 50000L,
            ),
            ownerUid = "owner-1",
            deviceId = "device-1",
            deviceName = "Device",
        )

        assertFalse(hasQueryParameter(payload["upiUri"] as String, "am"))
        assertFalse(hasQueryParameter(payload["baseUpiUri"] as String, "am"))
        assertFalse(payload.containsKey("amountMinor"))
        assertTrue((payload["upiUri"] as String).contains("mam=0.01"))

        assertTrue(FirebaseSharedQrRepository.hasSameQrContent(payload, payload + ("updatedAt" to 999L)))
        assertFalse(
            FirebaseSharedQrRepository.hasSameQrContent(
                payload,
                payload + ("upiUri" to "upi://pay?pa=shop@okaxis&pn=Shop&mam=0.01&cu=INR&tn=changed"),
            ),
        )
    }

    @Test
    fun `zxingQrGenerator and image decoder round-trip standard and dark poster QRs`() {
        assertNull(ZxingQrGenerator().generate("", 512))
        assertNull(ZxingQrGenerator().generate("upi://pay?pa=shop@upi&pn=Shop&cu=INR", 0))

        val payload = "upi://pay?pa=merchant@okaxis&pn=Merchant%20Name&mc=5499&cu=INR"
        val bmp = ZxingQrGenerator().generate(payload, 360)!!
        val pixels = IntArray(bmp.width * bmp.height)
        bmp.getPixels(pixels, 0, bmp.width, 0, 0, bmp.width, bmp.height)
        val binary = BinaryBitmap(HybridBinarizer(RGBLuminanceSource(bmp.width, bmp.height, pixels)))
        assertEquals(payload, QRCodeReader().decode(binary).text)

        // Gallery decoder decodes both crisp and dark-inverted poster bitmaps cleanly
        val poster = Bitmap.createBitmap(640, 800, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(poster)
        canvas.drawColor(Color.rgb(18, 18, 22))
        canvas.drawBitmap(bmp, 140f, 220f, null)

        val decoded = UpiQrImageDecoder.decodeFromBitmap(poster)
        assertTrue(decoded.isSuccess)
        assertEquals("merchant@okaxis", decoded.getOrThrow().upiId)
        assertEquals("Merchant Name", decoded.getOrThrow().payeeName)
    }

    @Test
    fun `qrViewModel shares uploaded and generated QR from owner to connected devices without transactions`() = runTest {
        val db = TransactionQueueDb.createForTest(context, "phase6_qr_test.db")
        val repo = MerchantProfileRepository(db, ZxingQrGenerator(), ioDispatcher = testDispatcher, computeDispatcher = testDispatcher)
        val fakeShared = FakeSharedQrRepository()

        val ownerVm = QrViewModel(repo, fakeShared, ownerUid = "owner-1", isOwner = true, isPairedUser = false)
        val ownerJob = launch(UnconfinedTestDispatcher(testScheduler)) { ownerVm.uiState.collect {} }
        advanceUntilIdle()

        assertFalse(ownerVm.uiState.value.isMerchantConfigured)

        // Owner imports official uploaded QR payload
        val officialPayload = "upi://pay?pa=cafe@okicici&pn=Sunrise%20Cafe&mc=5812&mam=0.01&cu=INR"
        var importRes: Result<Unit>? = null
        ownerVm.importScannedQrPayload(officialPayload) { importRes = it }
        advanceUntilIdle()

        assertTrue(importRes?.isSuccess == true)
        assertTrue(ownerVm.uiState.value.isMerchantConfigured)
        assertEquals(QrSourceType.UPLOADED, ownerVm.uiState.value.sourceType)
        assertEquals(officialPayload, ownerVm.uiState.value.upiUri)
        assertNotNull(ownerVm.uiState.value.qrBitmap)
        assertTrue(fakeShared.publishedHistory.isNotEmpty())
        assertEquals(officialPayload, fakeShared.state.value?.upiUri)

        // Owner's fixed amount changes only this device's QR and is never published.
        val publishedQrCount = fakeShared.publishedHistory.size
        ownerVm.onPresetAmountClicked("500")
        advanceUntilIdle()
        assertEquals("500.00", ownerVm.uiState.value.formattedAmount)
        assertFalse(hasQueryParameter(fakeShared.state.value?.upiUri, "am"))
        assertNull(fakeShared.state.value?.amountMinor)
        assertEquals(publishedQrCount, fakeShared.publishedHistory.size)

        // Connected non-owner device (RELAY/VIEWER) observes shared_qr live in read-only mode
        val viewerDb = TransactionQueueDb.createForTest(context, "phase6_qr_viewer_test.db")
        val viewerRepo = MerchantProfileRepository(viewerDb, ZxingQrGenerator(), ioDispatcher = testDispatcher, computeDispatcher = testDispatcher)
        val viewerVm = QrViewModel(viewerRepo, fakeShared, ownerUid = "owner-1", isOwner = false, isPairedUser = true)
        val viewerJob = launch(UnconfinedTestDispatcher(testScheduler)) { viewerVm.uiState.collect {} }
        advanceUntilIdle()

        assertTrue(viewerVm.uiState.value.isReadOnlySharedQr)
        assertEquals("Sunrise Cafe", viewerVm.uiState.value.payeeName)
        assertEquals("cafe@okicici", viewerVm.uiState.value.upiId)
        assertNull(viewerVm.uiState.value.formattedAmount)
        assertFalse(hasQueryParameter(viewerVm.uiState.value.upiUri, "am"))
        assertNotNull(viewerVm.uiState.value.qrBitmap)

        // Legacy synchronized amounts are ignored, including amounts embedded in old QR URIs.
        fakeShared.state.value = fakeShared.state.value?.copy(
            upiUri = "upi://pay?pa=cafe@okicici&pn=Sunrise%20Cafe&am=500.00&cu=INR",
            amountMinor = 50000L,
        )
        advanceUntilIdle()
        assertNull(viewerVm.uiState.value.formattedAmount)
        assertFalse(hasQueryParameter(viewerVm.uiState.value.upiUri, "am"))

        // Owner clearing its local amount does not change the QR shared with connected devices.
        ownerVm.resetAmount()
        advanceUntilIdle()
        assertNull(ownerVm.uiState.value.formattedAmount)
        assertEquals(officialPayload, viewerVm.uiState.value.upiUri)
        assertNull(viewerVm.uiState.value.formattedAmount)

        // Team device can set a local bill amount without publishing back to Firebase
        val publishCountBeforeTeamAmount = fakeShared.publishedHistory.size
        viewerVm.onAmountInputChanged("250")
        advanceUntilIdle()
        assertEquals("250.00", viewerVm.uiState.value.formattedAmount)
        assertTrue(viewerVm.uiState.value.upiUri?.contains("am=250.00") == true)
        assertEquals(publishCountBeforeTeamAmount, fakeShared.publishedHistory.size)

        // Team device clearing its local amount reverts to open QR without publishing
        viewerVm.resetAmount()
        advanceUntilIdle()
        assertNull(viewerVm.uiState.value.formattedAmount)
        assertEquals(officialPayload, viewerVm.uiState.value.upiUri)
        assertEquals(publishCountBeforeTeamAmount, fakeShared.publishedHistory.size)

        // QR generation and sharing NEVER creates transactions
        assertEquals(0, db.getAllTransactions().size)

        // Share message omits "Open Amount" text when amount is blank
        val msgNoAmount = QrShareManager.buildShareMessage("Sunrise Cafe", "cafe@okicici", null, null)
        assertFalse(msgNoAmount.contains("Open Amount", ignoreCase = true))
        assertFalse(msgNoAmount.contains("₹"))
        assertTrue(msgNoAmount.contains("cafe@okicici"))

        // Share card bitmap without amount renders cleanly without "Open Amount" pill
        val shareCard = QrShareManager.renderShareCardBitmap(
            ownerVm.uiState.value.qrBitmap!!,
            "Sunrise Cafe",
            "cafe@okicici",
            null,
        )
        assertEquals(960, shareCard.width)
        assertEquals(1220, shareCard.height)
        shareCard.recycle()

        ownerJob.cancel()
        viewerJob.cancel()
        db.close()
        viewerDb.close()
        context.deleteDatabase("phase6_qr_viewer_test.db")
    }
}
