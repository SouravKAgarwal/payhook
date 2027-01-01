import { z } from "zod";
import { withLayers, type ComponentLayer } from "./componentLayers";

export const CURRENT_SCHEMA_VERSION = 1;

export const SCREEN_IDS = [
  "tab_home",
  "tab_activity",
  "tab_collect",
  "tab_devices",
  "tab_settings",
  "onboarding_role",
  "onboarding_admin_auth",
  "onboarding_team_pair",
  "onboarding_permissions",
  "lock_overlay",
  "sheet_transaction_detail",
  "sheet_activity_filters",
  "sheet_pairing_drawer",
  "dialog_merchant_profile",
  "dialog_set_amount",
  "dialog_qr_preview_fullscreen",
  "dialog_capture_permissions",
  "dialog_export_transactions",
  "dialog_confirmations",
] as const;

export type SduiScreenId = (typeof SCREEN_IDS)[number];

export interface ScreenMeta {
  id: SduiScreenId;
  label: string;
  category: "Main Tabs" | "Onboarding & Lock" | "Sheets" | "Dialogs";
  description: string;
}

export const SCREEN_META: ScreenMeta[] = [
  { id: "tab_home", label: "Home", category: "Main Tabs", description: "Hero KPI card, alerts, quick actions & recent payments" },
  { id: "tab_activity", label: "Activity", category: "Main Tabs", description: "Searchable payment ledger, filters & date groups" },
  { id: "tab_collect", label: "Collect QR", category: "Main Tabs", description: "Merchant UPI QR card, amount setup & share tools" },
  { id: "tab_devices", label: "Devices", category: "Main Tabs", description: "This device & connected counter phones manager" },
  { id: "tab_settings", label: "Settings", category: "Main Tabs", description: "Capture rules, biometric lock, appearance & backups" },
  { id: "onboarding_role", label: "1. Role Picker", category: "Onboarding & Lock", description: "Admin vs Team vs Standalone selection" },
  { id: "onboarding_admin_auth", label: "2. Admin Auth", category: "Onboarding & Lock", description: "Create store or sign in as store admin" },
  { id: "onboarding_team_pair", label: "3. Team Pair", category: "Onboarding & Lock", description: "Enter pairing code or scan QR to join store" },
  { id: "onboarding_permissions", label: "4. Permissions", category: "Onboarding & Lock", description: "Notification, SMS & battery setup checklist" },
  { id: "lock_overlay", label: "Biometric Lock", category: "Onboarding & Lock", description: "Privacy lock screen (Face / Fingerprint / PIN)" },
  { id: "sheet_transaction_detail", label: "Transaction Detail", category: "Sheets", description: "Bottom sheet for UTR copy, status & deletion" },
  { id: "sheet_activity_filters", label: "Activity Filters", category: "Sheets", description: "Date range & device source filter sheet" },
  { id: "sheet_pairing_drawer", label: "Pairing Drawer", category: "Sheets", description: "Generate Team code/QR for new store counter" },
  { id: "dialog_merchant_profile", label: "Merchant Profile", category: "Dialogs", description: "Edit UPI ID & Merchant display name" },
  { id: "dialog_set_amount", label: "Set QR Amount", category: "Dialogs", description: "Amount presets & custom note for QR code" },
  { id: "dialog_qr_preview_fullscreen", label: "Fullscreen QR", category: "Dialogs", description: "High-contrast payment standee overlay" },
  { id: "dialog_capture_permissions", label: "Capture Health", category: "Dialogs", description: "Diagnostics modal for missing listeners" },
  { id: "dialog_export_transactions", label: "Export Ledger", category: "Dialogs", description: "CSV / JSON export options" },
  { id: "dialog_confirmations", label: "Confirmations", category: "Dialogs", description: "Destructive action confirmation templates" },
];

export const COLOR_TOKENS = [
  "primary",
  "onPrimary",
  "primaryContainer",
  "onPrimaryContainer",
  "secondary",
  "onSecondary",
  "secondaryContainer",
  "onSecondaryContainer",
  "tertiary",
  "onTertiary",
  "tertiaryContainer",
  "onTertiaryContainer",
  "surface",
  "surfaceContainerLowest",
  "surfaceContainerLow",
  "surfaceContainer",
  "surfaceContainerHigh",
  "surfaceContainerHighest",
  "surfaceVariant",
  "onSurface",
  "onSurfaceVariant",
  "outline",
  "outlineVariant",
  "inverseSurface",
  "inverseOnSurface",
  "inversePrimary",
  "error",
  "onError",
  "errorContainer",
  "onErrorContainer",
  "heroDivider",
  "qaTileBg",
  "qaTileStroke",
  "qaTileIcon",
  "statusSentBg",
  "statusSentText",
  "statusPendingBg",
  "statusPendingText",
  "statusFailedBg",
  "statusFailedText",
  "statusErrorText",
  "statusOk",
  "statusWarn",
  "creditAmount",
  "shimmerPlaceholder",
  "qrDialogBackground",
  "qrDialogText",
  "qrDialogCardText",
] as const;

export type ColorTokenName = (typeof COLOR_TOKENS)[number];

export const TYPOGRAPHY_TOKENS = [
  "displayLgMobile",
  "headlineLg",
  "headlineMd",
  "headerBrand",
  "titleLg",
  "titleMd",
  "bodyLg",
  "bodyMd",
  "labelLg",
  "labelMd",
  "labelSm",
  "labelSmBold",
  "monoMd",
  "monoSm",
] as const;

export type TypographyTokenName = (typeof TYPOGRAPHY_TOKENS)[number];

export const ROLES = ["ADMIN", "RELAY", "VIEWER", "STANDALONE"] as const;
export type AppRole = (typeof ROLES)[number];

export interface SduiColorRef {
  token?: string | null;
  lightHex?: string | null;
  darkHex?: string | null;
  alpha?: number;
}

export const SduiColorRefSchema: z.ZodType<SduiColorRef> = z.object({
  token: z.string().nullable().optional(),
  lightHex: z.string().nullable().optional(),
  darkHex: z.string().nullable().optional(),
  alpha: z.number().min(0).max(1).optional().default(1),
});

export interface SduiGradient {
  colors: SduiColorRef[];
  angleDeg?: number;
}

export const SduiGradientSchema: z.ZodType<SduiGradient> = z.object({
  colors: z.array(SduiColorRefSchema).default([]),
  angleDeg: z.number().optional().default(135),
});

const hexString = z.string().regex(/^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$/, "Must be #RRGGBB or #AARRGGBB");

export type SduiColorPalette = Record<ColorTokenName, string>;

export const SduiColorPaletteSchema: z.ZodType<SduiColorPalette> = z.object({
  primary: hexString.default("#059669"),
  onPrimary: hexString.default("#FFFFFF"),
  primaryContainer: hexString.default("#D1FAE5"),
  onPrimaryContainer: hexString.default("#064E3B"),
  secondary: hexString.default("#1E293B"),
  onSecondary: hexString.default("#FFFFFF"),
  secondaryContainer: hexString.default("#E4E7EC"),
  onSecondaryContainer: hexString.default("#09090B"),
  tertiary: hexString.default("#0F766E"),
  onTertiary: hexString.default("#FFFFFF"),
  tertiaryContainer: hexString.default("#CCFBF1"),
  onTertiaryContainer: hexString.default("#134E4A"),
  surface: hexString.default("#F6F7F9"),
  surfaceContainerLowest: hexString.default("#FFFFFF"),
  surfaceContainerLow: hexString.default("#F0F2F5"),
  surfaceContainer: hexString.default("#E5E7EB"),
  surfaceContainerHigh: hexString.default("#DDE1E6"),
  surfaceContainerHighest: hexString.default("#E5E7EB"),
  surfaceVariant: hexString.default("#EAECEF"),
  onSurface: hexString.default("#09090B"),
  onSurfaceVariant: hexString.default("#52525B"),
  outline: hexString.default("#D4D4D8"),
  outlineVariant: hexString.default("#E4E7EC"),
  inverseSurface: hexString.default("#0B1F18"),
  inverseOnSurface: hexString.default("#F8FAFC"),
  inversePrimary: hexString.default("#34D399"),
  error: hexString.default("#DC2626"),
  onError: hexString.default("#FFFFFF"),
  errorContainer: hexString.default("#FEE2E2"),
  onErrorContainer: hexString.default("#7F1D1D"),
  heroDivider: hexString.default("#1E4D39"),
  qaTileBg: hexString.default("#ECFDF5"),
  qaTileStroke: hexString.default("#A7F3D0"),
  qaTileIcon: hexString.default("#059669"),
  statusSentBg: hexString.default("#D1FAE5"),
  statusSentText: hexString.default("#065F46"),
  statusPendingBg: hexString.default("#FEF3C7"),
  statusPendingText: hexString.default("#78350F"),
  statusFailedBg: hexString.default("#FEE2E2"),
  statusFailedText: hexString.default("#991B1B"),
  statusErrorText: hexString.default("#B91C1C"),
  statusOk: hexString.default("#059669"),
  statusWarn: hexString.default("#B45309"),
  creditAmount: hexString.default("#059669"),
  shimmerPlaceholder: hexString.default("#E4E7EC"),
  qrDialogBackground: hexString.default("#F6F7F9"),
  qrDialogText: hexString.default("#09090B"),
  qrDialogCardText: hexString.default("#464B4F"),
});

export interface SduiTextStyleSpec {
  fontFamily: string;
  fontSizeSp: number;
  fontWeight: number;
  lineHeightSp: number;
  letterSpacingEm: number;
  tabularNums?: boolean;
}

export const SduiTextStyleSpecSchema: z.ZodType<SduiTextStyleSpec> = z.object({
  fontFamily: z.string().default("instrument_sans"),
  fontSizeSp: z.number().min(8).max(72).default(15),
  fontWeight: z.number().int().min(100).max(900).default(500),
  lineHeightSp: z.number().min(10).max(96).default(22),
  letterSpacingEm: z.number().min(-0.2).max(0.5).default(0),
  tabularNums: z.boolean().optional().default(false),
});

export type SduiTypographyTokens = Record<TypographyTokenName, SduiTextStyleSpec>;

export const SduiTypographyTokensSchema: z.ZodType<SduiTypographyTokens> = z.object({
  displayLgMobile: SduiTextStyleSpecSchema,
  headlineLg: SduiTextStyleSpecSchema,
  headlineMd: SduiTextStyleSpecSchema,
  headerBrand: SduiTextStyleSpecSchema,
  titleLg: SduiTextStyleSpecSchema,
  titleMd: SduiTextStyleSpecSchema,
  bodyLg: SduiTextStyleSpecSchema,
  bodyMd: SduiTextStyleSpecSchema,
  labelLg: SduiTextStyleSpecSchema,
  labelMd: SduiTextStyleSpecSchema,
  labelSm: SduiTextStyleSpecSchema,
  labelSmBold: SduiTextStyleSpecSchema,
  monoMd: SduiTextStyleSpecSchema,
  monoSm: SduiTextStyleSpecSchema,
});

export interface SduiDimensionTokens {
  contentMaxWidthDp: number;
  lockContentMaxWidthDp: number;
  screenHorizontalPaddingDp: number;
  headerHorizontalPaddingDp: number;
  sectionSpacingDp: number;
  cardCornerRadiusDp: number;
  buttonCornerRadiusDp: number;
  chipCornerRadiusDp: number;
  inputCornerRadiusDp: number;
  sheetTopCornerRadiusDp: number;
  cardElevationDp: number;
  cardStrokeWidthDp: number;
}

export const SduiDimensionTokensSchema: z.ZodType<SduiDimensionTokens> = z.object({
  contentMaxWidthDp: z.number().min(280).max(1400).default(640),
  lockContentMaxWidthDp: z.number().min(240).max(800).default(440),
  screenHorizontalPaddingDp: z.number().min(0).max(64).default(16),
  headerHorizontalPaddingDp: z.number().min(0).max(64).default(16),
  sectionSpacingDp: z.number().min(0).max(48).default(14),
  cardCornerRadiusDp: z.number().min(0).max(48).default(18),
  buttonCornerRadiusDp: z.number().min(0).max(999).default(999),
  chipCornerRadiusDp: z.number().min(0).max(48).default(10),
  inputCornerRadiusDp: z.number().min(0).max(48).default(12),
  sheetTopCornerRadiusDp: z.number().min(0).max(48).default(28),
  cardElevationDp: z.number().min(0).max(24).default(0),
  cardStrokeWidthDp: z.number().min(0).max(8).default(1),
});

export interface SduiThemeConfig {
  lightColors: SduiColorPalette;
  darkColors: SduiColorPalette;
  typography: SduiTypographyTokens;
  dimensions: SduiDimensionTokens;
}

export const SduiThemeConfigSchema: z.ZodType<SduiThemeConfig> = z.object({
  lightColors: SduiColorPaletteSchema,
  darkColors: SduiColorPaletteSchema,
  typography: SduiTypographyTokensSchema,
  dimensions: SduiDimensionTokensSchema,
});

export interface SduiVectorPath {
  pathData: string;
  fillColor?: SduiColorRef | null;
  fillAlpha?: number;
  fillType?: "nonZero" | "evenOdd";
  strokeColor?: SduiColorRef | null;
  strokeWidth?: number;
  strokeAlpha?: number;
  strokeCap?: string;
  strokeJoin?: string;
}

export const SduiVectorPathSchema: z.ZodType<SduiVectorPath> = z.object({
  pathData: z.string().min(1),
  fillColor: SduiColorRefSchema.nullable().optional(),
  fillAlpha: z.number().min(0).max(1).optional().default(1),
  fillType: z.enum(["nonZero", "evenOdd"]).optional().default("nonZero"),
  strokeColor: SduiColorRefSchema.nullable().optional(),
  strokeWidth: z.number().min(0).optional().default(0),
  strokeAlpha: z.number().min(0).max(1).optional().default(1),
  strokeCap: z.string().optional().default("butt"),
  strokeJoin: z.string().optional().default("miter"),
});

export interface SduiVectorGroup {
  name?: string;
  translateX?: number;
  translateY?: number;
  scaleX?: number;
  scaleY?: number;
  rotation?: number;
  pivotX?: number;
  pivotY?: number;
  paths?: SduiVectorPath[];
  groups?: SduiVectorGroup[];
}

export const SduiVectorGroupSchema: z.ZodType<SduiVectorGroup> = z.lazy(() =>
  z.object({
    name: z.string().optional().default(""),
    translateX: z.number().optional().default(0),
    translateY: z.number().optional().default(0),
    scaleX: z.number().optional().default(1),
    scaleY: z.number().optional().default(1),
    rotation: z.number().optional().default(0),
    pivotX: z.number().optional().default(0),
    pivotY: z.number().optional().default(0),
    paths: z.array(SduiVectorPathSchema).optional().default([]),
    groups: z.array(SduiVectorGroupSchema).optional().default([]),
  }),
);

export interface SduiVectorIcon {
  id: string;
  label?: string;
  category?: string;
  viewportWidth: number;
  viewportHeight: number;
  defaultWidthDp?: number;
  defaultHeightDp?: number;
  autoMirrored?: boolean;
  tintMode?: "token" | "fixed" | "multicolor";
  defaultTint?: SduiColorRef | null;
  paths?: SduiVectorPath[];
  groups?: SduiVectorGroup[];
}

export const SduiVectorIconSchema: z.ZodType<SduiVectorIcon> = z
  .object({
    id: z.string().min(1),
    label: z.string().optional().default(""),
    category: z.string().optional().default("general"),
    viewportWidth: z.number().positive(),
    viewportHeight: z.number().positive(),
    defaultWidthDp: z.number().positive().optional().default(24),
    defaultHeightDp: z.number().positive().optional().default(24),
    autoMirrored: z.boolean().optional().default(false),
    tintMode: z.enum(["token", "fixed", "multicolor"]).optional().default("token"),
    defaultTint: SduiColorRefSchema.nullable().optional(),
    paths: z.array(SduiVectorPathSchema).optional().default([]),
    groups: z.array(SduiVectorGroupSchema).optional().default([]),
  })
  .refine((icon) => (icon.paths?.length ?? 0) > 0 || (icon.groups?.length ?? 0) > 0, {
    message: "Vector icon must contain at least one path or group",
  });

export interface SduiIconBadgeStyle {
  shape?: "none" | "circle" | "squircle" | "rounded" | string;
  containerSizeDp?: number;
  cornerRadiusDp?: number;
  backgroundColor?: SduiColorRef | null;
  borderColor?: SduiColorRef | null;
  borderWidthDp?: number;
}

export const SduiIconBadgeStyleSchema: z.ZodType<SduiIconBadgeStyle> = z.object({
  shape: z.string().optional().default("none"),
  containerSizeDp: z.number().min(8).max(160).optional().default(40),
  cornerRadiusDp: z.number().min(0).max(80).optional().default(12),
  backgroundColor: SduiColorRefSchema.nullable().optional(),
  borderColor: SduiColorRefSchema.nullable().optional(),
  borderWidthDp: z.number().min(0).max(8).optional().default(0),
});

export interface SduiIconRef {
  iconId?: string | null;
  customVector?: SduiVectorIcon | null;
  sizeDp?: number | null;
  tint?: SduiColorRef | null;
  badge?: SduiIconBadgeStyle | null;
}

export const SduiIconRefSchema: z.ZodType<SduiIconRef> = z.object({
  iconId: z.string().nullable().optional(),
  customVector: SduiVectorIconSchema.nullable().optional(),
  sizeDp: z.number().min(8).max(256).nullable().optional(),
  tint: SduiColorRefSchema.nullable().optional(),
  badge: SduiIconBadgeStyleSchema.nullable().optional(),
});

export type SduiCondition =
  | { type: "always" }
  | { type: "eq"; key: string; value: string }
  | { type: "neq"; key: string; value: string }
  | { type: "in"; key: string; values: string[] }
  | { type: "gt"; key: string; threshold: number }
  | { type: "lt"; key: string; threshold: number }
  | { type: "is_blank"; key: string }
  | { type: "is_not_blank"; key: string }
  | { type: "and"; conditions: SduiCondition[] }
  | { type: "or"; conditions: SduiCondition[] }
  | { type: "not"; condition: SduiCondition };

export const SduiConditionSchema: z.ZodType<SduiCondition> = z.lazy(() =>
  z.discriminatedUnion("type", [
    z.object({ type: z.literal("always") }),
    z.object({ type: z.literal("eq"), key: z.string(), value: z.string() }),
    z.object({ type: z.literal("neq"), key: z.string(), value: z.string() }),
    z.object({ type: z.literal("in"), key: z.string(), values: z.array(z.string()) }),
    z.object({ type: z.literal("gt"), key: z.string(), threshold: z.number() }),
    z.object({ type: z.literal("lt"), key: z.string(), threshold: z.number() }),
    z.object({ type: z.literal("is_blank"), key: z.string() }),
    z.object({ type: z.literal("is_not_blank"), key: z.string() }),
    z.object({ type: z.literal("and"), conditions: z.array(SduiConditionSchema) }),
    z.object({ type: z.literal("or"), conditions: z.array(SduiConditionSchema) }),
    z.object({ type: z.literal("not"), condition: SduiConditionSchema }),
  ]),
);

const SafeHttpsUrlSchema = z
  .string()
  .refine((raw) => {
    try {
      const url = new URL(raw.trim());
      return url.protocol === "https:" && Boolean(url.hostname) && !url.username && !url.password;
    } catch {
      return false;
    }
  }, "open_url must be a clean https:// URL without embedded credentials");

export type SduiAction =
  | { type: "navigate_tab"; tabId: string }
  | { type: "open_sheet"; sheetId: string }
  | { type: "open_dialog"; dialogId: string }
  | { type: "dismiss_overlay" }
  | { type: "dismiss_banner"; bannerKey: string }
  | { type: "copy_text"; bindingKey: string; toastMessage?: string }
  | { type: "open_system_settings"; target: string }
  | { type: "request_sms_permission" }
  | { type: "toggle_pref"; prefKey: string }
  | { type: "set_theme_mode"; mode: string }
  | { type: "scan_qr"; target: string }
  | { type: "upload_qr" }
  | { type: "share_qr" }
  | { type: "export_transactions"; format?: string }
  | { type: "clear_local_logs" }
  | { type: "open_onboarding" }
  | { type: "open_url"; url: string }
  | { type: "sign_out_owner" }
  | { type: "disconnect_store" }
  | { type: "clear_shared_feed" }
  | { type: "sync_all_local" }
  | { type: "start_app_update" }
  | { type: "unlock_biometric" }
  | { type: "unlock_pin" }
  | { type: "show_toast"; message: string }
  | { type: "submit_form"; formId: string }
  | { type: "custom"; key: string; payload?: Record<string, string> };

export const SduiActionSchema: z.ZodType<SduiAction> = z.discriminatedUnion("type", [
  z.object({ type: z.literal("navigate_tab"), tabId: z.string() }),
  z.object({ type: z.literal("open_sheet"), sheetId: z.string() }),
  z.object({ type: z.literal("open_dialog"), dialogId: z.string() }),
  z.object({ type: z.literal("dismiss_overlay") }),
  z.object({ type: z.literal("dismiss_banner"), bannerKey: z.string() }),
  z.object({ type: z.literal("copy_text"), bindingKey: z.string(), toastMessage: z.string().optional().default("Copied") }),
  z.object({ type: z.literal("open_system_settings"), target: z.string() }),
  z.object({ type: z.literal("request_sms_permission") }),
  z.object({ type: z.literal("toggle_pref"), prefKey: z.string() }),
  z.object({ type: z.literal("set_theme_mode"), mode: z.string() }),
  z.object({ type: z.literal("scan_qr"), target: z.string() }),
  z.object({ type: z.literal("upload_qr") }),
  z.object({ type: z.literal("share_qr") }),
  z.object({ type: z.literal("export_transactions"), format: z.string().optional().default("prompt") }),
  z.object({ type: z.literal("clear_local_logs") }),
  z.object({ type: z.literal("open_onboarding") }),
  z.object({ type: z.literal("open_url"), url: SafeHttpsUrlSchema }),
  z.object({ type: z.literal("sign_out_owner") }),
  z.object({ type: z.literal("disconnect_store") }),
  z.object({ type: z.literal("clear_shared_feed") }),
  z.object({ type: z.literal("sync_all_local") }),
  z.object({ type: z.literal("start_app_update") }),
  z.object({ type: z.literal("unlock_biometric") }),
  z.object({ type: z.literal("unlock_pin") }),
  z.object({ type: z.literal("show_toast"), message: z.string() }),
  z.object({ type: z.literal("submit_form"), formId: z.string() }),
  z.object({ type: z.literal("custom"), key: z.string(), payload: z.record(z.string(), z.string()).optional().default({}) }),
]);

export interface SduiModifierStyle {
  widthMode?: "wrap" | "fill" | "fixed" | string;
  widthDp?: number | null;
  heightMode?: "wrap" | "fill" | "fixed" | string;
  heightDp?: number | null;
  minHeightDp?: number | null;
  maxWidthDp?: number | null;
  weight?: number | null;
  paddingStartDp?: number | null;
  paddingTopDp?: number | null;
  paddingEndDp?: number | null;
  paddingBottomDp?: number | null;
  marginStartDp?: number | null;
  marginTopDp?: number | null;
  marginEndDp?: number | null;
  marginBottomDp?: number | null;
  backgroundColor?: SduiColorRef | null;
  gradient?: SduiGradient | null;
  contentColor?: SduiColorRef | null;
  cornerRadiusDp?: number | null;
  borderWidthDp?: number | null;
  borderColor?: SduiColorRef | null;
  elevationDp?: number | null;
  alpha?: number;
  horizontalAlignment?: "start" | "center" | "end" | string | null;
  verticalAlignment?: "top" | "center" | "bottom" | string | null;
}

export const SduiModifierStyleSchema: z.ZodType<SduiModifierStyle> = z.object({
  widthMode: z.string().optional().default("wrap"),
  widthDp: z.number().nullable().optional(),
  heightMode: z.string().optional().default("wrap"),
  heightDp: z.number().nullable().optional(),
  minHeightDp: z.number().nullable().optional(),
  maxWidthDp: z.number().nullable().optional(),
  weight: z.number().nullable().optional(),
  paddingStartDp: z.number().nullable().optional(),
  paddingTopDp: z.number().nullable().optional(),
  paddingEndDp: z.number().nullable().optional(),
  paddingBottomDp: z.number().nullable().optional(),
  marginStartDp: z.number().nullable().optional(),
  marginTopDp: z.number().nullable().optional(),
  marginEndDp: z.number().nullable().optional(),
  marginBottomDp: z.number().nullable().optional(),
  backgroundColor: SduiColorRefSchema.nullable().optional(),
  gradient: SduiGradientSchema.nullable().optional(),
  contentColor: SduiColorRefSchema.nullable().optional(),
  cornerRadiusDp: z.number().nullable().optional(),
  borderWidthDp: z.number().nullable().optional(),
  borderColor: SduiColorRefSchema.nullable().optional(),
  elevationDp: z.number().nullable().optional(),
  alpha: z.number().min(0).max(1).optional().default(1),
  horizontalAlignment: z.string().nullable().optional(),
  verticalAlignment: z.string().nullable().optional(),
});

export interface SduiActionTileSpec {
  id: string;
  label: string;
  icon: SduiIconRef;
  onClick: SduiAction;
  visibleIf?: SduiCondition | null;
  roleVisibility?: string[] | null;
}

export interface SduiSegmentOption {
  value: string;
  label: string;
  icon?: SduiIconRef | null;
}

export interface SduiChipOption {
  value: string;
  label: string;
}

export interface SduiPresetChip {
  value: string;
  label: string;
}

export interface SduiPermissionItemSpec {
  key: string;
  title: string;
  description: string;
  actionTarget: string;
  actionLabel?: string;
  icon?: SduiIconRef | null;
}

export const SduiActionTileSpecSchema = z.object({
  id: z.string().min(1),
  label: z.string(),
  icon: SduiIconRefSchema,
  onClick: SduiActionSchema,
  visibleIf: SduiConditionSchema.nullable().optional(),
  roleVisibility: z.array(z.string()).nullable().optional(),
});

export const SduiSegmentOptionSchema = z.object({
  value: z.string(),
  label: z.string(),
  icon: SduiIconRefSchema.nullable().optional(),
});

export const SduiChipOptionSchema = z.object({
  value: z.string(),
  label: z.string(),
});

export const SduiPresetChipSchema = z.object({
  value: z.string(),
  label: z.string(),
});

export const SduiPermissionItemSpecSchema = z.object({
  key: z.string(),
  title: z.string(),
  description: z.string(),
  actionTarget: z.string(),
  actionLabel: z.string().optional().default("Allow"),
  icon: SduiIconRefSchema.nullable().optional(),
});

export interface SduiNodeBase {
  componentLayers?: ComponentLayer[];
  id: string;
  style?: SduiModifierStyle;
  visibleIf?: SduiCondition | null;
  enabledIf?: SduiCondition | null;
  roleVisibility?: string[] | null;
}

export type SduiNode =
  | (SduiNodeBase & { type: "column"; spacingDp?: number; children: SduiNode[] })
  | (SduiNodeBase & { type: "row"; spacingDp?: number; children: SduiNode[] })
  | (SduiNodeBase & { type: "box"; children: SduiNode[] })
  | (SduiNodeBase & { type: "flow_row"; horizontalSpacingDp?: number; verticalSpacingDp?: number; children: SduiNode[] })
  | (SduiNodeBase & { type: "card"; variant?: string; spacingDp?: number; onClick?: SduiAction | null; children: SduiNode[] })
  | (SduiNodeBase & { type: "collapsible_section"; title: string; initiallyExpanded?: boolean; expandIcon?: SduiIconRef | null; children: SduiNode[] })
  | (SduiNodeBase & { type: "spacer"; sizeDp?: number })
  | (SduiNodeBase & { type: "divider"; thicknessDp?: number; color?: SduiColorRef | null })
  | (SduiNodeBase & {
      type: "text";
      text: string;
      textToken?: string;
      color?: SduiColorRef | null;
      maxLines?: number | null;
      textAlign?: string;
      tabularNums?: boolean;
      fontSizeOverrideSp?: number | null;
      fontWeightOverride?: number | null;
    })
  | (SduiNodeBase & { type: "vector_icon"; icon: SduiIconRef; contentDescription?: string | null })
  | (SduiNodeBase & { type: "badge"; text: string; showDot?: boolean; dotColor?: SduiColorRef | null; backgroundColor?: SduiColorRef | null; textColor?: SduiColorRef | null })
  | (SduiNodeBase & {
      type: "metric_stat";
      valueText: string;
      labelText: string;
      trailingBadgeText?: string | null;
      valueToken?: string;
      valueColor?: SduiColorRef | null;
      labelColor?: SduiColorRef | null;
    })
  | (SduiNodeBase & {
      type: "key_value_row";
      label: string;
      value: string;
      leadingIcon?: SduiIconRef | null;
      trailingIcon?: SduiIconRef | null;
      onTrailingClick?: SduiAction | null;
      valueToken?: string;
      valueColor?: SduiColorRef | null;
    })
  | (SduiNodeBase & {
      type: "banner";
      variant?: string;
      title: string;
      subtitle?: string | null;
      icon?: SduiIconRef | null;
      actionLabel?: string | null;
      onAction?: SduiAction | null;
      dismissible?: boolean;
      dismissKey?: string | null;
      showProgressBinding?: string | null;
      onClick?: SduiAction | null;
    })
  | (SduiNodeBase & { type: "empty_state"; icon?: SduiIconRef | null; title: string; body: string; actionLabel?: string | null; onAction?: SduiAction | null })
  | (SduiNodeBase & { type: "progress_bar"; progressBinding?: string | null; indeterminate?: boolean; indicatorColor?: SduiColorRef | null; trackColor?: SduiColorRef | null })
  | (SduiNodeBase & {
      type: "qr_image";
      bindingKey?: string;
      sizeDp?: number;
      showUpiIdBelow?: boolean;
      upiIdBinding?: string;
      emptyHint?: string;
      emptyIcon?: SduiIconRef | null;
      onClick?: SduiAction | null;
    })
  | (SduiNodeBase & { type: "skeleton_list"; count?: number; variant?: string })
  | (SduiNodeBase & {
      type: "button";
      text: string;
      variant?: string;
      leadingIcon?: SduiIconRef | null;
      trailingIcon?: SduiIconRef | null;
      cornerRadiusDp?: number | null;
      fullWidth?: boolean;
      onClick: SduiAction;
    })
  | (SduiNodeBase & { type: "icon_button"; icon: SduiIconRef; contentDescription?: string; onClick: SduiAction })
  | (SduiNodeBase & { type: "quick_action_grid"; title?: string; columns?: number; tiles: SduiActionTileSpec[] })
  | (SduiNodeBase & { type: "action_tile"; label: string; icon: SduiIconRef; onClick: SduiAction })
  | (SduiNodeBase & {
      type: "clickable_row";
      title: string;
      subtitle?: string | null;
      leadingIcon?: SduiIconRef | null;
      trailingIcon?: SduiIconRef | null;
      trailingText?: string | null;
      destructive?: boolean;
      onClick: SduiAction;
    })
  | (SduiNodeBase & {
      type: "text_field";
      fieldKey: string;
      label: string;
      placeholder?: string;
      helperText?: string | null;
      prefixText?: string | null;
      inputType?: string;
      maxLength?: number;
      leadingIcon?: SduiIconRef | null;
      errorBinding?: string | null;
    })
  | (SduiNodeBase & {
      type: "switch_row";
      title: string;
      subtitle?: string | null;
      checkedBinding: string;
      prefKey: string;
      leadingIcon?: SduiIconRef | null;
    })
  | (SduiNodeBase & { type: "segmented_control"; selectedBinding: string; actionType?: string; options: SduiSegmentOption[] })
  | (SduiNodeBase & { type: "chip_group"; selectedBinding: string; optionsBinding?: string | null; staticOptions?: SduiChipOption[]; targetField: string })
  | (SduiNodeBase & { type: "preset_chips"; fieldKey: string; presets: SduiPresetChip[] })
  | (SduiNodeBase & {
      type: "recent_payments_composite";
      title?: string;
      seeAllText?: string;
      seeAllIcon?: SduiIconRef | null;
      emptyText?: string;
      maxItems?: number;
      skeletonCount?: number;
      showDeviceBadge?: boolean;
      showUtrBadge?: boolean;
      itemIcon?: SduiIconRef | null;
    })
  | (SduiNodeBase & {
      type: "transaction_feed_composite";
      part?: "all" | "header" | "list";
      title?: string;
      searchPlaceholder?: string;
      searchIcon?: SduiIconRef | null;
      filterIcon?: SduiIconRef | null;
      clearIcon?: SduiIconRef | null;
      showSearchToggle?: boolean;
      showFilterButton?: boolean;
      emptyTitle?: string;
      emptyBody?: string;
      emptyIcon?: SduiIconRef | null;
      filteredEmptyTitle?: string;
      filteredEmptyBody?: string;
      skeletonCount?: number;
      showUtrInRow?: boolean;
      showDeviceInRow?: boolean;
      showStatusInRow?: boolean;
      rowIcon?: SduiIconRef | null;
    })
  | (SduiNodeBase & {
      type: "qr_collector_composite";
      part?: "all" | "header" | "qr" | "actions";
      headerTitle?: string;
      headerSubtitle?: string;
      editButtonLabel?: string;
      editIcon?: SduiIconRef | null;
      setupTitle?: string;
      setupDesc?: string;
      manualSetupLabel?: string;
      scanQrLabel?: string;
      uploadQrLabel?: string;
      setAmountLabel?: string;
      shareQrLabel?: string;
      disclaimerText?: string;
      qrBoxSizeDp?: number;
      showUpiIdInsideBox?: boolean;
      scanIcon?: SduiIconRef | null;
      uploadIcon?: SduiIconRef | null;
      amountIcon?: SduiIconRef | null;
      shareIcon?: SduiIconRef | null;
      emptyQrIcon?: SduiIconRef | null;
    })
  | (SduiNodeBase & {
      type: "devices_composite";
      part?: "all" | "header" | "current" | "team" | "store";
      headerTitle?: string;
      pairButtonLabel?: string;
      pairIcon?: SduiIconRef | null;
      thisDeviceSectionTitle?: string;
      authorizedDevicesTitle?: string;
      emptyDevicesText?: string;
      ownerSignedOutTitle?: string;
      ownerSignedOutDesc?: string;
      manageStoreLabel?: string;
      manageConnectionLabel?: string;
      ownerActionConnectLabel?: string;
      ownerActionSignOutLabel?: string;
      disconnectStoreLabel?: string;
      autoPublishLabel?: string;
      autoPublishDesc?: string;
      clearFeedLabel?: string;
      clearFeedDesc?: string;
      showModelCode?: boolean;
      showLastActive?: boolean;
      deviceIcon?: SduiIconRef | null;
      cloudIcon?: SduiIconRef | null;
      deleteIcon?: SduiIconRef | null;
      moreIcon?: SduiIconRef | null;
    })
  | (SduiNodeBase & {
      type: "permissions_checklist_composite";
      title?: string | null;
      grantedIcon?: SduiIconRef | null;
      missingIcon?: SduiIconRef | null;
      grantedBadgeText?: string;
      items?: SduiPermissionItemSpec[];
    })
  | (SduiNodeBase & {
      type: "biometric_lock_composite";
      title?: string;
      subtitle?: string;
      fingerprintIcon?: SduiIconRef | null;
      faceIcon?: SduiIconRef | null;
      pinIcon?: SduiIconRef | null;
      unlockButtonText?: string;
      unlockFaceButtonText?: string;
      unlockBiometricButtonText?: string;
      unlockPinButtonText?: string;
      footerDefaultNote?: string;
      footerFaceUnavailableNote?: string;
      ringSizeDp?: number;
    })
  | (SduiNodeBase & {
      type: "onboarding_step_composite";
      choice?: "admin" | "team";
      stepType: string;
      title: string;
      subtitle: string;
      adminCardTitle?: string;
      adminCardDesc?: string;
      adminCardIcon?: SduiIconRef | null;
      teamCardTitle?: string;
      teamCardDesc?: string;
      teamCardIcon?: SduiIconRef | null;
      standaloneButtonText?: string;
      primaryButtonText?: string;
      secondaryButtonText?: string | null;
      footerNote?: string | null;
      chevronIcon?: SduiIconRef | null;
      qrScannerIcon?: SduiIconRef | null;
    });

const nodeBaseFields = {
  id: z.string().min(1),
  style: SduiModifierStyleSchema.optional().default({ alpha: 1, heightMode: "wrap", widthMode: "wrap" }),
  visibleIf: SduiConditionSchema.nullable().optional(),
  enabledIf: SduiConditionSchema.nullable().optional(),
  roleVisibility: z.array(z.string()).nullable().optional(),
};

export const SduiNodeSchema: z.ZodType<SduiNode> = z.lazy(() =>
  z.discriminatedUnion("type", [
    z.object({ ...nodeBaseFields, type: z.literal("column"), spacingDp: z.number().optional().default(0), children: z.array(SduiNodeSchema).default([]) }),
    z.object({ ...nodeBaseFields, type: z.literal("row"), spacingDp: z.number().optional().default(0), children: z.array(SduiNodeSchema).default([]) }),
    z.object({ ...nodeBaseFields, type: z.literal("box"), children: z.array(SduiNodeSchema).default([]) }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("flow_row"),
      horizontalSpacingDp: z.number().optional().default(8),
      verticalSpacingDp: z.number().optional().default(8),
      children: z.array(SduiNodeSchema).default([]),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("card"),
      variant: z.string().optional().default("outlined"),
      spacingDp: z.number().optional().default(0),
      onClick: SduiActionSchema.nullable().optional(),
      children: z.array(SduiNodeSchema).default([]),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("collapsible_section"),
      title: z.string(),
      initiallyExpanded: z.boolean().optional().default(true),
      expandIcon: SduiIconRefSchema.nullable().optional(),
      children: z.array(SduiNodeSchema).default([]),
    }),
    z.object({ ...nodeBaseFields, type: z.literal("spacer"), sizeDp: z.number().optional().default(12) }),
    z.object({ ...nodeBaseFields, type: z.literal("divider"), thicknessDp: z.number().optional().default(1), color: SduiColorRefSchema.nullable().optional() }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("text"),
      text: z.string(),
      textToken: z.string().optional().default("bodyMd"),
      color: SduiColorRefSchema.nullable().optional(),
      maxLines: z.number().int().positive().nullable().optional(),
      textAlign: z.string().optional().default("start"),
      tabularNums: z.boolean().optional().default(false),
      fontSizeOverrideSp: z.number().positive().nullable().optional(),
      fontWeightOverride: z.number().int().min(100).max(900).nullable().optional(),
    }),
    z.object({ ...nodeBaseFields, type: z.literal("vector_icon"), icon: SduiIconRefSchema, contentDescription: z.string().nullable().optional() }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("badge"),
      text: z.string(),
      showDot: z.boolean().optional().default(false),
      dotColor: SduiColorRefSchema.nullable().optional(),
      backgroundColor: SduiColorRefSchema.nullable().optional(),
      textColor: SduiColorRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("metric_stat"),
      valueText: z.string(),
      labelText: z.string(),
      trailingBadgeText: z.string().nullable().optional(),
      valueToken: z.string().optional().default("displayLgMobile"),
      valueColor: SduiColorRefSchema.nullable().optional(),
      labelColor: SduiColorRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("key_value_row"),
      label: z.string(),
      value: z.string(),
      leadingIcon: SduiIconRefSchema.nullable().optional(),
      trailingIcon: SduiIconRefSchema.nullable().optional(),
      onTrailingClick: SduiActionSchema.nullable().optional(),
      valueToken: z.string().optional().default("labelLg"),
      valueColor: SduiColorRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("banner"),
      variant: z.string().optional().default("info"),
      title: z.string(),
      subtitle: z.string().nullable().optional(),
      icon: SduiIconRefSchema.nullable().optional(),
      actionLabel: z.string().nullable().optional(),
      onAction: SduiActionSchema.nullable().optional(),
      dismissible: z.boolean().optional().default(false),
      dismissKey: z.string().nullable().optional(),
      showProgressBinding: z.string().nullable().optional(),
      onClick: SduiActionSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("empty_state"),
      icon: SduiIconRefSchema.nullable().optional(),
      title: z.string(),
      body: z.string(),
      actionLabel: z.string().nullable().optional(),
      onAction: SduiActionSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("progress_bar"),
      progressBinding: z.string().nullable().optional(),
      indeterminate: z.boolean().optional().default(false),
      indicatorColor: SduiColorRefSchema.nullable().optional(),
      trackColor: SduiColorRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("qr_image"),
      bindingKey: z.string().optional().default("collect.qr"),
      sizeDp: z.number().optional().default(240),
      showUpiIdBelow: z.boolean().optional().default(true),
      upiIdBinding: z.string().optional().default("qr.upiId"),
      emptyHint: z.string().optional().default(""),
      emptyIcon: SduiIconRefSchema.nullable().optional(),
      onClick: SduiActionSchema.nullable().optional(),
    }),
    z.object({ ...nodeBaseFields, type: z.literal("skeleton_list"), count: z.number().int().min(1).max(20).optional().default(5), variant: z.string().optional().default("recent") }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("button"),
      text: z.string(),
      variant: z.string().optional().default("filled"),
      leadingIcon: SduiIconRefSchema.nullable().optional(),
      trailingIcon: SduiIconRefSchema.nullable().optional(),
      cornerRadiusDp: z.number().nullable().optional(),
      fullWidth: z.boolean().optional().default(true),
      onClick: SduiActionSchema,
    }),
    z.object({ ...nodeBaseFields, type: z.literal("icon_button"), icon: SduiIconRefSchema, contentDescription: z.string().optional().default(""), onClick: SduiActionSchema }),
    z.object({ ...nodeBaseFields, type: z.literal("quick_action_grid"), title: z.string().optional().default("Quick actions"), columns: z.number().int().min(1).max(6).optional().default(4), tiles: z.array(SduiActionTileSpecSchema).default([]) }),
    z.object({ ...nodeBaseFields, type: z.literal("action_tile"), label: z.string(), icon: SduiIconRefSchema, onClick: SduiActionSchema }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("clickable_row"),
      title: z.string(),
      subtitle: z.string().nullable().optional(),
      leadingIcon: SduiIconRefSchema.nullable().optional(),
      trailingIcon: SduiIconRefSchema.nullable().optional(),
      trailingText: z.string().nullable().optional(),
      destructive: z.boolean().optional().default(false),
      onClick: SduiActionSchema,
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("text_field"),
      fieldKey: z.string(),
      label: z.string(),
      placeholder: z.string().optional().default(""),
      helperText: z.string().nullable().optional(),
      prefixText: z.string().nullable().optional(),
      inputType: z.string().optional().default("text"),
      maxLength: z.number().int().positive().optional().default(120),
      leadingIcon: SduiIconRefSchema.nullable().optional(),
      errorBinding: z.string().nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("switch_row"),
      title: z.string(),
      subtitle: z.string().nullable().optional(),
      checkedBinding: z.string(),
      prefKey: z.string(),
      leadingIcon: SduiIconRefSchema.nullable().optional(),
    }),
    z.object({ ...nodeBaseFields, type: z.literal("segmented_control"), selectedBinding: z.string(), actionType: z.string().optional().default("set_theme_mode"), options: z.array(SduiSegmentOptionSchema).default([]) }),
    z.object({ ...nodeBaseFields, type: z.literal("chip_group"), selectedBinding: z.string(), optionsBinding: z.string().nullable().optional(), staticOptions: z.array(SduiChipOptionSchema).optional().default([]), targetField: z.string() }),
    z.object({ ...nodeBaseFields, type: z.literal("preset_chips"), fieldKey: z.string(), presets: z.array(SduiPresetChipSchema).default([]) }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("recent_payments_composite"),
      title: z.string().optional().default("Recent payments"),
      seeAllText: z.string().optional().default("See all"),
      seeAllIcon: SduiIconRefSchema.nullable().optional(),
      emptyText: z.string().optional().default("Incoming payments will appear here"),
      maxItems: z.number().int().min(1).max(30).optional().default(5),
      skeletonCount: z.number().int().min(1).max(20).optional().default(5),
      showDeviceBadge: z.boolean().optional().default(false),
      showUtrBadge: z.boolean().optional().default(false),
      itemIcon: SduiIconRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("transaction_feed_composite"),
      part: z.enum(["all", "header", "list"]).optional(),
      title: z.string().optional().default("Activity"),
      searchPlaceholder: z.string().optional().default("Search name, UTR, amount…"),
      searchIcon: SduiIconRefSchema.nullable().optional(),
      filterIcon: SduiIconRefSchema.nullable().optional(),
      clearIcon: SduiIconRefSchema.nullable().optional(),
      showSearchToggle: z.boolean().optional().default(true),
      showFilterButton: z.boolean().optional().default(true),
      emptyTitle: z.string().optional().default("No payments yet"),
      emptyBody: z.string().optional().default("Payments captured from UPI alerts and bank SMS appear here automatically."),
      emptyIcon: SduiIconRefSchema.nullable().optional(),
      filteredEmptyTitle: z.string().optional().default("No matching payments"),
      filteredEmptyBody: z.string().optional().default("Try clearing your search or choosing another date or device filter."),
      skeletonCount: z.number().int().min(1).max(20).optional().default(5),
      showUtrInRow: z.boolean().optional().default(true),
      showDeviceInRow: z.boolean().optional().default(false),
      showStatusInRow: z.boolean().optional().default(false),
      rowIcon: SduiIconRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("qr_collector_composite"),
      part: z.enum(["all", "header", "qr", "actions"]).optional(),
      headerTitle: z.string().optional().default("Collect payment"),
      headerSubtitle: z.string().optional().default("Show this QR code for any UPI app to scan and pay"),
      editButtonLabel: z.string().optional().default("Edit"),
      editIcon: SduiIconRefSchema.nullable().optional(),
      setupTitle: z.string().optional().default("Set up your UPI profile"),
      setupDesc: z.string().optional().default("Add your UPI ID and name, or import an existing QR code."),
      manualSetupLabel: z.string().optional().default("Enter UPI details"),
      scanQrLabel: z.string().optional().default("Scan QR"),
      uploadQrLabel: z.string().optional().default("Upload QR"),
      setAmountLabel: z.string().optional().default("Set amount"),
      shareQrLabel: z.string().optional().default("Share QR"),
      disclaimerText: z.string().optional().default("Payment capture relies on incoming UPI alerts and bank SMS."),
      qrBoxSizeDp: z.number().min(120).max(400).optional().default(256),
      showUpiIdInsideBox: z.boolean().optional().default(true),
      scanIcon: SduiIconRefSchema.nullable().optional(),
      uploadIcon: SduiIconRefSchema.nullable().optional(),
      amountIcon: SduiIconRefSchema.nullable().optional(),
      shareIcon: SduiIconRefSchema.nullable().optional(),
      emptyQrIcon: SduiIconRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("devices_composite"),
      part: z.enum(["all", "header", "current", "team", "store"]).optional(),
      headerTitle: z.string().optional().default("Devices"),
      pairButtonLabel: z.string().optional().default("Pair"),
      pairIcon: SduiIconRefSchema.nullable().optional(),
      thisDeviceSectionTitle: z.string().optional().default("This device"),
      authorizedDevicesTitle: z.string().optional().default("Connected devices"),
      emptyDevicesText: z.string().optional().default("No other devices connected yet. Tap Pair to add a store counter."),
      ownerSignedOutTitle: z.string().optional().default("Admin cloud sync"),
      ownerSignedOutDesc: z.string().optional().default("Sign in as Admin to sync payments across counter phones."),
      manageStoreLabel: z.string().optional().default("Manage store"),
      manageConnectionLabel: z.string().optional().default("Manage connection"),
      ownerActionConnectLabel: z.string().optional().default("Sign in"),
      ownerActionSignOutLabel: z.string().optional().default("Sign out"),
      disconnectStoreLabel: z.string().optional().default("Disconnect"),
      autoPublishLabel: z.string().optional().default("Auto-publish to team"),
      autoPublishDesc: z.string().optional().default("Send captured payments to connected store devices."),
      clearFeedLabel: z.string().optional().default("Clear shared feed"),
      clearFeedDesc: z.string().optional().default("Remove synced transactions from connected team phones."),
      showModelCode: z.boolean().optional().default(true),
      showLastActive: z.boolean().optional().default(true),
      deviceIcon: SduiIconRefSchema.nullable().optional(),
      cloudIcon: SduiIconRefSchema.nullable().optional(),
      deleteIcon: SduiIconRefSchema.nullable().optional(),
      moreIcon: SduiIconRefSchema.nullable().optional(),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("permissions_checklist_composite"),
      title: z.string().nullable().optional(),
      grantedIcon: SduiIconRefSchema.nullable().optional(),
      missingIcon: SduiIconRefSchema.nullable().optional(),
      grantedBadgeText: z.string().optional().default("Allowed"),
      items: z.array(SduiPermissionItemSpecSchema).optional().default([]),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("biometric_lock_composite"),
      title: z.string().optional().default("PayHook Locked"),
      subtitle: z.string().optional().default("Verify identity to view captured payment records"),
      fingerprintIcon: SduiIconRefSchema.nullable().optional(),
      faceIcon: SduiIconRefSchema.nullable().optional(),
      pinIcon: SduiIconRefSchema.nullable().optional(),
      unlockButtonText: z.string().optional().default("Unlock"),
      unlockFaceButtonText: z.string().optional().default("Unlock with Face"),
      unlockBiometricButtonText: z.string().optional().default("Unlock with Biometrics"),
      unlockPinButtonText: z.string().optional().default("Use Device PIN / Pattern"),
      footerDefaultNote: z.string().optional().default("Protected by device security"),
      footerFaceUnavailableNote: z.string().optional().default("Face unlock unavailable — use fingerprint or PIN"),
      ringSizeDp: z.number().min(80).max(240).optional().default(136),
    }),
    z.object({
      ...nodeBaseFields,
      type: z.literal("onboarding_step_composite"),
      choice: z.enum(["admin", "team"]).optional(),
      stepType: z.string(),
      title: z.string(),
      subtitle: z.string(),
      adminCardTitle: z.string().optional().default("Admin"),
      adminCardDesc: z.string().optional().default("Manage store payments, connect phones and invite team members."),
      adminCardIcon: SduiIconRefSchema.nullable().optional(),
      teamCardTitle: z.string().optional().default("Team"),
      teamCardDesc: z.string().optional().default("Join an existing store with an invitation or reconnect your account."),
      teamCardIcon: SduiIconRefSchema.nullable().optional(),
      standaloneButtonText: z.string().optional().default("Use standalone (this phone only)"),
      primaryButtonText: z.string().optional().default("Continue"),
      secondaryButtonText: z.string().nullable().optional(),
      footerNote: z.string().nullable().optional(),
      chevronIcon: SduiIconRefSchema.nullable().optional(),
      qrScannerIcon: SduiIconRefSchema.nullable().optional(),
    }),
  ]).transform(withLayers),
);

export interface SduiTopBarConfig {
  visible?: boolean;
  showLogo?: boolean;
  logoIcon: SduiIconRef;
  title?: string;
  titleStyle?: string;
  homeOnly?: boolean;
  showQrShortcut?: boolean;
  qrShortcutIcon: SduiIconRef;
  backgroundColor?: SduiColorRef | null;
  showDivider?: boolean;
  dividerColor?: SduiColorRef | null;
}

export const SduiTopBarConfigSchema: z.ZodType<SduiTopBarConfig> = z.object({
  visible: z.boolean().optional().default(true),
  showLogo: z.boolean().optional().default(true),
  logoIcon: SduiIconRefSchema,
  title: z.string().optional().default("PayHook"),
  titleStyle: z.string().optional().default("headerBrand"),
  homeOnly: z.boolean().optional(),
  showQrShortcut: z.boolean().optional().default(true),
  qrShortcutIcon: SduiIconRefSchema,
  backgroundColor: SduiColorRefSchema.nullable().optional(),
  showDivider: z.boolean().optional().default(true),
  dividerColor: SduiColorRefSchema.nullable().optional(),
});

export interface SduiNavTabItem {
  id: string;
  screenId: string;
  label: string;
  selectedIcon: SduiIconRef;
  unselectedIcon: SduiIconRef;
  visibleIf?: SduiCondition | null;
  roleVisibility?: string[] | null;
  raised?: boolean;
  showBadgeDot?: boolean;
}

export const SduiNavTabItemSchema: z.ZodType<SduiNavTabItem> = z.object({
  id: z.string().min(1),
  screenId: z.string().min(1),
  label: z.string(),
  selectedIcon: SduiIconRefSchema,
  unselectedIcon: SduiIconRefSchema,
  visibleIf: SduiConditionSchema.nullable().optional(),
  roleVisibility: z.array(z.string()).nullable().optional(),
  raised: z.boolean().optional(),
  showBadgeDot: z.boolean().optional().default(false),
});

export interface SduiBottomNavConfig {
  visible?: boolean;
  indicatorStyle?: "pill" | "underline" | "none" | string;
  labelVisibility?: "labeled" | "selected" | "unlabeled" | string;
  backgroundColor?: SduiColorRef | null;
  activeColor?: SduiColorRef | null;
  inactiveColor?: SduiColorRef | null;
  indicatorColor?: SduiColorRef | null;
  showDivider?: boolean;
  tabs: SduiNavTabItem[];
}

export const SduiBottomNavConfigSchema: z.ZodType<SduiBottomNavConfig> = z.object({
  visible: z.boolean().optional().default(true),
  indicatorStyle: z.string().optional().default("pill"),
  labelVisibility: z.string().optional().default("labeled"),
  backgroundColor: SduiColorRefSchema.nullable().optional(),
  activeColor: SduiColorRefSchema.nullable().optional(),
  inactiveColor: SduiColorRefSchema.nullable().optional(),
  indicatorColor: SduiColorRefSchema.nullable().optional(),
  showDivider: z.boolean().optional().default(true),
  tabs: z.array(SduiNavTabItemSchema).min(1),
});

export interface SduiNavigationConfig {
  topBar: SduiTopBarConfig;
  bottomNav: SduiBottomNavConfig;
}

export const SduiNavigationConfigSchema: z.ZodType<SduiNavigationConfig> = z.object({
  topBar: SduiTopBarConfigSchema,
  bottomNav: SduiBottomNavConfigSchema,
});

export interface SduiScreenSchema {
  screenId: string;
  title?: string;
  scrollable?: boolean;
  backgroundColor?: SduiColorRef | null;
  root: SduiNode;
}

export const SduiScreenSchemaSchema: z.ZodType<SduiScreenSchema> = z.object({
  screenId: z.string().min(1),
  title: z.string().optional().default(""),
  scrollable: z.boolean().optional().default(true),
  backgroundColor: SduiColorRefSchema.nullable().optional(),
  root: SduiNodeSchema,
});

const NativeLayerSchema = z.object({
  style: SduiModifierStyleSchema.optional(),
  text: z.string().max(1000).optional(),
  fontSizeSp: z.number().min(8).max(96).optional(),
  fontWeight: z.number().int().min(1).max(1000).optional(),
  icon: SduiIconRefSchema.optional(),
});

export type NativeLayer = z.infer<typeof NativeLayerSchema>;

export interface SduiBundle {
  nativeLayers?: Record<string, NativeLayer>;
  schemaVersion: number;
  bundleVersion: number;
  minAppVersionCode: number;
  publishedAt: number;
  publishedBy: string;
  releaseNote: string;
  theme: SduiThemeConfig;
  icons: Record<string, SduiVectorIcon>;
  strings: Record<string, string>;
  navigation: SduiNavigationConfig;
  screens: Record<string, SduiScreenSchema>;
}

export const SduiBundleSchema: z.ZodType<SduiBundle> = z
  .object({
    schemaVersion: z.literal(CURRENT_SCHEMA_VERSION),
    bundleVersion: z.number().int().min(1),
    minAppVersionCode: z.number().int().min(1),
    publishedAt: z.number().min(0),
    publishedBy: z.string().default("developer"),
    releaseNote: z.string().default(""),
    theme: SduiThemeConfigSchema,
    icons: z.record(z.string(), SduiVectorIconSchema),
    strings: z.record(z.string(), z.string()),
    navigation: SduiNavigationConfigSchema,
    screens: z.record(z.string(), SduiScreenSchemaSchema),
    nativeLayers: z.record(z.string().regex(/^[a-zA-Z0-9_:-]+$/), NativeLayerSchema).optional(),
  })
  .superRefine((bundle, ctx) => {
    for (const [key, spec] of Object.entries(bundle.nativeLayers ?? {})) {
      if (/:(recent_payment_row|list_activity_transaction_card)-/.test(key) &&
          spec.text != null && !spec.text.includes("{value}") && !key.endsWith("-tx_status_unmatched")) {
        ctx.addIssue({ code: "custom", path: ["nativeLayers", key, "text"], message: "Keep {value} in live payment fields." });
      }
    }
    const required: SduiScreenId[] = [
      "tab_home",
      "tab_activity",
      "tab_collect",
      "tab_devices",
      "tab_settings",
      "onboarding_role",
      "lock_overlay",
    ];
    for (const req of required) {
      if (!bundle.screens[req]) {
        ctx.addIssue({
          code: z.ZodIssueCode.custom,
          message: `Missing required screen '${req}'`,
          path: ["screens", req],
        });
      }
    }
  });

export type SduiNodeType = SduiNode["type"];

export const NODE_CATALOG: Array<{
  type: SduiNodeType;
  label: string;
  category: "Containers" | "Display" | "Interactive" | "Domain Composites";
  description: string;
  hasChildren?: boolean;
}> = [
  { type: "column", label: "Column", category: "Containers", description: "Vertical layout stack", hasChildren: true },
  { type: "row", label: "Row", category: "Containers", description: "Horizontal layout stack", hasChildren: true },
  { type: "box", label: "Box", category: "Containers", description: "Overlay/aligned container", hasChildren: true },
  { type: "flow_row", label: "Flow Row", category: "Containers", description: "Wrapping chip/pill row", hasChildren: true },
  { type: "card", label: "Card", category: "Containers", description: "Elevated/outlined/hero card", hasChildren: true },
  { type: "collapsible_section", label: "Collapsible Section", category: "Containers", description: "Expandable section group", hasChildren: true },
  { type: "text", label: "Text", category: "Display", description: "Typography-styled text with {{binding}}" },
  { type: "vector_icon", label: "Vector Icon", category: "Display", description: "Server vector icon + badge container" },
  { type: "badge", label: "Badge Pill", category: "Display", description: "Status dot + pill badge" },
  { type: "metric_stat", label: "Metric Stat", category: "Display", description: "Large tabular KPI value & label" },
  { type: "key_value_row", label: "Key-Value Row", category: "Display", description: "Label, value & optional copy action" },
  { type: "banner", label: "Alert Banner", category: "Display", description: "Info/warn/error/update banner with action" },
  { type: "empty_state", label: "Empty State", category: "Display", description: "Icon, headline, body & CTA button" },
  { type: "progress_bar", label: "Progress Bar", category: "Display", description: "Determinate or indeterminate progress" },
  { type: "qr_image", label: "QR Image", category: "Display", description: "Bound merchant UPI QR graphic" },
  { type: "skeleton_list", label: "Skeleton Loader", category: "Display", description: "Animated loading placeholder rows" },
  { type: "spacer", label: "Spacer", category: "Display", description: "Fixed vertical/horizontal gap" },
  { type: "divider", label: "Divider", category: "Display", description: "Thin hairline separator" },
  { type: "button", label: "Button", category: "Interactive", description: "Filled / Tonal / Outlined / Text / Danger CTA" },
  { type: "icon_button", label: "Icon Button", category: "Interactive", description: "Tappable vector icon trigger" },
  { type: "quick_action_grid", label: "Quick Action Grid", category: "Interactive", description: "Multi-column grid of action tiles" },
  { type: "action_tile", label: "Action Tile", category: "Interactive", description: "Single tile with badge icon & label" },
  { type: "clickable_row", label: "Clickable Row", category: "Interactive", description: "Settings/menu navigation list item" },
  { type: "text_field", label: "Text Field", category: "Interactive", description: "Outlined form field with prefix & validation" },
  { type: "switch_row", label: "Switch Row", category: "Interactive", description: "Preference toggle row bound to flag" },
  { type: "segmented_control", label: "Segmented Control", category: "Interactive", description: "Multi-option toggle strip" },
  { type: "chip_group", label: "Chip Group", category: "Interactive", description: "Selectable filter chip row" },
  { type: "preset_chips", label: "Preset Chips", category: "Interactive", description: "Quick amount/input fill chips" },
  { type: "recent_payments_composite", label: "Recent Payments", category: "Domain Composites", description: "Home recent payments feed slot" },
  { type: "transaction_feed_composite", label: "Transaction Feed", category: "Domain Composites", description: "Searchable date-grouped activity ledger" },
  { type: "qr_collector_composite", label: "QR Collector", category: "Domain Composites", description: "Full UPI QR standee & setup studio" },
  { type: "devices_composite", label: "Devices Manager", category: "Domain Composites", description: "Paired counter phones & owner cloud sync" },
  { type: "permissions_checklist_composite", label: "Permissions List", category: "Domain Composites", description: "Live OS permission diagnostic checklist" },
  { type: "biometric_lock_composite", label: "Biometric Lock", category: "Domain Composites", description: "Face / Fingerprint / PIN lock view" },
  { type: "onboarding_step_composite", label: "Onboarding Step", category: "Domain Composites", description: "Native auth/pair/role step host" },
];

export function isContainerNode(node: SduiNode): node is Extract<
  SduiNode,
  { children: SduiNode[] }
> {
  return (
    node.type === "column" ||
    node.type === "row" ||
    node.type === "box" ||
    node.type === "flow_row" ||
    node.type === "card" ||
    node.type === "collapsible_section"
  );
}

export function createDefaultNode(type: SduiNodeType, suffix = Math.random().toString(36).slice(2, 6)): SduiNode {
  const id = `${type}_${suffix}`;
  const base: SduiNodeBase = {
    id,
    style: { widthMode: "fill", heightMode: "wrap", alpha: 1 },
  };
  switch (type) {
    case "column":
      return { ...base, type, spacingDp: 12, children: [] };
    case "row":
      return { ...base, type, spacingDp: 10, children: [] };
    case "box":
      return { ...base, type, children: [] };
    case "flow_row":
      return { ...base, type, horizontalSpacingDp: 8, verticalSpacingDp: 8, children: [] };
    case "card":
      return {
        ...base,
        type,
        variant: "outlined",
        spacingDp: 10,
        style: { ...base.style, paddingStartDp: 16, paddingTopDp: 16, paddingEndDp: 16, paddingBottomDp: 16 },
        children: [],
      };
    case "collapsible_section":
      return { ...base, type, title: "New Section", initiallyExpanded: true, children: [] };
    case "spacer":
      return { id, type, style: { widthMode: "wrap", heightMode: "wrap", alpha: 1 }, sizeDp: 12 };
    case "divider":
      return { ...base, type, thicknessDp: 1 };
    case "text":
      return { ...base, type, text: "Custom text", textToken: "bodyMd", textAlign: "start", tabularNums: false };
    case "vector_icon":
      return {
        id,
        type,
        style: { widthMode: "wrap", heightMode: "wrap", alpha: 1 },
        icon: { iconId: "ic_rupee_circle", sizeDp: 24, tint: { token: "primary" } },
      };
    case "badge":
      return { id, type, style: { widthMode: "wrap", heightMode: "wrap", alpha: 1 }, text: "LIVE", showDot: true };
    case "metric_stat":
      return { ...base, type, valueText: "{{home.todayTotalFormatted}}", labelText: "Captured today", valueToken: "displayLgMobile" };
    case "key_value_row":
      return { ...base, type, label: "Reference", value: "{{tx.utrDisplay}}", valueToken: "monoMd" };
    case "banner":
      return { ...base, type, variant: "info", title: "Notice", subtitle: "Editable alert message" };
    case "empty_state":
      return { ...base, type, title: "Nothing here yet", body: "Content will appear once data is available.", icon: { iconId: "ic_receipt_long", sizeDp: 36 } };
    case "progress_bar":
      return { ...base, type, indeterminate: true };
    case "qr_image":
      return { ...base, type, bindingKey: "collect.qr", sizeDp: 220, showUpiIdBelow: true, upiIdBinding: "qr.upiId" };
    case "skeleton_list":
      return { ...base, type, count: 4, variant: "recent" };
    case "button":
      return { ...base, type, text: "Continue", variant: "filled", fullWidth: true, onClick: { type: "show_toast", message: "Button tapped" } };
    case "icon_button":
      return {
        id,
        type,
        style: { widthMode: "wrap", heightMode: "wrap", alpha: 1 },
        icon: { iconId: "ic_more_vert", sizeDp: 20 },
        contentDescription: "Action",
        onClick: { type: "show_toast", message: "Icon tapped" },
      };
    case "quick_action_grid":
      return {
        ...base,
        type,
        title: "Quick actions",
        columns: 4,
        tiles: [
          { id: `tile_${suffix}_1`, label: "Show QR", icon: { iconId: "ic_qr_code", sizeDp: 22, tint: { token: "qaTileIcon" } }, onClick: { type: "navigate_tab", tabId: "nav_qr" } },
          { id: `tile_${suffix}_2`, label: "Share", icon: { iconId: "ic_share", sizeDp: 22, tint: { token: "qaTileIcon" } }, onClick: { type: "share_qr" } },
        ],
      };
    case "action_tile":
      return { id, type, style: { widthMode: "wrap", heightMode: "wrap", alpha: 1 }, label: "Action", icon: { iconId: "ic_qr_code", sizeDp: 22 }, onClick: { type: "show_toast", message: "Tile tapped" } };
    case "clickable_row":
      return { ...base, type, title: "Menu option", subtitle: "Tap to open", leadingIcon: { iconId: "ic_settings", sizeDp: 20 }, trailingIcon: { iconId: "ic_chevron_right", sizeDp: 18 }, onClick: { type: "show_toast", message: "Row tapped" } };
    case "text_field":
      return { ...base, type, fieldKey: `field_${suffix}`, label: "Input Label", placeholder: "Type here...", inputType: "text", maxLength: 120 };
    case "switch_row":
      return { ...base, type, title: "Feature Toggle", subtitle: "Enable or disable setting", checkedBinding: "settings.soundboxEnabled", prefKey: "soundboxEnabled" };
    case "segmented_control":
      return {
        ...base,
        type,
        selectedBinding: "settings.themeMode",
        actionType: "set_theme_mode",
        options: [
          { value: "SYSTEM", label: "System" },
          { value: "LIGHT", label: "Light" },
          { value: "DARK", label: "Dark" },
        ],
      };
    case "chip_group":
      return {
        ...base,
        type,
        selectedBinding: "filter.dateRange",
        targetField: "filter.dateRange",
        staticOptions: [
          { value: "ALL", label: "All time" },
          { value: "TODAY", label: "Today" },
        ],
      };
    case "preset_chips":
      return {
        ...base,
        type,
        fieldKey: "qrAmount.amount",
        presets: [
          { value: "100", label: "₹100" },
          { value: "500", label: "₹500" },
        ],
      };
    case "recent_payments_composite":
      return { ...base, type, title: "Recent payments", seeAllText: "See all", maxItems: 5 };
    case "transaction_feed_composite":
      return { ...base, type, title: "Activity", showSearchToggle: true, showFilterButton: true };
    case "qr_collector_composite":
      return { ...base, type, headerTitle: "Collect payment" };
    case "devices_composite":
      return { ...base, type, headerTitle: "Devices" };
    case "permissions_checklist_composite":
      return { ...base, type, title: "Required permissions", items: [] };
    case "biometric_lock_composite":
      return { ...base, type, title: "PayHook Locked" };
    case "onboarding_step_composite":
      return { ...base, type, stepType: "role", title: "Choose role", subtitle: "Configure this phone" };
  }
}

