#!/usr/bin/env node
/**
 * Generate the FaserF Dark Antigravity UI & CLI theme plugin
 * deterministically from @faserf/tokens (W3C DTCG JSON).
 *
 * Usage:
 *   node packages/faserf-agy-theme/scripts/generate-agy-theme.mjs
 *   node packages/faserf-agy-theme/scripts/generate-agy-theme.mjs --check
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const pkgRoot = path.resolve(__dirname, "..");
const repoRoot = path.resolve(pkgRoot, "..", "..");
const tokensPath = path.join(repoRoot, "frontend-template", "shared-tokens", "faserf-tokens.json");
const metaPath = path.join(repoRoot, "frontend-template", "shared-tokens", "faserf-meta.json");
const checkOnly = process.argv.includes("--check");

function parseOklch(input) {
  const m = String(input).trim().match(
    /^oklch\(\s*([\d.]+)\s+([\d.]+)\s+([\d.]+)(?:\s*\/\s*([\d.]+))?\s*\)$/i
  );
  if (!m) throw new Error(`Unsupported color format: ${input}`);
  return { l: Number(m[1]), c: Number(m[2]), h: Number(m[3]), a: m[4] !== undefined ? Number(m[4]) : 1 };
}

function oklchToSrgb({ l, c, h, a }) {
  const rad = (h * Math.PI) / 180;
  const aLab = c * Math.cos(rad);
  const bLab = c * Math.sin(rad);
  const l_ = l + 0.3963377774 * aLab + 0.2158037573 * bLab;
  const m_ = l - 0.1055613458 * aLab - 0.0638541728 * bLab;
  const s_ = l - 0.0894841775 * aLab - 1.291485548 * bLab;
  const l3 = l_ ** 3;
  const m3 = m_ ** 3;
  const s3 = s_ ** 3;
  const lin = [
    4.0767416621 * l3 - 3.3077115913 * m3 + 0.2309699292 * s3,
    -1.2684380046 * l3 + 2.6097574011 * m3 - 0.3413193965 * s3,
    -0.0041960863 * l3 - 0.7034186147 * m3 + 1.707614701 * s3,
  ];
  const encode = (v) => {
    const clamped = Math.max(0, Math.min(1, v));
    return clamped <= 0.0031308
      ? 12.92 * clamped
      : 1.055 * clamped ** (1 / 2.4) - 0.055;
  };
  return { r: encode(lin[0]), g: encode(lin[1]), b: encode(lin[2]), a: Math.max(0, Math.min(1, a)) };
}

function toHex(color, includeAlpha = false) {
  const b2h = (n) => Math.round(Math.max(0, Math.min(1, n)) * 255).toString(16).padStart(2, "0");
  const base = `#${b2h(color.r)}${b2h(color.g)}${b2h(color.b)}`;
  return includeAlpha ? `${base}${b2h(color.a)}` : base;
}

function oklchHex(val, alphaOverride) {
  const c = oklchToSrgb(parseOklch(val));
  if (alphaOverride !== undefined) return toHex({ ...c, a: alphaOverride }, true);
  return toHex(c, c.a < 1);
}

function hexToRgb(hex) {
  const h = hex.replace("#", "").slice(0, 6);
  return {
    r: parseInt(h.slice(0, 2), 16) / 255,
    g: parseInt(h.slice(2, 4), 16) / 255,
    b: parseInt(h.slice(4, 6), 16) / 255,
  };
}

function relLuminance(hex) {
  const lin = (c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
  const { r, g, b } = hexToRgb(hex);
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

function contrastRatio(fgHex, bgHex) {
  const l1 = relLuminance(fgHex);
  const l2 = relLuminance(bgHex);
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
}

function assertContrast(label, fg, bg, min) {
  const ratio = contrastRatio(fg, bg);
  if (ratio < min) {
    throw new Error(`WCAG contrast fail for ${label} (${fg} on ${bg}): ${ratio.toFixed(2)}:1 < ${min}:1`);
  }
}

function buildFiles() {
  const tokens = JSON.parse(fs.readFileSync(tokensPath, "utf8"));
  const meta = JSON.parse(fs.readFileSync(metaPath, "utf8"));
  const dark = tokens.color.theme.dark;
  const app = tokens.color.eco.app;
  const infra = tokens.color.eco.infra;
  const jellyfin = tokens.color.eco.jellyfin;

  const bg = oklchHex(dark.bg.$value);
  const sidebar = oklchHex(dark.bg.$value);
  const card = oklchHex(dark.surface.$value);
  const cardStrong = oklchHex(dark["surface-2"].$value);
  const fg = oklchHex(dark.text.$value);
  const muted = oklchHex(dark["text-muted"].$value);
  const primary = oklchHex(app["accent-text-dark"].$value);
  const primaryFg = oklchHex(app["on-accent"].$value);
  const link = oklchHex(app["accent-text-dark"].$value);
  const codeFg = oklchHex(infra["accent-text-dark"].$value);
  const success = oklchHex(dark.ok.$value);
  const warning = oklchHex(dark.warn.$value);
  const error = oklchHex(dark.err.$value);
  const violet = oklchHex(jellyfin["accent-text-dark"].$value);
  const homeGlow = oklchHex(app.accent.$value, 0.34);
  const border = "#ffffff1e";
  const cardBorder = "#ffffff22";
  const borderStrong = "#ffffff36";
  const cardBorderStrong = "#ffffff44";
  const commentHex = "#94a3b8";

  // Verify WCAG AA thresholds per Antigravity theme spec
  assertContrast("foreground/background", fg, bg, 4.5);
  assertContrast("foreground/card", fg, card, 4.5);
  assertContrast("primaryForeground/primary", primaryFg, primary, 4.5);
  assertContrast("codeForeground/background", codeFg, bg, 3.0);
  assertContrast("link/background", link, bg, 3.0);
  assertContrast("success/background", success, bg, 3.0);
  assertContrast("warning/background", warning, bg, 3.0);
  assertContrast("error/background", error, bg, 3.0);
  assertContrast("comment/background", commentHex, bg, 3.0);
  assertContrast("comment/card", commentHex, card, 3.0);

  const pluginJson = {
    name: "faserf-agy-theme",
    displayName: "FaserF Dark",
    version: meta.version,
    description:
      "Official FaserF v8 Dark UI theme generated from @faserf/tokens with indigo-blue accents and subtle animated Home & Chat SVG wallpapers.",
    logo: "assets/logo.svg",
    author: { name: "FaserF", url: "https://github.com/FaserF" },
    homepage: "https://github.com/FaserF/repo-template",
    repository: "https://github.com/FaserF/repo-template",
    suggestedPrompts: [
      "Preview the FaserF Dark theme accents and syntax colors",
      "Check WCAG contrast ratios for FaserF Dark tokens",
      "Regenerate @faserf/agy-theme from shared-tokens",
    ],
  };

  const themeJson = {
    id: "faserf-dark",
    label: "FaserF Dark",
    mode: "dark",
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
      sidebarStrong: "#070b14",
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
      tag: primary,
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
      home: { src: "assets/home.svg", rendering: "auto", opacity: 0.92 },
      chat: { src: "assets/chat.svg", rendering: "auto", opacity: 0.72 },
    },
  };

  const cliThemeJson = {
    name: "FaserF Dark",
    type: "dark",
    colors: {
      background: bg,
      surface: card,
      accent: primary,
      text: fg,
      muted,
      border: "#263042",
      success,
      warning,
      error,
    },
  };

  const homeSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <defs>
    <radialGradient id="orbA" cx="50%" cy="22%" r="55%">
      <stop offset="0%" stop-color="${oklchHex(app.accent.$value)}" stop-opacity="0.46"/>
      <stop offset="48%" stop-color="${oklchHex(app.accent.$value)}" stop-opacity="0.14"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbB" cx="76%" cy="38%" r="42%">
      <stop offset="0%" stop-color="${codeFg}" stop-opacity="0.24"/>
      <stop offset="55%" stop-color="${codeFg}" stop-opacity="0.06"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbC" cx="22%" cy="44%" r="40%">
      <stop offset="0%" stop-color="${violet}" stop-opacity="0.20"/>
      <stop offset="60%" stop-color="${violet}" stop-opacity="0.05"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <pattern id="grid" width="64" height="64" patternUnits="userSpaceOnUse">
      <path d="M 64 0 L 0 0 0 64" fill="none" stroke="#ffffff" stroke-opacity="0.032" stroke-width="1"/>
    </pattern>
    <linearGradient id="arc" x1="0%" y1="0%" x2="100%" y2="0%">
      <stop offset="0%" stop-color="${violet}" stop-opacity="0"/>
      <stop offset="45%" stop-color="${primary}" stop-opacity="0.45"/>
      <stop offset="72%" stop-color="${codeFg}" stop-opacity="0.32"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0"/>
    </linearGradient>
    <style>
      @keyframes driftA {
        0%, 100% { transform: translate(0px, 0px) scale(1); }
        50% { transform: translate(36px, -20px) scale(1.06); }
      }
      @keyframes driftB {
        0%, 100% { transform: translate(0px, 0px) scale(1); }
        50% { transform: translate(-42px, 24px) scale(1.08); }
      }
      @keyframes pulseArc {
        0%, 100% { opacity: 0.45; }
        50% { opacity: 0.85; }
      }
      .a { transform-origin: 50% 25%; animation: driftA 24s ease-in-out infinite; }
      .b { transform-origin: 72% 38%; animation: driftB 30s ease-in-out infinite; }
      .c { transform-origin: 24% 42%; animation: driftA 28s ease-in-out infinite reverse; }
      .arc { animation: pulseArc 16s ease-in-out infinite; }
      @media (prefers-reduced-motion: reduce) {
        .a, .b, .c, .arc { animation: none; }
      }
    </style>
  </defs>
  <rect width="1600" height="900" fill="${bg}"/>
  <g class="a"><rect width="1600" height="900" fill="url(#orbA)"/></g>
  <g class="b"><rect width="1600" height="900" fill="url(#orbB)"/></g>
  <g class="c"><rect width="1600" height="900" fill="url(#orbC)"/></g>
  <rect width="1600" height="900" fill="url(#grid)"/>
  <path class="arc" d="M -80 540 Q 800 180 1680 510" fill="none" stroke="url(#arc)" stroke-width="1.6"/>
  <path class="arc" d="M -80 610 Q 800 280 1680 580" fill="none" stroke="url(#arc)" stroke-width="0.9" stroke-opacity="0.55"/>
</svg>
`;

  const chatSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <defs>
    <radialGradient id="topGlow" cx="18%" cy="8%" r="48%">
      <stop offset="0%" stop-color="${oklchHex(app.accent.$value)}" stop-opacity="0.14"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="cornerGlow" cx="88%" cy="92%" r="46%">
      <stop offset="0%" stop-color="${codeFg}" stop-opacity="0.09"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <pattern id="dots" width="40" height="40" patternUnits="userSpaceOnUse">
      <circle cx="1" cy="1" r="0.85" fill="#ffffff" fill-opacity="0.032"/>
    </pattern>
    <style>
      @keyframes ambient {
        0%, 100% { opacity: 0.72; }
        50% { opacity: 1; }
      }
      .glow { animation: ambient 28s ease-in-out infinite; }
      @media (prefers-reduced-motion: reduce) {
        .glow { animation: none; opacity: 0.85; }
      }
    </style>
  </defs>
  <rect width="1600" height="900" fill="${bg}"/>
  <g class="glow">
    <rect width="1600" height="900" fill="url(#topGlow)"/>
    <rect width="1600" height="900" fill="url(#cornerGlow)"/>
  </g>
  <rect width="1600" height="900" fill="url(#dots)"/>
</svg>
`;

  const logoSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128">
  <defs>
    <linearGradient id="lg" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${primary}"/>
      <stop offset="100%" stop-color="${codeFg}"/>
    </linearGradient>
  </defs>
  <rect x="12" y="12" width="104" height="104" rx="24" fill="${card}" stroke="url(#lg)" stroke-width="6"/>
  <path d="M40 38h48v13H54v14h28v12H54v21H40V38z" fill="url(#lg)"/>
</svg>
`;

  return {
    "plugin.json": `${JSON.stringify(pluginJson, null, 2)}\n`,
    "themes/faserf-dark.json": `${JSON.stringify(themeJson, null, 2)}\n`,
    "cli/faserf-dark.json": `${JSON.stringify(cliThemeJson, null, 2)}\n`,
    "assets/home.svg": homeSvg,
    "assets/chat.svg": chatSvg,
    "assets/logo.svg": logoSvg,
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

if (checkOnly && drift) {
  process.exit(1);
}
console.log(checkOnly ? "[ok] faserf-agy-theme is up to date." : "[done] faserf-agy-theme generated.");
