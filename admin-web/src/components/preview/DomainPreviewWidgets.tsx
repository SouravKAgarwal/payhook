"use client";

import React from "react";
import { toCssColor } from "@/lib/sdui/colorUtils";
import { SduiIconPreview } from "@/components/common/VectorIconPreview";
import type { SimulatorState } from "@/lib/sdui/bindingsCatalog";
import type { SduiColorPalette, SduiNode, SduiVectorIcon } from "@/lib/sdui/schema";
import { resolveTemplate } from "@/lib/sdui/templateResolver";

interface PreviewPayment {
  id: string;
  sender: string;
  amount: string;
  time: string;
  utr: string;
  device: string;
}

const SAMPLE_PAYMENTS: PreviewPayment[] = [
  { id: "p1", sender: "Ananya Verma", amount: "+₹499.00", time: "Today · 6:42 PM", utr: "535719002418", device: "Main Counter" },
  { id: "p2", sender: "Rohan Mehta", amount: "+₹1,250.00", time: "Today · 6:15 PM", utr: "535718881102", device: "Billing Desk 2" },
  { id: "p3", sender: "Priya Nair", amount: "+₹240.00", time: "Today · 5:48 PM", utr: "535718412290", device: "Main Counter" },
  { id: "p4", sender: "Vikram Singh", amount: "+₹3,800.00", time: "Yesterday · 8:10 PM", utr: "535611904321", device: "Main Counter" },
  { id: "p5", sender: "Sara Roy", amount: "+₹690.00", time: "Yesterday · 4:18 PM", utr: "535611904322", device: "Main Counter" },
];

type RowLayer = (field: string, value?: string) => React.ReactNode;
function PreviewMonogramAvatar({ name, mode, render }: { name: string; mode: "light" | "dark"; render: RowLayer }) {
  const initials = name
    .trim()
    .split(/\s+/)
    .filter(Boolean)
    .slice(0, 2)
    .map((p) => p[0]!.toUpperCase())
    .join("") || "UP";
  const accents =
    mode === "dark"
      ? ["#34D399", "#A5B4FC", "#FCD34D", "#F9A8D4", "#67E8F9"]
      : ["#047857", "#4338CA", "#B45309", "#BE185D", "#0E7490"];
  let hash = 0;
  for (let i = 0; i < name.length; i++) hash = (hash * 31 + name.charCodeAt(i)) | 0;
  const accent = accents[Math.abs(hash) % accents.length]!;
  return (
    <div
      className="flex h-[38px] w-[38px] shrink-0 items-center justify-center rounded-full border text-[12px] font-bold"
      style={{
        backgroundColor: toCssColor(accent, mode === "dark" ? 0.16 : 0.12) ?? undefined,
        borderColor: toCssColor(accent, 0.28) ?? undefined,
        color: accent,
      }}
    >
      {render("monogram_avatar-initials", initials)}
    </div>
  );
}

function PaymentSkeletons({ palette, count, recent = false, radius }: {
  palette: SduiColorPalette;
  count: number;
  recent?: boolean;
  radius: number;
}) {
  const bar = { backgroundColor: palette.shimmerPlaceholder };
  return (
    <div role="status" aria-label="Loading payments" className={recent ? "" : "space-y-2"}>
      {!recent && <div className="ml-3 h-3 w-1/4 rounded-full" style={bar} />}
      {Array.from({ length: Math.max(1, Math.min(count, recent ? 8 : 10)) }, (_, index) => (
        <div
          key={index}
          className="flex items-center gap-3 px-4"
          style={{
            height: recent ? 66 : 80,
            backgroundColor: palette.surfaceContainerLowest,
            borderRadius: recent ? 0 : radius,
            border: recent ? undefined : `1px solid ${palette.outlineVariant}`,
            borderTop: recent && index ? `1px solid ${palette.outlineVariant}` : undefined,
          }}
        >
          <div className="h-[38px] w-[38px] rounded-full motion-safe:animate-pulse" style={bar} />
          <div className="flex-1 space-y-2 motion-safe:animate-pulse">
            <div className="h-3 rounded-full" style={{ ...bar, width: ["68%", "88%", "54%"][index % 3] }} />
            <div className="h-2.5 w-[72%] rounded-full" style={bar} />
          </div>
          <div className="h-4 w-1/5 rounded-full motion-safe:animate-pulse" style={bar} />
        </div>
      ))}
    </div>
  );
}

export function renderDomainCompositePreview({
  node,
  nativeLayer,
  palette,
  mode,
  iconsMap,
  bundleStrings,
  simulator,
  cardRadius,
  cardStrokeWidth = 1,
  screenHorizontalPadding = 16,
}: {
  node: SduiNode;
  nativeLayer?: (key: string) => { text?: string; style?: React.CSSProperties };
  palette: SduiColorPalette;
  mode: "light" | "dark";
  iconsMap: Record<string, SduiVectorIcon>;
  bundleStrings: Record<string, string>;
  simulator: SimulatorState;
  cardRadius: number;
  cardStrokeWidth?: number;
  screenHorizontalPadding?: number;
}): React.ReactNode {
  const t = (raw: string | null | undefined, fallback = "") =>
    raw ? resolveTemplate(raw, bundleStrings, simulator) : fallback;
  const rowPrefix = node.id + ":" + (node.type === "recent_payments_composite" ? "recent_payment_row-" : "list_activity_transaction_card-");
  const rowText: RowLayer = (field, value = "") => {
    const key = rowPrefix + field;
    const spec = nativeLayer?.(key);
    return <span data-layer={"native/" + key} style={spec?.style}>
      {spec?.text?.replaceAll("{value}", () => value) ?? value}
    </span>;
  };

  switch (node.type) {
    case "recent_payments_composite": {
      const items = simulator.hasTransactions ? SAMPLE_PAYMENTS.slice(0, node.maxItems ?? 5) : [];
      return (
        <div className="w-full space-y-2.5">
          <div className="flex items-center justify-between">
            <span className="text-[16px] font-semibold" style={{ color: palette.onSurface }}>
              {t(node.title, "Recent payments")}
            </span>
            <span className="flex items-center gap-0.5 px-2 py-1 text-[12px] font-semibold" style={{ color: palette.primary }}>
              <span data-layer="seeAllText">{t(node.seeAllText, "See all")}</span>
              {node.seeAllIcon && (
                <SduiIconPreview iconRef={node.seeAllIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={16} fallbackTintHex={palette.primary} />
              )}
            </span>
          </div>

          <div
            className="w-full overflow-hidden"
            style={{
              backgroundColor: palette.surfaceContainerLowest,
              borderRadius: `${cardRadius}px`,
              border: `${cardStrokeWidth}px solid ${palette.outlineVariant}`,
            }}
          >
            {simulator.isLoadingFeed ? (
              <PaymentSkeletons palette={palette} count={node.skeletonCount ?? 5} radius={cardRadius} recent />
            ) : items.length === 0 ? (
              <div className="p-6 text-center text-[14px]" style={{ color: palette.onSurfaceVariant }}>
                {t(node.emptyText, "Incoming payments will appear here")}
              </div>
            ) : (
              <div>
                {items.map((tx, idx) => (
                  <div key={tx.id}>
                    <div className="flex items-center gap-3 px-4 py-3.5" data-layer={"native/" + rowPrefix + "row"} style={nativeLayer?.(rowPrefix + "row").style}>
                      <PreviewMonogramAvatar name={tx.sender} mode={mode} render={rowText} />
                      <div className="min-w-0 flex-1 space-y-0.5">
                        <div className="truncate text-[14px] font-semibold" style={{ color: palette.onSurface }}>
                          {rowText("sender", tx.sender)}
                        </div>
                        <div className="truncate text-[11px]" style={{ color: palette.onSurfaceVariant }}>
                          {rowText("meta", tx.time + (node.showDeviceBadge ? ` · ${tx.device}` : ""))}
                        </div>
                        {node.showUtrBadge && (
                          <div className="studio-mono text-[11px]" style={{ color: palette.onSurfaceVariant }}>
                            {rowText("upi_ref_number", "UTR " + tx.utr)}
                          </div>
                        )}
                      </div>
                      <span className="studio-mono shrink-0 text-[15px] font-semibold" style={{ color: palette.creditAmount }}>
                        {rowText("amount_text", tx.amount)}
                      </span>
                    </div>
                    {idx < items.length - 1 && (
                      <div className="ml-[66px] h-px" style={{ backgroundColor: palette.outlineVariant }} />
                    )}
                  </div>
                ))}
              </div>
            )}
          </div>
        </div>
      );
    }

    case "transaction_feed_composite": {
      const items = simulator.hasTransactions ? SAMPLE_PAYMENTS : [];
      return (
        <div className={node.part === "header" ? "w-full" : "flex h-full w-full flex-col"}>
          {/* Header matching Android Activity tab */}
          {node.part !== "list" && (<>
          <div
            className="space-y-2 pb-2 pt-3.5"
            style={{ paddingLeft: `${screenHorizontalPadding}px`, paddingRight: `${screenHorizontalPadding}px` }}
          >
            <div className="flex items-center justify-between gap-3">
              <div className="min-w-0 flex-1">
                <div className="text-[27px] font-bold leading-tight" style={{ color: palette.onSurface }}>
                  {t(node.title, "Activity")}
                </div>
                <div className="studio-mono text-[14px]" style={{ color: palette.onSurfaceVariant }}>
                  {items.length > 0 ? "Today: 3 payments · ₹1,989.00" : "No payments today"}
                </div>
              </div>
              <div className="flex items-center gap-2">
                {node.showFilterButton !== false && (
                  <div
                    className="flex h-10 w-10 items-center justify-center rounded-full border"
                    style={{ backgroundColor: palette.surfaceVariant, borderColor: palette.outlineVariant }}
                  >
                    <SduiIconPreview iconRef={node.filterIcon ?? { iconId: "ic_filter_list", sizeDp: 18 }} iconsMap={iconsMap} palette={palette} mode={mode} fallbackTintHex={palette.onSurfaceVariant} />
                  </div>
                )}
                {node.showSearchToggle !== false && (
                  <div
                    className="flex h-10 w-10 items-center justify-center rounded-full border"
                    style={{
                      backgroundColor: simulator.isActivitySearchOpen ? palette.primaryContainer : palette.surfaceVariant,
                      borderColor: simulator.isActivitySearchOpen ? palette.primary : palette.outlineVariant,
                    }}
                  >
                    <SduiIconPreview
                      iconRef={node.searchIcon ?? { iconId: "ic_search", sizeDp: 18 }}
                      iconsMap={iconsMap}
                      palette={palette}
                      mode={mode}
                      fallbackTintHex={simulator.isActivitySearchOpen ? palette.onPrimaryContainer : palette.onSurfaceVariant}
                    />
                  </div>
                )}
              </div>
            </div>

            {simulator.isActivitySearchOpen && (
              <div
                className="flex items-center justify-between rounded-xl border px-3.5 py-2.5 text-[13px]"
                style={{ borderColor: palette.outline, backgroundColor: palette.surfaceContainerLowest, color: palette.onSurfaceVariant }}
              >
                <span>{t(node.searchPlaceholder, "Search name, UTR, amount…")}</span>
                {node.clearIcon && (
                  <SduiIconPreview iconRef={node.clearIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={16} />
                )}
              </div>
            )}
          </div>
          </>)}

          {node.part !== "header" && (<>
          <div
            className="flex-1 space-y-2 pb-6 pt-1"
            style={{ paddingLeft: `${screenHorizontalPadding}px`, paddingRight: `${screenHorizontalPadding}px` }}
          >
            {simulator.isLoadingFeed ? (
              <PaymentSkeletons palette={palette} count={node.skeletonCount ?? 5} radius={cardRadius} />
            ) : items.length === 0 ? (
              <div
                className="mt-3 flex flex-col items-center gap-2.5 p-7 text-center"
                style={{ backgroundColor: palette.surfaceContainerLowest, borderRadius: cardRadius, border: `${cardStrokeWidth}px solid ${palette.outlineVariant}` }}
              >
                <div
                  className="flex h-[72px] w-[72px] items-center justify-center rounded-full border"
                  style={{ backgroundColor: palette.surfaceContainerLow, borderColor: palette.outlineVariant }}
                >
                  {node.emptyIcon && (
                    <SduiIconPreview iconRef={node.emptyIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={28} fallbackTintHex={palette.onSurfaceVariant} />
                  )}
                </div>
                <div className="text-[16px] font-semibold" style={{ color: palette.onSurface }}>{t(node.emptyTitle, "No payments yet")}</div>
                <div className="text-[14px]" style={{ color: palette.onSurfaceVariant }}>{t(node.emptyBody)}</div>
              </div>
            ) : (
              <>
                <div className="flex items-center justify-between pb-0.5 pt-2">
                  <span className="text-[16px] font-semibold" style={{ color: palette.onSurface }}>Today</span>
                  <span className="text-[11px]" style={{ color: palette.onSurfaceVariant }}>Sorted newest first</span>
                </div>
                {items.map((tx) => (
                  <div
                    key={tx.id}
                    data-layer={"native/" + rowPrefix + "card"}
                    className="flex items-center gap-3 p-3.5"
                    style={{
                      backgroundColor: palette.surfaceContainerLowest,
                      borderRadius: `${cardRadius}px`,
                      border: `${cardStrokeWidth}px solid ${palette.outlineVariant}`,
                      ...nativeLayer?.(rowPrefix + "card").style,
                      ...nativeLayer?.(rowPrefix + "row").style,
                    }}
                  >
                    <PreviewMonogramAvatar name={tx.sender} mode={mode} render={rowText} />
                    <div className="min-w-0 flex-1 space-y-0.5">
                      <div className="truncate text-[16px] font-semibold" style={{ color: palette.onSurface }}>{rowText("sender", tx.sender)}</div>
                      <div className="truncate text-[11px]" style={{ color: palette.onSurfaceVariant }}>
                        {rowText("full_sub", tx.time + (node.showDeviceInRow ? ` · ${tx.device}` : ""))}
                      </div>
                      {node.showUtrInRow && (
                        <div className="studio-mono truncate text-[11px]" style={{ color: palette.onSurfaceVariant }}>
                          {rowText("tx_utr_fmt", "UTR " + tx.utr)}
                        </div>
                      )}
                    </div>
                    <div className="text-right">
                      <div className="studio-mono text-[16px] font-semibold" style={{ color: palette.creditAmount }}>{rowText("amount_text", tx.amount)}</div>
                    </div>
                  </div>
                ))}
              </>
            )}
          </div>
          </>)}
        </div>
      );
    }

    case "qr_collector_composite":
      return (
        <div
          className="w-full space-y-4 py-2"
          style={{ paddingLeft: `${screenHorizontalPadding}px`, paddingRight: `${screenHorizontalPadding}px` }}
        >
          {(!node.part || node.part === "all" || node.part === "header") && (<>
          <div className="flex items-center justify-between gap-3">
            <div className="min-w-0 flex-1">
              <div className="text-[27px] font-bold" style={{ color: palette.onSurface }}>{t(node.headerTitle, "Collect payment")}</div>
              <div className="mt-1 text-[14px]" style={{ color: palette.onSurfaceVariant }}>{t(node.headerSubtitle)}</div>
            </div>
            {simulator.hasQrProfile && (
              <span
                className="flex shrink-0 items-center gap-1.5 rounded-full px-3 py-1.5 text-[12px] font-semibold"
                style={{ backgroundColor: palette.secondaryContainer, color: palette.onSecondaryContainer }}
              >
                {node.editIcon && <SduiIconPreview iconRef={node.editIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={16} />}
                <span data-layer="editButtonLabel">{t(node.editButtonLabel, "Edit")}</span>
              </span>
            )}
          </div>

          {!simulator.hasQrProfile && (
            <div
              className="space-y-2.5 p-4 text-left"
              style={{ backgroundColor: palette.surfaceContainerLowest, borderRadius: cardRadius, border: `${cardStrokeWidth}px solid ${palette.outlineVariant}` }}
            >
              <div className="text-[16px] font-semibold" style={{ color: palette.onSurface }}>{t(node.setupTitle)}</div>
              <div className="text-[12px]" style={{ color: palette.onSurfaceVariant }}>{t(node.setupDesc)}</div>
              <div className="rounded-full py-2.5 text-center text-[13px] font-semibold" style={{ backgroundColor: palette.primary, color: palette.onPrimary }}>
                <span data-layer="manualSetupLabel">{t(node.manualSetupLabel, "Enter UPI ID manually")}</span>
              </div>
              <div className="flex justify-center gap-2.5 pt-0.5">
                <div className="flex items-center gap-1.5 rounded-full border px-3.5 py-2 text-[12px] font-medium" style={{ borderColor: palette.outlineVariant, color: palette.primary }}>
                  {node.scanIcon && <SduiIconPreview iconRef={node.scanIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={16} fallbackTintHex={palette.primary} />}
                  <span data-layer="scanQrLabel">{t(node.scanQrLabel, "Scan QR")}</span>
                </div>
                <div className="flex items-center gap-1.5 rounded-full border px-3.5 py-2 text-[12px] font-medium" style={{ borderColor: palette.outlineVariant, color: palette.primary }}>
                  {node.uploadIcon && <SduiIconPreview iconRef={node.uploadIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={16} fallbackTintHex={palette.primary} />}
                  <span data-layer="uploadQrLabel">{t(node.uploadQrLabel, "Upload QR")}</span>
                </div>
              </div>
            </div>
          )}
          </>)}

          {/* Unified Android QR Standee Card */}
          {(!node.part || node.part === "all" || node.part === "qr") && (<>
          <div
            className="flex flex-col items-center gap-3 p-5 text-center"
            style={{
              backgroundColor: palette.surfaceContainerLowest,
              borderRadius: `${cardRadius}px`,
              boxShadow: "0 2px 10px rgba(0,0,0,0.08)",
            }}
          >
            <div className="text-[18px] font-bold" style={{ color: palette.onSurface }}>
              {simulator.hasQrProfile
                ? (simulator.strings["qr.payeeName"] || "Sharma General Store")
                : "Configure your UPI QR"}
            </div>

            <div
              className="flex flex-col items-center rounded-2xl border bg-white p-4"
              style={{ borderColor: palette.outlineVariant }}
            >
              <div
                className="flex items-center justify-center"
                style={{ width: Math.min(node.qrBoxSizeDp ?? 256, 224), height: Math.min(node.qrBoxSizeDp ?? 256, 224) }}
              >
                {simulator.hasQrProfile ? (
                  <svg viewBox="0 0 21 21" className="h-full w-full fill-slate-900">
                    <rect x="0" y="0" width="7" height="7" rx="0.6" />
                    <rect x="1" y="1" width="5" height="5" fill="#fff" />
                    <rect x="2" y="2" width="3" height="3" />
                    <rect x="14" y="0" width="7" height="7" rx="0.6" />
                    <rect x="15" y="1" width="5" height="5" fill="#fff" />
                    <rect x="16" y="2" width="3" height="3" />
                    <rect x="0" y="14" width="7" height="7" rx="0.6" />
                    <rect x="1" y="15" width="5" height="5" fill="#fff" />
                    <rect x="2" y="16" width="3" height="3" />
                    <rect x="8" y="0" width="2" height="2" />
                    <rect x="11" y="1" width="2" height="3" />
                    <rect x="8" y="4" width="3" height="2" />
                    <rect x="1" y="9" width="3" height="2" />
                    <rect x="5" y="8" width="4" height="4" />
                    <rect x="10" y="8" width="3" height="2" />
                    <rect x="15" y="9" width="5" height="2" />
                    <rect x="9" y="12" width="2" height="4" />
                    <rect x="13" y="12" width="3" height="3" />
                    <rect x="17" y="13" width="3" height="2" />
                    <rect x="9" y="17" width="4" height="3" />
                    <rect x="15" y="17" width="5" height="4" />
                  </svg>
                ) : (
                  <div className="flex flex-col items-center gap-2.5 px-3 text-center">
                    <SduiIconPreview iconRef={node.emptyQrIcon ?? { iconId: "ic_qr_code_empty", sizeDp: 40 }} iconsMap={iconsMap} palette={palette} mode={mode} fallbackTintHex={palette.qrDialogCardText} />
                    <div className="text-[11px]" style={{ color: palette.qrDialogCardText }}>
                      Your payment QR appears here once linked.
                    </div>
                  </div>
                )}
              </div>

              {simulator.hasQrProfile && node.showUpiIdInsideBox !== false && (
                <div className="studio-mono mt-2.5 inline-flex items-center gap-1.5 rounded-full border border-[#e5e7eb] bg-[#f3f4f6] px-3 py-1 text-[12px]" style={{ color: palette.qrDialogCardText }}>
                  {simulator.strings["qr.upiId"] || "sharmastores@paytm"}
                </div>
              )}
            </div>
          </div>
          </>)}
          {(!node.part || node.part === "all" || node.part === "actions") && (<>
            <div className="flex w-full items-center gap-2.5">
              <div
                className="flex min-h-[44px] flex-1 items-center justify-center gap-1.5 rounded-2xl border px-4 py-2 text-[12px] font-semibold"
                style={{ backgroundColor: palette.primary, color: palette.onPrimary }}
              >
                {node.amountIcon && <SduiIconPreview iconRef={node.amountIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={16} fallbackTintHex={palette.onPrimary} />}
                <span data-layer="setAmountLabel">{t(node.setAmountLabel, "Set amount")}</span>
              </div>
              <div
                className="flex min-h-[44px] flex-1 items-center justify-center gap-1.5 rounded-2xl border px-4 py-2 text-[12px] font-semibold"
                style={{ borderColor: palette.outlineVariant, color: palette.primary }}
              >
                {node.shareIcon && <SduiIconPreview iconRef={node.shareIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={16} fallbackTintHex={palette.primary} />}
                <span data-layer="shareQrLabel">{t(node.shareQrLabel, "Share QR")}</span>
              </div>
            </div>

            {node.disclaimerText && (
              <div className="text-center text-[11px]" style={{ color: palette.onSurfaceVariant }}>
                {t(node.disclaimerText)}
              </div>
            )}
          </>)}
        </div>
      );

    case "devices_composite":
      return (
        <div
          className="w-full space-y-3.5 py-2"
          style={{ paddingLeft: `${screenHorizontalPadding}px`, paddingRight: `${screenHorizontalPadding}px` }}
        >
          {(!node.part || node.part === "all" || node.part === "header") && (<>
          <div className="flex items-center justify-between gap-2">
            <div>
              <div className="text-[27px] font-bold" style={{ color: palette.onSurface }}>{t(node.headerTitle, "Devices")}</div>
              <div className="text-[11px]" style={{ color: palette.onSurfaceVariant }}>
                {simulator.role === "ADMIN" ? "2 devices added" : "Paired with store"}
              </div>
            </div>
            {simulator.role === "ADMIN" && (
              <span className="flex items-center gap-1.5 rounded-full px-3.5 py-1.5 text-[12px] font-semibold" style={{ backgroundColor: palette.primary, color: palette.onPrimary }}>
                {node.pairIcon && <SduiIconPreview iconRef={node.pairIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={18} fallbackTintHex={palette.onPrimary} />}
                <span data-layer="pairButtonLabel">{t(node.pairButtonLabel, "Pair")}</span>
              </span>
            )}
          </div>
          </>)}

          {(!node.part || node.part === "all" || node.part === "current") && (<>
          <div className="text-[16px] font-semibold" style={{ color: palette.onSurface }}>
            {t(node.authorizedDevicesTitle, "Connected devices")}
          </div>

          <div
            className="p-4"
            style={{
              backgroundColor: palette.inverseSurface,
              borderRadius: `${cardRadius}px`,
              border: `${cardStrokeWidth}px solid ${palette.outlineVariant}`,
            }}
          >
            <div className="flex items-center gap-3">
              <SduiIconPreview iconRef={node.deviceIcon ?? { iconId: "ic_smartphone", sizeDp: 20 }} iconsMap={iconsMap} palette={palette} mode={mode} fallbackTintHex={palette.primary} />
              <div className="min-w-0 flex-1 space-y-0.5">
                <div className="text-[16px] font-semibold" style={{ color: palette.inverseOnSurface }}>This Device ({simulator.role})</div>
                {node.showModelCode && (
                  <div className="studio-mono text-[11px]" style={{ color: palette.inverseOnSurface }}>Pixel 9 Pro · Android 16</div>
                )}
                {node.showLastActive && (
                  <div className="text-[11px]" style={{ color: palette.inverseOnSurface, opacity: 0.8 }}>Active just now</div>
                )}
              </div>
              {node.moreIcon && <SduiIconPreview iconRef={node.moreIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={20} fallbackTintHex={palette.inverseOnSurface} />}
            </div>
          </div>
          </>)}

          {simulator.role === "ADMIN" && (!node.part || node.part === "all" || node.part === "team") && (<>
          <div
            className="flex items-center justify-between p-4"
            style={{
              backgroundColor: palette.surfaceContainerLowest,
              borderRadius: `${cardRadius}px`,
              border: `${cardStrokeWidth}px solid ${palette.outlineVariant}`,
            }}
          >
            <div className="flex items-center gap-3">
              <SduiIconPreview iconRef={node.deviceIcon ?? { iconId: "ic_devices", sizeDp: 20 }} iconsMap={iconsMap} palette={palette} mode={mode} />
              <div>
                <div className="text-[15px] font-semibold" style={{ color: palette.onSurface }}>Billing Counter 2</div>
                {node.showLastActive && (
                  <div className="text-[11px]" style={{ color: palette.onSurfaceVariant }}>Viewer • Active 2m ago</div>
                )}
              </div>
            </div>
            {node.moreIcon && <SduiIconPreview iconRef={node.moreIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={20} fallbackTintHex={palette.onSurfaceVariant} />}
          </div>
          </>)}
          {(!node.part || node.part === "all" || node.part === "store") && (
            <div className="rounded-2xl p-4" style={{ backgroundColor: palette.surfaceContainerLowest, color: palette.onSurface }}>
              <strong>{simulator.role === "ADMIN" ? "Store account" : "Connected store"}</strong>
              {(simulator.role === "ADMIN" || simulator.role === "RELAY") && (
                <div className="mt-2 text-sm"><span data-layer="autoPublishLabel">{t(node.autoPublishLabel, "Share payment alerts")}</span></div>
              )}
              <div className="mt-3 text-center text-sm" style={{ color: palette.primary }}>
                {simulator.role === "ADMIN" ? t(node.manageStoreLabel, "Manage store") : t(node.manageConnectionLabel, "Manage connection")}
              </div>
            </div>
          )}
        </div>
      );

    case "permissions_checklist_composite":
      return (
        <div
          className="w-full overflow-hidden"
          style={{
            backgroundColor: palette.surfaceContainerLowest,
            borderRadius: `${cardRadius}px`,
            border: `${cardStrokeWidth}px solid ${palette.outlineVariant}`,
          }}
        >
          {(node.items ?? []).map((item, idx, arr) => {
            const granted = idx === 0;
            return (
              <div key={item.key}>
                <div className="flex items-center gap-3 p-4">
                  <SduiIconPreview
                    iconRef={granted ? (node.grantedIcon ?? { iconId: "ic_check_circle", sizeDp: 24 }) : (item.icon ?? node.missingIcon ?? { iconId: "ic_warning", sizeDp: 24 })}
                    iconsMap={iconsMap}
                    palette={palette}
                    mode={mode}
                    fallbackTintHex={granted ? palette.statusOk : palette.statusErrorText}
                  />
                  <div className="min-w-0 flex-1 space-y-0.5">
                    <div className="truncate text-[16px] font-semibold" style={{ color: palette.onSurface }}>{t(item.title)}</div>
                    <div className="truncate text-[11px]" style={{ color: palette.onSurfaceVariant }}>{t(item.description)}</div>
                  </div>
                  <span
                    className="shrink-0 rounded-lg px-3 py-1.5 text-[12px] font-semibold"
                    style={{
                      backgroundColor: granted ? palette.statusSentBg : palette.statusFailedBg,
                      color: granted ? palette.statusSentText : palette.statusFailedText,
                    }}
                  >
                    {granted ? t(node.grantedBadgeText, "Allowed") : t(item.actionLabel, "Allow")}
                  </span>
                </div>
                {idx < arr.length - 1 && (
                  <div className="h-px w-full" style={{ backgroundColor: palette.outlineVariant }} />
                )}
              </div>
            );
          })}
        </div>
      );

    case "biometric_lock_composite": {
      const ringDiameter = node.ringSizeDp ?? 136;
      const outerTint = toCssColor(palette.primaryContainer, 0.45) ?? palette.primaryContainer;
      return (
        <div
          className="flex min-h-[820px] w-full flex-col items-center justify-between px-5 py-7 text-center"
          style={{ backgroundColor: palette.surface }}
        >
          <div className="h-4" />

          <div className="flex flex-col items-center">
            <div
              className="flex items-center justify-center rounded-full p-5"
              style={{ width: ringDiameter, height: ringDiameter, backgroundColor: outerTint }}
            >
              <div
                className="flex h-full w-full items-center justify-center rounded-full"
                style={{ backgroundColor: palette.primaryContainer }}
              >
                <SduiIconPreview
                  iconRef={node.fingerprintIcon ?? { iconId: "ic_fingerprint", sizeDp: 40 }}
                  iconsMap={iconsMap}
                  palette={palette}
                  mode={mode}
                  fallbackTintHex={palette.primary}
                />
              </div>
            </div>

            <div className="mt-6 text-[28px] font-bold leading-tight" style={{ color: palette.onSurface }}>
              {t(node.title, "PayHook Locked")}
            </div>
            <div className="mt-2 max-w-[290px] text-[14px]" style={{ color: palette.onSurfaceVariant }}>
              {t(node.subtitle, "Verify your identity to view store payments and settings.")}
            </div>
          </div>

          <div className="w-full max-w-[360px] space-y-2.5">
            <div className="flex min-h-[44px] items-center justify-center gap-2 rounded-full py-2.5 text-[14px] font-semibold" style={{ backgroundColor: palette.primary, color: palette.onPrimary }}>
              {node.fingerprintIcon && <SduiIconPreview iconRef={{ ...node.fingerprintIcon, sizeDp: 20 }} iconsMap={iconsMap} palette={palette} mode={mode} fallbackTintHex={palette.onPrimary} />}
              {t(node.unlockBiometricButtonText || node.unlockButtonText, "Unlock with biometrics")}
            </div>
            <div className="flex min-h-[42px] items-center justify-center gap-1.5 rounded-full border py-2 text-[14px] font-semibold" style={{ borderColor: palette.outlineVariant, color: palette.onSurface }}>
              {node.pinIcon && <SduiIconPreview iconRef={node.pinIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={18} fallbackTintHex={palette.onSurface} />}
              <span data-layer="unlockPinButtonText">{t(node.unlockPinButtonText, "Use Device PIN")}</span>
            </div>
            <div className="pt-1 text-[11px]" style={{ color: palette.onSurfaceVariant }}>
              {t(node.footerDefaultNote, "Required whenever App Lock is enabled in Settings")}
            </div>
          </div>
        </div>
      );
    }

    case "onboarding_step_composite":
      return (
        <div
          className={node.choice ? "w-full py-1" : "w-full space-y-3 py-6"}
          style={{ paddingLeft: `${screenHorizontalPadding}px`, paddingRight: `${screenHorizontalPadding}px` }}
        >
          {node.stepType === "role" && !node.choice && (
            <div aria-hidden className="h-36 bg-contain bg-center bg-no-repeat" style={{ backgroundImage: "url(/onboarding-store.svg)" }} />
          )}
          {!node.choice && <div className={`space-y-1.5 pb-1.5 ${node.stepType === "role" ? "text-center" : ""}`}>
            <div className="text-[28px] font-bold leading-tight" style={{ color: palette.onSurface }}>{t(node.title)}</div>
            <div className="text-[16px] leading-snug" style={{ color: palette.onSurfaceVariant }}>{t(node.subtitle)}</div>
          </div>}

          {node.stepType === "role" ? (
            <div className="space-y-3">
              {[
                {
                  title: node.adminCardTitle || "Admin",
                  highlighted: true,
                  desc: node.adminCardDesc || "Manage store payments, connect phones and invite team members.",
                  icon: node.adminCardIcon,
                },
                {
                  title: node.teamCardTitle || "Team",
                  highlighted: false,
                  desc: node.teamCardDesc || "Join an existing store with an invitation or reconnect your account.",
                  icon: node.teamCardIcon,
                },
              ].filter((card) => !node.choice || card.highlighted === (node.choice === "admin")).map((card, i) => (
                <div
                  key={i}
                  className="flex items-center justify-between gap-3 p-4"
                  style={{
                    backgroundColor: palette.surfaceContainerLowest,
                    borderRadius: cardRadius,
                    border: `1px solid ${palette.outlineVariant}`,
                  }}
                >
                  <div className="flex items-center gap-3.5">
                    <div
                      className="flex h-11 w-11 shrink-0 items-center justify-center rounded-xl"
                      style={{
                        backgroundColor: card.highlighted
                          ? (toCssColor(palette.primaryContainer, mode === "dark" ? 0.55 : 0.85) ?? palette.primaryContainer)
                          : palette.surfaceVariant,
                      }}
                    >
                      <SduiIconPreview iconRef={{ iconId: "ic_devices", ...card.icon, badge: undefined, sizeDp: 25 }} iconsMap={iconsMap} palette={palette} mode={mode} fallbackTintHex={card.highlighted ? palette.primary : palette.onSurface} />
                    </div>
                    <div className="space-y-1">
                      <div className="flex items-center gap-2">
                        <span className="text-[15px] font-bold" style={{ color: palette.onSurface }}>{t(card.title)}</span>
                      </div>
                      <div className="text-[14px] leading-snug" style={{ color: palette.onSurfaceVariant }}>{t(card.desc)}</div>
                    </div>
                  </div>
                  {node.chevronIcon && <SduiIconPreview iconRef={node.chevronIcon} iconsMap={iconsMap} palette={palette} mode={mode} fallbackSizePx={20} />}
                </div>
              ))}
            </div>
          ) : (
            <div
              className="space-y-3 p-4"
              style={{ backgroundColor: palette.surfaceContainerLowest, borderRadius: cardRadius, border: `${cardStrokeWidth}px solid ${palette.outlineVariant}` }}
            >
              {node.stepType === "admin_auth" && (
                <div className="flex rounded-xl p-1 text-center text-sm" style={{ backgroundColor: palette.secondaryContainer, color: palette.onSurface }}>
                  <span className="flex-1 rounded-lg py-3" style={{ backgroundColor: palette.surfaceContainerLowest }}>Sign in</span>
                  <span className="flex-1 py-3">Create account</span>
                </div>
              )}
              {(node.stepType === "team_pair" ? ["Scan pairing QR", "Pairing code", "Device name (optional)"] :
                node.stepType === "permissions" ? ["Notification access", "SMS UTR merge", "Background power"] :
                ["Email", "Password", "This device name"]).map(label => (
                <div key={label} className="rounded-xl border px-3.5 py-3 text-[14px]" style={{ borderColor: palette.outline, color: palette.onSurfaceVariant }}>
                  {label}
                </div>
              ))}
              <div className="rounded-2xl py-4 text-center text-[14px] font-semibold" style={{ backgroundColor: palette.primary, color: palette.onPrimary }}>
                <span data-layer="primaryButtonText">{t(node.primaryButtonText, "Continue")}</span>
              </div>
              {node.stepType !== "team_pair" && node.secondaryButtonText && (
                <div className="text-center text-[13px] font-medium" style={{ color: palette.onSurfaceVariant }}>
                  <span data-layer="secondaryButtonText">{t(node.secondaryButtonText)}</span>
                </div>
              )}
            </div>
          )}

          {node.footerNote && <div className="text-center text-[11px]" style={{ color: palette.onSurfaceVariant }}>{t(node.footerNote)}</div>}
        </div>
      );

    default:
      return null;
  }
}
