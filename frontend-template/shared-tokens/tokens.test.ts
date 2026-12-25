import assert from "node:assert/strict";
import fs from "node:fs";
import path from "node:path";
import test from "node:test";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const tokensPath = path.join(__dirname, "faserf-tokens.json");
const tokens = JSON.parse(fs.readFileSync(tokensPath, "utf-8"));
const ANDROID_DESIGN_TOKENS_DIR = path.resolve(
  __dirname,
  "../../android-packages/design-tokens/src/main/kotlin/de/faserf/tokens"
);

interface OklchColor {
  L: number;
  C: number;
  H: number;
  A: number;
}

function parseOklch(value: string): OklchColor {
  const m = value.match(
    /^oklch\(\s*([\d.]+)(%?)\s+([\d.]+)\s+([\d.]+)(?:\s*\/\s*([\d.]+))?\s*\)$/i
  );
  assert.ok(m, `Expected oklch() color, got: ${value}`);
  const L = m[2] === "%" ? Number(m[1]) / 100 : Number(m[1]);
  const C = Number(m[3]);
  const H = Number(m[4]);
  const A = m[5] !== undefined ? Number(m[5]) : 1;
  return { L, C, H, A };
}

function oklchToLinearSrgb(L: number, C: number, H: number): [number, number, number] {
  const hRad = (H * Math.PI) / 180;
  const a = C * Math.cos(hRad);
  const b = C * Math.sin(hRad);
  const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
  const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
  const s_ = L - 0.0894841775 * a - 1.291485548 * b;
  const l = l_ * l_ * l_;
  const m = m_ * m_ * m_;
  const s = s_ * s_ * s_;
  return [
    Math.max(0, Math.min(1, +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s)),
    Math.max(0, Math.min(1, -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s)),
    Math.max(0, Math.min(1, -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s)),
  ];
}

function linearToSrgb(c: number): number {
  return c <= 0.0031308 ? 12.92 * c : 1.055 * c ** (1 / 2.4) - 0.055;
}

function srgbToLinear(c: number): number {
  return c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4;
}

function relativeLuminance(rgbLinear: [number, number, number]): number {
  return 0.2126 * rgbLinear[0] + 0.7152 * rgbLinear[1] + 0.0722 * rgbLinear[2];
}

/**
 * True Porter-Duff source-over alpha compositing in sRGB (matching CSS Compositing Level 1)
 * before computing WCAG 2.x relative luminance contrast ratio.
 */
function contrastRatio(fgColor: string, bgColor: string): number {
  const fg = parseOklch(fgColor);
  const bg = parseOklch(bgColor);
  const bgLin = oklchToLinearSrgb(bg.L, bg.C, bg.H);
  const bgSrgb = bgLin.map(linearToSrgb) as [number, number, number];
  const fgSrgb = oklchToLinearSrgb(fg.L, fg.C, fg.H).map(linearToSrgb) as [number, number, number];
  const compositedSrgb: [number, number, number] = [
    fgSrgb[0] * fg.A + bgSrgb[0] * (1 - fg.A),
    fgSrgb[1] * fg.A + bgSrgb[1] * (1 - fg.A),
    fgSrgb[2] * fg.A + bgSrgb[2] * (1 - fg.A),
  ];
  const compositedLin = compositedSrgb.map(srgbToLinear) as [number, number, number];
  const l1 = relativeLuminance(compositedLin);
  const l2 = relativeLuminance(bgLin);
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
}

const THEMES = ["light", "dark", "oled"] as const;
const ECOS = ["ha", "jellyfin", "infra", "app", "nexscore", "switchcraft"] as const;
const BRANDS = ["indigo-emerald", "navy-cyan", "fintech", "media", "infra", "coral"] as const;

for (const themeName of THEMES) {
  const baseTheme = themeName === "oled" ? tokens.color.theme.dark : tokens.color.theme[themeName];
  const theme = { ...baseTheme, ...tokens.color.theme[themeName] };
  const isLight = themeName === "light";

  for (const ecoName of ECOS) {
    const eco = tokens.color.eco[ecoName];
    const accentText = isLight ? eco["accent-text-light"].$value : eco["accent-text-dark"].$value;
    const focusRing = isLight ? eco["focus-ring-light"].$value : eco["focus-ring-dark"].$value;

    test(`WCAG contrast (alpha-composited): ${themeName} × eco:${ecoName}`, () => {
      const checks: Array<[string, string, string, number]> = [
        ["text/bg", theme.text.$value, theme.bg.$value, 4.5],
        ["text/surface", theme.text.$value, theme.surface.$value, 4.5],
        ["text/surface-2", theme.text.$value, theme["surface-2"].$value, 4.5],
        ["text-muted/bg", theme["text-muted"].$value, theme.bg.$value, 4.5],
        ["text-muted/surface", theme["text-muted"].$value, theme.surface.$value, 4.5],
        ["text-subtle/bg", theme["text-subtle"].$value, theme.bg.$value, 4.5],
        ["text-subtle/surface", theme["text-subtle"].$value, theme.surface.$value, 4.5],
        ["ok/bg", theme.ok.$value, theme.bg.$value, 4.5],
        ["ok/surface", theme.ok.$value, theme.surface.$value, 4.5],
        ["on-ok/ok", theme["on-ok"].$value, theme.ok.$value, 4.5],
        ["warn/bg", theme.warn.$value, theme.bg.$value, 4.5],
        ["warn/surface", theme.warn.$value, theme.surface.$value, 4.5],
        ["on-warn/warn", theme["on-warn"].$value, theme.warn.$value, 4.5],
        ["err/bg", theme.err.$value, theme.bg.$value, 4.5],
        ["err/surface", theme.err.$value, theme.surface.$value, 4.5],
        ["on-err/err", theme["on-err"].$value, theme.err.$value, 4.5],
        ["info/bg", theme.info.$value, theme.bg.$value, 4.5],
        ["info/surface", theme.info.$value, theme.surface.$value, 4.5],
        ["on-info/info", theme["on-info"].$value, theme.info.$value, 4.5],
        ["on-accent/accent", eco["on-accent"].$value, eco.accent.$value, 4.5],
        ["accent-text/bg", accentText, theme.bg.$value, 4.5],
        ["accent-text/surface", accentText, theme.surface.$value, 4.5],
        ["border-strong/bg", theme["border-strong"].$value, theme.bg.$value, 3.0],
        ["border-strong/surface", theme["border-strong"].$value, theme.surface.$value, 3.0],
        ["focus-ring/bg", focusRing, theme.bg.$value, 3.0],
        ["focus-ring/surface", focusRing, theme.surface.$value, 3.0],
      ];

      for (const [label, fg, bg, min] of checks) {
        const ratio = contrastRatio(fg, bg);
        assert.ok(
          ratio >= min,
          `${themeName}×eco:${ecoName} ${label} contrast ${ratio.toFixed(2)}:1 < ${min}:1 (fg=${fg}, bg=${bg})`
        );
      }
    });
  }

  for (const brandName of BRANDS) {
    const brand = tokens.color.brand[brandName];
    const effectiveBg =
      themeName === "dark" && brand["dark-surfaces"]?.bg
        ? brand["dark-surfaces"].bg.$value
        : theme.bg.$value;
    const effectiveSurface =
      themeName === "dark" && brand["dark-surfaces"]?.surface
        ? brand["dark-surfaces"].surface.$value
        : theme.surface.$value;
    const accentText = isLight ? brand["accent-text-light"].$value : brand["accent-text-dark"].$value;
    const focusRing = isLight ? brand["focus-ring-light"].$value : brand["focus-ring-dark"].$value;

    test(`WCAG contrast (alpha-composited): ${themeName} × brand:${brandName}`, () => {
      const checks: Array<[string, string, string, number]> = [
        ["on-accent/accent", brand["on-accent"].$value, brand.accent.$value, 4.5],
        ["accent-text/bg", accentText, effectiveBg, 4.5],
        ["accent-text/surface", accentText, effectiveSurface, 4.5],
        ["focus-ring/bg", focusRing, effectiveBg, 3.0],
        ["focus-ring/surface", focusRing, effectiveSurface, 3.0],
        ["border-strong/bg", theme["border-strong"].$value, effectiveBg, 3.0],
        ["border-strong/surface", theme["border-strong"].$value, effectiveSurface, 3.0],
      ];
      for (const [label, fg, bg, min] of checks) {
        const ratio = contrastRatio(fg, bg);
        assert.ok(
          ratio >= min,
          `${themeName}×brand:${brandName} ${label} contrast ${ratio.toFixed(2)}:1 < ${min}:1 (fg=${fg}, bg=${bg})`
        );
      }
    });
  }
}

test("Fluid type scale uses clamp() and density tokens are defined", () => {
  for (const [step, def] of Object.entries(tokens.typography.scale) as Array<[string, { $value: string }]>) {
    assert.match(def.$value, /^clamp\(/, `typography.scale.${step} must use clamp(): ${def.$value}`);
  }
  const baseCss = fs.readFileSync(path.join(__dirname, "faserf-base.css"), "utf-8");
  assert.match(baseCss, /\[data-faserf-density="comfortable"\]/);
  assert.match(baseCss, /\[data-faserf-density="compact"\]/);
  assert.match(baseCss, /\.faserf-glass-refractive/);
  assert.match(baseCss, /\.faserf-glass-elevated/);
  assert.match(baseCss, /font-variant-numeric:\s*tabular-nums/);
});

test("v11.0.0 generated files preserve 3-tier surfaces, emit springs, OLED_ZERO_BLUR, and pure-JVM design-tokens", () => {
  assert.equal(tokens.meta.version, "11.0.0");
  const tokensCss = fs.readFileSync(path.join(__dirname, "faserf-tokens.css"), "utf-8");
  const themesCss = fs.readFileSync(path.join(__dirname, "faserf-themes.css"), "utf-8");
  const tailwindCss = fs.readFileSync(path.join(__dirname, "faserf-tailwind.css"), "utf-8");
  const baseCss = fs.readFileSync(path.join(__dirname, "faserf-base.css"), "utf-8");
  const haTokensTs = fs.readFileSync(path.resolve(__dirname, "../ha-ui/tokens.css.ts"), "utf-8");
  const uiCoreTokensTs = fs.readFileSync(path.resolve(__dirname, "../ui-core/src/tokens.generated.ts"), "utf-8");
  const dart = fs.readFileSync(path.join(__dirname, "faserf_tokens.dart"), "utf-8");
  const colorKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfColorTokens.kt"), "utf-8");
  const brandKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfBrandTokens.kt"), "utf-8");
  const spaceKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfSpaceTokens.kt"), "utf-8");
  const radiusKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfRadiusTokens.kt"), "utf-8");
  const typoKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfTypographyTokens.kt"), "utf-8");
  const motionKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfMotionTokens.kt"), "utf-8");
  const glassKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfGlassTokens.kt"), "utf-8");
  const tvKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfTvTokens.kt"), "utf-8");
  const spatialKt = fs.readFileSync(path.join(ANDROID_DESIGN_TOKENS_DIR, "FaserfSpatialTokens.kt"), "utf-8");

  assert.match(tokensCss, /@layer faserf\.tokens, faserf\.base, faserf\.components, faserf\.utilities;/);
  assert.doesNotMatch(tokensCss, /--faserf-surface-2:\s*var\(--faserf-surface\)/);
  assert.doesNotMatch(tokensCss, /\[data-amoled="true"\]/);
  assert.doesNotMatch(tokensCss, /"Inter"/);
  assert.match(tokensCss, /IBM Plex Sans Variable/);
  assert.match(tokensCss, /--faserf-spring-player-sheet:\s*linear\(/);
  assert.match(tokensCss, /--faserf-mesh-1:/);
  assert.match(tokensCss, /--faserf-ease-nonlinear:/);
  assert.match(tokensCss, /--faserf-ease-menu:/);
  assert.match(tokensCss, /--faserf-success:/);
  assert.match(tokensCss, /--faserf-warning:/);
  assert.match(tokensCss, /--faserf-danger:/);
  assert.match(themesCss, /\[data-faserf-eco="nexscore"\]/);
  assert.match(themesCss, /\[data-faserf-eco="switchcraft"\]/);
  for (const brand of BRANDS) {
    assert.match(themesCss, new RegExp(`\\[data-faserf-brand="${brand}"\\]`));
  }
  assert.match(themesCss, /--faserf-spring-player-sheet:\s*linear\(/);
  assert.match(themesCss, /\[data-faserf-oled\][\s\S]*--faserf-glass-blur:\s*0px/);
  assert.match(themesCss, /backdrop-filter:\s*none !important/);
  assert.match(themesCss, /@media \(forced-colors: active\)/);
  assert.match(themesCss, /@media \(prefers-contrast: more\)/);
  assert.match(tailwindCss, /@theme inline/);
  assert.match(tailwindCss, /--color-accent:\s*var\(--faserf-accent\)/);
  assert.match(baseCss, /@layer faserf\.base/);
  assert.match(baseCss, /:focus-visible/);
  assert.doesNotMatch(baseCss, /outline:\s*none/i);
  assert.doesNotMatch(haTokensTs, /#[0-9a-fA-F]{3,8}/);
  assert.match(haTokensTs, /:host\(:not\(\[data-faserf-eco\]\)\)/);
  assert.match(uiCoreTokensTs, /FASERF_PHYSICS_SPRINGS/);
  assert.match(uiCoreTokensTs, /tier3Agsl/);
  assert.match(uiCoreTokensTs, /tier0OledPure/);
  assert.match(dart, /FaserF Design Tokens v11\.0\.0/);
  assert.match(colorKt, /FaserF Design Tokens v11\.0\.0/);
  assert.doesNotMatch(colorKt, /androidx\.compose/);
  assert.match(brandKt, /object FaserfBrandPresets/);
  assert.match(spaceKt, /object FaserfSpaceTokens/);
  assert.match(radiusKt, /object FaserfRadiusTokens/);
  assert.match(typoKt, /object FaserfTypographyTokens/);
  assert.match(motionKt, /object FaserfMotionTokens/);
  assert.match(glassKt, /Tier3AgslBlurDp/);
  assert.match(glassKt, /Tier0OledPureSurfaceArgb/);
  assert.match(tvKt, /object FaserfTvTokens/);
  assert.match(spatialKt, /object FaserfSpatialTokens/);
  assert.match(spatialKt, /enum class SpatialDepthMode/);
  assert.match(tokensCss, /--faserf-spatial-perspective:/);
  assert.match(tokensCss, /--faserf-shadow-spatial-card:/);
  assert.match(uiCoreTokensTs, /FASERF_GENERATED_SPATIAL_DEPTH_TOKENS/);
});
