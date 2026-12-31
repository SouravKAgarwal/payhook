package com.codily.payhook.domain.sdui

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/**
 * Root Server-Driven UI payload stored in Firebase RTDB (`app_config/sdui/published`)
 * and bundled offline in `assets/sdui/default_bundle.json`.
 */
@Serializable
data class SduiBundle(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val bundleVersion: Long = 1L,
    val minAppVersionCode: Long = 1L,
    val publishedAt: Long = 0L,
    val publishedBy: String = "system",
    val releaseNote: String = "",
    val theme: SduiThemeConfig = SduiThemeConfig(),
    val icons: Map<String, SduiVectorIcon> = emptyMap(),
    val strings: Map<String, String> = emptyMap(),
    val navigation: SduiNavigationConfig = SduiNavigationConfig(),
    val screens: Map<String, SduiScreenSchema> = emptyMap(),
) {
    companion object {
        const val CURRENT_SCHEMA_VERSION = 1
    }
}

object SduiScreenId {
    const val ONBOARDING_ROLE = "onboarding_role"
    const val ONBOARDING_ADMIN_AUTH = "onboarding_admin_auth"
    const val ONBOARDING_TEAM_PAIR = "onboarding_team_pair"
    const val ONBOARDING_PERMISSIONS = "onboarding_permissions"
    const val LOCK_OVERLAY = "lock_overlay"
    const val TAB_HOME = "tab_home"
    const val TAB_ACTIVITY = "tab_activity"
    const val TAB_COLLECT = "tab_collect"
    const val TAB_DEVICES = "tab_devices"
    const val TAB_SETTINGS = "tab_settings"
    const val SHEET_TRANSACTION_DETAIL = "sheet_transaction_detail"
    const val SHEET_ACTIVITY_FILTERS = "sheet_activity_filters"
    const val SHEET_PAIRING_DRAWER = "sheet_pairing_drawer"
    const val DIALOG_MERCHANT_PROFILE = "dialog_merchant_profile"
    const val DIALOG_SET_AMOUNT = "dialog_set_amount"
    const val DIALOG_QR_FULLSCREEN = "dialog_qr_preview_fullscreen"
    const val DIALOG_CAPTURE_PERMISSIONS = "dialog_capture_permissions"
    const val DIALOG_EXPORT_TRANSACTIONS = "dialog_export_transactions"
    const val DIALOG_CONFIRMATIONS = "dialog_confirmations"
}

@Serializable
data class SduiColorRef(
    val token: String? = null,
    val lightHex: String? = null,
    val darkHex: String? = null,
    val alpha: Float = 1f,
)

@Serializable
data class SduiGradient(
    val colors: List<SduiColorRef> = emptyList(),
    val angleDeg: Float = 135f,
)

@Serializable
data class SduiColorPalette(
    val primary: String = "#059669",
    val onPrimary: String = "#FFFFFF",
    val primaryContainer: String = "#D1FAE5",
    val onPrimaryContainer: String = "#064E3B",
    val secondary: String = "#1E293B",
    val onSecondary: String = "#FFFFFF",
    val secondaryContainer: String = "#E4E7EC",
    val onSecondaryContainer: String = "#09090B",
    val tertiary: String = "#0F766E",
    val onTertiary: String = "#FFFFFF",
    val tertiaryContainer: String = "#CCFBF1",
    val onTertiaryContainer: String = "#134E4A",
    val surface: String = "#F6F7F9",
    val surfaceContainerLowest: String = "#FFFFFF",
    val surfaceContainerLow: String = "#F0F2F5",
    val surfaceContainer: String = "#E5E7EB",
    val surfaceContainerHigh: String = "#DDE1E6",
    val surfaceContainerHighest: String = "#E5E7EB",
    val surfaceVariant: String = "#EAECEF",
    val onSurface: String = "#09090B",
    val onSurfaceVariant: String = "#52525B",
    val outline: String = "#D4D4D8",
    val outlineVariant: String = "#E4E7EC",
    val inverseSurface: String = "#0B1F18",
    val inverseOnSurface: String = "#F8FAFC",
    val inversePrimary: String = "#34D399",
    val error: String = "#DC2626",
    val onError: String = "#FFFFFF",
    val errorContainer: String = "#FEE2E2",
    val onErrorContainer: String = "#7F1D1D",
    val heroDivider: String = "#1E4D39",
    val qaTileBg: String = "#ECFDF5",
    val qaTileStroke: String = "#A7F3D0",
    val qaTileIcon: String = "#059669",
    val statusSentBg: String = "#D1FAE5",
    val statusSentText: String = "#065F46",
    val statusPendingBg: String = "#FEF3C7",
    val statusPendingText: String = "#78350F",
    val statusFailedBg: String = "#FEE2E2",
    val statusFailedText: String = "#991B1B",
    val statusErrorText: String = "#B91C1C",
    val statusOk: String = "#059669",
    val statusWarn: String = "#B45309",
    val creditAmount: String = "#059669",
    val shimmerPlaceholder: String = "#E4E7EC",
    val qrDialogBackground: String = "#F6F7F9",
    val qrDialogText: String = "#09090B",
    val qrDialogCardText: String = "#464B4F",
) {
    companion object {
        fun defaultDark() = SduiColorPalette(
            primary = "#10B981",
            onPrimary = "#022C22",
            primaryContainer = "#064E3B",
            onPrimaryContainer = "#A7F3D0",
            secondary = "#CBD5E1",
            onSecondary = "#09090B",
            secondaryContainer = "#1E1E24",
            onSecondaryContainer = "#F4F4F5",
            tertiary = "#2DD4BF",
            onTertiary = "#042F2E",
            tertiaryContainer = "#134E4A",
            onTertiaryContainer = "#CCFBF1",
            surface = "#09090B",
            surfaceContainerLowest = "#121216",
            surfaceContainerLow = "#18181D",
            surfaceContainer = "#1C1C22",
            surfaceContainerHigh = "#24242C",
            surfaceContainerHighest = "#2C2C36",
            surfaceVariant = "#1E1E24",
            onSurface = "#F4F4F5",
            onSurfaceVariant = "#A1A1AA",
            outline = "#3F3F46",
            outlineVariant = "#27272E",
            inverseSurface = "#0D241C",
            inverseOnSurface = "#F8FAFC",
            inversePrimary = "#34D399",
            error = "#F87171",
            onError = "#450A0A",
            errorContainer = "#7F1D1D",
            onErrorContainer = "#FEE2E2",
            heroDivider = "#1E4D39",
            qaTileBg = "#11241E",
            qaTileStroke = "#1E4D3B",
            qaTileIcon = "#34D399",
            statusSentBg = "#064E3B",
            statusSentText = "#A7F3D0",
            statusPendingBg = "#78350F",
            statusPendingText = "#FEF3C7",
            statusFailedBg = "#7F1D1D",
            statusFailedText = "#FEE2E2",
            statusErrorText = "#FCA5A5",
            statusOk = "#34D399",
            statusWarn = "#FBBF24",
            creditAmount = "#34D399",
            shimmerPlaceholder = "#24242C",
            qrDialogBackground = "#09090B",
            qrDialogText = "#F4F4F5",
            qrDialogCardText = "#464B4F",
        )
    }
}

@Serializable
data class SduiTextStyleSpec(
    val fontFamily: String = "instrument_sans",
    val fontSizeSp: Float = 15f,
    val fontWeight: Int = 500,
    val lineHeightSp: Float = 22f,
    val letterSpacingEm: Float = 0f,
    val tabularNums: Boolean = false,
)

@Serializable
data class SduiTypographyTokens(
    val displayLgMobile: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 34f, 700, 40f, -0.015f, true),
    val headlineLg: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 28f, 700, 34f, -0.012f),
    val headlineMd: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 23f, 700, 29f, -0.008f),
    val headerBrand: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 20f, 700, 26f, -0.005f),
    val titleLg: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 18f, 700, 24f, 0f),
    val titleMd: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 16f, 600, 22f, 0f),
    val bodyLg: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 16f, 400, 23f, 0f),
    val bodyMd: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 15f, 500, 21f, 0f),
    val labelLg: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 15f, 700, 20f, 0.005f),
    val labelMd: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 13.5f, 600, 18f, 0.01f),
    val labelSm: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 12.5f, 500, 16f, 0.01f),
    val labelSmBold: SduiTextStyleSpec = SduiTextStyleSpec("instrument_sans", 12.5f, 700, 16f, 0.01f),
    val monoMd: SduiTextStyleSpec = SduiTextStyleSpec("red_hat_mono", 14f, 500, 20f, 0f, true),
    val monoSm: SduiTextStyleSpec = SduiTextStyleSpec("red_hat_mono", 12.5f, 500, 17f, 0f, true),
)

@Serializable
data class SduiDimensionTokens(
    val contentMaxWidthDp: Float = 640f,
    val lockContentMaxWidthDp: Float = 440f,
    val screenHorizontalPaddingDp: Float = 16f,
    val headerHorizontalPaddingDp: Float = 16f,
    val sectionSpacingDp: Float = 14f,
    val cardCornerRadiusDp: Float = 18f,
    val buttonCornerRadiusDp: Float = 999f,
    val chipCornerRadiusDp: Float = 10f,
    val inputCornerRadiusDp: Float = 12f,
    val sheetTopCornerRadiusDp: Float = 24f,
    val cardElevationDp: Float = 0f,
    val cardStrokeWidthDp: Float = 1f,
)

@Serializable
data class SduiThemeConfig(
    val lightColors: SduiColorPalette = SduiColorPalette(),
    val darkColors: SduiColorPalette = SduiColorPalette.defaultDark(),
    val typography: SduiTypographyTokens = SduiTypographyTokens(),
    val dimensions: SduiDimensionTokens = SduiDimensionTokens(),
)

@Serializable
enum class SduiIconTintMode {
    @SerialName("token") TOKEN,
    @SerialName("fixed") FIXED,
    @SerialName("multicolor") MULTICOLOR,
}

@Serializable
enum class SduiPathFillType {
    @SerialName("nonZero") NON_ZERO,
    @SerialName("evenOdd") EVEN_ODD,
}

@Serializable
data class SduiVectorPath(
    val pathData: String,
    val fillColor: SduiColorRef? = null,
    val fillAlpha: Float = 1f,
    val fillType: SduiPathFillType = SduiPathFillType.NON_ZERO,
    val strokeColor: SduiColorRef? = null,
    val strokeWidth: Float = 0f,
    val strokeAlpha: Float = 1f,
    val strokeCap: String = "butt",
    val strokeJoin: String = "miter",
)

@Serializable
data class SduiVectorGroup(
    val name: String = "",
    val translateX: Float = 0f,
    val translateY: Float = 0f,
    val scaleX: Float = 1f,
    val scaleY: Float = 1f,
    val rotation: Float = 0f,
    val pivotX: Float = 0f,
    val pivotY: Float = 0f,
    val paths: List<SduiVectorPath> = emptyList(),
    val groups: List<SduiVectorGroup> = emptyList(),
)

@Serializable
data class SduiVectorIcon(
    val id: String,
    val label: String = "",
    val category: String = "general",
    val viewportWidth: Float = 24f,
    val viewportHeight: Float = 24f,
    val defaultWidthDp: Float = 24f,
    val defaultHeightDp: Float = 24f,
    val autoMirrored: Boolean = false,
    val tintMode: SduiIconTintMode = SduiIconTintMode.TOKEN,
    val defaultTint: SduiColorRef? = null,
    val paths: List<SduiVectorPath> = emptyList(),
    val groups: List<SduiVectorGroup> = emptyList(),
)

@Serializable
data class SduiIconBadgeStyle(
    val shape: String = "none", // none | circle | squircle | rounded
    val containerSizeDp: Float = 40f,
    val cornerRadiusDp: Float = 12f,
    val backgroundColor: SduiColorRef? = null,
    val borderColor: SduiColorRef? = null,
    val borderWidthDp: Float = 0f,
)

@Serializable
data class SduiIconRef(
    val iconId: String? = null,
    val customVector: SduiVectorIcon? = null,
    val sizeDp: Float? = null,
    val tint: SduiColorRef? = null,
    val badge: SduiIconBadgeStyle? = null,
)

@Serializable
data class SduiTopBarConfig(
    val visible: Boolean = true,
    val showLogo: Boolean = true,
    val logoIcon: SduiIconRef = SduiIconRef(
        iconId = "ic_app_logo",
        sizeDp = 28f,
        badge = SduiIconBadgeStyle(
            shape = "rounded",
            containerSizeDp = 32f,
            cornerRadiusDp = 10f,
            backgroundColor = SduiColorRef(token = "surfaceContainerLowest"),
            borderColor = SduiColorRef(token = "outlineVariant"),
            borderWidthDp = 1f,
        ),
    ),
    val title: String = "PayHook",
    val titleStyle: String = "headerBrand",
    val homeOnly: Boolean = false,
    val showQrShortcut: Boolean = true,
    val qrShortcutIcon: SduiIconRef = SduiIconRef(
        iconId = "ic_qr_code",
        sizeDp = 22f,
        tint = SduiColorRef(token = "primary"),
        badge = SduiIconBadgeStyle(
            shape = "circle",
            containerSizeDp = 44f,
            backgroundColor = SduiColorRef(token = "surfaceVariant"),
        ),
    ),
    val backgroundColor: SduiColorRef? = null,
    val showDivider: Boolean = true,
    val dividerColor: SduiColorRef? = null,
)

@Serializable
data class SduiNavTabItem(
    val id: String,
    val screenId: String,
    val label: String,
    val selectedIcon: SduiIconRef,
    val unselectedIcon: SduiIconRef,
    val visibleIf: SduiCondition? = null,
    val roleVisibility: List<String>? = null,
    val raised: Boolean = false,
    val showBadgeDot: Boolean = false,
)

@Serializable
data class SduiBottomNavConfig(
    val visible: Boolean = true,
    val indicatorStyle: String = "none", // pill | underline | none
    val labelVisibility: String = "labeled", // labeled | selected | unlabeled
    val backgroundColor: SduiColorRef? = null,
    val activeColor: SduiColorRef? = null,
    val inactiveColor: SduiColorRef? = null,
    val indicatorColor: SduiColorRef? = null,
    val showDivider: Boolean = true,
    val tabs: List<SduiNavTabItem> = emptyList(),
)

@Serializable
data class SduiNavigationConfig(
    val topBar: SduiTopBarConfig = SduiTopBarConfig(),
    val bottomNav: SduiBottomNavConfig = SduiBottomNavConfig(),
)

@Serializable
data class SduiModifierStyle(
    val widthMode: String = "wrap", // wrap | fill | fixed
    val widthDp: Float? = null,
    val heightMode: String = "wrap", // wrap | fill | fixed
    val heightDp: Float? = null,
    val minHeightDp: Float? = null,
    val maxWidthDp: Float? = null,
    val weight: Float? = null,
    val paddingStartDp: Float? = null,
    val paddingTopDp: Float? = null,
    val paddingEndDp: Float? = null,
    val paddingBottomDp: Float? = null,
    val marginStartDp: Float? = null,
    val marginTopDp: Float? = null,
    val marginEndDp: Float? = null,
    val marginBottomDp: Float? = null,
    val backgroundColor: SduiColorRef? = null,
    val gradient: SduiGradient? = null,
    val contentColor: SduiColorRef? = null,
    val cornerRadiusDp: Float? = null,
    val borderWidthDp: Float? = null,
    val borderColor: SduiColorRef? = null,
    val elevationDp: Float? = null,
    val alpha: Float = 1f,
    val horizontalAlignment: String? = null, // start | center | end
    val verticalAlignment: String? = null,   // top | center | bottom
)

@Serializable
sealed interface SduiCondition {
    @Serializable @SerialName("always")
    data object Always : SduiCondition

    @Serializable @SerialName("eq")
    data class Eq(val key: String, val value: String) : SduiCondition

    @Serializable @SerialName("neq")
    data class Neq(val key: String, val value: String) : SduiCondition

    @Serializable @SerialName("in")
    data class In(val key: String, val values: List<String>) : SduiCondition

    @Serializable @SerialName("gt")
    data class Gt(val key: String, val threshold: Double) : SduiCondition

    @Serializable @SerialName("lt")
    data class Lt(val key: String, val threshold: Double) : SduiCondition

    @Serializable @SerialName("is_blank")
    data class IsBlank(val key: String) : SduiCondition

    @Serializable @SerialName("is_not_blank")
    data class IsNotBlank(val key: String) : SduiCondition

    @Serializable @SerialName("and")
    data class And(val conditions: List<SduiCondition>) : SduiCondition

    @Serializable @SerialName("or")
    data class Or(val conditions: List<SduiCondition>) : SduiCondition

    @Serializable @SerialName("not")
    data class Not(val condition: SduiCondition) : SduiCondition
}

@Serializable
sealed interface SduiAction {
    @Serializable @SerialName("navigate_tab")
    data class NavigateTab(val tabId: String) : SduiAction

    @Serializable @SerialName("open_sheet")
    data class OpenSheet(val sheetId: String) : SduiAction

    @Serializable @SerialName("open_dialog")
    data class OpenDialog(val dialogId: String) : SduiAction

    @Serializable @SerialName("dismiss_overlay")
    data object DismissOverlay : SduiAction

    @Serializable @SerialName("dismiss_banner")
    data class DismissBanner(val bannerKey: String) : SduiAction

    @Serializable @SerialName("copy_text")
    data class CopyText(val bindingKey: String, val toastMessage: String = "Copied") : SduiAction

    @Serializable @SerialName("open_system_settings")
    data class OpenSystemSettings(val target: String) : SduiAction

    @Serializable @SerialName("request_sms_permission")
    data object RequestSmsPermission : SduiAction

    @Serializable @SerialName("toggle_pref")
    data class TogglePref(val prefKey: String) : SduiAction

    @Serializable @SerialName("set_theme_mode")
    data class SetThemeMode(val mode: String) : SduiAction

    @Serializable @SerialName("scan_qr")
    data class ScanQr(val target: String) : SduiAction

    @Serializable @SerialName("upload_qr")
    data object UploadQr : SduiAction

    @Serializable @SerialName("share_qr")
    data object ShareQr : SduiAction

    @Serializable @SerialName("export_transactions")
    data class ExportTransactions(val format: String = "prompt") : SduiAction

    @Serializable @SerialName("clear_local_logs")
    data object ClearLocalLogs : SduiAction

    @Serializable @SerialName("open_onboarding")
    data object OpenOnboarding : SduiAction

    @Serializable @SerialName("open_url")
    data class OpenUrl(val url: String) : SduiAction

    @Serializable @SerialName("sign_out_owner")
    data object SignOutOwner : SduiAction

    @Serializable @SerialName("disconnect_store")
    data object DisconnectStore : SduiAction

    @Serializable @SerialName("clear_shared_feed")
    data object ClearSharedFeed : SduiAction

    @Serializable @SerialName("sync_all_local")
    data object SyncAllLocal : SduiAction

    @Serializable @SerialName("start_app_update")
    data object StartAppUpdate : SduiAction

    @Serializable @SerialName("unlock_biometric")
    data object UnlockBiometric : SduiAction

    @Serializable @SerialName("unlock_pin")
    data object UnlockPin : SduiAction

    @Serializable @SerialName("show_toast")
    data class ShowToast(val message: String) : SduiAction

    @Serializable @SerialName("submit_form")
    data class SubmitForm(val formId: String) : SduiAction

    @Serializable @SerialName("custom")
    data class Custom(val key: String, val payload: Map<String, String> = emptyMap()) : SduiAction
}

@Serializable
data class SduiScreenSchema(
    val screenId: String,
    val title: String = "",
    val scrollable: Boolean = true,
    val backgroundColor: SduiColorRef? = null,
    val root: SduiNode,
)

@Serializable
data class SduiActionTileSpec(
    val id: String,
    val label: String,
    val icon: SduiIconRef,
    val onClick: SduiAction,
    val visibleIf: SduiCondition? = null,
    val roleVisibility: List<String>? = null,
)

@Serializable
data class SduiSegmentOption(
    val value: String,
    val label: String,
    val icon: SduiIconRef? = null,
)

@Serializable
data class SduiChipOption(
    val value: String,
    val label: String,
)

@Serializable
data class SduiPresetChip(
    val value: String,
    val label: String,
)

@Serializable
data class SduiPermissionItemSpec(
    val key: String,
    val title: String,
    val description: String,
    val actionTarget: String,
    val actionLabel: String = "Allow",
    val icon: SduiIconRef? = null,
)

@Serializable
sealed interface SduiNode {
    val id: String
    val style: SduiModifierStyle
    val visibleIf: SduiCondition?
    val enabledIf: SduiCondition?
    val roleVisibility: List<String>?

    @Serializable @SerialName("column")
    data class ColumnNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val spacingDp: Float = 0f,
        val children: List<SduiNode> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("row")
    data class RowNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val spacingDp: Float = 0f,
        val children: List<SduiNode> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("box")
    data class BoxNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val children: List<SduiNode> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("flow_row")
    data class FlowRowNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val horizontalSpacingDp: Float = 8f,
        val verticalSpacingDp: Float = 8f,
        val children: List<SduiNode> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("card")
    data class CardNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val variant: String = "outlined",
        val spacingDp: Float = 0f,
        val onClick: SduiAction? = null,
        val children: List<SduiNode> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("collapsible_section")
    data class CollapsibleSectionNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String,
        val initiallyExpanded: Boolean = true,
        val expandIcon: SduiIconRef? = null,
        val children: List<SduiNode> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("spacer")
    data class SpacerNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val sizeDp: Float = 12f,
    ) : SduiNode

    @Serializable @SerialName("divider")
    data class DividerNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val thicknessDp: Float = 1f,
        val color: SduiColorRef? = null,
    ) : SduiNode

    @Serializable @SerialName("text")
    data class TextNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val text: String,
        val textToken: String = "bodyMd",
        val color: SduiColorRef? = null,
        val maxLines: Int? = null,
        val textAlign: String = "start",
        val tabularNums: Boolean = false,
        val fontSizeOverrideSp: Float? = null,
        val fontWeightOverride: Int? = null,
    ) : SduiNode

    @Serializable @SerialName("vector_icon")
    data class VectorIconNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val icon: SduiIconRef,
        val contentDescription: String? = null,
    ) : SduiNode

    @Serializable @SerialName("badge")
    data class BadgeNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val text: String,
        val showDot: Boolean = false,
        val dotColor: SduiColorRef? = null,
        val backgroundColor: SduiColorRef? = null,
        val textColor: SduiColorRef? = null,
    ) : SduiNode

    @Serializable @SerialName("metric_stat")
    data class MetricStatNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val valueText: String,
        val labelText: String,
        val trailingBadgeText: String? = null,
        val valueToken: String = "displayLgMobile",
        val valueColor: SduiColorRef? = null,
        val labelColor: SduiColorRef? = null,
    ) : SduiNode

    @Serializable @SerialName("key_value_row")
    data class KeyValueRowNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val label: String,
        val value: String,
        val leadingIcon: SduiIconRef? = null,
        val trailingIcon: SduiIconRef? = null,
        val onTrailingClick: SduiAction? = null,
        val valueToken: String = "labelLg",
        val valueColor: SduiColorRef? = null,
    ) : SduiNode

    @Serializable @SerialName("banner")
    data class BannerNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val variant: String = "info",
        val title: String,
        val subtitle: String? = null,
        val icon: SduiIconRef? = null,
        val actionLabel: String? = null,
        val onAction: SduiAction? = null,
        val dismissible: Boolean = false,
        val dismissKey: String? = null,
        val showProgressBinding: String? = null,
        val onClick: SduiAction? = null,
    ) : SduiNode

    @Serializable @SerialName("empty_state")
    data class EmptyStateNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val icon: SduiIconRef? = null,
        val title: String,
        val body: String,
        val actionLabel: String? = null,
        val onAction: SduiAction? = null,
    ) : SduiNode

    @Serializable @SerialName("progress_bar")
    data class ProgressBarNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val progressBinding: String? = null,
        val indeterminate: Boolean = false,
        val indicatorColor: SduiColorRef? = null,
        val trackColor: SduiColorRef? = null,
    ) : SduiNode

    @Serializable @SerialName("qr_image")
    data class QrImageNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val bindingKey: String = "collect.qr",
        val sizeDp: Float = 240f,
        val showUpiIdBelow: Boolean = true,
        val upiIdBinding: String = "qr.upiId",
        val emptyHint: String = "",
        val emptyIcon: SduiIconRef? = null,
        val onClick: SduiAction? = null,
    ) : SduiNode

    @Serializable @SerialName("skeleton_list")
    data class SkeletonListNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val count: Int = 5,
        val variant: String = "recent",
    ) : SduiNode

    @Serializable @SerialName("button")
    data class ButtonNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val text: String,
        val variant: String = "filled",
        val leadingIcon: SduiIconRef? = null,
        val trailingIcon: SduiIconRef? = null,
        val cornerRadiusDp: Float? = null,
        val fullWidth: Boolean = true,
        val onClick: SduiAction,
    ) : SduiNode

    @Serializable @SerialName("icon_button")
    data class IconButtonNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val icon: SduiIconRef,
        val contentDescription: String = "",
        val onClick: SduiAction,
    ) : SduiNode

    @Serializable @SerialName("quick_action_grid")
    data class QuickActionGridNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String = "Quick actions",
        val columns: Int = 4,
        val tiles: List<SduiActionTileSpec> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("action_tile")
    data class ActionTileNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val label: String,
        val icon: SduiIconRef,
        val onClick: SduiAction,
    ) : SduiNode

    @Serializable @SerialName("clickable_row")
    data class ClickableRowNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String,
        val subtitle: String? = null,
        val leadingIcon: SduiIconRef? = null,
        val trailingIcon: SduiIconRef? = null,
        val trailingText: String? = null,
        val destructive: Boolean = false,
        val onClick: SduiAction,
    ) : SduiNode

    @Serializable @SerialName("text_field")
    data class TextFieldNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val fieldKey: String,
        val label: String,
        val placeholder: String = "",
        val helperText: String? = null,
        val prefixText: String? = null,
        val inputType: String = "text",
        val maxLength: Int = 120,
        val leadingIcon: SduiIconRef? = null,
        val errorBinding: String? = null,
    ) : SduiNode

    @Serializable @SerialName("switch_row")
    data class SwitchRowNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String,
        val subtitle: String? = null,
        val checkedBinding: String,
        val prefKey: String,
        val leadingIcon: SduiIconRef? = null,
    ) : SduiNode

    @Serializable @SerialName("segmented_control")
    data class SegmentedControlNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val selectedBinding: String,
        val actionType: String = "set_theme_mode",
        val options: List<SduiSegmentOption> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("chip_group")
    data class ChipGroupNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val selectedBinding: String,
        val optionsBinding: String? = null,
        val staticOptions: List<SduiChipOption> = emptyList(),
        val targetField: String,
    ) : SduiNode

    @Serializable @SerialName("preset_chips")
    data class PresetChipsNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val fieldKey: String,
        val presets: List<SduiPresetChip> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("recent_payments_composite")
    data class RecentPaymentsCompositeNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String = "Recent payments",
        val seeAllText: String = "See all",
        val seeAllIcon: SduiIconRef? = null,
        val emptyText: String = "Incoming payments will appear here",
        val maxItems: Int = 5,
        val skeletonCount: Int = 5,
        val showDeviceBadge: Boolean = false,
        val showUtrBadge: Boolean = false,
        val itemIcon: SduiIconRef? = null,
    ) : SduiNode

    @Serializable @SerialName("transaction_feed_composite")
    data class TransactionFeedCompositeNode(
        override val id: String,
        val part: String = "all",
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String = "Activity",
        val searchPlaceholder: String = "Search name, UTR, amount…",
        val searchIcon: SduiIconRef? = null,
        val filterIcon: SduiIconRef? = null,
        val clearIcon: SduiIconRef? = null,
        val showSearchToggle: Boolean = true,
        val showFilterButton: Boolean = true,
        val emptyTitle: String = "No payments yet",
        val emptyBody: String = "Payments captured from UPI alerts and bank SMS appear here automatically.",
        val emptyIcon: SduiIconRef? = null,
        val filteredEmptyTitle: String = "No matching payments",
        val filteredEmptyBody: String = "Try clearing your search or choosing another date or device filter.",
        val skeletonCount: Int = 5,
        val showUtrInRow: Boolean = true,
        val showDeviceInRow: Boolean = false,
        val showStatusInRow: Boolean = true,
        val rowIcon: SduiIconRef? = null,
    ) : SduiNode

    @Serializable @SerialName("qr_collector_composite")
    data class QrCollectorCompositeNode(
        override val id: String,
        val part: String = "all",
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val headerTitle: String = "Collect payment",
        val headerSubtitle: String = "Show this QR code for any UPI app to scan and pay",
        val editButtonLabel: String = "Edit",
        val editIcon: SduiIconRef? = null,
        val setupTitle: String = "Set up your UPI profile",
        val setupDesc: String = "Add your UPI ID and name, or import an existing QR code.",
        val manualSetupLabel: String = "Enter UPI details",
        val scanQrLabel: String = "Scan QR",
        val uploadQrLabel: String = "Upload QR",
        val setAmountLabel: String = "Set amount",
        val shareQrLabel: String = "Share QR",
        val disclaimerText: String = "Payment capture relies on incoming UPI alerts and bank SMS.",
        val qrBoxSizeDp: Float = 256f,
        val showUpiIdInsideBox: Boolean = true,
        val scanIcon: SduiIconRef? = null,
        val uploadIcon: SduiIconRef? = null,
        val amountIcon: SduiIconRef? = null,
        val shareIcon: SduiIconRef? = null,
        val emptyQrIcon: SduiIconRef? = null,
    ) : SduiNode

    @Serializable @SerialName("devices_composite")
    data class DevicesCompositeNode(
        override val id: String,
        val part: String = "all",
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val headerTitle: String = "Devices",
        val pairButtonLabel: String = "Pair",
        val pairIcon: SduiIconRef? = null,
        val thisDeviceSectionTitle: String = "This device",
        val authorizedDevicesTitle: String = "Connected devices",
        val emptyDevicesText: String = "No other devices connected yet. Tap Pair to add a store counter.",
        val ownerSignedOutTitle: String = "Admin cloud sync",
        val ownerSignedOutDesc: String = "Sign in as Admin to sync payments across counter phones.",
        val manageStoreLabel: String = "Manage store",
        val manageConnectionLabel: String = "Manage connection",
        val ownerActionConnectLabel: String = "Sign in",
        val ownerActionSignOutLabel: String = "Sign out",
        val disconnectStoreLabel: String = "Disconnect",
        val autoPublishLabel: String = "Auto-publish to team",
        val autoPublishDesc: String = "Send captured payments to connected store devices.",
        val clearFeedLabel: String = "Clear shared feed",
        val clearFeedDesc: String = "Remove synced transactions from connected team phones.",
        val showModelCode: Boolean = true,
        val showLastActive: Boolean = true,
        val deviceIcon: SduiIconRef? = null,
        val cloudIcon: SduiIconRef? = null,
        val deleteIcon: SduiIconRef? = null,
        val moreIcon: SduiIconRef? = null,
    ) : SduiNode

    @Serializable @SerialName("permissions_checklist_composite")
    data class PermissionsChecklistCompositeNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String? = null,
        val grantedIcon: SduiIconRef? = null,
        val missingIcon: SduiIconRef? = null,
        val grantedBadgeText: String = "Allowed",
        val items: List<SduiPermissionItemSpec> = emptyList(),
    ) : SduiNode

    @Serializable @SerialName("biometric_lock_composite")
    data class BiometricLockCompositeNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val title: String = "PayHook Locked",
        val subtitle: String = "Verify identity to view captured payment records",
        val fingerprintIcon: SduiIconRef? = null,
        val faceIcon: SduiIconRef? = null,
        val pinIcon: SduiIconRef? = null,
        val unlockButtonText: String = "Unlock",
        val unlockFaceButtonText: String = "Unlock with Face",
        val unlockBiometricButtonText: String = "Unlock with Biometrics",
        val unlockPinButtonText: String = "Use Device PIN / Pattern",
        val footerDefaultNote: String = "Protected by device security",
        val footerFaceUnavailableNote: String = "Face unlock unavailable — use fingerprint or PIN",
        val ringSizeDp: Float = 136f,
    ) : SduiNode

    @Serializable @SerialName("onboarding_step_composite")
    data class OnboardingStepCompositeNode(
        override val id: String,
        override val style: SduiModifierStyle = SduiModifierStyle(),
        override val visibleIf: SduiCondition? = null,
        override val enabledIf: SduiCondition? = null,
        override val roleVisibility: List<String>? = null,
        val choice: String? = null,
        val stepType: String,
        val title: String,
        val subtitle: String,
        val adminCardTitle: String = "Admin",
        val adminCardDesc: String = "Manage store payments, connect phones and invite team members.",
        val adminCardIcon: SduiIconRef? = null,
        val teamCardTitle: String = "Team",
        val teamCardDesc: String = "Join an existing store with an invitation or reconnect your account.",
        val teamCardIcon: SduiIconRef? = null,
        val primaryButtonText: String = "Continue",
        val secondaryButtonText: String? = null,
        val footerNote: String? = null,
        val chevronIcon: SduiIconRef? = null,
        val qrScannerIcon: SduiIconRef? = null,
    ) : SduiNode
}
