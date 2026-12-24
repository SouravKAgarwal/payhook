"use client";

import React, { useEffect, useRef, useState } from "react";
import {
  BoxSelect,
  LayoutGrid,
  Monitor,
  Moon,
  MousePointer,
  Play,
  SlidersHorizontal,
  Smartphone,
  Sun,
} from "lucide-react";
import { StudioSegmented, StudioSelect, StudioSwitch } from "@/components/ui/StudioPrimitives";
import { BINDING_CATALOG, type SimulatorPresetId } from "@/lib/sdui/bindingsCatalog";
import { ROLES, type AppRole } from "@/lib/sdui/schema";
import { useStudioStore, type CanvasZoomMode } from "@/lib/state/useStudioStore";

export function CanvasFloatingDock() {
  const previewThemeMode = useStudioStore((s) => s.previewThemeMode);
  const previewDevice = useStudioStore((s) => s.previewDevice);
  const canvasZoom = useStudioStore((s) => s.canvasZoom);
  const canvasInteractionMode = useStudioStore((s) => s.canvasInteractionMode);
  const canvasViewMode = useStudioStore((s) => s.canvasViewMode);
  const showLayoutBounds = useStudioStore((s) => s.showLayoutBounds);
  const simulator = useStudioStore((s) => s.simulator);

  const setPreviewThemeMode = useStudioStore((s) => s.setPreviewThemeMode);
  const setPreviewDevice = useStudioStore((s) => s.setPreviewDevice);
  const setCanvasZoom = useStudioStore((s) => s.setCanvasZoom);
  const setCanvasInteractionMode = useStudioStore((s) => s.setCanvasInteractionMode);
  const setCanvasViewMode = useStudioStore((s) => s.setCanvasViewMode);
  const setShowLayoutBounds = useStudioStore((s) => s.setShowLayoutBounds);
  const setSimulatorPreset = useStudioStore((s) => s.setSimulatorPreset);
  const setSimulatorRole = useStudioStore((s) => s.setSimulatorRole);
  const toggleSimulatorFlag = useStudioStore((s) => s.toggleSimulatorFlag);
  const setSimulatorBooleanState = useStudioStore((s) => s.setSimulatorBooleanState);

  const [simOpen, setSimOpen] = useState(false);
  const popoverRef = useRef<HTMLDivElement>(null);

  useEffect(() => {
    if (!simOpen) return;
    const onOutside = (e: MouseEvent) => {
      const target = e.target as HTMLElement | null;
      if (target?.closest('[data-studio-popover="true"]')) return;
      if (popoverRef.current && !popoverRef.current.contains(e.target as Node)) setSimOpen(false);
    };
    document.addEventListener("mousedown", onOutside);
    return () => document.removeEventListener("mousedown", onOutside);
  }, [simOpen]);

  return (
    <div
      ref={popoverRef}
      className="pointer-events-none absolute bottom-4 left-1/2 z-30 flex w-full max-w-[calc(100%-24px)] -translate-x-1/2 flex-col items-center"
    >
      {simOpen && (
        <div className="pointer-events-auto mb-2.5 w-80 overflow-hidden rounded-2xl border border-white/[0.12] bg-[#131317]/95 p-3.5 text-xs shadow-[0_20px_56px_rgba(0,0,0,0.8)] backdrop-blur-xl">
          <div className="mb-2.5 flex items-center justify-between">
            <span className="font-semibold text-zinc-100">Runtime State Simulator</span>
            <button
              type="button"
              onClick={() => setSimOpen(false)}
              className="text-[11px] text-zinc-400 hover:text-zinc-100"
            >
              Done
            </button>
          </div>

          <div className="space-y-2.5">
            <div>
              <div className="mb-1 text-[10px] font-semibold uppercase tracking-wider text-zinc-500">
                Role Simulation
              </div>
              <StudioSegmented<AppRole>
                value={simulator.role}
                size="xs"
                className="w-full"
                options={ROLES.map((r) => ({ value: r, label: r }))}
                onChange={setSimulatorRole}
              />
            </div>

            <div>
              <div className="mb-1 text-[10px] font-semibold uppercase tracking-wider text-zinc-500">
                Scenario Preset
              </div>
              <StudioSelect<SimulatorPresetId>
                value={simulator.presetId}
                options={[
                  { value: "admin_healthy", label: "Admin (Healthy + Update)" },
                  { value: "standalone_setup", label: "Standalone (Setup Required)" },
                  { value: "team_viewer", label: "Team Viewer Counter" },
                  { value: "update_downloading", label: "APK Update Downloading" },
                ]}
                onChange={setSimulatorPreset}
              />
            </div>

            <div className="max-h-56 space-y-1.5 overflow-y-auto pr-1">
              <div className="text-[10px] font-semibold uppercase tracking-wider text-zinc-500">
                Live Composites &amp; Flags
              </div>
              {(
                [
                  ["hasQrProfile", "UPI QR Configured"],
                  ["hasTransactions", "Sample Ledger Populated"],
                  ["isLoadingFeed", "Skeleton Loader State"],
                  ["isActivitySearchOpen", "Activity Search Expanded"],
                ] as const
              ).map(([field, lbl]) => (
                <StudioSwitch
                  key={field}
                  label={lbl}
                  checked={simulator[field]}
                  onChange={(v) => setSimulatorBooleanState(field, v)}
                />
              ))}
              {BINDING_CATALOG.filter((b) => b.kind === "flag").map((entry) => (
                <StudioSwitch
                  key={entry.key}
                  label={entry.key}
                  description={entry.description}
                  checked={Boolean(simulator.flags[entry.key])}
                  onChange={() => toggleSimulatorFlag(entry.key)}
                />
              ))}
            </div>
          </div>
        </div>
      )}

      {/* Glassmorphic Floating Figma UI3 Pill Dock */}
      <div className="pointer-events-auto flex max-w-full flex-wrap items-center justify-center gap-1.5 rounded-2xl sm:rounded-full border border-white/[0.11] bg-[#141418]/92 px-2 py-1.5 shadow-[0_12px_40px_rgba(0,0,0,0.75)] backdrop-blur-xl">
        <StudioSegmented
          value={canvasInteractionMode}
          size="xs"
          onChange={setCanvasInteractionMode}
          options={[
            {
              value: "select",
              title: "Inspect / Select Elements",
              label: (
                <>
                  <MousePointer className="h-3 w-3" />
                  <span>Select</span>
                </>
              ),
            },
            {
              value: "interact",
              title: "Simulate Button Actions & Navigation",
              label: (
                <>
                  <Play className="h-3 w-3" />
                  <span>Interact</span>
                </>
              ),
            },
          ]}
        />

        <div className="h-4 w-px bg-white/[0.08]" />

        <StudioSegmented
          value={previewDevice}
          size="xs"
          onChange={setPreviewDevice}
          options={[
            { value: "phone", title: "Phone Viewport (390dp)", label: <Smartphone className="h-3.5 w-3.5" /> },
            { value: "tablet", title: "Tablet Viewport (840dp)", label: <Monitor className="h-3.5 w-3.5" /> },
          ]}
        />

        <StudioSegmented
          value={previewThemeMode}
          size="xs"
          onChange={setPreviewThemeMode}
          options={[
            { value: "light", title: "Light Palette Preview", label: <Sun className="h-3.5 w-3.5 text-amber-300" /> },
            { value: "dark", title: "Dark Palette Preview", label: <Moon className="h-3.5 w-3.5 text-indigo-300" /> },
          ]}
        />

        <div className="h-4 w-px bg-white/[0.08]" />

        <button
          type="button"
          onClick={() => setSimOpen((v) => !v)}
          className={`flex items-center gap-1.5 rounded-full px-2.5 py-1 text-[11px] font-medium transition ${
            simOpen
              ? "bg-emerald-500/20 text-emerald-300 ring-1 ring-emerald-500/40"
              : "bg-white/[0.04] text-zinc-200 hover:bg-white/[0.09]"
          }`}
          title="Role & Runtime Flags Simulator"
        >
          <SlidersHorizontal className="h-3 w-3 text-emerald-400" />
          <span className="studio-mono">{simulator.role}</span>
        </button>

        {canvasViewMode === "single" && (
          <StudioSelect<string>
            value={String(canvasZoom)}
            align="right"
            triggerClassName="!rounded-full !py-1 !px-2.5 !text-[11px] !border-white/[0.06] !bg-white/[0.04] !w-20"
            options={[
              { value: "fit", label: "Auto Fit" },
              { value: "0.75", label: "75%" },
              { value: "0.9", label: "90%" },
              { value: "1", label: "100%" },
              { value: "1.15", label: "115%" },
            ]}
            onChange={(val) => {
              const parsed: CanvasZoomMode = val === "fit" ? "fit" : Number(val);
              setCanvasZoom(parsed);
            }}
          />
        )}

        <button
          type="button"
          onClick={() => setShowLayoutBounds(!showLayoutBounds)}
          title="Toggle Container Layout Bounds"
          className={`rounded-full p-1.5 transition ${
            showLayoutBounds
              ? "bg-emerald-500/20 text-emerald-300"
              : "text-zinc-400 hover:bg-white/[0.07] hover:text-zinc-200"
          }`}
        >
          <BoxSelect className="h-3.5 w-3.5" />
        </button>

        <button
          type="button"
          onClick={() => setCanvasViewMode(canvasViewMode === "storyboard" ? "single" : "storyboard")}
          title="All 19 Screens Storyboard"
          className={`rounded-full p-1.5 transition ${
            canvasViewMode === "storyboard"
              ? "bg-emerald-500/20 text-emerald-300"
              : "text-zinc-400 hover:bg-white/[0.07] hover:text-zinc-200"
          }`}
        >
          <LayoutGrid className="h-3.5 w-3.5" />
        </button>
      </div>
    </div>
  );
}
