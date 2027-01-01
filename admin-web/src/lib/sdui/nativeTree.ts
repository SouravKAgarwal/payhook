import catalog from "./nativeCatalog.json";
import type { SduiNode } from "./schema";

export interface Control {
  key: string;
  type: string;
  title: string;
  hint: string;
  children: Control[];
}

// Each helper call owns its subtree. Repeated list items share a single template.
const groups: Record<string, string[][]> = catalog;
function expand(group: string, prefix: string): Control[] {
  const roots: Control[] = [];
  const parents = new Map<string, Control>();
  for (const [id, parent, type, title, hint] of groups[group] ?? []) {
    const key = prefix + id;
    const helper = groups["@" + type];
    const control = { key, type: helper ? "Template" : type, title, hint,
      children: helper ? expand("@" + type, key + "-") : [] };
    parents.set(id, control);
    (parents.get(parent)?.children ?? roots).push(control);
  }
  return roots;
}

export function nativeTree(node: SduiNode, rootScreen?: string): Control[] {
  const prefix = node.id + ":";
  const controls: Control[] = [];
  function section(title: string, children: Control[]) {
    if (children.length) controls.push({ key: prefix + title, type: "Template", title, hint: "", children });
  }
  if (rootScreen) {
    section("Android controls", expand("screen:" + rootScreen, ""));
    if (rootScreen.startsWith("tab_")) section("Shared app shell", expand("shell", ""));
    if (rootScreen.startsWith("onboarding_")) section("Shared onboarding", expand("onboarding", ""));
  }
  let children = expand(node.type, node.type === "permissions_checklist_composite" &&
    rootScreen === "dialog_capture_permissions" ? "" : prefix);
  if (node.type === "button") {
    const variants: Record<string, string> = {
      tonal: "filled_tonal_button", outlined: "outlined_button", text: "text_button",
      destructive: "filled_tonal_button_2", inverse: "button",
    };
    const button = children.find(c => c.key === prefix + (variants[node.variant?.toLowerCase() ?? ""] ?? "button_2"));
    if (button) {
      button.children = children.filter(c => c.type === "Text" ||
        (node.leadingIcon && [prefix + "sdui_icon", prefix + "spacer"].includes(c.key)) ||
        (node.trailingIcon && [prefix + "sdui_icon_2", prefix + "spacer_2"].includes(c.key)));
      children = [button];
    }
  }
  if ("part" in node || node.type === "transaction_feed_composite" ||
      node.type === "devices_composite" || node.type === "qr_collector_composite") {
    for (const group of Object.keys(groups)) {
      if (group.startsWith(node.type + ":") && (!node.part || node.part === "all" || group === node.type + ":" + node.part)) {
        children.push(...expand(group, prefix));
      }
    }
  }
  if (node.type === "onboarding_step_composite") {
    children.push(...expand(node.type + ":" + node.stepType, prefix).filter(c =>
      !node.choice || !c.title.endsWith(" option") || c.title.toLowerCase().startsWith(node.choice)));
    if (node.stepType === "permissions") children.push(...expand("permissions_checklist_composite", prefix));
  }
  section("Android layout", children);
  return controls;
}

export function findControl(controls: Control[], key: string): Control | undefined {
  for (const control of controls) {
    if (control.key === key) return control;
    const nested = findControl(control.children, key);
    if (nested) return nested;
  }
}
