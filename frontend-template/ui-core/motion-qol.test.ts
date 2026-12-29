import { describe, expect, it } from "vitest";
import {
  computeRollingDigits,
  edgeBumpOffset,
  parseMotionMode,
  resolveEffectiveMotionMode,
  scaledShakeKeyframesPx,
  shouldTriggerEmptyBackspace,
  triggerWebHaptic,
} from "./src/motion-qol";

describe("motion-qol primitives", () => {
  it("parses motion modes with full default and clamps on OS reduced motion", () => {
    expect(parseMotionMode(undefined)).toBe("full");
    expect(parseMotionMode("subtle")).toBe("subtle");
    expect(parseMotionMode("calm")).toBe("subtle");
    expect(parseMotionMode("reduced")).toBe("reduced");
    expect(parseMotionMode("off")).toBe("reduced");
    expect(resolveEffectiveMotionMode("full", true)).toBe("reduced");
    expect(resolveEffectiveMotionMode("subtle", false)).toBe("subtle");
  });

  it("scales shake keyframes and edge bumps cleanly", () => {
    expect(scaledShakeKeyframesPx("full")).toEqual([-9, 7.5, -5, 2.5, 0]);
    expect(scaledShakeKeyframesPx("subtle")).toEqual([-4.95, 4.13, -2.75, 1.38, 0]);
    expect(scaledShakeKeyframesPx("reduced")).toEqual([0, 0, 0, 0, 0]);

    expect(edgeBumpOffset("left", "full")).toEqual({ x: -5, y: 0 });
    expect(edgeBumpOffset("down", "subtle")).toEqual({ x: 0, y: 2.75 });
    expect(edgeBumpOffset("up", "reduced")).toEqual({ x: 0, y: 0 });
  });

  it("detects empty backspace and computes rolling digit directions", () => {
    expect(shouldTriggerEmptyBackspace("Backspace", "")).toBe(true);
    expect(shouldTriggerEmptyBackspace("Delete", "")).toBe(true);
    expect(shouldTriggerEmptyBackspace("Backspace", "a")).toBe(false);
    expect(shouldTriggerEmptyBackspace("Enter", "")).toBe(false);

    expect(computeRollingDigits("12", "15")).toEqual([
      { char: "1", direction: 0 },
      { char: "5", direction: 1 },
    ]);
    expect(computeRollingDigits("29", "24")).toEqual([
      { char: "2", direction: 0 },
      { char: "4", direction: -1 },
    ]);
  });

  it("no-ops haptics safely when reduced motion is active", () => {
    expect(triggerWebHaptic("reject", "reduced")).toBe(false);
  });
});
