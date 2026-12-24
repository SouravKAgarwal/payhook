import { describe, expect, it } from "vitest";
import { auditPaletteContrast, getContrastRatio, rateContrast } from "../contrastChecker";
import { DEFAULT_BUNDLE } from "../defaultBundle";

describe("WCAG Contrast Checker", () => {
  it("computes standard contrast ratios accurately", () => {
    expect(getContrastRatio("#000000", "#FFFFFF")).toBeCloseTo(21, 2);
    expect(rateContrast(21)).toBe("AAA");
    expect(rateContrast(4.6)).toBe("AA");
    expect(rateContrast(2.1)).toBe("Fail");
  });

  it("confirms all shipped light and dark palette semantic pairs pass", () => {
    const lightFails = auditPaletteContrast(DEFAULT_BUNDLE.theme.lightColors).filter((c) => c.rating === "Fail");
    const darkFails = auditPaletteContrast(DEFAULT_BUNDLE.theme.darkColors).filter((c) => c.rating === "Fail");
    expect(lightFails).toEqual([]);
    expect(darkFails).toEqual([]);
  });
});
