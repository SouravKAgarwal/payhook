import { expect, test } from "vitest";
import { developerName } from "./developerName";

test("developer labels never expose current or historical email addresses", () => {
  expect(developerName(" Asha ")).toBe("Asha");
  expect(developerName("asha@example.test")).toBe("Developer");
  expect(developerName(null)).toBe("Developer");
});
