package com.codily.payhook.features

import android.app.Application
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.appcompat.app.AppCompatActivity
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.databinding.ItemTransactionBinding
import com.codily.payhook.databinding.TabHomeBinding
import com.codily.payhook.databinding.TabTransactionsBinding
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.features.activity.ActivityUiState
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.activity.DeviceFilterOption
import com.codily.payhook.features.activity.TransactionsTabController
import com.codily.payhook.features.activity.UnifiedTransactionAdapter
import com.codily.payhook.features.home.HomeTabController
import com.codily.payhook.features.home.HomeUiState
import com.google.android.material.chip.Chip
import com.google.android.material.chip.ChipGroup
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ActivityAndHomeUiTest {

    @Test
    fun `home greeting is plain non clickable text and recent payments show relative date and time without device`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_PaytmWebhookBridge)

        val homeBinding = TabHomeBinding.inflate(LayoutInflater.from(activity))
        var openedCollectCount = 0
        val controller = HomeTabController(
            context = activity,
            binding = homeBinding,
            onJumpToMissingSetup = {},
            onNavigateTab = {},
            onOpenConnectedDevices = {},
            onOpenCollect = { openedCollectCount++ },
            onExportLogs = {},
            onTransactionClick = {},
            onUpdateActionClick = {},
        ).apply { bind() }

        val todayStart = Formatters.startOfTodayMillis()
        val txToday = DisplayTransaction(
            stableId = "tx_1",
            amount = 250.0,
            senderName = "Aarav",
            sourceApp = "Paytm",
            upiRefNumber = "123456789012",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = todayStart + 60_000L,
            deviceName = "Hidden Counter",
            deviceId = "dev-1",
            isLocal = true,
            amountMinor = 25_000L,
        )
        val txYesterday = DisplayTransaction(
            stableId = "tx_2",
            amount = 100.0,
            senderName = "Neha",
            sourceApp = "GPay",
            upiRefNumber = "223456789012",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = todayStart - 3_600_000L,
            deviceName = "Owner Pixel",
            deviceId = "dev-2",
            isLocal = false,
            amountMinor = 10_000L,
        )

        controller.render(
            HomeUiState(
                isLoading = false,
                mergedTransactions = listOf(txToday, txYesterday),
                myDeviceName = "Front Desk",
            ),
        )

        assertFalse(homeBinding.tvHomeGreeting.isClickable)
        assertFalse(homeBinding.tvHomeGreeting.hasOnClickListeners())
        homeBinding.tvHomeGreeting.performClick()
        assertEquals(0, openedCollectCount)

        val firstMeta = homeBinding.llHomeRecentList.getChildAt(0)
            .findViewById<TextView>(R.id.tvRecentMeta)
            .text
            .toString()
        val secondMeta = homeBinding.llHomeRecentList.getChildAt(2)
            .findViewById<TextView>(R.id.tvRecentMeta)
            .text
            .toString()

        assertTrue(firstMeta.startsWith("Today · "))
        assertFalse(firstMeta.contains("Hidden Counter"))
        assertTrue(secondMeta.startsWith("Yesterday · "))
        assertFalse(secondMeta.contains("Owner Pixel"))
    }

    @Test
    fun `transaction record viewholder formats today yesterday and older dates without device name`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_PaytmWebhookBridge)

        val parent = FrameLayout(activity)
        val itemBinding = ItemTransactionBinding.inflate(LayoutInflater.from(activity), parent, false)
        val holder = UnifiedTransactionAdapter.TransactionViewHolder(itemBinding) {}

        val todayStart = Formatters.startOfTodayMillis()
        val todayTs = todayStart + 60_000L
        val yesterdayTs = todayStart - 3_600_000L
        val olderTs = todayStart - (10L * 86_400_000L)

        holder.bind(
            DisplayTransaction(
                stableId = "t1",
                amount = 100.0,
                senderName = "Buyer 1",
                sourceApp = "Paytm",
                upiRefNumber = "111",
                status = TransactionStatus.CAPTURE_CAPTURED,
                createdAt = todayTs,
                deviceName = "Secret Device Name",
                deviceId = "d1",
                isLocal = true,
            ),
        )
        assertEquals("Today · ${Formatters.formatTime(todayTs)}", itemBinding.tvItemSubtitle.text.toString())

        holder.bind(
            DisplayTransaction(
                stableId = "t2",
                amount = 100.0,
                senderName = "Buyer 2",
                sourceApp = "Paytm",
                upiRefNumber = "222",
                status = TransactionStatus.CAPTURE_CAPTURED,
                createdAt = yesterdayTs,
                deviceName = "Secret Device Name",
                deviceId = "d1",
                isLocal = true,
            ),
        )
        assertEquals("Yesterday · ${Formatters.formatTime(yesterdayTs)}", itemBinding.tvItemSubtitle.text.toString())

        holder.bind(
            DisplayTransaction(
                stableId = "t3",
                amount = 100.0,
                senderName = "Buyer 3",
                sourceApp = "Paytm",
                upiRefNumber = "333",
                status = TransactionStatus.CAPTURE_CAPTURED,
                createdAt = olderTs,
                deviceName = "Secret Device Name",
                deviceId = "d1",
                isLocal = true,
            ),
        )
        val expectedOlderDate = Formatters.formatDateHeader(Formatters.toLocalDate(olderTs))
        assertEquals("$expectedOlderDate · ${Formatters.formatTime(olderTs)}", itemBinding.tvItemSubtitle.text.toString())
        assertFalse(itemBinding.tvItemSubtitle.text.toString().contains("Secret Device Name"))
    }

    @Test
    fun `activity filter button opens bottom sheet with date and device names and applies selection`() {
        val activity = Robolectric.buildActivity(AppCompatActivity::class.java).setup().get()
        activity.setTheme(R.style.Theme_PaytmWebhookBridge)

        val txBinding = TabTransactionsBinding.inflate(LayoutInflater.from(activity))
        var appliedDate: DateRangeFilter? = null
        var appliedDevice: DeviceFilterOption? = null

        val controller = TransactionsTabController(
            context = activity,
            binding = txBinding,
            onJumpToMissingSetup = {},
            onFiltersApplied = { range, device ->
                appliedDate = range
                appliedDevice = device
            },
            onSearchQueryChanged = {},
            onSearchVisibilityChanged = {},
            onTransactionClick = {},
        ).apply { bind() }

        val counter2 = DeviceFilterOption(deviceId = "dev-2", deviceName = "Counter 2")
        val frontDesk = DeviceFilterOption(deviceId = "dev-1", deviceName = "Front Desk")
        controller.render(
            ActivityUiState(
                isLoading = false,
                availableDevices = listOf(counter2, frontDesk),
            ),
        )

        assertEquals(View.VISIBLE, txBinding.btnFilterTransactions.visibility)
        assertEquals(View.VISIBLE, txBinding.btnToggleTxSearch.visibility)

        txBinding.btnFilterTransactions.performClick()

        val dialog = ShadowDialog.getLatestDialog()
        assertNotNull(dialog)
        assertTrue(dialog.isShowing)

        val deviceGroup = dialog.findViewById<ChipGroup>(R.id.chipGroupFilterDevice)
        val chipLabels = (0 until deviceGroup.childCount).map { idx ->
            (deviceGroup.getChildAt(idx) as Chip).text.toString()
        }
        assertEquals(listOf("All devices", "Counter 2", "Front Desk"), chipLabels)

        dialog.findViewById<Chip>(R.id.chipDateToday).isChecked = true
        (deviceGroup.getChildAt(1) as Chip).isChecked = true
        dialog.findViewById<View>(R.id.btnFilterApply).performClick()

        assertEquals(DateRangeFilter.TODAY, appliedDate)
        assertEquals(counter2, appliedDevice)
    }
}
