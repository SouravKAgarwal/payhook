"use client";

import { useEffect } from "react";
import { findParentId, useStudioStore } from "./useStudioStore";

export function useStudioShortcuts() {
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const target = e.target as HTMLElement | null;
      const isTyping =
        target != null &&
        (target.tagName === "INPUT" ||
          target.tagName === "TEXTAREA" ||
          target.tagName === "SELECT" ||
          target.isContentEditable);

      const mod = e.metaKey || e.ctrlKey;

      if (mod && e.key.toLowerCase() === "k") {
        e.preventDefault();
        const s = useStudioStore.getState();
        s.setCommandPaletteOpen(!s.commandPaletteOpen);
        return;
      }

      if (e.key === "Escape") {
        const s = useStudioStore.getState();
        if (s.commandPaletteOpen) {
          s.setCommandPaletteOpen(false);
          return;
        }
        if (!isTyping && s.selectedNodeId) {
          if (s.selectedLayerPath) {
            s.selectNode(s.selectedNodeId);
            return;
          }
          const root = s.bundle.screens[s.selectedScreenId]?.root;
          if (root && root.id !== s.selectedNodeId) {
            const parentId = findParentId(root, s.selectedNodeId);
            if (parentId) {
              s.selectNode(parentId);
            }
          }
        }
        return;
      }

      if (isTyping) return;

      const s = useStudioStore.getState();

      if (mod && e.key.toLowerCase() === "z") {
        e.preventDefault();
        if (e.shiftKey) s.redo();
        else s.undo();
        return;
      }

      if (s.selectedLayerPath && (e.key === "Delete" || e.key === "Backspace" || (mod && e.key.toLowerCase() === "d"))) {
        e.preventDefault();
        return;
      }
      if (mod && e.key.toLowerCase() === "d" && s.selectedNodeId) {
        e.preventDefault();
        s.duplicateNode(s.selectedNodeId);
        return;
      }

      if ((e.key === "Delete" || e.key === "Backspace") && s.selectedNodeId) {
        const root = s.bundle.screens[s.selectedScreenId]?.root;
        if (root && root.id !== s.selectedNodeId) {
          e.preventDefault();
          s.deleteNode(s.selectedNodeId);
        }
        return;
      }

      if (e.key === "[") {
        e.preventDefault();
        s.toggleSidebarCollapsed("left");
        return;
      }

      if (e.key === "]") {
        e.preventDefault();
        s.toggleSidebarCollapsed("right");
      }
    };

    window.addEventListener("keydown", onKeyDown);
    return () => window.removeEventListener("keydown", onKeyDown);
  }, []);
}
