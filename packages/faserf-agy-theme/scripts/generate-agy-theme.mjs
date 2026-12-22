#!/usr/bin/env node
/**
 * Generate the FaserF Dark v2 Antigravity UI & CLI theme plugin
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
  const jellyfin = tokens.color.eco.jellyfin;

  // Deep obsidian-navy surfaces & royal cobalt-indigo primary (#3b5bdb)
  const bg = "#070b14";
  const sidebar = "#060911";
  const card = "#0e1422";
  const cardStrong = "#151e30";
  const fg = "#eef2f9";
  const muted = "#8e9eb5";
  const primary = "#3b5bdb";
  const primaryFg = "#f8fafc";
  const link = "#6d8dff";
  const codeFg = "#56b6c2";
  const success = oklchHex(dark.ok.$value);
  const warning = oklchHex(dark.warn.$value);
  const error = oklchHex(dark.err.$value);
  const violet = oklchHex(jellyfin["accent-text-dark"].$value);

  // 3-tier FaserF glassmorphism borders & atmospheric glow
  const homeGlow = "#3b5bdb5c";
  const border = "#ffffff1c";
  const cardBorder = "#ffffff24";
  const borderStrong = "#6d8dff48";
  const cardBorderStrong = "#6d8dff55";
  const commentHex = "#8093ad";

  // Verify WCAG AA thresholds per Antigravity theme spec
  assertContrast("foreground/background", fg, bg, 4.5);
  assertContrast("foreground/card", fg, card, 4.5);
  assertContrast("primaryForeground/primary", primaryFg, primary, 4.5);
  assertContrast("link/background", link, bg, 4.5);
  assertContrast("link/card", link, card, 4.5);
  assertContrast("codeForeground/background", codeFg, bg, 3.0);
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
      "Official FaserF v8 Dark UI theme — deep royal cobalt-indigo (#3b5bdb), 3-tier obsidian-navy glassmorphism, frosted reading-column framing, subtle CSS animations, and the animated FaserF Cyber-Orb glass drone mascot.",
    logo: "assets/logo.svg",
    author: { name: "FaserF", url: "https://github.com/FaserF" },
    homepage: "https://github.com/FaserF/repo-template",
    repository: "https://github.com/FaserF/repo-template",
    suggestedPrompts: [
      "Preview the FaserF Dark v2 palette and Cyber-Orb mascot",
      "Check WCAG AA contrast ratios for FaserF Dark v2",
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
      sidebarStrong: "#04070d",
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
      home: { src: "assets/home.svg", rendering: "auto", opacity: 0.96 },
      chat: { src: "assets/chat.svg", rendering: "auto", opacity: 0.78 },
      chatColumn: { src: "assets/chat-column.svg", rendering: "auto", opacity: 0.85 },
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
      border: "#1e293d",
      success,
      warning,
      error,
    },
  };

  const homeSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <defs>
    <radialGradient id="meshA" cx="50%" cy="24%" r="58%">
      <stop offset="0%" stop-color="${primary}" stop-opacity="0.48"/>
      <stop offset="44%" stop-color="${primary}" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshB" cx="79%" cy="36%" r="42%">
      <stop offset="0%" stop-color="${codeFg}" stop-opacity="0.22"/>
      <stop offset="56%" stop-color="${codeFg}" stop-opacity="0.05"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshC" cx="21%" cy="40%" r="42%">
      <stop offset="0%" stop-color="${violet}" stop-opacity="0.18"/>
      <stop offset="58%" stop-color="${violet}" stop-opacity="0.04"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbHalo" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="${link}" stop-opacity="0.52"/>
      <stop offset="48%" stop-color="${primary}" stop-opacity="0.24"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="glassShell" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0.22"/>
      <stop offset="42%" stop-color="${primary}" stop-opacity="0.20"/>
      <stop offset="100%" stop-color="${card}" stop-opacity="0.88"/>
    </linearGradient>
    <linearGradient id="glassEdge" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0.55"/>
      <stop offset="50%" stop-color="${link}" stop-opacity="0.45"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0.28"/>
    </linearGradient>
    <linearGradient id="arcGrad" x1="0%" y1="0%" x2="100%" y2="0%">
      <stop offset="0%" stop-color="${violet}" stop-opacity="0"/>
      <stop offset="40%" stop-color="${link}" stop-opacity="0.52"/>
      <stop offset="70%" stop-color="${codeFg}" stop-opacity="0.34"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="shimmerGrad" x1="0%" y1="0%" x2="100%" y2="0%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0"/>
      <stop offset="50%" stop-color="#ffffff" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <pattern id="microGrid" width="56" height="56" patternUnits="userSpaceOnUse">
      <path d="M 56 0 L 0 0 0 56" fill="none" stroke="#ffffff" stroke-opacity="0.032" stroke-width="1"/>
    </pattern>
    <style>
      @keyframes driftA {
        0%, 100% { transform: translate(0px, 0px) scale(1); }
        50% { transform: translate(32px, -18px) scale(1.06); }
      }
      @keyframes driftB {
        0%, 100% { transform: translate(0px, 0px) scale(1); }
        50% { transform: translate(-38px, 22px) scale(1.08); }
      }
      @keyframes floatBot {
        0%, 100% { transform: translateY(0px); }
        50% { transform: translateY(-10px); }
      }
      @keyframes haloBreath {
        0%, 100% { opacity: 0.62; transform: scale(0.96); }
        50% { opacity: 1; transform: scale(1.08); }
      }
      @keyframes orbitSpin {
        from { transform: rotate(0deg); }
        to { transform: rotate(360deg); }
      }
      @keyframes blinkEye {
        0%, 44%, 48%, 92%, 96%, 100% { transform: scaleY(1); }
        46%, 94% { transform: scaleY(0.12); }
      }
      @keyframes shimmerSweep {
        0% { transform: translateX(-900px); }
        100% { transform: translateX(1700px); }
      }
      .mA { transform-origin: 50% 24%; animation: driftA 24s ease-in-out infinite; }
      .mB { transform-origin: 76% 36%; animation: driftB 30s ease-in-out infinite; }
      .mC { transform-origin: 24% 40%; animation: driftA 28s ease-in-out infinite reverse; }
      .bot { animation: floatBot 6.5s ease-in-out infinite; }
      .halo { transform-origin: 800px 218px; animation: haloBreath 5.5s ease-in-out infinite; }
      .orbit1 { transform-origin: 800px 218px; animation: orbitSpin 18s linear infinite; }
      .orbit2 { transform-origin: 800px 218px; animation: orbitSpin 26s linear infinite reverse; }
      .eyeL { transform-origin: 785px 212px; animation: blinkEye 7s ease-in-out infinite; }
      .eyeR { transform-origin: 815px 212px; animation: blinkEye 7s ease-in-out infinite; }
      .shimmer { animation: shimmerSweep 12s linear infinite; }
      @media (prefers-reduced-motion: reduce) {
        .mA, .mB, .mC, .bot, .halo, .orbit1, .orbit2, .eyeL, .eyeR, .shimmer { animation: none; }
      }
    </style>
  </defs>

  <rect width="1600" height="900" fill="${bg}"/>
  <g class="mA"><rect width="1600" height="900" fill="url(#meshA)"/></g>
  <g class="mB"><rect width="1600" height="900" fill="url(#meshB)"/></g>
  <g class="mC"><rect width="1600" height="900" fill="url(#meshC)"/></g>
  <rect width="1600" height="900" fill="url(#microGrid)"/>

  <!-- 3-tier frosted glass horizon panels -->
  <rect x="280" y="102" width="1040" height="236" rx="34" fill="#ffffff" fill-opacity="0.025" stroke="#ffffff" stroke-opacity="0.08" stroke-width="1"/>
  <rect x="330" y="122" width="940" height="196" rx="28" fill="${card}" fill-opacity="0.22" stroke="url(#glassEdge)" stroke-opacity="0.30" stroke-width="1"/>
  <rect class="shimmer" x="0" y="122" width="220" height="196" fill="url(#shimmerGrad)" opacity="0.45"/>

  <!-- Specular orbital horizon arcs -->
  <path d="M -80 560 Q 800 190 1680 520" fill="none" stroke="url(#arcGrad)" stroke-width="1.6"/>
  <path d="M -80 630 Q 800 295 1680 595" fill="none" stroke="url(#arcGrad)" stroke-width="0.9" stroke-opacity="0.5"/>

  <!-- FaserF Cyber-Orb Glass Drone Mascot -->
  <circle class="halo" cx="800" cy="218" r="108" fill="url(#orbHalo)"/>

  <g class="orbit1">
    <ellipse cx="800" cy="218" rx="92" ry="30" fill="none" stroke="${link}" stroke-opacity="0.34" stroke-width="1.2" transform="rotate(-14 800 218)"/>
    <circle cx="888" cy="200" r="4.2" fill="${codeFg}"/>
    <circle cx="712" cy="236" r="2.8" fill="${link}" opacity="0.85"/>
  </g>
  <g class="orbit2">
    <ellipse cx="800" cy="218" rx="78" ry="24" fill="none" stroke="${codeFg}" stroke-opacity="0.28" stroke-width="1" transform="rotate(20 800 218)"/>
    <circle cx="732" cy="196" r="3.2" fill="${violet}"/>
  </g>

  <g class="bot">
    <!-- Subtle antenna fin -->
    <line x1="800" y1="168" x2="800" y2="152" stroke="${link}" stroke-opacity="0.7" stroke-width="2" stroke-linecap="round"/>
    <circle cx="800" cy="149" r="3.5" fill="${codeFg}"/>
    <!-- Frosted glass drone shell -->
    <circle cx="800" cy="218" r="49" fill="url(#glassShell)" stroke="url(#glassEdge)" stroke-width="2"/>
    <!-- Inner dark glass visor -->
    <rect x="765" y="197" width="70" height="30" rx="15" fill="#050912" fill-opacity="0.92" stroke="#ffffff" stroke-opacity="0.16" stroke-width="1"/>
    <!-- Animated eyes -->
    <ellipse class="eyeL" cx="785" cy="212" rx="5.2" ry="6.2" fill="${codeFg}"/>
    <ellipse class="eyeR" cx="815" cy="212" rx="5.2" ry="6.2" fill="${codeFg}"/>
    <!-- Tiny FaserF monogram chest core -->
    <path d="M792 238h16v3.5h-11.5v4h9v3.2h-9v6.3H792V238z" fill="${fg}" fill-opacity="0.82"/>
    <!-- Top specular reflection -->
    <path d="M768 190 A 38 38 0 0 1 826 184" fill="none" stroke="#ffffff" stroke-opacity="0.45" stroke-width="2.2" stroke-linecap="round"/>
    <!-- Floating thruster glow -->
    <ellipse cx="800" cy="276" rx="22" ry="4.5" fill="${link}" fill-opacity="0.34"/>
  </g>
</svg>
`;

  const chatSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <defs>
    <radialGradient id="topAura" cx="14%" cy="6%" r="50%">
      <stop offset="0%" stop-color="${primary}" stop-opacity="0.18"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="botAura" cx="90%" cy="94%" r="48%">
      <stop offset="0%" stop-color="${codeFg}" stop-opacity="0.10"/>
      <stop offset="100%" stop-color="${bg}" stop-opacity="0"/>
    </radialGradient>
    <pattern id="dots" width="42" height="42" patternUnits="userSpaceOnUse">
      <circle cx="1.2" cy="1.2" r="0.8" fill="#ffffff" fill-opacity="0.030"/>
    </pattern>
    <style>
      @keyframes auraBreath {
        0%, 100% { opacity: 0.72; }
        50% { opacity: 1; }
      }
      @keyframes wmFloat {
        0%, 100% { transform: translateY(0px); }
        50% { transform: translateY(-6px); }
      }
      .aura { animation: auraBreath 26s ease-in-out infinite; }
      .wm { animation: wmFloat 9s ease-in-out infinite; }
      @media (prefers-reduced-motion: reduce) {
        .aura, .wm { animation: none; opacity: 0.85; }
      }
    </style>
  </defs>
  <rect width="1600" height="900" fill="${bg}"/>
  <g class="aura">
    <rect width="1600" height="900" fill="url(#topAura)"/>
    <rect width="1600" height="900" fill="url(#botAura)"/>
  </g>
  <rect width="1600" height="900" fill="url(#dots)"/>

  <!-- Whisper-subtle corner Cyber-Orb watermark -->
  <g class="wm" opacity="0.13">
    <circle cx="1496" cy="806" r="34" fill="${card}" stroke="${link}" stroke-width="1.6"/>
    <ellipse cx="1496" cy="806" rx="54" ry="15" fill="none" stroke="${codeFg}" stroke-width="1" transform="rotate(-18 1496 806)"/>
    <rect x="1473" y="793" width="46" height="19" rx="9.5" fill="#050912"/>
    <circle cx="1486" cy="802.5" r="3" fill="${codeFg}"/>
    <circle cx="1506" cy="802.5" r="3" fill="${codeFg}"/>
  </g>
</svg>
`;

  // Stretch-safe frosted glass reading-column framing rails
  const chatColumnSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1000 1000" preserveAspectRatio="none">
  <defs>
    <linearGradient id="colBg" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${card}" stop-opacity="0.26"/>
      <stop offset="50%" stop-color="${card}" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="${card}" stop-opacity="0.24"/>
    </linearGradient>
    <linearGradient id="railGlow" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${link}" stop-opacity="0.34"/>
      <stop offset="45%" stop-color="#ffffff" stop-opacity="0.10"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0.26"/>
    </linearGradient>
    <linearGradient id="pulse" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${link}" stop-opacity="0"/>
      <stop offset="50%" stop-color="${link}" stop-opacity="0.48"/>
      <stop offset="100%" stop-color="${link}" stop-opacity="0"/>
    </linearGradient>
    <style>
      @keyframes railPulse {
        0% { transform: translateY(-220px); }
        100% { transform: translateY(1120px); }
      }
      .rp { animation: railPulse 14s ease-in-out infinite; }
      @media (prefers-reduced-motion: reduce) {
        .rp { animation: none; opacity: 0; }
      }
    </style>
  </defs>
  <rect x="0" y="0" width="1000" height="1000" fill="url(#colBg)"/>
  <line x1="1" y1="0" x2="1" y2="1000" stroke="url(#railGlow)" stroke-width="2" vector-effect="non-scaling-stroke"/>
  <line x1="999" y1="0" x2="999" y2="1000" stroke="url(#railGlow)" stroke-width="2" vector-effect="non-scaling-stroke"/>
  <rect class="rp" x="0" y="0" width="2" height="180" fill="url(#pulse)"/>
  <rect class="rp" x="998" y="0" width="2" height="180" fill="url(#pulse)"/>
</svg>
`;

  const logoSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 128 128">
  <defs>
    <linearGradient id="lg" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${link}"/>
      <stop offset="55%" stop-color="${primary}"/>
      <stop offset="100%" stop-color="${codeFg}"/>
    </linearGradient>
  </defs>
  <rect x="10" y="10" width="108" height="108" rx="28" fill="${card}" stroke="url(#lg)" stroke-width="5"/>
  <ellipse cx="64" cy="64" rx="44" ry="15" fill="none" stroke="${codeFg}" stroke-opacity="0.45" stroke-width="2.5" transform="rotate(-22 64 64)"/>
  <path d="M42 38h44v12H55v13h25v11H55v18H42V38z" fill="${fg}"/>
</svg>
`;

  return {
    "plugin.json": `${JSON.stringify(pluginJson, null, 2)}\n`,
    "themes/faserf-dark.json": `${JSON.stringify(themeJson, null, 2)}\n`,
    "cli/faserf-dark.json": `${JSON.stringify(cliThemeJson, null, 2)}\n`,
    "assets/home.svg": homeSvg,
    "assets/chat.svg": chatSvg,
    "assets/chat-column.svg": chatColumnSvg,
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
