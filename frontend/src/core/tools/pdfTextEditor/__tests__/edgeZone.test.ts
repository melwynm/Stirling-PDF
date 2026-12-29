import { describe, expect, it } from "vitest";
import { edgeZoneAt } from "@app/tools/pdfTextEditor/util/edgeZone";

const box = (width: number, height: number) => ({
  left: 100,
  right: 100 + width,
  top: 50,
  bottom: 50 + height,
});

describe("edgeZoneAt", () => {
  it("leaves the middle of a line drawn small to the caret", () => {
    // 12pt text on an A4 page fitted to a phone.
    const line = box(60, 10);
    expect(edgeZoneAt(line, 130, 55, true)).toBeNull();
    expect(edgeZoneAt(line, 130, 51, true)).toBe("move");
    expect(edgeZoneAt(line, 158, 55, true)).toBe("resize");
  });

  it("keeps the full band on a box with room for it", () => {
    const paragraph = box(300, 80);
    expect(edgeZoneAt(paragraph, 200, 57, true)).toBe("move");
    expect(edgeZoneAt(paragraph, 200, 58, true)).toBeNull();
    expect(edgeZoneAt(paragraph, 394, 90, true)).toBe("resize");
    expect(edgeZoneAt(paragraph, 394, 90, false)).toBe("move");
  });
});
