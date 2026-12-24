"use client";

import React, { useEffect, useLayoutEffect, useMemo, useRef, useState } from "react";
import { createPortal } from "react-dom";
import { Check, ChevronDown, Search } from "lucide-react";

export interface StudioSelectOption<T extends string = string> {
  value: T;
  label: string;
  description?: string;
  group?: string;
  swatchHex?: string;
  badge?: string;
}

/**
 * Viewport-aware portal popover so dropdowns, swatch pickers, and icon grids
 * never clip inside scrollable sidebars or accordions.
 */
export function StudioFloatingPopover({
  open,
  anchorRef,
  onClose,
  width = 272,
  align = "left",
  children,
}: {
  open: boolean;
  anchorRef: React.RefObject<HTMLElement | null>;
  onClose: () => void;
  width?: number;
  align?: "left" | "right";
  children: React.ReactNode;
}) {
  const panelRef = useRef<HTMLDivElement>(null);
  const [coords, setCoords] = useState<{ top: number; left: number; width: number; flipped: boolean } | null>(null);

  useLayoutEffect(() => {
    if (!open) return;

    const recompute = () => {
      const anchor = anchorRef.current;
      if (!anchor) return;
      const rect = anchor.getBoundingClientRect();
      const panelWidth = Math.max(width, rect.width);
      const estHeight = panelRef.current?.offsetHeight ?? 280;
      const spaceBelow = window.innerHeight - rect.bottom - 12;
      const spaceAbove = rect.top - 12;
      const flipped = spaceBelow < Math.min(estHeight, 260) && spaceAbove > spaceBelow;

      const rawLeft = align === "right" ? rect.right - panelWidth : rect.left;
      const clampedLeft = Math.max(10, Math.min(rawLeft, window.innerWidth - panelWidth - 10));
      const top = flipped
        ? Math.max(10, rect.top - estHeight - 6)
        : Math.min(rect.bottom + 6, Math.max(10, window.innerHeight - estHeight - 10));

      setCoords({ top, left: clampedLeft, width: panelWidth, flipped });
    };

    recompute();
    window.addEventListener("resize", recompute);
    window.addEventListener("scroll", recompute, true);
    return () => {
      window.removeEventListener("resize", recompute);
      window.removeEventListener("scroll", recompute, true);
    };
  }, [align, anchorRef, open, width]);

  useEffect(() => {
    if (!open) return;
    const onOutside = (e: MouseEvent) => {
      const target = e.target as Node;
      if (
        anchorRef.current?.contains(target) ||
        panelRef.current?.contains(target)
      ) {
        return;
      }
      onClose();
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === "Escape") onClose();
    };
    document.addEventListener("mousedown", onOutside);
    window.addEventListener("keydown", onKey);
    return () => {
      document.removeEventListener("mousedown", onOutside);
      window.removeEventListener("keydown", onKey);
    };
  }, [anchorRef, onClose, open]);

  if (!open || typeof document === "undefined") return null;

  return createPortal(
    <div
      ref={panelRef}
      data-studio-popover="true"
      style={{
        position: "fixed",
        top: coords ? `${coords.top}px` : "-9999px",
        left: coords ? `${coords.left}px` : "-9999px",
        width: `${coords?.width ?? width}px`,
        zIndex: 90,
        opacity: coords ? 1 : 0,
      }}
      className="overflow-hidden rounded-xl border border-white/[0.12] bg-[#151519] shadow-[0_22px_60px_rgba(0,0,0,0.88)]"
    >
      {children}
    </div>,
    document.body,
  );
}

export function StudioSelect<T extends string = string>({
  value,
  options,
  onChange,
  placeholder = "Select...",
  searchable = false,
  className = "",
  triggerClassName = "",
  align = "left",
}: {
  value: T;
  options: Array<StudioSelectOption<T>>;
  onChange: (next: T) => void;
  placeholder?: string;
  searchable?: boolean;
  className?: string;
  triggerClassName?: string;
  align?: "left" | "right";
}) {
  const [open, setOpen] = useState(false);
  const [query, setQuery] = useState("");
  const containerRef = useRef<HTMLDivElement>(null);

  const current = options.find((o) => o.value === value);
  const filtered = useMemo(() => {
    const q = query.trim().toLowerCase();
    if (!q) return options;
    return options.filter(
      (o) =>
        o.label.toLowerCase().includes(q) ||
        o.value.toLowerCase().includes(q) ||
        (o.description ?? "").toLowerCase().includes(q),
    );
  }, [options, query]);

  return (
    <div ref={containerRef} className={`relative ${className}`}>
      <button
        type="button"
        onClick={() => {
          setQuery("");
          setOpen((v) => !v);
        }}
        className={`flex w-full items-center justify-between gap-2 rounded-lg border border-white/[0.09] bg-[#18181c] px-2.5 py-1.5 text-left text-xs text-zinc-100 transition hover:border-white/[0.18] focus:border-emerald-500/60 focus:outline-none ${triggerClassName}`}
      >
        <span className="flex min-w-0 items-center gap-2 truncate">
          {current?.swatchHex && (
            <span
              className="h-3.5 w-3.5 shrink-0 rounded-full border border-white/20"
              style={{ backgroundColor: current.swatchHex }}
            />
          )}
          <span className="truncate font-medium">{current?.label ?? placeholder}</span>
        </span>
        <ChevronDown className={`h-3.5 w-3.5 shrink-0 text-zinc-500 transition ${open ? "rotate-180" : ""}`} />
      </button>

      <StudioFloatingPopover
        open={open}
        anchorRef={containerRef}
        align={align}
        width={256}
        onClose={() => setOpen(false)}
      >
        {searchable && (
          <div className="border-b border-white/[0.07] p-2">
            <div className="relative">
              <Search className="pointer-events-none absolute left-2 top-2 h-3 w-3 text-zinc-500" />
              <input
                type="text"
                autoFocus
                value={query}
                onChange={(e) => setQuery(e.target.value)}
                placeholder="Filter..."
                className="w-full rounded-md border border-white/[0.07] bg-[#0e0e11] py-1 pl-6 pr-2 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
              />
            </div>
          </div>
        )}

        <div className="max-h-60 overflow-y-auto p-1">
          {filtered.length === 0 ? (
            <div className="px-3 py-4 text-center text-[11px] text-zinc-500">No matches</div>
          ) : (
            filtered.map((opt, idx) => {
              const showGroupHeader = opt.group && (idx === 0 || filtered[idx - 1].group !== opt.group);
              const selected = opt.value === value;
              return (
                <React.Fragment key={opt.value}>
                  {showGroupHeader && (
                    <div className="px-2 pb-1 pt-2 text-[10px] font-semibold uppercase tracking-wider text-zinc-500">
                      {opt.group}
                    </div>
                  )}
                  <button
                    type="button"
                    onClick={() => {
                      onChange(opt.value);
                      setOpen(false);
                    }}
                    className={`flex w-full items-center justify-between gap-2 rounded-lg px-2 py-1.5 text-left text-xs transition ${
                      selected
                        ? "bg-emerald-500/15 text-emerald-300"
                        : "text-zinc-200 hover:bg-white/[0.05]"
                    }`}
                  >
                    <span className="flex min-w-0 items-center gap-2">
                      {opt.swatchHex && (
                        <span
                          className="h-3.5 w-3.5 shrink-0 rounded-full border border-white/20"
                          style={{ backgroundColor: opt.swatchHex }}
                        />
                      )}
                      <span className="min-w-0">
                        <span className="block truncate font-medium">{opt.label}</span>
                        {opt.description && (
                          <span className="block truncate text-[10px] text-zinc-500">{opt.description}</span>
                        )}
                      </span>
                    </span>
                    <span className="flex shrink-0 items-center gap-1.5">
                      {opt.badge && (
                        <span className="studio-mono rounded bg-white/[0.06] px-1 py-0.5 text-[9px] text-zinc-400">
                          {opt.badge}
                        </span>
                      )}
                      {selected && <Check className="h-3.5 w-3.5 text-emerald-400" />}
                    </span>
                  </button>
                </React.Fragment>
              );
            })
          )}
        </div>
      </StudioFloatingPopover>
    </div>
  );
}

export function StudioSegmented<T extends string>({
  value,
  options,
  onChange,
  size = "sm",
  className = "",
}: {
  value: T;
  options: Array<{ value: T; label: React.ReactNode; title?: string }>;
  onChange: (next: T) => void;
  size?: "xs" | "sm";
  className?: string;
}) {
  return (
    <div
      className={`inline-flex rounded-lg border border-white/[0.08] bg-[#0e0e11] p-0.5 ${className}`}
    >
      {options.map((opt) => {
        const active = opt.value === value;
        return (
          <button
            key={opt.value}
            type="button"
            title={opt.title}
            onClick={() => onChange(opt.value)}
            className={`flex flex-1 items-center justify-center gap-1 rounded-md font-medium transition ${
              size === "xs" ? "px-2 py-1 text-[11px]" : "px-2.5 py-1 text-xs"
            } ${
              active
                ? "bg-[#222228] text-zinc-50 shadow-sm ring-1 ring-white/[0.08]"
                : "text-zinc-400 hover:text-zinc-200"
            }`}
          >
            {opt.label}
          </button>
        );
      })}
    </div>
  );
}

export function StudioSwitch({
  label,
  description,
  checked,
  onChange,
}: {
  label: string;
  description?: string;
  checked: boolean;
  onChange: (next: boolean) => void;
}) {
  return (
    <button
      type="button"
      role="switch"
      aria-checked={checked}
      onClick={() => onChange(!checked)}
      className="flex w-full items-center justify-between gap-3 rounded-lg border border-white/[0.07] bg-[#16161a] px-2.5 py-2 text-left transition hover:border-white/[0.14]"
    >
      <div className="min-w-0">
        <div className="text-xs font-medium text-zinc-200">{label}</div>
        {description && <div className="truncate text-[10px] text-zinc-500">{description}</div>}
      </div>
      <span
        className={`relative inline-flex h-4.5 w-8 shrink-0 items-center rounded-full transition ${
          checked ? "bg-emerald-500" : "bg-zinc-700"
        }`}
      >
        <span
          className={`inline-block h-3.5 w-3.5 transform rounded-full bg-white shadow transition ${
            checked ? "translate-x-4" : "translate-x-0.5"
          }`}
        />
      </span>
    </button>
  );
}

export function StudioSection({
  title,
  badge,
  defaultOpen = true,
  children,
}: {
  title: string;
  badge?: string | number;
  defaultOpen?: boolean;
  children: React.ReactNode;
}) {
  const [open, setOpen] = useState(defaultOpen);
  return (
    <div className="rounded-xl border border-white/[0.07] bg-[#141418]">
      <button
        type="button"
        onClick={() => setOpen((v) => !v)}
        className={`flex w-full items-center justify-between px-3 py-2 text-left transition hover:bg-white/[0.03] ${
          open ? "rounded-t-xl" : "rounded-xl"
        }`}
      >
        <span className="flex items-center gap-2 text-[11px] font-semibold uppercase tracking-wider text-zinc-300">
          {title}
          {badge != null && (
            <span className="rounded bg-white/[0.07] px-1.5 py-0.2 text-[10px] font-medium text-zinc-400">
              {badge}
            </span>
          )}
        </span>
        <ChevronDown className={`h-3.5 w-3.5 text-zinc-500 transition ${open ? "" : "-rotate-90"}`} />
      </button>
      {open && <div className="space-y-2.5 border-t border-white/[0.06] p-3">{children}</div>}
    </div>
  );
}

export function Kbd({ children }: { children: React.ReactNode }) {
  return (
    <kbd className="studio-mono inline-flex items-center rounded border border-white/[0.12] bg-white/[0.05] px-1.5 py-0.5 text-[10px] font-medium text-zinc-400">
      {children}
    </kbd>
  );
}
