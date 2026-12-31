import { beforeEach, describe, expect, it } from "vitest";
import { DEFAULT_BUNDLE } from "../../sdui/defaultBundle";
import { createDefaultNode, isContainerNode } from "../../sdui/schema";
import {
  collectIconUsages,
  findNodeById,
  getAncestorChain,
  useStudioStore,
} from "../useStudioStore";

describe("useStudioStore mutations, wrap/unwrap, ancestors, and undo/redo", () => {
  beforeEach(() => {
    useStudioStore.getState().initFromWorkspace(DEFAULT_BUNDLE, DEFAULT_BUNDLE, []);
    useStudioStore.getState().selectScreen("tab_home");
  });

  it("changes the Collect header and moves its actions independently of the QR", () => {
    const store = useStudioStore.getState;
    store().selectScreen("tab_collect");
    store().updateNode("collect_header", (node) => ({ ...node, headerTitle: "Receive payment" }));
    store().moveNode("collect_actions", "up");
    const root = store().bundle.screens.tab_collect.root;
    if (!isContainerNode(root)) throw new Error("Expected Collect layers");
    expect(root.children.map((node) => node.id)).toEqual(["collect_header", "collect_actions", "collect_qr"]);
    expect(root.children[0]).toMatchObject({ headerTitle: "Receive payment", part: "header" });
    expect(root.children[2]).toMatchObject({ part: "qr" });
    store().undo();
    expect(store().bundle.screens.tab_collect.root).toMatchObject({
      children: [{ id: "collect_header" }, { id: "collect_qr" }, { id: "collect_actions" }],
    });
  });

  it("adds, duplicates, moves, deletes nodes and supports undo/redo", () => {
    const rootId = useStudioStore.getState().bundle.screens["tab_home"].root.id;
    const customText = createDefaultNode("text", "test1");
    useStudioStore.getState().addNode(rootId, customText);
    expect(findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, customText.id)).not.toBeNull();

    useStudioStore.getState().duplicateNode(customText.id);
    expect(
      findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, `${customText.id}_copy`),
    ).not.toBeNull();

    useStudioStore.getState().moveNode(customText.id, "up");
    useStudioStore.getState().undo();
    useStudioStore.getState().undo();
    expect(
      findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, `${customText.id}_copy`),
    ).toBeNull();

    useStudioStore.getState().redo();
    expect(
      findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, `${customText.id}_copy`),
    ).not.toBeNull();

    useStudioStore.getState().deleteNode(customText.id);
    expect(findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, customText.id)).toBeNull();
  });

  it("wraps, unwraps, renames node IDs, and builds accurate ancestor chains", () => {
    const rootId = useStudioStore.getState().bundle.screens["tab_home"].root.id;
    const leaf = createDefaultNode("text", "wrapme");
    useStudioStore.getState().addNode(rootId, leaf);

    useStudioStore.getState().wrapNode(leaf.id, "card");
    const wrapperId = useStudioStore.getState().selectedNodeId!;
    const wrapped = findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, wrapperId);
    expect(wrapped?.type).toBe("card");
    expect(wrapped && isContainerNode(wrapped) && wrapped.children[0].id).toBe(leaf.id);

    const chain = getAncestorChain(useStudioStore.getState().bundle.screens["tab_home"].root, leaf.id);
    expect(chain.map((n) => n.id)).toEqual([rootId, wrapperId, leaf.id]);

    expect(useStudioStore.getState().renameNodeId(leaf.id, "renamed_leaf")).toBe(true);
    expect(useStudioStore.getState().renameNodeId("renamed_leaf", rootId)).toBe(false);

    useStudioStore.getState().unwrapContainer(wrapperId);
    expect(findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, wrapperId)).toBeNull();
    expect(findNodeById(useStudioStore.getState().bundle.screens["tab_home"].root, "renamed_leaf")).not.toBeNull();
  });

  it("manages workspace view/zoom modes and tracks icon usages", () => {
    useStudioStore.getState().setCanvasViewMode("storyboard");
    useStudioStore.getState().setCanvasZoom(0.75);
    expect(useStudioStore.getState().canvasViewMode).toBe("storyboard");
    expect(useStudioStore.getState().canvasZoom).toBe(0.75);

    const usages = collectIconUsages(DEFAULT_BUNDLE, "ic_qr_code");
    expect(usages.length).toBeGreaterThan(0);
  });
});
