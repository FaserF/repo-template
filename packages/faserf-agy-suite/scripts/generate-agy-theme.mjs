#!/usr/bin/env node
/**
 * Generate the FaserF v11 Antigravity UI & CLI theme plugin (Light, Dark, OLED)
 * deterministically from @faserf/tokens (faserf-tokens.json + oklch.ts) — zero hardcoded palette hexes.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  contrastRatioHex,
  oklchToHex,
  oklchToOpaqueHex,
  withAlpha,
} from "../../../frontend-template/shared-tokens/oklch.ts";
import { renderSceneSvgs } from "./scene-svg.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const pkgRoot = path.resolve(__dirname, "..");
const repoRoot = path.resolve(pkgRoot, "..", "..");
const tokensPath = path.join(repoRoot, "frontend-template", "shared-tokens", "faserf-tokens.json");
const metaPath = path.join(repoRoot, "frontend-template", "shared-tokens", "faserf-meta.json");
const checkOnly = process.argv.includes("--check");

function assertContrast(label, fg, bg, min) {
  const ratio = contrastRatioHex(fg, bg);
  if (ratio < min) {
    throw new Error(`WCAG contrast fail for ${label} (${fg} on ${bg}): ${ratio.toFixed(2)}:1 < ${min}:1`);
  }
}

function buildThemeBundle(variant, tokens) {
  const baseTheme = variant === "oled" ? tokens.color.theme.dark : tokens.color.theme[variant];
  const t = { ...baseTheme, ...tokens.color.theme[variant] };
  const isLight = variant === "light";
  const ecoApp = tokens.color.eco.app;
  const ecoInfra = tokens.color.eco.infra;
  const ecoJellyfin = tokens.color.eco.jellyfin;

  const bg = oklchToOpaqueHex(t.bg.$value);
  const sidebar = oklchToOpaqueHex(t.surface.$value);
  const sidebarStrong = oklchToOpaqueHex(t.bg.$value);
  const card = oklchToOpaqueHex(t.surface.$value);
  const cardStrong = oklchToOpaqueHex(t["surface-2"].$value);
  const fg = oklchToOpaqueHex(t.text.$value);
  const muted = oklchToOpaqueHex(t["text-muted"].$value);
  const commentHex = oklchToOpaqueHex(t["text-subtle"].$value);
  let primary = oklchToOpaqueHex(ecoApp.accent.$value);
  const primaryFg = oklchToOpaqueHex(ecoApp["on-accent"].$value);
  if (contrastRatioHex(primaryFg, primary) < 4.5) {
    primary = oklchToOpaqueHex(ecoApp["focus-ring-light"].$value);
  }
  const link = oklchToOpaqueHex(isLight ? ecoApp["accent-text-light"].$value : ecoApp["accent-text-dark"].$value);
  const codeFg = oklchToOpaqueHex(isLight ? ecoInfra["accent-text-light"].$value : ecoInfra["accent-text-dark"].$value);
  const violet = oklchToOpaqueHex(isLight ? ecoJellyfin["accent-text-light"].$value : ecoJellyfin["accent-text-dark"].$value);
  const success = oklchToOpaqueHex(t.ok.$value);
  const warning = oklchToOpaqueHex(t.warn.$value);
  const error = oklchToOpaqueHex(t.err.$value);
  const border = oklchToHex(t.border.$value);
  const borderStrong = oklchToHex(t["border-strong"].$value);
  const cardBorder = oklchToHex(t["glass-border"].$value);
  const cardBorderStrong = oklchToHex(t["glass-border-strong"].$value);
  const homeGlow = oklchToHex(withAlpha(ecoApp.accent.$value, 0.28), true);

  assertContrast(`${variant} foreground/background`, fg, bg, 4.5);
  assertContrast(`${variant} foreground/card`, fg, card, 4.5);
  assertContrast(`${variant} primaryForeground/primary`, primaryFg, primary, 4.5);
  assertContrast(`${variant} link/background`, link, bg, 4.5);
  assertContrast(`${variant} link/card`, link, card, 4.5);
  assertContrast(`${variant} codeForeground/background`, codeFg, bg, 3.0);
  assertContrast(`${variant} success/background`, success, bg, 3.0);
  assertContrast(`${variant} warning/background`, warning, bg, 3.0);
  assertContrast(`${variant} error/background`, error, bg, 3.0);
  assertContrast(`${variant} comment/background`, commentHex, bg, 3.0);
  assertContrast(`${variant} comment/card`, commentHex, card, 3.0);

  const label = variant === "light" ? "FaserF Light" : variant === "oled" ? "FaserF OLED" : "FaserF Dark";
  const mode = isLight ? "light" : "dark";

  const themeJson = {
    id: `faserf-${variant}`,
    label,
    mode,
    seeds: {
      background: bg,
      foreground: fg,
      primary,
      primaryForeground: primaryFg,
      codeForeground: codeFg,
      sidebar,
      card,
      homeGlow,
      border,
      cardBorder,
      link,
      success,
      warning,
      error,
      sidebarStrong,
      cardStrong,
      borderStrong,
      cardBorderStrong,
    },
    syntax: {
      comment: commentHex,
      punctuation: muted,
      property: codeFg,
      deleted: error,
      inserted: success,
      tag: link,
      constant: warning,
      number: warning,
      string: success,
      attrName: codeFg,
      builtin: violet,
      operator: muted,
      variable: fg,
      attrValue: success,
      keyword: violet,
      function: link,
      className: warning,
      regex: codeFg,
    },
    wallpapers: {
      home: { src: "assets/home.svg", rendering: "auto", opacity: isLight ? 0.22 : 0.96 },
      chat: { src: "assets/chat.svg", rendering: "auto", opacity: isLight ? 0.16 : 0.78 },
      chatColumn: { src: "assets/chat-column.svg", rendering: "auto", opacity: isLight ? 0.18 : 0.85 },
    },
  };

  const cliBorder = oklchToOpaqueHex(t["surface-3"].$value);
  const cliThemeJson = {
    name: label,
    type: mode,
    colors: { background: bg, accent: primary, text: fg, muted, border: cliBorder, success, warning, error },
  };

  return { themeJson, cliThemeJson, colors: { card, link, primary, codeFg, fg } };
}

function buildFiles() {
  const tokens = JSON.parse(fs.readFileSync(tokensPath, "utf8"));
  const meta = JSON.parse(fs.readFileSync(metaPath, "utf8"));

  const light = buildThemeBundle("light", tokens);
  const dark = buildThemeBundle("dark", tokens);
  const oled = buildThemeBundle("oled", tokens);

  const pluginJson = {
    name: "faserf-agy-suite",
    displayName: "FaserF v11",
    version: meta.version,
    description:
      "Official FaserF v11 UI theme suite (Light, Dark, OLED) derived 100% from @faserf/tokens W3C DTCG OKLCH tokens with the animated Living Cyber-Orb mascot.",
    logo: "assets/logo.svg",
    author: { name: "FaserF", url: "https://github.com/FaserF" },
    homepage: "https://github.com/FaserF/repo-template",
    repository: "https://github.com/FaserF/repo-template",
    suggestedPrompts: [
      "Update my FaserF Dark mascot scene to live weather",
      "Preview FaserF OLED theme contrast ratios",
      "Check WCAG AA contrast ratios for FaserF v11 themes",
    ],
  };
  void pluginJson;

  const { homeSvg, chatSvg, chatColumnSvg } = renderSceneSvgs({ season: "winter", time: "day", weather: "snow" });

  return {
    "themes/faserf-light.json": `${JSON.stringify(light.themeJson, null, 2)}\n`,
    "themes/faserf-dark.json": `${JSON.stringify(dark.themeJson, null, 2)}\n`,
    "themes/faserf-oled.json": `${JSON.stringify(oled.themeJson, null, 2)}\n`,
    "cli/faserf-light.json": `${JSON.stringify(light.cliThemeJson, null, 2)}\n`,
    "cli/faserf-dark.json": `${JSON.stringify(dark.cliThemeJson, null, 2)}\n`,
    "cli/faserf-oled.json": `${JSON.stringify(oled.cliThemeJson, null, 2)}\n`,
    "assets/home.svg": homeSvg,
    "assets/chat.svg": chatSvg,
    "assets/chat-column.svg": chatColumnSvg,
  };
}

const files = buildFiles();
let drift = false;
for (const [rel, content] of Object.entries(files)) {
  const full = path.join(pkgRoot, rel);
  if (checkOnly) {
    if (!fs.existsSync(full) || fs.readFileSync(full, "utf8") !== content) {
      console.error(`[drift] ${rel} differs from generated output`);
      drift = true;
    }
  } else {
    fs.mkdirSync(path.dirname(full), { recursive: true });
    fs.writeFileSync(full, content, "utf8");
    console.log(`[generated] ${rel}`);
  }
}
if (checkOnly && drift) process.exit(1);
console.log(checkOnly ? "[ok] faserf-agy-suite theme assets are up to date." : "[done] faserf-agy-suite theme assets generated.");
