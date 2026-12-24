"use client";

import React, { useMemo, useState } from "react";
import { SCREEN_META, type SduiScreenId } from "@/lib/sdui/schema";
import { resolveTemplate } from "@/lib/sdui/templateResolver";
import { useStudioStore } from "@/lib/state/useStudioStore";
import { SduiPreviewRenderer } from "./SduiPreviewRenderer";

const CATEGORIES = ["All", "Main Tabs", "Onboarding & Lock", "Sheets", "Dialogs"] as const;

export function StoryboardGridView() {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const previewThemeMode = useStudioStore((s) => s.previewThemeMode);
  const simulator = useStudioStore((s) => s.simulator);

  const selectScreen = useStudioStore((s) => s.selectScreen);
  const setCanvasViewMode = useStudioStore((s) => s.setCanvasViewMode);

  const [category, setCategory] = useState<(typeof CATEGORIES)[number]>("All");
  const palette = previewThemeMode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;

  const screens = useMemo(
    () => SCREEN_META.filter((m) => category === "All" || m.category === category),
    [category],
  );

  const resolvedTopBarTitle = resolveTemplate(
    bundle.navigation.topBar.title ?? "PayHook",
    bundle.strings,
    simulator,
  );

  return (
    <div className="h-full overflow-y-auto px-6 pb-24 pt-5">
      <div className="mx-auto max-w-6xl space-y-4">
        <div className="flex flex-wrap items-center justify-between gap-3">
          <div>
            <h2 className="text-sm font-semibold text-zinc-100">All 19 PayHook SDUI Screens</h2>
            <p className="text-xs text-zinc-500">Click any screen card to inspect &amp; edit on the focused canvas</p>
          </div>
          <div className="flex flex-wrap gap-1 rounded-xl border border-white/[0.08] bg-[#111114] p-1">
            {CATEGORIES.map((c) => (
              <button
                key={c}
                type="button"
                onClick={() => setCategory(c)}
                className={`rounded-lg px-2.5 py-1 text-xs font-medium transition ${
                  category === c ? "bg-emerald-500/20 text-emerald-300" : "text-zinc-400 hover:text-zinc-200"
                }`}
              >
                {c}
              </button>
            ))}
          </div>
        </div>

        <div className="grid grid-cols-1 gap-5 sm:grid-cols-2 lg:grid-cols-3 xl:grid-cols-4">
          {screens.map((meta) => {
            const screen = bundle.screens[meta.id];
            const isActive = meta.id === selectedScreenId;
            const isMainTab = meta.id.startsWith("tab_");

            return (
              <button
                key={meta.id}
                type="button"
                onClick={() => {
                  selectScreen(meta.id as SduiScreenId);
                  setCanvasViewMode("single");
                }}
                className={`group flex flex-col overflow-hidden rounded-2xl border text-left transition ${
                  isActive
                    ? "border-emerald-500/60 bg-[#141418] ring-2 ring-emerald-500/20"
                    : "border-white/[0.08] bg-[#111114] hover:border-white/[0.2]"
                }`}
              >
                <div className="flex items-center justify-between border-b border-white/[0.06] px-3 py-2">
                  <div className="min-w-0">
                    <div className="truncate text-xs font-semibold text-zinc-100 group-hover:text-emerald-300">
                      {meta.label}
                    </div>
                    <div className="studio-mono truncate text-[10px] text-zinc-500">{meta.id}</div>
                  </div>
                  <span className="shrink-0 rounded bg-white/[0.05] px-1.5 py-0.5 text-[9px] text-zinc-400">
                    {meta.category}
                  </span>
                </div>

                {/* Centered scaled miniature preview */}
                <div className="flex h-64 w-full items-start justify-center overflow-hidden bg-[#0a0a0d] pt-3">
                  {screen ? (
                    <div
                      className="relative shrink-0 overflow-hidden rounded-2xl border border-white/[0.12] shadow-xl"
                      style={{ width: "164px", height: "238px" }}
                    >
                      <div
                        className="pointer-events-none origin-top-left"
                        style={{
                          width: "412px",
                          minHeight: "596px",
                          transform: "scale(0.398)",
                          backgroundColor: palette.surface,
                          color: palette.onSurface,
                        }}
                      >
                        {isMainTab && bundle.navigation.topBar.visible !== false && (
                          <div
                            className="border-b px-4 py-3 text-[19px] font-bold"
                            style={{ borderColor: palette.outlineVariant, color: palette.onSurface }}
                          >
                            {resolvedTopBarTitle}
                          </div>
                        )}
                        <SduiPreviewRenderer
                          node={screen.root}
                          bundle={bundle}
                          mode={previewThemeMode}
                          simulator={simulator}
                          selectedNodeId={null}
                          onSelectNode={() => {}}
                        />
                      </div>
                    </div>
                  ) : null}
                </div>
              </button>
            );
          })}
        </div>
      </div>
    </div>
  );
}
