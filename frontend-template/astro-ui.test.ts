import { describe, expect, it } from "vitest";
import { ICON_NAMES, ICON_PATHS, resolveIconName } from "./astro-ui/src/lib/icons";

const REQUIRED_ICONS = [
  "shield",
  "bot",
  "tv",
  "home",
  "terminal",
  "sparkles",
  "lock",
  "globe",
  "mail",
  "arrow-right",
  "check",
  "x",
  "github",
  "linkedin",
  "calendar",
  "code",
  "server",
  "heart",
  "sun",
  "moon",
  "search",
  "book",
  "download",
  "external-link",
  "sliders",
  "cpu",
  "layers",
  "users",
  "play",
  "music",
  "video",
  "cast",
];

describe("@faserf/astro-ui icons", () => {
  it("exports all required self-hosted SVG icons", () => {
    for (const name of REQUIRED_ICONS) {
      expect(ICON_NAMES).toContain(name);
      expect(ICON_PATHS[name as keyof typeof ICON_PATHS]).toBeTruthy();
    }
  });

  it("resolves known icons case-insensitively and falls back safely", () => {
    expect(resolveIconName("SHIELD")).toBe("shield");
    expect(resolveIconName("nonexistent", "sparkles")).toBe("sparkles");
    expect(resolveIconName(undefined, "book")).toBe("book");
  });
});
