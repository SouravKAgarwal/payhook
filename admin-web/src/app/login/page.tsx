"use client";

import React, { useState } from "react";
import { useRouter } from "next/navigation";
import { GoogleAuthProvider, signInWithEmailAndPassword, signInWithPopup, signOut } from "firebase/auth";
import { ArrowRight, KeyRound, Layers, Palette, Shapes, ShieldAlert, ShieldCheck, Terminal } from "lucide-react";
import { getFirebaseClient, isFirebaseConfigured } from "@/lib/firebase/client";
import { verifyDeveloperAccess } from "@/lib/firebase/sduiStore";

export default function LoginPage() {
  const router = useRouter();
  const configured = isFirebaseConfigured();
  const [email, setEmail] = useState("");
  const [password, setPassword] = useState("");
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState<string | null>(null);
  const [unauthorizedUid, setUnauthorizedUid] = useState<string | null>(null);

  const completeSignIn = async (uid: string) => {
    const { auth } = getFirebaseClient();
    const user = auth.currentUser;
    if (!user) return;
    const allowed = await verifyDeveloperAccess(user);
    if (allowed) {
      router.replace("/studio");
    } else {
      setUnauthorizedUid(uid);
      await signOut(auth);
      setError("Signed in, but this account is not listed under app_config/developer_admins.");
    }
  };

  const handleEmailSignIn = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setUnauthorizedUid(null);
    setLoading(true);
    try {
      const { auth } = getFirebaseClient();
      const cred = await signInWithEmailAndPassword(auth, email.trim(), password);
      await completeSignIn(cred.user.uid);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Failed to sign in.");
    } finally {
      setLoading(false);
    }
  };

  const handleGoogleSignIn = async () => {
    setError(null);
    setUnauthorizedUid(null);
    setLoading(true);
    try {
      const { auth } = getFirebaseClient();
      const cred = await signInWithPopup(auth, new GoogleAuthProvider());
      await completeSignIn(cred.user.uid);
    } catch (err) {
      setError(err instanceof Error ? err.message : "Google sign-in failed.");
    } finally {
      setLoading(false);
    }
  };

  return (
    <main className="studio-dot-grid grid min-h-screen lg:grid-cols-2">
      {/* Left Showcase Panel (Vercel / Linear split) */}
      <section className="hidden flex-col justify-between border-r border-white/[0.07] bg-[#0b0b0e]/90 p-10 lg:flex">
        <div className="flex items-center gap-2.5">
          <div className="flex h-8 w-8 items-center justify-center rounded-lg bg-emerald-500/20 text-sm font-bold text-emerald-400 ring-1 ring-emerald-500/40">
            P
          </div>
          <span className="text-sm font-semibold text-zinc-100">PayHook SDUI Studio</span>
        </div>

        <div className="max-w-md space-y-6">
          <div className="inline-flex items-center gap-1.5 rounded-full border border-emerald-500/30 bg-emerald-500/10 px-3 py-1 text-[11px] font-medium text-emerald-300">
            <ShieldCheck className="h-3.5 w-3.5" />
            Global App-Developer Control Plane
          </div>
          <h2 className="text-3xl font-bold tracking-tight text-zinc-50">
            Design, preview &amp; ship native Compose UI over-the-air.
          </h2>
          <p className="text-sm leading-relaxed text-zinc-400">
            Customize all 19 PayHook screens, 48 light/dark theme tokens, navigation chrome, and custom SVG/XML vector icons from a single real-time workbench.
          </p>

          <div className="grid grid-cols-3 gap-3 pt-2 text-xs">
            <div className="rounded-xl border border-white/[0.07] bg-[#141418] p-3">
              <Layers className="mb-2 h-4 w-4 text-emerald-400" />
              <div className="font-semibold text-zinc-100">19 Screens</div>
              <div className="text-[11px] text-zinc-500">Tabs, sheets &amp; dialogs</div>
            </div>
            <div className="rounded-xl border border-white/[0.07] bg-[#141418] p-3">
              <Shapes className="mb-2 h-4 w-4 text-emerald-400" />
              <div className="font-semibold text-zinc-100">Vector Studio</div>
              <div className="text-[11px] text-zinc-500">SVG &amp; Android XML</div>
            </div>
            <div className="rounded-xl border border-white/[0.07] bg-[#141418] p-3">
              <Palette className="mb-2 h-4 w-4 text-emerald-400" />
              <div className="font-semibold text-zinc-100">WCAG Tokens</div>
              <div className="text-[11px] text-zinc-500">Light &amp; dark live audit</div>
            </div>
          </div>
        </div>

        <div className="studio-mono text-[11px] text-zinc-500">
          RTDB Target: app_config/sdui/published • schemaVersion=1
        </div>
      </section>

      {/* Right Sign-In Card */}
      <section className="flex items-center justify-center p-6">
        <div className="w-full max-w-md space-y-6 rounded-2xl border border-white/[0.1] bg-[#111115] p-7 shadow-[0_24px_80px_rgba(0,0,0,0.85)]">
          <div className="space-y-1">
            <h1 className="text-lg font-bold text-zinc-50">Developer Sign In</h1>
            <p className="text-xs text-zinc-400">Authenticate to publish global UI updates to PayHook</p>
          </div>

          {!configured ? (
            <div className="space-y-4 rounded-xl border border-amber-500/30 bg-amber-500/[0.07] p-4 text-xs text-amber-100">
              <div className="flex items-start gap-2.5">
                <Terminal className="mt-0.5 h-4 w-4 shrink-0 text-amber-400" />
                <div className="space-y-1.5">
                  <p className="font-semibold">Firebase Web Config Not Found in .env.local</p>
                  <p className="text-amber-200/80">
                    Copy <code className="studio-mono text-amber-300">.env.example</code> to{" "}
                    <code className="studio-mono text-amber-300">.env.local</code> with your Firebase Web App credentials for live RTDB draft &amp; publish sync.
                  </p>
                </div>
              </div>
              <button
                type="button"
                onClick={() => router.push("/studio")}
                className="flex w-full items-center justify-center gap-2 rounded-lg bg-emerald-600 px-4 py-2.5 text-sm font-semibold text-white shadow-[0_0_20px_rgba(16,185,129,0.28)] transition hover:bg-emerald-500"
              >
                <span>Open Offline Sandbox Studio</span>
                <ArrowRight className="h-4 w-4" />
              </button>
            </div>
          ) : (
            <form onSubmit={handleEmailSignIn} className="space-y-4">
              <div className="space-y-1.5">
                <label className="text-xs font-medium text-zinc-300">Developer Email</label>
                <input
                  type="email"
                  required
                  value={email}
                  onChange={(e) => setEmail(e.target.value)}
                  placeholder="developer@codily.com"
                  className="w-full rounded-lg border border-white/[0.1] bg-[#09090b] px-3 py-2 text-sm text-zinc-100 outline-none focus:border-emerald-500/60"
                />
              </div>

              <div className="space-y-1.5">
                <label className="text-xs font-medium text-zinc-300">Password</label>
                <input
                  type="password"
                  required
                  value={password}
                  onChange={(e) => setPassword(e.target.value)}
                  placeholder="••••••••••••"
                  className="w-full rounded-lg border border-white/[0.1] bg-[#09090b] px-3 py-2 text-sm text-zinc-100 outline-none focus:border-emerald-500/60"
                />
              </div>

              {error && (
                <div className="space-y-2 rounded-xl border border-red-500/35 bg-red-500/10 p-3 text-xs text-red-200">
                  <div className="flex items-start gap-2">
                    <ShieldAlert className="mt-0.5 h-4 w-4 shrink-0 text-red-400" />
                    <span>{error}</span>
                  </div>
                  {unauthorizedUid && (
                    <div className="studio-mono rounded bg-black/50 p-2 text-[11px] text-zinc-200">
                      npm run seed:dev-admin -- --uid {unauthorizedUid}
                    </div>
                  )}
                </div>
              )}

              <button
                type="submit"
                disabled={loading}
                className="flex w-full items-center justify-center gap-2 rounded-lg bg-emerald-600 px-4 py-2.5 text-sm font-semibold text-white shadow-[0_0_20px_rgba(16,185,129,0.28)] transition hover:bg-emerald-500 disabled:opacity-50"
              >
                <KeyRound className="h-4 w-4" />
                {loading ? "Verifying Developer Access..." : "Sign In"}
              </button>

              <button
                type="button"
                disabled={loading}
                onClick={handleGoogleSignIn}
                className="w-full rounded-lg border border-white/[0.1] bg-[#18181d] px-4 py-2.5 text-sm font-medium text-zinc-200 transition hover:border-white/[0.2] hover:bg-[#202027] disabled:opacity-50"
              >
                Continue with Google
              </button>
            </form>
          )}
        </div>
      </section>
    </main>
  );
}
