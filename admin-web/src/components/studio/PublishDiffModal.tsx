"use client";

import React, { useMemo, useState } from "react";
import { useRouter } from "next/navigation";
import { AlertCircle, CheckCircle2, KeyRound, Rocket, X } from "lucide-react";
import { isFirebaseConfigured } from "@/lib/firebase/client";
import { COLOR_TOKENS, SduiBundleSchema, SCREEN_META, TYPOGRAPHY_TOKENS } from "@/lib/sdui/schema";
import { useStudioStore } from "@/lib/state/useStudioStore";

export function PublishDiffModal({
  isOpen,
  isLiveConnected,
  onClose,
  onPublish,
}: {
  isOpen: boolean;
  isLiveConnected: boolean;
  onClose: () => void;
  onPublish: (releaseNote: string) => Promise<boolean>;
}) {
  const router = useRouter();
  const bundle = useStudioStore((s) => s.bundle);
  const publishedBundle = useStudioStore((s) => s.publishedBundle);
  const syncStatus = useStudioStore((s) => s.syncStatus);
  const [releaseNote, setReleaseNote] = useState("");
  const [publishError, setPublishError] = useState<string | null>(null);

  const firebaseConfigured = isFirebaseConfigured();
  const validation = useMemo(() => SduiBundleSchema.safeParse(bundle), [bundle]);

  const diffItems = useMemo(() => {
    const items: string[] = [];
    if (!publishedBundle) {
      items.push("Initial global SDUI publish (no previous remote bundle).");
      return items;
    }
    const changedLightColors = COLOR_TOKENS.filter(
      (t) => bundle.theme.lightColors[t] !== publishedBundle.theme.lightColors[t],
    );
    const changedDarkColors = COLOR_TOKENS.filter(
      (t) => bundle.theme.darkColors[t] !== publishedBundle.theme.darkColors[t],
    );
    if (changedLightColors.length > 0) items.push(`Light theme colors modified (${changedLightColors.length} tokens)`);
    if (changedDarkColors.length > 0) items.push(`Dark theme colors modified (${changedDarkColors.length} tokens)`);

    const changedType = TYPOGRAPHY_TOKENS.filter(
      (t) => JSON.stringify(bundle.theme.typography[t]) !== JSON.stringify(publishedBundle.theme.typography[t]),
    );
    if (changedType.length > 0) items.push(`Typography updated (${changedType.join(", ")})`);

    if (JSON.stringify(bundle.theme.dimensions) !== JSON.stringify(publishedBundle.theme.dimensions)) {
      items.push("Spacing & shape dimensions modified");
    }

    const addedIcons = Object.keys(bundle.icons).filter((id) => !(id in publishedBundle.icons));
    const editedIcons = Object.keys(bundle.icons).filter(
      (id) => id in publishedBundle.icons && JSON.stringify(bundle.icons[id]) !== JSON.stringify(publishedBundle.icons[id]),
    );
    if (addedIcons.length > 0) items.push(`New vector icons added: ${addedIcons.join(", ")}`);
    if (editedIcons.length > 0) items.push(`Vector icons customized: ${editedIcons.join(", ")}`);

    if (JSON.stringify(bundle.navigation) !== JSON.stringify(publishedBundle.navigation)) {
      items.push("Navigation TopBar / BottomNav tabs updated");
    }

    if (JSON.stringify(bundle.strings) !== JSON.stringify(publishedBundle.strings)) {
      items.push(`String overrides updated (${Object.keys(bundle.strings).length} entries)`);
    }

    if (JSON.stringify(bundle.nativeLayers) !== JSON.stringify(publishedBundle.nativeLayers)) {
      items.push("Android control and row templates updated");
    }
    const changedScreens = SCREEN_META.filter(
      (m) => JSON.stringify(bundle.screens[m.id]) !== JSON.stringify(publishedBundle.screens[m.id]),
    ).map((m) => m.label);
    if (changedScreens.length > 0) items.push(`Screens edited: ${changedScreens.join(", ")}`);

    if (items.length === 0) items.push("No structural changes relative to currently published bundle.");
    return items;
  }, [bundle, publishedBundle]);

  if (!isOpen) return null;

  const handleValidateAndPublish = async () => {
    setPublishError(null);
    const recheck = SduiBundleSchema.safeParse(bundle);
    if (!recheck.success) {
      setPublishError(recheck.error.issues.map((i) => `${i.path.join(".")}: ${i.message}`).join("; "));
      return;
    }
    try {
      const ok = await onPublish(releaseNote);
      if (ok) {
        setReleaseNote("");
        onClose();
      }
    } catch (err) {
      setPublishError(err instanceof Error ? err.message : "Failed to publish changes.");
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center bg-black/75 p-4 backdrop-blur-[2px]">
      <div className="w-full max-w-lg space-y-4 rounded-2xl border border-white/[0.12] bg-[#131317] p-5 shadow-[0_24px_80px_rgba(0,0,0,0.85)]">
        <div className="flex items-center justify-between">
          <div>
            <h2 className="text-base font-bold text-zinc-100">Validate &amp; Publish Changes</h2>
            <p className="text-xs text-zinc-400">
              Target Release:{" "}
              <span className="studio-mono text-emerald-400">
                v{(publishedBundle?.bundleVersion ?? bundle.bundleVersion) + 1}
              </span>
            </p>
          </div>
          <button
            type="button"
            onClick={() => {
              setPublishError(null);
              onClose();
            }}
            className="rounded-lg p-1 text-zinc-400 hover:bg-white/[0.06] hover:text-white"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div
          className={`flex items-start gap-2 rounded-xl border p-3 text-xs ${
            validation.success
              ? "border-emerald-500/30 bg-emerald-500/[0.08] text-emerald-200"
              : "border-red-500/35 bg-red-500/10 text-red-200"
          }`}
        >
          {validation.success ? (
            <CheckCircle2 className="mt-0.5 h-4 w-4 shrink-0 text-emerald-400" />
          ) : (
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-red-400" />
          )}
          <div>
            {validation.success
              ? "Schema validation passed (19 screens, vector paths, safe actions & minAppVersionCode valid)."
              : validation.error.issues.map((i) => `${i.path.join(".")}: ${i.message}`).join("; ")}
          </div>
        </div>

        <div className="space-y-1.5">
          <div className="text-xs font-semibold text-zinc-300">Changes Summary</div>
          <ul className="max-h-40 space-y-1 overflow-y-auto rounded-xl border border-white/[0.08] bg-[#0a0a0d] p-3 text-xs text-zinc-300">
            {diffItems.map((item, idx) => (
              <li key={idx}>• {item}</li>
            ))}
          </ul>
        </div>

        {isLiveConnected ? (
          <label className="block space-y-1 text-xs">
            <span className="font-medium text-zinc-300">Release Note</span>
            <input
              type="text"
              value={releaseNote}
              onChange={(e) => setReleaseNote(e.target.value)}
              placeholder="e.g. Updated QR collect icon & obsidian badge styling"
              className="w-full rounded-lg border border-white/[0.1] bg-[#0a0a0d] px-3 py-2 text-xs text-zinc-100 outline-none focus:border-emerald-500/60"
            />
          </label>
        ) : (
          <div className="rounded-xl border border-amber-500/30 bg-amber-500/[0.07] p-3 text-xs text-amber-100">
            {firebaseConfigured
              ? "You are currently in preview mode. Sign in with your developer account at /login to publish directly to live Firebase RTDB."
              : "Firebase web config is not active yet. Ensure NEXT_PUBLIC_FIREBASE_API_KEY and NEXT_PUBLIC_FIREBASE_APP_ID are set in admin-web/.env.local (or .env), restart the Next.js server, and sign in at /login."}
          </div>
        )}

        {publishError && (
          <div className="flex items-start gap-2 rounded-xl border border-red-500/35 bg-red-500/10 p-3 text-xs text-red-200">
            <AlertCircle className="mt-0.5 h-4 w-4 shrink-0 text-red-400" />
            <span className="break-words">{publishError}</span>
          </div>
        )}

        <div className="flex items-center justify-end gap-2 pt-2">
          <button
            type="button"
            onClick={() => {
              setPublishError(null);
              onClose();
            }}
            className="rounded-lg border border-white/[0.09] px-3.5 py-2 text-xs font-medium text-zinc-300 hover:bg-white/[0.05]"
          >
            Cancel
          </button>

          {isLiveConnected ? (
            <button
              type="button"
              disabled={!validation.success || syncStatus === "publishing"}
              onClick={handleValidateAndPublish}
              className="flex items-center gap-1.5 rounded-lg bg-emerald-600 px-4 py-2 text-xs font-semibold text-white shadow-[0_0_20px_rgba(16,185,129,0.28)] hover:bg-emerald-500 disabled:opacity-50"
            >
              <Rocket className="h-3.5 w-3.5" />
              {syncStatus === "publishing" ? "Validating & Publishing..." : "Validate & Publish"}
            </button>
          ) : (
            <button
              type="button"
              disabled={!validation.success}
              onClick={() => {
                onClose();
                router.push("/login");
              }}
              className="flex items-center gap-1.5 rounded-lg bg-emerald-600 px-4 py-2 text-xs font-semibold text-white shadow-[0_0_20px_rgba(16,185,129,0.28)] hover:bg-emerald-500 disabled:opacity-50"
            >
              <KeyRound className="h-3.5 w-3.5" />
              Sign In to Publish
            </button>
          )}
        </div>
      </div>
    </div>
  );
}
