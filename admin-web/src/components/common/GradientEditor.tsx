"use client";

import React from "react";
import { Plus, Trash2 } from "lucide-react";
import { resolveColorRefHex } from "@/components/common/VectorIconPreview";
import type { SduiColorPalette, SduiGradient } from "@/lib/sdui/schema";
import { ColorRefPicker } from "./ColorRefPicker";

export function GradientEditor({
  value,
  palette,
  mode,
  onChange,
}: {
  value: SduiGradient | null | undefined;
  palette: SduiColorPalette;
  mode: "light" | "dark";
  onChange: (next: SduiGradient | null) => void;
}) {
  if (!value) {
    return (
      <div className="flex items-center justify-between rounded-lg border border-white/[0.07] bg-[#16161a] px-2.5 py-1.5">
        <span className="text-[11px] font-medium text-zinc-400">Gradient Fill: None</span>
        <button
          type="button"
          onClick={() =>
            onChange({
              angleDeg: 135,
              colors: [{ token: "inverseSurface", alpha: 1 }, { token: "primary", alpha: 1 }],
            })
          }
          className="rounded-md border border-emerald-500/30 bg-emerald-500/10 px-2 py-0.5 text-[10.5px] font-medium text-emerald-300 hover:bg-emerald-500/20"
        >
          + Add Gradient
        </button>
      </div>
    );
  }

  const angle = value.angleDeg ?? 135;
  const cssPreview =
    value.colors.length >= 2
      ? `linear-gradient(${angle}deg, ${value.colors
          .map((c) => resolveColorRefHex(c, palette, mode) ?? palette.primary)
          .join(", ")})`
      : palette.primary;

  return (
    <div className="space-y-2 rounded-xl border border-white/[0.08] bg-[#16161a] p-2.5 text-xs">
      <div className="flex items-center justify-between">
        <span className="text-[11px] font-semibold text-zinc-200">Gradient Fill</span>
        <button
          type="button"
          onClick={() => onChange(null)}
          className="text-[10.5px] text-zinc-400 hover:text-red-300"
        >
          Remove
        </button>
      </div>

      <div className="h-5 w-full rounded-lg border border-white/[0.1]" style={{ background: cssPreview }} />

      <div className="flex items-center gap-2">
        <span className="text-[10px] text-zinc-400">Angle</span>
        <input
          type="range"
          min={0}
          max={360}
          step={15}
          value={angle}
          onChange={(e) => onChange({ ...value, angleDeg: Number(e.target.value) })}
          className="h-1 flex-1 accent-emerald-500"
        />
        <span className="studio-mono w-9 text-right text-[10px] text-zinc-300">{angle}°</span>
      </div>

      <div className="space-y-1.5">
        {value.colors.map((stop, idx) => (
          <div key={idx} className="flex items-center gap-1.5">
            <div className="min-w-0 flex-1">
              <ColorRefPicker
                label={`Stop ${idx + 1}`}
                value={stop}
                palette={palette}
                onChange={(nextStop) => {
                  const nextColors = [...value.colors];
                  nextColors[idx] = nextStop ?? { token: "primary", alpha: 1 };
                  onChange({ ...value, colors: nextColors });
                }}
              />
            </div>
            {value.colors.length > 2 && (
              <button
                type="button"
                onClick={() =>
                  onChange({
                    ...value,
                    colors: value.colors.filter((_, i) => i !== idx),
                  })
                }
                className="rounded p-1 text-zinc-500 hover:text-red-300"
              >
                <Trash2 className="h-3.5 w-3.5" />
              </button>
            )}
          </div>
        ))}
        {value.colors.length < 4 && (
          <button
            type="button"
            onClick={() =>
              onChange({
                ...value,
                colors: [...value.colors, { token: "tertiary", alpha: 1 }],
              })
            }
            className="flex items-center gap-1 text-[10.5px] font-medium text-emerald-400 hover:text-emerald-300"
          >
            <Plus className="h-3 w-3" /> Add Color Stop
          </button>
        )}
      </div>
    </div>
  );
}
