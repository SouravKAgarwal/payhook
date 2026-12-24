"use client";

import React, { useState } from "react";
import { Link2, Unlink2 } from "lucide-react";
import type { SduiModifierStyle } from "@/lib/sdui/schema";

export function BoxModelEditor({
  style,
  onPatch,
}: {
  style: SduiModifierStyle;
  onPatch: (patch: Partial<SduiModifierStyle>) => void;
}) {
  const [linkMargin, setLinkMargin] = useState(false);
  const [linkPadding, setLinkPadding] = useState(false);

  const setMargin = (side: "Top" | "End" | "Bottom" | "Start", raw: string) => {
    const val = raw === "" ? null : Number(raw);
    if (linkMargin) {
      onPatch({ marginTopDp: val, marginEndDp: val, marginBottomDp: val, marginStartDp: val });
    } else {
      onPatch({ [`margin${side}Dp`]: val } as Partial<SduiModifierStyle>);
    }
  };

  const setPadding = (side: "Top" | "End" | "Bottom" | "Start", raw: string) => {
    const val = raw === "" ? null : Number(raw);
    if (linkPadding) {
      onPatch({ paddingTopDp: val, paddingEndDp: val, paddingBottomDp: val, paddingStartDp: val });
    } else {
      onPatch({ [`padding${side}Dp`]: val } as Partial<SduiModifierStyle>);
    }
  };

  const inputCls =
    "studio-mono w-9 rounded bg-transparent text-center text-[10.5px] text-zinc-100 outline-none hover:bg-white/[0.06] focus:bg-[#09090b] focus:ring-1 focus:ring-emerald-500/60";

  return (
    <div className="space-y-2 rounded-xl border border-white/[0.07] bg-[#16161a] p-2.5">
      <div className="flex items-center justify-between text-[10.5px]">
        <span className="font-semibold text-zinc-300">Box Spacing (dp)</span>
        <div className="flex items-center gap-2 text-[10px] text-zinc-500">
          <button
            type="button"
            onClick={() => setLinkMargin((v) => !v)}
            className={`flex items-center gap-1 rounded px-1.5 py-0.5 ${
              linkMargin ? "bg-emerald-500/15 text-emerald-300" : "hover:bg-white/[0.05]"
            }`}
            title="Link all margin sides"
          >
            {linkMargin ? <Link2 className="h-2.5 w-2.5" /> : <Unlink2 className="h-2.5 w-2.5" />}M
          </button>
          <button
            type="button"
            onClick={() => setLinkPadding((v) => !v)}
            className={`flex items-center gap-1 rounded px-1.5 py-0.5 ${
              linkPadding ? "bg-emerald-500/15 text-emerald-300" : "hover:bg-white/[0.05]"
            }`}
            title="Link all padding sides"
          >
            {linkPadding ? <Link2 className="h-2.5 w-2.5" /> : <Unlink2 className="h-2.5 w-2.5" />}P
          </button>
        </div>
      </div>

      {/* Outer Margin Box */}
      <div className="relative rounded-xl border border-dashed border-zinc-600/70 bg-[#0e0e12] px-6 py-5">
        <span className="pointer-events-none absolute left-2 top-1 text-[8.5px] font-semibold uppercase tracking-wider text-zinc-500">
          Margin
        </span>

        {/* Margin Top / Bottom */}
        <input
          type="number"
          value={style.marginTopDp ?? ""}
          placeholder="0"
          onChange={(e) => setMargin("Top", e.target.value)}
          className={`${inputCls} absolute left-1/2 top-0.5 -translate-x-1/2`}
        />
        <input
          type="number"
          value={style.marginBottomDp ?? ""}
          placeholder="0"
          onChange={(e) => setMargin("Bottom", e.target.value)}
          className={`${inputCls} absolute bottom-0.5 left-1/2 -translate-x-1/2`}
        />
        {/* Margin Start / End */}
        <input
          type="number"
          value={style.marginStartDp ?? ""}
          placeholder="0"
          onChange={(e) => setMargin("Start", e.target.value)}
          className={`${inputCls} absolute left-0.5 top-1/2 -translate-y-1/2 !w-5`}
        />
        <input
          type="number"
          value={style.marginEndDp ?? ""}
          placeholder="0"
          onChange={(e) => setMargin("End", e.target.value)}
          className={`${inputCls} absolute right-0.5 top-1/2 -translate-y-1/2 !w-5`}
        />

        {/* Inner Padding Box */}
        <div className="relative rounded-lg border border-emerald-500/35 bg-emerald-500/[0.06] px-6 py-5">
          <span className="pointer-events-none absolute left-1.5 top-1 text-[8.5px] font-semibold uppercase tracking-wider text-emerald-400/80">
            Pad
          </span>

          <input
            type="number"
            value={style.paddingTopDp ?? ""}
            placeholder="0"
            onChange={(e) => setPadding("Top", e.target.value)}
            className={`${inputCls} absolute left-1/2 top-0.5 -translate-x-1/2`}
          />
          <input
            type="number"
            value={style.paddingBottomDp ?? ""}
            placeholder="0"
            onChange={(e) => setPadding("Bottom", e.target.value)}
            className={`${inputCls} absolute bottom-0.5 left-1/2 -translate-x-1/2`}
          />
          <input
            type="number"
            value={style.paddingStartDp ?? ""}
            placeholder="0"
            onChange={(e) => setPadding("Start", e.target.value)}
            className={`${inputCls} absolute left-0.5 top-1/2 -translate-y-1/2 !w-5`}
          />
          <input
            type="number"
            value={style.paddingEndDp ?? ""}
            placeholder="0"
            onChange={(e) => setPadding("End", e.target.value)}
            className={`${inputCls} absolute right-0.5 top-1/2 -translate-y-1/2 !w-5`}
          />

          <div className="h-3.5 rounded bg-white/[0.05]" />
        </div>
      </div>
    </div>
  );
}
