import { expect, it, vi } from "vitest";
import { update } from "firebase/database";
import { DEFAULT_BUNDLE } from "../sdui/defaultBundle";
import { publishBundle, SDUI_DRAFT_PATH, SDUI_HISTORY_PATH, SDUI_PUBLISHED_PATH } from "./sduiStore";

vi.mock("./client", () => ({ getFirebaseClient: () => ({ db: {} }) }));
vi.mock("firebase/database", () => ({
  ref: () => "root",
  update: vi.fn(),
}));

it("publishes history, draft and the next live version in one write", async () => {
  const previous = { ...DEFAULT_BUNDLE, bundleVersion: 5 };
  const next = await publishBundle(DEFAULT_BUNDLE, "editor", "New theme", previous);

  expect(next.bundleVersion).toBe(6);
  expect(update).toHaveBeenCalledTimes(1);
  expect(update).toHaveBeenCalledWith("root", {
    [SDUI_PUBLISHED_PATH]: next,
    [SDUI_DRAFT_PATH]: next,
    [`${SDUI_HISTORY_PATH}/v_5`]: expect.objectContaining({ version: 5, bundle: previous }),
  });
});

it("propagates a rejected publish without retrying a stale workspace", async () => {
  vi.mocked(update).mockClear().mockRejectedValueOnce(new Error("stale version"));
  await expect(publishBundle(DEFAULT_BUNDLE, "editor", "", DEFAULT_BUNDLE)).rejects.toThrow("stale version");
  expect(update).toHaveBeenCalledTimes(1);
});
