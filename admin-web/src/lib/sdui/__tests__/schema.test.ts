import { describe, expect, it } from "vitest";
import { createSimulatorState } from "../bindingsCatalog";
import { evaluateCondition, isNodeVisible } from "../conditionEvaluator";
import { DEFAULT_BUNDLE } from "../defaultBundle";
import { toCssColor, toHex6ForInput } from "../colorUtils";
import { SCREEN_IDS, SduiActionSchema, SduiBundleSchema } from "../schema";
import { parseStringRefKey, resolveTemplate, toStringRef } from "../templateResolver";

describe("SDUI Schema & Runtime Logic", () => {
  it("validates bundled default_bundle.json across all 19 screens and icons", () => {
    const parsed = SduiBundleSchema.safeParse(DEFAULT_BUNDLE);
    expect(parsed.success).toBe(true);
    for (const id of SCREEN_IDS) {
      expect(DEFAULT_BUNDLE.screens[id]).toBeDefined();
    }
    expect(Object.keys(DEFAULT_BUNDLE.icons).length).toBeGreaterThanOrEqual(40);
  });

  it("round-trips the editable payment layers and navigation through the publish schema", () => {
    const parsed = SduiBundleSchema.parse(JSON.parse(JSON.stringify(DEFAULT_BUNDLE)));
    const welcome = parsed.screens.onboarding_role.root;
    if (welcome.type !== "column") throw new Error("Missing welcome layers");
    expect(welcome.children.map((node) => "choice" in node ? node.choice : node.type)).toEqual(["card", "admin", "team"]);
    expect(parsed.navigation.topBar.homeOnly).toBe(true);
    expect(parsed.navigation.bottomNav.tabs.filter((tab) => tab.raised).map((tab) => tab.id)).toEqual(["nav_collect"]);
    for (const [screen, parts] of Object.entries({
      tab_activity: ["header", "list"],
      tab_collect: ["header", "qr", "actions"],
      tab_devices: ["header", "current", "team", "store"],
    })) {
      const root = parsed.screens[screen].root;
      if (root.type !== "column") throw new Error(screen);
      expect(root.children.map((child) => "part" in child && child.part)).toEqual(parts);
      expect(new Set(root.children.map((child) => child.id)).size).toBe(parts.length);
    }
  });

  it("rejects unsafe open_url actions", () => {
    expect(SduiActionSchema.safeParse({ type: "open_url", url: "javascript:alert(1)" }).success).toBe(false);
    expect(SduiActionSchema.safeParse({ type: "open_url", url: "http://example.com" }).success).toBe(false);
    expect(SduiActionSchema.safeParse({ type: "open_url", url: "https://codily.in/docs" }).success).toBe(true);
  });

  it("evaluates conditions and role visibility accurately", () => {
    const adminCtx = createSimulatorState("admin_healthy");
    const viewerCtx = createSimulatorState("team_viewer");

    expect(isNodeVisible(["ADMIN", "STANDALONE"], null, adminCtx)).toBe(true);
    expect(isNodeVisible(["ADMIN", "STANDALONE"], null, viewerCtx)).toBe(false);
    expect(
      evaluateCondition(
        {
          type: "and",
          conditions: [
            { type: "eq", key: "capabilities.canListen", value: "true" },
            { type: "not", condition: { type: "is_blank", key: "tx.utrRaw" } },
          ],
        },
        adminCtx,
      ),
    ).toBe(true);
  });

  it("resolves @str overrides, extracts clean string names, and strips @str fallback", () => {
    const ctx = createSimulatorState("admin_healthy");
    expect(parseStringRefKey("@str:hero_banner")).toBe("hero_banner");
    expect(parseStringRefKey("plain text")).toBeNull();
    expect(toStringRef("app_name")).toBe("@str:app_name");

    const out = resolveTemplate("@str:hero_banner", { hero_banner: "Today: {{home.todayTotalFormatted}}" }, ctx);
    expect(out).toBe("Today: ₹18,450.00");

    expect(resolveTemplate("@str:app_name", {}, ctx)).toBe("app_name");
  });

  it("converts Android #AARRGGBB hex colors to CSS and 6-digit color inputs accurately", () => {
    expect(toHex6ForInput("#FF000000")).toBe("#000000");
    expect(toHex6ForInput("#8010B981")).toBe("#10B981");
    expect(toCssColor("#FF000000")).toBe("#000000");
    expect(toCssColor("#80000000")).toBe("rgba(0, 0, 0, 0.50)");
    expect(toCssColor("#047857", 0.5)).toBe("rgba(4, 120, 87, 0.50)");
  });
});
