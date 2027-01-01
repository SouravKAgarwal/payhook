import type { SduiNode } from "./schema";

// Paths link editable layers to the same fields used by Compose and the simulator.
export type ComponentLayer =
  | { type: "text" | "icon" | "action"; path: string; label: string }
  | { type: "button" | "group"; path: string; label: string; children: ComponentLayer[] };

const parts: Record<string, Record<string, string>> = {
  transaction_feed_composite: {
    header: "title searchPlaceholder searchIcon clearIcon filterIcon",
    list: "rowIcon emptyIcon emptyTitle emptyBody filteredEmptyTitle filteredEmptyBody",
  },
  qr_collector_composite: {
    header: "headerTitle headerSubtitle editButtonLabel editIcon setupTitle setupDesc manualSetupLabel scanQrLabel scanIcon uploadQrLabel uploadIcon",
    qr: "emptyQrIcon",
    actions: "setAmountLabel amountIcon shareQrLabel shareIcon disclaimerText",
  },
  devices_composite: {
    header: "headerTitle pairButtonLabel pairIcon",
    current: "thisDeviceSectionTitle authorizedDevicesTitle deviceIcon moreIcon",
    team: "emptyDevicesText deviceIcon moreIcon deleteIcon",
    store: "ownerSignedOutTitle ownerSignedOutDesc manageStoreLabel manageConnectionLabel ownerActionConnectLabel ownerActionSignOutLabel disconnectStoreLabel autoPublishLabel autoPublishDesc clearFeedLabel clearFeedDesc cloudIcon deleteIcon",
  },
};

const controls: Record<string, string> = {
  actionLabel: "onAction", seeAllText: "seeAllIcon", editButtonLabel: "editIcon",
  scanQrLabel: "scanIcon", uploadQrLabel: "uploadIcon", setAmountLabel: "amountIcon",
  shareQrLabel: "shareIcon", pairButtonLabel: "pairIcon", unlockPinButtonText: "pinIcon",
  adminCardTitle: "adminCardDesc adminCardIcon", teamCardTitle: "teamCardDesc teamCardIcon",
  clearFeedLabel: "clearFeedDesc deleteIcon", autoPublishLabel: "autoPublishDesc",
  secondaryButtonText: "qrScannerIcon",
};

const names: Record<string, string> = {
  tiles: "Quick action", options: "Option", presets: "Preset", staticOptions: "Chip", items: "Permission",
};

function title(key: string) {
  return key.replace(/([a-z])([A-Z])/g, "$1 $2").replace(/^./, c => c.toUpperCase());
}

function fields(record: Record<string, unknown>, prefix: string, allowed?: string[]): ComponentLayer[] {
  const layers: ComponentLayer[] = [];
  const used = new Set<string>();
  const keys = allowed ?? Object.keys(record);
  const field = (key: string, label = title(key)): ComponentLayer[] => {
    const value = record[key];
    if (value == null || !keys.includes(key) || used.has(key)) return [];
    used.add(key);
    const path = prefix + key;
    if (/^(onClick|onAction|onTrailingClick)$/.test(key)) return [{ type: "action", path, label }];
    if (/^(icon|.*Icon)$/.test(key) && typeof value === "object") return [{ type: "icon", path, label }];
    if (typeof value === "string" && /^(text|label|title|subtitle|body|value|description|placeholder|contentDescription|.*(Title|Subtitle|Label|Text|Desc|Body|Placeholder|Note))$/.test(key)) {
      if (key === "value" && prefix) return []; // option values are identifiers
      return [{ type: "text", path, label }];
    }
    return [];
  };
  for (const key of keys) {
    if (!(key in controls || /ButtonText$|Label$/.test(key)) || record[key] == null) continue;
    const children = [...field(key, "Text"), ...(controls[key] ?? "").split(" ").flatMap(k => field(k))];
    if (children.length) layers.push({ type: "button", path: prefix + key + ":button",
      label: title(key.replace(/(Button)?(Title|Label|Text)$/, "")) + " button", children });
  }
  const content: ComponentLayer[] = [];
  for (const key of keys) {
    const value = record[key];
    if (names[key] && Array.isArray(value)) {
      value.forEach((item, index) => {
        const path = key + "." + index;
        const children = fields(item, path + ".");
        if (children.length) content.push({ type: key === "items" ? "group" : "button",
          path, label: names[key] + " " + (index + 1), children });
      });
    } else content.push(...field(key));
  }
  return [...content, ...layers];
}

export function componentLayers(node: SduiNode): ComponentLayer[] {
  let keys = "part" in node && node.part ? parts[node.type]?.[node.part]?.split(" ") : undefined;
  if (node.type === "onboarding_step_composite") {
    if (node.stepType === "role") {
      keys = [
        ...(!node.choice ? ["title", "subtitle"] : []),
        ...(["admin", "team"].filter(role => !node.choice || node.choice === role)
          .flatMap(role => ["Title", "Desc", "Icon"].map(suffix => role + "Card" + suffix))),
        "chevronIcon",
      ];
    } else keys = ["title", "subtitle", "primaryButtonText", "secondaryButtonText", "qrScannerIcon", "footerNote"];
  }
  return fields({ ...node }, "", keys);
}

export function withLayers(node: SduiNode): SduiNode {
  const layers = componentLayers(node);
  return { ...node, componentLayers: layers.length ? layers : undefined };
}

export function layerValue(node: SduiNode, path: string): unknown {
  return path.split(".").reduce<unknown>((value, key) => (value as Record<string, unknown>)[key], node);
}

export function editLayer(node: SduiNode, layer: ComponentLayer, value: unknown): SduiNode {
  if ("children" in layer) return node;
  const copy = structuredClone(node);
  const keys = layer.path.split(".");
  const key = keys.pop()!;
  const target = keys.length ? layerValue(copy, keys.join(".")) : copy;
  (target as Record<string, unknown>)[key] = value;
  return withLayers(copy);
}
