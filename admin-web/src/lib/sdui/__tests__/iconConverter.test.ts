import { describe, expect, it } from "vitest";
import { parseSvgOrVectorXml, toAndroidVectorXml, toSvgMarkup } from "../iconConverter";
import { SduiVectorIconSchema } from "../schema";

describe("parseSvgOrVectorXml", () => {
  it("converts SVG paths, shapes, transforms and evenodd rules into SduiVectorIcon", () => {
    const svg = `
      <svg viewBox="0 0 32 32" width="24" height="24">
        <circle cx="16" cy="16" r="10" fill="currentColor" />
        <g transform="translate(2 4) rotate(15)">
          <rect x="4" y="4" width="8" height="8" rx="2" fill="#047857" />
          <path d="M1 1 L10 10" stroke="#FFFFFF" stroke-width="2" stroke-linecap="round" fill="none" />
        </g>
      </svg>
    `;
    const icon = parseSvgOrVectorXml(svg, { id: "ic_custom_svg", label: "Custom SVG" });
    expect(SduiVectorIconSchema.safeParse(icon).success).toBe(true);
    expect(icon.viewportWidth).toBe(32);
    expect(icon.paths).toHaveLength(1);
    expect(icon.groups).toHaveLength(1);
    expect(icon.groups?.[0].translateX).toBe(2);
    expect(icon.groups?.[0].rotation).toBe(15);
    expect(icon.groups?.[0].paths).toHaveLength(2);
  });

  it("converts Android <vector> drawable XML into SduiVectorIcon", () => {
    const xml = `
      <vector xmlns:android="http://schemas.android.com/apk/res/android"
          android:width="24dp"
          android:height="24dp"
          android:viewportWidth="24"
          android:viewportHeight="24">
          <group android:name="ring" android:scaleX="0.9" android:scaleY="0.9">
              <path android:fillColor="#047857" android:pathData="M12,2L2,22h20z" />
          </group>
      </vector>
    `;
    const icon = parseSvgOrVectorXml(xml, { id: "ic_android_vec" });
    expect(SduiVectorIconSchema.safeParse(icon).success).toBe(true);
    expect(icon.groups?.[0].name).toBe("ring");
    expect(icon.groups?.[0].scaleX).toBe(0.9);
    expect(icon.groups?.[0].paths?.[0].fillColor?.lightHex).toBe("#047857");

    const exportedSvg = toSvgMarkup(icon);
    expect(exportedSvg).toContain('<svg xmlns="http://www.w3.org/2000/svg"');
    expect(exportedSvg).toContain("scale(0.9 0.9)");

    const exportedXml = toAndroidVectorXml(icon);
    expect(exportedXml).toContain('<vector xmlns:android="http://schemas.android.com/apk/res/android"');
    expect(exportedXml).toContain('android:scaleX="0.9"');
  });

  it("throws descriptive error on invalid input", () => {
    expect(() => parseSvgOrVectorXml("<div>not an icon</div>", { id: "bad" })).toThrow();
  });
});
