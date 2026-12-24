"use client";

import React, { useMemo, useState } from "react";
import { AlertCircle, Check, Plus, RotateCcw, Trash2, Upload } from "lucide-react";
import { StudioSegmented } from "@/components/ui/StudioPrimitives";
import { SduiBundleSchema, SduiScreenSchemaSchema } from "@/lib/sdui/schema";
import { useStudioStore } from "@/lib/state/useStudioStore";

export function JsonAndStringsPanel() {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const setStringEntry = useStudioStore((s) => s.setStringEntry);
  const deleteStringEntry = useStudioStore((s) => s.deleteStringEntry);
  const updateBundleMeta = useStudioStore((s) => s.updateBundleMeta);
  const replaceFullBundle = useStudioStore((s) => s.replaceFullBundle);
  const resetToBundledDefault = useStudioStore((s) => s.resetToBundledDefault);
  const pushToast = useStudioStore((s) => s.pushToast);

  const [scope, setScope] = useState<"screen" | "bundle">("screen");
  const [editedText, setEditedText] = useState<string | null>(null);
  const [jsonError, setJsonError] = useState<string | null>(null);
  const [appliedFlash, setAppliedFlash] = useState(false);

  const [newKey, setNewKey] = useState("");
  const [newVal, setNewVal] = useState("");

  const canonicalJson = useMemo(() => {
    const target = scope === "screen" ? bundle.screens[selectedScreenId] : bundle;
    return JSON.stringify(target, null, 2);
  }, [bundle, selectedScreenId, scope]);

  const jsonDraft = editedText ?? canonicalJson;

  const handleApplyJson = () => {
    setJsonError(null);
    try {
      const parsedJson = JSON.parse(jsonDraft);
      if (scope === "screen") {
        const res = SduiScreenSchemaSchema.safeParse(parsedJson);
        if (!res.success) {
          setJsonError(res.error.issues.map((i) => `${i.path.join(".")}: ${i.message}`).join(" | "));
          return;
        }
        replaceFullBundle({
          ...bundle,
          screens: { ...bundle.screens, [selectedScreenId]: res.data },
        });
      } else {
        const res = SduiBundleSchema.safeParse(parsedJson);
        if (!res.success) {
          setJsonError(res.error.issues.map((i) => `${i.path.join(".")}: ${i.message}`).join(" | "));
          return;
        }
        replaceFullBundle(res.data);
      }
      setEditedText(null);
      setAppliedFlash(true);
      pushToast(`Applied validated ${scope} JSON`, "success");
      setTimeout(() => setAppliedFlash(false), 1500);
    } catch (err) {
      setJsonError(err instanceof Error ? err.message : "Invalid JSON syntax");
    }
  };

  const handleImportFile = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    const raw = await file.text();
    try {
      const parsed = JSON.parse(raw);
      const res = SduiBundleSchema.safeParse(parsed);
      if (!res.success) {
        setJsonError(res.error.issues.map((i) => `${i.path.join(".")}: ${i.message}`).join(" | "));
        return;
      }
      replaceFullBundle(res.data);
      setScope("bundle");
      setEditedText(null);
      setJsonError(null);
      pushToast(`Imported ${file.name}`, "success");
    } catch (err) {
      setJsonError(err instanceof Error ? err.message : "Failed to parse imported JSON");
    }
  };

  const stringEntries = Object.entries(bundle.strings).sort(([a], [b]) => a.localeCompare(b));

  return (
    <div className="flex h-full flex-col space-y-3 overflow-y-auto bg-[#111114] p-3 text-xs">
      <div className="space-y-2 rounded-xl border border-white/[0.08] bg-[#16161a] p-2.5">
        <div className="flex items-center justify-between">
          <span className="font-semibold text-zinc-200">Release Gate</span>
          <button
            type="button"
            onClick={() => {
              resetToBundledDefault();
              pushToast("Reset draft to APK default bundle", "info");
            }}
            className="flex items-center gap-1 rounded-md border border-white/[0.08] bg-[#0e0e12] px-2 py-0.5 text-[10px] text-amber-300 hover:border-white/[0.16]"
          >
            <RotateCcw className="h-3 w-3" /> Reset Default
          </button>
        </div>
        <label className="flex items-center justify-between gap-2">
          <span className="text-[11px] text-zinc-400">Min Android VersionCode</span>
          <input
            type="number"
            min={1}
            value={bundle.minAppVersionCode}
            onChange={(e) => updateBundleMeta({ minAppVersionCode: Math.max(1, Number(e.target.value) || 1) })}
            className="studio-mono w-20 rounded-md border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-right text-xs text-zinc-100"
          />
        </label>
      </div>

      {/* Named Strings */}
      <div className="space-y-2 rounded-xl border border-white/[0.08] bg-[#16161a] p-2.5">
        <div className="flex items-center justify-between">
          <span className="font-semibold text-zinc-200">Named Strings ({stringEntries.length})</span>
          <span className="text-[10px] text-zinc-500">Shared copy library</span>
        </div>
        <div className="grid grid-cols-5 gap-1.5">
          <input
            type="text"
            value={newKey}
            onChange={(e) => setNewKey(e.target.value)}
            placeholder="string name"
            className="studio-mono col-span-2 rounded-md border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px] text-zinc-100"
          />
          <input
            type="text"
            value={newVal}
            onChange={(e) => setNewVal(e.target.value)}
            placeholder="display text"
            className="col-span-2 rounded-md border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px] text-zinc-100"
          />
          <button
            type="button"
            onClick={() => {
              if (!newKey.trim()) return;
              setStringEntry(newKey.trim(), newVal);
              setNewKey("");
              setNewVal("");
            }}
            className="flex items-center justify-center rounded-md bg-emerald-600 text-white hover:bg-emerald-500"
          >
            <Plus className="h-3.5 w-3.5" />
          </button>
        </div>

        {stringEntries.length > 0 && (
          <div className="max-h-44 space-y-1.5 overflow-y-auto pr-1">
            {stringEntries.map(([k, v]) => (
              <div key={k} className="flex items-center gap-1.5">
                <span className="studio-mono w-32 shrink-0 truncate rounded bg-white/[0.04] px-1.5 py-0.5 text-[10px] font-medium text-emerald-400" title={k}>
                  {k}
                </span>
                <input
                  type="text"
                  value={v}
                  onChange={(e) => setStringEntry(k, e.target.value)}
                  className="flex-1 rounded-md border border-white/[0.07] bg-[#0b0b0e] px-2 py-0.5 text-[11px] text-zinc-100"
                />
                <button
                  type="button"
                  onClick={() => deleteStringEntry(k)}
                  className="rounded p-1 text-zinc-500 hover:text-red-400"
                >
                  <Trash2 className="h-3 w-3" />
                </button>
              </div>
            ))}
          </div>
        )}
      </div>

      {/* Live Zod-Validated JSON Editor */}
      <div className="flex flex-1 flex-col space-y-2 rounded-xl border border-white/[0.08] bg-[#16161a] p-2.5">
        <div className="flex items-center justify-between gap-2">
          <StudioSegmented<"screen" | "bundle">
            value={scope}
            size="xs"
            options={[
              { value: "screen", label: "Active Screen" },
              { value: "bundle", label: "Full Bundle" },
            ]}
            onChange={(nextScope) => {
              setScope(nextScope);
              setEditedText(null);
              setJsonError(null);
            }}
          />

          <label className="flex cursor-pointer items-center gap-1 rounded-md border border-white/[0.08] bg-[#0e0e12] px-2 py-1 text-[10px] text-zinc-300 hover:border-white/[0.18]">
            <Upload className="h-3 w-3" />
            Import .json
            <input type="file" accept=".json" onChange={handleImportFile} className="hidden" />
          </label>
        </div>

        <textarea
          value={jsonDraft}
          onChange={(e) => setEditedText(e.target.value)}
          spellCheck={false}
          className="studio-mono min-h-60 flex-1 rounded-lg border border-white/[0.08] bg-[#09090b] p-2.5 text-[11px] leading-relaxed text-zinc-200 outline-none focus:border-emerald-500/60"
        />

        {jsonError && (
          <div className="flex items-start gap-1.5 rounded-lg border border-red-500/35 bg-red-500/10 p-2 text-[11px] text-red-200">
            <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-red-400" />
            <span className="break-all">{jsonError}</span>
          </div>
        )}

        <button
          type="button"
          onClick={handleApplyJson}
          className="flex w-full items-center justify-center gap-1.5 rounded-lg bg-emerald-600 py-1.5 text-xs font-semibold text-white hover:bg-emerald-500"
        >
          {appliedFlash ? <Check className="h-3.5 w-3.5" /> : null}
          {appliedFlash ? "Schema Validated & Applied!" : `Validate & Apply ${scope === "screen" ? "Screen" : "Bundle"}`}
        </button>
      </div>
    </div>
  );
}
