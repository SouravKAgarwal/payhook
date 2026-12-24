"use client";

import React from "react";
import { ChevronRight, LayoutGrid, PanelLeft, PanelRight } from "lucide-react";
import { SCREEN_META } from "@/lib/sdui/schema";
import { getAncestorChain, useStudioStore } from "@/lib/state/useStudioStore";

export function CanvasBreadcrumbBar() {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const selectedNodeId = useStudioStore((s) => s.selectedNodeId);
  const canvasViewMode = useStudioStore((s) => s.canvasViewMode);
  const leftCollapsed = useStudioStore((s) => s.leftSidebarCollapsed);
  const rightCollapsed = useStudioStore((s) => s.rightSidebarCollapsed);

  const selectNode = useStudioStore((s) => s.selectNode);
  const setHoveredNode = useStudioStore((s) => s.setHoveredNode);
  const setCanvasViewMode = useStudioStore((s) => s.setCanvasViewMode);
  const toggleSidebarCollapsed = useStudioStore((s) => s.toggleSidebarCollapsed);

  const screen = bundle.screens[selectedScreenId];
  const screenMeta = SCREEN_META.find((m) => m.id === selectedScreenId);
  const chain = screen ? getAncestorChain(screen.root, selectedNodeId) : [];

  return (
    <div className="flex h-9 shrink-0 items-center justify-between gap-2 border-b border-white/[0.06] bg-[#0e0e11]/95 px-2.5 text-xs">
      <div className="flex min-w-0 items-center gap-1.5">
        <button
          type="button"
          onClick={() => toggleSidebarCollapsed("left")}
          title={leftCollapsed ? "Expand Left Panel ([)" : "Collapse Left Panel ([)"}
          className={`rounded-md p-1 transition ${
            leftCollapsed ? "bg-emerald-500/15 text-emerald-300" : "text-zinc-400 hover:bg-white/[0.05] hover:text-zinc-200"
          }`}
        >
          <PanelLeft className="h-3.5 w-3.5" />
        </button>

        <div className="h-3.5 w-px bg-white/[0.08]" />

        <div className="flex min-w-0 items-center gap-0.5 overflow-x-auto">
          <span className="shrink-0 rounded bg-white/[0.05] px-1.5 py-0.5 text-[10px] font-semibold text-zinc-300">
            {screenMeta?.label ?? selectedScreenId}
          </span>
          {canvasViewMode === "single" &&
            chain.map((item) => {
              const active = item.id === selectedNodeId;
              return (
                <React.Fragment key={item.id}>
                  <ChevronRight className="h-3 w-3 shrink-0 text-zinc-600" />
                  <button
                    type="button"
                    onClick={() => selectNode(item.id)}
                    onMouseEnter={() => setHoveredNode(item.id)}
                    onMouseLeave={() => setHoveredNode(null)}
                    className={`studio-mono shrink-0 rounded px-1.5 py-0.5 text-[10.5px] transition ${
                      active
                        ? "bg-emerald-500/15 font-semibold text-emerald-300"
                        : "text-zinc-400 hover:bg-white/[0.05] hover:text-zinc-200"
                    }`}
                  >
                    {item.id}
                  </button>
                </React.Fragment>
              );
            })}
        </div>
      </div>

      <div className="flex shrink-0 items-center gap-1.5">
        <button
          type="button"
          onClick={() => setCanvasViewMode(canvasViewMode === "storyboard" ? "single" : "storyboard")}
          className={`flex items-center gap-1 rounded-md border px-2 py-0.5 text-[11px] font-medium transition ${
            canvasViewMode === "storyboard"
              ? "border-emerald-500/40 bg-emerald-500/15 text-emerald-300"
              : "border-white/[0.08] bg-white/[0.03] text-zinc-300 hover:border-white/[0.16]"
          }`}
        >
          <LayoutGrid className="h-3 w-3" />
          <span>{canvasViewMode === "storyboard" ? "Focused Screen" : "All 19 Screens"}</span>
        </button>

        <button
          type="button"
          onClick={() => toggleSidebarCollapsed("right")}
          title={rightCollapsed ? "Expand Inspector (])" : "Collapse Inspector (])"}
          className={`rounded-md p-1 transition ${
            rightCollapsed ? "bg-emerald-500/15 text-emerald-300" : "text-zinc-400 hover:bg-white/[0.05] hover:text-zinc-200"
          }`}
        >
          <PanelRight className="h-3.5 w-3.5" />
        </button>
      </div>
    </div>
  );
}
