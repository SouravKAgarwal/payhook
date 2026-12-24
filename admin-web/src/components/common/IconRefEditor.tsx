"use client";

import React, { useMemo, useRef, useState } from "react";
import { Paintbrush2, Search, X } from "lucide-react";
import { StudioFloatingPopover, StudioSegmented } from "@/components/ui/StudioPrimitives";
import { useStudioStore } from "@/lib/state/useStudioStore";
import type { SduiColorPalette, SduiIconBadgeStyle, SduiIconRef, SduiVectorIcon } from "@/lib/sdui/schema";
import { ColorRefPicker } from "./ColorRefPicker";
import { SduiIconPreview, VectorGlyphSvg } from "./VectorIconPreview";

export function IconRefEditor({
  label,
  value,
  iconsMap,
  palette,
  mode,
  allowNull = true,
  onChange,
}: {
  label: string;
  value: SduiIconRef | null | undefined;
  iconsMap: Record<string, SduiVectorIcon>;
  palette: SduiColorPalette;
  mode: "light" | "dark";
  allowNull?: boolean;
  onChange: (next: SduiIconRef | null) => void;
}) {
  const setSidebarTab = useStudioStore((s) => s.setSidebarTab);
  const [gridOpen, setGridOpen] = useState(false);
  const [query, setQuery] = useState("");
  const triggerRef = useRef<HTMLButtonElement>(null);

  const iconList = useMemo(
    () =>
      Object.values(iconsMap)
        .filter((i) => {
          const q = query.trim().toLowerCase();
          if (!q) return true;
          return i.id.toLowerCase().includes(q) || (i.label ?? "").toLowerCase().includes(q);
        })
        .sort((a, b) => a.id.localeCompare(b.id)),
    [iconsMap, query],
  );

  if (!value) {
    return (
      <div className="flex items-center justify-between rounded-lg border border-white/[0.07] bg-[#16161a] px-2.5 py-1.5">
        <span className="text-[11px] text-zinc-400">{label}: None</span>
        <button
          type="button"
          onClick={() => onChange({ iconId: Object.keys(iconsMap).sort()[0] || "ic_home", sizeDp: 22 })}
          className="rounded-md border border-emerald-500/30 bg-emerald-500/10 px-2 py-0.5 text-[10.5px] font-medium text-emerald-300 hover:bg-emerald-500/20"
        >
          + Attach
        </button>
      </div>
    );
  }

  const badge: SduiIconBadgeStyle = value.badge ?? {
    shape: "none",
    containerSizeDp: 36,
    cornerRadiusDp: 10,
    borderWidthDp: 0,
  };

  return (
    <div className="relative space-y-2 rounded-xl border border-white/[0.08] bg-[#16161a] p-2.5">
      <div className="flex items-center justify-between gap-2">
        <button
          ref={triggerRef}
          type="button"
          onClick={() => {
            setQuery("");
            setGridOpen((v) => !v);
          }}
          className="flex min-w-0 flex-1 items-center gap-2 rounded-lg border border-white/[0.08] bg-[#0e0e12] p-1.5 text-left transition hover:border-emerald-500/40"
        >
          <div className="flex h-8 w-8 shrink-0 items-center justify-center rounded-md border border-white/[0.07] bg-[#18181d]">
            <SduiIconPreview iconRef={value} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={18} />
          </div>
          <div className="min-w-0 flex-1">
            <div className="truncate text-[11px] font-semibold text-zinc-200">{label}</div>
            <div className="studio-mono truncate text-[10px] text-emerald-400">
              {value.iconId || (value.customVector ? `inline:${value.customVector.id}` : "Choose icon ▾")}
            </div>
          </div>
        </button>

        <div className="flex shrink-0 items-center gap-1">
          <input
            type="number"
            min={8}
            max={160}
            value={value.sizeDp ?? 22}
            onChange={(e) => onChange({ ...value, sizeDp: Number(e.target.value) || 22 })}
            title="Icon size (dp)"
            className="studio-mono w-12 rounded-md border border-white/[0.08] bg-[#0e0e12] px-1.5 py-1.5 text-center text-[11px] text-zinc-100"
          />
          <button
            type="button"
            onClick={() => setSidebarTab("icons")}
            title="Open Vector Studio"
            className="rounded-md border border-emerald-500/30 bg-emerald-500/10 p-1.5 text-emerald-300 hover:bg-emerald-500/20"
          >
            <Paintbrush2 className="h-3.5 w-3.5" />
          </button>
          {allowNull && (
            <button
              type="button"
              onClick={() => onChange(null)}
              title="Detach icon"
              className="rounded-md border border-white/[0.08] bg-[#0e0e12] p-1.5 text-zinc-500 hover:text-red-300"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          )}
        </div>
      </div>

      {/* Portalized Visual SVG Icon Picker Grid */}
      <StudioFloatingPopover
        open={gridOpen}
        anchorRef={triggerRef}
        align="left"
        width={288}
        onClose={() => setGridOpen(false)}
      >
        <div className="p-2.5 text-xs">
          <div className="relative mb-2">
            <Search className="pointer-events-none absolute left-2 top-2 h-3 w-3 text-zinc-500" />
            <input
              type="text"
              autoFocus
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Search vector icons..."
              className="w-full rounded-md border border-white/[0.08] bg-[#0b0b0e] py-1 pl-6 pr-2 text-[11px] text-zinc-100 outline-none focus:border-emerald-500/60"
            />
          </div>
          <div className="grid max-h-52 grid-cols-5 gap-1.5 overflow-y-auto pr-0.5">
            {iconList.map((ico) => {
              const active = ico.id === value.iconId;
              return (
                <button
                  key={ico.id}
                  type="button"
                  title={ico.label ? `${ico.label} (${ico.id})` : ico.id}
                  onClick={() => {
                    onChange({ ...value, iconId: ico.id, customVector: null });
                    setGridOpen(false);
                  }}
                  className={`flex flex-col items-center justify-center rounded-lg border p-1.5 transition ${
                    active
                      ? "border-emerald-500 bg-emerald-500/20"
                      : "border-white/[0.06] bg-[#0e0e12] hover:border-white/[0.2]"
                  }`}
                >
                  <VectorGlyphSvg icon={ico} sizePx={18} palette={palette} mode={mode} tintHex={palette.onSurface} />
                </button>
              );
            })}
          </div>
          <button
            type="button"
            onClick={() => {
              setGridOpen(false);
              setSidebarTab("icons");
            }}
            className="mt-2 w-full rounded-lg border border-emerald-500/30 bg-emerald-500/10 py-1.5 text-[11px] font-medium text-emerald-300 hover:bg-emerald-500/20"
          >
            + Import Custom SVG / XML
          </button>
        </div>
      </StudioFloatingPopover>

      <ColorRefPicker
        label="Tint"
        value={value.tint}
        palette={palette}
        onChange={(tint) => onChange({ ...value, tint })}
      />

      <div className="space-y-1.5 rounded-lg border border-white/[0.06] bg-[#0e0e12] p-2">
        <div className="flex items-center justify-between gap-2">
          <span className="text-[10.5px] font-medium text-zinc-400">Badge</span>
          <StudioSegmented<"none" | "circle" | "squircle" | "rounded">
            value={(badge.shape as "none" | "circle" | "squircle" | "rounded") || "none"}
            size="xs"
            options={[
              { value: "none", label: "None" },
              { value: "circle", label: "Circle" },
              { value: "squircle", label: "Sq" },
              { value: "rounded", label: "Box" },
            ]}
            onChange={(shape) => {
              if (shape === "none") onChange({ ...value, badge: null });
              else onChange({ ...value, badge: { ...badge, shape } });
            }}
          />
        </div>

        {badge.shape && badge.shape !== "none" && (
          <div className="space-y-1.5 pt-1">
            <div className="grid grid-cols-3 gap-1.5">
              <label className="space-y-0.5">
                <span className="text-[9.5px] text-zinc-500">Size dp</span>
                <input
                  type="number"
                  min={16}
                  max={120}
                  value={badge.containerSizeDp ?? 36}
                  onChange={(e) => onChange({ ...value, badge: { ...badge, containerSizeDp: Number(e.target.value) || 36 } })}
                  className="studio-mono w-full rounded border border-white/[0.08] bg-[#16161a] px-1.5 py-1 text-[10.5px] text-zinc-100"
                />
              </label>
              <label className="space-y-0.5">
                <span className="text-[9.5px] text-zinc-500">Radius</span>
                <input
                  type="number"
                  min={0}
                  max={60}
                  value={badge.cornerRadiusDp ?? 10}
                  onChange={(e) => onChange({ ...value, badge: { ...badge, cornerRadiusDp: Number(e.target.value) || 10 } })}
                  className="studio-mono w-full rounded border border-white/[0.08] bg-[#16161a] px-1.5 py-1 text-[10.5px] text-zinc-100"
                />
              </label>
              <label className="space-y-0.5">
                <span className="text-[9.5px] text-zinc-500">Stroke</span>
                <input
                  type="number"
                  min={0}
                  max={6}
                  step={0.5}
                  value={badge.borderWidthDp ?? 0}
                  onChange={(e) => onChange({ ...value, badge: { ...badge, borderWidthDp: Number(e.target.value) || 0 } })}
                  className="studio-mono w-full rounded border border-white/[0.08] bg-[#16161a] px-1.5 py-1 text-[10.5px] text-zinc-100"
                />
              </label>
            </div>
            <ColorRefPicker
              label="Badge Fill"
              value={badge.backgroundColor}
              palette={palette}
              onChange={(backgroundColor) => onChange({ ...value, badge: { ...badge, backgroundColor } })}
            />
            {(badge.borderWidthDp ?? 0) > 0 && (
              <ColorRefPicker
                label="Badge Stroke"
                value={badge.borderColor}
                palette={palette}
                onChange={(borderColor) => onChange({ ...value, badge: { ...badge, borderColor } })}
              />
            )}
          </div>
        )}
      </div>
    </div>
  );
}
