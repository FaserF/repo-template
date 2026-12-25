/**
 * Generates frontend-template/ui-core/src/tokens.generated.ts
 * Exports colors, eco/brand maps, mesh, glass tiers, durations, easings,
 * CSS linear(...) curves, and all 15 physics spring specs.
 */
import { collectSolvedSprings } from "./springs.mjs";

function parseMs(val) {
  return Number.parseInt(String(val || "0").replace(/ms$/i, ""), 10) || 0;
}

function parseCubicBezier(val) {
  const m = String(val).match(
    /cubic-bezier\(\s*([-\d.]+)\s*,\s*([-\d.]+)\s*,\s*([-\d.]+)\s*,\s*([-\d.]+)\s*\)/i
  );
  if (!m) return [0.2, 0.0, 0.0, 1.0];
  return [Number(m[1]), Number(m[2]), Number(m[3]), Number(m[4])];
}

function serializeFlatMap(obj) {
  const entries = Object.entries(obj).map(
    ([k, v]) => `  ${JSON.stringify(k)}: ${JSON.stringify(v)},`,
  );
  return `{\n${entries.join("\n")}\n}`;
}

function serializeNestedMap(obj) {
  const entries = Object.entries(obj).map(
    ([k, v]) => `  ${JSON.stringify(k)}: ${JSON.stringify(v)},`,
  );
  return `{\n${entries.join("\n")}\n}`;
}

export function generateUiCoreTokensTs(tokens, palette) {
  const { version, light, dark, oled, ecos, brands, mesh } = palette;
  const unwrapTheme = (obj, fallback = {}) => {
    const merged = { ...fallback, ...obj };
    const out = {};
    for (const [k, v] of Object.entries(merged)) {
      if (v && typeof v === "object" && "$value" in v) out[k] = v.$value;
    }
    return out;
  };

  const ecoMap = {};
  for (const [name, e] of Object.entries(ecos)) {
    ecoMap[name] = {
      l: e.l,
      c: e.c,
      h: e.h,
      accent: e.accent.$value,
      onAccent: e["on-accent"].$value,
      accentTextLight: e["accent-text-light"].$value,
      accentTextDark: e["accent-text-dark"].$value,
      focusRingLight: e["focus-ring-light"].$value,
      focusRingDark: e["focus-ring-dark"].$value,
    };
  }

  const brandMap = {};
  for (const [name, b] of Object.entries(brands)) {
    const entry = {
      l: b.l,
      c: b.c,
      h: b.h,
      accent: b.accent.$value,
      onAccent: b["on-accent"].$value,
      accentTextLight: b["accent-text-light"].$value,
      accentTextDark: b["accent-text-dark"].$value,
      focusRingLight: b["focus-ring-light"].$value,
      focusRingDark: b["focus-ring-dark"].$value,
    };
    if (b.secondary?.$value) entry.secondary = b.secondary.$value;
    if (b["secondary-soft"]?.$value) entry.secondarySoft = b["secondary-soft"].$value;
    if (b["dark-surfaces"]) entry.darkSurfaces = unwrapTheme(b["dark-surfaces"]);
    brandMap[name] = entry;
  }

  const meshMap = {};
  for (const [k, v] of Object.entries(mesh)) {
    meshMap[k] = v.$value;
  }

  const durations = {};
  for (const [k, v] of Object.entries(tokens.motion.duration)) {
    durations[k] = parseMs(v.$value);
  }

  const easings = {};
  const easingCss = {};
  for (const [k, v] of Object.entries(tokens.motion.ease)) {
    easings[k] = parseCubicBezier(v.$value);
    easingCss[k] = v.$value;
  }

  const solvedAll = collectSolvedSprings(tokens);
  const springLinear = {};
  for (const [name, s] of Object.entries(solvedAll)) {
    springLinear[name] = {
      cssVar: `--faserf-spring-${s.cssName}`,
      linear: s.linear,
      durationMs: s.durationMs,
    };
  }

  const physicsSprings = {};
  for (const [name, raw] of Object.entries(tokens.springs || {})) {
    const solved = solvedAll[name];
    physicsSprings[name] = {
      type: "spring",
      stiffness: raw.stiffness,
      damping: solved.damping,
      dampingRatio: raw.dampingRatio,
      mass: solved.mass,
      durationMs: solved.durationMs,
      linear: solved.linear,
      ...(raw.visibilityThreshold !== undefined ? { visibilityThreshold: raw.visibilityThreshold } : {}),
      ...(raw.flingVelocityPx !== undefined ? { flingVelocityPx: raw.flingVelocityPx } : {}),
      ...(raw.backdropScale !== undefined ? { backdropScale: raw.backdropScale } : {}),
      ...(raw.target !== undefined ? { target: raw.target } : {}),
      ...(raw.popScale !== undefined ? { popScale: raw.popScale } : {}),
      ...(raw.kickDp !== undefined ? { kickDp: raw.kickDp } : {}),
      ...(raw.enterScale !== undefined ? { enterScale: raw.enterScale } : {}),
      ...(raw.longPressScale !== undefined ? { longPressScale: raw.longPressScale } : {}),
    };
  }

  const glassTiers = tokens.glassTiers || {};
  const focus = tokens.focus
    ? {
        scale: tokens.focus.scale.$value,
        ringWidthPx: Number.parseFloat(String(tokens.focus.ringWidth.$value).replace(/px$/i, "")) || 2,
        glowAlpha: tokens.focus.glowAlpha.$value,
      }
    : { scale: 1.06, ringWidthPx: 2, glowAlpha: 0.28 };
  const artwork = tokens.artwork
    ? {
        minContrast: tokens.artwork.minContrast.$value,
        scrimTop: tokens.artwork.scrimTop.$value,
        scrimMid: tokens.artwork.scrimMid.$value,
        scrimBottom: tokens.artwork.scrimBottom.$value,
        tonalSurfaceAlpha: tokens.artwork.tonalSurfaceAlpha.$value,
      }
    : { minContrast: 4.5, scrimTop: 0.32, scrimMid: 0.4, scrimBottom: 0.76, tonalSurfaceAlpha: 0.18 };
  const spatialDepth = tokens.spatialDepth || {
    perspectivePx: 1200,
    swayDurationMs: 24000,
    driftDurationMs: 34000,
    dimFlatThreshold: 0.55,
    dimRampStart: 0.85,
    rimAlphaDark: 0.14,
    rimAlphaLight: 0.45,
    subtle: { parallaxPhoneDp: 4, parallaxTvBgPx: 10, swayDeg: 1.5, coverTiltDeg: 2.5, focusTiltDeg: 1.8, shadowAlphaKey: 0.34, shadowAlphaAmbient: 0.2, elevationDp: 10 },
    cinema: { parallaxPhoneDp: 6, parallaxTvBgPx: 18, swayDeg: 2.4, coverTiltDeg: 4.5, focusTiltDeg: 2.5, shadowAlphaKey: 0.46, shadowAlphaAmbient: 0.28, elevationDp: 16 },
  };

  return `// Generated by scripts/generate_tokens.mjs from faserf-tokens.json — DO NOT EDIT DIRECTLY
// FaserF Design Tokens v${version}

export const FASERF_TOKENS_VERSION = ${JSON.stringify(version)} as const;

export interface FaserfSpringLinearCurve {
  readonly cssVar: string;
  readonly linear: string;
  readonly durationMs: number;
}

export interface FaserfPhysicsSpringSpec {
  readonly type: "spring";
  readonly stiffness: number;
  readonly damping: number;
  readonly dampingRatio: number;
  readonly mass: number;
  readonly durationMs: number;
  readonly linear: string;
  readonly visibilityThreshold?: number;
  readonly flingVelocityPx?: number;
  readonly backdropScale?: number;
  readonly target?: number;
  readonly popScale?: number;
  readonly kickDp?: number;
  readonly enterScale?: number;
  readonly longPressScale?: number;
}

export const FASERF_COLORS = ${serializeNestedMap({
    light: unwrapTheme(light),
    dark: unwrapTheme(dark),
    oled: unwrapTheme(oled, dark),
  })} as const;

export const FASERF_ECO_ACCENTS = ${serializeNestedMap(ecoMap)} as const;

export const FASERF_BRAND_PRESETS = ${serializeNestedMap(brandMap)} as const;

export const FASERF_MESH_COLORS = ${serializeFlatMap(meshMap)} as const;

export const FASERF_GLASS_TIERS = ${serializeNestedMap(glassTiers)} as const;

export const FASERF_DURATION_MS = ${serializeFlatMap(durations)} as const;

export const FASERF_EASING_BEZIER = ${serializeFlatMap(easings)} as const;

export const FASERF_EASING_CSS = ${serializeFlatMap(easingCss)} as const;

export const FASERF_SPRING_LINEAR = ${serializeNestedMap(springLinear)} as const satisfies Record<string, FaserfSpringLinearCurve>;

export const FASERF_PHYSICS_SPRINGS = ${serializeNestedMap(physicsSprings)} as const satisfies Record<string, FaserfPhysicsSpringSpec>;

export const FASERF_GENERATED_FOCUS_TOKENS = ${JSON.stringify(focus)} as const;

export const FASERF_GENERATED_ARTWORK_TOKENS = ${JSON.stringify(artwork)} as const;

export type FaserfSpatialDepthMode = "off" | "subtle" | "cinema";

export const FASERF_GENERATED_SPATIAL_DEPTH_TOKENS = ${JSON.stringify(spatialDepth)} as const;
`;
}
