package com.codily.payhook.features.sdui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.core.designsystem.theme.PayHookResolvedColors
import com.codily.payhook.core.designsystem.theme.PayHookSduiTheme
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.core.designsystem.theme.SduiIcon
import com.codily.payhook.core.designsystem.theme.SduiVectorIconCache
import com.codily.payhook.domain.model.DisplayTransaction
import com.codily.payhook.domain.model.TransactionStatus
import com.codily.payhook.domain.sdui.SduiAction
import com.codily.payhook.domain.sdui.SduiBindingContext
import com.codily.payhook.domain.sdui.SduiBundle
import com.codily.payhook.domain.sdui.SduiColorPalette
import com.codily.payhook.domain.sdui.SduiColorRef
import com.codily.payhook.domain.sdui.SduiCondition
import com.codily.payhook.domain.sdui.SduiIconBadgeStyle
import com.codily.payhook.domain.sdui.SduiIconRef
import com.codily.payhook.domain.sdui.SduiIconTintMode
import com.codily.payhook.domain.sdui.SduiNode
import com.codily.payhook.domain.sdui.SduiScreenSchema
import com.codily.payhook.domain.sdui.SduiThemeConfig
import com.codily.payhook.domain.sdui.SduiVectorGroup
import com.codily.payhook.domain.sdui.SduiVectorIcon
import com.codily.payhook.domain.sdui.SduiVectorPath
import com.codily.payhook.features.home.HomeUiState
import com.codily.payhook.features.sdui.widgets.RenderDomainCompositeNode
import com.codily.payhook.features.sdui.widgets.SduiDomainBindings
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SduiComposeUiTest {

    @get:Rule
    val composeRule = createComposeRule()

    @Test
    fun `custom server vector icon parses pathData groups and badge cleanly`() {
        val customIcon = SduiVectorIcon(
            id = "ic_custom_badge",
            label = "Custom Star",
            viewportWidth = 24f,
            viewportHeight = 24f,
            defaultWidthDp = 24f,
            defaultHeightDp = 24f,
            tintMode = SduiIconTintMode.MULTICOLOR,
            paths = listOf(
                SduiVectorPath(
                    pathData = "M12 2L15 8L22 9L17 14L18 21L12 18L6 21L7 14L2 9L9 8Z",
                    fillColor = SduiColorRef(lightHex = "#047857", darkHex = "#34D399"),
                ),
            ),
            groups = listOf(
                SduiVectorGroup(
                    name = "inner_ring",
                    translateX = 2f,
                    rotation = 10f,
                    paths = listOf(
                        SduiVectorPath(
                            pathData = "M10 10 L14 14",
                            strokeColor = SduiColorRef(token = "onPrimary"),
                            strokeWidth = 2f,
                        ),
                    ),
                ),
            ),
        )

        var resolvedVectorName: String? = null
        composeRule.setContent {
            PayHookSduiTheme(themeConfig = SduiThemeConfig(), themeMode = ThemeHelper.MODE_LIGHT) {
                val resolvedColors: PayHookResolvedColors = PayHookTheme.colors
                resolvedVectorName = SduiVectorIconCache.getOrBuild(customIcon, resolvedColors).name
                SduiIcon(
                    iconRef = SduiIconRef(
                        customVector = customIcon,
                        sizeDp = 28f,
                        badge = SduiIconBadgeStyle(
                            shape = "squircle",
                            containerSizeDp = 44f,
                            backgroundColor = SduiColorRef(token = "primaryContainer"),
                        ),
                    ),
                    bundleIcons = emptyMap(),
                    contentDescription = "Custom Server Badge",
                )
            }
        }

        assertEquals("ic_custom_badge", resolvedVectorName)
        composeRule.onNodeWithContentDescription("Custom Server Badge").assertIsDisplayed()
    }

    @Test
    fun `sdui screen view applies dynamic theme visibility rules templates and actions`() {
        var triggeredAction: SduiAction? = null
        val customBundle = SduiBundle(
            theme = SduiThemeConfig(
                lightColors = SduiColorPalette(primary = "#7C3AED"),
            ),
            strings = mapOf("promo_title" to "Festival Boost"),
            screens = mapOf(
                "tab_home" to SduiScreenSchema(
                    screenId = "tab_home",
                    root = SduiNode.ColumnNode(
                        id = "root_col",
                        children = listOf(
                            SduiNode.TextNode(id = "txt_promo", text = "@str:promo_title"),
                            SduiNode.TextNode(id = "txt_kpi", text = "Today {{home.todayTotalFormatted}}"),
                            SduiNode.TextNode(
                                id = "txt_hidden",
                                text = "Hidden Section",
                                visibleIf = SduiCondition.Eq("showHidden", "true"),
                            ),
                            SduiNode.ButtonNode(
                                id = "btn_go",
                                text = "Open Collect QR",
                                onClick = SduiAction.NavigateTab("nav_collect"),
                            ),
                        ),
                    ),
                ),
            ),
        )

        val env = SduiRenderEnvironment(
            bundle = customBundle,
            bindingContext = SduiBindingContext(
                flags = mapOf("showHidden" to false),
                strings = mapOf("home.todayTotalFormatted" to "₹2,400.00"),
            ),
            onAction = { triggeredAction = it },
        )

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = customBundle.theme, themeMode = ThemeHelper.MODE_LIGHT) {
                SduiScreenView(screen = customBundle.screens.getValue("tab_home"), env = env)
            }
        }

        composeRule.onNodeWithText("Festival Boost").assertIsDisplayed()
        composeRule.onNodeWithText("Today ₹2,400.00").assertIsDisplayed()
        composeRule.onNodeWithText("Hidden Section").assertDoesNotExist()
        composeRule.onNodeWithText("Open Collect QR").performClick()

        assertEquals(SduiAction.NavigateTab("nav_collect"), triggeredAction)
    }

    @Test
    fun `monogram avatar handles Int MIN_VALUE hashCode and updates accent color across theme changes`() {
        val minHashSender = "polygenelubricants"
        assertEquals(Int.MIN_VALUE, minHashSender.hashCode())

        val tx = DisplayTransaction(
            stableId = "tx_min_hash",
            amount = 150.0,
            senderName = minHashSender,
            sourceApp = "Paytm",
            upiRefNumber = "111222333444",
            status = TransactionStatus.CAPTURE_CAPTURED,
            createdAt = 1_765_000_000_000L,
            deviceName = "Main Counter",
            deviceId = "dev-1",
            isLocal = true,
            amountMinor = 15_000L,
        )
        val bundle = SduiBundle()
        val env = SduiRenderEnvironment(
            bundle = bundle,
            bindingContext = SduiBindingContext(),
        )
        val node = SduiNode.RecentPaymentsCompositeNode(id = "recent")
        var themeMode by mutableStateOf(ThemeHelper.MODE_LIGHT)

        composeRule.setContent {
            PayHookSduiTheme(themeConfig = bundle.theme, themeMode = themeMode) {
                RenderDomainCompositeNode(
                    node = node,
                    env = env,
                    bindings = SduiDomainBindings(
                        homeState = HomeUiState(isLoading = false, mergedTransactions = listOf(tx)),
                    ),
                )
            }
        }

        fun readInitialColor(): Color {
            val results = mutableListOf<TextLayoutResult>()
            val action = composeRule.onNodeWithText("P").fetchSemanticsNode().config[SemanticsActions.GetTextLayoutResult]
            action.action?.invoke(results)
            return results.first().layoutInput.style.color
        }

        composeRule.onNodeWithText(minHashSender).assertIsDisplayed()
        val lightAccent = readInitialColor()

        themeMode = ThemeHelper.MODE_DARK
        composeRule.waitForIdle()
        val darkAccent = readInitialColor()

        assertNotEquals(lightAccent, darkAccent)
    }
}
