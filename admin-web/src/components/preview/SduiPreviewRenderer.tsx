"use client";

import React from "react";
import { toCssColor } from "@/lib/sdui/colorUtils";
import { resolveColorRefHex, SduiIconPreview } from "@/components/common/VectorIconPreview";
import type { SimulatorState } from "@/lib/sdui/bindingsCatalog";
import { isNodeVisible } from "@/lib/sdui/conditionEvaluator";
import type {
  SduiAction,
  SduiBundle,
  SduiModifierStyle,
  SduiNode,
  TypographyTokenName,
} from "@/lib/sdui/schema";
import { isContainerNode } from "@/lib/sdui/schema";
import { resolveTemplate } from "@/lib/sdui/templateResolver";
import type { CanvasInteractionMode } from "@/lib/state/useStudioStore";
import { renderDomainCompositePreview } from "./DomainPreviewWidgets";

const FULL_WIDTH_DEFAULT_NODES = new Set<SduiNode["type"]>([
  "card",
  "banner",
  "divider",
  "quick_action_grid",
  "clickable_row",
  "switch_row",
  "key_value_row",
  "progress_bar",
  "text_field",
  "segmented_control",
  "collapsible_section",
  "empty_state",
  "skeleton_list",
  "recent_payments_composite",
  "transaction_feed_composite",
  "qr_collector_composite",
  "devices_composite",
  "permissions_checklist_composite",
  "biometric_lock_composite",
  "onboarding_step_composite",
]);

function buildOuterStyle(node: SduiNode, isRoot: boolean): React.CSSProperties {
  const style = node.style;
  const out: React.CSSProperties = {};

  if (style?.marginStartDp != null) out.marginLeft = `${style.marginStartDp}px`;
  if (style?.marginTopDp != null) out.marginTop = `${style.marginTopDp}px`;
  if (style?.marginEndDp != null) out.marginRight = `${style.marginEndDp}px`;
  if (style?.marginBottomDp != null) out.marginBottom = `${style.marginBottomDp}px`;

  if (style?.weight != null && style.weight > 0) {
    out.flex = style.weight;
    out.minWidth = 0;
  }

  if (style?.widthMode === "fill") {
    out.width = "100%";
  } else if (style?.widthMode === "fixed" && style.widthDp) {
    out.width = `${style.widthDp}px`;
  } else if (isRoot || FULL_WIDTH_DEFAULT_NODES.has(node.type)) {
    if (style?.widthMode !== "wrap") {
      out.width = "100%";
    }
  } else if (node.type === "button" && (node as Extract<SduiNode, { type: "button" }>).fullWidth !== false) {
    out.width = "100%";
  }

  if (style?.heightMode === "fill") {
    out.minHeight = "100%";
    out.display = "flex";
    out.flexDirection = "column";
    if (!out.flex) out.flex = 1;
  } else if (style?.heightMode === "fixed" && style.heightDp) {
    out.height = `${style.heightDp}px`;
  }
  if (style?.minHeightDp) out.minHeight = `${style.minHeightDp}px`;
  if (style?.maxWidthDp) out.maxWidth = `${style.maxWidthDp}px`;
  if ((style?.alpha ?? 1) < 1) out.opacity = style?.alpha;

  return out;
}

function buildInnerStyle(
  style: SduiModifierStyle | undefined,
  bundle: SduiBundle,
  mode: "light" | "dark",
): React.CSSProperties {
  if (!style) return {};
  const palette = mode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;
  const out: React.CSSProperties = {};

  if (style.paddingStartDp != null) out.paddingLeft = `${style.paddingStartDp}px`;
  if (style.paddingTopDp != null) out.paddingTop = `${style.paddingTopDp}px`;
  if (style.paddingEndDp != null) out.paddingRight = `${style.paddingEndDp}px`;
  if (style.paddingBottomDp != null) out.paddingBottom = `${style.paddingBottomDp}px`;

  const bg = resolveColorRefHex(style.backgroundColor, palette, mode);
  if (style.gradient && style.gradient.colors.length >= 2) {
    const stops = style.gradient.colors
      .map((c) => resolveColorRefHex(c, palette, mode) ?? palette.primary)
      .join(", ");
    out.background = `linear-gradient(${style.gradient.angleDeg ?? 135}deg, ${stops})`;
  } else if (bg) {
    out.backgroundColor = bg;
  }

  const fg = resolveColorRefHex(style.contentColor, palette, mode);
  if (fg) out.color = fg;
  if (style.cornerRadiusDp != null) out.borderRadius = `${style.cornerRadiusDp}px`;
  if ((style.elevationDp ?? 0) > 0) {
    out.boxShadow = `0 ${Math.round((style.elevationDp ?? 0) * 1.2)}px ${Math.round((style.elevationDp ?? 0) * 3)}px rgba(0, 0, 0, 0.10)`;
  }
  if ((style.borderWidthDp ?? 0) > 0) {
    const borderCol = resolveColorRefHex(style.borderColor, palette, mode) ?? palette.outlineVariant;
    out.border = `${style.borderWidthDp}px solid ${borderCol}`;
  }
  return out;
}

export function SduiPreviewRenderer({
  node,
  bundle,
  mode,
  simulator,
  selectedNodeId,
  hoveredNodeId = null,
  showLayoutBounds = false,
  interactionMode = "select",
  onSelectNode,
  onHoverNode,
  onSimulateAction,
  inheritedContentColor,
  isRoot = true,
}: {
  node: SduiNode;
  bundle: SduiBundle;
  mode: "light" | "dark";
  simulator: SimulatorState;
  selectedNodeId: string | null;
  hoveredNodeId?: string | null;
  showLayoutBounds?: boolean;
  interactionMode?: CanvasInteractionMode;
  onSelectNode: (id: string, layerPath?: string) => void;
  onHoverNode?: (id: string | null) => void;
  onSimulateAction?: (action: SduiAction) => void;
  inheritedContentColor?: string;
  isRoot?: boolean;
}) {
  const [expanded, setExpanded] = React.useState<boolean | null>(null);
  if (!isNodeVisible(node.roleVisibility, node.visibleIf, simulator)) {
    return null;
  }

  const palette = mode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;
  const dims = bundle.theme.dimensions;
  const isContainer = isContainerNode(node);
  const isSelected = node.id === selectedNodeId;
  const isHovered = node.id === hoveredNodeId && !isSelected;

  const outerStyle = buildOuterStyle(node, isRoot);
  const innerStyle = buildInnerStyle(node.style, bundle, mode);
  const contentColor =
    resolveColorRefHex(node.style?.contentColor, palette, mode) ??
    inheritedContentColor ??
    toCssColor(palette.onSurface) ??
    palette.onSurface;

  const renderChild = (child: SduiNode, colorOverride?: string) => (
    <SduiPreviewRenderer
      key={child.id}
      node={child}
      bundle={bundle}
      mode={mode}
      simulator={simulator}
      selectedNodeId={selectedNodeId}
      hoveredNodeId={hoveredNodeId}
      showLayoutBounds={showLayoutBounds}
      interactionMode={interactionMode}
      onSelectNode={onSelectNode}
      onHoverNode={onHoverNode}
      onSimulateAction={onSimulateAction}
      inheritedContentColor={colorOverride ?? contentColor}
      isRoot={false}
    />
  );

  const nodePrimaryAction: SduiAction | null = (() => {
    switch (node.type) {
      case "card":
        return node.onClick ?? null;
      case "banner":
        return node.onAction ?? node.onClick ?? null;
      case "empty_state":
        return node.onAction ?? null;
      case "key_value_row":
        return node.onTrailingClick ?? null;
      case "qr_image":
        return node.onClick ?? null;
      case "button":
      case "icon_button":
      case "action_tile":
      case "clickable_row":
        return node.onClick;
      case "switch_row":
        return { type: "toggle_pref", prefKey: node.checkedBinding };
      default:
        return null;
    }
  })();

  const t = (raw: string | null | undefined) =>
    raw ? resolveTemplate(raw, bundle.strings, simulator) : "";

  const typeStyle = (tokenName: string | undefined): React.CSSProperties => {
    const spec = bundle.theme.typography[(tokenName as TypographyTokenName) || "bodyMd"] ?? bundle.theme.typography.bodyMd;
    return {
      fontFamily: spec.fontFamily.includes("mono") ? "var(--font-mono)" : "var(--font-sans)",
      fontSize: `${spec.fontSizeSp}px`,
      fontWeight: spec.fontWeight,
      lineHeight: `${spec.lineHeightSp}px`,
      letterSpacing: `${spec.letterSpacingEm}em`,
      fontVariantNumeric: spec.tabularNums ? "tabular-nums" : undefined,
    };
  };

  const fullHeightClass = node.style?.heightMode === "fill" ? "flex-1 min-h-full" : "";

  let inner: React.ReactNode = null;

  switch (node.type) {
    case "column":
      inner = (
        <div
          className={`flex w-full flex-col ${fullHeightClass}`}
          style={{
            gap: `${node.spacingDp ?? 0}px`,
            alignItems:
              node.style?.horizontalAlignment === "center"
                ? "center"
                : node.style?.horizontalAlignment === "end"
                  ? "flex-end"
                  : "flex-start",
            justifyContent:
              node.style?.verticalAlignment === "center"
                ? "center"
                : node.style?.verticalAlignment === "bottom"
                  ? "flex-end"
                  : node.style?.verticalAlignment === "space_between"
                    ? "space-between"
                    : "flex-start",
            ...innerStyle,
          }}
        >
          {node.children.map((c) => renderChild(c))}
        </div>
      );
      break;

    case "row":
      inner = (
        <div
          className={`flex w-full flex-row flex-nowrap ${fullHeightClass}`}
          style={{
            gap: `${node.spacingDp ?? 0}px`,
            alignItems:
              node.style?.verticalAlignment === "top"
                ? "flex-start"
                : node.style?.verticalAlignment === "bottom"
                  ? "flex-end"
                  : "center",
            justifyContent:
              node.style?.horizontalAlignment === "center"
                ? "center"
                : node.style?.horizontalAlignment === "end"
                  ? "flex-end"
                  : "flex-start",
            ...innerStyle,
          }}
        >
          {node.children.map((c) => renderChild(c))}
        </div>
      );
      break;

    case "box":
      inner = (
        <div
          className={`relative ${fullHeightClass}`}
          style={{
            display: "flex",
            alignItems: "center",
            justifyContent:
              node.style?.horizontalAlignment === "center"
                ? "center"
                : node.style?.horizontalAlignment === "end"
                  ? "flex-end"
                  : "flex-start",
            ...innerStyle,
          }}
        >
          {node.children.map((c) => renderChild(c))}
        </div>
      );
      break;

    case "flow_row":
      inner = (
        <div
          className="flex flex-wrap"
          style={{
            columnGap: `${node.horizontalSpacingDp ?? 8}px`,
            rowGap: `${node.verticalSpacingDp ?? 8}px`,
            ...innerStyle,
          }}
        >
          {node.children.map((c) => renderChild(c))}
        </div>
      );
      break;

    case "card": {
      const cardVariant = (node.variant ?? "outlined").toLowerCase();
      const variantBg =
        cardVariant === "hero"
          ? palette.inverseSurface
          : cardVariant === "filled"
            ? palette.surfaceContainerLow
            : palette.surfaceContainerLowest;
      const variantFg = cardVariant === "hero" ? palette.inverseOnSurface : palette.onSurface;
      const nextInherited = resolveColorRefHex(node.style?.contentColor, palette, mode) ?? variantFg;
      inner = (
        <div
          className="flex w-full flex-col overflow-hidden"
          style={{
            backgroundColor: variantBg,
            color: nextInherited,
            borderRadius: `${node.style?.cornerRadiusDp ?? dims.cardCornerRadiusDp}px`,
            border: cardVariant === "outlined" ? `${dims.cardStrokeWidthDp}px solid ${palette.outlineVariant}` : undefined,
            boxShadow:
              cardVariant === "elevated"
                ? "0 2px 10px rgba(0,0,0,0.08)"
                : cardVariant === "hero"
                  ? "0 4px 16px rgba(0,0,0,0.12)"
                  : undefined,
            gap: `${node.spacingDp ?? 0}px`,
            ...innerStyle,
          }}
        >
          {node.children.map((c) => renderChild(c, nextInherited))}
        </div>
      );
      break;
    }

    case "collapsible_section": {
      const open = interactionMode === "interact"
        ? expanded ?? node.initiallyExpanded !== false
        : node.initiallyExpanded !== false || isSelected || node.children.some((child) => child.id === selectedNodeId);
      inner = (
        <div
          className="w-full overflow-hidden"
          style={{
            backgroundColor: palette.surfaceContainerLowest,
            borderRadius: `${dims.cardCornerRadiusDp}px`,
            border: `${dims.cardStrokeWidthDp}px solid ${palette.outlineVariant}`,
            padding: "14px",
            ...innerStyle,
          }}
        >
          <button
            type="button"
            className="flex min-h-12 w-full items-center justify-between"
            aria-expanded={open}
            onClick={() => { if (interactionMode === "interact") setExpanded(!open); }}
          >
            <span style={{ ...typeStyle("titleMd"), color: palette.onSurface }}>{t(node.title)}</span>
            <SduiIconPreview
              iconRef={node.expandIcon ?? { iconId: "ic_chevron_right", sizeDp: 18 }}
              iconsMap={bundle.icons}
              palette={palette}
              mode={mode}
              fallbackTintHex={palette.onSurfaceVariant}
            />
          </button>
          {open && (
            <div className="mt-2.5 space-y-2">{node.children.map((c) => renderChild(c))}</div>
          )}
        </div>
      );
      break;
    }

    case "spacer":
      inner = <div style={{ height: `${node.sizeDp ?? 12}px`, width: `${node.sizeDp ?? 12}px` }} />;
      break;

    case "divider":
      inner = (
        <div
          style={{
            height: `${node.thicknessDp ?? 1}px`,
            width: "100%",
            backgroundColor: resolveColorRefHex(node.color, palette, mode) ?? palette.outlineVariant,
            ...innerStyle,
          }}
        />
      );
      break;

    case "text": {
      const col = resolveColorRefHex(node.color, palette, mode) ?? contentColor;
      inner = (
        <div
          style={{
            ...typeStyle(node.textToken),
            ...(node.fontSizeOverrideSp ? { fontSize: `${node.fontSizeOverrideSp}px` } : {}),
            ...(node.fontWeightOverride ? { fontWeight: node.fontWeightOverride } : {}),
            ...(node.tabularNums ? { fontVariantNumeric: "tabular-nums" } : {}),
            color: col,
            textAlign: node.textAlign === "center" ? "center" : node.textAlign === "end" ? "right" : "left",
            width: node.style?.widthMode === "fill" || node.textAlign === "center" ? "100%" : undefined,
            ...innerStyle,
          }}
        >
          {t(node.text)}
        </div>
      );
      break;
    }

    case "vector_icon":
      inner = (
        <div style={innerStyle}>
          <SduiIconPreview
            iconRef={node.icon}
            iconsMap={bundle.icons}
            palette={palette}
            mode={mode}
            fallbackTintHex={contentColor}
          />
        </div>
      );
      break;

    case "badge":
      inner = (
        <span
          className="inline-flex items-center gap-1.5 rounded-full px-2.5 py-1"
          style={{
            ...typeStyle("labelSm"),
            backgroundColor: resolveColorRefHex(node.backgroundColor, palette, mode) ?? palette.statusSentBg,
            color: resolveColorRefHex(node.textColor, palette, mode) ?? palette.statusSentText,
            ...innerStyle,
          }}
        >
          {node.showDot && (
            <span
              className="h-1.5 w-1.5 rounded-full"
              style={{ backgroundColor: resolveColorRefHex(node.dotColor, palette, mode) ?? palette.statusOk }}
            />
          )}
          {t(node.text)}
        </span>
      );
      break;

    case "metric_stat": {
      const badgeResolved = t(node.trailingBadgeText);
      inner = (
        <div className="space-y-1" style={innerStyle}>
          <div
            style={{
              ...typeStyle("labelMd"),
              color: resolveColorRefHex(node.labelColor, palette, mode) ?? palette.onSurfaceVariant,
            }}
          >
            {t(node.labelText)}
          </div>
          <div className="flex items-baseline gap-2">
            <span
              style={{
                ...typeStyle(node.valueToken || "displayLgMobile"),
                color: resolveColorRefHex(node.valueColor, palette, mode) ?? contentColor,
              }}
            >
              {t(node.valueText)}
            </span>
            {badgeResolved && (
              <span
                style={{
                  ...typeStyle("labelMd"),
                  color: resolveColorRefHex(node.labelColor, palette, mode) ?? palette.onSurfaceVariant,
                }}
              >
                {badgeResolved}
              </span>
            )}
          </div>
        </div>
      );
      break;
    }

    case "key_value_row": {
      const resolvedValue = t(node.value);
      inner = (
        <div className="flex min-h-[44px] w-full items-center gap-2.5 py-2" style={innerStyle}>
          {node.leadingIcon && <SduiIconPreview iconRef={node.leadingIcon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={18} />}
          <span
            className="w-[116px] shrink-0"
            style={{ ...typeStyle("labelMd"), color: palette.onSurfaceVariant }}
          >
            {t(node.label)}
          </span>
          <span
            className="min-w-0 flex-1 text-right"
            style={{ textDecoration: node.onTrailingClick && !node.trailingIcon && resolvedValue !== "—" ? "underline" : undefined, ...typeStyle(node.valueToken || "labelLg"), color: resolveColorRefHex(node.valueColor, palette, mode) ?? palette.onSurface }}
          >
            {resolvedValue}
          </span>
          {node.trailingIcon && resolvedValue && resolvedValue !== "—" && (
            <div className="flex h-8 w-8 shrink-0 items-center justify-center">
              <SduiIconPreview iconRef={node.trailingIcon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={18} fallbackTintHex={palette.primary} />
            </div>
          )}
        </div>
      );
      break;
    }

    case "banner": {
      const variant = (node.variant ?? "info").toLowerCase();
      const [bg, fg, border] =
        variant === "error"
          ? [palette.statusFailedBg, palette.statusFailedText, palette.error]
          : variant === "warning"
            ? [palette.statusPendingBg, palette.statusPendingText, palette.statusWarn]
            : variant === "success"
              ? [palette.statusSentBg, palette.statusSentText, palette.statusOk]
              : variant === "update"
                ? [palette.surfaceContainerLowest, palette.onSurface, palette.outlineVariant]
                : [palette.primaryContainer, palette.onPrimaryContainer, palette.outlineVariant];
      const progressPct =
        node.showProgressBinding && simulator.numbers[node.showProgressBinding] != null
          ? Math.max(0, Math.min(100, simulator.numbers[node.showProgressBinding] * 100))
          : null;
      inner = (
        <div
          className="flex w-full items-center justify-between gap-3 px-3.5 py-3"
          style={{
            backgroundColor: bg,
            color: fg,
            border: `1px solid ${border}`,
            borderRadius: `${node.style?.cornerRadiusDp ?? dims.cardCornerRadiusDp}px`,
            ...innerStyle,
          }}
        >
          <div className="flex min-w-0 flex-1 items-center gap-3">
            {node.icon && <SduiIconPreview iconRef={node.icon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={20} fallbackTintHex={fg} />}
            <div className="min-w-0 flex-1 space-y-0.5">
              <div style={{ ...typeStyle("titleMd"), color: fg }}>{t(node.title)}</div>
              {node.subtitle && (
                <div
                  style={{
                    ...typeStyle("labelSm"),
                    color: variant === "update" ? palette.onSurfaceVariant : fg,
                    opacity: variant === "update" ? 1 : 0.9,
                  }}
                >
                  {t(node.subtitle)}
                </div>
              )}
              {progressPct !== null && (
                <div className="mt-1.5 h-1.5 w-full overflow-hidden rounded-full" style={{ backgroundColor: palette.surfaceContainer }}>
                  <div className="h-full rounded-full" style={{ width: `${progressPct}%`, backgroundColor: palette.primary }} />
                </div>
              )}
            </div>
          </div>
          {node.actionLabel && (
            <span
              className="shrink-0 rounded-full px-3 py-1.5"
              style={{
                ...typeStyle("labelMd"),
                backgroundColor: variant === "update" ? palette.secondaryContainer : palette.surfaceContainerLowest,
                color: variant === "update" ? palette.onSecondaryContainer : palette.onSurface,
              }}
            >
              <span data-layer="actionLabel">{t(node.actionLabel)}</span>
            </span>
          )}
        </div>
      );
      break;
    }

    case "empty_state":
      inner = (
        <div className="flex w-full flex-col items-center gap-2.5 p-6 text-center" style={innerStyle}>
          {node.icon && <SduiIconPreview iconRef={node.icon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={36} fallbackTintHex={palette.onSurfaceVariant} />}
          <div style={{ ...typeStyle("titleMd"), color: palette.onSurface }}>{t(node.title)}</div>
          <div style={{ ...typeStyle("bodyMd"), color: palette.onSurfaceVariant }}>{t(node.body)}</div>
          {node.actionLabel && (
            <span
              className="mt-1 rounded-full px-4 py-2"
              style={{ ...typeStyle("labelLg"), backgroundColor: palette.primary, color: palette.onPrimary }}
            >
              <span data-layer="actionLabel">{t(node.actionLabel)}</span>
            </span>
          )}
        </div>
      );
      break;

    case "progress_bar": {
      const pct = node.indeterminate ? 45 : Math.max(0, Math.min(100, (simulator.numbers[node.progressBinding ?? ""] ?? 0.6) * 100));
      inner = (
        <div className="h-1.5 w-full overflow-hidden rounded-full" style={{ backgroundColor: resolveColorRefHex(node.trackColor, palette, mode) ?? palette.surfaceContainerHigh }}>
          <div className="h-full rounded-full" style={{ width: `${pct}%`, backgroundColor: resolveColorRefHex(node.indicatorColor, palette, mode) ?? palette.primary }} />
        </div>
      );
      break;
    }

    case "qr_image": {
      const boxPx = Math.min(node.sizeDp ?? 240, 260);
      inner = (
        <div className="flex flex-col items-center gap-2.5" style={innerStyle}>
          <div
            className="flex flex-col items-center justify-center rounded-2xl border bg-white p-4 shadow-sm"
            style={{ borderColor: palette.outlineVariant }}
          >
            <div style={{ width: boxPx, height: boxPx }}>
              <svg viewBox="0 0 21 21" className="h-full w-full fill-slate-900">
                <rect x="0" y="0" width="7" height="7" rx="0.6" />
                <rect x="1" y="1" width="5" height="5" fill="#fff" />
                <rect x="2" y="2" width="3" height="3" />
                <rect x="14" y="0" width="7" height="7" rx="0.6" />
                <rect x="15" y="1" width="5" height="5" fill="#fff" />
                <rect x="16" y="2" width="3" height="3" />
                <rect x="0" y="14" width="7" height="7" rx="0.6" />
                <rect x="1" y="15" width="5" height="5" fill="#fff" />
                <rect x="2" y="16" width="3" height="3" />
                <rect x="8" y="0" width="2" height="2" />
                <rect x="11" y="1" width="2" height="3" />
                <rect x="8" y="4" width="3" height="2" />
                <rect x="1" y="9" width="3" height="2" />
                <rect x="5" y="8" width="4" height="4" />
                <rect x="10" y="8" width="3" height="2" />
                <rect x="15" y="9" width="5" height="2" />
                <rect x="9" y="12" width="2" height="4" />
                <rect x="13" y="12" width="3" height="3" />
                <rect x="17" y="13" width="3" height="2" />
                <rect x="9" y="17" width="4" height="3" />
                <rect x="15" y="17" width="5" height="4" />
              </svg>
            </div>
            {node.showUpiIdBelow && (
              <div className="mt-2.5" style={{ ...typeStyle("monoMd"), color: palette.qrDialogCardText }}>
                {simulator.strings[node.upiIdBinding ?? "qr.upiId"] ?? "sharmastores@paytm"}
              </div>
            )}
          </div>
        </div>
      );
      break;
    }

    case "skeleton_list":
      inner = (
        <div className="w-full space-y-2.5" style={innerStyle}>
          {Array.from({ length: Math.min(node.count ?? 4, 6) }).map((_, idx) => (
            <div key={idx} className="h-12 animate-pulse rounded-xl" style={{ backgroundColor: palette.shimmerPlaceholder }} />
          ))}
        </div>
      );
      break;

    case "button": {
      const r = node.cornerRadiusDp ?? dims.buttonCornerRadiusDp;
      const variant = (node.variant ?? "filled").toLowerCase();
      const bg =
        variant === "danger"
          ? palette.error
          : variant === "destructive"
            ? palette.statusFailedBg
            : variant === "inverse"
              ? palette.inverseOnSurface
              : variant === "tonal"
                ? palette.secondaryContainer
                : variant === "outlined" || variant === "text"
                  ? "transparent"
                  : palette.primary;
      const fg =
        variant === "danger"
          ? palette.onError
          : variant === "destructive"
            ? palette.statusFailedText
            : variant === "inverse"
              ? palette.inverseSurface
              : variant === "tonal"
                ? palette.onSecondaryContainer
                : variant === "outlined" || variant === "text"
                  ? palette.primary
                  : palette.onPrimary;
      inner = (
        <div
          className="inline-flex min-h-[38px] items-center justify-center gap-2 px-4 py-1.5 whitespace-nowrap"
          style={{
            ...typeStyle("labelLg"),
            width: node.fullWidth !== false ? "100%" : "auto",
            borderRadius: `${r}px`,
            backgroundColor: bg,
            color: fg,
            border: variant === "outlined" ? `1px solid ${palette.outline}` : undefined,
            ...innerStyle,
          }}
        >
          {node.leadingIcon && <SduiIconPreview iconRef={node.leadingIcon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={18} fallbackTintHex={fg} />}
          <span data-layer="text">{t(node.text)}</span>
          {node.trailingIcon && <SduiIconPreview iconRef={node.trailingIcon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={18} fallbackTintHex={fg} />}
        </div>
      );
      break;
    }

    case "icon_button":
      inner = (
        <div className="inline-flex h-10 w-10 items-center justify-center" style={innerStyle}>
          <SduiIconPreview iconRef={node.icon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackTintHex={contentColor} />
        </div>
      );
      break;

    case "quick_action_grid": {
      const visibleTiles = node.tiles.filter((tile) => isNodeVisible(tile.roleVisibility, tile.visibleIf, simulator));
      inner = (
        <div
          className="w-full overflow-hidden p-4"
          style={{
            backgroundColor: palette.surfaceContainerLowest,
            borderRadius: `${dims.cardCornerRadiusDp}px`,
            border: `${dims.cardStrokeWidthDp}px solid ${palette.outlineVariant}`,
            ...innerStyle,
          }}
        >
          {node.title && (
            <div className="mb-3" style={{ ...typeStyle("titleMd"), color: palette.onSurface }}>
              {t(node.title)}
            </div>
          )}
          <div className="grid gap-2" style={{ gridTemplateColumns: `repeat(${Math.max(node.columns ?? 4, 1)}, minmax(0, 1fr))` }}>
            {visibleTiles.map((tile) => (
              <div key={tile.id} className="flex flex-col items-center gap-2 py-1 text-center">
                <SduiIconPreview iconRef={tile.icon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={24} fallbackTintHex={palette.qaTileIcon} />
                <span className="truncate w-full" style={{ ...typeStyle("labelMd"), color: palette.onSurface }}>
                  <span data-layer={`tiles.${node.tiles.indexOf(tile)}.label`}>{t(tile.label)}</span>
                </span>
              </div>
            ))}
          </div>
        </div>
      );
      break;
    }

    case "action_tile":
      inner = (
        <div className="flex flex-col items-center gap-1.5 p-1.5 text-center" style={innerStyle}>
          <SduiIconPreview iconRef={node.icon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={24} />
          <span style={{ ...typeStyle("labelMd"), color: palette.onSurface }}>{t(node.label)}</span>
        </div>
      );
      break;

    case "clickable_row": {
      const rowFg = node.destructive ? palette.error : palette.onSurface;
      const trailResolved = t(node.trailingText);
      inner = (
        <div className="flex min-h-[52px] w-full items-center gap-3 p-4" style={innerStyle}>
          {node.leadingIcon && (
            <SduiIconPreview
              iconRef={node.leadingIcon}
              iconsMap={bundle.icons}
              palette={palette}
              mode={mode}
              fallbackSizePx={20}
              fallbackTintHex={node.destructive ? palette.error : palette.onSurfaceVariant}
            />
          )}
          <div className="min-w-0 flex-1 space-y-0.5">
            <div style={{ ...typeStyle("bodyMd"), color: rowFg }}>{t(node.title)}</div>
            {node.subtitle && (
              <div style={{ ...typeStyle("labelSm"), color: palette.onSurfaceVariant }}>{t(node.subtitle)}</div>
            )}
          </div>
          {trailResolved && (
            <span style={{ ...typeStyle("labelSm"), color: palette.onSurfaceVariant }}>{trailResolved}</span>
          )}
          {node.trailingIcon && (
            <SduiIconPreview iconRef={node.trailingIcon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={20} fallbackTintHex={palette.onSurfaceVariant} />
          )}
        </div>
      );
      break;
    }

    case "text_field":
      inner = (
        <div className="w-full space-y-1" style={innerStyle}>
          <div style={{ ...typeStyle("labelMd"), color: palette.onSurfaceVariant }}>{t(node.label)}</div>
          <div
            className="flex min-h-[46px] items-center gap-2 border px-3.5 py-2.5"
            style={{
              ...typeStyle("bodyMd"),
              borderRadius: `${dims.inputCornerRadiusDp}px`,
              borderColor: palette.outline,
              backgroundColor: palette.surfaceContainerLowest,
              color: palette.onSurfaceVariant,
            }}
          >
            {node.leadingIcon && <SduiIconPreview iconRef={node.leadingIcon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={20} />}
            {node.prefixText && <span style={{ color: palette.primary, fontWeight: 600 }}>{node.prefixText}</span>}
            <span>{t(node.placeholder) || t(node.label)}</span>
          </div>
          {node.helperText && <div style={{ ...typeStyle("labelSm"), color: palette.onSurfaceVariant }}>{t(node.helperText)}</div>}
        </div>
      );
      break;

    case "switch_row": {
      const checked = Boolean(simulator.flags[node.checkedBinding]);
      inner = (
        <div className="flex w-full items-center justify-between gap-3 px-4 py-3" style={innerStyle}>
          <div className="flex min-w-0 flex-1 items-center gap-3">
            {node.leadingIcon && <SduiIconPreview iconRef={node.leadingIcon} iconsMap={bundle.icons} palette={palette} mode={mode} fallbackSizePx={20} />}
            <div className="min-w-0 space-y-0.5">
              <div style={{ ...typeStyle("bodyMd"), color: palette.onSurface }}>{t(node.title)}</div>
              {node.subtitle && <div style={{ ...typeStyle("labelSm"), color: palette.onSurfaceVariant }}>{t(node.subtitle)}</div>}
            </div>
          </div>
          <div
            className="flex h-7 w-12 shrink-0 items-center rounded-full border p-0.5 transition"
            style={{
              backgroundColor: checked ? palette.primary : palette.surfaceContainerHighest,
              borderColor: checked ? palette.primary : palette.outline,
              justifyContent: checked ? "flex-end" : "flex-start",
            }}
          >
            <div className="h-5 w-5 rounded-full shadow" style={{ backgroundColor: checked ? palette.onPrimary : palette.outline }} />
          </div>
        </div>
      );
      break;
    }

    case "segmented_control": {
      const selected = simulator.strings[node.selectedBinding] ?? node.options[0]?.value;
      inner = (
        <div
          className="grid w-full gap-1 rounded-[14px] border p-1"
          style={{
            gridTemplateColumns: `repeat(${Math.max(node.options.length, 1)}, minmax(0, 1fr))`,
            backgroundColor: palette.surfaceContainerLow,
            borderColor: palette.outlineVariant,
            ...innerStyle,
          }}
        >
          {node.options.map((opt, idx) => {
            const active = opt.value.toLowerCase() === (selected ?? "").toLowerCase();
            const segFg = active ? palette.onPrimaryContainer : palette.onSurfaceVariant;
            return (
              <div
                key={opt.value}
                className="flex flex-col items-center justify-center gap-1 rounded-[10px] px-1.5 py-2.5 text-center"
                style={{
                  backgroundColor: active ? palette.primaryContainer : "transparent",
                  color: segFg,
                }}
              >
                {opt.icon && (
                  <SduiIconPreview
                    iconRef={opt.icon}
                    iconsMap={bundle.icons}
                    palette={palette}
                    mode={mode}
                    fallbackSizePx={18}
                    fallbackTintHex={segFg}
                  />
                )}
                <span className="truncate w-full" style={{ ...typeStyle("labelMd"), color: segFg }}>
                  <span data-layer={`options.${idx}.label`}>{t(opt.label)}</span>
                </span>
              </div>
            );
          })}
        </div>
      );
      break;
    }

    case "chip_group":
    case "preset_chips": {
      const items = node.type === "preset_chips" ? node.presets : (node.staticOptions ?? []);
      inner = (
        <div className="flex flex-wrap gap-2" style={innerStyle}>
          {items.map((opt, idx) => (
            <span
              key={opt.value}
              className="rounded-xl border px-3 py-1.5"
              style={{
                ...typeStyle("labelMd"),
                borderRadius: `${dims.chipCornerRadiusDp}px`,
                backgroundColor: idx === 0 ? palette.primaryContainer : palette.surfaceContainerLowest,
                borderColor: idx === 0 ? palette.primary : palette.outlineVariant,
                color: idx === 0 ? palette.onPrimaryContainer : palette.onSurface,
              }}
            >
              <span data-layer={`${node.type === "preset_chips" ? "presets" : "staticOptions"}.${idx}.label`}>{t(opt.label)}</span>
            </span>
          ))}
        </div>
      );
      break;
    }

    default:
      inner = (
        <div className="w-full" style={innerStyle}>
          {renderDomainCompositePreview({
            node,
            nativeLayer: key => {
              const spec = bundle.nativeLayers?.[key];
              if (!spec) return {};
              return { text: spec.text, style: {
                ...buildOuterStyle({ id: key, type: "spacer", style: spec.style }, false),
                ...buildInnerStyle(spec.style, bundle, mode),
                fontSize: spec.fontSizeSp, fontWeight: spec.fontWeight,
              }};
            },
            palette,
            mode,
            iconsMap: bundle.icons,
            bundleStrings: bundle.strings,
            simulator,
            cardRadius: dims.cardCornerRadiusDp,
            cardStrokeWidth: dims.cardStrokeWidthDp,
            screenHorizontalPadding: dims.screenHorizontalPaddingDp,
          })}
        </div>
      );
      break;
  }

  // Zero green borders around containers on screen; only subtle sky highlight on explicit leaf selection or Layers tree hover
  const showHighlight =
    (!isContainer && isSelected) ||
    (isHovered && !isRoot);

  const boundsRingClass =
    showLayoutBounds && isContainer
      ? "outline-1 outline-dashed -outline-offset-1 outline-zinc-400/35"
      : showHighlight
        ? "outline-1 -outline-offset-1 outline-sky-400/75"
        : "";

  return (
    <div
      style={outerStyle}
      onMouseOver={(e) => {
        if (!onHoverNode) return;
        e.stopPropagation();
        onHoverNode(node.id);
      }}
      onMouseOut={(e) => {
        if (!onHoverNode) return;
        e.stopPropagation();
        onHoverNode(null);
      }}
      onClick={(e) => {
        e.stopPropagation();
        if (interactionMode === "interact" && nodePrimaryAction && onSimulateAction) {
          onSimulateAction(nodePrimaryAction);
        } else {
          const target = e.target instanceof Element ? e.target.closest<HTMLElement>("[data-layer]") : null;
          onSelectNode(node.id, interactionMode === "select" ? target?.dataset.layer : undefined);
        }
      }}
      className={`group/canvasnode relative ${boundsRingClass}`}
    >
      {showHighlight && (
        <span className="studio-mono pointer-events-none absolute -top-3.5 left-0 z-20 rounded bg-sky-600 px-1 py-0 text-[8.5px] font-semibold leading-tight text-white shadow">
          {node.id}
        </span>
      )}
      {inner}
    </div>
  );
}
