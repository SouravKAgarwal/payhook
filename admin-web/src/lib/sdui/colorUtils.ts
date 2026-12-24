/**
 * Converts Android Compose hex (`#RRGGBB` or `#AARRGGBB`) into valid 6-digit
 * `#RRGGBB` strings for HTML `<input type="color">` pickers and valid CSS colors.
 */
export function toHex6ForInput(hex: string | null | undefined, fallback = "#047857"): string {
  if (!hex) return fallback;
  const clean = hex.trim().replace(/^#/, "");
  if (clean.length === 8 && /^[0-9A-Fa-f]{8}$/.test(clean)) {
    return `#${clean.slice(2).toUpperCase()}`;
  }
  if (clean.length === 6 && /^[0-9A-Fa-f]{6}$/.test(clean)) {
    return `#${clean.toUpperCase()}`;
  }
  return fallback;
}

export function toCssColor(hex: string | null | undefined, extraAlpha = 1): string | null {
  if (!hex) return null;
  const clean = hex.trim().replace(/^#/, "");
  let embeddedAlpha = 1;
  let rgbHex = clean;
  if (clean.length === 8 && /^[0-9A-Fa-f]{8}$/.test(clean)) {
    embeddedAlpha = parseInt(clean.slice(0, 2), 16) / 255;
    rgbHex = clean.slice(2);
  } else if (clean.length !== 6 || !/^[0-9A-Fa-f]{6}$/.test(clean)) {
    return hex;
  }

  const finalAlpha = Math.max(0, Math.min(1, embeddedAlpha * extraAlpha));
  if (finalAlpha >= 0.999) return `#${rgbHex.toUpperCase()}`;
  const r = parseInt(rgbHex.slice(0, 2), 16);
  const g = parseInt(rgbHex.slice(2, 4), 16);
  const b = parseInt(rgbHex.slice(4, 6), 16);
  return `rgba(${r}, ${g}, ${b}, ${finalAlpha.toFixed(2)})`;
}
