"use client";

import React, { useRef, useState } from "react";
import { Braces, Layers, Navigation2, Palette, Shapes } from "lucide-react";
import { DeveloperAuthGuard, type DeveloperSessionInfo } from "@/components/auth/DeveloperAuthGuard";
import { PhonePreviewCanvas } from "@/components/preview/PhonePreviewCanvas";
import { CommandPaletteModal } from "@/components/studio/CommandPaletteModal";
import { JsonAndStringsPanel } from "@/components/studio/JsonAndStringsPanel";
import { NavigationEditorPanel } from "@/components/studio/NavigationEditorPanel";
import { PropertyInspector } from "@/components/studio/PropertyInspector";
import { PublishDiffModal } from "@/components/studio/PublishDiffModal";
import { ScreenTreePanel } from "@/components/studio/ScreenTreePanel";
import { StudioTopBar } from "@/components/studio/StudioTopBar";
import { ThemeEditorPanel } from "@/components/studio/ThemeEditorPanel";
import { VectorIconStudio } from "@/components/studio/VectorIconStudio";
import { VersionHistoryDrawer } from "@/components/studio/VersionHistoryDrawer";
import { ToastHost } from "@/components/ui/ToastHost";
import { loadStudioWorkspace, publishBundle, saveDraftBundle } from "@/lib/firebase/sduiStore";
import { useStudioShortcuts } from "@/lib/state/useStudioShortcuts";
import { useStudioStore, type StudioSidebarTab } from "@/lib/state/useStudioStore";

const SIDEBAR_TABS: Array<{ id: StudioSidebarTab; label: string; icon: React.ComponentType<{ className?: string }> }> = [
  { id: "tree", label: "Layers", icon: Layers },
  { id: "theme", label: "Theme", icon: Palette },
  { id: "icons", label: "Vectors", icon: Shapes },
  { id: "navigation", label: "Nav", icon: Navigation2 },
  { id: "json", label: "JSON", icon: Braces },
];

export default function StudioPage() {
  return <DeveloperAuthGuard>{(session) => <StudioWorkspace session={session} />}</DeveloperAuthGuard>;
}

function StudioWorkspace({ session }: { session: DeveloperSessionInfo }) {
  useStudioShortcuts();

  const bundle = useStudioStore((s) => s.bundle);
  const publishedBundle = useStudioStore((s) => s.publishedBundle);
  const activeSidebarTab = useStudioStore((s) => s.activeSidebarTab);
  const leftCollapsed = useStudioStore((s) => s.leftSidebarCollapsed);
  const rightCollapsed = useStudioStore((s) => s.rightSidebarCollapsed);

  const setSidebarTab = useStudioStore((s) => s.setSidebarTab);
  const setSyncStatus = useStudioStore((s) => s.setSyncStatus);
  const markSaved = useStudioStore((s) => s.markSaved);
  const markPublished = useStudioStore((s) => s.markPublished);
  const pushToast = useStudioStore((s) => s.pushToast);

  const [publishOpen, setPublishOpen] = useState(false);
  const [historyOpen, setHistoryOpen] = useState(false);
  const [leftWidth, setLeftWidth] = useState(340);
  const [rightWidth, setRightWidth] = useState(328);

  const dragRef = useRef<{ side: "left" | "right"; startX: number; startW: number } | null>(null);

  const startResize = (side: "left" | "right", startX: number) => {
    dragRef.current = { side, startX, startW: side === "left" ? leftWidth : rightWidth };
    const onMove = (ev: MouseEvent) => {
      if (!dragRef.current) return;
      const dx = ev.clientX - dragRef.current.startX;
      if (dragRef.current.side === "left") {
        setLeftWidth(Math.min(480, Math.max(260, dragRef.current.startW + dx)));
      } else {
        setRightWidth(Math.min(480, Math.max(270, dragRef.current.startW - dx)));
      }
    };
    const onUp = () => {
      dragRef.current = null;
      window.removeEventListener("mousemove", onMove);
      window.removeEventListener("mouseup", onUp);
    };
    window.addEventListener("mousemove", onMove);
    window.addEventListener("mouseup", onUp);
  };

  const handleSaveDraft = async () => {
    try {
      setSyncStatus("saving", "Saving draft...");
      await saveDraftBundle(bundle, session.emailOrLabel);
      markSaved();
      setSyncStatus("idle", null);
      pushToast("Saved draft to Firebase RTDB", "success");
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Failed to save draft.";
      setSyncStatus("error", msg);
      pushToast(msg, "error");
    }
  };

  const handlePublish = async (releaseNote: string): Promise<boolean> => {
    try {
      setSyncStatus("publishing", "Validating & publishing...");
      const next = await publishBundle(bundle, session.emailOrLabel, releaseNote, publishedBundle);
      const workspace = await loadStudioWorkspace();
      markPublished(next, workspace.history);
      setSyncStatus("idle", null);
      pushToast(`Validated & published SDUI v${next.bundleVersion} globally`, "success");
      return true;
    } catch (err) {
      const msg = err instanceof Error ? err.message : "Publish failed.";
      setSyncStatus("error", msg);
      pushToast(msg, "error");
      throw err;
    }
  };

  return (
    <div className="flex h-screen flex-col overflow-hidden bg-[#09090b] text-zinc-100">
      <StudioTopBar
        session={session}
        onSaveDraft={handleSaveDraft}
        onOpenPublishModal={() => setPublishOpen(true)}
        onOpenHistoryDrawer={() => setHistoryOpen(true)}
      />

      <div className="flex min-h-0 flex-1 overflow-hidden">
        {/* Left Navigation Tool Rail */}
        <aside className="flex w-13 shrink-0 flex-col items-center gap-1 border-r border-white/[0.07] bg-[#0e0e11] py-2.5">
          {SIDEBAR_TABS.map((t) => {
            const Icon = t.icon;
            const active = activeSidebarTab === t.id && !leftCollapsed;
            return (
              <button
                key={t.id}
                type="button"
                onClick={() => setSidebarTab(t.id)}
                className={`flex w-10 flex-col items-center gap-1 rounded-xl py-2 text-[9.5px] font-medium transition ${
                  active
                    ? "bg-emerald-500/18 text-emerald-300 ring-1 ring-emerald-500/30"
                    : "text-zinc-500 hover:bg-white/[0.04] hover:text-zinc-200"
                }`}
              >
                <Icon className="h-4 w-4" />
                <span>{t.label}</span>
              </button>
            );
          })}
        </aside>

        {/* Collapsible & Resizable Left Drawer */}
        {!leftCollapsed && (
          <>
            <aside style={{ width: `${leftWidth}px` }} className="min-h-0 shrink-0 overflow-hidden border-r border-white/[0.07] bg-[#111114]">
              {activeSidebarTab === "tree" && <ScreenTreePanel />}
              {activeSidebarTab === "theme" && <ThemeEditorPanel />}
              {activeSidebarTab === "icons" && <VectorIconStudio />}
              {activeSidebarTab === "navigation" && <NavigationEditorPanel />}
              {activeSidebarTab === "json" && <JsonAndStringsPanel />}
            </aside>
            <div
              onMouseDown={(e) => startResize("left", e.clientX)}
              title="Drag to resize left panel"
              className="w-1 shrink-0 cursor-col-resize bg-transparent transition hover:bg-emerald-500/40"
            />
          </>
        )}

        {/* Center Spatial Canvas */}
        <section className="min-w-0 flex-1 overflow-hidden">
          <PhonePreviewCanvas />
        </section>

        {/* Collapsible & Resizable Right Property Inspector */}
        {!rightCollapsed && (
          <>
            <div
              onMouseDown={(e) => startResize("right", e.clientX)}
              title="Drag to resize inspector"
              className="w-1 shrink-0 cursor-col-resize bg-transparent transition hover:bg-emerald-500/40"
            />
            <aside style={{ width: `${rightWidth}px` }} className="min-h-0 shrink-0 overflow-hidden border-l border-white/[0.07] bg-[#111114]">
              <PropertyInspector />
            </aside>
          </>
        )}
      </div>

      <PublishDiffModal
        isOpen={publishOpen}
        isLiveConnected={session.isLiveConnected}
        onClose={() => setPublishOpen(false)}
        onPublish={handlePublish}
      />

      <VersionHistoryDrawer isOpen={historyOpen} onClose={() => setHistoryOpen(false)} />

      <CommandPaletteModal />
      <ToastHost />
    </div>
  );
}
