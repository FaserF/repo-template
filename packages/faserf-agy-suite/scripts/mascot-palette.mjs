/**
 * Shared @faserf/tokens OKLCH-derived palette for FaserF Living Cyber-Orb SVG renderers.
 * Zero hardcoded palette hex literals — matches scene-svg.mjs token derivation.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { formatOklch, oklchToOpaqueHex, parseOklch } from "../../../frontend-template/shared-tokens/oklch.ts";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const tokensPath = path.resolve(__dirname, "../../../frontend-template/shared-tokens/faserf-tokens.json");
const tokens = JSON.parse(fs.readFileSync(tokensPath, "utf8"));

const dark = tokens.color.theme.dark;
const oled = { ...dark, ...tokens.color.theme.oled };
const light = tokens.color.theme.light;
const eco = tokens.color.eco;
const brand = tokens.color.brand;
const mesh = tokens.mesh;

export function shiftTone(oklchStr, lDelta, cScale = 1, hDelta = 0) {
  const c = parseOklch(oklchStr);
  return oklchToOpaqueHex(
    formatOklch({
      L: Math.max(0, Math.min(1, c.L + lDelta)),
      C: Math.max(0, c.C * cScale),
      H: c.H + hDelta,
      alpha: 1,
    }),
  );
}

export const C = {
  bgDark: oklchToOpaqueHex(dark.bg.$value),
  bgOled: oklchToOpaqueHex(oled.bg.$value),
  bgLight: oklchToOpaqueHex(light.bg.$value),
  surface: oklchToOpaqueHex(dark.surface.$value),
  surface2: oklchToOpaqueHex(dark["surface-2"].$value),
  surfaceNavy: oklchToOpaqueHex(brand["navy-cyan"]["dark-surfaces"].bg.$value),
  fg: oklchToOpaqueHex(dark.text.$value),
  fgPure: oklchToOpaqueHex(light.surface.$value),
  muted: oklchToOpaqueHex(dark["text-muted"].$value),
  subtle: oklchToOpaqueHex(dark["text-subtle"].$value),
  primary: oklchToOpaqueHex(eco.app.accent.$value),
  link: oklchToOpaqueHex(eco.app["accent-text-dark"].$value),
  sky: oklchToOpaqueHex(eco.ha["accent-text-dark"].$value),
  skySoft: shiftTone(eco.ha["accent-text-dark"].$value, 0.14, 0.72),
  codeFg: oklchToOpaqueHex(eco.infra["accent-text-dark"].$value),
  violet: oklchToOpaqueHex(eco.jellyfin["accent-text-dark"].$value),
  violetDeep: oklchToOpaqueHex(eco.jellyfin.accent.$value),
  green: oklchToOpaqueHex(eco.nexscore.accent.$value),
  greenSoft: oklchToOpaqueHex(eco.nexscore["accent-text-dark"].$value),
  orange: oklchToOpaqueHex(eco.switchcraft.accent.$value),
  orangeSoft: oklchToOpaqueHex(eco.switchcraft["accent-text-dark"].$value),
  coral: oklchToOpaqueHex(brand.coral.accent.$value),
  coralSoft: oklchToOpaqueHex(brand.coral["accent-text-dark"].$value),
  ok: oklchToOpaqueHex(dark.ok.$value),
  warn: oklchToOpaqueHex(dark.warn.$value),
  warnSoft: shiftTone(dark.warn.$value, 0.1, 0.9),
  err: oklchToOpaqueHex(dark.err.$value),
  errSoft: shiftTone(dark.err.$value, 0.12, 0.85),
  mesh1: oklchToOpaqueHex(mesh.mesh1.$value),
  mesh2: oklchToOpaqueHex(mesh.mesh2.$value),
  mesh3: oklchToOpaqueHex(mesh.mesh3.$value),
  visor: shiftTone(dark.bg.$value, -0.06, 1.2, -30),
  cloudLight: shiftTone(dark.text.$value, -0.06, 0.6),
  cloudMid: shiftTone(dark.text.$value, -0.14, 0.8),
  blush: shiftTone(eco.jellyfin["accent-text-dark"].$value, -0.04, 1.15, 50),
  gold: shiftTone(dark.warn.$value, 0.08, 1.05, 8),
  coffee: shiftTone(eco.switchcraft.accent.$value, -0.18, 0.7, -14),
};

export const SEASONS = ["winter", "spring", "summer", "autumn"];
export const TIMES = ["dawn", "day", "dusk", "night"];
export const WEATHERS = ["clear", "cloudy", "rain", "snow", "storm", "fog"];

export const TIME_PALETTE = {
  dawn: { bg: C.surfaceNavy, meshA: C.primary, meshB: C.violet, meshC: C.coralSoft, moon: false, stars: false },
  day: { bg: C.bgDark, meshA: C.primary, meshB: C.codeFg, meshC: C.mesh2, moon: false, stars: false },
  dusk: { bg: C.surface, meshA: C.primary, meshB: C.orangeSoft, meshC: C.violetDeep, moon: true, stars: true },
  night: { bg: C.bgOled, meshA: C.mesh3, meshB: C.sky, meshC: C.violetDeep, moon: true, stars: true },
};

export const SEASON_ACCENT = {
  winter: { accent: C.sky, secondary: C.primary, prop: C.link },
  spring: { accent: C.blush, secondary: C.greenSoft, prop: C.coralSoft },
  summer: { accent: C.warnSoft, secondary: C.sky, prop: C.warn },
  autumn: { accent: C.orangeSoft, secondary: C.warn, prop: C.orange },
};

export const escXml = (v) =>
  String(v)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");
