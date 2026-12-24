"use client";

import React, { useMemo, useRef, useState } from "react";
import { Check, Link2, Search, Type, Unlink2 } from "lucide-react";
import { StudioFloatingPopover, StudioSelect } from "@/components/ui/StudioPrimitives";
import { BINDING_CATALOG } from "@/lib/sdui/bindingsCatalog";
import { parseStringRefKey, resolveTemplate, toStringRef } from "@/lib/sdui/templateResolver";
import { useStudioStore } from "@/lib/state/useStudioStore";

/**
 * Editable text / template control that resolves `@str:<key>` references so
 * developers see clean string names (`app_name`) and edit actual text (`PayHook`)
 * instead of raw `@str:...` syntax.
 */
export function StringValueField({
  label,
  value,
  placeholder,
  multiline = false,
  allowBindings = false,
  onChange,
}: {
  label: string;
  value: string;
  placeholder?: string;
  multiline?: boolean;
  allowBindings?: boolean;
  onChange: (nextRawValue: string) => void;
}) {
  const bundleStrings = useStudioStore((s) => s.bundle.strings);
  const simulator = useStudioStore((s) => s.simulator);
  const setStringEntry = useStudioStore((s) => s.setStringEntry);

  const [pickerOpen, setPickerOpen] = useState(false);
  const [query, setQuery] = useState("");
  const anchorRef = useRef<HTMLButtonElement>(null);

  const stringKey = parseStringRefKey(value);
  const displayValue = stringKey ? (bundleStrings[stringKey] ?? "") : value;
  const resolvedLive =
    displayValue.includes("{{") ? resolveTemplate(displayValue, bundleStrings, simulator) : null;

  const sortedStrings = useMemo(() => {
    const q = query.trim().toLowerCase();
    return Object.entries(bundleStrings)
      .filter(([k, v]) => !q || k.toLowerCase().includes(q) || v.toLowerCase().includes(q))
      .sort(([a], [b]) => a.localeCompare(b));
  }, [bundleStrings, query]);

  const handleTextChange = (nextText: string) => {
    if (stringKey) {
      setStringEntry(stringKey, nextText);
    } else {
      onChange(nextText);
    }
  };

  return (
    <div className="space-y-1">
      <div className="flex items-center justify-between gap-2">
        <span className="truncate text-[10px] font-medium text-zinc-400">{label}</span>

        <div className="flex shrink-0 items-center gap-1">
          <button
            ref={anchorRef}
            type="button"
            onClick={() => {
              setQuery("");
              setPickerOpen((v) => !v);
            }}
            title={stringKey ? `Linked to string "${stringKey}" — click to change or unlink` : "Link to a named string entry"}
            className={`flex items-center gap-1 rounded-md border px-1.5 py-0.5 text-[10px] transition ${
              stringKey
                ? "border-emerald-500/35 bg-emerald-500/12 text-emerald-300 hover:bg-emerald-500/20"
                : "border-white/[0.08] bg-[#16161a] text-zinc-400 hover:border-white/[0.18] hover:text-zinc-200"
            }`}
          >
            {stringKey ? <Link2 className="h-2.5 w-2.5" /> : <Type className="h-2.5 w-2.5" />}
            <span className="studio-mono max-w-28 truncate">{stringKey ?? "Inline"}</span>
          </button>

          {allowBindings && (
            <div className="w-28">
              <StudioSelect
                value=""
                searchable
                placeholder="+ Binding"
                align="right"
                triggerClassName="!py-0.5 !px-1.5 !text-[10px] !border-sky-500/25 !text-sky-300 !bg-[#0b0b0e]"
                options={BINDING_CATALOG.map((b) => ({
                  value: b.key,
                  label: b.key,
                  description: `${b.sampleValue} • ${b.description}`,
                }))}
                onChange={(key) => key && handleTextChange(`${displayValue}{{${key}}}`)}
              />
            </div>
          )}
        </div>
      </div>

      {multiline ? (
        <textarea
          rows={2}
          value={displayValue}
          placeholder={placeholder}
          onChange={(e) => handleTextChange(e.target.value)}
          className="w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2.5 py-1.5 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
        />
      ) : (
        <input
          type="text"
          value={displayValue}
          placeholder={placeholder}
          onChange={(e) => handleTextChange(e.target.value)}
          className="w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2.5 py-1.5 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
        />
      )}

      {resolvedLive !== null && (
        <div className="truncate rounded-md border border-white/[0.05] bg-emerald-500/[0.06] px-2 py-0.5 text-[10px] text-emerald-300">
          Preview: {resolvedLive || "(empty)"}
        </div>
      )}

      <StudioFloatingPopover
        open={pickerOpen}
        anchorRef={anchorRef}
        align="right"
        width={276}
        onClose={() => setPickerOpen(false)}
      >
        <div className="border-b border-white/[0.07] p-2">
          <div className="relative">
            <Search className="pointer-events-none absolute left-2 top-2 h-3 w-3 text-zinc-500" />
            <input
              type="text"
              autoFocus
              value={query}
              onChange={(e) => setQuery(e.target.value)}
              placeholder="Search string names or text..."
              className="w-full rounded-md border border-white/[0.08] bg-[#0b0b0e] py-1 pl-6 pr-2 text-[11px] text-zinc-100 outline-none focus:border-emerald-500/60"
            />
          </div>
        </div>

        <div className="max-h-52 overflow-y-auto p-1 text-xs">
          {stringKey && (
            <button
              type="button"
              onClick={() => {
                onChange(displayValue);
                setPickerOpen(false);
              }}
              className="mb-1 flex w-full items-center gap-2 rounded-lg border border-white/[0.06] bg-white/[0.03] px-2 py-1.5 text-left text-[11px] text-amber-300 hover:bg-white/[0.07]"
            >
              <Unlink2 className="h-3 w-3 shrink-0" />
              <span>Unlink string &amp; use inline text</span>
            </button>
          )}

          {sortedStrings.length === 0 ? (
            <div className="py-4 text-center text-[11px] text-zinc-500">No string names match</div>
          ) : (
            sortedStrings.map(([k, v]) => {
              const selected = stringKey === k;
              return (
                <button
                  key={k}
                  type="button"
                  onClick={() => {
                    onChange(toStringRef(k));
                    setPickerOpen(false);
                  }}
                  className={`flex w-full items-center justify-between gap-2 rounded-lg px-2 py-1.5 text-left transition ${
                    selected ? "bg-emerald-500/15 text-emerald-300" : "text-zinc-200 hover:bg-white/[0.05]"
                  }`}
                >
                  <div className="min-w-0 flex-1">
                    <div className="studio-mono truncate text-[10.5px] font-semibold text-emerald-400">{k}</div>
                    <div className="truncate text-[11px] text-zinc-300">{v || "(empty)"}</div>
                  </div>
                  {selected && <Check className="h-3.5 w-3.5 shrink-0 text-emerald-400" />}
                </button>
              );
            })
          )}
        </div>
      </StudioFloatingPopover>
    </div>
  );
}
