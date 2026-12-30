"use client";

import { developerName } from "@/lib/developerName";
import React from "react";
import { RotateCcw, X } from "lucide-react";
import type { SduiBundleHistoryEntry } from "@/lib/firebase/sduiStore";
import { useStudioStore } from "@/lib/state/useStudioStore";

export function VersionHistoryDrawer({
  isOpen,
  onClose,
}: {
  isOpen: boolean;
  onClose: () => void;
}) {
  const historyEntries = useStudioStore((s) => s.historyEntries);
  const replaceFullBundle = useStudioStore((s) => s.replaceFullBundle);
  const pushToast = useStudioStore((s) => s.pushToast);

  if (!isOpen) return null;

  return (
    <div className="fixed inset-y-0 right-0 z-50 flex w-96 flex-col border-l border-white/[0.1] bg-[#111115] shadow-[-24px_0_64px_rgba(0,0,0,0.85)]">
      <div className="flex items-center justify-between border-b border-white/[0.08] px-4 py-3">
        <div>
          <h3 className="text-sm font-bold text-zinc-100">Published Version History</h3>
          <p className="text-[11px] text-zinc-400">Load any archived release into your working draft</p>
        </div>
        <button type="button" onClick={onClose} className="rounded-lg p-1 text-zinc-400 hover:bg-white/[0.06] hover:text-white">
          <X className="h-4 w-4" />
        </button>
      </div>

      <div className="flex-1 space-y-2.5 overflow-y-auto p-4 text-xs">
        {historyEntries.length === 0 ? (
          <div className="rounded-xl border border-dashed border-white/[0.09] p-6 text-center text-zinc-500">
            No archived releases yet. Publishing a new update archives the previous live bundle automatically.
          </div>
        ) : (
          historyEntries.map((entry: SduiBundleHistoryEntry) => (
            <div key={entry.version} className="space-y-2 rounded-xl border border-white/[0.08] bg-[#16161b] p-3">
              <div className="flex items-center justify-between">
                <span className="studio-mono font-bold text-emerald-400">v{entry.version}</span>
                <span className="text-[10px] text-zinc-500">
                  {entry.publishedAt ? new Date(entry.publishedAt).toLocaleString() : ""}
                </span>
              </div>
              <div className="text-zinc-200">{entry.releaseNote || "No release notes"}</div>
              <div className="flex items-center justify-between pt-1">
                <span className="text-[10px] text-zinc-500">by {developerName(entry.publishedBy)}</span>
                <button
                  type="button"
                  onClick={() => {
                    replaceFullBundle(entry.bundle);
                    pushToast(`Loaded v${entry.version} into draft — Publish to rollback`, "info");
                    onClose();
                  }}
                  className="flex items-center gap-1 rounded-lg border border-white/[0.08] bg-[#1e1e24] px-2.5 py-1 text-[11px] font-medium text-emerald-300 hover:border-emerald-500/40"
                >
                  <RotateCcw className="h-3 w-3" /> Load into Draft
                </button>
              </div>
            </div>
          ))
        )}
      </div>
    </div>
  );
}
