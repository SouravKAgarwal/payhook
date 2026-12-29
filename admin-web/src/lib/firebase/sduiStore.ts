import type { User } from "firebase/auth";
import { get, limitToLast, orderByChild, query, ref, set, update } from "firebase/database";
import { getFirebaseClient } from "./client";
import { SduiBundleSchema, type SduiBundle } from "../sdui/schema";

export const SDUI_PUBLISHED_PATH = "app_config/sdui/published";
export const SDUI_DRAFT_PATH = "app_config/sdui/draft";
export const SDUI_HISTORY_PATH = "app_config/sdui/history";
export const DEVELOPER_ADMINS_PATH = "app_config/developer_admins";

export interface SduiBundleHistoryEntry {
  version: number;
  publishedAt: number;
  publishedBy: string;
  releaseNote: string;
  bundle: SduiBundle;
}

function stripUndefined<T>(value: T): T {
  if (Array.isArray(value)) {
    return value.map((item) => stripUndefined(item)) as unknown as T;
  }
  if (value !== null && typeof value === "object") {
    const out: Record<string, unknown> = {};
    for (const [k, v] of Object.entries(value as Record<string, unknown>)) {
      if (v !== undefined) {
        out[k] = stripUndefined(v);
      }
    }
    return out as T;
  }
  return value;
}

export async function verifyDeveloperAccess(user: User): Promise<boolean> {
  if (user.isAnonymous) return false;
  const token = await user.getIdTokenResult(true);
  if (token.claims.appDeveloper === true) {
    return true;
  }
  const { db } = getFirebaseClient();
  const snap = await get(ref(db, `${DEVELOPER_ADMINS_PATH}/${user.uid}`));
  return snap.val() === true;
}

export async function loadStudioWorkspace(): Promise<{
  published: SduiBundle | null;
  draft: SduiBundle | null;
  history: SduiBundleHistoryEntry[];
}> {
  const { db } = getFirebaseClient();
  const [pubSnap, draftSnap, histSnap] = await Promise.all([
    get(ref(db, SDUI_PUBLISHED_PATH)),
    get(ref(db, SDUI_DRAFT_PATH)),
    get(query(ref(db, SDUI_HISTORY_PATH), orderByChild("publishedAt"), limitToLast(20))),
  ]);

  const parsedPub = pubSnap.exists() ? SduiBundleSchema.safeParse(pubSnap.val()) : null;
  const parsedDraft = draftSnap.exists() ? SduiBundleSchema.safeParse(draftSnap.val()) : null;

  const history: SduiBundleHistoryEntry[] = [];
  if (histSnap.exists()) {
    const rawMap = histSnap.val() as Record<string, unknown>;
    for (const item of Object.values(rawMap)) {
      if (item && typeof item === "object") {
        const rec = item as Record<string, unknown>;
        const bundleCandidate = rec.bundle ? SduiBundleSchema.safeParse(rec.bundle) : SduiBundleSchema.safeParse(rec);
        if (bundleCandidate.success) {
          history.push({
            version: Number(rec.version ?? bundleCandidate.data.bundleVersion),
            publishedAt: Number(rec.publishedAt ?? bundleCandidate.data.publishedAt),
            publishedBy: String(rec.publishedBy ?? bundleCandidate.data.publishedBy ?? "developer"),
            releaseNote: String(rec.releaseNote ?? bundleCandidate.data.releaseNote ?? ""),
            bundle: bundleCandidate.data,
          });
        }
      }
    }
  }
  history.sort((a, b) => b.version - a.version || b.publishedAt - a.publishedAt);

  return {
    published: parsedPub?.success ? parsedPub.data : null,
    draft: parsedDraft?.success ? parsedDraft.data : null,
    history,
  };
}

export async function saveDraftBundle(bundle: SduiBundle, updatedBy: string): Promise<SduiBundle> {
  const validated = SduiBundleSchema.parse({
    ...bundle,
    publishedBy: updatedBy || bundle.publishedBy,
  });
  const { db } = getFirebaseClient();
  await set(ref(db, SDUI_DRAFT_PATH), stripUndefined(validated));
  return validated;
}

export async function publishBundle(
  bundle: SduiBundle,
  publishedBy: string,
  releaseNote: string,
  previousPublished: SduiBundle | null,
): Promise<SduiBundle> {
  const nextVersion = previousPublished ? previousPublished.bundleVersion + 1 : bundle.bundleVersion + 1;
  const now = Date.now();
  const nextBundle = SduiBundleSchema.parse({
    ...bundle,
    bundleVersion: nextVersion,
    publishedAt: now,
    publishedBy: publishedBy || "developer",
    releaseNote: releaseNote.trim() || `Published v${nextVersion}`,
  });

  const { db } = getFirebaseClient();
  const cleanPayload = stripUndefined(nextBundle);

  const changes: Record<string, unknown> = {
    [SDUI_PUBLISHED_PATH]: cleanPayload,
    [SDUI_DRAFT_PATH]: cleanPayload,
  };
  if (previousPublished) {
    changes[`${SDUI_HISTORY_PATH}/v_${previousPublished.bundleVersion}`] = stripUndefined({
      version: previousPublished.bundleVersion,
      publishedAt: previousPublished.publishedAt || now - 1000,
      publishedBy: previousPublished.publishedBy,
      releaseNote: previousPublished.releaseNote,
      bundle: previousPublished,
    });
  }
  // The published version rule rejects stale writers and rolls back the whole update.
  await update(ref(db), changes);

  return nextBundle;
}
