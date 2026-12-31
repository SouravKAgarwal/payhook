"use client";

import React, { useEffect, useRef, useState } from "react";
import { Wifi } from "lucide-react";
import { toCssColor } from "@/lib/sdui/colorUtils";
import { resolveColorRefHex, SduiIconPreview } from "@/components/common/VectorIconPreview";
import { isNodeVisible } from "@/lib/sdui/conditionEvaluator";
import type { SduiAction, SduiScreenId, TypographyTokenName } from "@/lib/sdui/schema";
import { resolveTemplate } from "@/lib/sdui/templateResolver";
import { useStudioStore } from "@/lib/state/useStudioStore";
import { CanvasBreadcrumbBar } from "./CanvasBreadcrumbBar";
import { CanvasFloatingDock } from "./CanvasFloatingDock";
import { SduiPreviewRenderer } from "./SduiPreviewRenderer";
import { StoryboardGridView } from "./StoryboardGridView";

export function PhonePreviewCanvas() {
  const bundle = useStudioStore((s) => s.bundle);
  const selectedScreenId = useStudioStore((s) => s.selectedScreenId);
  const selectedNodeId = useStudioStore((s) => s.selectedNodeId);
  const hoveredNodeId = useStudioStore((s) => s.hoveredNodeId);
  const previewThemeMode = useStudioStore((s) => s.previewThemeMode);
  const previewDevice = useStudioStore((s) => s.previewDevice);
  const canvasZoom = useStudioStore((s) => s.canvasZoom);
  const canvasInteractionMode = useStudioStore((s) => s.canvasInteractionMode);
  const canvasViewMode = useStudioStore((s) => s.canvasViewMode);
  const showLayoutBounds = useStudioStore((s) => s.showLayoutBounds);
  const simulator = useStudioStore((s) => s.simulator);

  const selectNode = useStudioStore((s) => s.selectNode);
  const setHoveredNode = useStudioStore((s) => s.setHoveredNode);
  const selectScreen = useStudioStore((s) => s.selectScreen);
  const setSidebarTab = useStudioStore((s) => s.setSidebarTab);
  const toggleSimulatorFlag = useStudioStore((s) => s.toggleSimulatorFlag);
  const setPreviewThemeMode = useStudioStore((s) => s.setPreviewThemeMode);
  const setSimulatorString = useStudioStore((s) => s.setSimulatorString);
  const pushToast = useStudioStore((s) => s.pushToast);

  const viewportRef = useRef<HTMLDivElement>(null);
  const [viewportSize, setViewportSize] = useState({ width: 800, height: 860 });

  useEffect(() => {
    const el = viewportRef.current;
    if (!el) return;
    const update = () => setViewportSize({ width: el.clientWidth, height: el.clientHeight });
    update();
    const ro = new ResizeObserver(update);
    ro.observe(el);
    return () => ro.disconnect();
  }, []);

  const screen = bundle.screens[selectedScreenId];
  const palette = previewThemeMode === "dark" ? bundle.theme.darkColors : bundle.theme.lightColors;
  const dims = bundle.theme.dimensions;
  const { topBar, bottomNav } = bundle.navigation;

  const isMainTab = selectedScreenId.startsWith("tab_");
  const isSheet = selectedScreenId.startsWith("sheet_");
  const isFullscreenDialog = selectedScreenId === "dialog_qr_preview_fullscreen";
  const isModalDialog = selectedScreenId.startsWith("dialog_") && !isFullscreenDialog;

  const visibleTabs = bottomNav.tabs.filter((tab) =>
    isNodeVisible(tab.roleVisibility, tab.visibleIf, simulator),
  );

  // Android baseline phone viewport (412x892 dp) so padding/type/rows render 1:1 without squishing
  const frameWidth = previewDevice === "tablet" ? 680 : 412;
  const frameHeight = 892;
  const autoScale = Math.min(
    1,
    Math.max(
      0.5,
      Math.min(
        (viewportSize.width - 48) / frameWidth,
        (viewportSize.height - 96) / frameHeight,
      ),
    ),
  );
  const activeScale = canvasZoom === "fit" ? autoScale : canvasZoom;
  const surfaceBg = resolveColorRefHex(screen?.backgroundColor, palette, previewThemeMode) ?? palette.surface;

  const topTitleSpec =
    bundle.theme.typography[(topBar.titleStyle as TypographyTokenName) || "headerBrand"] ??
    bundle.theme.typography.headerBrand;

  const handleSimulatedAction = (action: SduiAction) => {
    switch (action.type) {
      case "navigate_tab": {
        const targetTab = bottomNav.tabs.find((t) => t.id === action.tabId);
        if (targetTab && targetTab.screenId in bundle.screens) {
          selectScreen(targetTab.screenId as SduiScreenId);
          pushToast(`Switched tab -> ${resolveTemplate(targetTab.label, bundle.strings, simulator)}`, "info");
        }
        break;
      }
      case "open_sheet":
        if (action.sheetId in bundle.screens) {
          selectScreen(action.sheetId as SduiScreenId);
          pushToast(`Previewing sheet: ${action.sheetId}`, "info");
        }
        break;
      case "open_dialog":
        if (action.dialogId in bundle.screens) {
          selectScreen(action.dialogId as SduiScreenId);
          pushToast(`Previewing dialog: ${action.dialogId}`, "info");
        }
        break;
      case "dismiss_overlay":
        selectScreen("tab_home");
        pushToast("Returned to Home tab", "info");
        break;
      case "toggle_pref":
        toggleSimulatorFlag(action.prefKey.startsWith("settings.") ? action.prefKey : `settings.${action.prefKey}`);
        pushToast(`Toggled ${action.prefKey}`, "info");
        break;
      case "copy_text":
        if (simulator.strings[action.bindingKey]) pushToast(action.toastMessage ?? "Copied", "info");
        break;
      case "set_theme_mode":
        setSimulatorString("settings.themeMode", action.mode);
        if (action.mode === "LIGHT") setPreviewThemeMode("light");
        if (action.mode === "DARK") setPreviewThemeMode("dark");
        pushToast(`Theme mode -> ${action.mode}`, "info");
        break;
      case "show_toast":
        pushToast(action.message, "info");
        break;
      default:
        pushToast(`Simulated action: ${action.type}`, "info");
        break;
    }
  };

  return (
    <div className="relative flex h-full flex-col overflow-hidden bg-[#09090b]">
      <CanvasBreadcrumbBar />

      <div
        ref={viewportRef}
        onClick={() => selectNode(null)}
        className="studio-dot-grid relative flex-1 overflow-auto"
      >
        {canvasViewMode === "storyboard" ? (
          <StoryboardGridView />
        ) : (
          <div className="flex min-h-full p-6 pb-24">
            <div
              onClick={(e) => e.stopPropagation()}
              className="relative m-auto shrink-0 transition-all duration-150"
              style={{
                width: `${Math.round(frameWidth * activeScale)}px`,
                height: `${Math.round(frameHeight * activeScale)}px`,
              }}
            >
              <div
                className="flex origin-top-left flex-col overflow-hidden rounded-[40px] border border-white/[0.16] shadow-[0_32px_96px_rgba(0,0,0,0.85)] ring-[6px] ring-[#151519]"
                style={{
                  width: `${frameWidth}px`,
                  height: `${frameHeight}px`,
                  transform: `scale(${activeScale})`,
                  backgroundColor: surfaceBg,
                  color: palette.onSurface,
                }}
              >
                {/* Android Status Bar */}
                <div
                  className="flex shrink-0 items-center justify-between px-6 py-2.5 text-[11px] font-semibold"
                  style={{
                    backgroundColor: isFullscreenDialog ? palette.qrDialogBackground : surfaceBg,
                    color: isFullscreenDialog ? palette.qrDialogText : palette.onSurface,
                  }}
                >
                  <span>18:42</span>
                  <div className="h-3.5 w-20 rounded-full bg-black/85" />
                  <div className="flex items-center gap-1.5">
                    <Wifi className="h-3 w-3" />
                    <span>94%</span>
                  </div>
                </div>

                {/* SDUI TopBar (only for main tabs, matching SduiTopHeader) */}
                {isMainTab && topBar.visible !== false && (!topBar.homeOnly || selectedScreenId === "tab_home") && (
                  <div
                    className={`shrink-0 ${canvasInteractionMode === "select" ? "cursor-pointer" : ""}`}
                    onClick={() => {
                      if (canvasInteractionMode === "select") {
                        setSidebarTab("navigation");
                      }
                    }}
                    title={canvasInteractionMode === "select" ? "Click to customize Top Bar in Nav panel" : undefined}
                    style={{
                      backgroundColor:
                        resolveColorRefHex(topBar.backgroundColor, palette, previewThemeMode) ?? palette.surface,
                    }}
                  >
                    <div
                      className="flex items-center justify-between py-2.5"
                      style={{
                        paddingLeft: `${dims.headerHorizontalPaddingDp}px`,
                        paddingRight: `${dims.headerHorizontalPaddingDp}px`,
                      }}
                    >
                      <div className="flex items-center gap-2.5">
                        {topBar.showLogo !== false && (
                          <SduiIconPreview
                            iconRef={topBar.logoIcon}
                            iconsMap={bundle.icons}
                            palette={palette}
                            mode={previewThemeMode}
                          />
                        )}
                        <span
                          style={{
                            fontFamily: topTitleSpec.fontFamily.includes("mono") ? "var(--font-mono)" : "var(--font-sans)",
                            fontSize: `${topTitleSpec.fontSizeSp}px`,
                            fontWeight: topTitleSpec.fontWeight,
                            lineHeight: `${topTitleSpec.lineHeightSp}px`,
                            letterSpacing: `${topTitleSpec.letterSpacingEm}em`,
                            color: palette.onSurface,
                          }}
                        >
                          {resolveTemplate(topBar.title ?? "PayHook", bundle.strings, simulator)}
                        </span>
                      </div>
                      {topBar.showQrShortcut !== false && (
                        <button
                          type="button"
                          onClick={(e) => {
                            e.stopPropagation();
                            selectScreen("dialog_qr_preview_fullscreen");
                          }}
                          className="flex h-10 w-10 items-center justify-center rounded-full transition hover:opacity-85"
                          title="Open Fullscreen QR Dialog"
                        >
                          <SduiIconPreview
                            iconRef={topBar.qrShortcutIcon}
                            iconsMap={bundle.icons}
                            palette={palette}
                            mode={previewThemeMode}
                            fallbackTintHex={palette.onSurface}
                          />
                        </button>
                      )}
                    </div>
                    {topBar.showDivider !== false && (
                      <div
                        className="h-px w-full"
                        style={{
                          backgroundColor:
                            resolveColorRefHex(topBar.dividerColor, palette, previewThemeMode) ?? palette.outlineVariant,
                        }}
                      />
                    )}
                  </div>
                )}

                {/* Screen Content — zero outer padding so root/composites match Android SduiScreenView 1:1 */}
                <div
                  className={`relative flex-1 overflow-y-auto ${
                    isSheet
                      ? "flex flex-col justify-end bg-black/45"
                      : isModalDialog
                        ? "flex items-center justify-center bg-black/45 p-5"
                        : isFullscreenDialog
                          ? "flex flex-col"
                          : ""
                  }`}
                >
                  {screen ? (
                    isSheet ? (
                      <div
                        className="max-h-[86%] w-full overflow-y-auto pt-3 shadow-2xl"
                        style={{
                          backgroundColor: palette.surfaceContainerLowest,
                          borderTopLeftRadius: `${dims.sheetTopCornerRadiusDp}px`,
                          borderTopRightRadius: `${dims.sheetTopCornerRadiusDp}px`,
                        }}
                      >
                        <div className="mx-auto mb-2 h-1 w-10 rounded-full" style={{ backgroundColor: palette.outlineVariant }} />
                        <SduiPreviewRenderer
                          node={screen.root}
                          bundle={bundle}
                          mode={previewThemeMode}
                          simulator={simulator}
                          selectedNodeId={selectedNodeId}
                          hoveredNodeId={hoveredNodeId}
                          showLayoutBounds={showLayoutBounds}
                          interactionMode={canvasInteractionMode}
                          onSelectNode={selectNode}
                          onHoverNode={setHoveredNode}
                          onSimulateAction={handleSimulatedAction}
                        />
                      </div>
                    ) : isModalDialog ? (
                      <div
                        className="w-full p-5 shadow-2xl"
                        style={{
                          backgroundColor: palette.surfaceContainerLowest,
                          borderRadius: `${dims.cardCornerRadiusDp + 4}px`,
                        }}
                      >
                        <SduiPreviewRenderer
                          node={screen.root}
                          bundle={bundle}
                          mode={previewThemeMode}
                          simulator={simulator}
                          selectedNodeId={selectedNodeId}
                          hoveredNodeId={hoveredNodeId}
                          showLayoutBounds={showLayoutBounds}
                          interactionMode={canvasInteractionMode}
                          onSelectNode={selectNode}
                          onHoverNode={setHoveredNode}
                          onSimulateAction={handleSimulatedAction}
                        />
                      </div>
                    ) : isFullscreenDialog ? (
                      <div
                        className="flex flex-1 flex-col items-center justify-center p-6"
                        style={{ backgroundColor: palette.qrDialogBackground, color: palette.qrDialogText }}
                      >
                        <SduiPreviewRenderer
                          node={screen.root}
                          bundle={bundle}
                          mode={previewThemeMode}
                          simulator={simulator}
                          selectedNodeId={selectedNodeId}
                          hoveredNodeId={hoveredNodeId}
                          showLayoutBounds={showLayoutBounds}
                          interactionMode={canvasInteractionMode}
                          onSelectNode={selectNode}
                          onHoverNode={setHoveredNode}
                          onSimulateAction={handleSimulatedAction}
                        />
                      </div>
                    ) : (
                      <div
                        className="mx-auto flex min-h-full w-full flex-col"
                        style={{
                          maxWidth: previewDevice === "tablet" ? `${dims.contentMaxWidthDp}px` : "100%",
                        }}
                      >
                        <SduiPreviewRenderer
                          node={screen.root}
                          bundle={bundle}
                          mode={previewThemeMode}
                          simulator={simulator}
                          selectedNodeId={selectedNodeId}
                          hoveredNodeId={hoveredNodeId}
                          showLayoutBounds={showLayoutBounds}
                          interactionMode={canvasInteractionMode}
                          onSelectNode={selectNode}
                          onHoverNode={setHoveredNode}
                          onSimulateAction={handleSimulatedAction}
                        />
                      </div>
                    )
                  ) : (
                    <div className="p-8 text-center text-xs text-zinc-400">Screen schema missing.</div>
                  )}
                </div>

                {/* SDUI BottomNav matching Material 3 NavigationBar */}
                {isMainTab && bottomNav.visible !== false && (
                  <nav
                    className="shrink-0"
                    style={{
                      backgroundColor:
                        resolveColorRefHex(bottomNav.backgroundColor, palette, previewThemeMode) ??
                        palette.surfaceContainerLowest,
                    }}
                  >
                    {bottomNav.showDivider !== false && (
                      <div className="h-px w-full" style={{ backgroundColor: palette.outlineVariant }} />
                    )}
                    <div className="mx-auto flex min-h-[64px] items-center justify-around px-1.5 py-1.5" style={{ maxWidth: `${dims.contentMaxWidthDp}px` }}>
                      {visibleTabs.map((tab) => {
                        const isActive = tab.screenId === selectedScreenId;
                        const activeCol = resolveColorRefHex(bottomNav.activeColor, palette, previewThemeMode) ?? palette.primary;
                        const inactiveCol = resolveColorRefHex(bottomNav.inactiveColor, palette, previewThemeMode) ?? palette.onSurfaceVariant;
                        const indCol = toCssColor(resolveColorRefHex(bottomNav.indicatorColor, palette, previewThemeMode) ?? palette.primaryContainer, previewThemeMode === "dark" ? 0.55 : 0.72) ?? palette.primaryContainer;
                        const tint = isActive ? activeCol : inactiveCol;
                        const showLabel =
                          bottomNav.labelVisibility === "unlabeled"
                            ? false
                            : bottomNav.labelVisibility === "selected"
                              ? isActive
                              : true;

                        return (
                          <button
                            key={tab.id}
                            type="button"
                            onClick={() => {
                              if (tab.screenId in bundle.screens) {
                                selectScreen(tab.screenId as SduiScreenId);
                              }
                            }}
                            className="relative flex flex-1 flex-col items-center justify-center gap-0.5 py-1"
                          >
                            <div
                              className="flex h-[30px] items-center justify-center transition"
                              style={{
                                height: tab.raised ? 52 : 30,
                                marginTop: tab.raised ? -22 : 0,
                                boxShadow: tab.raised ? "0 5px 12px #002b3333" : undefined,
                                width: tab.raised ? 52 : isActive && bottomNav.indicatorStyle === "pill" ? "52px" : "36px",
                                borderRadius: tab.raised || bottomNav.indicatorStyle === "pill" ? "999px" : "0px",
                                backgroundColor: tab.raised ? palette.primary : isActive && bottomNav.indicatorStyle === "pill" ? indCol : "transparent",
                                borderBottom:
                                  isActive && bottomNav.indicatorStyle === "underline"
                                    ? `2px solid ${activeCol}`
                                    : undefined,
                              }}
                            >
                              <SduiIconPreview
                                iconRef={isActive ? tab.selectedIcon : tab.unselectedIcon}
                                iconsMap={bundle.icons}
                                palette={palette}
                                mode={previewThemeMode}
                                fallbackTintHex={tab.raised ? palette.onPrimary : tint}
                              />
                            </div>
                            {tab.showBadgeDot && (
                              <span
                                className="absolute right-6 top-1.5 h-2 w-2 rounded-full"
                                style={{ backgroundColor: palette.error }}
                              />
                            )}
                            {showLabel && (
                              <span
                                className="text-[11px] leading-none"
                                style={{ color: tint, fontWeight: isActive ? 700 : 500 }}
                              >
                                {resolveTemplate(tab.label, bundle.strings, simulator)}
                              </span>
                            )}
                          </button>
                        );
                      })}
                    </div>
                  </nav>
                )}
              </div>
            </div>
          </div>
        )}
      </div>

      <CanvasFloatingDock />
    </div>
  );
}
