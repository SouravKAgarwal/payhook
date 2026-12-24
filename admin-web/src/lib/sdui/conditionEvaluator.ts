import type { SduiCondition } from "./schema";

export interface SduiBindingContext {
  role: string;
  flags: Record<string, boolean>;
  strings: Record<string, string>;
  numbers: Record<string, number>;
}

export function lookupRaw(ctx: SduiBindingContext, key: string): string {
  if (key in ctx.strings) return ctx.strings[key] ?? "";
  if (key in ctx.flags) return String(ctx.flags[key]);
  if (key in ctx.numbers) {
    const n = ctx.numbers[key];
    return Number.isInteger(n) ? String(Math.trunc(n)) : String(n);
  }
  return "";
}

export function lookupNumber(ctx: SduiBindingContext, key: string): number | null {
  if (key in ctx.numbers) return ctx.numbers[key];
  if (key in ctx.strings) {
    const parsed = Number(ctx.strings[key]);
    return Number.isFinite(parsed) ? parsed : null;
  }
  if (key in ctx.flags) return ctx.flags[key] ? 1 : 0;
  return null;
}

export function evaluateCondition(condition: SduiCondition | null | undefined, ctx: SduiBindingContext): boolean {
  if (!condition) return true;
  switch (condition.type) {
    case "always":
      return true;
    case "eq":
      return lookupRaw(ctx, condition.key).toLowerCase() === condition.value.toLowerCase();
    case "neq":
      return lookupRaw(ctx, condition.key).toLowerCase() !== condition.value.toLowerCase();
    case "in": {
      const actual = lookupRaw(ctx, condition.key).toLowerCase();
      return condition.values.some((v) => v.toLowerCase() === actual);
    }
    case "gt":
      return (lookupNumber(ctx, condition.key) ?? 0) > condition.threshold;
    case "lt":
      return (lookupNumber(ctx, condition.key) ?? 0) < condition.threshold;
    case "is_blank":
      return lookupRaw(ctx, condition.key).trim().length === 0;
    case "is_not_blank":
      return lookupRaw(ctx, condition.key).trim().length > 0;
    case "and":
      return condition.conditions.every((c) => evaluateCondition(c, ctx));
    case "or":
      return condition.conditions.some((c) => evaluateCondition(c, ctx));
    case "not":
      return !evaluateCondition(condition.condition, ctx);
  }
}

export function isNodeVisible(
  roleVisibility: string[] | null | undefined,
  visibleIf: SduiCondition | null | undefined,
  ctx: SduiBindingContext,
): boolean {
  if (roleVisibility && roleVisibility.length > 0) {
    const match = roleVisibility.some((r) => r.toLowerCase() === ctx.role.toLowerCase());
    if (!match) return false;
  }
  return evaluateCondition(visibleIf, ctx);
}
