"use client";

import React from "react";
import { ArrowDown, ArrowUp, Plus, Trash2 } from "lucide-react";
import { ConditionEditor } from "@/components/common/ActionConditionEditors";
import { ColorRefPicker } from "@/components/common/ColorRefPicker";
import { IconRefEditor } from "@/components/common/IconRefEditor";
import { StringValueField } from "@/components/common/StringValueControl";
import { StudioSection, StudioSegmented, StudioSelect, StudioSwitch } from "@/components/ui/StudioPrimitives";
import { ROLES, SCREEN_META, TYPOGRAPHY_TOKENS, type SduiNavTabItem } from "@/lib/sdui/schema";
import { resolveTemplate } from "@/lib/sdui/templateResolver";
import { useStudioStore } from "@/lib/state/useStudioStore";

export function NavigationEditorPanel() {
  const bundle = useStudioStore((s) => s.bundle);
  const previewThemeMode = useStudioStore((s) => s.previewThemeMode);
  const simulator = useStudioStore((s) => s.simulator);
  const updateNavigation = useStudioStore((s) => s.updateNavigation);

  const palette = previewThemeMode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;
  const { topBar, bottomNav } = bundle.navigation;

  const updateTabAt = (idx: number, updater: (tab: SduiNavTabItem) => SduiNavTabItem) => {
    updateNavigation((nav) => {
      const nextTabs = [...nav.bottomNav.tabs];
      nextTabs[idx] = updater(nextTabs[idx]);
      return { ...nav, bottomNav: { ...nav.bottomNav, tabs: nextTabs } };
    });
  };

  const moveTab = (idx: number, dir: -1 | 1) => {
    const swap = idx + dir;
    if (swap < 0 || swap >= bottomNav.tabs.length) return;
    updateNavigation((nav) => {
      const nextTabs = [...nav.bottomNav.tabs];
      const [moved] = nextTabs.splice(idx, 1);
      nextTabs.splice(swap, 0, moved);
      return { ...nav, bottomNav: { ...nav.bottomNav, tabs: nextTabs } };
    });
  };

  return (
    <div className="h-full space-y-3 overflow-y-auto bg-[#111114] p-3 text-xs">
      <StudioSection title="App Top Bar" defaultOpen>
        <StudioSwitch
          label="Show Top Bar"
          checked={topBar.visible !== false}
          onChange={(visible) => updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, visible } }))}
        />

        <div className="space-y-2">
          <StringValueField
            label="Brand Title"
            value={topBar.title ?? "PayHook"}
            onChange={(title) =>
              updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, title } }))
            }
          />
          <div className="space-y-0.5">
            <span className="text-[10px] text-zinc-400">Title Scale</span>
            <StudioSelect
              value={topBar.titleStyle ?? "headerBrand"}
              triggerClassName="!bg-[#0b0b0e]"
              options={TYPOGRAPHY_TOKENS.map((t) => ({ value: t, label: t }))}
              onChange={(titleStyle) => updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, titleStyle } }))}
            />
          </div>
        </div>

        <StudioSwitch
          label="Show brand header on Home only"
          checked={topBar.homeOnly === true}
          onChange={(homeOnly) => updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, homeOnly } }))}
        />
        <div className="grid grid-cols-3 gap-1.5">
          <StudioSwitch
            label="Logo"
            checked={topBar.showLogo !== false}
            onChange={(showLogo) => updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, showLogo } }))}
          />
          <StudioSwitch
            label="QR Btn"
            checked={topBar.showQrShortcut !== false}
            onChange={(showQrShortcut) =>
              updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, showQrShortcut } }))
            }
          />
          <StudioSwitch
            label="Divider"
            checked={topBar.showDivider !== false}
            onChange={(showDivider) =>
              updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, showDivider } }))
            }
          />
        </div>

        <ColorRefPicker
          label="TopBar Fill"
          value={topBar.backgroundColor}
          palette={palette}
          onChange={(backgroundColor) =>
            updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, backgroundColor } }))
          }
        />

        <IconRefEditor
          label="TopBar Logo"
          value={topBar.logoIcon}
          iconsMap={bundle.icons}
          palette={palette}
          mode={previewThemeMode}
          allowNull={false}
          onChange={(logoIcon) =>
            logoIcon && updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, logoIcon } }))
          }
        />

        <IconRefEditor
          label="QR Shortcut Button"
          value={topBar.qrShortcutIcon}
          iconsMap={bundle.icons}
          palette={palette}
          mode={previewThemeMode}
          allowNull={false}
          onChange={(qrShortcutIcon) =>
            qrShortcutIcon && updateNavigation((nav) => ({ ...nav, topBar: { ...nav.topBar, qrShortcutIcon } }))
          }
        />
      </StudioSection>

      <StudioSection title="Bottom Navigation" defaultOpen>
        <StudioSwitch
          label="Show Bottom Navigation"
          checked={bottomNav.visible !== false}
          onChange={(visible) => updateNavigation((nav) => ({ ...nav, bottomNav: { ...nav.bottomNav, visible } }))}
        />

        <div className="space-y-1.5">
          <span className="text-[10px] text-zinc-400">Indicator Style</span>
          <StudioSegmented
            value={bottomNav.indicatorStyle ?? "none"}
            size="xs"
            className="w-full"
            options={[
              { value: "none", label: "None" },
              { value: "pill", label: "Pill" },
              { value: "underline", label: "Underline" },
            ]}
            onChange={(indicatorStyle) =>
              updateNavigation((nav) => ({ ...nav, bottomNav: { ...nav.bottomNav, indicatorStyle } }))
            }
          />
        </div>

        <div className="space-y-1.5">
          <span className="text-[10px] text-zinc-400">Label Visibility</span>
          <StudioSegmented
            value={bottomNav.labelVisibility ?? "labeled"}
            size="xs"
            className="w-full"
            options={[
              { value: "labeled", label: "All" },
              { value: "selected", label: "Selected" },
              { value: "unlabeled", label: "Icons Only" },
            ]}
            onChange={(labelVisibility) =>
              updateNavigation((nav) => ({ ...nav, bottomNav: { ...nav.bottomNav, labelVisibility } }))
            }
          />
        </div>

        <ColorRefPicker
          label="Active Color"
          value={bottomNav.activeColor}
          palette={palette}
          onChange={(activeColor) =>
            updateNavigation((nav) => ({ ...nav, bottomNav: { ...nav.bottomNav, activeColor } }))
          }
        />
        <ColorRefPicker
          label="Inactive Color"
          value={bottomNav.inactiveColor}
          palette={palette}
          onChange={(inactiveColor) =>
            updateNavigation((nav) => ({ ...nav, bottomNav: { ...nav.bottomNav, inactiveColor } }))
          }
        />
        <ColorRefPicker
          label="Bar Background"
          value={bottomNav.backgroundColor}
          palette={palette}
          onChange={(backgroundColor) =>
            updateNavigation((nav) => ({ ...nav, bottomNav: { ...nav.bottomNav, backgroundColor } }))
          }
        />
      </StudioSection>

      {/* Tabs List */}
      <div className="space-y-2">
        <div className="flex items-center justify-between">
          <span className="text-[11px] font-semibold uppercase tracking-wider text-zinc-300">
            Tabs ({bottomNav.tabs.length})
          </span>
          <button
            type="button"
            onClick={() =>
              updateNavigation((nav) => ({
                ...nav,
                bottomNav: {
                  ...nav.bottomNav,
                  tabs: [
                    ...nav.bottomNav.tabs,
                    {
                      id: `nav_custom_${nav.bottomNav.tabs.length + 1}`,
                      screenId: "tab_home",
                      label: "Custom",
                      selectedIcon: { iconId: "ic_nav_home_filled", sizeDp: 22 },
                      unselectedIcon: { iconId: "ic_nav_home", sizeDp: 22 },
                      showBadgeDot: false,
                    },
                  ],
                },
              }))
            }
            className="flex items-center gap-1 rounded-lg bg-emerald-600 px-2.5 py-1 text-[11px] font-semibold text-white hover:bg-emerald-500"
          >
            <Plus className="h-3 w-3" /> Add Tab
          </button>
        </div>

        {bottomNav.tabs.map((tab, idx) => (
          <div key={tab.id} className="space-y-2.5 rounded-xl border border-white/[0.08] bg-[#141418] p-3">
            <div className="flex items-center justify-between">
              <span className="font-semibold text-emerald-400">
                #{idx + 1} {resolveTemplate(tab.label, bundle.strings, simulator)}{" "}
                <span className="studio-mono text-[10px] text-zinc-500">({tab.id})</span>
              </span>
              <div className="flex items-center gap-0.5">
                <button
                  type="button"
                  disabled={idx === 0}
                  onClick={() => moveTab(idx, -1)}
                  className="rounded p-1 text-zinc-400 hover:bg-white/[0.06] disabled:opacity-25"
                >
                  <ArrowUp className="h-3.5 w-3.5" />
                </button>
                <button
                  type="button"
                  disabled={idx === bottomNav.tabs.length - 1}
                  onClick={() => moveTab(idx, 1)}
                  className="rounded p-1 text-zinc-400 hover:bg-white/[0.06] disabled:opacity-25"
                >
                  <ArrowDown className="h-3.5 w-3.5" />
                </button>
                {bottomNav.tabs.length > 1 && (
                  <button
                    type="button"
                    onClick={() =>
                      updateNavigation((nav) => ({
                        ...nav,
                        bottomNav: { ...nav.bottomNav, tabs: nav.bottomNav.tabs.filter((_, i) => i !== idx) },
                      }))
                    }
                    className="rounded p-1 text-red-400 hover:bg-red-500/15"
                  >
                    <Trash2 className="h-3.5 w-3.5" />
                  </button>
                )}
              </div>
            </div>

            <div className="space-y-2">
              <StringValueField
                label="Label"
                value={tab.label}
                onChange={(label) => updateTabAt(idx, (t) => ({ ...t, label }))}
              />
              <div className="space-y-0.5">
                <span className="text-[10px] text-zinc-400">Target Screen</span>
                <StudioSelect
                  value={tab.screenId}
                  triggerClassName="!bg-[#0b0b0e]"
                  options={SCREEN_META.filter((s) => s.category === "Main Tabs").map((s) => ({
                    value: s.id,
                    label: s.label,
                    description: s.id,
                  }))}
                  onChange={(screenId) => updateTabAt(idx, (t) => ({ ...t, screenId }))}
                />
              </div>
            </div>

            <div className="flex flex-wrap items-center gap-1.5 text-[10px]">
              {ROLES.map((role) => {
                const checked = !tab.roleVisibility?.length || tab.roleVisibility.includes(role);
                return (
                  <button
                    key={role}
                    type="button"
                    onClick={() => {
                      const base = tab.roleVisibility?.length ? [...tab.roleVisibility] : [...ROLES];
                      const next = !checked
                        ? Array.from(new Set([...base, role]))
                        : base.filter((r) => r !== role);
                      updateTabAt(idx, (t) => ({
                        ...t,
                        roleVisibility: next.length === ROLES.length ? null : next,
                      }));
                    }}
                    className={`rounded-md border px-2 py-0.5 font-medium transition ${
                      checked
                        ? "border-emerald-500/35 bg-emerald-500/15 text-emerald-300"
                        : "border-white/[0.07] bg-[#0b0b0e] text-zinc-500"
                    }`}
                  >
                    {role}
                  </button>
                );
              })}
              <StudioSwitch
                label="Raised"
                checked={tab.raised === true}
                onChange={(raised) => updateTabAt(idx, (t) => ({ ...t, raised }))}
              />
              <button
                type="button"
                onClick={() => updateTabAt(idx, (t) => ({ ...t, showBadgeDot: !t.showBadgeDot }))}
                className={`ml-auto rounded-md border px-2 py-0.5 font-medium transition ${
                  tab.showBadgeDot
                    ? "border-amber-500/35 bg-amber-500/15 text-amber-300"
                    : "border-white/[0.07] bg-[#0b0b0e] text-zinc-500"
                }`}
              >
                Dot Badge
              </button>
            </div>

            <IconRefEditor
              label="Selected Icon"
              value={tab.selectedIcon}
              iconsMap={bundle.icons}
              palette={palette}
              mode={previewThemeMode}
              allowNull={false}
              onChange={(selectedIcon) => selectedIcon && updateTabAt(idx, (t) => ({ ...t, selectedIcon }))}
            />
            <IconRefEditor
              label="Unselected Icon"
              value={tab.unselectedIcon}
              iconsMap={bundle.icons}
              palette={palette}
              mode={previewThemeMode}
              allowNull={false}
              onChange={(unselectedIcon) => unselectedIcon && updateTabAt(idx, (t) => ({ ...t, unselectedIcon }))}
            />
            <ConditionEditor
              label="Tab Visibility Rule"
              value={tab.visibleIf}
              onChange={(visibleIf) => updateTabAt(idx, (t) => ({ ...t, visibleIf }))}
            />
          </div>
        ))}
      </div>
    </div>
  );
}
