#!/usr/bin/env node
/**
 * Generate the FaserF Dark v3 Antigravity UI & CLI theme plugin
 * deterministically from @faserf/tokens (W3C DTCG JSON) + Living Cyber-Orb scene-svg.mjs.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { renderSceneSvgs } from "./scene-svg.mjs";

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
    return clamped <= 0.0031308 ? 12.92 * clamped : 1.055 * clamped ** (1 / 2.4) - 0.055;
  };
  return { r: encode(lin[0]), g: encode(lin[1]), b: encode(lin[2]), a: Math.max(0, Math.min(1, a)) };
}

function toHex(color, includeAlpha = false) {
  const b2h = (n) => Math.round(Math.max(0, Math.min(1, n)) * 255).toString(16).padStart(2, "0");
  const base = `#${b2h(color.r)}${b2h(color.g)}${b2h(color.b)}`;
  return includeAlpha ? `${base}${b2h(color.a)}` : base;
}

function oklchHex(val) {
  const c = oklchToSrgb(parseOklch(val));
  return toHex(c, c.a < 1);
}

function hexToRgb(hex) {
  const h = hex.replace("#", "").slice(0, 6);
  return { r: parseInt(h.slice(0, 2), 16) / 255, g: parseInt(h.slice(2, 4), 16) / 255, b: parseInt(h.slice(4, 6), 16) / 255 };
}

function relLuminance(hex) {
  const lin = (c) => (c <= 0.04045 ? c / 12.92 : ((c + 0.055) / 1.055) ** 2.4);
  const { r, g, b } = hexToRgb(hex);
  return 0.2126 * lin(r) + 0.7152 * lin(g) + 0.0722 * lin(b);
}

function assertContrast(label, fg, bg, min) {
  const l1 = relLuminance(fg);
  const l2 = relLuminance(bg);
  const ratio = (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
  if (ratio < min) throw new Error(`WCAG contrast fail for ${label} (${fg} on ${bg}): ${ratio.toFixed(2)}:1 < ${min}:1`);
}

function buildFiles() {
  const tokens = JSON.parse(fs.readFileSync(tokensPath, "utf8"));
  const meta = JSON.parse(fs.readFileSync(metaPath, "utf8"));
  const dark = tokens.color.theme.dark;
  const jellyfin = tokens.color.eco.jellyfin;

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
  const commentHex = "#8093ad";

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
      "Official FaserF v8 Dark UI theme — deep royal cobalt-indigo (#3b5bdb), 3-tier obsidian-navy glassmorphism, frosted reading-column framing, and the cute dynamic Living Cyber-Orb mascot reacting to season, time of day, and weather.",
    logo: "assets/logo.svg",
    author: { name: "FaserF", url: "https://github.com/FaserF" },
    homepage: "https://github.com/FaserF/repo-template",
    repository: "https://github.com/FaserF/repo-template",
    suggestedPrompts: [
      "Update my FaserF Dark mascot scene to live weather",
      "Preview FaserF Dark summer dusk rain mascot",
      "Check WCAG AA contrast ratios for FaserF Dark v3",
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
      homeGlow: "#3b5bdb5c",
      border: "#ffffff1c",
      cardBorder: "#ffffff24",
      link,
      success,
      warning,
      error,
      sidebarStrong: "#04070d",
      cardStrong,
      borderStrong: "#6d8dff48",
      cardBorderStrong: "#6d8dff55",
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
    colors: { background: bg, surface: card, accent: primary, text: fg, muted, border: "#1e293d", success, warning, error },
  };

  const { homeSvg, chatSvg, chatColumnSvg } = renderSceneSvgs({ season: "winter", time: "day", weather: "snow" });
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
if (checkOnly && drift) process.exit(1);
console.log(checkOnly ? "[ok] faserf-agy-theme is up to date." : "[done] faserf-agy-theme generated.");
