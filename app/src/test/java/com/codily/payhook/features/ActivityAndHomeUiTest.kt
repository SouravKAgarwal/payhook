package com.codily.payhook.features

import android.app.Application
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.R
import com.codily.payhook.core.common.Formatters
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.core.designsystem.theme.PayHookSduiTheme
import com.codily.payhook.data.sdui.BundledSduiLoader
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.sdui.SduiBindingContext
import com.codily.payhook.domain.sdui.SduiNode
import com.codily.payhook.domain.sdui.SduiThemeConfig
import kotlinx.serialization.json.Json
import com.codily.payhook.features.activity.ActivityUiState
import com.codily.payhook.features.activity.DateRangeFilter
import com.codily.payhook.features.activity.DeviceFilterOption
import com.codily.payhook.features.activity.TransactionListGrouper
import com.codily.payhook.features.activity.UnifiedListItem
import com.codily.payhook.features.home.HomeUiState
import com.codily.payhook.features.qr.QrUiState
import com.codily.payhook.features.sdui.SduiRenderEnvironment
import com.codily.payhook.features.sdui.widgets.RenderDomainCompositeNode
import com.codily.payhook.features.sdui.widgets.SduiDomainBindings
import com.codily.payhook.features.shell.ActivityFilterBottomSheet
import com.codily.payhook.features.shell.SetAmountDialog
import com.codily.payhook.features.shell.TransactionDetailBottomSheet
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class ActivityAndHomeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    private fun loadBundled(): com.codily.payhook.domain.sdui.SduiBundle {
        val ctx = ApplicationProvider.getApplicationContext<Application>()
        return BundledSduiLoader(ctx, Json { ignoreUnknownKeys = true }).loadOrFallback()
    }

    @Test
    fun `recent payments composite formats relative dates without leaking hidden device names`() {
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
        var clicked: DisplayTransaction? = null
        val node = SduiNode.RecentPaymentsCompositeNode(
            id = "recent_list",
            showDeviceBadge = false,
        )
        val env = SduiRenderEnvironment(
            bundle = loadBundled(),
            bindingContext = SduiBindingContext(),
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = env.bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        homeState = HomeUiState(
                            isLoading = false,
                            mergedTransactions = listOf(txToday, txYesterday),
                            myDeviceName = "Front Desk",
                        ),
                        onTransactionClick = { clicked = it },
                    ),
                )
            }
        }

        val todayLabel = "Today · ${Formatters.formatTime(txToday.createdAt)}"
        val yesterdayLabel = "Yesterday · ${Formatters.formatTime(txYesterday.createdAt)}"

        composeRule.onNodeWithText("Aarav").assertIsDisplayed()
        composeRule.onNodeWithText(todayLabel).assertIsDisplayed()
        composeRule.onNodeWithText(yesterdayLabel).assertIsDisplayed()
        composeRule.onNodeWithText("Hidden Counter", substring = true).assertDoesNotExist()

        composeRule.onNodeWithText("Aarav").performClick()
        assertEquals("tx_1", clicked?.stableId)
    }

    @Test
    fun `transaction list grouper formats today yesterday and older dates consistently`() {
        val todayStart = Formatters.startOfTodayMillis()
        val todayTs = todayStart + 60_000L
        val yesterdayTs = todayStart - 3_600_000L
        val olderTs = todayStart - (10L * 86_400_000L)

        val rows = TransactionListGrouper.groupByDate(
            listOf(
                DisplayTransaction("t1", 100.0, "Buyer 1", "Paytm", "111", TransactionStatus.CAPTURE_CAPTURED, todayTs, "Secret", "d1", true),
                DisplayTransaction("t2", 200.0, "Buyer 2", "Paytm", "222", TransactionStatus.CAPTURE_CAPTURED, yesterdayTs, "Secret", "d1", true),
                DisplayTransaction("t3", 300.0, "Buyer 3", "Paytm", "333", TransactionStatus.CAPTURE_CAPTURED, olderTs, "Secret", "d1", true),
            ),
        )

        val headers = rows.filterIsInstance<UnifiedListItem.Header>()
        assertEquals(3, headers.size)
        assertTrue(headers[0].isToday)
        assertEquals("Today", headers[0].title)
        assertEquals("Yesterday", headers[1].title)
        assertFalse(headers[2].isToday)
    }

    @Test
    fun `transaction feed composite triggers search toggle and filter sheet callbacks`() {
        var searchOpened = false
        var filterOpened = false
        val node = SduiNode.TransactionFeedCompositeNode(id = "feed")
        val env = SduiRenderEnvironment(
            bundle = loadBundled(),
            bindingContext = SduiBindingContext(),
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = env.bundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        activityState = ActivityUiState(isLoading = false),
                        onActivitySearchOpenChange = { searchOpened = it },
                        onOpenFilterSheet = { filterOpened = true },
                    ),
                )
            }
        }

        val context = ApplicationProvider.getApplicationContext<Application>()
        composeRule.onNodeWithContentDescription(context.getString(R.string.hint_search_transactions)).performClick()
        assertTrue(searchOpened)

        composeRule.onNodeWithContentDescription(context.getString(R.string.cd_filter_transactions)).performClick()
        assertTrue(filterOpened)
    }

    @Test
    fun `activity filter bottom sheet displays date and device chips and applies selection`() {
        var appliedDate: DateRangeFilter? = null
        var appliedDevice: DeviceFilterOption? = null
        val counter2 = DeviceFilterOption(deviceId = "dev-2", deviceName = "Counter 2")
        val frontDesk = DeviceFilterOption(deviceId = "dev-1", deviceName = "Front Desk")

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = SduiThemeConfig(), themeMode = ThemeHelper.MODE_LIGHT) {
                ActivityFilterBottomSheet(
                    initialDateRange = DateRangeFilter.ALL,
                    initialDevice = null,
                    availableDevices = listOf(counter2, frontDesk),
                    onDismiss = {},
                    onApply = { date, dev ->
                        appliedDate = date
                        appliedDevice = dev
                    },
                )
            }
        }

        composeRule.onNodeWithText("Counter 2").performClick()
        composeRule.onNodeWithText("Today").performClick()
        composeRule.onNodeWithText("Apply filters").performClick()

        assertEquals(DateRangeFilter.TODAY, appliedDate)
        assertEquals(counter2, appliedDevice)
    }

    @Test
    fun `transaction detail bottom sheet omits detected via cloud backup and captured synced pills`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bundle = BundledSduiLoader(context, Json { ignoreUnknownKeys = true }).loadOrFallback()
        val tx = DisplayTransaction(
            stableId = "local_t1",
            amount = 750.0,
            senderName = "Ananya Verma",
            sourceApp = "Paytm",
            upiRefNumber = "535719002418",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 1_765_000_000_000L,
            deviceName = "Main Counter",
            deviceId = "dev-1",
            isLocal = true,
            syncStatus = TransactionStatus.SYNC_SYNCED,
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = bundle.theme, themeMode = ThemeHelper.MODE_DARK) {
                TransactionDetailBottomSheet(
                    tx = tx,
                    canDelete = true,
                    bundle = bundle,
                    onDismiss = {},
                    onCopyUtr = {},
                    onRequestDelete = {},
                )
            }
        }

        composeRule.onNodeWithText("Ananya Verma").assertIsDisplayed()
        composeRule.onNodeWithText("535719002418").assertIsDisplayed()
        composeRule.onNodeWithText("Detected via").assertDoesNotExist()
        composeRule.onNodeWithText("Cloud backup").assertDoesNotExist()
        composeRule.onNodeWithText("Captured").assertDoesNotExist()
        composeRule.onNodeWithText("Synced").assertDoesNotExist()
    }

    @Test
    fun `set amount bottom sheet selects preset and applies amount`() {
        var appliedAmount: String? = null
        val state = QrUiState(
            upiId = "store@paytm",
            payeeName = "Sharma Stores",
            amountInput = "",
            noteInput = "",
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = SduiThemeConfig(), themeMode = ThemeHelper.MODE_DARK) {
                SetAmountDialog(
                    state = state,
                    onDismiss = {},
                    onApply = { appliedAmount = it },
                    onReset = {},
                )
            }
        }

        composeRule.onNodeWithText("₹500").performClick()
        composeRule.onNodeWithText("Apply").performClick()

        assertEquals("500", appliedAmount)
    }
}
