"use client";

import React from "react";
import { StudioSelect } from "@/components/ui/StudioPrimitives";
import { ACTION_TYPES, BINDING_CATALOG } from "@/lib/sdui/bindingsCatalog";
import { SCREEN_META, type SduiAction, type SduiCondition } from "@/lib/sdui/schema";

export function createDefaultAction(type: SduiAction["type"]): SduiAction {
  switch (type) {
    case "navigate_tab":
      return { type, tabId: "nav_home" };
    case "open_sheet":
      return { type, sheetId: "sheet_transaction_detail" };
    case "open_dialog":
      return { type, dialogId: "dialog_merchant_profile" };
    case "dismiss_banner":
      return { type, bannerKey: "setup_banner" };
    case "copy_text":
      return { type, bindingKey: "tx.utrRaw", toastMessage: "Copied" };
    case "open_system_settings":
      return { type, target: "notification_listener" };
    case "toggle_pref":
      return { type, prefKey: "soundboxEnabled" };
    case "set_theme_mode":
      return { type, mode: "SYSTEM" };
    case "scan_qr":
      return { type, target: "qr_tab" };
    case "export_transactions":
      return { type, format: "prompt" };
    case "open_url":
      return { type, url: "https://github.com/codily" };
    case "show_toast":
      return { type, message: "Action triggered" };
    case "submit_form":
      return { type, formId: "merchant_profile" };
    case "custom":
      return { type, key: "custom_event", payload: {} };
    default:
      return { type } as SduiAction;
  }
}

const inputCls =
  "w-full rounded-lg border border-white/[0.08] bg-[#0d0d11] px-2.5 py-1.5 text-xs text-zinc-100 outline-none focus:border-emerald-500/60";

export function ActionEditor({
  label = "On Click Action",
  value,
  allowNull = false,
  onChange,
}: {
  label?: string;
  value: SduiAction | null | undefined;
  allowNull?: boolean;
  onChange: (next: SduiAction | null) => void;
}) {
  if (!value) {
    return (
      <div className="flex items-center justify-between rounded-lg border border-white/[0.07] bg-[#16161a] px-2.5 py-1.5">
        <span className="text-[11px] text-zinc-400">{label}: None</span>
        <button
          type="button"
          onClick={() => onChange(createDefaultAction("navigate_tab"))}
          className="rounded-md border border-emerald-500/30 bg-emerald-500/10 px-2 py-0.5 text-[10.5px] font-medium text-emerald-300 hover:bg-emerald-500/20"
        >
          + Set Action
        </button>
      </div>
    );
  }

  return (
    <div className="space-y-2 rounded-xl border border-white/[0.08] bg-[#16161a] p-2.5 text-xs">
      <div className="flex items-center justify-between gap-2">
        <span className="text-[11px] font-semibold text-zinc-200">{label}</span>
        {allowNull && (
          <button
            type="button"
            onClick={() => onChange(null)}
            className="text-[10.5px] text-zinc-400 hover:text-red-300"
          >
            Clear
          </button>
        )}
      </div>

      <StudioSelect<SduiAction["type"]>
        value={value.type}
        searchable
        options={ACTION_TYPES.map((a) => ({
          value: a.type,
          label: a.label,
          badge: a.type,
        }))}
        onChange={(nextType) => onChange(createDefaultAction(nextType))}
      />

      {value.type === "navigate_tab" && (
        <input
          type="text"
          value={value.tabId}
          onChange={(e) => onChange({ ...value, tabId: e.target.value })}
          placeholder="tabId (e.g. nav_qr, nav_transactions)"
          className={`studio-mono ${inputCls}`}
        />
      )}

      {value.type === "open_sheet" && (
        <StudioSelect
          value={value.sheetId}
          options={SCREEN_META.filter((s) => s.category === "Sheets").map((s) => ({
            value: s.id,
            label: s.label,
            description: s.id,
          }))}
          onChange={(sheetId) => onChange({ ...value, sheetId })}
        />
      )}

      {value.type === "open_dialog" && (
        <StudioSelect
          value={value.dialogId}
          options={SCREEN_META.filter((s) => s.category === "Dialogs").map((s) => ({
            value: s.id,
            label: s.label,
            description: s.id,
          }))}
          onChange={(dialogId) => onChange({ ...value, dialogId })}
        />
      )}

      {value.type === "copy_text" && (
        <div className="grid grid-cols-2 gap-2">
          <input
            type="text"
            value={value.bindingKey}
            onChange={(e) => onChange({ ...value, bindingKey: e.target.value })}
            placeholder="bindingKey"
            className={`studio-mono ${inputCls}`}
          />
          <input
            type="text"
            value={value.toastMessage ?? "Copied"}
            onChange={(e) => onChange({ ...value, toastMessage: e.target.value })}
            placeholder="toastMessage"
            className={inputCls}
          />
        </div>
      )}

      {value.type === "open_system_settings" && (
        <StudioSelect
          value={value.target}
          options={[
            { value: "notification_listener", label: "Notification Access" },
            { value: "battery", label: "Battery Optimization" },
            { value: "app_details", label: "App Details" },
          ]}
          onChange={(target) => onChange({ ...value, target })}
        />
      )}

      {value.type === "toggle_pref" && (
        <input
          type="text"
          value={value.prefKey}
          onChange={(e) => onChange({ ...value, prefKey: e.target.value })}
          placeholder="prefKey (e.g. soundboxEnabled)"
          className={`studio-mono ${inputCls}`}
        />
      )}

      {value.type === "set_theme_mode" && (
        <StudioSelect
          value={value.mode}
          options={[
            { value: "SYSTEM", label: "SYSTEM" },
            { value: "LIGHT", label: "LIGHT" },
            { value: "DARK", label: "DARK" },
          ]}
          onChange={(mode) => onChange({ ...value, mode })}
        />
      )}

      {value.type === "open_url" && (
        <input
          type="url"
          value={value.url}
          onChange={(e) => onChange({ ...value, url: e.target.value })}
          placeholder="https://..."
          className={`studio-mono ${inputCls}`}
        />
      )}

      {value.type === "show_toast" && (
        <input
          type="text"
          value={value.message}
          onChange={(e) => onChange({ ...value, message: e.target.value })}
          placeholder="Toast text"
          className={inputCls}
        />
      )}

      {value.type === "export_transactions" && (
        <StudioSelect
          value={value.format ?? "prompt"}
          options={[
            { value: "prompt", label: "Open Export Modal" },
            { value: "csv", label: "CSV" },
            { value: "json", label: "JSON" },
          ]}
          onChange={(format) => onChange({ ...value, format })}
        />
      )}

      {value.type === "submit_form" && (
        <input
          type="text"
          value={value.formId}
          onChange={(e) => onChange({ ...value, formId: e.target.value })}
          placeholder="formId"
          className={`studio-mono ${inputCls}`}
        />
      )}

      {value.type === "custom" && (
        <input
          type="text"
          value={value.key}
          onChange={(e) => onChange({ ...value, key: e.target.value })}
          placeholder="custom action key"
          className={`studio-mono ${inputCls}`}
        />
      )}
    </div>
  );
}

export function ConditionEditor({
  label,
  value,
  onChange,
}: {
  label: string;
  value: SduiCondition | null | undefined;
  onChange: (next: SduiCondition | null) => void;
}) {
  if (!value) {
    return (
      <div className="flex items-center justify-between rounded-lg border border-white/[0.07] bg-[#16161a] px-2.5 py-1.5 text-xs">
        <span className="text-[11px] text-zinc-400">{label}: Always</span>
        <button
          type="button"
          onClick={() => onChange({ type: "eq", key: "capabilities.canListen", value: "true" })}
          className="rounded-md border border-emerald-500/30 bg-emerald-500/10 px-2 py-0.5 text-[10.5px] font-medium text-emerald-300 hover:bg-emerald-500/20"
        >
          + Add Rule
        </button>
      </div>
    );
  }

  return (
    <div className="space-y-2 rounded-xl border border-white/[0.08] bg-[#16161a] p-2.5 text-xs">
      <div className="flex items-center justify-between gap-2">
        <span className="text-[11px] font-semibold text-zinc-200">{label}</span>
        <button
          type="button"
          onClick={() => onChange(null)}
          className="text-[10.5px] text-zinc-400 hover:text-red-300"
        >
          Reset
        </button>
      </div>

      <StudioSelect<SduiCondition["type"]>
        value={value.type}
        options={[
          { value: "always", label: "always" },
          { value: "eq", label: "eq (equals)" },
          { value: "neq", label: "neq (not equals)" },
          { value: "in", label: "in (list match)" },
          { value: "gt", label: "gt (> threshold)" },
          { value: "lt", label: "lt (< threshold)" },
          { value: "is_blank", label: "is_blank" },
          { value: "is_not_blank", label: "is_not_blank" },
          { value: "and", label: "and (all true)" },
          { value: "or", label: "or (any true)" },
          { value: "not", label: "not (negate)" },
        ]}
        onChange={(t) => {
          switch (t) {
            case "always":
              onChange({ type: "always" });
              break;
            case "eq":
              onChange({ type: "eq", key: "home.showSetupBanner", value: "true" });
              break;
            case "neq":
              onChange({ type: "neq", key: "home.showSetupBanner", value: "true" });
              break;
            case "in":
              onChange({ type: "in", key: "settings.themeMode", values: ["DARK", "SYSTEM"] });
              break;
            case "gt":
              onChange({ type: "gt", key: "update.progress", threshold: 0 });
              break;
            case "lt":
              onChange({ type: "lt", key: "update.progress", threshold: 1 });
              break;
            case "is_blank":
              onChange({ type: "is_blank", key: "tx.utrRaw" });
              break;
            case "is_not_blank":
              onChange({ type: "is_not_blank", key: "tx.utrRaw" });
              break;
            case "and":
              onChange({ type: "and", conditions: [{ type: "eq", key: "capabilities.canListen", value: "true" }] });
              break;
            case "or":
              onChange({ type: "or", conditions: [{ type: "eq", key: "capabilities.canListen", value: "true" }] });
              break;
            case "not":
              onChange({ type: "not", condition: { type: "eq", key: "home.showSetupBanner", value: "true" } });
              break;
          }
        }}
      />

      {"key" in value && (
        <StudioSelect
          value={value.key}
          searchable
          options={BINDING_CATALOG.map((b) => ({
            value: b.key,
            label: b.key,
            description: b.description,
            badge: b.kind,
          }))}
          onChange={(key) => onChange({ ...value, key })}
        />
      )}

      {(value.type === "eq" || value.type === "neq") && (
        <input
          type="text"
          value={value.value}
          onChange={(e) => onChange({ ...value, value: e.target.value })}
          placeholder="expected value (e.g. true)"
          className={`studio-mono ${inputCls}`}
        />
      )}

      {value.type === "in" && (
        <input
          type="text"
          value={value.values.join(", ")}
          onChange={(e) =>
            onChange({
              ...value,
              values: e.target.value.split(",").map((s) => s.trim()).filter(Boolean),
            })
          }
          placeholder="comma-separated values"
          className={`studio-mono ${inputCls}`}
        />
      )}

      {(value.type === "gt" || value.type === "lt") && (
        <input
          type="number"
          step={0.1}
          value={value.threshold}
          onChange={(e) => onChange({ ...value, threshold: Number(e.target.value) || 0 })}
          className={`studio-mono ${inputCls}`}
        />
      )}

      {(value.type === "and" || value.type === "or") && (
        <div className="space-y-1.5 border-l border-white/[0.1] pl-2.5">
          {value.conditions.map((sub, idx) => (
            <ConditionEditor
              key={idx}
              label={`Rule #${idx + 1}`}
              value={sub}
              onChange={(nextSub) => {
                const nextList = [...value.conditions];
                if (!nextSub) nextList.splice(idx, 1);
                else nextList[idx] = nextSub;
                onChange({ ...value, conditions: nextList });
              }}
            />
          ))}
          <button
            type="button"
            onClick={() =>
              onChange({
                ...value,
                conditions: [...value.conditions, { type: "eq", key: "network.isOnline", value: "true" }],
              })
            }
            className="text-[11px] font-medium text-emerald-400 hover:text-emerald-300"
          >
            + Add Sub-Condition
          </button>
        </div>
      )}

      {value.type === "not" && (
        <div className="border-l border-white/[0.1] pl-2.5">
          <ConditionEditor
            label="Negated Rule"
            value={value.condition}
            onChange={(nextSub) => nextSub && onChange({ type: "not", condition: nextSub })}
          />
        </div>
      )}
    </div>
  );
}
