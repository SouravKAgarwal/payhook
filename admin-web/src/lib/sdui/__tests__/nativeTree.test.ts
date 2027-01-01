import { describe, expect, it } from "vitest";
import { DEFAULT_BUNDLE } from "../defaultBundle";
import { findControl, nativeTree, type Control } from "../nativeTree";
import { SduiBundleSchema, type SduiNode } from "../schema";
import { findNodeById, useStudioStore } from "../../state/useStudioStore";

function flatten(tree: Control[]): Control[] {
  return tree.flatMap(c => [...(c.type === "Template" ? [] : [c]), ...flatten(c.children)]);
}

describe("Android controls", () => {
  it.each(Object.entries(DEFAULT_BUNDLE.screens))("addresses the native controls of %s", (id, screen) => {
    function walk(node: SduiNode): Control[] {
      const controls = nativeTree(node, node === screen.root ? id : undefined);
      return [...flatten(controls), ...("children" in node ? node.children.flatMap(walk) : [])];
    }
    const controls = walk(screen.root);
    expect(controls.some(c => c.type === "Text")).toBe(true);
    const keys = controls.map(c => c.key);
    expect(keys.filter((key, index) => keys.indexOf(key) !== index)).toEqual([]);
    const nativeLayers = Object.fromEntries(keys.map(key => [key, { style: { marginTopDp: 2 } }]));
    const published = SduiBundleSchema.parse({ ...DEFAULT_BUNDLE, nativeLayers });
    expect(Object.keys(published.nativeLayers ?? {})).toHaveLength(keys.length);
  });

  it("edits the amount in the list template without changing the header or sender", () => {
    const get = useStudioStore.getState;
    get().initFromWorkspace(DEFAULT_BUNDLE, DEFAULT_BUNDLE, []);
    get().selectScreen("tab_activity");
    const root = get().bundle.screens.tab_activity.root;
    const list = nativeTree(findNodeById(root, "activity_list")!);
    const key = "activity_list:list_activity_transaction_card-amount_text";
    expect(findControl(list, key)?.title).toBe("Amount");
    expect(findControl(nativeTree(findNodeById(root, "activity_header")!), key)).toBeUndefined();
    const spec = { text: "Paid {value}", fontSizeSp: 19, style: { marginTopDp: 5 } };
    get().updateNativeLayer(key, spec);
    expect(SduiBundleSchema.parse(get().bundle).nativeLayers).toMatchObject({ [key]: spec });
    expect(Object.keys(get().bundle.nativeLayers!)).toEqual([key]);
    get().undo();
    expect(get().bundle.nativeLayers).toBeUndefined();
    get().redo();
    get().duplicateNode("activity_list");
    const copy = key.replace("activity_list:", "activity_list_copy:");
    expect(get().bundle.nativeLayers?.[copy]).toEqual(spec);
    get().deleteNode("activity_list_copy");
    expect(get().bundle.nativeLayers?.[copy]).toBeUndefined();
    get().updateNativeLayer(key, { text: "Fixed amount" });
    expect(SduiBundleSchema.safeParse(get().bundle).success).toBe(false);
    get().updateNativeLayer(key, null);
    expect(get().bundle.nativeLayers).toBeUndefined();
  });
});
