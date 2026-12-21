import { describe, expect, it } from "vitest";
import {
  buildSmoothPath,
  buildSparklinePoints,
  detectHaDarkMode,
  resolveTheme,
} from "./ui-core/src/index";
import {
  buildGitHubIssueUrl,
  redactDiagnosticsText,
  registerFaserfCustomCard,
} from "./ha-ui/index";
import { redactReportText } from "./addon-ui/dist/IssueReporterModal.js";

describe("v6.2 harvested UI/UX helpers & theme fixes", () => {
  it("computes sparkline and smooth SVG bezier paths safely", () => {
    expect(buildSparklinePoints([5])).toBe("");
    const pts = buildSparklinePoints([10, 20, 15, 30], 64, 22);
    expect(pts.split(" ").length).toBe(4);
    expect(pts).not.toContain("NaN");

    expect(buildSmoothPath([{ x: 0, y: 0 }])).toBe("");
    expect(buildSmoothPath([{ x: 0, y: 0 }, { x: 10, y: 10 }])).toContain("M 0.0,0.0 L 10.0,10.0");
    expect(
      buildSmoothPath([
        { x: 0, y: 10 },
        { x: 20, y: 5 },
        { x: 40, y: 15 },
      ]),
    ).toContain("C ");
  });

  it("supports oklch() and hsl() in HA dark mode detection", () => {
    const darkEl = document.createElement("div");
    darkEl.style.setProperty("--primary-background-color", "oklch(0.145 0.016 255)");
    document.body.appendChild(darkEl);
    expect(detectHaDarkMode(null, darkEl)).toBe(true);
    expect(resolveTheme("auto", null, darkEl)).toBe("dark");

    darkEl.style.setProperty("--primary-background-color", "hsl(210 20% 96%)");
    expect(detectHaDarkMode(null, darkEl)).toBe(false);
    expect(resolveTheme("auto", null, darkEl)).toBe("light");
    darkEl.remove();
  });

  it("redacts secrets, IPs, emails, and private hosts consistently across ha-ui and addon-ui", () => {
    const sample =
      "Authorization: Bearer supersecrettoken12345 user=alice@example.com ip=192.168.1.50 host=nas.local";
    const haOut = redactDiagnosticsText(sample);
    const addonOut = redactReportText(sample);
    for (const out of [haOut, addonOut]) {
      expect(out).not.toContain("supersecrettoken12345");
      expect(out).not.toContain("alice@example.com");
      expect(out).not.toContain("192.168.1.50");
      expect(out).not.toContain("nas.local");
      expect(out).toContain("[REDACTED_TOKEN]");
      expect(out).toContain("[REDACTED_EMAIL]");
      expect(out).toContain("[REDACTED_IP]");
      expect(out).toContain("[REDACTED_HOST]");
    }
    const url = buildGitHubIssueUrl("FaserF/example", "[Bug]: fail at 10.0.0.1", sample, ["bug"]);
    expect(url).toContain("https://github.com/FaserF/example/issues/new?");
    expect(url).not.toContain("10.0.0.1");
    expect(url).not.toContain("alice%40example.com");
  });

  it("registers Lovelace custom cards idempotently", () => {
    const win = window as unknown as { customCards?: Array<{ type: string }> };
    win.customCards = [];
    registerFaserfCustomCard({ type: "faserf-test-card", name: "Test", description: "Desc" });
    registerFaserfCustomCard({ type: "faserf-test-card", name: "Test", description: "Desc" });
    expect(win.customCards.filter((c) => c.type === "faserf-test-card").length).toBe(1);
  });
});
