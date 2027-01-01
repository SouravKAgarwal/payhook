"use client";

import React, { useMemo, useState } from "react";
import {
  ArrowDown,
  ArrowUp,
  Bell,
  Box,
  ChevronDown,
  ChevronRight,
  Columns,
  Copy,
  CreditCard,
  EyeOff,
  Fingerprint,
  LayoutGrid,
  Layers,
  Minus,
  MousePointerClick,
  PackagePlus,
  Plus,
  QrCode,
  Rows,
  Search,
  Shapes,
  SlidersHorizontal,
  Smartphone,
  ToggleRight,
  Trash2,
  Type,
} from "lucide-react";
import { isNodeVisible } from "@/lib/sdui/conditionEvaluator";
import { layerValue, type ComponentLayer } from "@/lib/sdui/componentLayers";
import { findControl, nativeTree, type Control } from "@/lib/sdui/nativeTree";
import {
  createDefaultNode,
  isContainerNode,
  NODE_CATALOG,
  type SduiNode,
  type SduiNodeType,
} from "@/lib/sdui/schema";
import { resolveTemplate } from "@/lib/sdui/templateResolver";
import { findNodeById, findParentId, useStudioStore } from "@/lib/state/useStudioStore";

const PALETTE_CATEGORIES = ["Containers", "Display", "Interactive", "Domain Composites"] as const;

function nodeTypeIcon(type: SduiNodeType) {
  switch (type) {
    case "column":
      return <Rows className="h-3.5 w-3.5 text-sky-400" />;
    case "row":
    case "flow_row":
      return <Columns className="h-3.5 w-3.5 text-sky-400" />;
    case "box":
    case "collapsible_section":
      return <Box className="h-3.5 w-3.5 text-sky-400" />;
    case "card":
      return <CreditCard className="h-3.5 w-3.5 text-indigo-400" />;
    case "text":
    case "metric_stat":
    case "key_value_row":
      return <Type className="h-3.5 w-3.5 text-zinc-300" />;
    case "vector_icon":
    case "badge":
      return <Shapes className="h-3.5 w-3.5 text-emerald-400" />;
    case "banner":
      return <Bell className="h-3.5 w-3.5 text-amber-400" />;
    case "button":
    case "icon_button":
    case "clickable_row":
    case "action_tile":
      return <MousePointerClick className="h-3.5 w-3.5 text-emerald-400" />;
    case "quick_action_grid":
      return <LayoutGrid className="h-3.5 w-3.5 text-emerald-400" />;
    case "switch_row":
    case "segmented_control":
      return <ToggleRight className="h-3.5 w-3.5 text-purple-400" />;
    case "qr_image":
    case "qr_collector_composite":
      return <QrCode className="h-3.5 w-3.5 text-emerald-400" />;
    case "devices_composite":
      return <Smartphone className="h-3.5 w-3.5 text-teal-400" />;
    case "biometric_lock_composite":
      return <Fingerprint className="h-3.5 w-3.5 text-teal-400" />;
    case "spacer":
    case "divider":
      return <Minus className="h-3.5 w-3.5 text-zinc-500" />;
    default:
      return <SlidersHorizontal className="h-3.5 w-3.5 text-teal-400" />;
  }
}

export function ScreenTreePanel() {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const selectedNodeId = useStudioStore((s) => s.selectedNodeId);
  const selectedLayerPath = useStudioStore((s) => s.selectedLayerPath);
  const hoveredNodeId = useStudioStore((s) => s.hoveredNodeId);
  const simulator = useStudioStore((s) => s.simulator);

  const selectNode = useStudioStore((s) => s.selectNode);
  const setHoveredNode = useStudioStore((s) => s.setHoveredNode);
  const updateScreenMeta = useStudioStore((s) => s.updateScreenMeta);
  const addNode = useStudioStore((s) => s.addNode);
  const deleteNode = useStudioStore((s) => s.deleteNode);
  const duplicateNode = useStudioStore((s) => s.duplicateNode);
  const moveNode = useStudioStore((s) => s.moveNode);
  const wrapNode = useStudioStore((s) => s.wrapNode);
  const renameNodeId = useStudioStore((s) => s.renameNodeId);
  const pushToast = useStudioStore((s) => s.pushToast);

  const [collapsed, setCollapsed] = useState<Record<string, boolean>>({});
  const [paletteOpen, setPaletteOpen] = useState(false);
  const [query, setQuery] = useState("");
  const [paletteQuery, setPaletteQuery] = useState("");
  const [activeCategory, setActiveCategory] = useState<(typeof PALETTE_CATEGORIES)[number]>("Display");
  const [renamingId, setRenamingId] = useState<string | null>(null);
  const [renameDraft, setRenameDraft] = useState("");

  const screen = bundle.screens[selectedScreenId];

  const targetContainerId = useMemo(() => {
    if (!screen) return null;
    if (!selectedNodeId) return screen.root.id;
    const selected = findNodeById(screen.root, selectedNodeId);
    if (selected && isContainerNode(selected)) return selected.id;
    return findParentId(screen.root, selectedNodeId) ?? screen.root.id;
  }, [screen, selectedNodeId]);

  const filteredCatalog = useMemo(() => {
    const q = paletteQuery.trim().toLowerCase();
    return NODE_CATALOG.filter((item) => {
      if (q) {
        return (
          item.label.toLowerCase().includes(q) ||
          item.type.toLowerCase().includes(q) ||
          item.description.toLowerCase().includes(q)
        );
      }
      return item.category === activeCategory;
    });
  }, [activeCategory, paletteQuery]);

  if (!screen) return null;

  const commitRename = (oldId: string) => {
    if (renameDraft.trim() && renameDraft.trim() !== oldId) {
      const ok = renameNodeId(oldId, renameDraft);
      if (!ok) pushToast("Duplicate or invalid node ID", "error");
    }
    setRenamingId(null);
  };

  const getNodeLabelPreview = (node: SduiNode): string | null => {
    let raw: string | null | undefined = null;
    if ("text" in node && typeof node.text === "string") raw = node.text;
    else if ("title" in node && typeof node.title === "string") raw = node.title;
    else if ("headerTitle" in node && typeof node.headerTitle === "string") raw = node.headerTitle;
    else if ("label" in node && typeof node.label === "string") raw = node.label;
    else if ("valueText" in node && typeof node.valueText === "string") raw = node.valueText;
    if (!raw) return null;
    const resolved = resolveTemplate(raw, bundle.strings, simulator).trim();
    return resolved || null;
  };

  const renderLayer = (node: SduiNode, layer: ComponentLayer, depth: number): React.ReactNode => {
    const key = node.id + "/" + layer.path;
    const children = "children" in layer ? layer.children : [];
    const text = layer.type === "text" ? layer : children.find(child => child.type === "text");
    const preview = text && resolveTemplate(String(layerValue(node, text.path)), bundle.strings, simulator);
    const active = selectedNodeId === node.id && selectedLayerPath === layer.path;
    return (
      <div key={key}>
        <div className={`flex items-center rounded-lg text-xs ${active ? "bg-emerald-500/18 text-emerald-200" : "text-zinc-400 hover:bg-white/5"}`}
          style={{ paddingLeft: 8 + depth * 12 }}>
          {children.length > 0 ? (
            <button type="button" aria-label={layer.label} aria-expanded={!collapsed[key]}
              onClick={() => setCollapsed(c => ({ ...c, [key]: !c[key] }))}>
              {collapsed[key] ? <ChevronRight size={12} /> : <ChevronDown size={12} />}
            </button>
          ) : <span className="w-3" />}
          <button type="button" className="flex min-w-0 flex-1 items-center gap-1.5 px-1.5 py-1.5 text-left"
            onClick={() => selectNode(node.id, layer.path)} title={preview || layer.label}>
            {nodeTypeIcon(layer.type === "icon" ? "vector_icon" : layer.type === "text" ? "text" : layer.type === "group" ? "box" : "button")}
            <span className="truncate">{layer.label}{preview && <span className="ml-2 text-zinc-500">{preview}</span>}</span>
          </button>
        </div>
        {!collapsed[key] && children.map(child => renderLayer(node, child, depth + 1))}
      </div>
    );
  };

  const renderControl = (node: SduiNode, control: Control, depth: number): React.ReactNode => {
    const path = "native/" + control.key;
    const group = control.type === "Template";
    const active = node.id === selectedNodeId && path === selectedLayerPath;
    const hasChildren = control.children.length > 0;
    const containsSelection = group && node.id === selectedNodeId && selectedLayerPath?.startsWith("native/") &&
      findControl(control.children, selectedLayerPath.slice(7));
    const open = query || !(collapsed[path] ?? (group && !containsSelection));
    const toggle = () => setCollapsed(c => ({ ...c, [path]: Boolean(open) }));
    const value = bundle.nativeLayers?.[control.key];
    const title = control.title;
    const hint = value?.text ?? control.hint;
    const nested = open ? control.children.map(child => renderControl(node, child, depth + 1)).filter(Boolean) : [];
    if (query && !nested?.length && ![title, hint, control.type].join(" ").toLowerCase().includes(query.toLowerCase())) return null;
    return <div key={path}>
      <div style={{ paddingLeft: Math.min(depth, 7) * 10 + 6 }}
        className={`flex items-center gap-1 rounded-md py-1 text-xs hover:bg-white/5 ${active ? "bg-emerald-500/20 text-emerald-200" : group ? "text-sky-300" : "text-zinc-300"}`}>
        {hasChildren ? <button type="button" aria-label={title} aria-expanded={Boolean(open)} onClick={toggle}>
          {open ? <ChevronDown size={13}/> : <ChevronRight size={13}/>}
        </button> : <span className="w-3" />}
        <button type="button" className="flex min-w-0 flex-1 items-center gap-1.5 text-left"
          title={title + " · " + control.type} onClick={group ? toggle : () => selectNode(node.id, path)}>
          {control.type === "Text" ? <Type size={13}/> : control.type === "SduiIcon" ? <Shapes size={13}/> : <Box size={13}/>}
          <span className="truncate">{title}{hint && hint !== "{value}" && <span className="ml-2 text-zinc-500">{hint}</span>}</span>
          {value && <span className="text-emerald-400">•</span>}
        </button>
      </div>
      {nested}
    </div>;
  };

  const renderTreeNode = (node: SduiNode, depth: number, index: number, siblingCount: number) => {
    const isSelected = node.id === selectedNodeId && !selectedLayerPath;
    const isHovered = node.id === hoveredNodeId && !isSelected;
    const container = isContainerNode(node);
    const isCollapsed = !query && Boolean(collapsed[node.id]);
    const isVisibleInSim = isNodeVisible(node.roleVisibility, node.visibleIf, simulator);
    const isRoot = node.id === screen.root.id;
    const controls = nativeTree(node, isRoot ? selectedScreenId : undefined);
    const textPreview = getNodeLabelPreview(node);

    return (
      <div key={node.id}>
        <div
          onClick={() => selectNode(node.id)}
          onDoubleClick={(e) => {
            e.stopPropagation();
            if (!isRoot) {
              setRenamingId(node.id);
              setRenameDraft(node.id);
            }
          }}
          onMouseEnter={() => setHoveredNode(node.id)}
          onMouseLeave={() => setHoveredNode(null)}
          style={{ paddingLeft: `${8 + depth * 12}px` }}
          className={`group flex cursor-pointer items-center justify-between gap-1 rounded-lg py-1 pr-1.5 text-xs transition ${
            isSelected
              ? "bg-emerald-500/18 text-emerald-200 ring-1 ring-emerald-500/40"
              : isHovered
                ? "bg-sky-500/12 text-sky-200"
                : "text-zinc-300 hover:bg-white/[0.04]"
          }`}
        >
          <div className="flex min-w-0 items-center gap-1.5">
            {container || node.componentLayers?.length || controls.length ? (
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  setCollapsed((c) => ({ ...c, [node.id]: !c[node.id] }));
                }}
                className="text-zinc-500 hover:text-zinc-200"
              >
                {isCollapsed ? <ChevronRight className="h-3 w-3" /> : <ChevronDown className="h-3 w-3" />}
              </button>
            ) : (
              <span className="w-3" />
            )}

            <span className="shrink-0">{nodeTypeIcon(node.type)}</span>

            {renamingId === node.id ? (
              <input
                type="text"
                autoFocus
                value={renameDraft}
                onChange={(e) => setRenameDraft(e.target.value)}
                onBlur={() => commitRename(node.id)}
                onKeyDown={(e) => {
                  if (e.key === "Enter") commitRename(node.id);
                  if (e.key === "Escape") setRenamingId(null);
                }}
                onClick={(e) => e.stopPropagation()}
                className="studio-mono w-28 rounded border border-emerald-500/60 bg-[#09090b] px-1 py-0 text-[11px] text-zinc-100 outline-none"
              />
            ) : (
              <div className="flex min-w-0 items-baseline gap-1.5" title={`${node.id} (${node.type}) — double click to rename`}>
                <span className="truncate font-medium">{node.id}</span>
                {textPreview && (
                  <span className="truncate text-[10px] text-zinc-500">{textPreview}</span>
                )}
              </div>
            )}

            {!isVisibleInSim && (
              <span title="Hidden in current simulator state">
                <EyeOff className="h-3 w-3 shrink-0 text-amber-400" />
              </span>
            )}
          </div>

          {!isRoot && renamingId !== node.id && (
            <div className="hidden shrink-0 items-center gap-0.5 group-hover:flex">
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  wrapNode(node.id, "card");
                }}
                title="Wrap inside Card"
                className="rounded p-0.5 text-zinc-400 hover:bg-white/[0.08] hover:text-emerald-300"
              >
                <PackagePlus className="h-3 w-3" />
              </button>
              <button
                type="button"
                disabled={index === 0}
                onClick={(e) => {
                  e.stopPropagation();
                  moveNode(node.id, "up");
                }}
                title="Move Up"
                className="rounded p-0.5 text-zinc-400 hover:bg-white/[0.08] hover:text-white disabled:opacity-25"
              >
                <ArrowUp className="h-3 w-3" />
              </button>
              <button
                type="button"
                disabled={index === siblingCount - 1}
                onClick={(e) => {
                  e.stopPropagation();
                  moveNode(node.id, "down");
                }}
                title="Move Down"
                className="rounded p-0.5 text-zinc-400 hover:bg-white/[0.08] hover:text-white disabled:opacity-25"
              >
                <ArrowDown className="h-3 w-3" />
              </button>
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  duplicateNode(node.id);
                }}
                title="Duplicate (⌘D)"
                className="rounded p-0.5 text-zinc-400 hover:bg-white/[0.08] hover:text-white"
              >
                <Copy className="h-3 w-3" />
              </button>
              <button
                type="button"
                onClick={(e) => {
                  e.stopPropagation();
                  deleteNode(node.id);
                }}
                title="Delete (Del)"
                className="rounded p-0.5 text-zinc-400 hover:bg-red-500/20 hover:text-red-300"
              >
                <Trash2 className="h-3 w-3" />
              </button>
            </div>
          )}
        </div>

        {!isCollapsed && controls.map(control => renderControl(node, control, depth + 1))}
        {!query && !isCollapsed && node.componentLayers?.map(layer => renderLayer(node, layer, depth + 1))}
        {container &&
          !isCollapsed &&
          node.children.map((child, idx) => renderTreeNode(child, depth + 1, idx, node.children.length))}
      </div>
    );
  };

  return (
    <div className="flex h-full flex-col overflow-hidden bg-[#111114]">
      {/* Screen Header */}
      <div className="space-y-2 border-b border-white/[0.07] p-3">
        <div className="flex items-center justify-between">
          <span className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-zinc-300">
            <Layers className="h-3.5 w-3.5 text-emerald-400" />
            Layers
          </span>
          <button
            type="button"
            onClick={() => updateScreenMeta(selectedScreenId, { scrollable: screen.scrollable === false })}
            className={`rounded-full border px-2 py-0.5 text-[10.5px] font-medium transition ${
              screen.scrollable !== false
                ? "border-emerald-500/35 bg-emerald-500/12 text-emerald-300"
                : "border-white/[0.08] bg-[#0b0b0e] text-zinc-500"
            }`}
          >
            Scroll: {screen.scrollable !== false ? "On" : "Off"}
          </button>
        </div>
        <input
          type="text"
          value={screen.title ?? ""}
          onChange={(e) => updateScreenMeta(selectedScreenId, { title: e.target.value })}
          placeholder="Screen Title"
          className="w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2.5 py-1.5 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
        />
      </div>

      <input type="search" aria-label="Find Android controls" placeholder="Find Android controls…" value={query}
        onChange={e => setQuery(e.target.value)} className="mx-2 mt-2 rounded-lg bg-zinc-950 p-2 text-xs text-zinc-100"/>
      {/* Hierarchy Tree */}
      <div className="flex-1 space-y-0.5 overflow-y-auto p-2">{renderTreeNode(screen.root, 0, 0, 1)}</div>

      {/* Collapsible Component Insert Drawer */}
      <div className="border-t border-white/[0.07] bg-[#0d0d10]">
        <button
          type="button"
          onClick={() => setPaletteOpen((v) => !v)}
          className="flex w-full items-center justify-between px-3 py-2 text-left transition hover:bg-white/[0.03]"
        >
          <span className="flex items-center gap-1.5 text-[11px] font-semibold uppercase tracking-wider text-zinc-300">
            <Plus className="h-3.5 w-3.5 text-emerald-400" />
            Insert Component
          </span>
          <span className="studio-mono max-w-28 truncate rounded bg-white/[0.05] px-1.5 py-0.5 text-[9.5px] text-emerald-400">
            → {targetContainerId}
          </span>
        </button>

        {paletteOpen && (
          <div className="space-y-2 border-t border-white/[0.06] p-2.5">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2.5 top-2 h-3 w-3 text-zinc-500" />
              <input
                type="text"
                value={paletteQuery}
                onChange={(e) => setPaletteQuery(e.target.value)}
                placeholder="Search 33 widgets or ⌘K..."
                className="w-full rounded-lg border border-white/[0.08] bg-[#16161a] py-1.5 pl-7 pr-2.5 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
              />
            </div>

            {!paletteQuery && (
              <div className="grid grid-cols-4 gap-1 rounded-lg bg-[#16161a] p-0.5 text-[10px]">
                {PALETTE_CATEGORIES.map((cat) => (
                  <button
                    key={cat}
                    type="button"
                    onClick={() => setActiveCategory(cat)}
                    className={`truncate rounded-md py-1 font-medium transition ${
                      activeCategory === cat
                        ? "bg-[#222228] text-zinc-100 shadow-sm"
                        : "text-zinc-500 hover:text-zinc-300"
                    }`}
                  >
                    {cat === "Domain Composites" ? "Domain" : cat}
                  </button>
                ))}
              </div>
            )}

            <div className="grid max-h-44 grid-cols-2 gap-1.5 overflow-y-auto pr-0.5">
              {filteredCatalog.map((item) => (
                <button
                  key={item.type}
                  type="button"
                  onClick={() => {
                    if (targetContainerId) {
                      addNode(targetContainerId, createDefaultNode(item.type as SduiNodeType));
                      pushToast(`Added ${item.label}`, "success");
                    }
                  }}
                  className="group flex items-start gap-2 rounded-lg border border-white/[0.07] bg-[#16161a] p-2 text-left transition hover:border-emerald-500/40 hover:bg-[#1c1c22]"
                >
                  <span className="mt-0.5 shrink-0">{nodeTypeIcon(item.type as SduiNodeType)}</span>
                  <div className="min-w-0">
                    <div className="truncate text-[11px] font-medium text-zinc-100 group-hover:text-emerald-300">
                      {item.label}
                    </div>
                    <div className="truncate text-[9.5px] text-zinc-500">{item.description}</div>
                  </div>
                </button>
              ))}
            </div>
          </div>
        )}
      </div>
    </div>
  );
}
