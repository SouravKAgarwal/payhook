"use client";

import React, { useMemo, useState } from "react";
import { AlertTriangle, CheckCircle2, Sparkles } from "lucide-react";
import { toHex6ForInput } from "@/components/common/VectorIconPreview";
import { StudioSegmented, StudioSelect, StudioSwitch } from "@/components/ui/StudioPrimitives";
import { auditPaletteContrast } from "@/lib/sdui/contrastChecker";
import {
  TYPOGRAPHY_TOKENS,
  type ColorTokenName,
  type SduiDimensionTokens,
  type TypographyTokenName,
} from "@/lib/sdui/schema";
import { useStudioStore } from "@/lib/state/useStudioStore";

const BRAND_PRESETS: Array<{
  name: string;
  primaryLight: string;
  primaryDark: string;
  containerLight: string;
  containerDark: string;
  inverseLight: string;
  qaBgLight: string;
  qaStrokeLight: string;
}> = [
  {
    name: "Emerald (Default)",
    primaryLight: "#059669",
    primaryDark: "#10B981",
    containerLight: "#D1FAE5",
    containerDark: "#064E3B",
    inverseLight: "#0B1F18",
    qaBgLight: "#ECFDF5",
    qaStrokeLight: "#A7F3D0",
  },
  {
    name: "Fintech Indigo",
    primaryLight: "#4F46E5",
    primaryDark: "#818CF8",
    containerLight: "#E0E7FF",
    containerDark: "#312E81",
    inverseLight: "#1E1B4B",
    qaBgLight: "#EEF2FF",
    qaStrokeLight: "#C7D2FE",
  },
  {
    name: "Razor Cobalt",
    primaryLight: "#0284C7",
    primaryDark: "#38BDF8",
    containerLight: "#E0F2FE",
    containerDark: "#0C4A6E",
    inverseLight: "#082F49",
    qaBgLight: "#F0F9FF",
    qaStrokeLight: "#BAE6FD",
  },
  {
    name: "Obsidian Violet",
    primaryLight: "#7C3AED",
    primaryDark: "#A78BFA",
    containerLight: "#EDE9FE",
    containerDark: "#4C1D95",
    inverseLight: "#2E1065",
    qaBgLight: "#F5F3FF",
    qaStrokeLight: "#DDD6FE",
  },
];

const COLOR_GROUPS: Array<{ title: string; tokens: ColorTokenName[] }> = [
  {
    title: "Brand & Accent",
    tokens: ["primary", "onPrimary", "primaryContainer", "onPrimaryContainer", "secondary", "onSecondary", "secondaryContainer", "onSecondaryContainer", "tertiary", "onTertiary", "tertiaryContainer", "onTertiaryContainer"],
  },
  {
    title: "Surfaces & Typography",
    tokens: ["surface", "surfaceContainerLowest", "surfaceContainerLow", "surfaceContainer", "surfaceContainerHigh", "surfaceContainerHighest", "surfaceVariant", "onSurface", "onSurfaceVariant", "outline", "outlineVariant", "inverseSurface", "inverseOnSurface", "inversePrimary"],
  },
  {
    title: "Hero & Quick Actions",
    tokens: ["heroDivider", "qaTileBg", "qaTileStroke", "qaTileIcon", "creditAmount", "shimmerPlaceholder"],
  },
  {
    title: "Statuses, Error & QR Overlay",
    tokens: ["error", "onError", "errorContainer", "onErrorContainer", "statusSentBg", "statusSentText", "statusPendingBg", "statusPendingText", "statusFailedBg", "statusFailedText", "statusErrorText", "statusOk", "statusWarn", "qrDialogBackground", "qrDialogText", "qrDialogCardText"],
  },
];

const DIMENSION_FIELDS: Array<{ key: keyof SduiDimensionTokens; label: string; min: number; max: number }> = [
  { key: "contentMaxWidthDp", label: "Tablet Content Max Width (dp)", min: 320, max: 1200 },
  { key: "lockContentMaxWidthDp", label: "Lock Screen Max Width (dp)", min: 280, max: 640 },
  { key: "screenHorizontalPaddingDp", label: "Screen Horizontal Padding", min: 0, max: 40 },
  { key: "headerHorizontalPaddingDp", label: "Header Horizontal Padding", min: 0, max: 40 },
  { key: "sectionSpacingDp", label: "Section Vertical Spacing", min: 4, max: 36 },
  { key: "cardCornerRadiusDp", label: "Card Corner Radius", min: 0, max: 36 },
  { key: "buttonCornerRadiusDp", label: "Button Corner Radius (999=pill)", min: 0, max: 999 },
  { key: "chipCornerRadiusDp", label: "Chip Corner Radius", min: 0, max: 36 },
  { key: "inputCornerRadiusDp", label: "Input Corner Radius", min: 0, max: 36 },
  { key: "sheetTopCornerRadiusDp", label: "Bottom Sheet Top Radius", min: 0, max: 40 },
  { key: "cardElevationDp", label: "Default Card Elevation", min: 0, max: 16 },
  { key: "cardStrokeWidthDp", label: "Card Border Stroke Width", min: 0, max: 6 },
];

export function ThemeEditorPanel() {
  const bundle = useStudioStore((s) => s.bundle);
  const previewThemeMode = useStudioStore((s) => s.previewThemeMode);
  const updatePaletteColor = useStudioStore((s) => s.updatePaletteColor);
  const updateTypographyScale = useStudioStore((s) => s.updateTypographyScale);
  const updateDimensionToken = useStudioStore((s) => s.updateDimensionToken);
  const pushToast = useStudioStore((s) => s.pushToast);

  const [section, setSection] = useState<"colors" | "typography" | "dimensions">("colors");
  const activePalette = previewThemeMode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;

  const contrastIssues = useMemo(() => {
    const checks = auditPaletteContrast(activePalette);
    return { checks, fails: checks.filter((c) => c.rating === "Fail") };
  }, [activePalette]);

  const applyPreset = (preset: (typeof BRAND_PRESETS)[number]) => {
    updatePaletteColor("lightColors", "primary", preset.primaryLight);
    updatePaletteColor("lightColors", "primaryContainer", preset.containerLight);
    updatePaletteColor("lightColors", "inverseSurface", preset.inverseLight);
    updatePaletteColor("lightColors", "qaTileBg", preset.qaBgLight);
    updatePaletteColor("lightColors", "qaTileStroke", preset.qaStrokeLight);
    updatePaletteColor("lightColors", "qaTileIcon", preset.primaryLight);
    updatePaletteColor("lightColors", "creditAmount", preset.primaryLight);
    updatePaletteColor("darkColors", "primary", preset.primaryDark);
    updatePaletteColor("darkColors", "primaryContainer", preset.containerDark);
    updatePaletteColor("darkColors", "creditAmount", preset.primaryDark);
    pushToast(`Applied ${preset.name} theme preset`, "success");
  };

  return (
    <div className="flex h-full flex-col overflow-hidden bg-[#111114]">
      <div className="border-b border-white/[0.07] p-2.5">
        <StudioSegmented<"colors" | "typography" | "dimensions">
          value={section}
          size="xs"
          className="w-full"
          options={[
            { value: "colors", label: "Colors (48)" },
            { value: "typography", label: "Type (14)" },
            { value: "dimensions", label: "Dims (12)" },
          ]}
          onChange={setSection}
        />
      </div>

      <div className="flex-1 space-y-4 overflow-y-auto p-3 text-xs">
        {section === "colors" && (
          <>
            {/* Quick Brand Palette Switcher */}
            <div className="space-y-1.5">
              <span className="flex items-center gap-1.5 text-[10px] font-semibold uppercase tracking-wider text-zinc-400">
                <Sparkles className="h-3 w-3 text-emerald-400" />
                One-Click Brand Accents
              </span>
              <div className="grid grid-cols-2 gap-1.5">
                {BRAND_PRESETS.map((p) => (
                  <button
                    key={p.name}
                    type="button"
                    onClick={() => applyPreset(p)}
                    className="flex items-center gap-2 rounded-lg border border-white/[0.07] bg-[#16161a] px-2.5 py-1.5 text-left text-[11px] font-medium text-zinc-200 transition hover:border-white/[0.18]"
                  >
                    <span className="h-3 w-3 shrink-0 rounded-full border border-white/25" style={{ backgroundColor: p.primaryLight }} />
                    <span className="truncate">{p.name}</span>
                  </button>
                ))}
              </div>
            </div>

            {/* WCAG Contrast Monitor */}
            <div
              className={`rounded-xl border p-2.5 ${
                contrastIssues.fails.length > 0
                  ? "border-amber-500/35 bg-amber-500/10"
                  : "border-emerald-500/30 bg-emerald-500/[0.07]"
              }`}
            >
              <div className="flex items-center justify-between">
                <span className="flex items-center gap-1.5 font-semibold text-zinc-100">
                  {contrastIssues.fails.length > 0 ? (
                    <AlertTriangle className="h-3.5 w-3.5 text-amber-400" />
                  ) : (
                    <CheckCircle2 className="h-3.5 w-3.5 text-emerald-400" />
                  )}
                  WCAG 2.1 ({previewThemeMode === "dark" ? "Dark" : "Light"})
                </span>
                <span className="text-[11px] text-zinc-300">
                  {contrastIssues.fails.length === 0 ? "All pairs pass" : `${contrastIssues.fails.length} warning(s)`}
                </span>
              </div>
              {contrastIssues.fails.length > 0 && (
                <div className="mt-1.5 space-y-0.5 text-[10.5px] text-amber-200">
                  {contrastIssues.fails.map((f) => (
                    <div key={f.id}>
                      • {f.label}: {f.ratio.toFixed(2)}:1 (&lt; 3.0)
                    </div>
                  ))}
                </div>
              )}
            </div>

            {COLOR_GROUPS.map((group) => (
              <div key={group.title} className="space-y-2">
                <h4 className="text-[10.5px] font-semibold uppercase tracking-wider text-zinc-500">
                  {group.title}
                </h4>
                <div className="space-y-1.5">
                  {group.tokens.map((tok) => (
                    <div key={tok} className="rounded-xl border border-white/[0.07] bg-[#16161a] p-2">
                      <div className="mb-1.5 flex items-center justify-between">
                        <span className="studio-mono text-[11px] font-medium text-zinc-200">{tok}</span>
                      </div>
                      <div className="grid grid-cols-2 gap-1.5">
                        <label className="flex items-center gap-1.5 rounded-lg border border-white/[0.07] bg-[#0b0b0e] px-2 py-1">
                          <span className="text-[9px] font-bold text-amber-400">L</span>
                          <input
                            type="color"
                            value={toHex6ForInput(bundle.theme.lightColors[tok], "#047857")}
                            onChange={(e) => updatePaletteColor("lightColors", tok, e.target.value)}
                            className="h-4 w-4 cursor-pointer border-0 bg-transparent p-0"
                          />
                          <input
                            type="text"
                            value={bundle.theme.lightColors[tok]}
                            onChange={(e) => {
                              if (/^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$/.test(e.target.value)) {
                                updatePaletteColor("lightColors", tok, e.target.value);
                              }
                            }}
                            className="studio-mono w-full bg-transparent text-[10px] text-zinc-200 outline-none"
                          />
                        </label>
                        <label className="flex items-center gap-1.5 rounded-lg border border-white/[0.07] bg-[#0b0b0e] px-2 py-1">
                          <span className="text-[9px] font-bold text-indigo-400">D</span>
                          <input
                            type="color"
                            value={toHex6ForInput(bundle.theme.darkColors[tok], "#34D399")}
                            onChange={(e) => updatePaletteColor("darkColors", tok, e.target.value)}
                            className="h-4 w-4 cursor-pointer border-0 bg-transparent p-0"
                          />
                          <input
                            type="text"
                            value={bundle.theme.darkColors[tok]}
                            onChange={(e) => {
                              if (/^#([0-9A-Fa-f]{6}|[0-9A-Fa-f]{8})$/.test(e.target.value)) {
                                updatePaletteColor("darkColors", tok, e.target.value);
                              }
                            }}
                            className="studio-mono w-full bg-transparent text-[10px] text-zinc-200 outline-none"
                          />
                        </label>
                      </div>
                    </div>
                  ))}
                </div>
              </div>
            ))}
          </>
        )}

        {section === "typography" && (
          <div className="space-y-2.5">
            {TYPOGRAPHY_TOKENS.map((tok: TypographyTokenName) => {
              const spec = bundle.theme.typography[tok];
              return (
                <div key={tok} className="space-y-2 rounded-xl border border-white/[0.07] bg-[#16161a] p-3">
                  <div className="flex items-baseline justify-between gap-2">
                    <span className="studio-mono text-[11px] font-bold text-emerald-400">{tok}</span>
                    <span
                      style={{
                        fontSize: Math.min(spec.fontSizeSp, 22),
                        fontWeight: spec.fontWeight,
                        fontFamily: spec.fontFamily.includes("mono") ? "var(--font-mono)" : "var(--font-sans)",
                      }}
                      className="text-zinc-100"
                    >
                      ₹1,250.00
                    </span>
                  </div>

                  <div className="grid grid-cols-2 gap-1.5">
                    <StudioSelect
                      value={spec.fontFamily}
                      triggerClassName="!py-1 !text-[11px] !bg-[#0b0b0e]"
                      options={[
                        { value: "instrument_sans", label: "Instrument Sans" },
                        { value: "red_hat_mono", label: "Red Hat Mono" },
                        { value: "system_sans", label: "System Sans" },
                        { value: "system_mono", label: "System Mono" },
                        { value: "system_serif", label: "System Serif" },
                      ]}
                      onChange={(fontFamily) => updateTypographyScale(tok, { fontFamily })}
                    />
                    <StudioSelect
                      value={String(spec.fontWeight)}
                      triggerClassName="!py-1 !text-[11px] !bg-[#0b0b0e]"
                      options={[400, 500, 600, 700, 800].map((w) => ({
                        value: String(w),
                        label: `Weight ${w}`,
                      }))}
                      onChange={(w) => updateTypographyScale(tok, { fontWeight: Number(w) })}
                    />
                  </div>

                  <div className="grid grid-cols-3 gap-2">
                    <label className="space-y-0.5">
                      <span className="text-[10px] text-zinc-500">Size (sp)</span>
                      <input
                        type="number"
                        step={0.5}
                        min={8}
                        max={64}
                        value={spec.fontSizeSp}
                        onChange={(e) => updateTypographyScale(tok, { fontSizeSp: Number(e.target.value) || 14 })}
                        className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px] text-zinc-100"
                      />
                    </label>
                    <label className="space-y-0.5">
                      <span className="text-[10px] text-zinc-500">Line H (sp)</span>
                      <input
                        type="number"
                        step={0.5}
                        min={10}
                        max={80}
                        value={spec.lineHeightSp}
                        onChange={(e) => updateTypographyScale(tok, { lineHeightSp: Number(e.target.value) || 20 })}
                        className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px] text-zinc-100"
                      />
                    </label>
                    <div className="flex items-end pb-0.5">
                      <StudioSwitch
                        label="tnum"
                        checked={Boolean(spec.tabularNums)}
                        onChange={(tabularNums) => updateTypographyScale(tok, { tabularNums })}
                      />
                    </div>
                  </div>
                </div>
              );
            })}
          </div>
        )}

        {section === "dimensions" && (
          <div className="space-y-2.5">
            {DIMENSION_FIELDS.map((field) => {
              const val = bundle.theme.dimensions[field.key];
              return (
                <div key={field.key} className="space-y-1.5 rounded-xl border border-white/[0.07] bg-[#16161a] p-3">
                  <div className="flex items-center justify-between">
                    <span className="text-[11px] font-medium text-zinc-200">{field.label}</span>
                    <input
                      type="number"
                      min={field.min}
                      max={field.max}
                      step={0.5}
                      value={val}
                      onChange={(e) => updateDimensionToken(field.key, Number(e.target.value) || 0)}
                      className="studio-mono w-16 rounded-md border border-white/[0.08] bg-[#0b0b0e] px-2 py-0.5 text-right text-[11px] text-emerald-400"
                    />
                  </div>
                  <input
                    type="range"
                    min={field.min}
                    max={field.max}
                    step={field.max > 100 ? 4 : 1}
                    value={val}
                    onChange={(e) => updateDimensionToken(field.key, Number(e.target.value))}
                    className="h-1 w-full accent-emerald-500"
                  />
                </div>
              );
            })}
          </div>
        )}
      </div>
    </div>
  );
}
