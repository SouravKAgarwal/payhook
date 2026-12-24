package com.codily.payhook.domain.sdui

import android.app.Application
import androidx.test.core.app.ApplicationProvider
import com.codily.payhook.data.sdui.BundledSduiLoader
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class SduiSchemaAndEvaluatorTest {

    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
    }

    @Test
    fun `bundled default_bundle asset decodes and passes SduiValidator with all 19 screens`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val bundle = BundledSduiLoader(context, json).loadOrFallback()

        assertEquals(SduiValidationResult.Valid, SduiValidator.validate(bundle, installedVersionCode = 1L))
        assertTrue(bundle.icons.size >= 40)
        assertTrue(bundle.screens.containsKey(SduiScreenId.TAB_HOME))
        assertTrue(bundle.screens.containsKey(SduiScreenId.TAB_ACTIVITY))
        assertTrue(bundle.screens.containsKey(SduiScreenId.TAB_COLLECT))
        assertTrue(bundle.screens.containsKey(SduiScreenId.TAB_DEVICES))
        assertTrue(bundle.screens.containsKey(SduiScreenId.TAB_SETTINGS))
        assertTrue(bundle.screens.containsKey(SduiScreenId.SHEET_TRANSACTION_DETAIL))
        assertTrue(bundle.screens.containsKey(SduiScreenId.DIALOG_SET_AMOUNT))
    }

    @Test
    fun `validator rejects future minAppVersionCode empty icon paths and unsafe URLs`() {
        val context = ApplicationProvider.getApplicationContext<Application>()
        val valid = BundledSduiLoader(context, json).loadOrFallback()

        val futureBundle = valid.copy(minAppVersionCode = 999L)
        assertTrue(SduiValidator.validate(futureBundle, installedVersionCode = 10L) is SduiValidationResult.Invalid)

        val brokenIconBundle = valid.copy(
            icons = valid.icons + ("empty_icon" to SduiVectorIcon(id = "empty_icon")),
        )
        assertTrue(SduiValidator.validate(brokenIconBundle, installedVersionCode = 10L) is SduiValidationResult.Invalid)

        val unsafeScreen = SduiScreenSchema(
            screenId = SduiScreenId.TAB_HOME,
            root = SduiNode.ButtonNode(
                id = "bad_btn",
                text = "Tap",
                onClick = SduiAction.OpenUrl("http://insecure.example.com"),
            ),
        )
        val unsafeBundle = valid.copy(screens = valid.screens + (SduiScreenId.TAB_HOME to unsafeScreen))
        assertTrue(SduiValidator.validate(unsafeBundle, installedVersionCode = 10L) is SduiValidationResult.Invalid)
        assertTrue(SduiValidator.isSafeExternalUrl("https://codily.in/payhook"))
        assertFalse(SduiValidator.isSafeExternalUrl("https://user:pass@codily.in"))
    }

    @Test
    fun `condition evaluator and template resolver handle compound rules and string overrides`() {
        val ctx = SduiBindingContext(
            role = "ADMIN",
            flags = mapOf("home.showSetupBanner" to true, "capabilities.canListen" to true),
            strings = mapOf("home.todayTotalFormatted" to "₹1,500.00"),
            numbers = mapOf("update.progress" to 0.75),
        )

        val cond = SduiCondition.And(
            listOf(
                SduiCondition.Eq("home.showSetupBanner", "true"),
                SduiCondition.Gt("update.progress", 0.5),
                SduiCondition.Not(SduiCondition.IsBlank("home.todayTotalFormatted")),
            ),
        )

        assertTrue(SduiConditionEvaluator.isVisible(listOf("ADMIN", "STANDALONE"), cond, ctx))
        assertFalse(SduiConditionEvaluator.isVisible(listOf("VIEWER"), cond, ctx))

        val rendered = SduiTemplateResolver.resolve(
            rawTemplate = "@str:hero_label",
            bundleStrings = mapOf("hero_label" to "Total: {{home.todayTotalFormatted}}"),
            context = ctx,
        )
        assertEquals("Total: ₹1,500.00", rendered)

        val multiRendered = SduiTemplateResolver.resolve(
            rawTemplate = "v{{ app.versionName }} · {{home.todayCountLabel}}",
            bundleStrings = mapOf(
                "app.versionName" to "2.3.004",
                "home.todayCountLabel" to "3 payments",
            ),
            context = ctx,
        )
        assertEquals("v2.3.004 · 3 payments", multiRendered)
    }

    @Test
    fun `template placeholder regex escapes both opening and closing braces for Android ICU`() {
        val field = SduiTemplateResolver::class.java.getDeclaredField("PLACEHOLDER_REGEX")
        field.isAccessible = true
        val regex = field.get(null) as Regex
        assertEquals("""\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}""", regex.pattern)
    }
}
