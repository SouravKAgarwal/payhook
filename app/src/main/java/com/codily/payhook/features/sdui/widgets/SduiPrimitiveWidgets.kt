package com.codily.payhook.features.sdui.widgets

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.semantics.Role
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import com.codily.payhook.R
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codily.payhook.core.designsystem.theme.PayHookTheme
import com.codily.payhook.core.designsystem.theme.SduiIcon
import com.codily.payhook.core.designsystem.theme.tactileClickable
import com.codily.payhook.domain.sdui.SduiAction
import com.codily.payhook.domain.sdui.SduiConditionEvaluator
import com.codily.payhook.domain.sdui.SduiIconRef
import com.codily.payhook.domain.sdui.SduiNode
import com.codily.payhook.features.sdui.RenderSduiNode
import com.codily.payhook.features.sdui.SduiOptionListItem
import com.codily.payhook.features.sdui.SduiRenderEnvironment
import com.codily.payhook.features.sdui.applySduiStyle
import com.codily.payhook.features.sdui.createAngleGradientBrush

@Composable
fun RenderPrimitiveSduiNode(
    node: SduiNode,
    env: SduiRenderEnvironment,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions

    when (node) {
        is SduiNode.ColumnNode -> {
            val hAlign = when (node.style.horizontalAlignment?.lowercase()) {
                "center" -> Alignment.CenterHorizontally
                "end" -> Alignment.End
                else -> Alignment.Start
            }
            val vArrangement = when (node.style.verticalAlignment?.lowercase()) {
                "center" -> Arrangement.Center
                "bottom" -> Arrangement.Bottom
                "space_between" -> Arrangement.SpaceBetween
                else -> Arrangement.spacedBy(node.spacingDp.dp)
            }
            Column(
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
                verticalArrangement = vArrangement,
                horizontalAlignment = hAlign,
            ) {
                for (child in node.children) {
                    val weight = child.style.weight?.takeIf { it > 0f }
                    RenderSduiNode(child, env, modifier = if (weight == null) Modifier else Modifier.weight(weight))
                }
            }
        }

        is SduiNode.RowNode -> {
            val vAlign = when (node.style.verticalAlignment?.lowercase()) {
                "top" -> Alignment.Top
                "bottom" -> Alignment.Bottom
                else -> Alignment.CenterVertically
            }
            Row(
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
                horizontalArrangement = Arrangement.spacedBy(node.spacingDp.dp),
                verticalAlignment = vAlign,
            ) {
                for (child in node.children) {
                    val weightMod = child.style.weight?.takeIf { it > 0f }?.let { Modifier.weight(it) } ?: Modifier
                    RenderSduiNode(child, env, modifier = weightMod)
                }
            }
        }

        is SduiNode.BoxNode -> {
            val contentAlignment = when (node.style.horizontalAlignment?.lowercase()) {
                "center" -> Alignment.Center
                "end" -> Alignment.CenterEnd
                else -> Alignment.CenterStart
            }
            Box(
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
                contentAlignment = contentAlignment,
            ) {
                for (child in node.children) {
                    RenderSduiNode(child, env)
                }
            }
        }

        is SduiNode.FlowRowNode -> {
            FlowRow(
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
                horizontalArrangement = Arrangement.spacedBy(node.horizontalSpacingDp.dp),
                verticalArrangement = Arrangement.spacedBy(node.verticalSpacingDp.dp),
            ) {
                for (child in node.children) {
                    RenderSduiNode(child, env)
                }
            }
        }

        is SduiNode.CardNode -> {
            val corner = (node.style.cornerRadiusDp ?: dims.cardCornerRadiusDp).dp
            val shape = RoundedCornerShape(corner)
            val defaultBg = when (node.variant.lowercase()) {
                "hero" -> colors.inverseSurface
                "filled" -> colors.surfaceContainerLow
                else -> colors.surfaceContainerLowest
            }
            val bg = colors.resolve(node.style.backgroundColor, defaultBg)
            val contentColor = colors.resolve(
                node.style.contentColor,
                if (node.variant.equals("hero", ignoreCase = true)) colors.inverseOnSurface else colors.onSurface,
            )
            val border = when (node.variant.lowercase()) {
                "outlined" -> BorderStroke(
                    width = (node.style.borderWidthDp ?: dims.cardStrokeWidthDp).dp,
                    color = colors.resolve(node.style.borderColor, colors.outlineVariant),
                )
                else -> node.style.borderWidthDp?.takeIf { it > 0f }?.let { w ->
                    BorderStroke(w.dp, colors.resolve(node.style.borderColor, colors.outlineVariant))
                }
            }
            val elevation = when (node.variant.lowercase()) {
                "elevated" -> (node.style.elevationDp ?: 2f).dp
                else -> (node.style.elevationDp ?: dims.cardElevationDp).dp
            }
            val clickMod = node.onClick?.let { action ->
                Modifier.tactileClickable(enabled = enabled) { env.onAction(action) }
            } ?: Modifier
            val cardModifier = Modifier
                .fillMaxWidth()
                .then(modifier)
                .applyMarginOnly(node.style)
                .animateContentSize(spring(stiffness = Spring.StiffnessMediumLow))
                .then(clickMod)

            val gradientSpec = node.style.gradient?.takeIf { it.colors.size >= 2 }
            val gradientBrush = gradientSpec?.let { spec ->
                val stops = spec.colors.map { colors.resolve(it, colors.primary) }
                createAngleGradientBrush(spec, stops)
            }

            Card(
                modifier = cardModifier,
                shape = shape,
                colors = CardDefaults.cardColors(
                    containerColor = if (gradientBrush != null) Color.Transparent else bg,
                    contentColor = contentColor,
                ),
                border = border,
                elevation = CardDefaults.cardElevation(defaultElevation = elevation),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(
                            if (gradientBrush != null) {
                                Modifier.background(brush = gradientBrush, shape = shape)
                            } else {
                                Modifier
                            },
                        )
                        .applyPaddingOnly(node.style),
                    verticalArrangement = Arrangement.spacedBy(node.spacingDp.dp),
                ) {
                    for (child in node.children) {
                        RenderSduiNode(child, env)
                    }
                }
            }
        }

        is SduiNode.CollapsibleSectionNode -> {
            var expanded by rememberSaveable(node.id) { mutableStateOf(node.initiallyExpanded) }
            val rotation by animateFloatAsState(if (expanded) 90f else 0f, label = "section_arrow")
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .clickable { expanded = !expanded }
                        .padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = env.resolveText(node.title),
                        style = PayHookTheme.typography.titleMd,
                        color = colors.onSurface,
                        modifier = Modifier.weight(1f),
                    )
                    SduiIcon(
                        modifier = Modifier.rotate(rotation),
                        iconRef = node.expandIcon ?: SduiIconRef(iconId = "ic_chevron_right", sizeDp = 20f),
                        bundleIcons = env.bundle.icons,
                        fallbackTint = colors.onSurfaceVariant,
                    )
                }
                AnimatedVisibility(visible = expanded) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (child in node.children) {
                            RenderSduiNode(child, env)
                        }
                    }
                }
            }
        }

        is SduiNode.SpacerNode -> {
            Spacer(modifier = Modifier.size(node.sizeDp.dp))
        }

        is SduiNode.DividerNode -> {
            HorizontalDivider(
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
                thickness = node.thicknessDp.coerceAtLeast(0.5f).dp,
                color = colors.resolve(node.color, colors.outlineVariant),
            )
        }

        is SduiNode.TextNode -> {
            val baseStyle = PayHookTheme.typography.byToken(node.textToken)
            val resolvedStyle = baseStyle.copy(
                fontSize = node.fontSizeOverrideSp?.sp ?: baseStyle.fontSize,
                fontWeight = node.fontWeightOverride?.let { w ->
                    when {
                        w >= 700 -> FontWeight.Bold
                        w >= 600 -> FontWeight.SemiBold
                        w >= 500 -> FontWeight.Medium
                        else -> FontWeight.Normal
                    }
                } ?: baseStyle.fontWeight,
                fontFeatureSettings = if (node.tabularNums) "tnum" else baseStyle.fontFeatureSettings,
                textAlign = when (node.textAlign.lowercase()) {
                    "center" -> TextAlign.Center
                    "end" -> TextAlign.End
                    else -> TextAlign.Start
                },
            )
            val textColor = colors.resolve(node.color, colors.onSurface)
            val resolvedText = env.resolveText(node.text)
            val mod = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier)
            Text(
                text = resolvedText,
                style = resolvedStyle,
                color = textColor,
                maxLines = node.maxLines ?: Int.MAX_VALUE,
                overflow = if (node.maxLines != null) TextOverflow.Ellipsis else TextOverflow.Clip,
                modifier = mod,
            )
        }

        is SduiNode.VectorIconNode -> {
            Box(
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
            ) {
                SduiIcon(
                    iconRef = node.icon,
                    bundleIcons = env.bundle.icons,
                    contentDescription = node.contentDescription?.let { env.resolveText(it) },
                )
            }
        }

        is SduiNode.BadgeNode -> {
            val bg = colors.resolve(node.backgroundColor, colors.statusSentBg)
            val fg = colors.resolve(node.textColor, colors.statusSentText)
            val dot = colors.resolve(node.dotColor, colors.statusOk)
            Row(
                modifier = Modifier
                    .applySduiStyle(node.style, colors, enabled, extraModifier = modifier)
                    .clip(RoundedCornerShape(999.dp))
                    .background(bg)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (node.showDot) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dot),
                    )
                }
                Text(
                    text = env.resolveText(node.text),
                    style = PayHookTheme.typography.labelSm,
                    color = fg,
                    maxLines = 1,
                )
            }
        }

        is SduiNode.MetricStatNode -> {
            Column(
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Text(
                    text = env.resolveText(node.labelText),
                    style = PayHookTheme.typography.labelMd,
                    color = colors.resolve(node.labelColor, colors.onSurfaceVariant),
                )
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = env.resolveText(node.valueText),
                        style = PayHookTheme.typography.byToken(node.valueToken),
                        color = colors.resolve(node.valueColor, colors.onSurface),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    node.trailingBadgeText?.let { badgeRaw ->
                        val resolved = env.resolveText(badgeRaw)
                        if (resolved.isNotBlank()) {
                            Text(
                                text = resolved,
                                style = PayHookTheme.typography.labelMd,
                                color = colors.resolve(node.labelColor, colors.onSurfaceVariant),
                            )
                        }
                    }
                }
            }
        }

        is SduiNode.KeyValueRowNode -> {
            val value = env.resolveText(node.value)
            val valueAction = node.onTrailingClick?.takeIf {
                node.trailingIcon == null && value.isNotBlank() && value != "—"
            }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 44.dp)
                    .applySduiStyle(node.style, colors, enabled, extraModifier = modifier)
                    .padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                node.leadingIcon?.let {
                    SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 18f)
                }
                Text(
                    text = env.resolveText(node.label),
                    style = PayHookTheme.typography.labelMd,
                    color = colors.onSurfaceVariant,
                    modifier = Modifier.widthIn(min = 96.dp, max = 140.dp),
                )
                Text(
                    text = value,
                    textDecoration = if (valueAction != null) TextDecoration.Underline else null,
                    style = PayHookTheme.typography.byToken(node.valueToken),
                    color = colors.resolve(node.valueColor, colors.onSurface),
                    textAlign = TextAlign.End,
                    modifier = Modifier.weight(1f).then(
                        if (valueAction == null) Modifier else Modifier
                            .clickable(enabled = enabled) { env.onAction(valueAction) }
                            .padding(vertical = 14.dp),
                    ),
                )
                node.trailingIcon?.let { trailIcon ->
                    val resolvedVal = env.resolveText(node.value)
                    if (resolvedVal.isNotBlank() && resolvedVal != "—") {
                        IconButton(
                            onClick = { node.onTrailingClick?.let(env.onAction) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            SduiIcon(
                                iconRef = trailIcon,
                                bundleIcons = env.bundle.icons,
                                defaultSizeDp = 18f,
                                fallbackTint = colors.primary,
                            )
                        }
                    }
                }
            }
        }

        is SduiNode.BannerNode -> {
            val (bg, fg, border) = when (node.variant.lowercase()) {
                "warning" -> Triple(colors.statusPendingBg, colors.statusPendingText, colors.statusWarn.copy(alpha = 0.35f))
                "error" -> Triple(colors.statusFailedBg, colors.statusFailedText, colors.error.copy(alpha = 0.35f))
                "success" -> Triple(colors.statusSentBg, colors.statusSentText, colors.statusOk.copy(alpha = 0.35f))
                else -> Triple(colors.surfaceContainerLowest, colors.onSurface, colors.outlineVariant)
            }
            val progressVal = node.showProgressBinding?.let { key ->
                env.bindingContext.lookupNumber(key)?.toFloat()
            }
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .applyMarginOnly(node.style)
                    .then(modifier)
                    .let { m -> node.onClick?.let { a -> m.clickable(enabled = enabled) { env.onAction(a) } } ?: m },
                shape = RoundedCornerShape((node.style.cornerRadiusDp ?: dims.cardCornerRadiusDp).dp),
                colors = CardDefaults.cardColors(containerColor = bg, contentColor = fg),
                border = BorderStroke(1.dp, border),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    node.icon?.let {
                        SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 20f, fallbackTint = fg)
                    }
                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            text = env.resolveText(node.title),
                            style = PayHookTheme.typography.titleMd,
                            color = fg,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        node.subtitle?.let { sub ->
                            val resolvedSub = env.resolveText(sub)
                            if (resolvedSub.isNotBlank()) {
                                Text(
                                    text = resolvedSub,
                                    style = PayHookTheme.typography.labelSm,
                                    color = if (node.variant == "update") colors.onSurfaceVariant else fg.copy(alpha = 0.9f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (progressVal != null && progressVal >= 0f) {
                            Spacer(modifier = Modifier.height(4.dp))
                            val animatedProgress by animateFloatAsState(
                                targetValue = (progressVal / 100f).coerceIn(0f, 1f),
                                animationSpec = spring(stiffness = Spring.StiffnessMediumLow),
                                label = "banner_progress",
                            )
                            LinearProgressIndicator(
                                progress = { animatedProgress },
                                modifier = Modifier.fillMaxWidth().height(6.dp).clip(RoundedCornerShape(999.dp)),
                                color = colors.primary,
                                trackColor = colors.surfaceContainer,
                            )
                        }
                    }
                    node.actionLabel?.let { labelRaw ->
                        val resolvedAction = env.resolveText(labelRaw)
                        if (resolvedAction.isNotBlank() && node.onAction != null) {
                            FilledTonalButton(
                                onClick = { env.onAction(node.onAction) },
                                enabled = progressVal == null || progressVal < 0f,
                                shape = RoundedCornerShape(999.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text(text = resolvedAction, style = PayHookTheme.typography.labelMd)
                            }
                        }
                    }
                    if (node.dismissible && node.dismissKey != null) {
                        IconButton(
                            onClick = { env.onAction(SduiAction.DismissBanner(node.dismissKey)) },
                            modifier = Modifier.size(32.dp),
                        ) {
                            SduiIcon(
                                iconRef = SduiIconRef(iconId = "ic_close", sizeDp = 18f),
                                bundleIcons = env.bundle.icons,
                                contentDescription = "Dismiss",
                                fallbackTint = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }

        is SduiNode.EmptyStateNode -> {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .applySduiStyle(node.style, colors, enabled, extraModifier = modifier)
                    .padding(24.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                node.icon?.let { SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 32f) }
                Text(
                    text = env.resolveText(node.title),
                    style = PayHookTheme.typography.titleMd,
                    color = colors.onSurface,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = env.resolveText(node.body),
                    style = PayHookTheme.typography.bodyMd,
                    color = colors.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                if (node.actionLabel != null && node.onAction != null) {
                    Button(
                        onClick = { env.onAction(node.onAction) },
                        shape = RoundedCornerShape(dims.buttonCornerRadiusDp.dp),
                    ) {
                        Text(text = env.resolveText(node.actionLabel), style = PayHookTheme.typography.labelLg)
                    }
                }
            }
        }

        is SduiNode.ProgressBarNode -> {
            val mod = Modifier
                .fillMaxWidth()
                .height(6.dp)
                .clip(RoundedCornerShape(999.dp))
                .applySduiStyle(node.style, colors, enabled, extraModifier = modifier)
            val indicator = colors.resolve(node.indicatorColor, colors.primary)
            val track = colors.resolve(node.trackColor, colors.surfaceContainer)
            if (node.indeterminate || node.progressBinding == null) {
                LinearProgressIndicator(modifier = mod, color = indicator, trackColor = track)
            } else {
                val pct = ((env.bindingContext.lookupNumber(node.progressBinding) ?: 0.0) / 100.0).toFloat()
                LinearProgressIndicator(
                    progress = { pct.coerceIn(0f, 1f) },
                    modifier = mod,
                    color = indicator,
                    trackColor = track,
                )
            }
        }

        is SduiNode.QrImageNode -> {
            val bitmap = env.qrBitmaps[node.bindingKey]
            val upiId = env.bindingContext.lookupRaw(node.upiIdBinding)
            Column(
                modifier = Modifier
                    .clip(RoundedCornerShape(16.dp))
                    .background(Color.White)
                    .then(
                        if (node.onClick != null && bitmap != null) {
                            Modifier.clickable { env.onAction(node.onClick) }
                        } else {
                            Modifier
                        },
                    )
                    .padding(16.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Box(
                    modifier = Modifier.size(node.sizeDp.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    if (bitmap != null) {
                        Image(
                            bitmap = bitmap.asImageBitmap(),
                            contentDescription = "QR Code",
                            modifier = Modifier.fillMaxSize(),
                            contentScale = ContentScale.Fit,
                        )
                    } else {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            SduiIcon(
                                iconRef = node.emptyIcon ?: SduiIconRef(iconId = "ic_qr_code_empty", sizeDp = 40f),
                                bundleIcons = env.bundle.icons,
                                fallbackTint = colors.qrDialogCardText,
                            )
                            Text(
                                text = env.resolveText(node.emptyHint),
                                style = PayHookTheme.typography.labelSm,
                                color = colors.qrDialogCardText,
                                textAlign = TextAlign.Center,
                            )
                        }
                    }
                }
                if (node.showUpiIdBelow && upiId.isNotBlank()) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = upiId,
                        style = PayHookTheme.typography.monoMd,
                        color = colors.qrDialogCardText,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        is SduiNode.SkeletonListNode -> {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                repeat(node.count.coerceIn(1, 10)) {
                    SduiShimmerRow(variant = node.variant)
                }
            }
        }

        else -> Unit
    }
}

@Composable
fun RenderInteractiveSduiNode(
    node: SduiNode,
    env: SduiRenderEnvironment,
    enabled: Boolean,
    modifier: Modifier = Modifier,
) {
    val colors = PayHookTheme.colors
    val dims = PayHookTheme.dimensions
    val haptic = LocalHapticFeedback.current

    when (node) {
        is SduiNode.ButtonNode -> {
            val shape = RoundedCornerShape((node.cornerRadiusDp ?: dims.buttonCornerRadiusDp).dp)
            val mod = Modifier
                .then(if (node.fullWidth) Modifier.fillMaxWidth() else Modifier)
                .applyMarginOnly(node.style)
                .then(modifier)
                .heightIn(min = 44.dp)
            val handleButtonClick = {
                haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                env.onAction(node.onClick)
            }
            val content: @Composable RowScope.() -> Unit = {
                node.leadingIcon?.let {
                    SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 18f)
                    Spacer(modifier = Modifier.width(6.dp))
                }
                Text(
                    text = env.resolveText(node.text),
                    style = PayHookTheme.typography.labelLg,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                node.trailingIcon?.let {
                    Spacer(modifier = Modifier.width(6.dp))
                    SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 18f)
                }
            }
            when (node.variant.lowercase()) {
                "tonal" -> FilledTonalButton(
                    onClick = handleButtonClick,
                    enabled = enabled,
                    modifier = mod,
                    shape = shape,
                    content = content,
                )
                "outlined" -> OutlinedButton(
                    onClick = handleButtonClick,
                    enabled = enabled,
                    modifier = mod,
                    shape = shape,
                    border = BorderStroke(1.dp, colors.outlineVariant),
                    content = content,
                )
                "text" -> TextButton(
                    onClick = handleButtonClick,
                    enabled = enabled,
                    modifier = mod,
                    shape = shape,
                    content = content,
                )
                "destructive" -> FilledTonalButton(
                    onClick = handleButtonClick,
                    enabled = enabled,
                    modifier = mod,
                    shape = shape,
                    colors = ButtonDefaults.filledTonalButtonColors(
                        containerColor = colors.statusFailedBg,
                        contentColor = colors.statusFailedText,
                    ),
                    content = content,
                )
                "inverse" -> Button(
                    onClick = handleButtonClick,
                    enabled = enabled,
                    modifier = mod,
                    shape = shape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = colors.inverseOnSurface,
                        contentColor = colors.inverseSurface,
                    ),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    content = content,
                )
                else -> Button(
                    onClick = handleButtonClick,
                    enabled = enabled,
                    modifier = mod,
                    shape = shape,
                    content = content,
                )
            }
        }

        is SduiNode.IconButtonNode -> {
            IconButton(
                onClick = { env.onAction(node.onClick) },
                enabled = enabled,
                modifier = Modifier.applySduiStyle(node.style, colors, enabled, extraModifier = modifier),
            ) {
                SduiIcon(
                    iconRef = node.icon,
                    bundleIcons = env.bundle.icons,
                    contentDescription = node.contentDescription.takeIf { it.isNotBlank() },
                )
            }
        }

        is SduiNode.QuickActionGridNode -> {
            val visibleTiles = node.tiles.filter {
                SduiConditionEvaluator.isVisible(it.roleVisibility, it.visibleIf, env.bindingContext)
            }
            if (visibleTiles.isNotEmpty()) {
                Card(
                    modifier = Modifier.fillMaxWidth().applyMarginOnly(node.style).then(modifier),
                    shape = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
                    colors = CardDefaults.cardColors(containerColor = colors.surfaceContainerLowest),
                    border = BorderStroke(dims.cardStrokeWidthDp.dp, colors.outlineVariant),
                ) {
                    Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(
                            text = env.resolveText(node.title),
                            style = PayHookTheme.typography.titleMd,
                            color = colors.onSurface,
                        )
                        val rows = visibleTiles.chunked(node.columns.coerceIn(1, 5))
                        for (rowTiles in rows) {
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                for (tile in rowTiles) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .clip(RoundedCornerShape(14.dp))
                                            .tactileClickable(pressScale = 0.94f) { env.onAction(tile.onClick) }
                                            .padding(vertical = 4.dp),
                                        horizontalAlignment = Alignment.CenterHorizontally,
                                        verticalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        SduiIcon(
                                            iconRef = tile.icon,
                                            bundleIcons = env.bundle.icons,
                                            defaultSizeDp = 22f,
                                            fallbackTint = colors.qaTileIcon,
                                        )
                                        Text(
                                            text = env.resolveText(tile.label),
                                            style = PayHookTheme.typography.labelMd,
                                            color = colors.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                repeat((node.columns.coerceIn(1, 5) - rowTiles.size).coerceAtLeast(0)) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }

        is SduiNode.ActionTileNode -> {
            Column(
                modifier = Modifier
                    .applySduiStyle(node.style, colors, enabled, onClick = { env.onAction(node.onClick) }, extraModifier = modifier)
                    .padding(6.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                SduiIcon(iconRef = node.icon, bundleIcons = env.bundle.icons, defaultSizeDp = 24f)
                Text(
                    text = env.resolveText(node.label),
                    style = PayHookTheme.typography.labelMd,
                    color = colors.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        is SduiNode.ClickableRowNode -> {
            val fg = if (node.destructive) colors.error else colors.onSurface
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 52.dp)
                    .tactileClickable(enabled = enabled, pressScale = 0.985f) { env.onAction(node.onClick) }
                    .padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                node.leadingIcon?.let {
                    SduiIcon(
                        iconRef = it,
                        bundleIcons = env.bundle.icons,
                        defaultSizeDp = 20f,
                        fallbackTint = if (node.destructive) colors.error else colors.onSurfaceVariant,
                    )
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = env.resolveText(node.title),
                        style = PayHookTheme.typography.bodyMd,
                        color = fg,
                    )
                    node.subtitle?.let { sub ->
                        val resolvedSub = env.resolveText(sub)
                        if (resolvedSub.isNotBlank()) {
                            Text(
                                text = resolvedSub,
                                style = PayHookTheme.typography.labelSm,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                node.trailingText?.let { trail ->
                    val resolvedTrail = env.resolveText(trail)
                    if (resolvedTrail.isNotBlank()) {
                        Text(
                            text = resolvedTrail,
                            style = PayHookTheme.typography.labelSm,
                            color = colors.onSurfaceVariant,
                        )
                    }
                }
                node.trailingIcon?.let {
                    SduiIcon(
                        iconRef = it,
                        bundleIcons = env.bundle.icons,
                        defaultSizeDp = 20f,
                        fallbackTint = colors.onSurfaceVariant,
                    )
                }
            }
        }

        is SduiNode.TextFieldNode -> {
            val value = env.formValues[node.fieldKey].orEmpty()
            val error = node.errorBinding?.let { env.formErrors[it] } ?: env.formErrors[node.fieldKey]
            var passwordVisible by remember(node.id) { mutableStateOf(false) }
            val isPassword = node.inputType.equals("password", ignoreCase = true)
            val kbOptions = when (node.inputType.lowercase()) {
                "email" -> KeyboardOptions(keyboardType = KeyboardType.Email)
                "password" -> KeyboardOptions(keyboardType = KeyboardType.Password)
                "decimal" -> KeyboardOptions(keyboardType = KeyboardType.Decimal)
                "cap_words" -> KeyboardOptions(capitalization = KeyboardCapitalization.Words)
                "pairing_code" -> KeyboardOptions(capitalization = KeyboardCapitalization.Characters, autoCorrectEnabled = false)
                "uri" -> KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false)
                else -> KeyboardOptions.Default
            }
            OutlinedTextField(
                value = value,
                onValueChange = { next ->
                    val capped = if (next.length <= node.maxLength) next else next.take(node.maxLength)
                    env.onFormValueChange(node.fieldKey, capped)
                },
                enabled = enabled,
                label = { Text(env.resolveText(node.label)) },
                placeholder = if (node.placeholder.isNotBlank()) {
                    { Text(env.resolveText(node.placeholder)) }
                } else {
                    null
                },
                supportingText = when {
                    !error.isNullOrBlank() -> ({ Text(error, color = colors.error) })
                    !node.helperText.isNullOrBlank() -> ({ Text(env.resolveText(node.helperText)) })
                    else -> null
                },
                isError = !error.isNullOrBlank(),
                prefix = node.prefixText?.let { p -> { Text(p, color = colors.primary) } },
                leadingIcon = node.leadingIcon?.let { icon ->
                    { SduiIcon(iconRef = icon, bundleIcons = env.bundle.icons, defaultSizeDp = 20f) }
                },
                trailingIcon = if (isPassword) {
                    {
                        TextButton(onClick = { passwordVisible = !passwordVisible }) {
                            Text(if (passwordVisible) "Hide" else "Show", style = PayHookTheme.typography.labelSm)
                        }
                    }
                } else {
                    null
                },
                visualTransformation = if (isPassword && !passwordVisible) {
                    PasswordVisualTransformation()
                } else {
                    VisualTransformation.None
                },
                keyboardOptions = kbOptions,
                singleLine = true,
                shape = RoundedCornerShape(dims.inputCornerRadiusDp.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedContainerColor = colors.surfaceContainerLowest,
                    unfocusedContainerColor = colors.surfaceContainerLowest,
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .applyMarginOnly(node.style)
                    .then(modifier),
            )
        }

        is SduiNode.SwitchRowNode -> {
            val checked = env.bindingContext.flags[node.checkedBinding] ?: false
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .toggleable(value = checked, enabled = enabled, role = Role.Switch) {
                        env.onAction(SduiAction.TogglePref(node.prefKey))
                    }
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                node.leadingIcon?.let {
                    SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 20f)
                }
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        text = env.resolveText(node.title),
                        style = PayHookTheme.typography.bodyMd,
                        color = colors.onSurface,
                    )
                    node.subtitle?.let { sub ->
                        val resolvedSub = env.resolveText(sub)
                        if (resolvedSub.isNotBlank()) {
                            Text(
                                text = resolvedSub,
                                style = PayHookTheme.typography.labelSm,
                                color = colors.onSurfaceVariant,
                            )
                        }
                    }
                }
                Switch(
                    checked = checked,
                    onCheckedChange = null,
                    enabled = enabled,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = colors.onPrimary,
                        checkedTrackColor = colors.primary,
                        uncheckedThumbColor = colors.outline,
                        uncheckedTrackColor = colors.surfaceContainerHighest,
                    ),
                )
            }
        }

        is SduiNode.SegmentedControlNode -> {
            val selected = env.bindingContext.lookupRaw(node.selectedBinding)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surfaceContainerLow)
                    .border(1.dp, colors.outlineVariant, RoundedCornerShape(14.dp))
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for (opt in node.options) {
                    val isSelected = selected.equals(opt.value, ignoreCase = true)
                    val bg = if (isSelected) colors.primaryContainer else Color.Transparent
                    val fg = if (isSelected) colors.onPrimaryContainer else colors.onSurfaceVariant
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(10.dp))
                            .background(bg)
                            .clickable {
                                if (node.actionType == "set_theme_mode") {
                                    env.onAction(SduiAction.SetThemeMode(opt.value))
                                } else {
                                    env.onFormValueChange(node.selectedBinding, opt.value)
                                }
                            }
                            .padding(horizontal = 6.dp, vertical = 10.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        opt.icon?.let {
                            SduiIcon(iconRef = it, bundleIcons = env.bundle.icons, defaultSizeDp = 18f, fallbackTint = fg)
                        }
                        Text(
                            text = env.resolveText(opt.label),
                            style = PayHookTheme.typography.labelMd,
                            color = fg,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        is SduiNode.ChipGroupNode -> {
            val selected = env.formValues[node.targetField] ?: env.bindingContext.lookupRaw(node.selectedBinding)
            val options: List<SduiOptionListItem> = node.optionsBinding?.let { env.optionLists[it] }
                ?: node.staticOptions.map { SduiOptionListItem(it.value, env.resolveText(it.label)) }
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (opt in options) {
                    FilterChip(
                        selected = selected == opt.value,
                        onClick = { env.onFormValueChange(node.targetField, opt.value) },
                        label = { Text(opt.label, style = PayHookTheme.typography.labelMd) },
                    )
                }
            }
        }

        is SduiNode.PresetChipsNode -> {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                for (preset in node.presets) {
                    AssistChip(
                        onClick = { env.onFormValueChange(node.fieldKey, preset.value) },
                        label = { Text(env.resolveText(preset.label), style = PayHookTheme.typography.labelMd) },
                    )
                }
            }
        }

        else -> Unit
    }
}

@Composable
fun SduiShimmerRow(variant: String, index: Int = 0) {
    val colors = PayHookTheme.colors
    val recent = variant == "recent"
    val date = variant == "date"
    val payment = recent || variant == "transaction"
    val loading = stringResource(R.string.payments_loading)
    val phase = rememberInfiniteTransition(label = "loading").animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(1350, easing = LinearEasing), RepeatMode.Restart),
        label = "highlight",
    )
    val shape = RoundedCornerShape(PayHookTheme.dimensions.cardCornerRadiusDp.dp)
    val frame = if (recent || date) Modifier else Modifier
        .background(colors.surfaceContainerLowest, shape)
        .border(0.75.dp, colors.outlineVariant, shape)
    Spacer(
        modifier = Modifier
            .fillMaxWidth()
            .then(frame)
            .semantics { if (payment && index == 0) contentDescription = loading }
            .padding(horizontal = if (recent) 16.dp else 14.dp)
            .height(if (date) 32.dp else if (variant == "transaction") 80.dp else 66.dp)
            .drawBehind {
                // Read the animation only while drawing. The sweep spans the actual row width.
                val x = size.width * (phase.value * 1.8f - 0.4f)
                val brush = Brush.linearGradient(
                    listOf(colors.shimmerPlaceholder, colors.surfaceContainerLowest, colors.shimmerPlaceholder),
                    Offset(x - size.width * 0.38f, 0f),
                    Offset(x + size.width * 0.38f, size.height),
                )
                fun line(start: Float, y: Float, width: Float, height: Float) {
                    drawRoundRect(brush, Offset(start, y - height / 2), Size(width, height), CornerRadius(height / 2))
                }
                if (date) {
                    line(0f, center.y, size.width * 0.23f, 11.dp.toPx())
                    return@drawBehind
                }
                val radius = 19.dp.toPx().coerceAtMost(size.width * 0.09f)
                val start = radius * 2 + 12.dp.toPx()
                val amount = size.width * (if (index % 2 == 0) 0.22f else 0.18f)
                val available = (size.width - start - amount - 16.dp.toPx()).coerceAtLeast(0f)
                val fraction = when (index % 3) { 0 -> 0.68f; 1 -> 0.88f; else -> 0.54f }
                drawCircle(brush, radius, Offset(radius, center.y))
                line(start, center.y - 10.dp.toPx(), available * fraction, 13.dp.toPx())
                line(start, center.y + 10.dp.toPx(), available * 0.72f, 10.dp.toPx())
                line(size.width - amount, center.y, amount, 16.dp.toPx())
            },
    )
}

private fun Modifier.applyMarginOnly(style: com.codily.payhook.domain.sdui.SduiModifierStyle): Modifier {
    val ms = style.marginStartDp?.dp ?: 0.dp
    val mt = style.marginTopDp?.dp ?: 0.dp
    val me = style.marginEndDp?.dp ?: 0.dp
    val mb = style.marginBottomDp?.dp ?: 0.dp
    return if (ms > 0.dp || mt > 0.dp || me > 0.dp || mb > 0.dp) {
        this.padding(start = ms, top = mt, end = me, bottom = mb)
    } else {
        this
    }
}

private fun Modifier.applyPaddingOnly(
    style: com.codily.payhook.domain.sdui.SduiModifierStyle,
    defaultPadding: Float = 0f,
): Modifier {
    val ps = (style.paddingStartDp ?: defaultPadding).dp
    val pt = (style.paddingTopDp ?: defaultPadding).dp
    val pe = (style.paddingEndDp ?: defaultPadding).dp
    val pb = (style.paddingBottomDp ?: defaultPadding).dp
    return if (ps > 0.dp || pt > 0.dp || pe > 0.dp || pb > 0.dp) {
        this.padding(start = ps, top = pt, end = pe, bottom = pb)
    } else {
        this
    }
}
