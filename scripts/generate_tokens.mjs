#!/usr/bin/env node
/**
 * FaserF v5 Design Token Generator
 * Single source of truth: frontend-template/shared-tokens/faserf-tokens.json
 *
 * Emits:
 *   - frontend-template/shared-tokens/faserf-tokens.css
 *   - frontend-template/shared-tokens/faserf-themes.css
 *   - frontend-template/shared-tokens/faserf_tokens.dart
 *   - frontend-template/shared-tokens/faserf_tokens.kt
 *   - frontend-template/ha-ui/tokens.css.ts
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const ROOT = path.resolve(__dirname, "..");
const TOKENS_DIR = path.join(ROOT, "frontend-template", "shared-tokens");
const HA_UI_DIR = path.join(ROOT, "frontend-template", "ha-ui");
const SOURCE_PATH = path.join(TOKENS_DIR, "faserf-tokens.json");

const tokens = JSON.parse(fs.readFileSync(SOURCE_PATH, "utf-8"));
const VERSION = tokens.meta.version;

// ---------------------------------------------------------------------------
// OKLCH -> sRGB conversion (for Dart & Kotlin hex constants)
// ---------------------------------------------------------------------------
function parseOklch(str) {
  const m = String(str).match(
    /^oklch\(\s*([\d.]+)(%?)\s+([\d.]+)\s+([\d.]+)(?:\s*\/\s*([\d.]+))?\s*\)$/i
  );
  if (!m) {
    throw new Error(`Unsupported color format in faserf-tokens.json: ${str}`);
  }
  const L = m[2] === "%" ? parseFloat(m[1]) / 100 : parseFloat(m[1]);
  const C = parseFloat(m[3]);
  const H = parseFloat(m[4]);
  const alpha = m[5] !== undefined ? parseFloat(m[5]) : 1;
  return { L, C, H, alpha };
}

function linearToSrgb(x) {
  const v = Math.max(0, Math.min(1, x));
  return v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
}

function oklchToRgba(str) {
  const { L, C, H, alpha } = parseOklch(str);
  const hRad = (H * Math.PI) / 180;
  const a = C * Math.cos(hRad);
  const b = C * Math.sin(hRad);
  const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
  const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
  const s_ = L - 0.0894841775 * a - 1.291485548 * b;
  const l = l_ * l_ * l_;
  const m = m_ * m_ * m_;
  const s = s_ * s_ * s_;
  const lr = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
  const lg = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
  const lb = -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s;
  return {
    r: Math.round(linearToSrgb(lr) * 255),
    g: Math.round(linearToSrgb(lg) * 255),
    b: Math.round(linearToSrgb(lb) * 255),
    a: Math.round(Math.max(0, Math.min(1, alpha)) * 255),
  };
}

function toHex8(str) {
  const { r, g, b, a } = oklchToRgba(str);
  const h = (n) => n.toString(16).toUpperCase().padStart(2, "0");
  return `0x${h(a)}${h(r)}${h(g)}${h(b)}`;
}

function camelCase(str) {
  return str.replace(/-([a-z0-9])/g, (_, ch) => ch.toUpperCase());
}

function pascalCase(str) {
  const c = camelCase(str);
  return c.charAt(0).toUpperCase() + c.slice(1);
}

const light = tokens.color.theme.light;
const dark = tokens.color.theme.dark;
const oled = tokens.color.theme.oled;
const ecos = tokens.color.eco;
const defaultEco = ecos.app;

// ---------------------------------------------------------------------------
// 1. faserf-tokens.css
// ---------------------------------------------------------------------------
function generateTokensCss() {
  const semanticKeys = Object.keys(light);
  const semanticLines = semanticKeys.map(
    (k) => `    --faserf-${k}: light-dark(${light[k].$value}, ${dark[k].$value});`
  );

  const spaceLines = Object.entries(tokens.space).map(
    ([k, v]) => `    --faserf-space-${k}: ${v.$value};`
  );
  const textScaleLines = Object.entries(tokens.typography.scale).map(
    ([k, v]) => `    --faserf-text-${k}: ${v.$value};`
  );
  const leadingLines = Object.entries(tokens.typography.leading).map(
    ([k, v]) => `    --faserf-leading-${k}: ${v.$value};`
  );
  const radiusLines = Object.entries(tokens.radius).map(
    ([k, v]) => `    --faserf-radius-${k}: ${v.$value};`
  );
  const shadowLines = Object.entries(tokens.shadow).map(
    ([k, v]) => `    --faserf-shadow-${k}: ${v.$value};`
  );
  const durationLines = Object.entries(tokens.motion.duration).map(
    ([k, v]) => `    --faserf-duration-${k}: ${v.$value};`
  );
  const easeLines = Object.entries(tokens.motion.ease).map(
    ([k, v]) => `    --faserf-ease-${k}: ${v.$value};`
  );
  const zLines = Object.entries(tokens.z).map(
    ([k, v]) => `    --faserf-z-${k}: ${v.$value};`
  );
  const layoutLines = Object.entries(tokens.layout).map(
    ([k, v]) => `    --faserf-${k}: ${v.$value};`
  );

  const rampSteps = [
    ["50", "0.97", "calc(c * 0.14)"],
    ["100", "0.93", "calc(c * 0.25)"],
    ["200", "0.86", "calc(c * 0.45)"],
    ["300", "0.77", "calc(c * 0.68)"],
    ["400", "0.67", "calc(c * 0.88)"],
    ["500", "0.58", "c"],
    ["600", "0.50", "calc(c * 1.02)"],
    ["700", "0.42", "calc(c * 0.94)"],
    ["800", "0.34", "calc(c * 0.78)"],
    ["900", "0.26", "calc(c * 0.58)"],
    ["950", "0.19", "calc(c * 0.42)"],
  ];
  const rampLines = rampSteps.map(
    ([step, l, c]) =>
      `    --faserf-accent-${step}: oklch(from var(--faserf-accent) ${l} ${c} h);`
  );

  return `/* Generated by scripts/generate_tokens.mjs from faserf-tokens.json — DO NOT EDIT DIRECTLY */
/* FaserF Design Tokens v${VERSION} (W3C DTCG + OKLCH + light-dark()) */

@layer faserf.tokens, faserf.base, faserf.components, faserf.utilities;

/* Animatable Custom Properties */
@property --faserf-accent {
  syntax: "<color>";
  inherits: true;
  initial-value: ${defaultEco.accent.$value};
}

@property --faserf-bg {
  syntax: "<color>";
  inherits: true;
  initial-value: ${dark.bg.$value};
}

@property --faserf-surface {
  syntax: "<color>";
  inherits: true;
  initial-value: ${dark.surface.$value};
}

@property --faserf-accent-l {
  syntax: "<number>";
  inherits: true;
  initial-value: ${defaultEco.l};
}

@property --faserf-accent-c {
  syntax: "<number>";
  inherits: true;
  initial-value: ${defaultEco.c};
}

@property --faserf-accent-h {
  syntax: "<number>";
  inherits: true;
  initial-value: ${defaultEco.h};
}

@layer faserf.tokens {
  :root {
    color-scheme: light dark;

    /* Core Semantic Colors (auto via light-dark()) */
${semanticLines.join("\n")}

    /* Default Ecosystem Accent (app) */
    --faserf-accent-l: ${defaultEco.l};
    --faserf-accent-c: ${defaultEco.c};
    --faserf-accent-h: ${defaultEco.h};
    --faserf-accent: ${defaultEco.accent.$value};
    --faserf-accent-hover: oklch(from var(--faserf-accent) calc(l + 0.05) c h);
    --faserf-accent-active: oklch(from var(--faserf-accent) calc(l - 0.05) c h);
    --faserf-accent-soft: oklch(from var(--faserf-accent) l c h / 0.14);
    --faserf-on-accent: ${defaultEco["on-accent"].$value};
    --faserf-accent-text: light-dark(${defaultEco["accent-text-light"].$value}, ${defaultEco["accent-text-dark"].$value});
    --faserf-focus-ring: light-dark(${defaultEco["focus-ring-light"].$value}, ${defaultEco["focus-ring-dark"].$value});

    /* Relative-Color Accent Ramp (50..950) */
${rampLines.join("\n")}

    /* Spacing Scale */
${spaceLines.join("\n")}

    /* Typography */
    --faserf-font-sans: ${tokens.typography.fontFamily.sans.$value};
    --faserf-font-mono: ${tokens.typography.fontFamily.mono.$value};
${textScaleLines.join("\n")}
${leadingLines.join("\n")}

    /* Radii */
${radiusLines.join("\n")}

    /* Elevation Shadows */
${shadowLines.join("\n")}

    /* Motion */
${durationLines.join("\n")}
${easeLines.join("\n")}

    /* Z-Index Scale */
${zLines.join("\n")}

    /* Layout & Navigation Chrome Contract */
${layoutLines.join("\n")}
    --faserf-nav-position: top;
    --faserf-nav-blur: blur(24px) saturate(180%);
    --faserf-nav-bg: color-mix(in oklch, var(--faserf-surface) 78%, transparent);
    --faserf-footer-bg: color-mix(in oklch, var(--faserf-surface) 65%, transparent);
    --faserf-glass-blur: blur(28px) saturate(170%);
    --faserf-glass-blur-heavy: blur(40px) saturate(190%);
    --faserf-mesh-1: oklch(0.62 0.18 150 / 0.28);
    --faserf-mesh-2: oklch(0.55 0.20 275 / 0.24);
    --faserf-mesh-3: oklch(0.60 0.16 230 / 0.20);
    --faserf-density-pad: 1rem;
    --faserf-density-row: 3.25rem;

    /* Home Assistant 2026.12+ List Spacing Defaults */
    --ha-list-padding: 8px 0;
    --ha-list-gap: 4px;

    /* ── Deprecated v4 Aliases (remove in v6.0.0) ── */
    --faserf-surface-1: var(--faserf-bg);
    --faserf-surface-2: var(--faserf-surface);
    --faserf-surface-elevated: var(--faserf-surface-2);
    --faserf-text-primary: var(--faserf-text);
    --faserf-text-secondary: var(--faserf-text-muted);
    --faserf-hairline: var(--faserf-border);
    --faserf-hairline-strong: var(--faserf-border-strong);
    --faserf-inner-highlight: inset 0 1px 0 var(--faserf-glass-highlight);
    --faserf-accent-2: oklch(0.58 0.19 275);
    --faserf-accent-s: 17%;
    --faserf-accent-dark: var(--faserf-accent-active);
    --faserf-accent-light: var(--faserf-accent-hover);
    --faserf-accent-alpha: var(--faserf-accent-soft);
    --faserf-accent-glow: oklch(from var(--faserf-accent) l c h / 0.28);
    --faserf-radius-pill: var(--faserf-radius-full);
    --faserf-shadow-soft: var(--faserf-shadow-2);
    --faserf-shadow-float: var(--faserf-shadow-3);
    --faserf-shadow-glow: 0 10px 32px var(--faserf-accent-glow);
    --faserf-spring: var(--faserf-ease-emphasized);
    --faserf-spring-fast: var(--faserf-duration-fast) var(--faserf-ease-emphasized);
    --faserf-spring-slow: var(--faserf-duration-slow) var(--faserf-ease-emphasized);
    --faserf-spring-bounce: var(--faserf-ease-spring);
    --faserf-ease-nonlinear: cubic-bezier(0.8, 0, 0.2, 1);
    --faserf-ease-menu: cubic-bezier(0.2, 0.8, 0.2, 1);
    --faserf-sheet-bg: var(--faserf-glass-elevated);
    --faserf-sheet-shadow: 0 -10px 40px oklch(0 0 0 / 0.36);
    --faserf-fab-shadow: 0 10px 28px color-mix(in oklch, var(--faserf-accent) 36%, oklch(0 0 0 / 0.45));
    --faserf-gain: var(--faserf-ok);
    --faserf-gain-bg: var(--faserf-ok-soft);
    --faserf-loss: var(--faserf-err);
    --faserf-loss-bg: var(--faserf-err-soft);
    --faserf-neutral-pill: color-mix(in oklch, var(--faserf-text-muted) 14%, transparent);
    --faserf-theme-name: "FaserF v5 Auto";
  }
}

@layer faserf.utilities {
  .faserf-num {
    font-variant-numeric: tabular-nums;
    font-feature-settings: "tnum" 1, "lnum" 1;
  }

  .faserf-privacy-val {
    transition: filter var(--faserf-duration-fast) var(--faserf-ease-standard);
  }

  [data-faserf-privacy="hidden"] .faserf-privacy-val,
  .faserf-privacy-hidden .faserf-privacy-val {
    filter: blur(8px);
    user-select: none;
    pointer-events: none;
  }

  .faserf-gpu-layer {
    transform: translate3d(0, 0, 0);
    backface-visibility: hidden;
    will-change: transform, opacity;
    contain: layout style;
  }

  .faserf-virtual-card {
    content-visibility: auto;
    contain-intrinsic-size: auto 120px;
  }

  .faserf-touch-scroll {
    -webkit-overflow-scrolling: touch;
    overscroll-behavior: contain;
    touch-action: manipulation;
  }

  .faserf-spring {
    touch-action: manipulation;
    -webkit-tap-highlight-color: transparent;
    transition:
      transform var(--faserf-duration-slow) var(--faserf-ease-emphasized),
      opacity var(--faserf-duration-base) var(--faserf-ease-emphasized),
      background-color var(--faserf-duration-fast) var(--faserf-ease-standard),
      border-color var(--faserf-duration-fast) var(--faserf-ease-standard),
      box-shadow var(--faserf-duration-base) var(--faserf-ease-emphasized);
  }

  .faserf-glass {
    background: var(--faserf-glass-bg);
    border: 1px solid var(--faserf-glass-border);
    box-shadow: inset 0 1px 0 var(--faserf-glass-highlight), var(--faserf-shadow-2);
    backdrop-filter: var(--faserf-glass-blur);
    -webkit-backdrop-filter: var(--faserf-glass-blur);
  }

  .faserf-glass-elevated {
    background: var(--faserf-glass-surface-3, var(--faserf-glass-elevated));
    border: 1px solid var(--faserf-glass-border-strong, var(--faserf-glass-border));
    box-shadow: inset 0 1px 0 var(--faserf-glass-highlight), var(--faserf-shadow-3);
    backdrop-filter: var(--faserf-glass-blur-heavy, var(--faserf-glass-blur));
    -webkit-backdrop-filter: var(--faserf-glass-blur-heavy, var(--faserf-glass-blur));
  }

  @keyframes faserf-nonlinear-spin {
    0% {
      transform: rotate(0deg);
    }
    100% {
      transform: rotate(360deg);
    }
  }

  @keyframes faserf-nonlinear-pulse {
    0%, 80%, 100% {
      transform: scale(0.6);
      opacity: 0.4;
    }
    40% {
      transform: scale(1);
      opacity: 1;
    }
  }

  .faserf-nonlinear-spin {
    animation: faserf-nonlinear-spin 1.05s cubic-bezier(0.65, 0.05, 0.36, 1) infinite;
    will-change: transform;
  }

  .faserf-nonlinear-pulse {
    animation: faserf-nonlinear-pulse 1.2s cubic-bezier(0.65, 0.05, 0.36, 1) infinite;
    will-change: transform, opacity;
  }

  [data-density="compact"] {
    --faserf-density-pad: 0.625rem;
    --faserf-density-row: 2.5rem;
  }

  [data-amoled="true"] {
    color-scheme: dark;
    --faserf-bg: oklch(0 0 0);
    --faserf-surface: oklch(0.09 0.005 265);
    --faserf-surface-2: oklch(0.13 0.008 265);
    --faserf-surface-3: oklch(0.18 0.010 265);
    --faserf-glass-surface-1: oklch(1 0 0 / 0.03);
    --faserf-glass-surface-2: oklch(1 0 0 / 0.055);
    --faserf-glass-surface-3: oklch(0.07 0.004 265 / 0.92);
  }

  .faserf-card-interactive {
    transition:
      transform var(--faserf-duration-base) var(--faserf-ease-emphasized),
      border-color var(--faserf-duration-fast) var(--faserf-ease-standard),
      box-shadow var(--faserf-duration-base) var(--faserf-ease-emphasized),
      background-color var(--faserf-duration-fast) var(--faserf-ease-standard);
  }

  .faserf-card-interactive:hover {
    transform: translate3d(0, -2px, 0);
    border-color: color-mix(in oklch, var(--faserf-accent) 45%, var(--faserf-glass-border));
    box-shadow: inset 0 1px 0 var(--faserf-glass-highlight), var(--faserf-shadow-3), 0 0 24px var(--faserf-accent-soft);
  }

  .faserf-reveal {
    opacity: 0;
    transform: translate3d(0, 18px, 0) scale(0.985);
    transition:
      opacity 540ms var(--faserf-ease-emphasized),
      transform 540ms var(--faserf-ease-emphasized);
    will-change: transform, opacity;
  }

  .faserf-reveal.is-visible {
    opacity: 1;
    transform: translate3d(0, 0, 0) scale(1);
  }

  @keyframes faserf-shimmer {
    0% { transform: translate3d(-100%, 0, 0); }
    100% { transform: translate3d(100%, 0, 0); }
  }

  .faserf-skeleton {
    position: relative;
    overflow: hidden;
    background: var(--faserf-surface-2);
  }

  .faserf-skeleton::after {
    content: "";
    position: absolute;
    inset: 0;
    background: linear-gradient(90deg, transparent 0%, color-mix(in oklch, var(--faserf-text) 10%, transparent) 50%, transparent 100%);
    animation: faserf-shimmer 1.35s var(--faserf-ease-emphasized) infinite;
    will-change: transform;
  }

  @keyframes faserf-tab-enter {
    from { opacity: 0; transform: translate3d(0, 8px, 0); }
    to { opacity: 1; transform: translate3d(0, 0, 0); }
  }

  .faserf-tab-enter {
    animation: faserf-tab-enter var(--faserf-duration-base) var(--faserf-ease-emphasized) both;
  }

  .faserf-low-perf,
  .faserf-low-perf *,
  .low-perf,
  .low-perf * {
    transition: none !important;
    animation: none !important;
  }

  .faserf-low-perf .faserf-glass,
  .low-perf .faserf-glass {
    backdrop-filter: none !important;
    -webkit-backdrop-filter: none !important;
    background-color: var(--faserf-surface) !important;
  }
}
`;
}

// ---------------------------------------------------------------------------
// 2. faserf-themes.css
// ---------------------------------------------------------------------------
function generateThemesCss() {
  const ecoBlocks = Object.entries(ecos).map(([name, e]) => `  [data-faserf-eco="${name}"] {
    --faserf-accent-l: ${e.l};
    --faserf-accent-c: ${e.c};
    --faserf-accent-h: ${e.h};
    --faserf-accent: ${e.accent.$value};
    --faserf-on-accent: ${e["on-accent"].$value};
    --faserf-accent-text: light-dark(${e["accent-text-light"].$value}, ${e["accent-text-dark"].$value});
    --faserf-focus-ring: light-dark(${e["focus-ring-light"].$value}, ${e["focus-ring-dark"].$value});
  }`);

  const oledVars = Object.entries(oled)
    .map(([k, v]) => `    --faserf-${k}: ${v.$value};`)
    .join("\n");

  const lightVars = Object.entries(light)
    .map(([k, v]) => `    --faserf-${k}: ${v.$value};`)
    .join("\n");

  const darkVars = Object.entries(dark)
    .map(([k, v]) => `    --faserf-${k}: ${v.$value};`)
    .join("\n");

  return `/* Generated by scripts/generate_tokens.mjs from faserf-tokens.json — DO NOT EDIT DIRECTLY */
/* FaserF Themes, Eco Accents, Fonts & Accessibility Modes v${VERSION} */

/* Self-hosted Variable Fonts (IBM Plex Sans Variable + IBM Plex Mono) */
@font-face {
  font-family: "IBM Plex Sans Variable";
  font-style: normal;
  font-weight: 100 700;
  font-display: swap;
  src: url("./fonts/ibm-plex-sans-latin-var.woff2") format("woff2");
}

@font-face {
  font-family: "IBM Plex Sans";
  font-style: normal;
  font-weight: 100 700;
  font-display: swap;
  src: url("./fonts/ibm-plex-sans-latin-var.woff2") format("woff2");
}

@font-face {
  font-family: "IBM Plex Mono";
  font-style: normal;
  font-weight: 400;
  font-display: swap;
  src: url("./fonts/ibm-plex-mono-latin-400.woff2") format("woff2");
}

@font-face {
  font-family: "IBM Plex Mono";
  font-style: normal;
  font-weight: 500;
  font-display: swap;
  src: url("./fonts/ibm-plex-mono-latin-500.woff2") format("woff2");
}

@layer faserf.tokens {
  html[data-faserf-theme="auto"],
  [data-faserf-theme="auto"] {
    color-scheme: light dark;
    --faserf-theme-name: "FaserF Auto";
  }

  /* Light (incl. legacy v4 minimal -> light) */
  html[data-faserf-theme="light"],
  [data-faserf-theme="light"],
  [data-theme="light"],
  [data-faserf-theme="minimal"],
  [data-theme="minimal"] {
    color-scheme: light;
    --faserf-theme-name: "FaserF Light";
${lightVars}
    --primary-background-color: var(--faserf-bg);
    --ha-panel-background: var(--faserf-bg);
    --ha-panel-toolbar-background: var(--faserf-glass-elevated);
    --card-background-color: var(--faserf-surface);
    --ha-card-background: var(--faserf-surface);
    --secondary-background-color: var(--faserf-surface-2);
    --primary-text-color: var(--faserf-text);
    --secondary-text-color: var(--faserf-text-muted);
    --divider-color: var(--faserf-border);
  }

  /* Dark (incl. legacy v4 glass -> dark) */
  html[data-faserf-theme="dark"],
  [data-faserf-theme="dark"],
  [data-theme="dark"],
  [data-faserf-theme="glass"],
  [data-theme="glass"] {
    color-scheme: dark;
    --faserf-theme-name: "FaserF Dark";
${darkVars}
    --primary-background-color: var(--faserf-bg);
    --ha-panel-background: var(--faserf-bg);
    --ha-panel-toolbar-background: var(--faserf-glass-elevated);
    --card-background-color: var(--faserf-surface);
    --ha-card-background: var(--faserf-surface);
    --secondary-background-color: var(--faserf-surface-2);
    --primary-text-color: var(--faserf-text);
    --secondary-text-color: var(--faserf-text-muted);
    --divider-color: var(--faserf-border);
  }

  /* OLED modifier (effective in dark mode only) + legacy oled selector */
  html[data-faserf-theme="dark"][data-faserf-oled],
  [data-faserf-theme="dark"][data-faserf-oled],
  [data-theme="dark"][data-faserf-oled],
  html[data-faserf-theme="oled"],
  [data-faserf-theme="oled"],
  [data-theme="oled"] {
    color-scheme: dark;
    --faserf-theme-name: "FaserF OLED";
${oledVars}
    --primary-background-color: var(--faserf-bg);
    --ha-panel-background: var(--faserf-bg);
    --card-background-color: var(--faserf-surface);
    --ha-card-background: var(--faserf-surface);
    --secondary-background-color: var(--faserf-surface-2);
    --primary-text-color: var(--faserf-text);
    --secondary-text-color: var(--faserf-text-muted);
    --divider-color: var(--faserf-border);
  }

  @media (prefers-color-scheme: dark) {
    html[data-faserf-theme="auto"][data-faserf-oled],
    [data-faserf-theme="auto"][data-faserf-oled] {
      color-scheme: dark;
      --faserf-theme-name: "FaserF OLED";
${oledVars}
      --primary-background-color: var(--faserf-bg);
      --ha-panel-background: var(--faserf-bg);
      --card-background-color: var(--faserf-surface);
      --ha-card-background: var(--faserf-surface);
    }
  }

  /* Ecosystem Accents */
${ecoBlocks.join("\n\n")}

  /* Legacy v4 accent selectors mapped to v5 eco tokens */
  [data-faserf-accent="cyan"] {
    --faserf-accent: ${ecos.ha.accent.$value};
    --faserf-on-accent: ${ecos.ha["on-accent"].$value};
  }
  [data-faserf-accent="emerald"] {
    --faserf-accent: ${ecos.nexscore.accent.$value};
    --faserf-on-accent: ${ecos.nexscore["on-accent"].$value};
  }
  [data-faserf-accent="indigo"] {
    --faserf-accent: ${ecos.app.accent.$value};
    --faserf-on-accent: ${ecos.app["on-accent"].$value};
  }
  [data-faserf-accent="amber"] {
    --faserf-accent: ${ecos.switchcraft.accent.$value};
    --faserf-on-accent: ${ecos.switchcraft["on-accent"].$value};
  }
  [data-faserf-accent="coral"] {
    --faserf-accent: oklch(0.60 0.21 15);
    --faserf-on-accent: oklch(0.99 0 0);
  }

  /* High-Contrast Preference */
  @media (prefers-contrast: more) {
    :root {
      --faserf-border: var(--faserf-border-strong);
      --faserf-text-muted: var(--faserf-text);
      --faserf-glass-bg: var(--faserf-surface);
      --faserf-glass-elevated: var(--faserf-surface-2);
      --faserf-glass-blur: none;
    }
  }

  /* Forced Colors / Windows High Contrast Mode */
  @media (forced-colors: active) {
    :root {
      --faserf-bg: Canvas;
      --faserf-surface: Canvas;
      --faserf-surface-2: Canvas;
      --faserf-surface-3: Canvas;
      --faserf-text: CanvasText;
      --faserf-text-muted: CanvasText;
      --faserf-text-subtle: GrayText;
      --faserf-border: ButtonBorder;
      --faserf-border-strong: Highlight;
      --faserf-accent: Highlight;
      --faserf-on-accent: HighlightText;
      --faserf-accent-text: LinkText;
      --faserf-focus-ring: Highlight;
      --faserf-glass-bg: Canvas;
      --faserf-glass-elevated: Canvas;
      --faserf-glass-border: ButtonBorder;
      --faserf-glass-blur: none;
    }
  }
}
`;
}

// ---------------------------------------------------------------------------
// 3. faserf_tokens.dart (Flutter ThemeData-friendly)
// ---------------------------------------------------------------------------
function generateDart() {
  const ecoEntries = Object.entries(ecos)
    .map(
      ([name, e]) => `  static const FaserfEcoAccent ${name} = FaserfEcoAccent(
    accent: Color(${toHex8(e.accent.$value)}),
    onAccent: Color(${toHex8(e["on-accent"].$value)}),
    accentTextLight: Color(${toHex8(e["accent-text-light"].$value)}),
    accentTextDark: Color(${toHex8(e["accent-text-dark"].$value)}),
  );`
    )
    .join("\n");

  const themeBlock = (cls, obj, fallback = {}) => {
    const merged = { ...fallback, ...obj };
    const lines = Object.entries(merged)
      .filter(([k]) => !k.startsWith("glass-"))
      .map(([k, v]) => `  static const Color ${camelCase(k)} = Color(${toHex8(v.$value)});`);
    return `abstract final class ${cls} {\n${lines.join("\n")}\n}`;
  };

  return `// Generated by scripts/generate_tokens.mjs from faserf-tokens.json — DO NOT EDIT DIRECTLY
// FaserF Design Tokens v${VERSION} for Flutter

import 'package:flutter/animation.dart';
import 'package:flutter/material.dart';

class FaserfEcoAccent {
  const FaserfEcoAccent({
    required this.accent,
    required this.onAccent,
    required this.accentTextLight,
    required this.accentTextDark,
  });

  final Color accent;
  final Color onAccent;
  final Color accentTextLight;
  final Color accentTextDark;
}

abstract final class FaserfEcoAccents {
${ecoEntries}
}

${themeBlock("FaserfLightColors", light)}

${themeBlock("FaserfDarkColors", dark)}

${themeBlock("FaserfOledColors", oled, dark)}

abstract final class FaserfColors {
  static const Color backgroundDark = FaserfDarkColors.bg;
  static const Color backgroundOled = FaserfOledColors.bg;
  static const Color backgroundLight = FaserfLightColors.bg;
  static const Color surfaceDark = FaserfDarkColors.surface;
  static const Color surfaceOled = FaserfOledColors.surface;
  static const Color surfaceLight = FaserfLightColors.surface;
  static const Color accentDefault = Color(${toHex8(defaultEco.accent.$value)});
  static const Color accentHa = Color(${toHex8(ecos.ha.accent.$value)});
  static const Color accentJellyfin = Color(${toHex8(ecos.jellyfin.accent.$value)});
  static const Color accentInfra = Color(${toHex8(ecos.infra.accent.$value)});
  static const Color accentNexscore = Color(${toHex8(ecos.nexscore.accent.$value)});
  static const Color accentSwitchcraft = Color(${toHex8(ecos.switchcraft.accent.$value)});
}

abstract final class FaserfMotion {
  static const Cubic easeStandard = Cubic(0.2, 0.0, 0.0, 1.0);
  static const Cubic easeEmphasized = Cubic(0.22, 1.0, 0.36, 1.0);
  static const Cubic easeSpring = Cubic(0.34, 1.56, 0.64, 1.0);

  static const Duration fast = Duration(milliseconds: 160);
  static const Duration base = Duration(milliseconds: 240);
  static const Duration slow = Duration(milliseconds: 360);
}

abstract final class FaserfRadius {
  static const double xs = 6.0;
  static const double sm = 10.0;
  static const double md = 14.0;
  static const double lg = 18.0;
  static const double xl = 24.0;
  static const double full = 9999.0;
}

abstract final class FaserfThemeData {
  static ThemeData build({
    required Brightness brightness,
    FaserfEcoAccent eco = FaserfEcoAccents.app,
    bool oled = false,
  }) {
    final bool isDark = brightness == Brightness.dark;
    final Color bg = isDark
        ? (oled ? FaserfOledColors.bg : FaserfDarkColors.bg)
        : FaserfLightColors.bg;
    final Color surface = isDark
        ? (oled ? FaserfOledColors.surface : FaserfDarkColors.surface)
        : FaserfLightColors.surface;
    final Color text = isDark
        ? (oled ? FaserfOledColors.text : FaserfDarkColors.text)
        : FaserfLightColors.text;
    return ThemeData(
      useMaterial3: true,
      brightness: brightness,
      scaffoldBackgroundColor: bg,
      colorScheme: ColorScheme(
        brightness: brightness,
        primary: eco.accent,
        onPrimary: eco.onAccent,
        secondary: isDark ? eco.accentTextDark : eco.accentTextLight,
        onSecondary: eco.onAccent,
        error: isDark ? FaserfDarkColors.err : FaserfLightColors.err,
        onError: isDark ? FaserfDarkColors.onErr : FaserfLightColors.onErr,
        surface: surface,
        onSurface: text,
      ),
    );
  }
}
`;
}

// ---------------------------------------------------------------------------
// 4. faserf_tokens.kt (Jetpack Compose)
// ---------------------------------------------------------------------------
function generateKotlin() {
  const ecoEntries = Object.entries(ecos)
    .map(
      ([name, e]) => `    val ${pascalCase(name)} = FaserfEcoAccent(
        accent = Color(${toHex8(e.accent.$value)}),
        onAccent = Color(${toHex8(e["on-accent"].$value)}),
        accentTextLight = Color(${toHex8(e["accent-text-light"].$value)}),
        accentTextDark = Color(${toHex8(e["accent-text-dark"].$value)}),
    )`
    )
    .join("\n");

  const colorObj = (name, obj, fallback = {}) => {
    const merged = { ...fallback, ...obj };
    const lines = Object.entries(merged)
      .filter(([k]) => !k.startsWith("glass-"))
      .map(([k, v]) => `    val ${pascalCase(k)} = Color(${toHex8(v.$value)})`);
    return `object ${name} {\n${lines.join("\n")}\n}`;
  };

  return `// Generated by scripts/generate_tokens.mjs from faserf-tokens.json — DO NOT EDIT DIRECTLY
// FaserF Design Tokens v${VERSION} for Jetpack Compose

package de.faserf.tokens

import androidx.compose.ui.graphics.Color

data class FaserfEcoAccent(
    val accent: Color,
    val onAccent: Color,
    val accentTextLight: Color,
    val accentTextDark: Color,
)

object FaserfEcoAccents {
${ecoEntries}
}

${colorObj("FaserfLightColors", light)}

${colorObj("FaserfDarkColors", dark)}

${colorObj("FaserfOledColors", oled, dark)}
`;
}

// ---------------------------------------------------------------------------
// 5. frontend-template/ha-ui/tokens.css.ts (Lit css, zero hardcoded hex)
// ---------------------------------------------------------------------------
function generateHaUiTokensTs() {
  return `// Generated by scripts/generate_tokens.mjs from faserf-tokens.json — DO NOT EDIT DIRECTLY
import { css } from "lit";

export type FaserfThemeId = "auto" | "light" | "dark" | "glass" | "oled" | "minimal";

export const FASERF_THEMES: ReadonlyArray<{ id: FaserfThemeId; label: string }> = [
  { id: "auto", label: "Auto" },
  { id: "light", label: "Light" },
  { id: "dark", label: "Dark" },
  { id: "oled", label: "OLED Dark" },
];

const THEME_STORAGE_KEY = "faserf-theme";
const OLED_STORAGE_KEY = "faserf-oled";
const PRIVACY_STORAGE_KEY = "faserf_privacy_hidden";

/** Read persisted per-device privacy mask state (defaults to false). */
export function getStoredFaserfPrivacy(): boolean {
  try {
    return globalThis.localStorage?.getItem(PRIVACY_STORAGE_KEY) === "1";
  } catch {
    return false;
  }
}

/** Persist and apply privacy blur mask attribute onto a panel host element. */
export function setStoredFaserfPrivacy(hidden: boolean, host?: HTMLElement | null): boolean {
  try {
    globalThis.localStorage?.setItem(PRIVACY_STORAGE_KEY, hidden ? "1" : "0");
  } catch {
    // Ignore storage restrictions
  }
  if (host) {
    if (hidden) {
      host.setAttribute("data-faserf-privacy", "hidden");
    } else {
      host.removeAttribute("data-faserf-privacy");
    }
  }
  return hidden;
}

/** Read persisted per-device FaserF UI theme preset (defaults to "auto"). */
export function getStoredFaserfTheme(): FaserfThemeId {
  try {
    const raw = globalThis.localStorage?.getItem(THEME_STORAGE_KEY);
    if (raw === "auto" || raw === "light" || raw === "dark") return raw;
    if (raw === "glass" || raw === "oled") return "dark";
    if (raw === "minimal") return "light";
  } catch {
    // Storage unavailable in restricted WebViews
  }
  return "auto";
}

/** Persist and apply FaserF theme preset onto a panel host element. */
export function setStoredFaserfTheme(theme: FaserfThemeId, host?: HTMLElement | null): FaserfThemeId {
  const normalized =
    theme === "glass" || theme === "oled"
      ? "dark"
      : theme === "minimal"
        ? "light"
        : theme;
  const oled = theme === "oled";
  try {
    globalThis.localStorage?.setItem(THEME_STORAGE_KEY, normalized);
    if (oled) {
      globalThis.localStorage?.setItem(OLED_STORAGE_KEY, "1");
    }
  } catch {
    // Ignore storage quota / sandbox restrictions
  }
  if (host) {
    host.setAttribute("data-faserf-theme", normalized);
    if (oled) {
      host.setAttribute("data-faserf-oled", "");
    }
  }
  return normalized;
}

/**
 * FaserF v${VERSION} HA-Native Lit Design Tokens.
 * Zero hardcoded hex fallbacks; consumes --faserf-* v5 tokens and lets HA
 * --primary-color override the accent only when [data-faserf-eco] is absent.
 */
export const haUiTokens = css\`
  :host {
    color-scheme: light dark;
    --ha-ui-spring: var(--faserf-ease-emphasized, cubic-bezier(0.22, 1, 0.36, 1));
    --ha-ui-spring-fast: var(--faserf-duration-fast, 160ms) var(--ha-ui-spring);
    --ha-ui-spring-slow: var(--faserf-duration-slow, 360ms) var(--ha-ui-spring);

    --ha-ui-glass-bg: var(--faserf-glass-bg, color-mix(in oklch, var(--ha-card-background, var(--card-background-color, Canvas)) 78%, transparent));
    --ha-ui-glass-elevated: var(--faserf-glass-elevated, color-mix(in oklch, var(--ha-card-background, var(--card-background-color, Canvas)) 90%, transparent));
    --ha-ui-glass-border: var(--faserf-glass-border, var(--ha-card-border-color, color-mix(in oklch, var(--primary-text-color, CanvasText) 12%, transparent)));
    --ha-ui-glass-highlight: inset 0 1px 0 var(--faserf-glass-highlight, color-mix(in oklch, var(--primary-text-color, CanvasText) 8%, transparent));
    --ha-ui-glass-blur: var(--faserf-glass-blur, blur(26px) saturate(170%));
    --ha-ui-shadow-soft: var(--faserf-shadow-2, 0 6px 20px oklch(0 0 0 / 0.14));
    --ha-ui-shadow-float: var(--faserf-shadow-3, 0 14px 36px oklch(0 0 0 / 0.24));
    --ha-ui-focus-ring: 0 0 0 2px var(--faserf-focus-ring, Highlight);
    --ha-list-padding: 8px 0;
    --ha-list-gap: 4px;
    --ha-ui-hairline: var(--faserf-border, color-mix(in oklch, var(--primary-text-color, CanvasText) 10%, transparent));
    --ha-ui-hairline-strong: var(--faserf-border-strong, color-mix(in oklch, var(--primary-text-color, CanvasText) 22%, transparent));
    --ha-ui-sheet-bg: var(--faserf-glass-elevated, var(--ha-card-background, var(--card-background-color, Canvas)));
    --ha-ui-gain: var(--faserf-ok, oklch(0.72 0.16 150));
    --ha-ui-gain-bg: var(--faserf-ok-soft, oklch(0.72 0.16 150 / 0.16));
    --ha-ui-loss: var(--faserf-err, oklch(0.68 0.19 25));
    --ha-ui-loss-bg: var(--faserf-err-soft, oklch(0.68 0.19 25 / 0.16));
  }

  /* Allow HA --primary-color to override accent ONLY when data-faserf-eco is absent */
  :host(:not([data-faserf-eco])) {
    --faserf-accent: var(--primary-color, ${ecos.ha.accent.$value});
  }

  .privacy-val,
  .faserf-privacy-val {
    transition: filter var(--faserf-duration-fast, 160ms) ease;
  }

  :host([data-faserf-privacy="hidden"]) .privacy-val,
  :host([data-faserf-privacy="hidden"]) .faserf-privacy-val {
    filter: blur(8px);
    user-select: none;
    pointer-events: none;
  }

  .faserf-num,
  .num {
    font-variant-numeric: tabular-nums;
    font-feature-settings: "tnum" 1, "lnum" 1;
  }

  :host([data-faserf-theme="light"]),
  :host([data-faserf-theme="minimal"]) {
    color-scheme: light;
    --primary-background-color: var(--faserf-bg, ${light.bg.$value});
    --ha-panel-background: var(--faserf-bg, ${light.bg.$value});
    --card-background-color: var(--faserf-surface, ${light.surface.$value});
    --ha-card-background: var(--faserf-surface, ${light.surface.$value});
    --primary-text-color: var(--faserf-text, ${light.text.$value});
    --secondary-text-color: var(--faserf-text-muted, ${light["text-muted"].$value});
    --divider-color: var(--faserf-border, ${light.border.$value});
  }

  :host([data-faserf-theme="dark"]),
  :host([data-faserf-theme="glass"]) {
    color-scheme: dark;
    --primary-background-color: var(--faserf-bg, ${dark.bg.$value});
    --ha-panel-background: var(--faserf-bg, ${dark.bg.$value});
    --card-background-color: var(--faserf-surface, ${dark.surface.$value});
    --ha-card-background: var(--faserf-surface, ${dark.surface.$value});
    --primary-text-color: var(--faserf-text, ${dark.text.$value});
    --secondary-text-color: var(--faserf-text-muted, ${dark["text-muted"].$value});
    --divider-color: var(--faserf-border, ${dark.border.$value});
  }

  :host([data-faserf-theme="dark"][data-faserf-oled]),
  :host([data-faserf-theme="oled"]) {
    color-scheme: dark;
    --primary-background-color: var(--faserf-bg, ${oled.bg.$value});
    --ha-panel-background: var(--faserf-bg, ${oled.bg.$value});
    --card-background-color: var(--faserf-surface, ${oled.surface.$value});
    --ha-card-background: var(--faserf-surface, ${oled.surface.$value});
    --primary-text-color: var(--faserf-text, ${oled.text.$value});
    --secondary-text-color: var(--faserf-text-muted, ${oled["text-muted"].$value});
    --divider-color: var(--faserf-border, ${oled.border.$value});
  }

  .gpu-layer {
    transform: translate3d(0, 0, 0);
    backface-visibility: hidden;
    will-change: transform, opacity;
    contain: layout style;
  }

  .ha-ui-spring {
    touch-action: manipulation;
    -webkit-tap-highlight-color: transparent;
    transition:
      transform var(--ha-ui-spring-slow),
      opacity var(--faserf-duration-base, 240ms) var(--ha-ui-spring),
      border-color var(--faserf-duration-fast, 160ms) ease,
      background-color var(--faserf-duration-fast, 160ms) ease,
      box-shadow var(--faserf-duration-fast, 160ms) ease;
  }

  :where(a, button, input, select, textarea, [tabindex]):focus-visible {
    outline: 2px solid var(--faserf-focus-ring, Highlight);
    outline-offset: 2px;
  }

  @keyframes ha-tab-enter {
    from { opacity: 0; transform: translate3d(0, 8px, 0); }
    to { opacity: 1; transform: translate3d(0, 0, 0); }
  }

  .ha-tab-enter {
    animation: ha-tab-enter var(--faserf-duration-base, 240ms) var(--ha-ui-spring) both;
  }

  @keyframes ha-modal-in {
    from { opacity: 0; transform: translate3d(0, 12px, 0) scale(0.985); }
    to { opacity: 1; transform: translate3d(0, 0, 0) scale(1); }
  }

  @keyframes ha-nl-spin {
    0% { transform: rotate(0deg); }
    50% { transform: rotate(270deg); }
    100% { transform: rotate(360deg); }
  }

  @keyframes ha-nl-pulse {
    0%, 100% { opacity: 0.35; transform: scale(0.95); }
    50% { opacity: 1; transform: scale(1.08); }
  }

  .ha-nl-spinner {
    display: inline-block;
    width: 24px;
    height: 24px;
    border-radius: var(--faserf-radius-full, 9999px);
    border: 2.5px solid var(--faserf-accent, currentColor);
    border-top-color: transparent;
    animation: ha-nl-spin 1.4s cubic-bezier(0.8, 0, 0.2, 1) infinite;
    will-change: transform;
  }

  .ha-nl-dots {
    display: inline-flex;
    align-items: center;
    gap: 5px;
  }

  .ha-nl-dot {
    width: 7px;
    height: 7px;
    border-radius: var(--faserf-radius-full, 9999px);
    background: var(--faserf-accent, currentColor);
    animation: ha-nl-pulse 1.8s cubic-bezier(0.25, 0.8, 0.25, 1) infinite;
  }

  :host(.faserf-low-perf) *,
  :host(.low-perf) * {
    animation: none !important;
    transition: none !important;
    backdrop-filter: none !important;
    -webkit-backdrop-filter: none !important;
  }

  @media (prefers-reduced-motion: reduce) {
    .ha-ui-spring,
    .ha-tab-enter,
    .ha-skeleton,
    .ha-ui-skeleton,
    .ha-ui-skeleton::after,
    .ha-nl-spinner,
    .ha-nl-dot {
      animation: none !important;
      transition: none !important;
    }
  }
\`;
`;
}

// ---------------------------------------------------------------------------
// Write outputs (UTF-8, LF line endings)
// ---------------------------------------------------------------------------
const outputs = [
  [path.join(TOKENS_DIR, "faserf-tokens.css"), generateTokensCss()],
  [path.join(TOKENS_DIR, "faserf-themes.css"), generateThemesCss()],
  [path.join(TOKENS_DIR, "faserf_tokens.dart"), generateDart()],
  [path.join(TOKENS_DIR, "faserf_tokens.kt"), generateKotlin()],
  [path.join(HA_UI_DIR, "tokens.css.ts"), generateHaUiTokensTs()],
];

for (const [filePath, content] of outputs) {
  fs.writeFileSync(filePath, content.replace(/\r\n/g, "\n"), "utf-8");
  console.log(`wrote ${path.relative(ROOT, filePath)}`);
}
