import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { ADDON_THEME_STORAGE_KEY } from "./addon-ui/theme";

describe("@faserf/tokens & @faserf/addon-ui", () => {
  it("defines light, dark, oled, minimal, and glass themes in faserf-themes.css", () => {
    const css = readFileSync(resolve(__dirname, "shared-tokens/faserf-themes.css"), "utf-8");
    expect(css).toContain('[data-theme="light"]');
    expect(css).toContain('[data-theme="dark"]');
    expect(css).toContain('[data-theme="oled"]');
    expect(css).toContain('[data-faserf-theme="minimal"]');
    expect(css).toContain('[data-faserf-theme="glass"]');
  });

  it("co-locates IBM Plex fonts referenced by faserf-themes.css", () => {
    const css = readFileSync(resolve(__dirname, "shared-tokens/faserf-themes.css"), "utf-8");
    const matches = [...css.matchAll(/url\("\.\/(fonts\/[^"]+)"\)/g)];
    expect(matches.length).toBeGreaterThan(0);
    for (const m of matches) {
      const fontPath = resolve(__dirname, "shared-tokens", m[1]);
      expect(readFileSync(fontPath).byteLength).toBeGreaterThan(1000);
    }
  });

  it("exports theme storage key", () => {
    expect(ADDON_THEME_STORAGE_KEY).toBe("faserf_addon_theme");
  });
});
