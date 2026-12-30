"use client";

import React, { useEffect, useState } from "react";
import { useRouter } from "next/navigation";
import { onAuthStateChanged, signOut, type User } from "firebase/auth";
import { Loader2, ShieldAlert } from "lucide-react";
import { developerName } from "@/lib/developerName";
import { getFirebaseClient, isFirebaseConfigured } from "@/lib/firebase/client";
import { loadStudioWorkspace, verifyDeveloperAccess } from "@/lib/firebase/sduiStore";
import { useStudioStore } from "@/lib/state/useStudioStore";

export interface DeveloperSessionInfo {
  user: User | null;
  isLiveConnected: boolean;
  displayName: string;
  signOutDeveloper: () => Promise<void>;
}

export function DeveloperAuthGuard({
  children,
}: {
  children: (session: DeveloperSessionInfo) => React.ReactNode;
}) {
  const router = useRouter();
  const configured = isFirebaseConfigured();
  const initFromWorkspace = useStudioStore((s) => s.initFromWorkspace);
  const setSyncStatus = useStudioStore((s) => s.setSyncStatus);

  const [ready, setReady] = useState(!configured);
  const [user, setUser] = useState<User | null>(null);
  const [authError, setAuthError] = useState<string | null>(null);

  useEffect(() => {
    if (!configured) {
      initFromWorkspace(null, null, []);
      return;
    }

    const { auth } = getFirebaseClient();
    const unsub = onAuthStateChanged(auth, async (currentUser) => {
      if (!currentUser) {
        router.replace("/login");
        return;
      }
      try {
        setSyncStatus("loading", "Verifying developer role & fetching RTDB bundle...");
        const allowed = await verifyDeveloperAccess(currentUser);
        if (!allowed) {
          setAuthError(`This account is not registered under app_config/developer_admins.`);
          await signOut(auth);
          return;
        }
        const workspace = await loadStudioWorkspace();
        initFromWorkspace(workspace.published, workspace.draft, workspace.history);
        setUser(currentUser);
        setReady(true);
      } catch (err) {
        setAuthError(err instanceof Error ? err.message : "Failed to initialize developer workspace.");
      }
    });

    return () => unsub();
  }, [configured, initFromWorkspace, router, setSyncStatus]);

  if (authError) {
    return (
      <div className="studio-dot-grid flex min-h-screen items-center justify-center p-6">
        <div className="max-w-md space-y-4 rounded-xl border border-red-500/35 bg-[#121216] p-6 text-sm text-red-100 shadow-2xl">
          <div className="flex items-center gap-2 font-semibold text-red-300">
            <ShieldAlert className="h-5 w-5" />
            <span>Developer Access Denied</span>
          </div>
          <p className="text-xs leading-relaxed text-red-200/90">{authError}</p>
          <button
            type="button"
            onClick={() => router.replace("/login")}
            className="rounded-lg border border-white/[0.1] bg-[#18181d] px-4 py-2 text-xs font-medium text-zinc-100 transition hover:border-white/[0.2]"
          >
            Back to Sign In
          </button>
        </div>
      </div>
    );
  }

  if (!ready) {
    return (
      <div className="studio-dot-grid flex min-h-screen flex-col items-center justify-center gap-3 text-zinc-300">
        <Loader2 className="h-6 w-6 animate-spin text-emerald-400" />
        <span className="text-xs font-medium">Loading PayHook SDUI Studio &amp; RTDB Workspace...</span>
      </div>
    );
  }

  return (
    <>
      {children({
        user,
        isLiveConnected: configured && Boolean(user),
        displayName: user ? developerName(user.displayName) : "Offline Sandbox",
        signOutDeveloper: async () => {
          if (!configured) {
            router.push("/login");
            return;
          }
          const { auth } = getFirebaseClient();
          await signOut(auth);
          router.replace("/login");
        },
      })}
    </>
  );
}
