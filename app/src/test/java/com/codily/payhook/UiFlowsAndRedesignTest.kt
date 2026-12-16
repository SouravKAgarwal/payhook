package com.codily.payhook

import android.graphics.Bitmap
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.widget.EditText
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.isVisible
import com.google.android.material.chip.Chip
import com.google.android.material.textfield.TextInputLayout
import org.robolectric.Shadows.shadowOf
import org.robolectric.shadows.ShadowDialog
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.databinding.ActivityMainBinding
import com.codily.payhook.databinding.IncludeConnectedOwnerCardBinding
import com.codily.payhook.databinding.IncludeQrPreviewBinding
import com.codily.payhook.databinding.IncludeSettingsAlertsBinding
import com.codily.payhook.databinding.IncludeTransactionsHeaderBinding
import com.codily.payhook.databinding.ScreenConnectedDevicesBinding
import com.codily.payhook.databinding.TabCollectBinding
import com.codily.payhook.databinding.TabHomeBinding
import com.codily.payhook.databinding.TabSystemBinding
import com.codily.payhook.databinding.TabTransactionsBinding
import com.codily.payhook.features.devices.DevicesUiState
import com.codily.payhook.features.home.HomeUiState
import com.codily.payhook.features.qr.QrScreenController
import com.codily.payhook.features.qr.QrUiState
import com.codily.payhook.ui.ConnectedDevicesController
import com.codily.payhook.ui.HomeTabController
import com.codily.payhook.ui.SettingsTabController
import com.codily.payhook.ui.TransactionsTabController
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class UiFlowsAndRedesignTest {

    private lateinit var activity: AppCompatActivity

    @Before
    fun setUp() {
        activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_PaytmWebhookBridge)
    }

    @Test
    fun `top header has no sync button and back navigation returns non-home tabs to home first`() {
        val mainBinding = ActivityMainBinding.inflate(LayoutInflater.from(activity))
        assertNull(mainBinding.topHeader.findViewById(resourcesId("btnTopRefresh")))

        assertEquals(
            MainActivity.BackAction.GO_HOME,
            MainActivity.resolveBackAction(isLocked = false, currentTabId = R.id.nav_transactions, isActivitySearchOpen = false),
        )
        assertEquals(
            MainActivity.BackAction.COLLAPSE_SEARCH,
            MainActivity.resolveBackAction(isLocked = false, currentTabId = R.id.nav_transactions, isActivitySearchOpen = true),
        )
        assertEquals(
            MainActivity.BackAction.GO_HOME,
            MainActivity.resolveBackAction(isLocked = false, currentTabId = R.id.nav_collect, isActivitySearchOpen = false),
        )
        assertEquals(
            MainActivity.BackAction.GO_HOME,
            MainActivity.resolveBackAction(isLocked = false, currentTabId = R.id.nav_devices, isActivitySearchOpen = false),
        )
        assertEquals(
            MainActivity.BackAction.GO_HOME,
            MainActivity.resolveBackAction(isLocked = false, currentTabId = R.id.nav_system, isActivitySearchOpen = false),
        )
        assertEquals(
            MainActivity.BackAction.EXIT_APP,
            MainActivity.resolveBackAction(isLocked = false, currentTabId = R.id.nav_home, isActivitySearchOpen = false),
        )
        assertEquals(
            MainActivity.BackAction.EXIT_APP,
            MainActivity.resolveBackAction(isLocked = true, currentTabId = R.id.nav_collect, isActivitySearchOpen = false),
        )
    }

    @Test
    fun `home tab removes two status cards and displays single-line bold named greeting`() {
        val binding = TabHomeBinding.inflate(LayoutInflater.from(activity))
        assertNull(binding.root.findViewById<View>(resourcesId("cardHomeCaptureStatus")))
        assertNull(binding.root.findViewById<View>(resourcesId("cardHomeDeviceSync")))
        assertEquals(1, binding.tvHomeGreeting.maxLines)

        val controller = HomeTabController(
            context = activity,
            binding = binding,
            onJumpToMissingSetup = {},
            onNavigateTab = {},
            onOpenConnectedDevices = {},
            onOpenCollect = {},
            onTransactionClick = {},
            onUpdateActionClick = {},
        ).apply { bind() }

        assertEquals("Good morning, Sourav", HomeTabController.formatGreeting(activity, 8, "Sourav"))
        assertEquals("Good afternoon, Sourav", HomeTabController.formatGreeting(activity, 14, "Sourav"))
        assertEquals("Good evening!", HomeTabController.formatGreeting(activity, 20, "  "))

        controller.render(
            HomeUiState(
                isLoading = false,
                isOwner = false,
                isPairedUser = true,
                myDeviceName = "Sourav",
                merchantPayeeName = "",
                merchantUpiId = "",
            ),
        )
        assertTrue(binding.tvHomeGreeting.text.toString().endsWith(", Sourav"))
        assertEquals(View.GONE, binding.tvHomeProfileSubtitle.visibility)

        controller.render(
            HomeUiState(
                isLoading = false,
                isOwner = true,
                myDeviceName = "Sourav",
                merchantPayeeName = "Sunrise Cafe",
                merchantUpiId = "cafe@okicici",
            )
        )
        assertEquals(View.VISIBLE, binding.tvHomeProfileSubtitle.visibility)
        assertEquals("Sunrise Cafe · cafe@okicici", binding.tvHomeProfileSubtitle.text.toString())
    }

    @Test
    fun `activity tab removes device filter chips and duplicate hero card and updates header summary`() {
        val txBinding = TabTransactionsBinding.inflate(LayoutInflater.from(activity))
        assertNull(txBinding.root.findViewById<View>(resourcesId("chipAll")))
        assertNull(txBinding.root.findViewById<View>(resourcesId("chipThisDevice")))

        val headerBinding = IncludeTransactionsHeaderBinding.inflate(LayoutInflater.from(activity))
        assertNull(headerBinding.root.findViewById<View>(resourcesId("switchListener")))
        assertNull(headerBinding.root.findViewById<View>(resourcesId("tvListenerStatus")))
        assertNull(headerBinding.root.findViewById<View>(resourcesId("tvSummaryTotalAmount")))

        val controller = TransactionsTabController(
            context = activity,
            binding = txBinding,
            onJumpToMissingSetup = {},
            onTransactionClick = {},
        ).apply { bind() }

        val now = System.currentTimeMillis()
        val txToday = DisplayTransaction(
            stableId = "loc_1",
            amount = 500.0,
            senderName = "Ananya",
            sourceApp = "Paytm",
            upiRefNumber = "412345678901",
            status = TransactionQueueDb.CAPTURE_CAPTURED,
            createdAt = now,
            deviceName = "Counter 1",
            deviceId = "DEV-1",
            isLocal = true,
            amountMinor = 500_00L,
            captureStatus = TransactionQueueDb.CAPTURE_CAPTURED,
            syncStatus = TransactionQueueDb.SYNC_SYNCED,
        )
        controller.render(listOf(txToday))
        assertTrue(txBinding.tvActivitySummarySubtitle.text.toString().contains("Today:"))
        assertEquals(View.GONE, txBinding.chipClearFilters.visibility)

        assertFalse(controller.isSearchOpen())
        txBinding.btnToggleTxSearch.performClick()
        assertTrue(controller.isSearchOpen())
        assertTrue(controller.collapseSearchIfOpen())
        assertFalse(controller.isSearchOpen())
    }

    @Test
    fun `collect tab follows top name, qr, upi id inside box pattern and hides lock cues from team`() {
        val collectBinding = TabCollectBinding.inflate(LayoutInflater.from(activity))
        assertNull(collectBinding.root.findViewById<View>(resourcesId("btnCopyUpiIdPreview")))

        val controller = QrScreenController(
            activity = activity,
            binding = collectBinding,
            onSaveMerchantProfile = { _, _, _, _ -> },
        ).apply { bind() }

        val dummyBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        controller.render(
            QrUiState(
                isProfileLoaded = true,
                upiId = "cafe@okicici",
                payeeName = "Sunrise Cafe",
                upiUri = "upi://pay?pa=cafe@okicici&pn=Sunrise%20Cafe&am=500.00&cu=INR",
                formattedAmount = "500.00",
                qrBitmap = dummyBitmap,
                isOwner = false,
                isPairedDevice = true,
            )
        )

        val previewBinding = IncludeQrPreviewBinding.bind(collectBinding.root.findViewById(R.id.cardQrPreview))
        assertEquals("Sunrise Cafe", previewBinding.tvQrPayeeName.text.toString())
        assertEquals("cafe@okicici", previewBinding.tvQrUpiIdInsideBox.text.toString())
        assertEquals(View.VISIBLE, previewBinding.tvQrUpiIdInsideBox.visibility)
        assertEquals(View.GONE, collectBinding.btnEditMerchantProfile.visibility)
        assertEquals(View.GONE, collectBinding.cardMerchantSetup.visibility)
        assertTrue(previewBinding.btnSetAmount.isEnabled)
        assertEquals("₹500.00", previewBinding.btnSetAmount.text.toString())
        assertEquals("Amount ₹500.00", previewBinding.tvQrModeBadge.text.toString())

        // Team member with no amount and no owner badge should see no badge at all
        controller.render(
            QrUiState(
                isProfileLoaded = true,
                upiId = "cafe@okicici",
                payeeName = "Sunrise Cafe",
                upiUri = "upi://pay?pa=cafe@okicici&pn=Sunrise%20Cafe&cu=INR",
                formattedAmount = null,
                qrBitmap = dummyBitmap,
                isOwner = false,
                isPairedDevice = true,
            )
        )
        assertEquals(View.GONE, previewBinding.tvQrModeBadge.visibility)
        assertEquals(
            activity.getString(R.string.collect_set_amount_btn),
            previewBinding.btnSetAmount.text.toString(),
        )
        dummyBitmap.recycle()
    }

    @Test
    fun `collect set amount dialog validates invalid amounts and applies or clears valid amounts`() {
        val collectBinding = TabCollectBinding.inflate(LayoutInflater.from(activity))
        val previewBinding = IncludeQrPreviewBinding.bind(collectBinding.root.findViewById(R.id.cardQrPreview))
        var appliedAmount: String? = null
        var resetCalled = false

        val controller = QrScreenController(
            activity = activity,
            binding = collectBinding,
            onAmountChanged = { appliedAmount = it },
            onResetAmount = { resetCalled = true },
            onSaveMerchantProfile = { _, _, _, _ -> },
        ).apply { bind() }

        val dummyBitmap = Bitmap.createBitmap(64, 64, Bitmap.Config.ARGB_8888)
        controller.render(
            QrUiState(
                isProfileLoaded = true,
                upiId = "cafe@okicici",
                payeeName = "Sunrise Cafe",
                upiUri = "upi://pay?pa=cafe@okicici&pn=Sunrise%20Cafe&cu=INR",
                formattedAmount = null,
                qrBitmap = dummyBitmap,
                isOwner = false,
                isPairedDevice = true,
            )
        )

        previewBinding.btnSetAmount.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val dialog = ShadowDialog.getLatestDialog() as AlertDialog
        val til = dialog.findViewById<TextInputLayout>(R.id.tilSetAmount)!!
        val et = dialog.findViewById<EditText>(R.id.etSetAmount)!!

        et.setText("0")
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(dialog.isShowing)
        assertFalse(til.error.isNullOrBlank())
        assertNull(appliedAmount)

        dialog.findViewById<Chip>(R.id.chipAmt500)!!.performClick()
        assertEquals("500", et.text.toString())
        assertNull(til.error)
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertFalse(dialog.isShowing)
        assertEquals("500", appliedAmount)

        // With an active amount, Clear button resets the amount
        controller.render(
            QrUiState(
                isProfileLoaded = true,
                upiId = "cafe@okicici",
                payeeName = "Sunrise Cafe",
                upiUri = "upi://pay?pa=cafe@okicici&pn=Sunrise%20Cafe&am=500.00&cu=INR",
                formattedAmount = "500.00",
                qrBitmap = dummyBitmap,
                isOwner = false,
                isPairedDevice = true,
            )
        )
        previewBinding.btnSetAmount.performClick()
        shadowOf(Looper.getMainLooper()).idle()
        val editDialog = ShadowDialog.getLatestDialog() as AlertDialog
        editDialog.getButton(AlertDialog.BUTTON_NEUTRAL).performClick()
        shadowOf(Looper.getMainLooper()).idle()
        assertTrue(resetCalled)
        dummyBitmap.recycle()
    }

    @Test
    fun `settings segmented appearance updates selection and hides capture items silently for viewer`() {
        val systemBinding = TabSystemBinding.inflate(LayoutInflater.from(activity))
        val alertsBinding = IncludeSettingsAlertsBinding.bind(systemBinding.root.findViewById(R.id.cardSettingsAlerts))
        var selectedTheme: String? = null
        val controller = SettingsTabController(
            activity = activity,
            binding = systemBinding,
            canDeviceAuthenticate = { true },
            onToggleListener = {},
            onToggleBankSms = {},
            onToggleSmsAntiSpoof = {},
            onTogglePaymentAlerts = {},
            onToggleSoundbox = {},
            onBiometricLockToggled = {},
            onThemeModeSelected = { selectedTheme = it },
            onOpenConnectedDevices = {},
            onOpenSetupWizard = {},
            onExportLogs = {},
            onClearLogs = {},
        ).apply { bind() }

        assertTrue(systemBinding.segThemeSystem.isSelected)
        systemBinding.segThemeDark.performClick()
        assertEquals(ThemeHelper.MODE_DARK, selectedTheme)
        assertTrue(systemBinding.segThemeDark.isSelected)
        assertFalse(systemBinding.segThemeSystem.isSelected)

        controller.updateRoleUi(canListen = false)
        assertEquals(View.GONE, systemBinding.rowCapturePermissions.visibility)
        assertEquals(View.GONE, alertsBinding.rowSettingsUpiAlerts.visibility)
    }

    @Test
    fun `devices screen hides join button when already paired and shows readable device model`() {
        val devicesBinding = ScreenConnectedDevicesBinding.inflate(LayoutInflater.from(activity))
        val ownerCardBinding = IncludeConnectedOwnerCardBinding.bind(devicesBinding.root.findViewById(R.id.cardOwnerAccount))
        val controller = ConnectedDevicesController(
            activity = activity,
            binding = devicesBinding,
            onBack = {},
            onCreatePairingToken = { _, _, _ -> },
            onClaimPairingToken = { _, _, _ -> },
            onSignInOwner = { _, _, _, _ -> },
            onSignOutOwner = {},
            onDisconnectStore = {},
            onRenameDevice = { _, _, _ -> },
            onUpdateDeviceRole = { _, _, _ -> },
            onRevokeDevice = { _, _ -> },
            onSetPublishEnabled = {},
            onClearSharedFeed = {},
            onScanPairingQr = {},
        ).apply { bind() }

        controller.render(
            DevicesUiState(
                isLoading = false,
                myDeviceId = "DEV-8F3A2C",
                myDeviceName = "Counter 1",
                myDeviceModel = "Pixel 8",
                isOwner = false,
                isPairedUser = true,
                capabilities = SharedTransactionsSync.resolveCapabilities(isOwnerSignedIn = false, "VIEWER", "owner-1"),
            )
        )

        assertFalse(devicesBinding.btnPairDevice.isVisible)
        assertEquals("Phone · Pixel 8", devicesBinding.tvThisDeviceModel.text.toString())
        assertEquals(View.VISIBLE, ownerCardBinding.btnDisconnectStore.visibility)
        assertEquals(View.GONE, ownerCardBinding.btnOwnerAccountAction.visibility)
    }

    @Suppress("DiscouragedApi")
    private fun resourcesId(name: String): Int {
        return activity.resources.getIdentifier(name, "id", activity.packageName)
    }
}
