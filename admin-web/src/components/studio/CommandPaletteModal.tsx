"use client";

import React, { useMemo, useState } from "react";
import {
  Grid,
  Layers,
  Monitor,
  Moon,
  Plus,
  Search,
  Shapes,
  Smartphone,
  Sun,
  Undo2,
} from "lucide-react";
import { Kbd } from "@/components/ui/StudioPrimitives";
import {
  createDefaultNode,
  isContainerNode,
  NODE_CATALOG,
  SCREEN_META,
  type SduiNode,
  type SduiNodeType,
} from "@/lib/sdui/schema";
import { findNodeById, findParentId, useStudioStore } from "@/lib/state/useStudioStore";

interface CommandItem {
  id: string;
  group: string;
  label: string;
  hint?: string;
  icon: React.ReactNode;
  run: () => void;
}

function flattenNodes(node: SduiNode, out: SduiNode[] = []): SduiNode[] {
  out.push(node);
  if (isContainerNode(node)) {
    for (const c of node.children) flattenNodes(c, out);
  }
  return out;
}

export function CommandPaletteModal() {
  const open = useStudioStore((s) => s.commandPaletteOpen);
  if (!open) return null;
  return <CommandPaletteDialog />;
}

function CommandPaletteDialog() {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const selectedNodeId = useStudioStore((s) => s.selectedNodeId);

  const setOpen = useStudioStore((s) => s.setCommandPaletteOpen);
  const selectScreen = useStudioStore((s) => s.selectScreen);
  const selectNode = useStudioStore((s) => s.selectNode);
  const setSidebarTab = useStudioStore((s) => s.setSidebarTab);
  const addNode = useStudioStore((s) => s.addNode);
  const setPreviewThemeMode = useStudioStore((s) => s.setPreviewThemeMode);
  const setPreviewDevice = useStudioStore((s) => s.setPreviewDevice);
  const setCanvasViewMode = useStudioStore((s) => s.setCanvasViewMode);
  const undo = useStudioStore((s) => s.undo);
  const pushToast = useStudioStore((s) => s.pushToast);

  const [query, setQuery] = useState("");
  const [cursor, setCursor] = useState(0);

  const commands = useMemo<CommandItem[]>(() => {
    const items: CommandItem[] = [];

    // 1. Switch among 19 screens
    for (const sc of SCREEN_META) {
      items.push({
        id: `screen_${sc.id}`,
        group: "Jump to Screen",
        label: sc.label,
        hint: `${sc.category} • ${sc.id}`,
        icon: <Layers className="h-3.5 w-3.5 text-emerald-400" />,
        run: () => {
          selectScreen(sc.id);
          setCanvasViewMode("single");
        },
      });
    }

    // 2. Focus node in active screen
    const screen = bundle.screens[selectedScreenId];
    if (screen) {
      const targetParentId = (() => {
        if (!selectedNodeId) return screen.root.id;
        const hit = findNodeById(screen.root, selectedNodeId);
        if (hit && isContainerNode(hit)) return hit.id;
        return findParentId(screen.root, selectedNodeId) ?? screen.root.id;
      })();

      for (const n of flattenNodes(screen.root)) {
        items.push({
          id: `node_${n.id}`,
          group: "Nodes in Current Screen",
          label: n.id,
          hint: n.type,
          icon: <Search className="h-3.5 w-3.5 text-zinc-400" />,
          run: () => {
            setCanvasViewMode("single");
            selectNode(n.id);
            setSidebarTab("tree");
          },
        });
      }

      // 3. Insert widgets quickly
      for (const w of NODE_CATALOG) {
        items.push({
          id: `insert_${w.type}`,
          group: `Insert into ${targetParentId}`,
          label: `Add ${w.label}`,
          hint: w.description,
          icon: <Plus className="h-3.5 w-3.5 text-emerald-400" />,
          run: () => {
            const node = createDefaultNode(w.type as SduiNodeType);
            addNode(targetParentId, node);
            setCanvasViewMode("single");
            pushToast(`Inserted ${w.label}`, "success");
          },
        });
      }
    }

    // 4. Quick workbench commands
    items.push(
      {
        id: "act_storyboard",
        group: "Workbench",
        label: "Toggle 19-Screen Storyboard Grid",
        hint: "See all tabs, onboarding, sheets & dialogs",
        icon: <Grid className="h-3.5 w-3.5 text-zinc-300" />,
        run: () =>
          setCanvasViewMode(useStudioStore.getState().canvasViewMode === "storyboard" ? "single" : "storyboard"),
      },
      {
        id: "act_dark",
        group: "Workbench",
        label: "Preview Dark Mode",
        icon: <Moon className="h-3.5 w-3.5 text-indigo-300" />,
        run: () => setPreviewThemeMode("dark"),
      },
      {
        id: "act_light",
        group: "Workbench",
        label: "Preview Light Mode",
        icon: <Sun className="h-3.5 w-3.5 text-amber-300" />,
        run: () => setPreviewThemeMode("light"),
      },
      {
        id: "act_phone",
        group: "Workbench",
        label: "Switch Viewport: Phone (390dp)",
        icon: <Smartphone className="h-3.5 w-3.5 text-zinc-300" />,
        run: () => setPreviewDevice("phone"),
      },
      {
        id: "act_tablet",
        group: "Workbench",
        label: "Switch Viewport: Tablet (840dp)",
        icon: <Monitor className="h-3.5 w-3.5 text-zinc-300" />,
        run: () => setPreviewDevice("tablet"),
      },
      {
        id: "act_vectors",
        group: "Workbench",
        label: "Open Vector Icon Studio",
        icon: <Shapes className="h-3.5 w-3.5 text-emerald-400" />,
        run: () => setSidebarTab("icons"),
      },
      {
        id: "act_undo",
        group: "Workbench",
        label: "Undo Last Edit",
        icon: <Undo2 className="h-3.5 w-3.5 text-zinc-300" />,
        run: () => undo(),
      },
    );

    return items;
  }, [
    addNode,
    bundle.screens,
    pushToast,
    selectedNodeId,
    selectedScreenId,
    selectNode,
    selectScreen,
    setCanvasViewMode,
    setPreviewDevice,
    setPreviewThemeMode,
    setSidebarTab,
    undo,
  ]);

  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return commands.slice(0, 24);
    return commands
      .filter(
        (c) =>
          c.label.toLowerCase().includes(q) ||
          c.group.toLowerCase().includes(q) ||
          (c.hint ?? "").toLowerCase().includes(q),
      )
      .slice(0, 40);
  }, [commands, query]);

  const activeIdx = Math.min(cursor, Math.max(filtered.length - 1, 0));

  return (
    <div
      className="fixed inset-0 z-[80] flex items-start justify-center bg-black/65 pt-[12vh] backdrop-blur-[2px]"
      onClick={() => setOpen(false)}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className="w-full max-w-xl overflow-hidden rounded-2xl border border-white/[0.12] bg-[#121216] shadow-[0_24px_80px_rgba(0,0,0,0.85)]"
      >
        <div className="flex items-center gap-2.5 border-b border-white/[0.08] px-3.5 py-2.5">
          <Search className="h-4 w-4 text-zinc-400" />
          <input
            type="text"
            autoFocus
            value={query}
            onChange={(e) => {
              setQuery(e.target.value);
              setCursor(0);
            }}
            onKeyDown={(e) => {
              if (e.key === "ArrowDown") {
                e.preventDefault();
                setCursor((c) => Math.min(c + 1, filtered.length - 1));
              } else if (e.key === "ArrowUp") {
                e.preventDefault();
                setCursor((c) => Math.max(c - 1, 0));
              } else if (e.key === "Enter" && filtered[activeIdx]) {
                e.preventDefault();
                filtered[activeIdx].run();
                setOpen(false);
              }
            }}
            placeholder="Jump to screen, find node, insert widget, toggle preview..."
            className="w-full bg-transparent text-sm text-zinc-100 placeholder:text-zinc-500 outline-none"
          />
          <Kbd>Esc</Kbd>
        </div>

        <div className="max-h-96 overflow-y-auto p-1.5">
          {filtered.length === 0 ? (
            <div className="py-10 text-center text-xs text-zinc-500">No commands match &ldquo;{query}&rdquo;</div>
          ) : (
            filtered.map((item, idx) => {
              const showGroup = idx === 0 || filtered[idx - 1].group !== item.group;
              const selected = idx === activeIdx;
              return (
                <React.Fragment key={item.id}>
                  {showGroup && (
                    <div className="px-2.5 pb-1 pt-2 text-[10px] font-semibold uppercase tracking-wider text-zinc-500">
                      {item.group}
                    </div>
                  )}
                  <button
                    type="button"
                    onMouseEnter={() => setCursor(idx)}
                    onClick={() => {
                      item.run();
                      setOpen(false);
                    }}
                    className={`flex w-full items-center justify-between gap-3 rounded-lg px-2.5 py-2 text-left text-xs transition ${
                      selected ? "bg-emerald-500/15 text-emerald-200" : "text-zinc-200 hover:bg-white/[0.04]"
                    }`}
                  >
                    <span className="flex min-w-0 items-center gap-2.5">
                      {item.icon}
                      <span className="truncate font-medium">{item.label}</span>
                    </span>
                    {item.hint && (
                      <span className="studio-mono shrink-0 truncate max-w-52 text-[10px] text-zinc-500">
                        {item.hint}
                      </span>
                    )}
                  </button>
                </React.Fragment>
              );
            })
          )}
        </div>

        <div className="flex items-center justify-between border-t border-white/[0.07] bg-[#0e0e11] px-3.5 py-1.5 text-[10px] text-zinc-500">
          <span>↑↓ Navigate • ↵ Execute</span>
          <span>⌘K Toggle • [ / ] Sidebars</span>
        </div>
      </div>
    </div>
  );
}
