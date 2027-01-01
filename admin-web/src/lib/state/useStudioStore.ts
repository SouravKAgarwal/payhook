import { create } from "zustand";
import { withLayers } from "../sdui/componentLayers";
import type { SduiBundleHistoryEntry } from "../firebase/sduiStore";
import { createSimulatorState, type SimulatorPresetId, type SimulatorState } from "../sdui/bindingsCatalog";
import { cloneBundle, DEFAULT_BUNDLE } from "../sdui/defaultBundle";
import {
  isContainerNode,
  type AppRole,
  type NativeLayer,
  type ColorTokenName,
  type SduiBundle,
  type SduiDimensionTokens,
  type SduiNavigationConfig,
  type SduiNode,
  type SduiScreenId,
  type SduiScreenSchema,
  type SduiTextStyleSpec,
  type SduiVectorIcon,
  type TypographyTokenName,
} from "../sdui/schema";

export type StudioSidebarTab = "tree" | "theme" | "icons" | "navigation" | "json";
export type StudioSyncStatus = "idle" | "loading" | "saving" | "publishing" | "error";
export type CanvasZoomMode = "fit" | number;
export type CanvasInteractionMode = "select" | "interact";
export type CanvasViewMode = "single" | "storyboard";

export interface StudioToast {
  id: string;
  title: string;
  tone: "info" | "success" | "warning" | "error";
}

export interface StudioStoreState {
  bundle: SduiBundle;
  publishedBundle: SduiBundle | null;
  historyEntries: SduiBundleHistoryEntry[];
  selectedScreenId: SduiScreenId;
  selectedNodeId: string | null;
  selectedLayerPath: string | null;
  updateNativeLayer: (key: string, layer: NativeLayer | null) => void;
  hoveredNodeId: string | null;
  activeSidebarTab: StudioSidebarTab;
  previewThemeMode: "light" | "dark";
  previewDevice: "phone" | "tablet";
  canvasZoom: CanvasZoomMode;
  canvasInteractionMode: CanvasInteractionMode;
  canvasViewMode: CanvasViewMode;
  showLayoutBounds: boolean;
  leftSidebarCollapsed: boolean;
  rightSidebarCollapsed: boolean;
  commandPaletteOpen: boolean;
  toasts: StudioToast[];
  simulator: SimulatorState;
  past: SduiBundle[];
  future: SduiBundle[];
  isDirty: boolean;
  syncStatus: StudioSyncStatus;
  statusMessage: string | null;

  initFromWorkspace: (
    published: SduiBundle | null,
    draft: SduiBundle | null,
    history: SduiBundleHistoryEntry[],
  ) => void;
  setSyncStatus: (status: StudioSyncStatus, message?: string | null) => void;
  selectScreen: (screenId: SduiScreenId) => void;
  selectNode: (nodeId: string | null, layerPath?: string | null) => void;
  setHoveredNode: (nodeId: string | null) => void;
  setSidebarTab: (tab: StudioSidebarTab) => void;
  setPreviewThemeMode: (mode: "light" | "dark") => void;
  setPreviewDevice: (device: "phone" | "tablet") => void;
  setCanvasZoom: (zoom: CanvasZoomMode) => void;
  setCanvasInteractionMode: (mode: CanvasInteractionMode) => void;
  setCanvasViewMode: (mode: CanvasViewMode) => void;
  setShowLayoutBounds: (show: boolean) => void;
  toggleSidebarCollapsed: (side: "left" | "right") => void;
  setCommandPaletteOpen: (open: boolean) => void;
  pushToast: (title: string, tone?: StudioToast["tone"]) => void;
  dismissToast: (id: string) => void;
  setSimulatorPreset: (presetId: SimulatorPresetId) => void;
  setSimulatorRole: (role: AppRole) => void;
  toggleSimulatorFlag: (key: string) => void;
  setSimulatorBooleanState: (
    field: "hasQrProfile" | "isLoadingFeed" | "isActivitySearchOpen" | "hasTransactions",
    val: boolean,
  ) => void;
  setSimulatorString: (key: string, value: string) => void;
  setSimulatorNumber: (key: string, value: number) => void;

  undo: () => void;
  redo: () => void;

  updateBundleMeta: (patch: Partial<Pick<SduiBundle, "minAppVersionCode" | "releaseNote">>) => void;
  updateScreenMeta: (screenId: SduiScreenId, patch: Partial<Pick<SduiScreenSchema, "title" | "scrollable" | "backgroundColor">>) => void;
  updateNode: (nodeId: string, updater: (node: SduiNode) => SduiNode) => void;
  addNode: (parentId: string, node: SduiNode, index?: number) => void;
  deleteNode: (nodeId: string) => void;
  duplicateNode: (nodeId: string) => void;
  moveNode: (nodeId: string, direction: "up" | "down") => void;
  wrapNode: (nodeId: string, wrapperType: "column" | "row" | "card" | "box") => void;
  unwrapContainer: (nodeId: string) => void;
  renameNodeId: (oldId: string, nextId: string) => boolean;

  updatePaletteColor: (mode: "lightColors" | "darkColors", token: ColorTokenName, hex: string) => void;
  updateTypographyScale: (token: TypographyTokenName, patch: Partial<SduiTextStyleSpec>) => void;
  updateDimensionToken: (key: keyof SduiDimensionTokens, value: number) => void;

  upsertVectorIcon: (icon: SduiVectorIcon) => void;
  deleteVectorIcon: (iconId: string) => void;

  updateNavigation: (updater: (nav: SduiNavigationConfig) => SduiNavigationConfig) => void;

  setStringEntry: (key: string, value: string) => void;
  deleteStringEntry: (key: string) => void;

  replaceFullBundle: (next: SduiBundle) => void;
  resetToBundledDefault: () => void;
  markSaved: () => void;
  markPublished: (published: SduiBundle, history?: SduiBundleHistoryEntry[]) => void;
}

export function findNodeById(root: SduiNode, id: string): SduiNode | null {
  if (root.id === id) return root;
  if (isContainerNode(root)) {
    for (const child of root.children) {
      const hit = findNodeById(child, id);
      if (hit) return hit;
    }
  }
  return null;
}

export function findParentId(root: SduiNode, id: string): string | null {
  if (!isContainerNode(root)) return null;
  for (const child of root.children) {
    if (child.id === id) return root.id;
    const nested = findParentId(child, id);
    if (nested) return nested;
  }
  return null;
}

export function getAncestorChain(root: SduiNode, targetId: string | null): SduiNode[] {
  if (!targetId) return [root];
  if (root.id === targetId) return [root];
  if (isContainerNode(root)) {
    for (const child of root.children) {
      const sub = getAncestorChain(child, targetId);
      if (sub.length > 0 && sub[sub.length - 1].id === targetId) {
        return [root, ...sub];
      }
    }
  }
  return [];
}

function mapTree(node: SduiNode, targetId: string, fn: (n: SduiNode) => SduiNode): SduiNode {
  if (node.id === targetId) return fn(node);
  if (isContainerNode(node)) {
    return {
      ...node,
      children: node.children.map((child) => mapTree(child, targetId, fn)),
    };
  }
  return node;
}

function removeFromTree(node: SduiNode, targetId: string): SduiNode {
  if (!isContainerNode(node)) return node;
  return {
    ...node,
    children: node.children
      .filter((child) => child.id !== targetId)
      .map((child) => removeFromTree(child, targetId)),
  };
}

function reidClone(node: SduiNode, seenIds: Set<string>, layers: SduiBundle["nativeLayers"]): SduiNode {
  let candidate = `${node.id}_copy`;
  let i = 2;
  while (seenIds.has(candidate)) {
    candidate = `${node.id}_copy${i++}`;
  }
  seenIds.add(candidate);
  if (layers) {
    for (const [key, value] of Object.entries(layers)) {
      if (key.startsWith(node.id + ":")) layers[candidate + key.slice(node.id.length)] = structuredClone(value);
    }
  }
  if (isContainerNode(node)) {
    return {
      ...node,
      id: candidate,
      children: node.children.map((child) => reidClone(child, seenIds, layers)),
    };
  }
  return { ...node, id: candidate };
}

function collectNodeIds(node: SduiNode, set = new Set<string>()): Set<string> {
  set.add(node.id);
  if (isContainerNode(node)) {
    for (const child of node.children) collectNodeIds(child, set);
  }
  return set;
}

export function collectIconUsages(bundle: SduiBundle, iconId: string): string[] {
  const usages: string[] = [];
  if (bundle.navigation.topBar.logoIcon.iconId === iconId) usages.push("Navigation TopBar Logo");
  if (bundle.navigation.topBar.qrShortcutIcon.iconId === iconId) usages.push("Navigation QR Shortcut");
  for (const tab of bundle.navigation.bottomNav.tabs) {
    if (tab.selectedIcon.iconId === iconId || tab.unselectedIcon.iconId === iconId) {
      usages.push(`Tab: ${tab.label}`);
    }
  }
  const checkJson = (obj: unknown): boolean => JSON.stringify(obj).includes(`"iconId":"${iconId}"`);
  for (const [screenId, screen] of Object.entries(bundle.screens)) {
    if (checkJson(screen.root)) usages.push(`Screen: ${screenId}`);
  }
  return usages;
}

const initialBundle = cloneBundle(DEFAULT_BUNDLE);

export const useStudioStore = create<StudioStoreState>((set, get) => {
  const commit = (mutator: (draft: SduiBundle) => SduiBundle) => {
    const state = get();
    const snapshot = cloneBundle(state.bundle);
    const next = mutator(cloneBundle(state.bundle));
    set({
      bundle: next,
      past: [...state.past.slice(-39), snapshot],
      future: [],
      isDirty: true,
    });
  };

  return {
    bundle: initialBundle,
    publishedBundle: cloneBundle(DEFAULT_BUNDLE),
    historyEntries: [],
    selectedScreenId: "tab_home",
    selectedLayerPath: null,
    selectedNodeId: null,
    hoveredNodeId: null,
    activeSidebarTab: "tree",
    previewThemeMode: "light",
    previewDevice: "phone",
    canvasZoom: "fit",
    canvasInteractionMode: "select",
    canvasViewMode: "single",
    showLayoutBounds: false,
    leftSidebarCollapsed: false,
    rightSidebarCollapsed: false,
    commandPaletteOpen: false,
    toasts: [],
    simulator: createSimulatorState("admin_healthy"),
    past: [],
    future: [],
    isDirty: false,
    syncStatus: "idle",
    statusMessage: null,

    initFromWorkspace: (published, draft, history) => {
      const active = cloneBundle(draft ?? published ?? DEFAULT_BUNDLE);
      set({
        bundle: active,
        publishedBundle: published ? cloneBundle(published) : null,
        historyEntries: history,
        selectedLayerPath: null,
        selectedNodeId: null,
        hoveredNodeId: null,
        past: [],
        future: [],
        isDirty: Boolean(draft && published && JSON.stringify(draft) !== JSON.stringify(published)),
        syncStatus: "idle",
      });
    },

    setSyncStatus: (syncStatus, statusMessage = null) => set({ syncStatus, statusMessage }),

    selectScreen: (selectedScreenId) => {
      set({
        selectedScreenId,
        selectedLayerPath: null,
        selectedNodeId: null,
        hoveredNodeId: null,
      });
    },

    selectNode: (selectedNodeId, selectedLayerPath = null) => set({ selectedNodeId, selectedLayerPath }),
    setHoveredNode: (hoveredNodeId) => set({ hoveredNodeId }),
    setSidebarTab: (activeSidebarTab) => set({ activeSidebarTab, leftSidebarCollapsed: false }),
    setPreviewThemeMode: (previewThemeMode) => set({ previewThemeMode }),
    setPreviewDevice: (previewDevice) => set({ previewDevice }),
    setCanvasZoom: (canvasZoom) => set({ canvasZoom }),
    setCanvasInteractionMode: (canvasInteractionMode) => set({ canvasInteractionMode }),
    setCanvasViewMode: (canvasViewMode) => set({ canvasViewMode }),
    setShowLayoutBounds: (showLayoutBounds) => set({ showLayoutBounds }),
    toggleSidebarCollapsed: (side) =>
      set((s) =>
        side === "left"
          ? { leftSidebarCollapsed: !s.leftSidebarCollapsed }
          : { rightSidebarCollapsed: !s.rightSidebarCollapsed },
      ),
    setCommandPaletteOpen: (commandPaletteOpen) => set({ commandPaletteOpen }),
    pushToast: (title, tone = "info") => {
      const id = `t_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 6)}`;
      set((s) => ({ toasts: [...s.toasts.slice(-3), { id, title, tone }] }));
      if (typeof window !== "undefined") {
        window.setTimeout(() => get().dismissToast(id), 3200);
      }
    },
    dismissToast: (id) =>
      set((s) => ({ toasts: s.toasts.filter((t) => t.id !== id) })),

    setSimulatorPreset: (presetId) => set({ simulator: createSimulatorState(presetId) }),
    setSimulatorRole: (role) =>
      set((s) => ({
        simulator: {
          ...s.simulator,
          role,
          flags: {
            ...s.simulator.flags,
            "capabilities.canListen": role !== "VIEWER",
            "tx.canDelete": role === "ADMIN" || role === "STANDALONE",
          },
        },
      })),
    toggleSimulatorFlag: (key) =>
      set((s) => ({
        simulator: {
          ...s.simulator,
          flags: { ...s.simulator.flags, [key]: !s.simulator.flags[key] },
        },
      })),
    setSimulatorBooleanState: (field, val) =>
      set((s) => ({
        simulator: { ...s.simulator, [field]: val },
      })),
    setSimulatorString: (key, value) =>
      set((s) => ({
        simulator: { ...s.simulator, strings: { ...s.simulator.strings, [key]: value } },
      })),
    setSimulatorNumber: (key, value) =>
      set((s) => ({
        simulator: { ...s.simulator, numbers: { ...s.simulator.numbers, [key]: value } },
      })),

    undo: () => {
      const { past, bundle, future } = get();
      if (past.length === 0) return;
      const previous = past[past.length - 1];
      set({
        bundle: previous,
        past: past.slice(0, -1),
        future: [bundle, ...future.slice(0, 39)],
        isDirty: true,
      });
      get().pushToast("Undid last change", "info");
    },

    redo: () => {
      const { past, bundle, future } = get();
      if (future.length === 0) return;
      const [next, ...rest] = future;
      set({
        bundle: next,
        past: [...past, bundle],
        future: rest,
        isDirty: true,
      });
      get().pushToast("Redid change", "info");
    },

    updateBundleMeta: (patch) =>
      commit((draft) => ({
        ...draft,
        ...patch,
      })),

    updateScreenMeta: (screenId, patch) =>
      commit((draft) => {
        const current = draft.screens[screenId];
        if (!current) return draft;
        draft.screens[screenId] = { ...current, ...patch };
        return draft;
      }),

    updateNativeLayer: (key, layer) => commit(draft => {
      const layers = draft.nativeLayers ?? {};
      if (layer) layers[key] = layer;
      else delete layers[key];
      if (Object.keys(layers).length) draft.nativeLayers = layers;
      else delete draft.nativeLayers;
      return draft;
    }),

    updateNode: (nodeId, updater) =>
      commit((draft) => {
        const screenId = get().selectedScreenId;
        const screen = draft.screens[screenId];
        if (!screen) return draft;
        screen.root = mapTree(screen.root, nodeId, node => withLayers(updater(node)));
        return draft;
      }),

    addNode: (parentId, node, index) => {
      const screenId = get().selectedScreenId;
      const existingIds = collectNodeIds(get().bundle.screens[screenId].root);
      let finalId = node.id;
      let count = 2;
      while (existingIds.has(finalId)) {
        finalId = `${node.id}_${count++}`;
      }
      const nextNode = withLayers({ ...node, id: finalId });
      commit((draft) => {
        const screen = draft.screens[screenId];
        screen.root = mapTree(screen.root, parentId, (parent) => {
          if (!isContainerNode(parent)) return parent;
          const nextChildren = [...parent.children];
          if (index == null || index < 0 || index >= nextChildren.length) {
            nextChildren.push(nextNode);
          } else {
            nextChildren.splice(index, 0, nextNode);
          }
          return { ...parent, children: nextChildren };
        });
        return draft;
      });
      get().selectNode(nextNode.id);
    },

    deleteNode: (nodeId) => {
      const screenId = get().selectedScreenId;
      const screen = get().bundle.screens[screenId];
      if (!screen || screen.root.id === nodeId) return;
      const parentId = findParentId(screen.root, nodeId);
      commit((draft) => {
        const target = findNodeById(screen.root, nodeId);
        if (target && draft.nativeLayers) {
          const removed = collectNodeIds(target);
          for (const key of Object.keys(draft.nativeLayers)) {
            if (key.includes(":") && removed.has(key.split(":")[0])) delete draft.nativeLayers[key];
          }
        }
        draft.screens[screenId].root = removeFromTree(draft.screens[screenId].root, nodeId);
        return draft;
      });
      set({ selectedNodeId: parentId ?? screen.root.id });
    },

    duplicateNode: (nodeId) => {
      const screenId = get().selectedScreenId;
      const screen = get().bundle.screens[screenId];
      if (!screen || screen.root.id === nodeId) return;
      const parentId = findParentId(screen.root, nodeId);
      if (!parentId) return;
      const seen = collectNodeIds(screen.root);
      let duplicatedId: string | null = null;
      commit((draft) => {
        draft.screens[screenId].root = mapTree(draft.screens[screenId].root, parentId, (parent) => {
          if (!isContainerNode(parent)) return parent;
          const idx = parent.children.findIndex((c) => c.id === nodeId);
          if (idx < 0) return parent;
          const copy = reidClone(parent.children[idx], seen, draft.nativeLayers);
          duplicatedId = copy.id;
          const nextChildren = [...parent.children];
          nextChildren.splice(idx + 1, 0, copy);
          return { ...parent, children: nextChildren };
        });
        return draft;
      });
      if (duplicatedId) set({ selectedNodeId: duplicatedId });
    },

    moveNode: (nodeId, direction) => {
      const screenId = get().selectedScreenId;
      const screen = get().bundle.screens[screenId];
      if (!screen || screen.root.id === nodeId) return;
      const parentId = findParentId(screen.root, nodeId);
      if (!parentId) return;
      commit((draft) => {
        draft.screens[screenId].root = mapTree(draft.screens[screenId].root, parentId, (parent) => {
          if (!isContainerNode(parent)) return parent;
          const idx = parent.children.findIndex((c) => c.id === nodeId);
          if (idx < 0) return parent;
          const swapIdx = direction === "up" ? idx - 1 : idx + 1;
          if (swapIdx < 0 || swapIdx >= parent.children.length) return parent;
          const nextChildren = [...parent.children];
          const [moved] = nextChildren.splice(idx, 1);
          nextChildren.splice(swapIdx, 0, moved);
          return { ...parent, children: nextChildren };
        });
        return draft;
      });
    },

    wrapNode: (nodeId, wrapperType) => {
      const screenId = get().selectedScreenId;
      const screen = get().bundle.screens[screenId];
      if (!screen || screen.root.id === nodeId) return;
      const parentId = findParentId(screen.root, nodeId);
      if (!parentId) return;
      const seen = collectNodeIds(screen.root);
      let wrapperId = `${wrapperType}_${nodeId}`;
      let i = 2;
      while (seen.has(wrapperId)) wrapperId = `${wrapperType}_${nodeId}_${i++}`;

      commit((draft) => {
        draft.screens[screenId].root = mapTree(draft.screens[screenId].root, parentId, (parent) => {
          if (!isContainerNode(parent)) return parent;
          const idx = parent.children.findIndex((c) => c.id === nodeId);
          if (idx < 0) return parent;
          const target = parent.children[idx];
          const wrapper: SduiNode =
            wrapperType === "card"
              ? {
                  id: wrapperId,
                  type: "card",
                  variant: "outlined",
                  spacingDp: 10,
                  style: { widthMode: "fill", heightMode: "wrap", alpha: 1, paddingStartDp: 14, paddingTopDp: 14, paddingEndDp: 14, paddingBottomDp: 14 },
                  children: [target],
                }
              : wrapperType === "box"
                ? {
                    id: wrapperId,
                    type: "box",
                    style: { widthMode: "fill", heightMode: "wrap", alpha: 1 },
                    children: [target],
                  }
                : {
                    id: wrapperId,
                    type: wrapperType,
                    spacingDp: 10,
                    style: { widthMode: "fill", heightMode: "wrap", alpha: 1 },
                    children: [target],
                  };
          const nextChildren = [...parent.children];
          nextChildren.splice(idx, 1, wrapper);
          return { ...parent, children: nextChildren };
        });
        return draft;
      });
      set({ selectedNodeId: wrapperId });
      get().pushToast(`Wrapped inside ${wrapperType}`, "success");
    },

    unwrapContainer: (nodeId) => {
      const screenId = get().selectedScreenId;
      const screen = get().bundle.screens[screenId];
      if (!screen || screen.root.id === nodeId) return;
      const target = findNodeById(screen.root, nodeId);
      if (!target || !isContainerNode(target)) return;
      const parentId = findParentId(screen.root, nodeId);
      if (!parentId) return;
      const firstChildId = target.children[0]?.id ?? parentId;

      commit((draft) => {
        draft.screens[screenId].root = mapTree(draft.screens[screenId].root, parentId, (parent) => {
          if (!isContainerNode(parent)) return parent;
          const idx = parent.children.findIndex((c) => c.id === nodeId);
          if (idx < 0) return parent;
          const nodeToUnwrap = parent.children[idx];
          if (!isContainerNode(nodeToUnwrap)) return parent;
          const nextChildren = [...parent.children];
          nextChildren.splice(idx, 1, ...nodeToUnwrap.children);
          return { ...parent, children: nextChildren };
        });
        return draft;
      });
      set({ selectedNodeId: firstChildId });
      get().pushToast(`Unwrapped ${nodeId}`, "info");
    },

    renameNodeId: (oldId, nextId) => {
      const clean = nextId.trim().replace(/[^a-zA-Z0-9_-]/g, "_");
      if (!clean || clean === oldId) return false;
      const screenId = get().selectedScreenId;
      const screen = get().bundle.screens[screenId];
      if (!screen) return false;
      const seen = collectNodeIds(screen.root);
      if (seen.has(clean)) return false;

      commit((draft) => {
        draft.screens[screenId].root = mapTree(draft.screens[screenId].root, oldId, (n) => ({ ...n, id: clean }));
        for (const [key, value] of Object.entries(draft.nativeLayers ?? {})) {
          if (draft.nativeLayers && key.startsWith(oldId + ":")) {
            draft.nativeLayers[clean + key.slice(oldId.length)] = value;
            delete draft.nativeLayers[key];
          }
        }
        return draft;
      });
      if (get().selectedNodeId === oldId) set({ selectedNodeId: clean });
      get().pushToast(`Renamed node to ${clean}`, "success");
      return true;
    },

    updatePaletteColor: (mode, token, hex) =>
      commit((draft) => {
        draft.theme[mode][token] = hex.toUpperCase();
        return draft;
      }),

    updateTypographyScale: (token, patch) =>
      commit((draft) => {
        draft.theme.typography[token] = { ...draft.theme.typography[token], ...patch };
        return draft;
      }),

    updateDimensionToken: (key, value) =>
      commit((draft) => {
        draft.theme.dimensions[key] = value;
        return draft;
      }),

    upsertVectorIcon: (icon) =>
      commit((draft) => {
        draft.icons[icon.id] = icon;
        return draft;
      }),

    deleteVectorIcon: (iconId) =>
      commit((draft) => {
        delete draft.icons[iconId];
        return draft;
      }),

    updateNavigation: (updater) =>
      commit((draft) => {
        draft.navigation = updater(draft.navigation);
        return draft;
      }),

    setStringEntry: (key, value) =>
      commit((draft) => {
        draft.strings[key] = value;
        return draft;
      }),

    deleteStringEntry: (key) =>
      commit((draft) => {
        delete draft.strings[key];
        return draft;
      }),

    replaceFullBundle: (next) => {
      commit(() => cloneBundle(next));
    },

    resetToBundledDefault: () => {
      commit(() => cloneBundle(DEFAULT_BUNDLE));
      set({ selectedNodeId: null, hoveredNodeId: null });
    },

    markSaved: () => set({ isDirty: false }),

    markPublished: (published, history) =>
      set((s) => ({
        bundle: cloneBundle(published),
        publishedBundle: cloneBundle(published),
        historyEntries: history ?? s.historyEntries,
        isDirty: false,
      })),
  };
});
