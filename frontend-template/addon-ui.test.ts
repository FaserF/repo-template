import { describe, expect, it } from "vitest";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { ADDON_THEME_STORAGE_KEY } from "./addon-ui/theme";

describe("@faserf/tokens & @faserf/addon-ui", () => {
  it("exports canonical theme storage key", () => {
    expect(ADDON_THEME_STORAGE_KEY).toBe("faserf-theme");
  });

  it("ships tailwind.css with Tailwind v4 @theme mapping", () => {
    const css = readFileSync(resolve(__dirname, "addon-ui/tailwind.css"), "utf-8");
    expect(css).toContain('@import "tailwindcss"');
    expect(css).toContain("@theme inline");
    expect(css).toContain("--faserf-accent");
  });

  it("uses native <dialog> in AboutModal, ModalSheet, and CommandPalette", () => {
    for (const file of ["AboutModal.tsx", "ModalSheet.tsx", "CommandPalette.tsx"]) {
      const src = readFileSync(resolve(__dirname, "addon-ui", file), "utf-8");
      expect(src).toContain("<dialog");
      expect(src).toContain("showModal()");
    }
  });

  it("uses menu semantics and Popover API in LangDropdown and Navbar", () => {
    const lang = readFileSync(resolve(__dirname, "addon-ui/LangDropdown.tsx"), "utf-8");
    expect(lang).toContain('aria-haspopup="menu"');
    expect(lang).toContain('popover="auto"');
    expect(lang).toContain("ArrowDown");
    expect(lang).toContain("ArrowUp");

    const nav = readFileSync(resolve(__dirname, "astro-ui/src/components/Navbar.astro"), "utf-8");
    expect(nav).toContain('aria-haspopup="menu"');
    expect(nav).toContain('popover="auto"');
    expect(nav).toContain("ArrowDown");
    expect(nav).toContain("ArrowUp");
  });

  it("co-locates IBM Plex fonts referenced by faserf-themes.css or tokens", () => {
    const themesCss = readFileSync(resolve(__dirname, "shared-tokens/faserf-themes.css"), "utf-8");
    const tokensCss = readFileSync(resolve(__dirname, "shared-tokens/faserf-tokens.css"), "utf-8");
    const combined = `${themesCss}\n${tokensCss}`;
    const matches = [...combined.matchAll(/url\("\.\/(fonts\/[^"]+)"\)/g)];
    expect(matches.length).toBeGreaterThan(0);
    for (const m of matches) {
      const fontPath = resolve(__dirname, "shared-tokens", m[1]);
      expect(readFileSync(fontPath).byteLength).toBeGreaterThan(1000);
    }
  });
});
