"use client";

import React from "react";
import {
  Cloud,
  CloudOff,
  Download,
  History,
  LogOut,
  Redo2,
  Rocket,
  Save,
  Search,
  Undo2,
} from "lucide-react";
import type { DeveloperSessionInfo } from "@/components/auth/DeveloperAuthGuard";
import { Kbd, StudioSelect } from "@/components/ui/StudioPrimitives";
import { SCREEN_META, type SduiScreenId } from "@/lib/sdui/schema";
import { useStudioStore } from "@/lib/state/useStudioStore";

export function StudioTopBar({
  session,
  onSaveDraft,
  onOpenPublishModal,
  onOpenHistoryDrawer,
}: {
  session: DeveloperSessionInfo;
  onSaveDraft: () => Promise<void>;
  onOpenPublishModal: () => void;
  onOpenHistoryDrawer: () => void;
}) {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const past = useStudioStore((s) => s.past);
  const future = useStudioStore((s) => s.future);
  const isDirty = useStudioStore((s) => s.isDirty);
  const syncStatus = useStudioStore((s) => s.syncStatus);

  const selectScreen = useStudioStore((s) => s.selectScreen);
  const setCanvasViewMode = useStudioStore((s) => s.setCanvasViewMode);
  const setCommandPaletteOpen = useStudioStore((s) => s.setCommandPaletteOpen);
  const pushToast = useStudioStore((s) => s.pushToast);
  const undo = useStudioStore((s) => s.undo);
  const redo = useStudioStore((s) => s.redo);

  const handleExportJson = () => {
    const blob = new Blob([JSON.stringify(bundle, null, 2)], { type: "application/json" });
    const url = URL.createObjectURL(blob);
    const a = document.createElement("a");
    a.href = url;
    a.download = `payhook-sdui-v${bundle.bundleVersion}.json`;
    a.click();
    URL.revokeObjectURL(url);
    pushToast(`Exported payhook-sdui-v${bundle.bundleVersion}.json`, "success");
  };

  return (
    <header className="relative z-40 flex h-12 shrink-0 items-center justify-between gap-3 border-b border-white/[0.07] bg-[#111114] px-3.5">
      {/* Left: Brand Mark + Categorized Screen Picker + Sync Status */}
      <div className="flex min-w-0 items-center gap-2.5">
        <div className="flex items-center gap-2">
          <div className="flex h-7 w-7 items-center justify-center rounded-lg bg-gradient-to-br from-emerald-500/25 to-emerald-600/10 text-xs font-bold text-emerald-400 ring-1 ring-emerald-500/35">
            P
          </div>
          <span className="hidden text-[13px] font-semibold tracking-tight text-zinc-100 sm:inline">
            PayHook Studio
          </span>
        </div>

        <span className="text-zinc-700">/</span>

        <div className="w-48">
          <StudioSelect<SduiScreenId>
            value={selectedScreenId}
            searchable
            triggerClassName="!py-1 !text-xs !bg-[#18181c]"
            options={SCREEN_META.map((m) => ({
              value: m.id,
              label: m.label,
              description: m.id,
              group: m.category,
            }))}
            onChange={(id) => {
              selectScreen(id);
              setCanvasViewMode("single");
            }}
          />
        </div>

        <div className="hidden items-center gap-1.5 lg:flex">
          <span className="studio-mono rounded-md border border-white/[0.07] bg-white/[0.03] px-1.5 py-0.5 text-[10.5px] text-emerald-400">
            v{bundle.bundleVersion}
          </span>
          {isDirty && (
            <span className="flex items-center gap-1 rounded-md border border-amber-500/25 bg-amber-500/10 px-1.5 py-0.5 text-[10.5px] font-medium text-amber-300">
              <span className="h-1.5 w-1.5 rounded-full bg-amber-400" />
              Modified
            </span>
          )}
          <span
            className="flex items-center gap-1 rounded-md border border-white/[0.06] bg-white/[0.02] px-1.5 py-0.5 text-[10.5px] text-zinc-400"
            title={session.emailOrLabel}
          >
            {session.isLiveConnected ? (
              <>
                <Cloud className="h-3 w-3 text-emerald-400" />
                <span className="max-w-28 truncate">{session.emailOrLabel}</span>
              </>
            ) : (
              <>
                <CloudOff className="h-3 w-3 text-zinc-500" />
                <span>Sandbox</span>
              </>
            )}
          </span>
        </div>
      </div>

      {/* Center: Linear/Figma Cmd+K Command Bar */}
      <button
        type="button"
        onClick={() => setCommandPaletteOpen(true)}
        className="hidden max-w-sm flex-1 items-center justify-between gap-3 rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-3 py-1 text-xs text-zinc-400 transition hover:border-white/[0.16] hover:text-zinc-200 md:flex"
      >
        <span className="flex items-center gap-2 truncate">
          <Search className="h-3.5 w-3.5 shrink-0 text-zinc-500" />
          <span className="truncate">Jump to screen, find node, insert widget...</span>
        </span>
        <Kbd>⌘K</Kbd>
      </button>

      {/* Right: Undo/Redo, Export, History, Save, Publish */}
      <div className="flex items-center gap-1.5">
        <div className="flex items-center rounded-lg border border-white/[0.08] bg-[#0d0d10] p-0.5">
          <button
            type="button"
            disabled={past.length === 0}
            onClick={undo}
            title="Undo (⌘Z)"
            className="rounded p-1 text-zinc-300 transition hover:bg-white/[0.06] disabled:opacity-25"
          >
            <Undo2 className="h-3.5 w-3.5" />
          </button>
          <button
            type="button"
            disabled={future.length === 0}
            onClick={redo}
            title="Redo (⌘⇧Z)"
            className="rounded p-1 text-zinc-300 transition hover:bg-white/[0.06] disabled:opacity-25"
          >
            <Redo2 className="h-3.5 w-3.5" />
          </button>
        </div>

        <button
          type="button"
          onClick={handleExportJson}
          title="Export Bundle JSON"
          className="rounded-lg border border-white/[0.08] bg-[#18181c] p-1.5 text-zinc-300 transition hover:border-white/[0.16] hover:text-white"
        >
          <Download className="h-3.5 w-3.5" />
        </button>

        <button
          type="button"
          onClick={onOpenHistoryDrawer}
          title="Version History & Rollback"
          className="flex items-center gap-1.5 rounded-lg border border-white/[0.08] bg-[#18181c] px-2.5 py-1 text-xs font-medium text-zinc-200 transition hover:border-white/[0.16]"
        >
          <History className="h-3.5 w-3.5 text-zinc-400" />
          <span className="hidden xl:inline">History</span>
        </button>

        {session.isLiveConnected && (
          <button
            type="button"
            disabled={syncStatus === "saving" || syncStatus === "publishing"}
            onClick={onSaveDraft}
            className="flex items-center gap-1.5 rounded-lg border border-white/[0.1] bg-[#1d1d22] px-2.5 py-1 text-xs font-medium text-zinc-100 transition hover:bg-[#25252c] disabled:opacity-45"
          >
            <Save className="h-3.5 w-3.5 text-zinc-400" />
            <span>{syncStatus === "saving" ? "Saving..." : "Save"}</span>
          </button>
        )}

        <button
          type="button"
          disabled={syncStatus === "publishing"}
          onClick={onOpenPublishModal}
          className="flex items-center gap-1.5 rounded-lg bg-emerald-600 px-3 py-1 text-xs font-semibold text-white shadow-[0_0_20px_rgba(16,185,129,0.28)] transition hover:bg-emerald-500 active:scale-[0.98] disabled:opacity-50"
        >
          <Rocket className="h-3.5 w-3.5" />
          <span>{syncStatus === "publishing" ? "Publishing..." : "Validate & Publish"}</span>
        </button>

        <button
          type="button"
          onClick={session.signOutDeveloper}
          title="Sign Out"
          className="rounded-lg border border-white/[0.07] bg-transparent p-1.5 text-zinc-400 transition hover:bg-white/[0.05] hover:text-zinc-100"
        >
          <LogOut className="h-3.5 w-3.5" />
        </button>
      </div>
    </header>
  );
}
