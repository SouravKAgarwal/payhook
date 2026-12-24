"use client";

import React, { useMemo, useState } from "react";
import { Check, Code2, Copy, Plus, Search, Trash2, Upload } from "lucide-react";
import { ColorRefPicker } from "@/components/common/ColorRefPicker";
import { SduiIconPreview, VectorGlyphSvg } from "@/components/common/VectorIconPreview";
import { StudioSection, StudioSelect } from "@/components/ui/StudioPrimitives";
import { parseSvgOrVectorXml, toAndroidVectorXml, toSvgMarkup } from "@/lib/sdui/iconConverter";
import type { SduiVectorGroup, SduiVectorIcon, SduiVectorPath } from "@/lib/sdui/schema";
import { collectIconUsages, useStudioStore } from "@/lib/state/useStudioStore";

const STARTER_TEMPLATES: Array<{ label: string; id: string; svg: string }> = [
  {
    id: "ic_custom_verified",
    label: "Verified Shield",
    svg: `<svg viewBox="0 0 24 24" fill="currentColor"><path d="M12 2L4 5v6.09c0 5.05 3.41 9.76 8 10.91 4.59-1.15 8-5.86 8-10.91V5l-8-3zm-1.06 13.54L7.4 12l1.41-1.41 2.12 2.12 4.24-4.24 1.41 1.41-5.64 5.66z"/></svg>`,
  },
  {
    id: "ic_custom_bolt",
    label: "Instant Bolt",
    svg: `<svg viewBox="0 0 24 24" fill="currentColor"><path d="M13 2L3 14h9l-1 8 10-12h-9l1-8z"/></svg>`,
  },
  {
    id: "ic_custom_store",
    label: "Storefront",
    svg: `<svg viewBox="0 0 24 24" fill="currentColor"><path d="M4 6V4h16v2H4zm0 14v-6H3v-2l1-5h16l1 5v2h-1v6h-2v-6h-4v6H4zm2-2h6v-4H6v4z"/></svg>`,
  },
];

export function VectorIconStudio() {
  const bundle = useStudioStore((s) => s.bundle);
  const previewThemeMode = useStudioStore((s) => s.previewThemeMode);
  const upsertVectorIcon = useStudioStore((s) => s.upsertVectorIcon);
  const deleteVectorIcon = useStudioStore((s) => s.deleteVectorIcon);
  const pushToast = useStudioStore((s) => s.pushToast);

  const palette = previewThemeMode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;
  const iconList = useMemo(() => Object.values(bundle.icons).sort((a, b) => a.id.localeCompare(b.id)), [bundle.icons]);

  const [query, setQuery] = useState("");
  const [categoryFilter, setCategoryFilter] = useState("all");
  const [selectedId, setSelectedId] = useState<string>(iconList[0]?.id ?? "");
  const [copiedType, setCopiedType] = useState<"svg" | "xml" | null>(null);

  const [importOpen, setImportOpen] = useState(false);
  const [importId, setImportId] = useState("ic_custom_badge");
  const [importLabel, setImportLabel] = useState("Custom Icon");
  const [importCode, setImportCode] = useState(STARTER_TEMPLATES[0].svg);
  const [importError, setImportError] = useState<string | null>(null);

  const categories = useMemo(() => {
    const set = new Set<string>(["all"]);
    for (const icon of iconList) set.add(icon.category || "general");
    return Array.from(set);
  }, [iconList]);

  const filteredIcons = useMemo(() => {
    const q = query.trim().toLowerCase();
    return iconList.filter((icon) => {
      if (categoryFilter !== "all" && (icon.category || "general") !== categoryFilter) return false;
      if (!q) return true;
      return icon.id.toLowerCase().includes(q) || (icon.label ?? "").toLowerCase().includes(q);
    });
  }, [iconList, categoryFilter, query]);

  const selectedIcon: SduiVectorIcon | undefined = bundle.icons[selectedId] ?? iconList[0];
  const usages = useMemo(
    () => (selectedIcon ? collectIconUsages(bundle, selectedIcon.id) : []),
    [bundle, selectedIcon],
  );

  const handleImportSubmit = () => {
    setImportError(null);
    const cleanId = importId.trim().replace(/[^a-zA-Z0-9_]/g, "_").toLowerCase();
    if (!cleanId) {
      setImportError("Icon ID cannot be empty.");
      return;
    }
    try {
      const parsed = parseSvgOrVectorXml(importCode, {
        id: cleanId,
        label: importLabel.trim() || cleanId,
        category: "custom",
      });
      upsertVectorIcon(parsed);
      setSelectedId(parsed.id);
      setImportOpen(false);
      pushToast(`Saved vector icon ${parsed.id}`, "success");
    } catch (err) {
      setImportError(err instanceof Error ? err.message : "Failed to parse SVG / Vector XML.");
    }
  };

  const handleFileUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const text = await file.text();
    const baseName = file.name.replace(/\.(svg|xml)$/i, "").replace(/[^a-zA-Z0-9_]/g, "_").toLowerCase();
    setImportId(baseName.startsWith("ic_") ? baseName : `ic_${baseName}`);
    setImportLabel(file.name);
    setImportCode(text);
  };

  const copyAs = async (kind: "svg" | "xml") => {
    if (!selectedIcon) return;
    const content = kind === "svg" ? toSvgMarkup(selectedIcon) : toAndroidVectorXml(selectedIcon);
    await navigator.clipboard.writeText(content);
    setCopiedType(kind);
    pushToast(`Copied ${kind.toUpperCase()} for ${selectedIcon.id}`, "success");
    setTimeout(() => setCopiedType(null), 1400);
  };

  const updateSelectedIcon = (patch: Partial<SduiVectorIcon>) => {
    if (!selectedIcon) return;
    upsertVectorIcon({ ...selectedIcon, ...patch });
  };

  const updatePathAt = (idx: number, patch: Partial<SduiVectorPath>) => {
    if (!selectedIcon) return;
    const nextPaths = [...(selectedIcon.paths ?? [])];
    nextPaths[idx] = { ...nextPaths[idx], ...patch };
    upsertVectorIcon({ ...selectedIcon, paths: nextPaths });
  };

  const updateGroupAt = (idx: number, patch: Partial<SduiVectorGroup>) => {
    if (!selectedIcon) return;
    const nextGroups = [...(selectedIcon.groups ?? [])];
    nextGroups[idx] = { ...nextGroups[idx], ...patch };
    upsertVectorIcon({ ...selectedIcon, groups: nextGroups });
  };

  return (
    <div className="flex h-full flex-col overflow-hidden bg-[#111114] text-xs">
      {/* Header */}
      <div className="space-y-2 border-b border-white/[0.07] p-3">
        <div className="flex items-center justify-between gap-2">
          <span className="text-[11px] font-semibold uppercase tracking-wider text-zinc-300">
            Vector Studio ({iconList.length})
          </span>
          <button
            type="button"
            onClick={() => setImportOpen((v) => !v)}
            className="flex items-center gap-1 rounded-lg bg-emerald-600 px-2.5 py-1 text-[11px] font-semibold text-white transition hover:bg-emerald-500"
          >
            <Plus className="h-3.5 w-3.5" />
            <span>{importOpen ? "Close" : "Import SVG / XML"}</span>
          </button>
        </div>

        <div className="relative">
          <Search className="pointer-events-none absolute left-2.5 top-2 h-3 w-3 text-zinc-500" />
          <input
            type="text"
            value={query}
            onChange={(e) => setQuery(e.target.value)}
            placeholder="Filter vectors..."
            className="w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] py-1.5 pl-7 pr-2 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
          />
        </div>

        <div className="flex flex-wrap gap-1">
          {categories.map((cat) => (
            <button
              key={cat}
              type="button"
              onClick={() => setCategoryFilter(cat)}
              className={`rounded-full px-2 py-0.5 text-[10px] capitalize transition ${
                categoryFilter === cat
                  ? "bg-emerald-500/20 text-emerald-300 ring-1 ring-emerald-500/35"
                  : "bg-white/[0.04] text-zinc-400 hover:text-zinc-200"
              }`}
            >
              {cat}
            </button>
          ))}
        </div>
      </div>

      <div className="flex-1 space-y-3 overflow-y-auto p-3">
        {importOpen && (
          <div className="space-y-2.5 rounded-xl border border-emerald-500/35 bg-emerald-500/[0.06] p-3">
            <div className="flex items-center justify-between">
              <span className="flex items-center gap-1.5 font-semibold text-emerald-300">
                <Code2 className="h-4 w-4" />
                SVG / Vector XML Converter
              </span>
              <label className="flex cursor-pointer items-center gap-1 rounded-md border border-white/[0.1] bg-[#16161a] px-2 py-1 text-[10px] text-zinc-200 hover:border-white/[0.2]">
                <Upload className="h-3 w-3" />
                <span>Upload File</span>
                <input type="file" accept=".svg,.xml" onChange={handleFileUpload} className="hidden" />
              </label>
            </div>

            <div className="flex flex-wrap gap-1">
              {STARTER_TEMPLATES.map((tpl) => (
                <button
                  key={tpl.id}
                  type="button"
                  onClick={() => {
                    setImportId(tpl.id);
                    setImportLabel(tpl.label);
                    setImportCode(tpl.svg);
                  }}
                  className="rounded-md border border-white/[0.08] bg-[#16161a] px-2 py-0.5 text-[10px] text-zinc-300 hover:border-white/[0.2]"
                >
                  {tpl.label}
                </button>
              ))}
            </div>

            <div className="grid grid-cols-2 gap-2">
              <input
                type="text"
                value={importId}
                onChange={(e) => setImportId(e.target.value)}
                placeholder="icon_id"
                className="studio-mono rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
              />
              <input
                type="text"
                value={importLabel}
                onChange={(e) => setImportLabel(e.target.value)}
                placeholder="Label"
                className="rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
              />
            </div>

            <textarea
              rows={5}
              value={importCode}
              onChange={(e) => setImportCode(e.target.value)}
              placeholder="Paste <svg ...> or Android <vector ...> XML here..."
              className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] p-2 text-[11px] text-zinc-100 outline-none focus:border-emerald-500/60"
            />

            {importError && <p className="text-[11px] text-red-400">{importError}</p>}

            <button
              type="button"
              onClick={handleImportSubmit}
              className="w-full rounded-lg bg-emerald-600 py-1.5 text-xs font-semibold text-white hover:bg-emerald-500"
            >
              Parse &amp; Save Vector
            </button>
          </div>
        )}

        {/* Icon Grid */}
        <div className="grid grid-cols-4 gap-1.5">
          {filteredIcons.map((icon) => {
            const active = selectedIcon?.id === icon.id;
            return (
              <button
                key={icon.id}
                type="button"
                onClick={() => setSelectedId(icon.id)}
                title={`${icon.id} (${icon.label || ""})`}
                className={`flex flex-col items-center gap-1 rounded-xl border p-2 transition ${
                  active
                    ? "border-emerald-500/70 bg-emerald-500/15 text-emerald-200"
                    : "border-white/[0.06] bg-[#16161a] text-zinc-300 hover:border-white/[0.16]"
                }`}
              >
                <div
                  className="flex h-8 w-8 items-center justify-center rounded-lg"
                  style={{ backgroundColor: palette.surfaceContainerLowest }}
                >
                  <VectorGlyphSvg icon={icon} sizePx={19} palette={palette} mode={previewThemeMode} />
                </div>
                <span className="studio-mono w-full truncate text-center text-[9px] text-zinc-400">
                  {icon.id.replace(/^ic_/, "")}
                </span>
              </button>
            );
          })}
        </div>

        {/* Selected Icon Inspector & Live Context Matrix */}
        {selectedIcon && (
          <div className="space-y-3 rounded-xl border border-white/[0.08] bg-[#141418] p-3">
            <div className="flex items-start justify-between gap-2">
              <div className="flex items-center gap-2.5">
                <div className="studio-checker flex h-14 w-14 items-center justify-center rounded-xl border border-white/[0.1]">
                  <VectorGlyphSvg icon={selectedIcon} sizePx={36} palette={palette} mode={previewThemeMode} />
                </div>
                <div>
                  <div className="studio-mono text-xs font-bold text-emerald-400">{selectedIcon.id}</div>
                  <div className="text-[10.5px] text-zinc-400">
                    {selectedIcon.viewportWidth}×{selectedIcon.viewportHeight} • {(selectedIcon.paths?.length ?? 0)} path(s),{" "}
                    {(selectedIcon.groups?.length ?? 0)} group(s)
                  </div>
                  <div className="mt-1 flex items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => copyAs("svg")}
                      className="flex items-center gap-1 rounded border border-white/[0.08] bg-white/[0.04] px-1.5 py-0.5 text-[10px] text-zinc-300 hover:border-white/[0.18]"
                    >
                      {copiedType === "svg" ? <Check className="h-2.5 w-2.5 text-emerald-400" /> : <Copy className="h-2.5 w-2.5" />}
                      SVG
                    </button>
                    <button
                      type="button"
                      onClick={() => copyAs("xml")}
                      className="flex items-center gap-1 rounded border border-white/[0.08] bg-white/[0.04] px-1.5 py-0.5 text-[10px] text-zinc-300 hover:border-white/[0.18]"
                    >
                      {copiedType === "xml" ? <Check className="h-2.5 w-2.5 text-emerald-400" /> : <Copy className="h-2.5 w-2.5" />}
                      Android XML
                    </button>
                  </div>
                </div>
              </div>

              {usages.length === 0 && (
                <button
                  type="button"
                  onClick={() => {
                    deleteVectorIcon(selectedIcon.id);
                    pushToast(`Deleted unused vector ${selectedIcon.id}`, "info");
                  }}
                  title="Delete unused icon"
                  className="rounded-lg border border-red-500/30 bg-red-500/10 p-1.5 text-red-300 hover:bg-red-500/20"
                >
                  <Trash2 className="h-3.5 w-3.5" />
                </button>
              )}
            </div>

            {/* Live Rendering Matrix (Light / Dark / Badges) */}
            <div className="grid grid-cols-4 gap-1.5 rounded-lg border border-white/[0.06] bg-[#0b0b0e] p-2">
              <div className="flex flex-col items-center gap-1 rounded p-1.5" style={{ backgroundColor: bundle.theme.lightColors.surface }}>
                <VectorGlyphSvg icon={selectedIcon} sizePx={20} palette={bundle.theme.lightColors} mode="light" />
                <span className="text-[8.5px] text-zinc-500">Light</span>
              </div>
              <div className="flex flex-col items-center gap-1 rounded p-1.5" style={{ backgroundColor: bundle.theme.darkColors.surface }}>
                <VectorGlyphSvg icon={selectedIcon} sizePx={20} palette={bundle.theme.darkColors} mode="dark" />
                <span className="text-[8.5px] text-zinc-400">Dark</span>
              </div>
              <div className="flex flex-col items-center gap-1 rounded p-1.5" style={{ backgroundColor: palette.surface }}>
                <SduiIconPreview
                  iconRef={{ iconId: selectedIcon.id, sizeDp: 16, badge: { shape: "circle", containerSizeDp: 26, backgroundColor: { token: "primaryContainer" } } }}
                  iconsMap={bundle.icons}
                  palette={palette}
                  mode={previewThemeMode}
                  fallbackTintHex={palette.onPrimaryContainer}
                />
                <span className="text-[8.5px] text-zinc-500">Circle</span>
              </div>
              <div className="flex flex-col items-center gap-1 rounded p-1.5" style={{ backgroundColor: palette.surface }}>
                <SduiIconPreview
                  iconRef={{ iconId: selectedIcon.id, sizeDp: 16, badge: { shape: "squircle", containerSizeDp: 26, backgroundColor: { token: "qaTileBg" }, borderColor: { token: "qaTileStroke" }, borderWidthDp: 1 } }}
                  iconsMap={bundle.icons}
                  palette={palette}
                  mode={previewThemeMode}
                  fallbackTintHex={palette.qaTileIcon}
                />
                <span className="text-[8.5px] text-zinc-500">Squircle</span>
              </div>
            </div>

            {usages.length > 0 && (
              <div className="rounded-lg border border-white/[0.06] bg-[#0b0b0e] p-2 text-[10px] text-zinc-400">
                <span className="font-semibold text-zinc-200">Referenced in: </span>
                {usages.join(", ")}
              </div>
            )}

            <div className="grid grid-cols-2 gap-2">
              <label className="space-y-0.5">
                <span className="text-[10px] text-zinc-400">Label</span>
                <input
                  type="text"
                  value={selectedIcon.label ?? ""}
                  onChange={(e) => updateSelectedIcon({ label: e.target.value })}
                  className="w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-xs text-zinc-100"
                />
              </label>
              <div className="space-y-0.5">
                <span className="text-[10px] text-zinc-400">Tint Mode</span>
                <StudioSelect<"token" | "fixed" | "multicolor">
                  value={selectedIcon.tintMode ?? "token"}
                  options={[
                    { value: "token", label: "token (theme)" },
                    { value: "fixed", label: "fixed color" },
                    { value: "multicolor", label: "multicolor paths" },
                  ]}
                  onChange={(tintMode) => updateSelectedIcon({ tintMode })}
                />
              </div>
            </div>

            <div className="grid grid-cols-4 gap-1.5">
              <label className="space-y-0.5">
                <span className="text-[10px] text-zinc-400">View W</span>
                <input
                  type="number"
                  min={1}
                  value={selectedIcon.viewportWidth}
                  onChange={(e) => updateSelectedIcon({ viewportWidth: Number(e.target.value) || 24 })}
                  className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-1.5 py-1 text-[11px] text-zinc-100"
                />
              </label>
              <label className="space-y-0.5">
                <span className="text-[10px] text-zinc-400">View H</span>
                <input
                  type="number"
                  min={1}
                  value={selectedIcon.viewportHeight}
                  onChange={(e) => updateSelectedIcon({ viewportHeight: Number(e.target.value) || 24 })}
                  className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-1.5 py-1 text-[11px] text-zinc-100"
                />
              </label>
              <label className="space-y-0.5">
                <span className="text-[10px] text-zinc-400">Def W dp</span>
                <input
                  type="number"
                  min={8}
                  value={selectedIcon.defaultWidthDp ?? 24}
                  onChange={(e) => updateSelectedIcon({ defaultWidthDp: Number(e.target.value) || 24 })}
                  className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-1.5 py-1 text-[11px] text-zinc-100"
                />
              </label>
              <label className="space-y-0.5">
                <span className="text-[10px] text-zinc-400">Def H dp</span>
                <input
                  type="number"
                  min={8}
                  value={selectedIcon.defaultHeightDp ?? 24}
                  onChange={(e) => updateSelectedIcon({ defaultHeightDp: Number(e.target.value) || 24 })}
                  className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-1.5 py-1 text-[11px] text-zinc-100"
                />
              </label>
            </div>

            <ColorRefPicker
              label="Default Tint"
              value={selectedIcon.defaultTint}
              palette={palette}
              onChange={(defaultTint) => updateSelectedIcon({ defaultTint })}
            />

            <StudioSection title="Paths" badge={selectedIcon.paths?.length ?? 0}>
              <div className="flex justify-end">
                <button
                  type="button"
                  onClick={() =>
                    updateSelectedIcon({
                      paths: [
                        ...(selectedIcon.paths ?? []),
                        {
                          pathData: "M12 2L15 8L22 9L17 14L18 21L12 18L6 21L7 14L2 9L9 8Z",
                          fillColor: { token: "primary", alpha: 1 },
                          fillAlpha: 1,
                          fillType: "nonZero",
                          strokeWidth: 0,
                          strokeAlpha: 1,
                          strokeCap: "round",
                          strokeJoin: "round",
                        },
                      ],
                    })
                  }
                  className="text-[11px] font-medium text-emerald-400 hover:text-emerald-300"
                >
                  + Add Path
                </button>
              </div>

              {(selectedIcon.paths ?? []).map((p, idx) => (
                <div key={idx} className="space-y-2 rounded-lg border border-white/[0.07] bg-[#0d0d11] p-2">
                  <div className="flex items-center justify-between">
                    <span className="text-[10px] font-semibold text-zinc-400">Path #{idx + 1}</span>
                    {((selectedIcon.paths?.length ?? 0) > 1 || (selectedIcon.groups?.length ?? 0) > 0) && (
                      <button
                        type="button"
                        onClick={() => {
                          const next = [...(selectedIcon.paths ?? [])];
                          next.splice(idx, 1);
                          updateSelectedIcon({ paths: next });
                        }}
                        className="text-[10px] text-red-400 hover:text-red-300"
                      >
                        Remove
                      </button>
                    )}
                  </div>
                  <textarea
                    rows={2}
                    value={p.pathData}
                    onChange={(e) => updatePathAt(idx, { pathData: e.target.value })}
                    className="studio-mono w-full rounded-md border border-white/[0.08] bg-[#16161a] p-1.5 text-[10px] text-zinc-200 outline-none focus:border-emerald-500/60"
                  />
                  <div className="grid grid-cols-3 gap-1.5">
                    <StudioSelect<"nonZero" | "evenOdd">
                      value={p.fillType ?? "nonZero"}
                      triggerClassName="!py-1 !text-[10px]"
                      options={[
                        { value: "nonZero", label: "nonZero" },
                        { value: "evenOdd", label: "evenOdd" },
                      ]}
                      onChange={(fillType) => updatePathAt(idx, { fillType })}
                    />
                    <input
                      type="number"
                      step={0.5}
                      min={0}
                      max={12}
                      value={p.strokeWidth ?? 0}
                      onChange={(e) => updatePathAt(idx, { strokeWidth: Number(e.target.value) || 0 })}
                      placeholder="Stroke"
                      className="studio-mono rounded-lg border border-white/[0.08] bg-[#16161a] px-2 py-1 text-[10.5px] text-zinc-100"
                    />
                    <input
                      type="number"
                      step={0.1}
                      min={0}
                      max={1}
                      value={p.fillAlpha ?? 1}
                      onChange={(e) => updatePathAt(idx, { fillAlpha: Number(e.target.value) })}
                      placeholder="Alpha"
                      className="studio-mono rounded-lg border border-white/[0.08] bg-[#16161a] px-2 py-1 text-[10.5px] text-zinc-100"
                    />
                  </div>
                  <ColorRefPicker
                    label={`Path #${idx + 1} Fill`}
                    value={p.fillColor}
                    palette={palette}
                    onChange={(fillColor) => updatePathAt(idx, { fillColor })}
                  />
                  {(p.strokeWidth ?? 0) > 0 && (
                    <ColorRefPicker
                      label={`Path #${idx + 1} Stroke`}
                      value={p.strokeColor}
                      palette={palette}
                      onChange={(strokeColor) => updatePathAt(idx, { strokeColor })}
                    />
                  )}
                </div>
              ))}
            </StudioSection>

            {(selectedIcon.groups?.length ?? 0) > 0 && (
              <StudioSection title="Transform Groups" badge={selectedIcon.groups?.length ?? 0} defaultOpen={false}>
                {(selectedIcon.groups ?? []).map((grp, gIdx) => (
                  <div key={gIdx} className="space-y-2 rounded-lg border border-white/[0.07] bg-[#0d0d11] p-2">
                    <div className="flex items-center justify-between text-[10px] font-semibold text-zinc-300">
                      <span>{grp.name || `Group #${gIdx + 1}`}</span>
                      <span className="text-zinc-500">{grp.paths?.length ?? 0} path(s)</span>
                    </div>
                    <div className="grid grid-cols-3 gap-1.5">
                      <label className="space-y-0.5">
                        <span className="text-[9.5px] text-zinc-500">Rotate°</span>
                        <input
                          type="number"
                          value={grp.rotation ?? 0}
                          onChange={(e) => updateGroupAt(gIdx, { rotation: Number(e.target.value) || 0 })}
                          className="studio-mono w-full rounded border border-white/[0.08] bg-[#16161a] px-1.5 py-1 text-[10.5px] text-zinc-100"
                        />
                      </label>
                      <label className="space-y-0.5">
                        <span className="text-[9.5px] text-zinc-500">Trans X</span>
                        <input
                          type="number"
                          value={grp.translateX ?? 0}
                          onChange={(e) => updateGroupAt(gIdx, { translateX: Number(e.target.value) || 0 })}
                          className="studio-mono w-full rounded border border-white/[0.08] bg-[#16161a] px-1.5 py-1 text-[10.5px] text-zinc-100"
                        />
                      </label>
                      <label className="space-y-0.5">
                        <span className="text-[9.5px] text-zinc-500">Trans Y</span>
                        <input
                          type="number"
                          value={grp.translateY ?? 0}
                          onChange={(e) => updateGroupAt(gIdx, { translateY: Number(e.target.value) || 0 })}
                          className="studio-mono w-full rounded border border-white/[0.08] bg-[#16161a] px-1.5 py-1 text-[10.5px] text-zinc-100"
                        />
                      </label>
                    </div>
                  </div>
                ))}
              </StudioSection>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
