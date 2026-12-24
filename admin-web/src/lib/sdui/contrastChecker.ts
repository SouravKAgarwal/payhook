import type { ColorTokenName, SduiColorPalette } from "./schema";

function parseHexRgb(hex: string): [number, number, number] | null {
  const clean = hex.trim().replace(/^#/, "");
  if (clean.length === 6) {
    return [
      parseInt(clean.slice(0, 2), 16),
      parseInt(clean.slice(2, 4), 16),
      parseInt(clean.slice(4, 6), 16),
    ];
  }
  if (clean.length === 8) {
    return [
      parseInt(clean.slice(2, 4), 16),
      parseInt(clean.slice(4, 6), 16),
      parseInt(clean.slice(6, 8), 16),
    ];
  }
  return null;
}

function relativeLuminance(rgb: [number, number, number]): number {
  const [r, g, b] = rgb.map((channel) => {
    const s = channel / 255;
    return s <= 0.03928 ? s / 12.92 : Math.pow((s + 0.055) / 1.055, 2.4);
  });
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

export function getContrastRatio(fgHex: string, bgHex: string): number {
  const fg = parseHexRgb(fgHex);
  const bg = parseHexRgb(bgHex);
  if (!fg || !bg) return 1;
  const l1 = relativeLuminance(fg);
  const l2 = relativeLuminance(bg);
  const bright = Math.max(l1, l2);
  const dark = Math.min(l1, l2);
  return (bright + 0.05) / (dark + 0.05);
}

export type WcagRating = "AAA" | "AA" | "AA Large" | "Fail";

export function rateContrast(ratio: number): WcagRating {
  if (ratio >= 7) return "AAA";
  if (ratio >= 4.5) return "AA";
  if (ratio >= 3) return "AA Large";
  return "Fail";
}

export interface PaletteContrastCheck {
  id: string;
  label: string;
  fgToken: ColorTokenName;
  bgToken: ColorTokenName;
  ratio: number;
  rating: WcagRating;
}

const CHECK_PAIRS: Array<{ id: string; label: string; fgToken: ColorTokenName; bgToken: ColorTokenName }> = [
  { id: "primary", label: "OnPrimary / Primary", fgToken: "onPrimary", bgToken: "primary" },
  { id: "primary_ctr", label: "OnPrimaryContainer / PrimaryContainer", fgToken: "onPrimaryContainer", bgToken: "primaryContainer" },
  { id: "surface_text", label: "OnSurface / Surface", fgToken: "onSurface", bgToken: "surface" },
  { id: "card_subtext", label: "OnSurfaceVariant / Card Lowest", fgToken: "onSurfaceVariant", bgToken: "surfaceContainerLowest" },
  { id: "hero_text", label: "InverseOnSurface / InverseSurface", fgToken: "inverseOnSurface", bgToken: "inverseSurface" },
  { id: "error", label: "OnError / Error", fgToken: "onError", bgToken: "error" },
  { id: "qa_tile", label: "QuickActionIcon / TileBg", fgToken: "qaTileIcon", bgToken: "qaTileBg" },
  { id: "sent_badge", label: "SentText / SentBg", fgToken: "statusSentText", bgToken: "statusSentBg" },
  { id: "pending_badge", label: "PendingText / PendingBg", fgToken: "statusPendingText", bgToken: "statusPendingBg" },
  { id: "failed_badge", label: "FailedText / FailedBg", fgToken: "statusFailedText", bgToken: "statusFailedBg" },
  { id: "qr_dialog", label: "QR Dialog Text / Bg", fgToken: "qrDialogText", bgToken: "qrDialogBackground" },
];

export function auditPaletteContrast(palette: SduiColorPalette): PaletteContrastCheck[] {
  return CHECK_PAIRS.map((pair) => {
    const ratio = getContrastRatio(palette[pair.fgToken], palette[pair.bgToken]);
    return {
      ...pair,
      ratio,
      rating: rateContrast(ratio),
    };
  });
}
