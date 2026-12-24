package com.codily.payhook.core.designsystem.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.codily.payhook.core.designsystem.ThemeHelper
import com.codily.payhook.domain.sdui.SduiColorPalette
import com.codily.payhook.domain.sdui.SduiColorRef
import com.codily.payhook.domain.sdui.SduiDimensionTokens
import com.codily.payhook.domain.sdui.SduiTextStyleSpec
import com.codily.payhook.domain.sdui.SduiThemeConfig
import com.codily.payhook.domain.sdui.SduiTypographyTokens

@Immutable
data class PayHookResolvedColors(
    val palette: SduiColorPalette,
    val isDark: Boolean,
    val primary: Color,
    val onPrimary: Color,
    val primaryContainer: Color,
    val onPrimaryContainer: Color,
    val secondary: Color,
    val onSecondary: Color,
    val secondaryContainer: Color,
    val onSecondaryContainer: Color,
    val tertiary: Color,
    val onTertiary: Color,
    val tertiaryContainer: Color,
    val onTertiaryContainer: Color,
    val surface: Color,
    val surfaceContainerLowest: Color,
    val surfaceContainerLow: Color,
    val surfaceContainer: Color,
    val surfaceContainerHigh: Color,
    val surfaceContainerHighest: Color,
    val surfaceVariant: Color,
    val onSurface: Color,
    val onSurfaceVariant: Color,
    val outline: Color,
    val outlineVariant: Color,
    val inverseSurface: Color,
    val inverseOnSurface: Color,
    val inversePrimary: Color,
    val error: Color,
    val onError: Color,
    val errorContainer: Color,
    val onErrorContainer: Color,
    val heroDivider: Color,
    val qaTileBg: Color,
    val qaTileStroke: Color,
    val qaTileIcon: Color,
    val statusSentBg: Color,
    val statusSentText: Color,
    val statusPendingBg: Color,
    val statusPendingText: Color,
    val statusFailedBg: Color,
    val statusFailedText: Color,
    val statusErrorText: Color,
    val statusOk: Color,
    val statusWarn: Color,
    val creditAmount: Color,
    val shimmerPlaceholder: Color,
    val qrDialogBackground: Color,
    val qrDialogText: Color,
    val qrDialogCardText: Color,
) {
    fun byToken(token: String?): Color? {
        return when (token) {
            "primary" -> primary
            "onPrimary" -> onPrimary
            "primaryContainer" -> primaryContainer
            "onPrimaryContainer" -> onPrimaryContainer
            "secondary" -> secondary
            "onSecondary" -> onSecondary
            "secondaryContainer" -> secondaryContainer
            "onSecondaryContainer" -> onSecondaryContainer
            "tertiary" -> tertiary
            "onTertiary" -> onTertiary
            "tertiaryContainer" -> tertiaryContainer
            "onTertiaryContainer" -> onTertiaryContainer
            "surface" -> surface
            "surfaceContainerLowest" -> surfaceContainerLowest
            "surfaceContainerLow" -> surfaceContainerLow
            "surfaceContainer" -> surfaceContainer
            "surfaceContainerHigh" -> surfaceContainerHigh
            "surfaceContainerHighest" -> surfaceContainerHighest
            "surfaceVariant" -> surfaceVariant
            "onSurface" -> onSurface
            "onSurfaceVariant" -> onSurfaceVariant
            "outline" -> outline
            "outlineVariant" -> outlineVariant
            "inverseSurface" -> inverseSurface
            "inverseOnSurface" -> inverseOnSurface
            "inversePrimary" -> inversePrimary
            "error" -> error
            "onError" -> onError
            "errorContainer" -> errorContainer
            "onErrorContainer" -> onErrorContainer
            "heroDivider" -> heroDivider
            "qaTileBg" -> qaTileBg
            "qaTileStroke" -> qaTileStroke
            "qaTileIcon" -> qaTileIcon
            "statusSentBg" -> statusSentBg
            "statusSentText" -> statusSentText
            "statusPendingBg" -> statusPendingBg
            "statusPendingText" -> statusPendingText
            "statusFailedBg" -> statusFailedBg
            "statusFailedText" -> statusFailedText
            "statusErrorText" -> statusErrorText
            "statusOk" -> statusOk
            "statusWarn" -> statusWarn
            "creditAmount" -> creditAmount
            "shimmerPlaceholder" -> shimmerPlaceholder
            "qrDialogBackground" -> qrDialogBackground
            "qrDialogText" -> qrDialogText
            "qrDialogCardText" -> qrDialogCardText
            "transparent" -> Color.Transparent
            "white" -> Color.White
            "black" -> Color.Black
            else -> null
        }
    }

    fun resolve(ref: SduiColorRef?, fallback: Color = Color.Unspecified): Color {
        if (ref == null) return fallback
        val explicitHex = if (isDark) (ref.darkHex ?: ref.lightHex) else (ref.lightHex ?: ref.darkHex)
        val base = if (!explicitHex.isNullOrBlank()) {
            parseHexColor(explicitHex, fallback)
        } else {
            byToken(ref.token) ?: fallback
        }
        return if ((base != Color.Unspecified) && (ref.alpha < 1f)) {
            base.copy(alpha = (base.alpha * ref.alpha).coerceIn(0f, 1f))
        } else {
            base
        }
    }
}

@Immutable
data class PayHookResolvedTypography(
    val displayLgMobile: TextStyle,
    val headlineLg: TextStyle,
    val headlineMd: TextStyle,
    val headerBrand: TextStyle,
    val titleLg: TextStyle,
    val titleMd: TextStyle,
    val bodyLg: TextStyle,
    val bodyMd: TextStyle,
    val labelLg: TextStyle,
    val labelMd: TextStyle,
    val labelSm: TextStyle,
    val labelSmBold: TextStyle,
    val monoMd: TextStyle,
    val monoSm: TextStyle,
) {
    fun byToken(token: String?): TextStyle {
        return when (token) {
            "displayLgMobile" -> displayLgMobile
            "headlineLg" -> headlineLg
            "headlineMd" -> headlineMd
            "headerBrand" -> headerBrand
            "titleLg" -> titleLg
            "titleMd" -> titleMd
            "bodyLg" -> bodyLg
            "bodyMd" -> bodyMd
            "labelLg" -> labelLg
            "labelMd" -> labelMd
            "labelSm" -> labelSm
            "labelSmBold" -> labelSmBold
            "monoMd" -> monoMd
            "monoSm" -> monoSm
            else -> bodyMd
        }
    }
}

val LocalPayHookColors = staticCompositionLocalOf {
    buildResolvedColors(SduiColorPalette(), isDark = false)
}

val LocalPayHookTypography = staticCompositionLocalOf {
    buildResolvedTypography(SduiTypographyTokens())
}

val LocalPayHookDimensions = staticCompositionLocalOf {
    SduiDimensionTokens()
}

object PayHookTheme {
    val colors: PayHookResolvedColors
        @Composable
        @ReadOnlyComposable
        get() = LocalPayHookColors.current

    val typography: PayHookResolvedTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalPayHookTypography.current

    val dimensions: SduiDimensionTokens
        @Composable
        @ReadOnlyComposable
        get() = LocalPayHookDimensions.current
}

fun parseHexColor(hex: String?, fallback: Color = Color.Unspecified): Color {
    if (hex.isNullOrBlank()) return fallback
    val cleaned = hex.trim().removePrefix("#")
    return try {
        when (cleaned.length) {
            6 -> {
                val rgb = cleaned.toLong(16)
                Color((0xFF000000L or rgb).toInt())
            }
            8 -> {
                val argb = cleaned.toLong(16)
                Color(argb.toInt())
            }
            else -> fallback
        }
    } catch (_: Exception) {
        fallback
    }
}

private fun buildResolvedColors(palette: SduiColorPalette, isDark: Boolean): PayHookResolvedColors {
    val defaults = if (isDark) SduiColorPalette.defaultDark() else SduiColorPalette()
    fun c(hex: String, fb: String): Color = parseHexColor(hex, parseHexColor(fb, Color.Black))
    return PayHookResolvedColors(
        palette = palette,
        isDark = isDark,
        primary = c(palette.primary, defaults.primary),
        onPrimary = c(palette.onPrimary, defaults.onPrimary),
        primaryContainer = c(palette.primaryContainer, defaults.primaryContainer),
        onPrimaryContainer = c(palette.onPrimaryContainer, defaults.onPrimaryContainer),
        secondary = c(palette.secondary, defaults.secondary),
        onSecondary = c(palette.onSecondary, defaults.onSecondary),
        secondaryContainer = c(palette.secondaryContainer, defaults.secondaryContainer),
        onSecondaryContainer = c(palette.onSecondaryContainer, defaults.onSecondaryContainer),
        tertiary = c(palette.tertiary, defaults.tertiary),
        onTertiary = c(palette.onTertiary, defaults.onTertiary),
        tertiaryContainer = c(palette.tertiaryContainer, defaults.tertiaryContainer),
        onTertiaryContainer = c(palette.onTertiaryContainer, defaults.onTertiaryContainer),
        surface = c(palette.surface, defaults.surface),
        surfaceContainerLowest = c(palette.surfaceContainerLowest, defaults.surfaceContainerLowest),
        surfaceContainerLow = c(palette.surfaceContainerLow, defaults.surfaceContainerLow),
        surfaceContainer = c(palette.surfaceContainer, defaults.surfaceContainer),
        surfaceContainerHigh = c(palette.surfaceContainerHigh, defaults.surfaceContainerHigh),
        surfaceContainerHighest = c(palette.surfaceContainerHighest, defaults.surfaceContainerHighest),
        surfaceVariant = c(palette.surfaceVariant, defaults.surfaceVariant),
        onSurface = c(palette.onSurface, defaults.onSurface),
        onSurfaceVariant = c(palette.onSurfaceVariant, defaults.onSurfaceVariant),
        outline = c(palette.outline, defaults.outline),
        outlineVariant = c(palette.outlineVariant, defaults.outlineVariant),
        inverseSurface = c(palette.inverseSurface, defaults.inverseSurface),
        inverseOnSurface = c(palette.inverseOnSurface, defaults.inverseOnSurface),
        inversePrimary = c(palette.inversePrimary, defaults.inversePrimary),
        error = c(palette.error, defaults.error),
        onError = c(palette.onError, defaults.onError),
        errorContainer = c(palette.errorContainer, defaults.errorContainer),
        onErrorContainer = c(palette.onErrorContainer, defaults.onErrorContainer),
        heroDivider = c(palette.heroDivider, defaults.heroDivider),
        qaTileBg = c(palette.qaTileBg, defaults.qaTileBg),
        qaTileStroke = c(palette.qaTileStroke, defaults.qaTileStroke),
        qaTileIcon = c(palette.qaTileIcon, defaults.qaTileIcon),
        statusSentBg = c(palette.statusSentBg, defaults.statusSentBg),
        statusSentText = c(palette.statusSentText, defaults.statusSentText),
        statusPendingBg = c(palette.statusPendingBg, defaults.statusPendingBg),
        statusPendingText = c(palette.statusPendingText, defaults.statusPendingText),
        statusFailedBg = c(palette.statusFailedBg, defaults.statusFailedBg),
        statusFailedText = c(palette.statusFailedText, defaults.statusFailedText),
        statusErrorText = c(palette.statusErrorText, defaults.statusErrorText),
        statusOk = c(palette.statusOk, defaults.statusOk),
        statusWarn = c(palette.statusWarn, defaults.statusWarn),
        creditAmount = c(palette.creditAmount, defaults.creditAmount),
        shimmerPlaceholder = c(palette.shimmerPlaceholder, defaults.shimmerPlaceholder),
        qrDialogBackground = c(palette.qrDialogBackground, defaults.qrDialogBackground),
        qrDialogText = c(palette.qrDialogText, defaults.qrDialogText),
        qrDialogCardText = c(palette.qrDialogCardText, defaults.qrDialogCardText),
    )
}

private fun SduiTextStyleSpec.toComposeTextStyle(): TextStyle {
    val weight = when {
        fontWeight >= 700 -> FontWeight.Bold
        fontWeight >= 600 -> FontWeight.SemiBold
        fontWeight >= 500 -> FontWeight.Medium
        else -> FontWeight.Normal
    }
    return TextStyle(
        fontFamily = SduiFontRegistry.resolve(fontFamily),
        fontSize = fontSizeSp.sp,
        fontWeight = weight,
        lineHeight = lineHeightSp.sp,
        letterSpacing = (letterSpacingEm * fontSizeSp).sp,
        fontFeatureSettings = if (tabularNums) "tnum" else null,
    )
}

private fun buildResolvedTypography(tokens: SduiTypographyTokens): PayHookResolvedTypography {
    return PayHookResolvedTypography(
        displayLgMobile = tokens.displayLgMobile.toComposeTextStyle(),
        headlineLg = tokens.headlineLg.toComposeTextStyle(),
        headlineMd = tokens.headlineMd.toComposeTextStyle(),
        headerBrand = tokens.headerBrand.toComposeTextStyle(),
        titleLg = tokens.titleLg.toComposeTextStyle(),
        titleMd = tokens.titleMd.toComposeTextStyle(),
        bodyLg = tokens.bodyLg.toComposeTextStyle(),
        bodyMd = tokens.bodyMd.toComposeTextStyle(),
        labelLg = tokens.labelLg.toComposeTextStyle(),
        labelMd = tokens.labelMd.toComposeTextStyle(),
        labelSm = tokens.labelSm.toComposeTextStyle(),
        labelSmBold = tokens.labelSmBold.toComposeTextStyle(),
        monoMd = tokens.monoMd.toComposeTextStyle(),
        monoSm = tokens.monoSm.toComposeTextStyle(),
    )
}

private fun buildMaterialColorScheme(c: PayHookResolvedColors): ColorScheme {
    return if (c.isDark) {
        darkColorScheme(
            primary = c.primary,
            onPrimary = c.onPrimary,
            primaryContainer = c.primaryContainer,
            onPrimaryContainer = c.onPrimaryContainer,
            secondary = c.secondary,
            onSecondary = c.onSecondary,
            secondaryContainer = c.secondaryContainer,
            onSecondaryContainer = c.onSecondaryContainer,
            tertiary = c.tertiary,
            onTertiary = c.onTertiary,
            tertiaryContainer = c.tertiaryContainer,
            onTertiaryContainer = c.onTertiaryContainer,
            background = c.surface,
            onBackground = c.onSurface,
            surface = c.surface,
            onSurface = c.onSurface,
            surfaceVariant = c.surfaceVariant,
            onSurfaceVariant = c.onSurfaceVariant,
            surfaceContainerLowest = c.surfaceContainerLowest,
            surfaceContainerLow = c.surfaceContainerLow,
            surfaceContainer = c.surfaceContainer,
            surfaceContainerHigh = c.surfaceContainerHigh,
            surfaceContainerHighest = c.surfaceContainerHighest,
            outline = c.outline,
            outlineVariant = c.outlineVariant,
            inverseSurface = c.inverseSurface,
            inverseOnSurface = c.inverseOnSurface,
            inversePrimary = c.inversePrimary,
            error = c.error,
            onError = c.onError,
            errorContainer = c.errorContainer,
            onErrorContainer = c.onErrorContainer,
        )
    } else {
        lightColorScheme(
            primary = c.primary,
            onPrimary = c.onPrimary,
            primaryContainer = c.primaryContainer,
            onPrimaryContainer = c.onPrimaryContainer,
            secondary = c.secondary,
            onSecondary = c.onSecondary,
            secondaryContainer = c.secondaryContainer,
            onSecondaryContainer = c.onSecondaryContainer,
            tertiary = c.tertiary,
            onTertiary = c.onTertiary,
            tertiaryContainer = c.tertiaryContainer,
            onTertiaryContainer = c.onTertiaryContainer,
            background = c.surface,
            onBackground = c.onSurface,
            surface = c.surface,
            onSurface = c.onSurface,
            surfaceVariant = c.surfaceVariant,
            onSurfaceVariant = c.onSurfaceVariant,
            surfaceContainerLowest = c.surfaceContainerLowest,
            surfaceContainerLow = c.surfaceContainerLow,
            surfaceContainer = c.surfaceContainer,
            surfaceContainerHigh = c.surfaceContainerHigh,
            surfaceContainerHighest = c.surfaceContainerHighest,
            outline = c.outline,
            outlineVariant = c.outlineVariant,
            inverseSurface = c.inverseSurface,
            inverseOnSurface = c.inverseOnSurface,
            inversePrimary = c.inversePrimary,
            error = c.error,
            onError = c.onError,
            errorContainer = c.errorContainer,
            onErrorContainer = c.onErrorContainer,
        )
    }
}

@Composable
fun PayHookSduiTheme(
    themeConfig: SduiThemeConfig,
    themeMode: String = ThemeHelper.MODE_SYSTEM,
    content: @Composable () -> Unit,
) {
    val darkTheme = ThemeHelper.isDarkModeActive(themeMode, isSystemInDarkTheme())
    val palette = if (darkTheme) themeConfig.darkColors else themeConfig.lightColors
    val resolvedColors = buildResolvedColors(palette, darkTheme)
    val resolvedTypography = buildResolvedTypography(themeConfig.typography)
    val dims = themeConfig.dimensions

    val m3Typography = Typography(
        displaySmall = resolvedTypography.displayLgMobile,
        headlineMedium = resolvedTypography.headlineLg,
        headlineSmall = resolvedTypography.headlineMd,
        titleLarge = resolvedTypography.headerBrand,
        titleMedium = resolvedTypography.titleLg,
        titleSmall = resolvedTypography.titleMd,
        bodyLarge = resolvedTypography.bodyLg,
        bodyMedium = resolvedTypography.bodyMd,
        bodySmall = resolvedTypography.labelSm,
        labelLarge = resolvedTypography.labelLg,
        labelMedium = resolvedTypography.labelMd,
        labelSmall = resolvedTypography.labelSm,
    )

    val m3Shapes = Shapes(
        small = RoundedCornerShape(dims.chipCornerRadiusDp.dp),
        medium = RoundedCornerShape(dims.cardCornerRadiusDp.dp),
        large = RoundedCornerShape(dims.sheetTopCornerRadiusDp.dp),
    )

    CompositionLocalProvider(
        LocalPayHookColors provides resolvedColors,
        LocalPayHookTypography provides resolvedTypography,
        LocalPayHookDimensions provides dims,
    ) {
        MaterialTheme(
            colorScheme = buildMaterialColorScheme(resolvedColors),
            typography = m3Typography,
            shapes = m3Shapes,
            content = content,
        )
    }
}
