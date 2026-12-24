package com.codily.payhook.core.designsystem.theme

import android.util.LruCache
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.graphics.vector.group
import androidx.compose.ui.unit.dp
import com.codily.payhook.domain.sdui.SduiIconBadgeStyle
import com.codily.payhook.domain.sdui.SduiIconRef
import com.codily.payhook.domain.sdui.SduiIconTintMode
import com.codily.payhook.domain.sdui.SduiPathFillType
import com.codily.payhook.domain.sdui.SduiVectorGroup
import com.codily.payhook.domain.sdui.SduiVectorIcon
import com.codily.payhook.domain.sdui.SduiVectorPath

/**
 * Memoizes dynamically parsed [ImageVector] instances built from server-delivered [SduiVectorIcon] path specs.
 */
object SduiVectorIconCache {

    private val cache = LruCache<String, ImageVector>(256)

    fun getOrBuild(
        icon: SduiVectorIcon,
        colors: PayHookResolvedColors,
    ): ImageVector {
        val colorSignature = if (icon.tintMode == SduiIconTintMode.TOKEN) "token" else "dark=${colors.isDark}"
        val key = "${icon.id}:${icon.hashCode()}:$colorSignature"
        cache.get(key)?.let { return it }
        val built = buildImageVector(icon, colors)
        cache.put(key, built)
        return built
    }

    private fun buildImageVector(
        icon: SduiVectorIcon,
        colors: PayHookResolvedColors,
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = icon.id,
            defaultWidth = icon.defaultWidthDp.coerceAtLeast(1f).dp,
            defaultHeight = icon.defaultHeightDp.coerceAtLeast(1f).dp,
            viewportWidth = icon.viewportWidth.coerceAtLeast(1f),
            viewportHeight = icon.viewportHeight.coerceAtLeast(1f),
            autoMirror = icon.autoMirrored,
        )

        fun appendPaths(paths: List<SduiVectorPath>) {
            for (path in paths) {
                val nodes = try {
                    PathParser().parsePathString(path.pathData).toNodes()
                } catch (_: Exception) {
                    continue
                }
                if (nodes.isEmpty()) continue

                val fillBrush = path.fillColor?.let { ref ->
                    val resolved = if (icon.tintMode == SduiIconTintMode.TOKEN) {
                        Color.Black
                    } else {
                        colors.resolve(ref, Color.Black)
                    }
                    SolidColor(resolved)
                }

                val strokeBrush = if (path.strokeWidth > 0f && path.strokeColor != null) {
                    val resolved = if (icon.tintMode == SduiIconTintMode.TOKEN) {
                        Color.Black
                    } else {
                        colors.resolve(path.strokeColor, Color.Black)
                    }
                    SolidColor(resolved)
                } else {
                    null
                }

                builder.addPath(
                    pathData = nodes,
                    pathFillType = if (path.fillType == SduiPathFillType.EVEN_ODD) {
                        PathFillType.EvenOdd
                    } else {
                        PathFillType.NonZero
                    },
                    fill = fillBrush,
                    fillAlpha = path.fillAlpha.coerceIn(0f, 1f),
                    stroke = strokeBrush,
                    strokeAlpha = path.strokeAlpha.coerceIn(0f, 1f),
                    strokeLineWidth = path.strokeWidth.coerceAtLeast(0f),
                    strokeLineCap = when (path.strokeCap.lowercase()) {
                        "round" -> StrokeCap.Round
                        "square" -> StrokeCap.Square
                        else -> StrokeCap.Butt
                    },
                    strokeLineJoin = when (path.strokeJoin.lowercase()) {
                        "round" -> StrokeJoin.Round
                        "bevel" -> StrokeJoin.Bevel
                        else -> StrokeJoin.Miter
                    },
                )
            }
        }

        fun appendGroups(groups: List<SduiVectorGroup>) {
            for (grp in groups) {
                builder.group(
                    name = grp.name,
                    rotate = grp.rotation,
                    pivotX = grp.pivotX,
                    pivotY = grp.pivotY,
                    scaleX = grp.scaleX,
                    scaleY = grp.scaleY,
                    translationX = grp.translateX,
                    translationY = grp.translateY,
                ) {
                    appendPaths(grp.paths)
                    appendGroups(grp.groups)
                }
            }
        }

        appendPaths(icon.paths)
        appendGroups(icon.groups)
        return builder.build()
    }
}

@Composable
fun SduiIcon(
    iconRef: SduiIconRef?,
    bundleIcons: Map<String, SduiVectorIcon>,
    modifier: Modifier = Modifier,
    contentDescription: String? = null,
    defaultSizeDp: Float = 24f,
    fallbackTint: Color = LocalContentColor.current,
) {
    if (iconRef == null) return
    val resolvedSpec = iconRef.customVector ?: iconRef.iconId?.let { bundleIcons[it] } ?: return
    val colors = PayHookTheme.colors

    val imageVector = remember(resolvedSpec, colors.isDark) {
        SduiVectorIconCache.getOrBuild(resolvedSpec, colors)
    }

    val iconSize = (iconRef.sizeDp ?: resolvedSpec.defaultWidthDp.takeIf { it > 0f } ?: defaultSizeDp).dp
    val resolvedTint = when (resolvedSpec.tintMode) {
        SduiIconTintMode.MULTICOLOR -> Color.Unspecified
        SduiIconTintMode.FIXED -> {
            colors.resolve(iconRef.tint ?: resolvedSpec.defaultTint, Color.Unspecified)
        }
        SduiIconTintMode.TOKEN -> {
            colors.resolve(iconRef.tint ?: resolvedSpec.defaultTint, fallbackTint)
        }
    }
    val colorFilter = if (resolvedTint != Color.Unspecified) ColorFilter.tint(resolvedTint) else null

    val badge = iconRef.badge
    if (badge != null && badge.shape != "none") {
        SduiIconBadgeContainer(
            badge = badge,
            colors = colors,
            modifier = modifier,
        ) {
            Image(
                imageVector = imageVector,
                contentDescription = contentDescription,
                modifier = Modifier.size(iconSize),
                colorFilter = colorFilter,
            )
        }
    } else {
        Image(
            imageVector = imageVector,
            contentDescription = contentDescription,
            modifier = modifier.size(iconSize),
            colorFilter = colorFilter,
        )
    }
}

@Composable
private fun SduiIconBadgeContainer(
    badge: SduiIconBadgeStyle,
    colors: PayHookResolvedColors,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val shape = when (badge.shape.lowercase()) {
        "circle" -> CircleShape
        "squircle" -> RoundedCornerShape(12.dp)
        else -> RoundedCornerShape(badge.cornerRadiusDp.coerceAtLeast(0f).dp)
    }
    val bg = colors.resolve(badge.backgroundColor, colors.surfaceVariant)
    val borderColor = colors.resolve(badge.borderColor, Color.Transparent)
    val borderMod = if ((badge.borderWidthDp > 0f) && (borderColor != Color.Transparent)) {
        Modifier.border(badge.borderWidthDp.dp, borderColor, shape)
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(badge.containerSizeDp.coerceAtLeast(16f).dp)
            .clip(shape)
            .background(bg)
            .then(borderMod),
        contentAlignment = Alignment.Center,
    ) {
        content()
    }
}
