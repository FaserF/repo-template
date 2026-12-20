import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const tokensPath = path.join(__dirname, "faserf-tokens.json");
const tokens = JSON.parse(fs.readFileSync(tokensPath, "utf-8"));

function parseOklch(value: string): { L: number; C: number; H: number } {
  const m = value.match(/^oklch\(\s*([\d.]+)(%?)\s+([\d.]+)\s+([\d.]+)(?:\s*\/\s*[\d.]+)?\s*\)$/i);
  assert.ok(m, `Expected oklch() color, got: ${value}`);
  const L = m[2] === "%" ? Number(m[1]) / 100 : Number(m[1]);
  const C = Number(m[3]);
  const H = Number(m[4]);
  return { L, C, H };
}

function oklchToLinearSrgb(L: number, C: number, H: number): [number, number, number] {
  const hRad = (H * Math.PI) / 180;
  const a = C * Math.cos(hRad);
  const b = C * Math.sin(hRad);
  const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
  const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
  const s_ = L - 0.0894841775 * a - 1.2914855480 * b;
  const l = l_ * l_ * l_;
  const m = m_ * m_ * m_;
  const s = s_ * s_ * s_;
  return [
    +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
    -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s,
  ];
}

function relativeLuminance(color: string): number {
  const { L, C, H } = parseOklch(color);
  const [r, g, b] = oklchToLinearSrgb(L, C, H).map((c) => Math.max(0, Math.min(1, c)));
  return 0.2126 * r + 0.7152 * g + 0.0722 * b;
}

function contrastRatio(fg: string, bg: string): number {
  const l1 = relativeLuminance(fg);
  const l2 = relativeLuminance(bg);
  const lighter = Math.max(l1, l2);
  const darker = Math.min(l1, l2);
  return (lighter + 0.05) / (darker + 0.05);
}

const THEMES = ["light", "dark", "oled"] as const;
const ECOS = ["ha", "jellyfin", "infra", "app", "nexscore", "switchcraft"] as const;

for (const themeName of THEMES) {
  const baseTheme = themeName === "oled" ? tokens.color.theme.dark : tokens.color.theme[themeName];
  const theme = { ...baseTheme, ...tokens.color.theme[themeName] };
  const isLight = themeName === "light";

  for (const ecoName of ECOS) {
    const eco = tokens.color.eco[ecoName];
    const accentText = isLight ? eco["accent-text-light"].$value : eco["accent-text-dark"].$value;
    const focusRing = isLight ? eco["focus-ring-light"].$value : eco["focus-ring-dark"].$value;

    test(`WCAG contrast: ${themeName} × ${ecoName}`, () => {
      const checks: Array<[string, string, string, number]> = [
        ["text/bg", theme.text.$value, theme.bg.$value, 4.5],
        ["text-muted/bg", theme["text-muted"].$value, theme.bg.$value, 4.5],
        ["text/surface", theme.text.$value, theme.surface.$value, 4.5],
        ["on-accent/accent", eco["on-accent"].$value, eco.accent.$value, 4.5],
        ["accent-text/bg", accentText, theme.bg.$value, 4.5],
        ["border-strong/bg", theme["border-strong"].$value, theme.bg.$value, 3.0],
        ["focus-ring/bg", focusRing, theme.bg.$value, 3.0],
      ];

      for (const [label, fg, bg, min] of checks) {
        const ratio = contrastRatio(fg, bg);
        assert.ok(
          ratio >= min,
          `${themeName}×${ecoName} ${label} contrast ${ratio.toFixed(2)}:1 < ${min}:1 (fg=${fg}, bg=${bg})`
        );
      }
    });
  }
}

test("Generated files exist, use v5 layers, and have no Inter or hardcoded hex in ha-ui tokens", () => {
  const tokensCss = fs.readFileSync(path.join(__dirname, "faserf-tokens.css"), "utf-8");
  const themesCss = fs.readFileSync(path.join(__dirname, "faserf-themes.css"), "utf-8");
  const baseCss = fs.readFileSync(path.join(__dirname, "faserf-base.css"), "utf-8");
  const haTokensTs = fs.readFileSync(path.resolve(__dirname, "../ha-ui/tokens.css.ts"), "utf-8");

  assert.match(tokensCss, /@layer faserf\.tokens, faserf\.base, faserf\.components, faserf\.utilities;/);
  assert.doesNotMatch(tokensCss, /"Inter"/);
  assert.match(tokensCss, /IBM Plex Sans Variable/);
  assert.match(themesCss, /\[data-faserf-eco="ha"\]/);
  assert.match(themesCss, /@media \(forced-colors: active\)/);
  assert.match(themesCss, /@media \(prefers-contrast: more\)/);
  assert.match(baseCss, /@layer faserf\.base/);
  assert.match(baseCss, /:focus-visible/);
  assert.doesNotMatch(baseCss, /outline:\s*none/i);
  assert.doesNotMatch(haTokensTs, /#[0-9a-fA-F]{3,8}/);
  assert.match(haTokensTs, /:host\(:not\(\[data-faserf-eco\]\)\)/);
});
