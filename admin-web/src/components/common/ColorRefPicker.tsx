"use client";

import React, { useMemo, useRef, useState } from "react";
import { RotateCcw, Search } from "lucide-react";
import { toCssColor, toHex6ForInput } from "@/components/common/VectorIconPreview";
import { StudioFloatingPopover, StudioSegmented } from "@/components/ui/StudioPrimitives";
import { COLOR_TOKENS, type ColorTokenName, type SduiColorPalette, type SduiColorRef } from "@/lib/sdui/schema";

export function ColorRefPicker({
  label,
  value,
  palette,
  onChange,
}: {
  label: string;
  value: SduiColorRef | null | undefined;
  palette: SduiColorPalette;
  onChange: (next: SduiColorRef | null) => void;
}) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const containerRef = useRef<HTMLDivElement>(null);

  const mode = value?.token
    ? "token"
    : value?.lightHex || value?.darkHex
      ? "hex"
      : "none";

  const previewHex = useMemo(() => {
    if (mode === "token") {
      return toCssColor(palette[value?.token as ColorTokenName] ?? "#047857", value?.alpha ?? 1);
    }
    if (mode === "hex") {
      return toCssColor(value?.lightHex || value?.darkHex || "#047857", value?.alpha ?? 1);
    }
    return null;
  }, [mode, palette, value]);

  const filteredTokens = useMemo(() => {
    const q = query.trim().toLowerCase();
    return q ? COLOR_TOKENS.filter((t) => t.toLowerCase().includes(q)) : COLOR_TOKENS;
  }, [query]);

  return (
    <div ref={containerRef} className="relative">
      <div className="flex items-center justify-between gap-2 rounded-lg border border-white/[0.07] bg-[#16161a] px-2.5 py-1.5">
        <span className="truncate text-[11px] font-medium text-zinc-300">{label}</span>
        <div className="flex shrink-0 items-center gap-1">
          <button
            type="button"
            onClick={() => {
              setQuery("");
              setOpen((v) => !v);
            }}
            className="flex items-center gap-1.5 rounded-md border border-white/[0.08] bg-[#0e0e12] px-2 py-0.5 text-[11px] text-zinc-200 transition hover:border-white/[0.2]"
          >
            {previewHex ? (
              <span
                className="h-3 w-3 shrink-0 rounded-full border border-white/25"
                style={{ backgroundColor: previewHex }}
              />
            ) : (
              <span className="h-3 w-3 shrink-0 rounded-full border border-dashed border-zinc-500" />
            )}
            <span className="studio-mono max-w-28 truncate">
              {mode === "token"
                ? value?.token
                : mode === "hex"
                  ? (value?.lightHex || value?.darkHex)
                  : "Inherit"}
            </span>
          </button>
          {mode !== "none" && (
            <button
              type="button"
              onClick={() => onChange(null)}
              title="Reset to default"
              className="rounded p-1 text-zinc-500 hover:bg-white/[0.05] hover:text-zinc-200"
            >
              <RotateCcw className="h-3 w-3" />
            </button>
          )}
        </div>
      </div>

      <StudioFloatingPopover
        open={open}
        anchorRef={containerRef}
        align="right"
        width={288}
        onClose={() => setOpen(false)}
      >
        <div className="p-2.5 text-xs">
          <div className="mb-2 flex items-center justify-between gap-2">
            <StudioSegmented<"none" | "token" | "hex">
              value={mode}
              size="xs"
              className="flex-1"
              options={[
                { value: "none", label: "Inherit" },
                { value: "token", label: "Token" },
                { value: "hex", label: "Custom" },
              ]}
              onChange={(m) => {
                if (m === "none") onChange(null);
                else if (m === "token") onChange({ token: value?.token || "primary", alpha: value?.alpha ?? 1 });
                else {
                  onChange({
                    lightHex: value?.lightHex || palette.primary,
                    darkHex: value?.darkHex || palette.primary,
                    alpha: value?.alpha ?? 1,
                  });
                }
              }}
            />
          </div>

          {mode === "token" && (
            <div className="space-y-2">
              <div className="relative">
                <Search className="pointer-events-none absolute left-2 top-2 h-3 w-3 text-zinc-500" />
                <input
                  type="text"
                  autoFocus
                  value={query}
                  onChange={(e) => setQuery(e.target.value)}
                  placeholder="Filter 48 palette tokens..."
                  className="w-full rounded-md border border-white/[0.08] bg-[#0b0b0e] py-1 pl-6 pr-2 text-[11px] text-zinc-100 outline-none focus:border-emerald-500/60"
                />
              </div>
              <div className="grid max-h-48 grid-cols-2 gap-1 overflow-y-auto pr-0.5">
                {filteredTokens.map((tok) => {
                  const selected = value?.token === tok;
                  return (
                    <button
                      key={tok}
                      type="button"
                      onClick={() => {
                        onChange({ ...value, token: tok, lightHex: null, darkHex: null });
                        setOpen(false);
                      }}
                      className={`flex items-center gap-1.5 rounded-md border px-1.5 py-1 text-left transition ${
                        selected
                          ? "border-emerald-500/60 bg-emerald-500/15 text-emerald-200"
                          : "border-white/[0.05] bg-[#0d0d11] text-zinc-300 hover:border-white/[0.15]"
                      }`}
                    >
                      <span
                        className="h-3.5 w-3.5 shrink-0 rounded-full border border-white/25"
                        style={{ backgroundColor: toCssColor(palette[tok]) ?? palette[tok] }}
                      />
                      <span className="studio-mono truncate text-[10px]">{tok}</span>
                    </button>
                  );
                })}
              </div>
            </div>
          )}

          {mode === "hex" && (
            <div className="grid grid-cols-2 gap-2">
              <label className="space-y-1">
                <span className="text-[10px] text-amber-300">Light Hex</span>
                <div className="flex items-center gap-1.5 rounded-md border border-white/[0.08] bg-[#0b0b0e] px-1.5 py-1">
                  <input
                    type="color"
                    value={toHex6ForInput(value?.lightHex, "#047857")}
                    onChange={(e) => onChange({ ...value, token: null, lightHex: e.target.value.toUpperCase() })}
                    className="h-4 w-4 cursor-pointer border-0 bg-transparent p-0"
                  />
                  <input
                    type="text"
                    value={value?.lightHex ?? ""}
                    onChange={(e) => onChange({ ...value, token: null, lightHex: e.target.value.toUpperCase() })}
                    className="studio-mono w-full bg-transparent text-[11px] text-zinc-100 outline-none"
                  />
                </div>
              </label>
              <label className="space-y-1">
                <span className="text-[10px] text-indigo-300">Dark Hex</span>
                <div className="flex items-center gap-1.5 rounded-md border border-white/[0.08] bg-[#0b0b0e] px-1.5 py-1">
                  <input
                    type="color"
                    value={toHex6ForInput(value?.darkHex || value?.lightHex, "#34D399")}
                    onChange={(e) => onChange({ ...value, token: null, darkHex: e.target.value.toUpperCase() })}
                    className="h-4 w-4 cursor-pointer border-0 bg-transparent p-0"
                  />
                  <input
                    type="text"
                    value={value?.darkHex ?? ""}
                    onChange={(e) => onChange({ ...value, token: null, darkHex: e.target.value.toUpperCase() })}
                    className="studio-mono w-full bg-transparent text-[11px] text-zinc-100 outline-none"
                  />
                </div>
              </label>
            </div>
          )}

          {mode !== "none" && (
            <div className="mt-2.5 flex items-center gap-2 border-t border-white/[0.06] pt-2">
              <span className="text-[10px] text-zinc-400">Opacity</span>
              <input
                type="range"
                min={0}
                max={1}
                step={0.05}
                value={value?.alpha ?? 1}
                onChange={(e) => onChange({ ...value, alpha: Number(e.target.value) })}
                className="h-1 flex-1 accent-emerald-500"
              />
              <span className="studio-mono w-8 text-right text-[10px] text-zinc-300">
                {((value?.alpha ?? 1) * 100).toFixed(0)}%
              </span>
            </div>
          )}
        </div>
      </StudioFloatingPopover>
    </div>
  );
}
