"use client";

import React, { useState } from "react";
import { Copy, Layers, PackagePlus, Plus, Trash2, Ungroup } from "lucide-react";
import { ActionEditor, ConditionEditor, createDefaultAction } from "@/components/common/ActionConditionEditors";
import { BoxModelEditor } from "@/components/common/BoxModelEditor";
import { ColorRefPicker } from "@/components/common/ColorRefPicker";
import { GradientEditor } from "@/components/common/GradientEditor";
import { IconRefEditor } from "@/components/common/IconRefEditor";
import { StringValueField } from "@/components/common/StringValueControl";
import { StudioSection, StudioSegmented, StudioSelect, StudioSwitch } from "@/components/ui/StudioPrimitives";
import { isContainerNode, ROLES, TYPOGRAPHY_TOKENS, type SduiModifierStyle, type SduiNode } from "@/lib/sdui/schema";
import { findNodeById, useStudioStore } from "@/lib/state/useStudioStore";
import { editLayer, layerValue, type ComponentLayer } from "@/lib/sdui/componentLayers";
import type { NativeLayer, SduiAction, SduiIconRef } from "@/lib/sdui/schema";
import { findControl, nativeTree } from "@/lib/sdui/nativeTree";

export function PropertyInspector() {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const selectedNodeId = useStudioStore((s) => s.selectedNodeId);
  const selectedLayerPath = useStudioStore((s) => s.selectedLayerPath);
  const selectNode = useStudioStore((s) => s.selectNode);
  const previewThemeMode = useStudioStore((s) => s.previewThemeMode);
  const simulator = useStudioStore((s) => s.simulator);

  const updateNode = useStudioStore((s) => s.updateNode);
  const updateNativeLayer = useStudioStore((s) => s.updateNativeLayer);
  const wrapNode = useStudioStore((s) => s.wrapNode);
  const unwrapContainer = useStudioStore((s) => s.unwrapContainer);
  const duplicateNode = useStudioStore((s) => s.duplicateNode);
  const deleteNode = useStudioStore((s) => s.deleteNode);
  const renameNodeId = useStudioStore((s) => s.renameNodeId);
  const pushToast = useStudioStore((s) => s.pushToast);

  const [tab, setTab] = useState<"props" | "layout" | "rules">("props");
  const [editingId, setEditingId] = useState<string | null>(null);

  const screen = bundle.screens[selectedScreenId];
  const node = screen && selectedNodeId ? findNodeById(screen.root, selectedNodeId) : null;
  const palette = previewThemeMode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;

  if (!node) {
    return (
      <div className="flex h-full flex-col items-center justify-center bg-[#111114] p-6 text-center text-xs text-zinc-500">
        Select any component in the layer tree or preview canvas to edit properties, styling, and visibility rules.
      </div>
    );
  }

  const control = selectedLayerPath?.startsWith("native/") && findControl(
    nativeTree(node, node.id === screen.root.id ? selectedScreenId : undefined), selectedLayerPath.slice(7));
  if (control) {
    const spec = bundle.nativeLayers?.[control.key] ?? {};
    const style = spec.style ?? {};
    const patch = (change: NativeLayer) => updateNativeLayer(control.key, { ...spec, ...change });
    const layout = (change: SduiModifierStyle) => patch({ style: { ...style, ...change } });
    return <div key={control.key} className="h-full space-y-3 overflow-auto bg-[#111114] p-3 text-xs text-zinc-300">
      <button type="button" className="text-emerald-300" onClick={() => selectNode(node.id)}>← {node.id}</button>
      <h3 className="text-sm font-semibold text-white">{control.title}</h3>
      <p className="text-zinc-400">Android · {control.type} · Applies to every instance of this template</p>
      {control.type === "Text" && <>
        <label className="block">Text template
          <textarea value={spec.text ?? control.hint} placeholder="{value}"
            onChange={e => patch({ text: e.target.value })}
            className="mt-1 min-h-16 w-full rounded-lg border border-white/10 bg-zinc-950 p-2"/>
        </label>
        <p className="text-zinc-400">Use {"{value}"} for the original text or live value.</p>
        <div className="grid grid-cols-2 gap-2">
          <NumberField label="Size (sp)" min={8} max={96} value={spec.fontSizeSp} onChange={v => patch({ fontSizeSp: v ?? undefined })}/>
          <NumberField label="Weight" min={1} max={1000} step={100} value={spec.fontWeight} onChange={v => patch({ fontWeight: v ?? undefined })}/>
        </div>
        <ColorRefPicker label="Text color" value={style.contentColor} palette={palette} onChange={contentColor => layout({ contentColor })}/>
      </>}
      {control.type === "SduiIcon" && <IconRefEditor iconsMap={bundle.icons} label="Icon" palette={palette} mode={previewThemeMode}
        value={spec.icon} onChange={icon => patch({ icon: icon ?? undefined })}/>}
      <StudioSection title="Size and spacing" defaultOpen>
        <div className="grid grid-cols-2 gap-2">
          <NumberField label="Width (dp)" min={1} value={style.widthDp} onChange={widthDp => layout({ widthDp, widthMode: widthDp ? "fixed" : "wrap" })}/>
          <NumberField label="Height (dp)" min={1} value={style.heightDp} onChange={heightDp => layout({ heightDp, heightMode: heightDp ? "fixed" : "wrap" })}/>
        </div>
        <BoxModelEditor style={style} onPatch={layout}/>
      </StudioSection>
      <StudioSection title="Appearance" defaultOpen>
        <ColorRefPicker label="Background" palette={palette} value={style.backgroundColor} onChange={backgroundColor => layout({ backgroundColor })}/>
        <ColorRefPicker label="Border" palette={palette} value={style.borderColor} onChange={borderColor => layout({ borderColor })}/>
        <NumberField label="Border width (dp)" min={0} value={style.borderWidthDp} onChange={borderWidthDp => layout({ borderWidthDp })}/>
        <NumberField label="Radius (dp)" min={0} value={style.cornerRadiusDp} onChange={cornerRadiusDp => layout({ cornerRadiusDp })}/>
        <NumberField label="Opacity" min={0} max={1} step={0.05} value={style.alpha} onChange={v => layout({ alpha: v ?? 1 })}/>
      </StudioSection>
      <button type="button" onClick={() => updateNativeLayer(control.key, null)} className="rounded-lg bg-white/5 p-2 text-emerald-300">Reset to Android defaults</button>
    </div>;
  }

  const renderField = (layer: ComponentLayer): React.ReactNode => {
    if ("children" in layer) return <StudioSection key={layer.path} title={layer.label} defaultOpen>
      {layer.children.map(renderField)}
    </StudioSection>;
    const value = layerValue(node, layer.path);
    const onChange = (next: unknown) => updateNode(node.id, current => editLayer(current, layer, next));
    if (layer.type === "icon") return <IconRefEditor key={layer.path} label={layer.label}
      value={value as SduiIconRef} iconsMap={bundle.icons} palette={palette} mode={previewThemeMode}
      allowNull={false} onChange={onChange} />;
    if (layer.type === "action") return <ActionEditor key={layer.path} label={layer.label}
      value={value as SduiAction} onChange={next => next && onChange(next)} />;
    return <StringValueField key={layer.path} label={layer.label} value={String(value)} allowBindings onChange={onChange} />;
  };
  const findLayer = (layers: ComponentLayer[]): ComponentLayer | undefined => {
    for (const layer of layers) {
      if (layer.path === selectedLayerPath) return layer;
      if ("children" in layer) {
        const child = findLayer(layer.children);
        if (child) return child;
      }
    }
  };
  const selectedLayer = selectedLayerPath && findLayer(node.componentLayers ?? []);
  if (selectedLayer) return (
    <div className="h-full space-y-4 overflow-auto bg-[#111114] p-3 text-xs" key={node.id + selectedLayer.path}>
      <button type="button" className="text-emerald-300" onClick={() => selectNode(node.id)}>← {node.id}</button>
      <div className="font-semibold text-zinc-200">{selectedLayer.path}</div>
      {renderField(selectedLayer)}
    </div>
  );

  const isRoot = screen.root.id === node.id;
  const isContainer = isContainerNode(node);

  const patchNode = (patch: Partial<SduiNode>) => {
    updateNode(node.id, (cur) => ({ ...cur, ...patch } as SduiNode));
  };

  const patchStyle = (patch: Partial<SduiModifierStyle>) => {
    updateNode(node.id, (cur) => ({
      ...cur,
      style: { ...(cur.style ?? {}), ...patch },
    }));
  };

  const style: SduiModifierStyle = node.style ?? {};
  const hasStyleOverrides = Boolean(
    style.backgroundColor ||
      style.gradient ||
      style.borderColor ||
      style.cornerRadiusDp != null ||
      style.marginTopDp != null ||
      style.paddingTopDp != null,
  );

  return (
    <div className="flex h-full flex-col overflow-hidden bg-[#111114] text-xs">
      {/* Header */}
      <div className="space-y-2.5 border-b border-white/[0.07] p-3">
        <div className="flex items-start justify-between gap-2">
          <div className="min-w-0 flex-1">
            {editingId != null ? (
              <input
                type="text"
                autoFocus
                value={editingId}
                onChange={(e) => setEditingId(e.target.value)}
                onBlur={() => {
                  if (editingId.trim() && editingId !== node.id) {
                    const ok = renameNodeId(node.id, editingId);
                    if (!ok) pushToast("Duplicate or invalid node ID", "error");
                  }
                  setEditingId(null);
                }}
                onKeyDown={(e) => {
                  if (e.key === "Enter") (e.target as HTMLInputElement).blur();
                  if (e.key === "Escape") setEditingId(null);
                }}
                className="studio-mono w-full rounded border border-emerald-500/60 bg-[#09090b] px-1.5 py-0.5 text-xs font-bold text-zinc-100 outline-none"
              />
            ) : (
              <button
                type="button"
                onClick={() => !isRoot && setEditingId(node.id)}
                title={isRoot ? "Root node" : "Click to rename node ID"}
                className="block w-full truncate text-left font-bold text-zinc-100 hover:text-emerald-300"
              >
                {node.id}
              </button>
            )}
            <span className="studio-mono inline-block text-[10px] text-emerald-400">{node.type}</span>
          </div>

          {!isRoot && (
            <div className="flex shrink-0 items-center gap-0.5">
              <button
                type="button"
                onClick={() => wrapNode(node.id, "card")}
                title="Wrap inside Card"
                className="rounded-md border border-white/[0.07] bg-[#18181c] p-1 text-zinc-400 hover:border-white/[0.16] hover:text-emerald-300"
              >
                <PackagePlus className="h-3.5 w-3.5" />
              </button>
              {isContainer && (
                <button
                  type="button"
                  onClick={() => unwrapContainer(node.id)}
                  title="Unwrap container (promote children)"
                  className="rounded-md border border-white/[0.07] bg-[#18181c] p-1 text-zinc-400 hover:border-white/[0.16] hover:text-sky-300"
                >
                  <Ungroup className="h-3.5 w-3.5" />
                </button>
              )}
              <button
                type="button"
                onClick={() => duplicateNode(node.id)}
                title="Duplicate (⌘D)"
                className="rounded-md border border-white/[0.07] bg-[#18181c] p-1 text-zinc-400 hover:border-white/[0.16] hover:text-white"
              >
                <Copy className="h-3.5 w-3.5" />
              </button>
              <button
                type="button"
                onClick={() => deleteNode(node.id)}
                title="Delete (Del)"
                className="rounded-md border border-white/[0.07] bg-[#18181c] p-1 text-zinc-400 hover:border-red-500/40 hover:text-red-300"
              >
                <Trash2 className="h-3.5 w-3.5" />
              </button>
            </div>
          )}
        </div>

        <StudioSegmented<"props" | "layout" | "rules">
          value={tab}
          size="xs"
          className="w-full"
          options={[
            { value: "props", label: "Content" },
            {
              value: "layout",
              label: (
                <span className="flex items-center gap-1">
                  Layout
                  {hasStyleOverrides && <span className="h-1.5 w-1.5 rounded-full bg-emerald-400" />}
                </span>
              ),
            },
            {
              value: "rules",
              label: (
                <span className="flex items-center gap-1">
                  Rules
                  {(node.visibleIf || node.enabledIf || node.roleVisibility?.length) && (
                    <span className="h-1.5 w-1.5 rounded-full bg-amber-400" />
                  )}
                </span>
              ),
            },
          ]}
          onChange={setTab}
        />
      </div>

      {/* Inspector Scroll Body */}
      <div className="flex-1 space-y-3 overflow-y-auto p-3">
        {tab === "props" && (
          <NodeSpecificInspector
            node={node}
            patchNode={patchNode}
            iconsMap={bundle.icons}
            palette={palette}
            mode={previewThemeMode}
            bundleStrings={bundle.strings}
            simulator={simulator}
          />
        )}

        {tab === "layout" && (
          <div className="space-y-3">
            <StudioSection title="Sizing & Alignment" defaultOpen>
              <div className="space-y-1.5">
                <span className="text-[10px] text-zinc-400">Width Mode</span>
                <StudioSegmented
                  value={style.widthMode ?? "wrap"}
                  size="xs"
                  className="w-full"
                  options={[
                    { value: "wrap", label: "Wrap" },
                    { value: "fill", label: "Fill" },
                    { value: "fixed", label: "Fixed dp" },
                  ]}
                  onChange={(widthMode) => patchStyle({ widthMode })}
                />
              </div>

              <div className="space-y-1.5">
                <span className="text-[10px] text-zinc-400">Height Mode</span>
                <StudioSegmented
                  value={style.heightMode ?? "wrap"}
                  size="xs"
                  className="w-full"
                  options={[
                    { value: "wrap", label: "Wrap" },
                    { value: "fill", label: "Fill" },
                    { value: "fixed", label: "Fixed dp" },
                  ]}
                  onChange={(heightMode) => patchStyle({ heightMode })}
                />
              </div>

              <div className="grid grid-cols-3 gap-1.5">
                {style.widthMode === "fixed" && (
                  <NumberField label="Width dp" value={style.widthDp} onChange={(widthDp) => patchStyle({ widthDp })} />
                )}
                {style.heightMode === "fixed" && (
                  <NumberField label="Height dp" value={style.heightDp} onChange={(heightDp) => patchStyle({ heightDp })} />
                )}
                <NumberField label="Weight" step={0.1} value={style.weight} onChange={(weight) => patchStyle({ weight })} />
                <NumberField label="Min H dp" value={style.minHeightDp} onChange={(minHeightDp) => patchStyle({ minHeightDp })} />
                <NumberField label="Max W dp" value={style.maxWidthDp} onChange={(maxWidthDp) => patchStyle({ maxWidthDp })} />
              </div>

              <div className="grid grid-cols-2 gap-2 pt-1">
                <div className="space-y-1">
                  <span className="text-[10px] text-zinc-400">H-Align</span>
                  <StudioSegmented
                    value={style.horizontalAlignment ?? "auto"}
                    size="xs"
                    className="w-full"
                    options={[
                      { value: "auto", label: "—" },
                      { value: "start", label: "L" },
                      { value: "center", label: "C" },
                      { value: "end", label: "R" },
                    ]}
                    onChange={(v) => patchStyle({ horizontalAlignment: v === "auto" ? null : v })}
                  />
                </div>
                <div className="space-y-1">
                  <span className="text-[10px] text-zinc-400">V-Align</span>
                  <StudioSegmented
                    value={style.verticalAlignment ?? "auto"}
                    size="xs"
                    className="w-full"
                    options={[
                      { value: "auto", label: "—" },
                      { value: "top", label: "T" },
                      { value: "center", label: "M" },
                      { value: "bottom", label: "B" },
                      { value: "space_between", label: "Split" },
                    ]}
                    onChange={(v) => patchStyle({ verticalAlignment: v === "auto" ? null : v })}
                  />
                </div>
              </div>
            </StudioSection>

            <BoxModelEditor style={style} onPatch={patchStyle} />

            <StudioSection title="Surface, Border & Gradients" defaultOpen>
              <div className="grid grid-cols-3 gap-1.5">
                <NumberField label="Radius dp" value={style.cornerRadiusDp} onChange={(cornerRadiusDp) => patchStyle({ cornerRadiusDp })} />
                <NumberField label="Border dp" step={0.5} value={style.borderWidthDp} onChange={(borderWidthDp) => patchStyle({ borderWidthDp })} />
                <NumberField label="Alpha" step={0.1} min={0} max={1} value={style.alpha ?? 1} onChange={(a) => patchStyle({ alpha: a ?? 1 })} />
              </div>
              <ColorRefPicker label="Background Fill" value={style.backgroundColor} palette={palette} onChange={(backgroundColor) => patchStyle({ backgroundColor })} />
              <GradientEditor value={style.gradient} palette={palette} mode={previewThemeMode} onChange={(gradient) => patchStyle({ gradient })} />
              <ColorRefPicker label="Content Tint" value={style.contentColor} palette={palette} onChange={(contentColor) => patchStyle({ contentColor })} />
              <ColorRefPicker label="Border Stroke" value={style.borderColor} palette={palette} onChange={(borderColor) => patchStyle({ borderColor })} />
            </StudioSection>
          </div>
        )}

        {tab === "rules" && (
          <div className="space-y-3">
            <StudioSection title="Role Visibility" defaultOpen>
              <p className="text-[10.5px] text-zinc-400">
                Active when none are excluded. Toggle roles below to hide this element for specific store counters:
              </p>
              <div className="grid grid-cols-2 gap-1.5">
                {ROLES.map((role) => {
                  const checked = !node.roleVisibility?.length || node.roleVisibility.includes(role);
                  return (
                    <button
                      key={role}
                      type="button"
                      onClick={() => {
                        const base = node.roleVisibility?.length ? [...node.roleVisibility] : [...ROLES];
                        const next = !checked
                          ? Array.from(new Set([...base, role]))
                          : base.filter((r) => r !== role);
                        patchNode({ roleVisibility: next.length === ROLES.length ? null : next });
                      }}
                      className={`rounded-lg border px-2.5 py-1.5 text-[11px] font-medium transition ${
                        checked
                          ? "border-emerald-500/35 bg-emerald-500/15 text-emerald-300"
                          : "border-white/[0.06] bg-[#0b0b0e] text-zinc-500"
                      }`}
                    >
                      {role}
                    </button>
                  );
                })}
              </div>
            </StudioSection>

            <ConditionEditor label="Visible If Condition" value={node.visibleIf} onChange={(visibleIf) => patchNode({ visibleIf })} />
            <ConditionEditor label="Enabled If Condition" value={node.enabledIf} onChange={(enabledIf) => patchNode({ enabledIf })} />

            {!isRoot && (
              <StudioSection title="Hierarchy Actions" defaultOpen={false}>
                <div className="grid grid-cols-3 gap-1.5">
                  <button
                    type="button"
                    onClick={() => wrapNode(node.id, "column")}
                    className="flex items-center justify-center gap-1 rounded-lg border border-white/[0.08] bg-[#16161a] py-1.5 text-[11px] text-zinc-200 hover:border-white/[0.18]"
                  >
                    <Layers className="h-3 w-3 text-sky-400" /> Column
                  </button>
                  <button
                    type="button"
                    onClick={() => wrapNode(node.id, "row")}
                    className="flex items-center justify-center gap-1 rounded-lg border border-white/[0.08] bg-[#16161a] py-1.5 text-[11px] text-zinc-200 hover:border-white/[0.18]"
                  >
                    <Layers className="h-3 w-3 text-sky-400" /> Row
                  </button>
                  <button
                    type="button"
                    onClick={() => wrapNode(node.id, "card")}
                    className="flex items-center justify-center gap-1 rounded-lg border border-white/[0.08] bg-[#16161a] py-1.5 text-[11px] text-zinc-200 hover:border-white/[0.18]"
                  >
                    <PackagePlus className="h-3 w-3 text-emerald-400" /> Card
                  </button>
                </div>
              </StudioSection>
            )}
          </div>
        )}
      </div>
    </div>
  );
}

function NodeSpecificInspector({
  node,
  patchNode,
  iconsMap,
  palette,
  mode,
  bundleStrings,
  simulator,
}: {
  node: SduiNode;
  patchNode: (patch: Partial<SduiNode>) => void;
  iconsMap: ReturnType<typeof useStudioStore.getState>["bundle"]["icons"];
  palette: ReturnType<typeof useStudioStore.getState>["bundle"]["theme"]["lightColors"];
  mode: "light" | "dark";
  bundleStrings: Record<string, string>;
  simulator: ReturnType<typeof useStudioStore.getState>["simulator"];
}) {
  switch (node.type) {
    case "column":
    case "row":
      return (
        <StudioSection title="Stack Spacing" defaultOpen>
          <NumberField label="Item Spacing (dp)" value={node.spacingDp ?? 0} onChange={(v) => patchNode({ spacingDp: v ?? 0 })} />
        </StudioSection>
      );

    case "box":
      return (
        <div className="rounded-xl border border-white/[0.07] bg-[#16161a] p-3 text-[11px] text-zinc-400">
          Box stacks children directly. Customize padding, fill, gradient, and alignment under Layout.
        </div>
      );

    case "flow_row":
      return (
        <StudioSection title="Flow Wrapping Grid" defaultOpen>
          <div className="grid grid-cols-2 gap-2">
            <NumberField label="H Spacing dp" value={node.horizontalSpacingDp ?? 8} onChange={(v) => patchNode({ horizontalSpacingDp: v ?? 8 })} />
            <NumberField label="V Spacing dp" value={node.verticalSpacingDp ?? 8} onChange={(v) => patchNode({ verticalSpacingDp: v ?? 8 })} />
          </div>
        </StudioSection>
      );

    case "card":
      return (
        <div className="space-y-2.5">
          <StudioSection title="Card Surface" defaultOpen>
            <StudioSegmented
              value={node.variant ?? "outlined"}
              size="xs"
              className="w-full"
              options={[
                { value: "outlined", label: "Outlined" },
                { value: "filled", label: "Filled" },
                { value: "elevated", label: "Elevated" },
                { value: "hero", label: "Hero" },
              ]}
              onChange={(variant) => patchNode({ variant })}
            />
            <NumberField label="Child Spacing (dp)" value={node.spacingDp ?? 0} onChange={(v) => patchNode({ spacingDp: v ?? 0 })} />
          </StudioSection>
          <ActionEditor label="Card Click Action" value={node.onClick} allowNull onChange={(onClick) => patchNode({ onClick })} />
        </div>
      );

    case "collapsible_section":
      return (
        <div className="space-y-2.5">
          <TextField label="Section Title" value={node.title} onChange={(title) => patchNode({ title })} />
          <StudioSwitch label="Initially Expanded" checked={node.initiallyExpanded !== false} onChange={(initiallyExpanded) => patchNode({ initiallyExpanded })} />
          <IconRefEditor label="Expand Icon" value={node.expandIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(expandIcon) => patchNode({ expandIcon })} />
        </div>
      );

    case "spacer":
      return <NumberField label="Spacer Size (dp)" value={node.sizeDp ?? 12} onChange={(v) => patchNode({ sizeDp: v ?? 12 })} />;

    case "divider":
      return (
        <div className="space-y-2">
          <NumberField label="Thickness (dp)" step={0.5} value={node.thicknessDp ?? 1} onChange={(v) => patchNode({ thicknessDp: v ?? 1 })} />
          <ColorRefPicker label="Divider Color" value={node.color} palette={palette} onChange={(color) => patchNode({ color })} />
        </div>
      );

    case "text":
      return (
        <div className="space-y-2.5">
          <BindingTextArea label="Text / Template" value={node.text} bundleStrings={bundleStrings} simulator={simulator} onChange={(text) => patchNode({ text })} />
          <div className="space-y-1.5">
            <span className="text-[10px] text-zinc-400">Type Scale</span>
            <StudioSelect
              value={node.textToken ?? "bodyMd"}
              searchable
              options={TYPOGRAPHY_TOKENS.map((t) => ({ value: t, label: t }))}
              onChange={(textToken) => patchNode({ textToken })}
            />
          </div>
          <div className="space-y-1.5">
            <span className="text-[10px] text-zinc-400">Alignment</span>
            <StudioSegmented
              value={node.textAlign ?? "start"}
              size="xs"
              className="w-full"
              options={[
                { value: "start", label: "Start" },
                { value: "center", label: "Center" },
                { value: "end", label: "End" },
              ]}
              onChange={(textAlign) => patchNode({ textAlign })}
            />
          </div>
          <div className="grid grid-cols-3 gap-1.5">
            <NumberField label="Size sp" value={node.fontSizeOverrideSp} onChange={(fontSizeOverrideSp) => patchNode({ fontSizeOverrideSp })} />
            <NumberField label="Weight" step={100} min={100} max={900} value={node.fontWeightOverride} onChange={(fontWeightOverride) => patchNode({ fontWeightOverride })} />
            <NumberField label="Max Lines" value={node.maxLines} onChange={(maxLines) => patchNode({ maxLines })} />
          </div>
          <StudioSwitch label="Tabular Numerals (tnum)" checked={Boolean(node.tabularNums)} onChange={(tabularNums) => patchNode({ tabularNums })} />
          <ColorRefPicker label="Text Color" value={node.color} palette={palette} onChange={(color) => patchNode({ color })} />
        </div>
      );

    case "vector_icon":
      return (
        <div className="space-y-2.5">
          <IconRefEditor label="Vector Icon" value={node.icon} iconsMap={iconsMap} palette={palette} mode={mode} allowNull={false} onChange={(icon) => icon && patchNode({ icon })} />
          <TextField label="Accessibility Description" value={node.contentDescription ?? ""} onChange={(contentDescription) => patchNode({ contentDescription: contentDescription || null })} />
        </div>
      );

    case "badge":
      return (
        <div className="space-y-2.5">
          <TextField label="Badge Text" value={node.text} onChange={(text) => patchNode({ text })} />
          <StudioSwitch label="Show Status Dot" checked={Boolean(node.showDot)} onChange={(showDot) => patchNode({ showDot })} />
          <ColorRefPicker label="Background Fill" value={node.backgroundColor} palette={palette} onChange={(backgroundColor) => patchNode({ backgroundColor })} />
          <ColorRefPicker label="Label Color" value={node.textColor} palette={palette} onChange={(textColor) => patchNode({ textColor })} />
          {node.showDot && <ColorRefPicker label="Dot Color" value={node.dotColor} palette={palette} onChange={(dotColor) => patchNode({ dotColor })} />}
        </div>
      );

    case "metric_stat":
      return (
        <div className="space-y-2.5">
          <BindingTextArea label="Value Template" value={node.valueText} bundleStrings={bundleStrings} simulator={simulator} onChange={(valueText) => patchNode({ valueText })} />
          <BindingTextArea label="Label Template" value={node.labelText} bundleStrings={bundleStrings} simulator={simulator} onChange={(labelText) => patchNode({ labelText })} />
          <TextField label="Trailing Pill Badge" value={node.trailingBadgeText ?? ""} onChange={(v) => patchNode({ trailingBadgeText: v || null })} />
          <ColorRefPicker label="Value Color" value={node.valueColor} palette={palette} onChange={(valueColor) => patchNode({ valueColor })} />
          <ColorRefPicker label="Label Color" value={node.labelColor} palette={palette} onChange={(labelColor) => patchNode({ labelColor })} />
        </div>
      );

    case "key_value_row":
      return (
        <div className="space-y-2.5">
          <TextField label="Label" value={node.label} onChange={(label) => patchNode({ label })} />
          <BindingTextArea label="Value Template" value={node.value} bundleStrings={bundleStrings} simulator={simulator} onChange={(value) => patchNode({ value })} />
          <ColorRefPicker label="Value Color" value={node.valueColor} palette={palette} onChange={(valueColor) => patchNode({ valueColor })} />
          <IconRefEditor label="Leading Icon" value={node.leadingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(leadingIcon) => patchNode({ leadingIcon })} />
          <IconRefEditor label="Trailing Icon" value={node.trailingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(trailingIcon) => patchNode({ trailingIcon })} />
          <ActionEditor label={node.trailingIcon ? "Trailing Click Action" : "Value Tap Action"} value={node.onTrailingClick} allowNull onChange={(onTrailingClick) => patchNode({ onTrailingClick })} />
        </div>
      );

    case "banner":
      return (
        <div className="space-y-2.5">
          <StudioSegmented
            value={node.variant ?? "info"}
            size="xs"
            className="w-full"
            options={[
              { value: "info", label: "Info" },
              { value: "warning", label: "Warn" },
              { value: "error", label: "Error" },
              { value: "update", label: "Update" },
            ]}
            onChange={(variant) => patchNode({ variant })}
          />
          <BindingTextArea label="Title" value={node.title} bundleStrings={bundleStrings} simulator={simulator} onChange={(title) => patchNode({ title })} />
          <BindingTextArea label="Subtitle" value={node.subtitle ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(v) => patchNode({ subtitle: v || null })} />
          <TextField label="Action CTA Label" value={node.actionLabel ?? ""} onChange={(v) => patchNode({ actionLabel: v || null })} />
          <ActionEditor label="CTA Click Action" value={node.onAction} allowNull onChange={(onAction) => patchNode({ onAction })} />
          <IconRefEditor label="Banner Icon" value={node.icon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(icon) => patchNode({ icon })} />
        </div>
      );

    case "empty_state":
      return (
        <div className="space-y-2.5">
          <TextField label="Headline" value={node.title} onChange={(title) => patchNode({ title })} />
          <BindingTextArea label="Body Copy" value={node.body} bundleStrings={bundleStrings} simulator={simulator} onChange={(body) => patchNode({ body })} />
          <TextField label="Action Label" value={node.actionLabel ?? ""} onChange={(v) => patchNode({ actionLabel: v || null })} />
          <IconRefEditor label="Icon" value={node.icon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(icon) => patchNode({ icon })} />
          <ActionEditor label="CTA Action" value={node.onAction} allowNull onChange={(onAction) => patchNode({ onAction })} />
        </div>
      );

    case "progress_bar":
      return (
        <div className="space-y-2">
          <KeyField label="Progress Binding Key" value={node.progressBinding ?? ""} onChange={(v) => patchNode({ progressBinding: v || null })} />
          <StudioSwitch label="Indeterminate Spinner" checked={Boolean(node.indeterminate)} onChange={(indeterminate) => patchNode({ indeterminate })} />
          <ColorRefPicker label="Indicator Color" value={node.indicatorColor} palette={palette} onChange={(indicatorColor) => patchNode({ indicatorColor })} />
        </div>
      );

    case "qr_image":
      return (
        <div className="space-y-2.5">
          <NumberField label="QR Box Size (dp)" value={node.sizeDp ?? 240} onChange={(v) => patchNode({ sizeDp: v ?? 240 })} />
          <StudioSwitch label="Show UPI ID Below" checked={node.showUpiIdBelow !== false} onChange={(showUpiIdBelow) => patchNode({ showUpiIdBelow })} />
          <TextField label="Empty Hint" value={node.emptyHint ?? ""} onChange={(emptyHint) => patchNode({ emptyHint })} />
          <ActionEditor label="On QR Tap" value={node.onClick} allowNull onChange={(onClick) => patchNode({ onClick })} />
        </div>
      );

    case "skeleton_list":
      return <NumberField label="Placeholder Rows" min={1} max={15} value={node.count ?? 5} onChange={(v) => patchNode({ count: v ?? 5 })} />;

    case "button":
      return (
        <div className="space-y-2.5">
          <TextField label="Button Text" value={node.text} onChange={(text) => patchNode({ text })} />
          <div className="grid grid-cols-3 gap-2">
            <div className="col-span-2 space-y-0.5">
              <span className="text-[10px] text-zinc-400">Variant</span>
              <StudioSelect
                value={node.variant ?? "filled"}
                options={[
                  { value: "filled", label: "filled" },
                  { value: "tonal", label: "tonal" },
                  { value: "outlined", label: "outlined" },
                  { value: "text", label: "text" },
                  { value: "inverse", label: "inverse" },
                  { value: "destructive", label: "destructive" },
                  { value: "danger", label: "danger" },
                ]}
                onChange={(variant) => patchNode({ variant })}
              />
            </div>
            <NumberField label="Radius dp" value={node.cornerRadiusDp} onChange={(cornerRadiusDp) => patchNode({ cornerRadiusDp })} />
          </div>
          <StudioSwitch label="Full Width Button" checked={node.fullWidth !== false} onChange={(fullWidth) => patchNode({ fullWidth })} />
          <IconRefEditor label="Leading Icon" value={node.leadingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(leadingIcon) => patchNode({ leadingIcon })} />
          <IconRefEditor label="Trailing Icon" value={node.trailingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(trailingIcon) => patchNode({ trailingIcon })} />
          <ActionEditor label="Button Click" value={node.onClick} onChange={(onClick) => onClick && patchNode({ onClick })} />
        </div>
      );

    case "icon_button":
      return (
        <div className="space-y-2.5">
          <IconRefEditor label="Icon" value={node.icon} iconsMap={iconsMap} palette={palette} mode={mode} allowNull={false} onChange={(icon) => icon && patchNode({ icon })} />
          <TextField label="Content Description" value={node.contentDescription ?? ""} onChange={(contentDescription) => patchNode({ contentDescription })} />
          <ActionEditor label="On Click" value={node.onClick} onChange={(onClick) => onClick && patchNode({ onClick })} />
        </div>
      );

    case "quick_action_grid":
      return (
        <div className="space-y-2.5">
          <TextField label="Section Title" value={node.title ?? ""} onChange={(title) => patchNode({ title })} />
          <NumberField label="Columns" min={1} max={5} value={node.columns ?? 4} onChange={(v) => patchNode({ columns: v ?? 4 })} />
          <div className="space-y-2">
            <div className="flex items-center justify-between">
              <span className="text-[11px] font-semibold text-zinc-300">Action Tiles ({node.tiles.length})</span>
              <button
                type="button"
                onClick={() =>
                  patchNode({
                    tiles: [
                      ...node.tiles,
                      {
                        id: `tile_${Date.now().toString(36).slice(-4)}`,
                        label: "Action",
                        icon: { iconId: "ic_qr_code", sizeDp: 22, tint: { token: "qaTileIcon" } },
                        onClick: createDefaultAction("show_toast"),
                      },
                    ],
                  })
                }
                className="flex items-center gap-1 rounded-md bg-emerald-600 px-2 py-0.5 text-[10px] font-semibold text-white hover:bg-emerald-500"
              >
                <Plus className="h-3 w-3" /> Add Tile
              </button>
            </div>
            {node.tiles.map((tile, idx) => (
              <StudioSection key={tile.id} title={tile.label || tile.id} defaultOpen={idx === 0}>
                <div className="flex items-center gap-2">
                  <input
                    type="text"
                    value={tile.label}
                    onChange={(e) => {
                      const next = [...node.tiles];
                      next[idx] = { ...tile, label: e.target.value };
                      patchNode({ tiles: next });
                    }}
                    className="w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-xs text-zinc-100"
                  />
                  <button
                    type="button"
                    onClick={() => patchNode({ tiles: node.tiles.filter((_, i) => i !== idx) })}
                    className="rounded p-1 text-red-400 hover:bg-red-500/15"
                  >
                    <Trash2 className="h-3 w-3" />
                  </button>
                </div>
                <IconRefEditor
                  label="Tile Icon"
                  value={tile.icon}
                  iconsMap={iconsMap}
                  palette={palette}
                  mode={mode}
                  allowNull={false}
                  onChange={(icon) => {
                    if (!icon) return;
                    const next = [...node.tiles];
                    next[idx] = { ...tile, icon };
                    patchNode({ tiles: next });
                  }}
                />
                <ActionEditor
                  label="Tile Click"
                  value={tile.onClick}
                  onChange={(onClick) => {
                    if (!onClick) return;
                    const next = [...node.tiles];
                    next[idx] = { ...tile, onClick };
                    patchNode({ tiles: next });
                  }}
                />
              </StudioSection>
            ))}
          </div>
        </div>
      );

    case "action_tile":
      return (
        <div className="space-y-2.5">
          <TextField label="Label" value={node.label} onChange={(label) => patchNode({ label })} />
          <IconRefEditor label="Tile Icon" value={node.icon} iconsMap={iconsMap} palette={palette} mode={mode} allowNull={false} onChange={(icon) => icon && patchNode({ icon })} />
          <ActionEditor label="On Click" value={node.onClick} onChange={(onClick) => onClick && patchNode({ onClick })} />
        </div>
      );

    case "clickable_row":
      return (
        <div className="space-y-2.5">
          <TextField label="Title" value={node.title} onChange={(title) => patchNode({ title })} />
          <BindingTextArea label="Subtitle" value={node.subtitle ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(v) => patchNode({ subtitle: v || null })} />
          <TextField label="Trailing Text" value={node.trailingText ?? ""} onChange={(v) => patchNode({ trailingText: v || null })} />
          <StudioSwitch label="Destructive Style" checked={Boolean(node.destructive)} onChange={(destructive) => patchNode({ destructive })} />
          <IconRefEditor label="Leading Icon" value={node.leadingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(leadingIcon) => patchNode({ leadingIcon })} />
          <IconRefEditor label="Trailing Icon" value={node.trailingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(trailingIcon) => patchNode({ trailingIcon })} />
          <ActionEditor label="Row Click" value={node.onClick} onChange={(onClick) => onClick && patchNode({ onClick })} />
        </div>
      );

    case "text_field":
      return (
        <div className="space-y-2">
          <KeyField label="Field Key" value={node.fieldKey} onChange={(fieldKey) => patchNode({ fieldKey })} />
          <TextField label="Label" value={node.label} onChange={(label) => patchNode({ label })} />
          <TextField label="Placeholder" value={node.placeholder ?? ""} onChange={(placeholder) => patchNode({ placeholder })} />
          <TextField label="Prefix Text" value={node.prefixText ?? ""} onChange={(v) => patchNode({ prefixText: v || null })} />
          <TextField label="Helper Text" value={node.helperText ?? ""} onChange={(v) => patchNode({ helperText: v || null })} />
          <IconRefEditor label="Leading Icon" value={node.leadingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(leadingIcon) => patchNode({ leadingIcon })} />
        </div>
      );

    case "switch_row":
      return (
        <div className="space-y-2.5">
          <TextField label="Title" value={node.title} onChange={(title) => patchNode({ title })} />
          <BindingTextArea label="Subtitle" value={node.subtitle ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(v) => patchNode({ subtitle: v || null })} />
          <KeyField label="Pref Key" value={node.prefKey} onChange={(prefKey) => patchNode({ prefKey })} />
          <KeyField label="Checked Binding" value={node.checkedBinding} onChange={(checkedBinding) => patchNode({ checkedBinding })} />
          <IconRefEditor label="Leading Icon" value={node.leadingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(leadingIcon) => patchNode({ leadingIcon })} />
        </div>
      );

    case "segmented_control":
      return (
        <div className="space-y-2">
          <KeyField label="Selected Binding" value={node.selectedBinding} onChange={(selectedBinding) => patchNode({ selectedBinding })} />
          <StudioSection title="Options" badge={node.options.length}>
            {node.options.map((opt, idx) => (
              <div key={idx} className="grid grid-cols-2 gap-1.5">
                <input
                  type="text"
                  value={opt.value}
                  onChange={(e) => {
                    const next = [...node.options];
                    next[idx] = { ...opt, value: e.target.value };
                    patchNode({ options: next });
                  }}
                  className="studio-mono rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px]"
                />
                <input
                  type="text"
                  value={opt.label}
                  onChange={(e) => {
                    const next = [...node.options];
                    next[idx] = { ...opt, label: e.target.value };
                    patchNode({ options: next });
                  }}
                  className="rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px]"
                />
              </div>
            ))}
          </StudioSection>
        </div>
      );

    case "chip_group":
    case "preset_chips": {
      const list = node.type === "preset_chips" ? node.presets : (node.staticOptions ?? []);
      return (
        <StudioSection title="Chips" badge={list.length}>
          {list.map((opt, idx) => (
            <div key={idx} className="grid grid-cols-2 gap-1.5">
              <input
                type="text"
                value={opt.value}
                onChange={(e) => {
                  const next = [...list];
                  next[idx] = { ...opt, value: e.target.value };
                  if (node.type === "preset_chips") patchNode({ presets: next });
                  else patchNode({ staticOptions: next });
                }}
                className="studio-mono rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px]"
              />
              <input
                type="text"
                value={opt.label}
                onChange={(e) => {
                  const next = [...list];
                  next[idx] = { ...opt, label: e.target.value };
                  if (node.type === "preset_chips") patchNode({ presets: next });
                  else patchNode({ staticOptions: next });
                }}
                className="rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px]"
              />
            </div>
          ))}
        </StudioSection>
      );
    }

    case "recent_payments_composite":
      return (
        <div className="space-y-2.5">
          <StudioSection title="Copy & Display" defaultOpen>
            <TextField label="Title" value={node.title ?? ""} onChange={(title) => patchNode({ title })} />
            <TextField label="See All Label" value={node.seeAllText ?? ""} onChange={(seeAllText) => patchNode({ seeAllText })} />
            <TextField label="Empty Text" value={node.emptyText ?? ""} onChange={(emptyText) => patchNode({ emptyText })} />
            <div className="grid grid-cols-2 gap-2">
              <NumberField label="Max Items" min={1} max={25} value={node.maxItems ?? 5} onChange={(v) => patchNode({ maxItems: v ?? 5 })} />
              <NumberField label="Skeleton Rows" min={1} max={15} value={node.skeletonCount ?? 5} onChange={(v) => patchNode({ skeletonCount: v ?? 5 })} />
            </div>
            <StudioSwitch label="Show Device Badge" checked={Boolean(node.showDeviceBadge)} onChange={(showDeviceBadge) => patchNode({ showDeviceBadge })} />
            <StudioSwitch label="Show UTR Badge" checked={Boolean(node.showUtrBadge)} onChange={(showUtrBadge) => patchNode({ showUtrBadge })} />
          </StudioSection>
          <IconRefEditor label="Row Leading Icon" value={node.itemIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(itemIcon) => patchNode({ itemIcon })} />
          <IconRefEditor label="See All Chevron" value={node.seeAllIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(seeAllIcon) => patchNode({ seeAllIcon })} />
        </div>
      );

    case "transaction_feed_composite":
      return (
        <div className="space-y-2.5">
          <StudioSection title="Layer content" defaultOpen>
            <StudioSelect
              value={node.part ?? "all"}
              options={["all", "header", "list"].map((value) => ({ value, label: value.toUpperCase() }))}
              onChange={(part) => patchNode({ part: part as typeof node.part })}
            />
          </StudioSection>
          <StudioSection title="Feed Configuration" defaultOpen>
            <TextField label="Header Title" value={node.title ?? ""} onChange={(title) => patchNode({ title })} />
            <TextField label="Search Placeholder" value={node.searchPlaceholder ?? ""} onChange={(searchPlaceholder) => patchNode({ searchPlaceholder })} />
            <TextField label="Empty Title" value={node.emptyTitle ?? ""} onChange={(emptyTitle) => patchNode({ emptyTitle })} />
            <BindingTextArea label="Empty Body" value={node.emptyBody ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(emptyBody) => patchNode({ emptyBody })} />
            <StudioSwitch label="Search Toggle" checked={node.showSearchToggle !== false} onChange={(showSearchToggle) => patchNode({ showSearchToggle })} />
            <StudioSwitch label="Filter Button" checked={node.showFilterButton !== false} onChange={(showFilterButton) => patchNode({ showFilterButton })} />
            <StudioSwitch label="Show UTR in Rows" checked={node.showUtrInRow !== false} onChange={(showUtrInRow) => patchNode({ showUtrInRow })} />
            <StudioSwitch label="Show Device in Rows" checked={Boolean(node.showDeviceInRow)} onChange={(showDeviceInRow) => patchNode({ showDeviceInRow })} />
            <StudioSwitch label="Show Status Pill" checked={node.showStatusInRow !== false} onChange={(showStatusInRow) => patchNode({ showStatusInRow })} />
          </StudioSection>
          <IconRefEditor label="Row Payment Icon" value={node.rowIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(rowIcon) => patchNode({ rowIcon })} />
          <IconRefEditor label="Search Icon" value={node.searchIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(searchIcon) => patchNode({ searchIcon })} />
          <IconRefEditor label="Filter Icon" value={node.filterIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(filterIcon) => patchNode({ filterIcon })} />
        </div>
      );

    case "qr_collector_composite":
      return (
        <div className="space-y-2.5">
          <StudioSection title="Layer content" defaultOpen>
            <StudioSelect
              value={node.part ?? "all"}
              options={["all", "header", "qr", "actions"].map((value) => ({ value, label: value.toUpperCase() }))}
              onChange={(part) => patchNode({ part: part as typeof node.part })}
            />
          </StudioSection>
          <StudioSection title="QR Collector Labels" defaultOpen>
            <TextField label="Header Title" value={node.headerTitle ?? ""} onChange={(headerTitle) => patchNode({ headerTitle })} />
            <BindingTextArea label="Header Subtitle" value={node.headerSubtitle ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(headerSubtitle) => patchNode({ headerSubtitle })} />
            <NumberField label="QR Size (dp)" min={140} max={360} value={node.qrBoxSizeDp ?? 256} onChange={(v) => patchNode({ qrBoxSizeDp: v ?? 256 })} />
            <StudioSwitch label="Show UPI ID Below QR" checked={node.showUpiIdInsideBox !== false} onChange={(showUpiIdInsideBox) => patchNode({ showUpiIdInsideBox })} />
            <TextField label="Set Amount Button" value={node.setAmountLabel ?? ""} onChange={(setAmountLabel) => patchNode({ setAmountLabel })} />
            <TextField label="Share QR Button" value={node.shareQrLabel ?? ""} onChange={(shareQrLabel) => patchNode({ shareQrLabel })} />
            <BindingTextArea label="Disclaimer" value={node.disclaimerText ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(disclaimerText) => patchNode({ disclaimerText })} />
          </StudioSection>
          <IconRefEditor label="Share Icon" value={node.shareIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(shareIcon) => patchNode({ shareIcon })} />
          <IconRefEditor label="Set Amount Icon" value={node.amountIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(amountIcon) => patchNode({ amountIcon })} />
          <IconRefEditor label="Scan Icon" value={node.scanIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(scanIcon) => patchNode({ scanIcon })} />
          <IconRefEditor label="Empty QR Graphic" value={node.emptyQrIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(emptyQrIcon) => patchNode({ emptyQrIcon })} />
        </div>
      );

    case "devices_composite":
      return (
        <div className="space-y-2.5">
          <StudioSection title="Layer content" defaultOpen>
            <StudioSelect
              value={node.part ?? "all"}
              options={["all", "header", "current", "team", "store"].map((value) => ({ value, label: value.toUpperCase() }))}
              onChange={(part) => patchNode({ part: part as typeof node.part })}
            />
          </StudioSection>
          <StudioSection title="Devices & Store Labels" defaultOpen>
            <TextField label="Header Title" value={node.headerTitle ?? ""} onChange={(headerTitle) => patchNode({ headerTitle })} />
            <TextField label="Manage store" value={node.manageStoreLabel ?? ""} onChange={(manageStoreLabel) => patchNode({ manageStoreLabel })} />
            <TextField label="Manage connection" value={node.manageConnectionLabel ?? ""} onChange={(manageConnectionLabel) => patchNode({ manageConnectionLabel })} />
            <TextField label="Sharing title" value={node.autoPublishLabel ?? ""} onChange={(autoPublishLabel) => patchNode({ autoPublishLabel })} />
            <TextField label="Sharing description" value={node.autoPublishDesc ?? ""} onChange={(autoPublishDesc) => patchNode({ autoPublishDesc })} />
            <TextField label="Disconnect label" value={node.disconnectStoreLabel ?? ""} onChange={(disconnectStoreLabel) => patchNode({ disconnectStoreLabel })} />
            <TextField label="Pair Button" value={node.pairButtonLabel ?? ""} onChange={(pairButtonLabel) => patchNode({ pairButtonLabel })} />
            <TextField label="Authorized Devices Title" value={node.authorizedDevicesTitle ?? ""} onChange={(authorizedDevicesTitle) => patchNode({ authorizedDevicesTitle })} />
            <BindingTextArea label="Empty Devices Text" value={node.emptyDevicesText ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(emptyDevicesText) => patchNode({ emptyDevicesText })} />
            <StudioSwitch label="Show Model Code" checked={node.showModelCode !== false} onChange={(showModelCode) => patchNode({ showModelCode })} />
            <StudioSwitch label="Show Last Active" checked={node.showLastActive !== false} onChange={(showLastActive) => patchNode({ showLastActive })} />
          </StudioSection>
          <IconRefEditor label="Device Row Icon" value={node.deviceIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(deviceIcon) => patchNode({ deviceIcon })} />
          <IconRefEditor label="Cloud Icon" value={node.cloudIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(cloudIcon) => patchNode({ cloudIcon })} />
          <IconRefEditor label="Pair Button Icon" value={node.pairIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(pairIcon) => patchNode({ pairIcon })} />
        </div>
      );

    case "permissions_checklist_composite":
      return (
        <div className="space-y-2.5">
          <TextField label="Title" value={node.title ?? ""} onChange={(v) => patchNode({ title: v || null })} />
          <TextField label="Granted Badge" value={node.grantedBadgeText ?? "Allowed"} onChange={(grantedBadgeText) => patchNode({ grantedBadgeText })} />
          <IconRefEditor label="Granted Icon" value={node.grantedIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(grantedIcon) => patchNode({ grantedIcon })} />
          <IconRefEditor label="Missing Icon" value={node.missingIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(missingIcon) => patchNode({ missingIcon })} />
          {(node.items ?? []).map((item, idx) => (
            <StudioSection key={item.key} title={item.key} defaultOpen={false}>
              <TextField
                label="Title"
                value={item.title}
                onChange={(title) => {
                  const next = [...(node.items ?? [])];
                  next[idx] = { ...item, title };
                  patchNode({ items: next });
                }}
              />
              <TextField
                label="Action Label"
                value={item.actionLabel ?? "Allow"}
                onChange={(actionLabel) => {
                  const next = [...(node.items ?? [])];
                  next[idx] = { ...item, actionLabel };
                  patchNode({ items: next });
                }}
              />
            </StudioSection>
          ))}
        </div>
      );

    case "biometric_lock_composite":
      return (
        <div className="space-y-2.5">
          <StudioSection title="Biometric Lock UI" defaultOpen>
            <TextField label="Headline" value={node.title ?? ""} onChange={(title) => patchNode({ title })} />
            <BindingTextArea label="Subtitle" value={node.subtitle ?? ""} bundleStrings={bundleStrings} simulator={simulator} onChange={(subtitle) => patchNode({ subtitle })} />
            <NumberField label="Ring Size (dp)" min={96} max={200} value={node.ringSizeDp ?? 136} onChange={(v) => patchNode({ ringSizeDp: v ?? 136 })} />
            <TextField label="Biometric CTA" value={node.unlockBiometricButtonText ?? ""} onChange={(unlockBiometricButtonText) => patchNode({ unlockBiometricButtonText })} />
            <TextField label="PIN Fallback CTA" value={node.unlockPinButtonText ?? ""} onChange={(unlockPinButtonText) => patchNode({ unlockPinButtonText })} />
          </StudioSection>
          <IconRefEditor label="Fingerprint Icon" value={node.fingerprintIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(fingerprintIcon) => patchNode({ fingerprintIcon })} />
          <IconRefEditor label="Face Icon" value={node.faceIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(faceIcon) => patchNode({ faceIcon })} />
          <IconRefEditor label="PIN Icon" value={node.pinIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(pinIcon) => patchNode({ pinIcon })} />
        </div>
      );

    case "onboarding_step_composite":
      return (
        <div className="space-y-2.5">
          <StudioSection title="Onboarding Copy" defaultOpen>
            <TextField label="Title" value={node.title} onChange={(title) => patchNode({ title })} />
            <BindingTextArea label="Subtitle" value={node.subtitle} bundleStrings={bundleStrings} simulator={simulator} onChange={(subtitle) => patchNode({ subtitle })} />
            <TextField label="Primary Button" value={node.primaryButtonText ?? "Continue"} onChange={(primaryButtonText) => patchNode({ primaryButtonText })} />
            <TextField label="Footer Note" value={node.footerNote ?? ""} onChange={(v) => patchNode({ footerNote: v || null })} />
          </StudioSection>
          {node.stepType === "role" && (
            <>
              <StudioSelect
                value={node.choice ?? "both"}
                options={[{ value: "both", label: "Both roles" }, { value: "admin", label: "Admin only" }, { value: "team", label: "Team only" }]}
                onChange={(choice) => patchNode({ choice: choice === "both" ? undefined : choice as "admin" | "team" })}
              />
              <TextField label="Admin description" value={node.adminCardDesc ?? ""} onChange={(adminCardDesc) => patchNode({ adminCardDesc })} />
              <TextField label="Team description" value={node.teamCardDesc ?? ""} onChange={(teamCardDesc) => patchNode({ teamCardDesc })} />
              <TextField label="Admin Card Title" value={node.adminCardTitle ?? ""} onChange={(adminCardTitle) => patchNode({ adminCardTitle })} />
              <TextField label="Team Card Title" value={node.teamCardTitle ?? ""} onChange={(teamCardTitle) => patchNode({ teamCardTitle })} />
              <IconRefEditor label="Admin Card Icon" value={node.adminCardIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(adminCardIcon) => patchNode({ adminCardIcon })} />
              <IconRefEditor label="Team Card Icon" value={node.teamCardIcon} iconsMap={iconsMap} palette={palette} mode={mode} onChange={(teamCardIcon) => patchNode({ teamCardIcon })} />
            </>
          )}
        </div>
      );
  }
}

function KeyField({
  label,
  value,
  onChange,
}: {
  label: string;
  value: string;
  onChange: (next: string) => void;
}) {
  return (
    <label className="block space-y-0.5">
      <span className="text-[10px] text-zinc-400">{label}</span>
      <input
        type="text"
        value={value}
        onChange={(e) => onChange(e.target.value)}
        className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2.5 py-1.5 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
      />
    </label>
  );
}

function TextField({
  label,
  value,
  onChange,
}: {
  label: string;
  value: string;
  onChange: (next: string) => void;
}) {
  return <StringValueField label={label} value={value} onChange={onChange} />;
}

function BindingTextArea({
  label,
  value,
  onChange,
}: {
  label: string;
  value: string;
  bundleStrings?: Record<string, string>;
  simulator?: ReturnType<typeof useStudioStore.getState>["simulator"];
  onChange: (next: string) => void;
}) {
  return (
    <StringValueField
      label={label}
      value={value}
      multiline
      allowBindings
      onChange={onChange}
    />
  );
}

function NumberField({
  label,
  value,
  step = 1,
  min,
  max,
  onChange,
}: {
  label: string;
  value: number | null | undefined;
  step?: number;
  min?: number;
  max?: number;
  onChange: (next: number | null) => void;
}) {
  return (
    <label className="block space-y-0.5">
      <span className="text-[10px] text-zinc-400">{label}</span>
      <input
        type="number"
        step={step}
        min={min}
        max={max}
        value={value ?? ""}
        placeholder="auto"
        onChange={(e) => onChange(e.target.value === "" ? null : Number(e.target.value))}
        className="studio-mono w-full rounded-lg border border-white/[0.08] bg-[#0b0b0e] px-2 py-1 text-[11px] text-zinc-100 outline-none focus:border-emerald-500/60"
      />
    </label>
  );
}
