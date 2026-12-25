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

  it("exports mobile-first SsoLoginScreen and useOidcAutoSso with safe-area and 44px+ targets", () => {
    const indexSrc = readFileSync(resolve(__dirname, "addon-ui/index.ts"), "utf-8");
    expect(indexSrc).toContain("SsoLoginScreen");
    expect(indexSrc).toContain("useOidcAutoSso");

    const screenSrc = readFileSync(resolve(__dirname, "addon-ui/SsoLoginScreen.tsx"), "utf-8");
    expect(screenSrc).toContain("min-h-dvh");
    expect(screenSrc).toContain("safe-area-inset-top");
    expect(screenSrc).toContain("min-h-[48px]");
    expect(screenSrc).toContain("autoSsoPending");
    expect(screenSrc).toContain("lg:grid-cols-2");

    const hookSrc = readFileSync(resolve(__dirname, "addon-ui/useOidcAutoSso.ts"), "utf-8");
    expect(hookSrc).toContain("faserf_auto_sso_attempted_");
    expect(hookSrc).toContain("breakglass");
    expect(hookSrc).toContain("choose");
    expect(hookSrc).toContain("logout");
  });

  it("exports Apple Music Liquid Glass & Revera Immersive primitives from addon-ui", () => {
    const indexSrc = readFileSync(resolve(__dirname, "addon-ui/index.ts"), "utf-8");
    for (const symbol of [
      "ArtworkCard",
      "FloatingMiniPlayer",
      "ImmersivePlayerSheet",
      "LiquidMeshBackdrop",
      "SidebarNavGroup",
    ]) {
      expect(indexSrc).toContain(symbol);
    }

    const shellSrc = readFileSync(resolve(__dirname, "addon-ui/ResponsiveAppShell.tsx"), "utf-8");
    expect(shellSrc).toContain("navGroups");
    expect(shellSrc).toContain("miniPlayerSlot={mobileMiniBar}");

    const shelfSrc = readFileSync(resolve(__dirname, "addon-ui/HorizontalShelf.tsx"), "utf-8");
    expect(shelfSrc).toContain("--faserf-text");
    expect(shelfSrc.includes("text-white/55")).toBe(false);

    const miniSrc = readFileSync(resolve(__dirname, "addon-ui/FloatingMiniPlayer.tsx"), "utf-8");
    expect(miniSrc).toContain("EqualizerBars");
    expect(miniSrc).toContain("--faserf-glass-pill-bg");
  });

  it("exports RoutineStepCard and MediaVisualModeToggle with semantic tokens and 44px+ targets", () => {
    const indexSrc = readFileSync(resolve(__dirname, "addon-ui/index.ts"), "utf-8");
    expect(indexSrc).toContain("RoutineStepCard");
    expect(indexSrc).toContain("MediaVisualModeToggle");

    const stepSrc = readFileSync(resolve(__dirname, "addon-ui/RoutineStepCard.tsx"), "utf-8");
    expect(stepSrc).toContain("min-h-[44px]");
    expect(stepSrc).toContain("--faserf-text");
    expect(/#[0-9a-fA-F]{3,8}/.test(stepSrc)).toBe(false);

    const modeSrc = readFileSync(resolve(__dirname, "addon-ui/MediaVisualModeToggle.tsx"), "utf-8");
    expect(modeSrc).toContain('role="radiogroup"');
    expect(modeSrc).toContain('role="radio"');
    expect(modeSrc).toContain("min-h-[44px]");
  });
});
