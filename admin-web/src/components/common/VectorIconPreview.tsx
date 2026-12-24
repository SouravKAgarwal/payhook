"use client";

import React from "react";
import type {
  ColorTokenName,
  SduiColorPalette,
  SduiColorRef,
  SduiIconRef,
  SduiVectorGroup,
  SduiVectorIcon,
  SduiVectorPath,
} from "@/lib/sdui/schema";

import { toCssColor, toHex6ForInput } from "@/lib/sdui/colorUtils";

export { toCssColor, toHex6ForInput };

export function resolveColorRefHex(
  ref: SduiColorRef | null | undefined,
  palette: SduiColorPalette,
  mode: "light" | "dark",
): string | null {
  if (!ref) return null;
  let base: string | null = null;
  if (mode === "dark" && ref.darkHex) base = ref.darkHex;
  else if (mode === "light" && ref.lightHex) base = ref.lightHex;
  else if (ref.token && ref.token in palette) base = palette[ref.token as ColorTokenName];
  else base = ref.lightHex ?? ref.darkHex ?? null;

  return toCssColor(base, ref.alpha ?? 1);
}

function renderPathNode(
  path: SduiVectorPath,
  key: string,
  iconTintMode: SduiVectorIcon["tintMode"],
  resolvedOverrideTint: string | null,
  palette: SduiColorPalette,
  mode: "light" | "dark",
): React.ReactNode {
  const pathFill = resolveColorRefHex(path.fillColor, palette, mode);
  const pathStroke = resolveColorRefHex(path.strokeColor, palette, mode);
  const effectiveFill =
    iconTintMode === "multicolor"
      ? (pathFill ?? "none")
      : pathFill
        ? (resolvedOverrideTint ?? pathFill)
        : "none";
  const effectiveStroke =
    iconTintMode === "multicolor"
      ? (pathStroke ?? "none")
      : pathStroke
        ? (resolvedOverrideTint ?? pathStroke)
        : "none";

  return (
    <path
      key={key}
      d={path.pathData}
      fill={effectiveFill}
      fillOpacity={path.fillAlpha ?? 1}
      fillRule={path.fillType === "evenOdd" ? "evenodd" : "nonzero"}
      stroke={effectiveStroke}
      strokeWidth={path.strokeWidth ?? 0}
      strokeOpacity={path.strokeAlpha ?? 1}
      strokeLinecap={(path.strokeCap as "butt" | "round" | "square") || "butt"}
      strokeLinejoin={(path.strokeJoin as "miter" | "round" | "bevel") || "miter"}
    />
  );
}

function renderGroupNode(
  group: SduiVectorGroup,
  key: string,
  iconTintMode: SduiVectorIcon["tintMode"],
  resolvedOverrideTint: string | null,
  palette: SduiColorPalette,
  mode: "light" | "dark",
): React.ReactNode {
  const tx = group.translateX ?? 0;
  const ty = group.translateY ?? 0;
  const sx = group.scaleX ?? 1;
  const sy = group.scaleY ?? 1;
  const rot = group.rotation ?? 0;
  const px = group.pivotX ?? 0;
  const py = group.pivotY ?? 0;
  const transforms: string[] = [];
  if (tx !== 0 || ty !== 0) transforms.push(`translate(${tx} ${ty})`);
  if (rot !== 0) transforms.push(`rotate(${rot} ${px} ${py})`);
  if (sx !== 1 || sy !== 1) transforms.push(`scale(${sx} ${sy})`);

  return (
    <g key={key} transform={transforms.length > 0 ? transforms.join(" ") : undefined}>
      {(group.paths ?? []).map((p, idx) =>
        renderPathNode(p, `${key}_p_${idx}`, iconTintMode, resolvedOverrideTint, palette, mode),
      )}
      {(group.groups ?? []).map((child, idx) =>
        renderGroupNode(child, `${key}_g_${idx}`, iconTintMode, resolvedOverrideTint, palette, mode),
      )}
    </g>
  );
}

export function VectorGlyphSvg({
  icon,
  sizePx = 24,
  tintHex,
  palette,
  mode = "light",
  className = "",
}: {
  icon: SduiVectorIcon;
  sizePx?: number;
  tintHex?: string | null;
  palette: SduiColorPalette;
  mode?: "light" | "dark";
  className?: string;
}) {
  const effectiveTint =
    icon.tintMode === "multicolor"
      ? null
      : (tintHex ?? resolveColorRefHex(icon.defaultTint, palette, mode) ?? palette.onSurface);

  return (
    <svg
      width={sizePx}
      height={sizePx}
      viewBox={`0 0 ${icon.viewportWidth} ${icon.viewportHeight}`}
      fill="none"
      className={className}
      aria-label={icon.label || icon.id}
    >
      {(icon.paths ?? []).map((p, idx) =>
        renderPathNode(p, `rp_${idx}`, icon.tintMode, effectiveTint, palette, mode),
      )}
      {(icon.groups ?? []).map((g, idx) =>
        renderGroupNode(g, `rg_${idx}`, icon.tintMode, effectiveTint, palette, mode),
      )}
    </svg>
  );
}

export function SduiIconPreview({
  iconRef,
  iconsMap,
  palette,
  mode = "light",
  fallbackSizePx = 22,
  fallbackTintHex,
}: {
  iconRef: SduiIconRef | null | undefined;
  iconsMap: Record<string, SduiVectorIcon>;
  palette: SduiColorPalette;
  mode?: "light" | "dark";
  fallbackSizePx?: number;
  fallbackTintHex?: string | null;
}) {
  if (!iconRef) return null;
  const vector =
    iconRef.customVector ??
    (iconRef.iconId ? iconsMap[iconRef.iconId] : undefined);
  const iconSize = iconRef.sizeDp ?? fallbackSizePx;
  const resolvedTint =
    resolveColorRefHex(iconRef.tint, palette, mode) ?? fallbackTintHex ?? null;

  const glyph = vector ? (
    <VectorGlyphSvg
      icon={vector}
      sizePx={iconSize}
      tintHex={resolvedTint}
      palette={palette}
      mode={mode}
    />
  ) : (
    <span
      className="inline-flex items-center justify-center rounded border border-dashed border-slate-400/50 text-[9px] text-slate-400"
      style={{ width: iconSize, height: iconSize }}
    >
      ?
    </span>
  );

  const badge = iconRef.badge;
  if (!badge || badge.shape === "none" || !badge.shape) {
    return glyph;
  }

  const containerSize = badge.containerSizeDp ?? Math.max(iconSize + 14, 36);
  const radius =
    badge.shape === "circle"
      ? "9999px"
      : badge.shape === "squircle"
        ? `${Math.round(containerSize * 0.3)}px`
        : `${badge.cornerRadiusDp ?? 12}px`;
  const bg = resolveColorRefHex(badge.backgroundColor, palette, mode) ?? palette.surfaceVariant;
  const borderColor = resolveColorRefHex(badge.borderColor, palette, mode);

  return (
    <span
      className="inline-flex shrink-0 items-center justify-center"
      style={{
        width: containerSize,
        height: containerSize,
        borderRadius: radius,
        backgroundColor: bg,
        border:
          (badge.borderWidthDp ?? 0) > 0 && borderColor
            ? `${badge.borderWidthDp}px solid ${borderColor}`
            : undefined,
      }}
    >
      {glyph}
    </span>
  );
}
