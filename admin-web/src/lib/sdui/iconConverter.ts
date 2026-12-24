import type { SduiColorRef, SduiVectorGroup, SduiVectorIcon, SduiVectorPath } from "./schema";

function readAttr(attrs: string, name: string): string | null {
  const escaped = name.replace(/[.*+?^${}()|[\]\\]/g, "\\$&");
  const re = new RegExp(`(?:^|\\s)${escaped}\\s*=\\s*(?:"([^"]*)"|'([^']*)')`, "i");
  const m = attrs.match(re);
  if (!m) return null;
  return m[1] ?? m[2] ?? null;
}

function normalizeHex(raw: string | null | undefined): string | null {
  if (!raw) return null;
  const v = raw.trim();
  if (v === "none" || v === "transparent" || v === "@null") return null;
  if (/^#00000000$/i.test(v)) return null;
  if (/^#[0-9A-Fa-f]{3}$/.test(v)) {
    return `#${v[1]}${v[1]}${v[2]}${v[2]}${v[3]}${v[3]}`.toUpperCase();
  }
  if (/^#[0-9A-Fa-f]{6}$/.test(v) || /^#[0-9A-Fa-f]{8}$/.test(v)) {
    return v.toUpperCase();
  }
  const named: Record<string, string> = {
    black: "#000000",
    white: "#FFFFFF",
    red: "#EF4444",
    green: "#10B981",
    blue: "#3B82F6",
  };
  return named[v.toLowerCase()] ?? null;
}

function toColorRef(raw: string | null | undefined): SduiColorRef | null {
  if (!raw || raw === "none" || raw === "transparent") return null;
  if (raw === "currentColor") return { token: "onSurface", alpha: 1 };
  const hex = normalizeHex(raw);
  if (!hex) return null;
  return { lightHex: hex, darkHex: hex, alpha: 1 };
}

function circleToPath(cx: number, cy: number, r: number): string {
  return `M ${cx - r} ${cy} A ${r} ${r} 0 1 0 ${cx + r} ${cy} A ${r} ${r} 0 1 0 ${cx - r} ${cy} Z`;
}

function ellipseToPath(cx: number, cy: number, rx: number, ry: number): string {
  return `M ${cx - rx} ${cy} A ${rx} ${ry} 0 1 0 ${cx + rx} ${cy} A ${rx} ${ry} 0 1 0 ${cx - rx} ${cy} Z`;
}

function rectToPath(x: number, y: number, w: number, h: number, rx = 0, ry = 0): string {
  const rX = Math.min(rx || ry, w / 2);
  const rY = Math.min(ry || rx, h / 2);
  if (rX <= 0 || rY <= 0) {
    return `M ${x} ${y} H ${x + w} V ${y + h} H ${x} Z`;
  }
  return [
    `M ${x + rX} ${y}`,
    `H ${x + w - rX}`,
    `A ${rX} ${rY} 0 0 1 ${x + w} ${y + rY}`,
    `V ${y + h - rY}`,
    `A ${rX} ${rY} 0 0 1 ${x + w - rX} ${y + h}`,
    `H ${x + rX}`,
    `A ${rX} ${rY} 0 0 1 ${x} ${y + h - rY}`,
    `V ${y + rY}`,
    `A ${rX} ${rY} 0 0 1 ${x + rX} ${y}`,
    "Z",
  ].join(" ");
}

function pointsToPath(pointsRaw: string, close: boolean): string {
  const nums = pointsRaw
    .trim()
    .split(/[\s,]+/)
    .map(Number)
    .filter((n) => Number.isFinite(n));
  if (nums.length < 4) return "";
  const segs: string[] = [`M ${nums[0]} ${nums[1]}`];
  for (let i = 2; i + 1 < nums.length; i += 2) {
    segs.push(`L ${nums[i]} ${nums[i + 1]}`);
  }
  if (close) segs.push("Z");
  return segs.join(" ");
}

function parseSvgTransform(raw: string | null): Partial<SduiVectorGroup> {
  if (!raw) return {};
  const result: Partial<SduiVectorGroup> = {};
  const tr = raw.match(/translate\(\s*([^)]+)\)/i);
  if (tr) {
    const [tx, ty] = tr[1].split(/[\s,]+/).map(Number);
    if (Number.isFinite(tx)) result.translateX = tx;
    if (Number.isFinite(ty)) result.translateY = ty;
  }
  const sc = raw.match(/scale\(\s*([^)]+)\)/i);
  if (sc) {
    const [sx, sy] = sc[1].split(/[\s,]+/).map(Number);
    if (Number.isFinite(sx)) result.scaleX = sx;
    if (Number.isFinite(sy)) result.scaleY = sy;
    else if (Number.isFinite(sx)) result.scaleY = sx;
  }
  const rot = raw.match(/rotate\(\s*([^)]+)\)/i);
  if (rot) {
    const [deg, px, py] = rot[1].split(/[\s,]+/).map(Number);
    if (Number.isFinite(deg)) result.rotation = deg;
    if (Number.isFinite(px)) result.pivotX = px;
    if (Number.isFinite(py)) result.pivotY = py;
  }
  return result;
}

function parseSvgShapePath(tagName: string, attrs: string, parentDefaults: { fill?: string | null; stroke?: string | null; strokeWidth?: number }): SduiVectorPath | null {
  let pathData = "";
  if (tagName === "path") {
    pathData = (readAttr(attrs, "d") ?? "").trim();
  } else if (tagName === "circle") {
    const cx = parseFloat(readAttr(attrs, "cx") ?? "0");
    const cy = parseFloat(readAttr(attrs, "cy") ?? "0");
    const r = parseFloat(readAttr(attrs, "r") ?? "0");
    if (r > 0) pathData = circleToPath(cx, cy, r);
  } else if (tagName === "ellipse") {
    const cx = parseFloat(readAttr(attrs, "cx") ?? "0");
    const cy = parseFloat(readAttr(attrs, "cy") ?? "0");
    const rx = parseFloat(readAttr(attrs, "rx") ?? "0");
    const ry = parseFloat(readAttr(attrs, "ry") ?? "0");
    if (rx > 0 && ry > 0) pathData = ellipseToPath(cx, cy, rx, ry);
  } else if (tagName === "rect") {
    const x = parseFloat(readAttr(attrs, "x") ?? "0");
    const y = parseFloat(readAttr(attrs, "y") ?? "0");
    const w = parseFloat(readAttr(attrs, "width") ?? "0");
    const h = parseFloat(readAttr(attrs, "height") ?? "0");
    const rx = parseFloat(readAttr(attrs, "rx") ?? "0");
    const ry = parseFloat(readAttr(attrs, "ry") ?? "0");
    if (w > 0 && h > 0) pathData = rectToPath(x, y, w, h, rx, ry);
  } else if (tagName === "line") {
    const x1 = parseFloat(readAttr(attrs, "x1") ?? "0");
    const y1 = parseFloat(readAttr(attrs, "y1") ?? "0");
    const x2 = parseFloat(readAttr(attrs, "x2") ?? "0");
    const y2 = parseFloat(readAttr(attrs, "y2") ?? "0");
    pathData = `M ${x1} ${y1} L ${x2} ${y2}`;
  } else if (tagName === "polygon" || tagName === "polyline") {
    pathData = pointsToPath(readAttr(attrs, "points") ?? "", tagName === "polygon");
  }

  if (!pathData) return null;

  const rawFill = readAttr(attrs, "fill") ?? parentDefaults.fill ?? null;
  const rawStroke = readAttr(attrs, "stroke") ?? parentDefaults.stroke ?? null;
  const rawStrokeWidth = readAttr(attrs, "stroke-width");
  const strokeWidth = rawStrokeWidth != null ? parseFloat(rawStrokeWidth) : (parentDefaults.strokeWidth ?? 0);
  const fillColor = rawFill === "none" ? null : (toColorRef(rawFill) ?? (rawStroke ? null : { token: "onSurface", alpha: 1 }));
  const strokeColor = rawStroke === "none" ? null : toColorRef(rawStroke);

  return {
    pathData: pathData.replace(/\s+/g, " ").trim(),
    fillColor,
    fillAlpha: parseFloat(readAttr(attrs, "fill-opacity") ?? readAttr(attrs, "opacity") ?? "1") || 1,
    fillType: (readAttr(attrs, "fill-rule") ?? "nonzero").toLowerCase() === "evenodd" ? "evenOdd" : "nonZero",
    strokeColor,
    strokeWidth: strokeColor ? (Number.isFinite(strokeWidth) && strokeWidth > 0 ? strokeWidth : 2) : 0,
    strokeAlpha: parseFloat(readAttr(attrs, "stroke-opacity") ?? "1") || 1,
    strokeCap: (readAttr(attrs, "stroke-linecap") ?? "round").toLowerCase(),
    strokeJoin: (readAttr(attrs, "stroke-linejoin") ?? "round").toLowerCase(),
  };
}

function inferTintMode(paths: SduiVectorPath[], groups: SduiVectorGroup[]): "token" | "fixed" | "multicolor" {
  const allColors = new Set<string>();
  const walk = (ps: SduiVectorPath[], gs: SduiVectorGroup[]) => {
    for (const p of ps) {
      if (p.fillColor?.lightHex) allColors.add(p.fillColor.lightHex);
      if (p.strokeColor?.lightHex) allColors.add(p.strokeColor.lightHex);
    }
    for (const g of gs) walk(g.paths ?? [], g.groups ?? []);
  };
  walk(paths, groups);
  if (allColors.size > 1) return "multicolor";
  return "token";
}

export function parseSvgOrVectorXml(
  input: string,
  options: { id: string; label?: string; category?: string },
): SduiVectorIcon {
  const trimmed = input.trim();
  if (!trimmed) {
    throw new Error("Paste SVG or Android <vector> XML code first.");
  }

  if (trimmed.includes("<vector")) {
    return parseAndroidVectorXml(trimmed, options);
  }
  if (trimmed.includes("<svg")) {
    return parseSvgMarkup(trimmed, options);
  }
  throw new Error("Unsupported format: expected <svg>...</svg> or Android <vector>...</vector> XML.");
}

function parseSvgMarkup(svg: string, options: { id: string; label?: string; category?: string }): SduiVectorIcon {
  const openTagMatch = svg.match(/<svg\b([^>]*)>/i);
  if (!openTagMatch) throw new Error("Invalid <svg> root tag.");
  const svgAttrs = openTagMatch[1];

  const viewBoxRaw = readAttr(svgAttrs, "viewBox");
  let viewportWidth = 24;
  let viewportHeight = 24;
  if (viewBoxRaw) {
    const parts = viewBoxRaw.trim().split(/[\s,]+/).map(Number);
    if (parts.length === 4 && parts[2] > 0 && parts[3] > 0) {
      viewportWidth = parts[2];
      viewportHeight = parts[3];
    }
  } else {
    const w = parseFloat((readAttr(svgAttrs, "width") ?? "24").replace(/[^0-9.]/g, ""));
    const h = parseFloat((readAttr(svgAttrs, "height") ?? "24").replace(/[^0-9.]/g, ""));
    if (w > 0) viewportWidth = w;
    if (h > 0) viewportHeight = h;
  }

  const rootDefaults = {
    fill: readAttr(svgAttrs, "fill"),
    stroke: readAttr(svgAttrs, "stroke"),
    strokeWidth: parseFloat(readAttr(svgAttrs, "stroke-width") ?? "0") || 0,
  };

  const rootPaths: SduiVectorPath[] = [];
  const rootGroups: SduiVectorGroup[] = [];
  const groupStack: SduiVectorGroup[] = [];

  const tagRegex = /<\/?([a-zA-Z0-9:-]+)\b([^>]*?)(\/?)>/g;
  let m: RegExpExecArray | null;
  while ((m = tagRegex.exec(svg)) !== null) {
    const full = m[0];
    const tag = m[1].toLowerCase();
    const attrs = m[2];
    const selfClosing = m[3] === "/";
    const isClosing = full.startsWith("</");

    if (tag === "svg") continue;
    if (tag === "g") {
      if (isClosing) {
        groupStack.pop();
      } else {
        const tf = parseSvgTransform(readAttr(attrs, "transform"));
        const group: SduiVectorGroup = {
          name: readAttr(attrs, "id") ?? "",
          translateX: tf.translateX ?? 0,
          translateY: tf.translateY ?? 0,
          scaleX: tf.scaleX ?? 1,
          scaleY: tf.scaleY ?? 1,
          rotation: tf.rotation ?? 0,
          pivotX: tf.pivotX ?? 0,
          pivotY: tf.pivotY ?? 0,
          paths: [],
          groups: [],
        };
        if (groupStack.length > 0) {
          groupStack[groupStack.length - 1].groups!.push(group);
        } else {
          rootGroups.push(group);
        }
        if (!selfClosing) groupStack.push(group);
      }
      continue;
    }

    if (["path", "circle", "ellipse", "rect", "line", "polygon", "polyline"].includes(tag)) {
      const parsed = parseSvgShapePath(tag, attrs, rootDefaults);
      if (parsed) {
        if (groupStack.length > 0) {
          groupStack[groupStack.length - 1].paths!.push(parsed);
        } else {
          rootPaths.push(parsed);
        }
      }
    }
  }

  if (rootPaths.length === 0 && rootGroups.length === 0) {
    throw new Error("No vector paths or SVG shapes found inside <svg>.");
  }

  return {
    id: options.id,
    label: options.label ?? options.id,
    category: options.category ?? "custom",
    viewportWidth,
    viewportHeight,
    defaultWidthDp: 24,
    defaultHeightDp: 24,
    autoMirrored: false,
    tintMode: inferTintMode(rootPaths, rootGroups),
    paths: rootPaths,
    groups: rootGroups,
  };
}

function parseAndroidVectorXml(xml: string, options: { id: string; label?: string; category?: string }): SduiVectorIcon {
  const openTagMatch = xml.match(/<vector\b([^>]*)>/i);
  if (!openTagMatch) throw new Error("Invalid Android <vector> XML.");
  const vecAttrs = openTagMatch[1];

  const viewportWidth = parseFloat(readAttr(vecAttrs, "android:viewportWidth") ?? "24") || 24;
  const viewportHeight = parseFloat(readAttr(vecAttrs, "android:viewportHeight") ?? "24") || 24;
  const defaultWidthDp = parseFloat((readAttr(vecAttrs, "android:width") ?? "24").replace(/[^0-9.]/g, "")) || 24;
  const defaultHeightDp = parseFloat((readAttr(vecAttrs, "android:height") ?? "24").replace(/[^0-9.]/g, "")) || 24;
  const autoMirrored = readAttr(vecAttrs, "android:autoMirrored") === "true";

  const rootPaths: SduiVectorPath[] = [];
  const rootGroups: SduiVectorGroup[] = [];
  const groupStack: SduiVectorGroup[] = [];

  const tagRegex = /<\/?([a-zA-Z0-9:-]+)\b([^>]*?)(\/?)>/g;
  let m: RegExpExecArray | null;
  while ((m = tagRegex.exec(xml)) !== null) {
    const full = m[0];
    const tag = m[1].toLowerCase();
    const attrs = m[2];
    const selfClosing = m[3] === "/";
    const isClosing = full.startsWith("</");

    if (tag === "group") {
      if (isClosing) {
        groupStack.pop();
      } else {
        const group: SduiVectorGroup = {
          name: readAttr(attrs, "android:name") ?? "",
          translateX: parseFloat(readAttr(attrs, "android:translateX") ?? "0") || 0,
          translateY: parseFloat(readAttr(attrs, "android:translateY") ?? "0") || 0,
          scaleX: parseFloat(readAttr(attrs, "android:scaleX") ?? "1") || 1,
          scaleY: parseFloat(readAttr(attrs, "android:scaleY") ?? "1") || 1,
          rotation: parseFloat(readAttr(attrs, "android:rotation") ?? "0") || 0,
          pivotX: parseFloat(readAttr(attrs, "android:pivotX") ?? "0") || 0,
          pivotY: parseFloat(readAttr(attrs, "android:pivotY") ?? "0") || 0,
          paths: [],
          groups: [],
        };
        if (groupStack.length > 0) {
          groupStack[groupStack.length - 1].groups!.push(group);
        } else {
          rootGroups.push(group);
        }
        if (!selfClosing) groupStack.push(group);
      }
      continue;
    }

    if (tag === "path") {
      const pathData = (readAttr(attrs, "android:pathData") ?? "").replace(/\s+/g, " ").trim();
      if (!pathData) continue;
      const fillColor = toColorRef(readAttr(attrs, "android:fillColor"));
      const strokeColor = toColorRef(readAttr(attrs, "android:strokeColor"));
      const path: SduiVectorPath = {
        pathData,
        fillColor,
        fillAlpha: parseFloat(readAttr(attrs, "android:fillAlpha") ?? "1") || 1,
        fillType: readAttr(attrs, "android:fillType") === "evenOdd" ? "evenOdd" : "nonZero",
        strokeColor,
        strokeWidth: parseFloat(readAttr(attrs, "android:strokeWidth") ?? "0") || 0,
        strokeAlpha: parseFloat(readAttr(attrs, "android:strokeAlpha") ?? "1") || 1,
        strokeCap: readAttr(attrs, "android:strokeLineCap") ?? "butt",
        strokeJoin: readAttr(attrs, "android:strokeLineJoin") ?? "miter",
      };
      if (groupStack.length > 0) {
        groupStack[groupStack.length - 1].paths!.push(path);
      } else {
        rootPaths.push(path);
      }
    }
  }

  if (rootPaths.length === 0 && rootGroups.length === 0) {
    throw new Error("No <path> elements found inside <vector>.");
  }

  return {
    id: options.id,
    label: options.label ?? options.id,
    category: options.category ?? "custom",
    viewportWidth,
    viewportHeight,
    defaultWidthDp,
    defaultHeightDp,
    autoMirrored,
    tintMode: inferTintMode(rootPaths, rootGroups),
    paths: rootPaths,
    groups: rootGroups,
  };
}

function escapeXmlAttr(value: string): string {
  return value.replace(/&/g, "&amp;").replace(/"/g, "&quot;").replace(/</g, "&lt;");
}

function refToExportHex(ref: SduiColorRef | null | undefined, fallback: string): string | null {
  if (!ref) return null;
  if (ref.lightHex) return ref.lightHex;
  if (ref.darkHex) return ref.darkHex;
  if (ref.token) return fallback;
  return null;
}

export function toSvgMarkup(icon: SduiVectorIcon): string {
  const renderPath = (p: SduiVectorPath, indent: string) => {
    const attrs: string[] = [`d="${escapeXmlAttr(p.pathData)}"`];
    const fillHex = refToExportHex(p.fillColor, "currentColor");
    attrs.push(`fill="${fillHex ?? "none"}"`);
    if (p.fillAlpha != null && p.fillAlpha !== 1) attrs.push(`fill-opacity="${p.fillAlpha}"`);
    if (p.fillType === "evenOdd") attrs.push(`fill-rule="evenodd"`);
    if ((p.strokeWidth ?? 0) > 0 && p.strokeColor) {
      attrs.push(`stroke="${refToExportHex(p.strokeColor, "currentColor") ?? "currentColor"}"`);
      attrs.push(`stroke-width="${p.strokeWidth}"`);
      if (p.strokeCap && p.strokeCap !== "butt") attrs.push(`stroke-linecap="${p.strokeCap}"`);
      if (p.strokeJoin && p.strokeJoin !== "miter") attrs.push(`stroke-linejoin="${p.strokeJoin}"`);
    }
    return `${indent}<path ${attrs.join(" ")} />`;
  };

  const renderGroup = (g: SduiVectorGroup, indent: string): string => {
    const transforms: string[] = [];
    if (g.translateX || g.translateY) transforms.push(`translate(${g.translateX ?? 0} ${g.translateY ?? 0})`);
    if (g.rotation) transforms.push(`rotate(${g.rotation} ${g.pivotX ?? 0} ${g.pivotY ?? 0})`);
    if ((g.scaleX ?? 1) !== 1 || (g.scaleY ?? 1) !== 1) transforms.push(`scale(${g.scaleX ?? 1} ${g.scaleY ?? 1})`);
    const tfAttr = transforms.length ? ` transform="${transforms.join(" ")}"` : "";
    const children = [
      ...(g.paths ?? []).map((p) => renderPath(p, `${indent}  `)),
      ...(g.groups ?? []).map((sub) => renderGroup(sub, `${indent}  `)),
    ].join("\n");
    return `${indent}<g${tfAttr}>\n${children}\n${indent}</g>`;
  };

  const body = [
    ...(icon.paths ?? []).map((p) => renderPath(p, "  ")),
    ...(icon.groups ?? []).map((g) => renderGroup(g, "  ")),
  ].join("\n");

  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${icon.viewportWidth} ${icon.viewportHeight}" width="${icon.defaultWidthDp ?? 24}" height="${icon.defaultHeightDp ?? 24}">\n${body}\n</svg>`;
}

export function toAndroidVectorXml(icon: SduiVectorIcon): string {
  const renderPath = (p: SduiVectorPath, indent: string) => {
    const attrs: string[] = [`android:pathData="${escapeXmlAttr(p.pathData)}"`];
    const fill = refToExportHex(p.fillColor, "#FF000000");
    if (fill) attrs.push(`android:fillColor="${fill}"`);
    if (p.fillAlpha != null && p.fillAlpha !== 1) attrs.push(`android:fillAlpha="${p.fillAlpha}"`);
    if (p.fillType === "evenOdd") attrs.push(`android:fillType="evenOdd"`);
    if ((p.strokeWidth ?? 0) > 0 && p.strokeColor) {
      attrs.push(`android:strokeColor="${refToExportHex(p.strokeColor, "#FF000000") ?? "#FF000000"}"`);
      attrs.push(`android:strokeWidth="${p.strokeWidth}"`);
      if (p.strokeCap && p.strokeCap !== "butt") attrs.push(`android:strokeLineCap="${p.strokeCap}"`);
      if (p.strokeJoin && p.strokeJoin !== "miter") attrs.push(`android:strokeLineJoin="${p.strokeJoin}"`);
    }
    return `${indent}<path ${attrs.join(" ")} />`;
  };

  const renderGroup = (g: SduiVectorGroup, indent: string): string => {
    const attrs: string[] = [];
    if (g.name) attrs.push(`android:name="${escapeXmlAttr(g.name)}"`);
    if (g.translateX) attrs.push(`android:translateX="${g.translateX}"`);
    if (g.translateY) attrs.push(`android:translateY="${g.translateY}"`);
    if ((g.scaleX ?? 1) !== 1) attrs.push(`android:scaleX="${g.scaleX}"`);
    if ((g.scaleY ?? 1) !== 1) attrs.push(`android:scaleY="${g.scaleY}"`);
    if (g.rotation) attrs.push(`android:rotation="${g.rotation}"`);
    if (g.pivotX) attrs.push(`android:pivotX="${g.pivotX}"`);
    if (g.pivotY) attrs.push(`android:pivotY="${g.pivotY}"`);
    const children = [
      ...(g.paths ?? []).map((p) => renderPath(p, `${indent}  `)),
      ...(g.groups ?? []).map((sub) => renderGroup(sub, `${indent}  `)),
    ].join("\n");
    return `${indent}<group${attrs.length ? " " + attrs.join(" ") : ""}>\n${children}\n${indent}</group>`;
  };

  const body = [
    ...(icon.paths ?? []).map((p) => renderPath(p, "  ")),
    ...(icon.groups ?? []).map((g) => renderGroup(g, "  ")),
  ].join("\n");

  return `<vector xmlns:android="http://schemas.android.com/apk/res/android"\n    android:width="${icon.defaultWidthDp ?? 24}dp"\n    android:height="${icon.defaultHeightDp ?? 24}dp"\n    android:viewportWidth="${icon.viewportWidth}"\n    android:viewportHeight="${icon.viewportHeight}"${icon.autoMirrored ? `\n    android:autoMirrored="true"` : ""}>\n${body}\n</vector>`;
}

