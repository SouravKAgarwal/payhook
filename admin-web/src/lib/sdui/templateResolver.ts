import { lookupRaw, type SduiBindingContext } from "./conditionEvaluator";

const PLACEHOLDER_REGEX = /\{\{\s*([A-Za-z0-9_.-]+)\s*\}\}/g;
const STRING_REF_PREFIX = "@str:";

export function parseStringRefKey(rawTemplate: string | null | undefined): string | null {
  if (!rawTemplate || !rawTemplate.startsWith(STRING_REF_PREFIX)) return null;
  const trimmed = rawTemplate.slice(STRING_REF_PREFIX.length).trim();
  return trimmed.length > 0 ? trimmed : null;
}

export function toStringRef(key: string): string {
  return `${STRING_REF_PREFIX}${key.trim()}`;
}

export function resolveTemplate(
  rawTemplate: string,
  bundleStrings: Record<string, string>,
  ctx: SduiBindingContext,
): string {
  const strKey = parseStringRefKey(rawTemplate);
  const unreferenced = strKey ? (bundleStrings[strKey] ?? strKey) : rawTemplate;

  if (!unreferenced.includes("{{")) return unreferenced;

  return unreferenced.replace(PLACEHOLDER_REGEX, (_, tokenKey: string) => {
    const fromCtx = lookupRaw(ctx, tokenKey);
    if (fromCtx.length > 0) return fromCtx;
    return bundleStrings[tokenKey] ?? "";
  });
}
