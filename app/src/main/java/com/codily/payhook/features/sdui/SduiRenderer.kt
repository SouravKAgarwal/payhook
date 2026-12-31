package com.codily.payhook.features.sdui

import android.graphics.Bitmap
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.unit.dp
import com.codily.payhook.core.designsystem.theme.PayHookResolvedColors
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.domain.sdui.SduiAction
import com.codily.payhook.domain.sdui.SduiBindingContext
import com.codily.payhook.domain.sdui.SduiBundle
import com.codily.payhook.domain.sdui.SduiConditionEvaluator
import com.codily.payhook.domain.sdui.SduiGradient
import com.codily.payhook.domain.sdui.SduiModifierStyle
import com.codily.payhook.domain.sdui.SduiNode
import com.codily.payhook.domain.sdui.SduiScreenSchema
import com.codily.payhook.domain.sdui.SduiTemplateResolver
import com.codily.payhook.features.sdui.widgets.RenderInteractiveSduiNode
import com.codily.payhook.features.sdui.widgets.RenderPrimitiveSduiNode
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

@Immutable
data class SduiOptionListItem(
    val value: String,
    val label: String,
)

@Immutable
data class SduiRenderEnvironment(
    val bundle: SduiBundle,
    val bindingContext: SduiBindingContext,
    val dismissedBanners: Set<String> = emptySet(),
    val formValues: Map<String, String> = emptyMap(),
    val formErrors: Map<String, String> = emptyMap(),
    val optionLists: Map<String, List<SduiOptionListItem>> = emptyMap(),
    val qrBitmaps: Map<String, Bitmap?> = emptyMap(),
    val onFormValueChange: (String, String) -> Unit = { _, _ -> },
    val onAction: (SduiAction) -> Unit = {},
    val onCompositeRender: @Composable (SduiNode, SduiRenderEnvironment, Modifier) -> Unit = { _, _, _ -> },
) {
    fun resolveText(raw: String): String =
        SduiTemplateResolver.resolve(raw, bundle.strings, bindingContext)

    fun isNodeVisible(node: SduiNode): Boolean {
        if (node is SduiNode.BannerNode && node.dismissKey != null && node.dismissKey in dismissedBanners) {
            return false
        }
        return SduiConditionEvaluator.isVisible(node.roleVisibility, node.visibleIf, bindingContext)
    }

    fun isNodeEnabled(node: SduiNode): Boolean =
        SduiConditionEvaluator.evaluate(node.enabledIf, bindingContext)
}

@Composable
fun SduiScreenView(
    screen: SduiScreenSchema,
    env: SduiRenderEnvironment,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val bgColor = colors.resolve(screen.backgroundColor, colors.surface)
    val fillViewport = screen.root.style.heightMode.equals("fill", ignoreCase = true)

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(bgColor),
    ) {
        val scrollModifier = if (screen.scrollable) {
            Modifier.verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxHeight()
        }
        val contentModifier = Modifier
            .fillMaxWidth()
            .widthIn(max = dims.contentMaxWidthDp.dp)
            .let { mod ->
                when {
                    !screen.scrollable && fillViewport -> mod.fillMaxHeight()
                    screen.scrollable && fillViewport -> mod.heightIn(min = maxHeight)
                    else -> mod
                }
            }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(scrollModifier),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(modifier = contentModifier) {
                RenderSduiNode(node = screen.root, env = env)
            }
        }
    }
}

@Composable
fun RenderSduiNode(
    node: SduiNode,
    env: SduiRenderEnvironment,
    modifier: Modifier = Modifier,
) {
    if (!env.isNodeVisible(node)) return
    val colors = PayHookTheme.colors
    val enabled = env.isNodeEnabled(node)
    val contentColor = colors.resolve(node.style.contentColor, LocalContentColor.current)

    CompositionLocalProvider(LocalContentColor provides contentColor) {
        when (node) {
            is SduiNode.RecentPaymentsCompositeNode,
            is SduiNode.TransactionFeedCompositeNode,
            is SduiNode.QrCollectorCompositeNode,
            is SduiNode.DevicesCompositeNode,
            is SduiNode.PermissionsChecklistCompositeNode,
            is SduiNode.BiometricLockCompositeNode,
            is SduiNode.OnboardingStepCompositeNode -> {
                val baseModifier = Modifier.applySduiStyle(
                    style = node.style,
                    colors = colors,
                    enabled = enabled,
                    extraModifier = modifier,
                )
                env.onCompositeRender(node, env, baseModifier)
            }
            is SduiNode.ButtonNode,
            is SduiNode.IconButtonNode,
            is SduiNode.QuickActionGridNode,
            is SduiNode.ActionTileNode,
            is SduiNode.ClickableRowNode,
            is SduiNode.TextFieldNode,
            is SduiNode.SwitchRowNode,
            is SduiNode.SegmentedControlNode,
            is SduiNode.ChipGroupNode,
            is SduiNode.PresetChipsNode -> {
                RenderInteractiveSduiNode(
                    node = node,
                    env = env,
                    enabled = enabled,
                    modifier = modifier,
                )
            }
            else -> {
                RenderPrimitiveSduiNode(
                    node = node,
                    env = env,
                    enabled = enabled,
                    modifier = modifier,
                )
            }
        }
    }
}

fun Modifier.applySduiStyle(
    style: SduiModifierStyle,
    colors: PayHookResolvedColors,
    enabled: Boolean = true,
    onClick: (() -> Unit)? = null,
    extraModifier: Modifier = Modifier,
    defaultCornerRadiusDp: Float? = null,
): Modifier {
    var mod = this.then(extraModifier)

    // Outer margins
    val ms = style.marginStartDp?.dp ?: 0.dp
    val mt = style.marginTopDp?.dp ?: 0.dp
    val me = style.marginEndDp?.dp ?: 0.dp
    val mb = style.marginBottomDp?.dp ?: 0.dp
    if (ms > 0.dp || mt > 0.dp || me > 0.dp || mb > 0.dp) {
        mod = mod.padding(start = ms, top = mt, end = me, bottom = mb)
    }

    // Sizing
    mod = when (style.widthMode.lowercase()) {
        "fill" -> mod.fillMaxWidth()
        "fixed" -> style.widthDp?.let { mod.width(it.dp) } ?: mod
        else -> mod
    }
    mod = when (style.heightMode.lowercase()) {
        "fill" -> mod.fillMaxHeight()
        "fixed" -> style.heightDp?.let { mod.height(it.dp) } ?: mod
        else -> mod
    }
    style.minHeightDp?.let { mod = mod.heightIn(min = it.dp) }
    style.maxWidthDp?.let { mod = mod.widthIn(max = it.dp) }

    if (style.alpha < 1f) {
        mod = mod.alpha(style.alpha.coerceIn(0f, 1f))
    }

    val radius = style.cornerRadiusDp ?: defaultCornerRadiusDp
    val shape = if (radius != null && radius > 0f) RoundedCornerShape(radius.dp) else RectangleShape

    val elevation = style.elevationDp ?: 0f
    if (elevation > 0f) {
        mod = mod.shadow(elevation = elevation.dp, shape = shape)
    }

    val gradient = style.gradient
    val bg = colors.resolve(style.backgroundColor, Color.Unspecified)
    if (gradient != null && gradient.colors.size >= 2) {
        val resolvedGradientColors = gradient.colors.map { colors.resolve(it, colors.primary) }
        mod = mod
            .clip(shape)
            .background(brush = createAngleGradientBrush(gradient, resolvedGradientColors), shape = shape)
    } else if (bg != Color.Unspecified) {
        mod = mod
            .clip(shape)
            .background(color = bg, shape = shape)
    } else if (shape != RectangleShape) {
        mod = mod.clip(shape)
    }

    val borderWidth = style.borderWidthDp ?: 0f
    val borderColor = colors.resolve(style.borderColor, Color.Transparent)
    if (borderWidth > 0f && borderColor != Color.Transparent) {
        mod = mod.border(borderWidth.dp, borderColor, shape)
    }

    if (onClick != null) {
        mod = mod.clickable(enabled = enabled, onClick = onClick)
    }

    val ps = style.paddingStartDp?.dp ?: 0.dp
    val pt = style.paddingTopDp?.dp ?: 0.dp
    val pe = style.paddingEndDp?.dp ?: 0.dp
    val pb = style.paddingBottomDp?.dp ?: 0.dp
    if (ps > 0.dp || pt > 0.dp || pe > 0.dp || pb > 0.dp) {
        mod = mod.padding(start = ps, top = pt, end = pe, bottom = pb)
    }

    return mod
}

internal fun createAngleGradientBrush(gradient: SduiGradient, colors: List<Color>): Brush {
    val rad = (gradient.angleDeg * PI / 180.0).toFloat()
    val dx = cos(rad)
    val dy = sin(rad)
    return Brush.linearGradient(
        colors = colors,
        start = Offset.Zero,
        end = Offset(dx * 600f, dy * 600f),
    )
}
