import { describe, expect, it } from "vitest";
import { DEFAULT_BUNDLE } from "../defaultBundle";
import { editLayer, layerValue, type ComponentLayer } from "../componentLayers";
import { SduiBundleSchema, type SduiNode } from "../schema";
import { findNodeById, useStudioStore } from "../../state/useStudioStore";

function leaves(layers: ComponentLayer[]): ComponentLayer[] {
  return layers.flatMap(layer => "children" in layer ? leaves(layer.children) : [layer]);
}

describe("editable component layers", () => {
  it.each(Object.entries(DEFAULT_BUNDLE.screens))("round trips the fields of %s", (id, screen) => {
    let texts = 0;
    function edit(node: SduiNode): SduiNode {
      const fields = leaves(node.componentLayers ?? []);
      expect(new Set(fields.map(l => l.path)).size).toBe(fields.length);
      let result = node;
      for (const field of fields) {
        expect(layerValue(node, field.path)).toBeDefined();
        if (field.type !== "text") continue;
        texts++;
        result = editLayer(result, field, "Edited " + field.path);
        expect(layerValue(node, field.path)).not.toBe("Edited " + field.path);
      }
      return "children" in result && "children" in node ? { ...result, children: node.children.map(edit) } : result;
    }
    const bundle = structuredClone(DEFAULT_BUNDLE);
    bundle.screens[id].root = edit(screen.root);
    expect(texts).toBeGreaterThan(0);
    expect(SduiBundleSchema.parse(JSON.parse(JSON.stringify(bundle))).screens[id]).toEqual(bundle.screens[id]);
  });

  it("edits one button label without affecting its icon or sibling and supports undo", () => {
    const get = useStudioStore.getState;
    get().initFromWorkspace(DEFAULT_BUNDLE, DEFAULT_BUNDLE, []);
    get().selectScreen("tab_collect");
    const actions = () => findNodeById(get().bundle.screens.tab_collect.root, "collect_actions")!;
    const before = actions();
    const button = before.componentLayers!.find(l => l.path === "setAmountLabel:button");
    if (!button || !("children" in button)) throw new Error("Missing button");
    const text = button.children.find(l => l.type === "text")!;
    get().selectNode(before.id, text.path);
    get().updateNode(before.id, node => editLayer(node, text, "Choose amount"));
    expect(actions()).toEqual({ ...before, setAmountLabel: "Choose amount" });
    get().undo();
    expect(actions()).toEqual(before);
    get().redo();
    expect(layerValue(actions(), text.path)).toBe("Choose amount");
  });
});
