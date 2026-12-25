/**
 * Pure CSS-animated SVG scene renderer for FaserF Dark v11 — Seamless Full-Canvas Zero-G.
 * All palette colors derived from @faserf/tokens (faserf-tokens.json + oklch.ts) — zero legacy hexes.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { formatOklch, oklchToOpaqueHex, parseOklch } from "../../../frontend-template/shared-tokens/oklch.ts";
import { buildGreetings } from "./greetings.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const tokensPath = path.resolve(__dirname, "../../../frontend-template/shared-tokens/faserf-tokens.json");
const tokens = JSON.parse(fs.readFileSync(tokensPath, "utf8"));

const dark = tokens.color.theme.dark;
const oled = { ...dark, ...tokens.color.theme.oled };
const light = tokens.color.theme.light;
const eco = tokens.color.eco;
const brand = tokens.color.brand;
const mesh = tokens.mesh;

function shiftTone(oklchStr, lDelta, cScale = 1, hDelta = 0) {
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

const C = {
  bgDark: oklchToOpaqueHex(dark.bg.$value),
  bgOled: oklchToOpaqueHex(oled.bg.$value),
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
  warn: oklchToOpaqueHex(dark.warn.$value),
  warnSoft: shiftTone(dark.warn.$value, 0.1, 0.9),
  mesh1: oklchToOpaqueHex(mesh.mesh1.$value),
  mesh2: oklchToOpaqueHex(mesh.mesh2.$value),
  mesh3: oklchToOpaqueHex(mesh.mesh3.$value),
  visor: shiftTone(dark.bg.$value, -0.06, 1.2, -30),
  cloudLight: shiftTone(dark.text.$value, -0.06, 0.6),
  cloudMid: shiftTone(dark.text.$value, -0.14, 0.8),
  blush: shiftTone(eco.jellyfin["accent-text-dark"].$value, -0.04, 1.15, 50),
};

export const SEASONS = ["winter", "spring", "summer", "autumn"];
export const TIMES = ["dawn", "day", "dusk", "night"];
export const WEATHERS = ["clear", "cloudy", "rain", "snow", "storm", "fog"];

const TIME_PALETTE = {
  dawn:  { bg: C.surfaceNavy, meshA: C.primary, meshB: C.violet, meshC: C.coralSoft, moon: false, stars: false },
  day:   { bg: C.bgDark,      meshA: C.primary, meshB: C.codeFg, meshC: C.mesh2,     moon: false, stars: false },
  dusk:  { bg: C.surface,     meshA: C.primary, meshB: C.orangeSoft, meshC: C.violetDeep, moon: true, stars: true },
  night: { bg: C.bgOled,      meshA: C.mesh3,   meshB: C.sky,    meshC: C.violetDeep, moon: true, stars: true },
};

const SEASON_ACCENT = {
  winter: { accent: C.sky,        secondary: C.primary,   prop: C.link },
  spring: { accent: C.blush,      secondary: C.greenSoft, prop: C.coralSoft },
  summer: { accent: C.warnSoft,   secondary: C.sky,       prop: C.warn },
  autumn: { accent: C.orangeSoft, secondary: C.warn,      prop: C.orange },
};

const escXml = (v) =>
  String(v)
    .replace(/&/g, "&amp;")
    .replace(/</g, "&lt;")
    .replace(/>/g, "&gt;")
    .replace(/"/g, "&quot;");

function renderStars(tp) {
  if (!tp.stars) return "";
  const pts = [
    [120, 96, 1.6, 0], [260, 70, 1.2, 0.7], [430, 138, 1.8, 1.4], [610, 62, 1.3, 2.0],
    [990, 68, 1.7, 0.4], [1170, 118, 1.2, 1.7], [1340, 78, 1.9, 1.0], [1490, 148, 1.3, 2.4],
    [200, 260, 1.1, 1.8], [1420, 268, 1.4, 0.6],
  ];
  const stars = pts.map(([x, y, r, d]) => `<circle class="twinkle" cx="${x}" cy="${y}" r="${r}" fill="${C.cloudLight}" style="animation-delay:${d}s"/>`).join("");
  const moon = tp.moon ? `<g opacity="0.65"><circle cx="1410" cy="126" r="24" fill="${C.cloudMid}"/><circle cx="1420" cy="118" r="22" fill="${tp.bg}"/></g>` : "";
  return `${stars}${moon}`;
}

function renderSoftCloud(cx, cy, s = 1, op = 0.11) {
  return `<g transform="translate(${cx} ${cy}) scale(${s})" opacity="${op}">
    <ellipse cx="0" cy="0" rx="88" ry="24" fill="${C.cloudMid}"/>
    <ellipse cx="-42" cy="-12" rx="44" ry="22" fill="${C.cloudLight}"/>
    <ellipse cx="26" cy="-16" rx="52" ry="26" fill="${C.cloudLight}"/>
    <ellipse cx="64" cy="-2" rx="36" ry="18" fill="${C.cloudMid}"/>
  </g>`;
}

function renderWeather(weather, accent) {
  if (weather === "rain" || weather === "storm") {
    const drops = Array.from({ length: 28 }, (_, i) => {
      const x = 30 + ((i * 61) % 1560);
      const y = -40 - ((i * 39) % 240);
      const dur = (1.35 + (i % 4) * 0.22).toFixed(2);
      const del = ((i % 7) * 0.19).toFixed(2);
      return `<line class="rain" x1="${x}" y1="${y}" x2="${x - 18}" y2="${y + 42}" stroke="${C.sky}" stroke-opacity="0.32" stroke-width="1.4" stroke-linecap="round" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
    const flash = weather === "storm" ? `<rect class="flash" width="1600" height="900" fill="${C.skySoft}" opacity="0"/>` : "";
    return `<g class="cloud">${renderSoftCloud(220, 118, 1.05, 0.10)}${renderSoftCloud(1360, 108, 1.15, 0.10)}</g>${drops}${flash}`;
  }
  if (weather === "snow") {
    return Array.from({ length: 28 }, (_, i) => {
      const x = 30 + ((i * 59) % 1540);
      const r = (1.6 + (i % 3) * 1.1).toFixed(1);
      const dur = (6 + (i % 5) * 1.4).toFixed(1);
      const del = ((i % 8) * 0.6).toFixed(1);
      return `<circle class="snow" cx="${x}" cy="-20" r="${r}" fill="${C.cloudLight}" fill-opacity="0.62" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
  }
  if (weather === "cloudy") {
    return `<g class="cloud">${renderSoftCloud(260, 130, 1.1, 0.12)}${renderSoftCloud(1320, 116, 1.2, 0.12)}</g>`;
  }
  if (weather === "fog") {
    return `<g class="fog" opacity="0.12"><rect x="-160" y="310" width="1920" height="46" rx="23" fill="${C.cloudMid}"/><rect x="-200" y="400" width="2000" height="54" rx="27" fill="${C.subtle}"/></g>`;
  }
  return `<g opacity="0.45"><circle class="twinkle" cx="560" cy="146" r="2.2" fill="${accent}"/><circle class="twinkle" cx="1040" cy="160" r="2.0" fill="${C.codeFg}" style="animation-delay:1.1s"/></g>`;
}

function renderSeasonParticles(season, sa) {
  if (season === "spring" || season === "autumn") {
    return Array.from({ length: 12 }, (_, i) => {
      const x = 70 + ((i * 131) % 1460);
      const dur = (7.5 + (i % 4) * 1.5).toFixed(1);
      const del = ((i % 6) * 0.78).toFixed(1);
      const col = i % 2 === 0 ? sa.accent : sa.prop;
      return `<ellipse class="snow" cx="${x}" cy="-20" rx="5" ry="2.6" fill="${col}" fill-opacity="0.58" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
  }
  if (season === "summer") {
    return Array.from({ length: 10 }, (_, i) => {
      const x = 140 + ((i * 147) % 1320);
      const y = 140 + ((i * 57) % 270);
      return `<circle class="twinkle" cx="${x}" cy="${y}" r="2.4" fill="${sa.accent}" style="animation-delay:${(i * 0.45).toFixed(2)}s"/>`;
    }).join("");
  }
  return "";
}

function renderAccessory(season, weather, sa) {
  if (weather === "rain" || weather === "storm") {
    return `<g transform="translate(0 -72)">
      <path d="M -52 14 Q 0 -30 52 14 Z" fill="${C.primary}" fill-opacity="0.92" stroke="${C.skySoft}" stroke-width="1.6"/>
      <line x1="0" y1="14" x2="0" y2="30" stroke="${C.cloudMid}" stroke-width="2" stroke-linecap="round"/>
      <circle cx="0" cy="-9" r="3.2" fill="${C.sky}"/>
    </g>`;
  }
  if (season === "winter") {
    return `<g>
      <path d="M -42 -28 Q 0 -68 42 -28 Z" fill="${sa.secondary}" stroke="${C.skySoft}" stroke-width="1.5"/>
      <rect x="-46" y="-34" width="92" height="11" rx="5.5" fill="${C.cloudLight}" fill-opacity="0.94"/>
      <circle cx="0" cy="-60" r="7.5" fill="${C.fg}"/>
      <path d="M -38 26 Q 0 42 38 26" fill="none" stroke="${sa.accent}" stroke-width="7.5" stroke-linecap="round"/>
    </g>`;
  }
  if (season === "spring") {
    return `<g><path d="M 0 -46 Q -2 -62 -16 -68" fill="none" stroke="${C.green}" stroke-width="2.6" stroke-linecap="round"/>
      <ellipse cx="-20" cy="-70" rx="8" ry="4" fill="${C.green}" transform="rotate(-24 -20 -70)"/>
      <ellipse cx="10" cy="-67" rx="7" ry="3.8" fill="${C.greenSoft}" transform="rotate(22 10 -67)"/></g>`;
  }
  if (season === "summer") {
    return `<g><rect x="-31" y="-17" width="25" height="14" rx="5" fill="${C.surface2}" stroke="${sa.accent}" stroke-width="1.8"/>
      <rect x="6" y="-17" width="25" height="14" rx="5" fill="${C.surface2}" stroke="${sa.accent}" stroke-width="1.8"/>
      <line x1="-6" y1="-10" x2="6" y2="-10" stroke="${sa.accent}" stroke-width="2"/></g>`;
  }
  if (season === "autumn") {
    return `<g><ellipse cx="0" cy="-42" rx="38" ry="12" fill="${sa.prop}" stroke="${C.orangeSoft}" stroke-width="1.2" transform="rotate(-7)"/>
      <path d="M -36 26 Q 0 42 36 26" fill="none" stroke="${sa.accent}" stroke-width="7" stroke-linecap="round"/></g>`;
  }
  return "";
}

export function renderSceneSvgs({ season = "winter", time = "day", weather = "clear", name = "", lang = "en" } = {}) {
  const s = SEASONS.includes(season) ? season : "winter";
  const t = TIMES.includes(time) ? time : "day";
  const w = WEATHERS.includes(weather) ? weather : "clear";
  const tp = TIME_PALETTE[t];
  const sa = SEASON_ACCENT[s];
  const [g1, g2, g3] = buildGreetings({ name, lang, season: s, time: t, weather: w });
  const { primary, link, codeFg, surface: card, fg, fgPure, visor, blush } = C;

  const homeSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <title>FaserF Dark v11 — ${escXml(s)} ${escXml(t)} ${escXml(w)}</title>
  <defs>
    <radialGradient id="meshA" cx="50%" cy="22%" r="62%">
      <stop offset="0%" stop-color="${tp.meshA}" stop-opacity="0.46"/>
      <stop offset="48%" stop-color="${tp.meshA}" stop-opacity="0.14"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshB" cx="82%" cy="32%" r="48%">
      <stop offset="0%" stop-color="${tp.meshB}" stop-opacity="0.20"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshC" cx="18%" cy="36%" r="48%">
      <stop offset="0%" stop-color="${tp.meshC}" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbHalo" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="${link}" stop-opacity="0.46"/>
      <stop offset="52%" stop-color="${primary}" stop-opacity="0.18"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="beam" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${codeFg}" stop-opacity="0.30"/>
      <stop offset="100%" stop-color="${primary}" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="shell" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${fgPure}" stop-opacity="0.28"/>
      <stop offset="46%" stop-color="${primary}" stop-opacity="0.26"/>
      <stop offset="100%" stop-color="${card}" stop-opacity="0.92"/>
    </linearGradient>
    <linearGradient id="edge" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${fgPure}" stop-opacity="0.62"/>
      <stop offset="50%" stop-color="${link}" stop-opacity="0.48"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0.34"/>
    </linearGradient>
    <linearGradient id="horizonArc" x1="0%" y1="0%" x2="100%" y2="0%">
      <stop offset="0%" stop-color="${link}" stop-opacity="0"/>
      <stop offset="35%" stop-color="${link}" stop-opacity="0.26"/>
      <stop offset="65%" stop-color="${codeFg}" stop-opacity="0.22"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0"/>
    </linearGradient>
    <pattern id="microGrid" width="60" height="60" patternUnits="userSpaceOnUse">
      <path d="M 60 0 L 0 0 0 60" fill="none" stroke="${fgPure}" stroke-opacity="0.028" stroke-width="1"/>
    </pattern>
    <style>
      @keyframes patrolWide {
        0%,100%{transform:translate(0px,0px) rotate(0deg)}
        18%{transform:translate(-440px,-26px) rotate(-10deg)}
        38%{transform:translate(-180px,18px) rotate(6deg)}
        58%{transform:translate(420px,-32px) rotate(10deg)}
        80%{transform:translate(180px,14px) rotate(-6deg)}
      }
      @keyframes bobZeroG {
        0%,100%{transform:translateY(0px) scale(1,1)}
        25%{transform:translateY(-16px) scale(0.97,1.03)}
        50%{transform:translateY(6px) scale(1.03,0.97)}
        75%{transform:translateY(-20px) scale(0.97,1.03)}
      }
      @keyframes finWaveL { 0%,100%{transform:rotate(-8deg)} 50%{transform:rotate(-38deg)} }
      @keyframes finWaveR { 0%,100%{transform:rotate(8deg)} 50%{transform:rotate(38deg)} }
      @keyframes eyeMove {
        0%,18%,100%{transform:translate(0,0) scaleY(1)}
        26%,38%{transform:translate(-5px,0) scaleY(1)}
        48%,60%{transform:translate(5px,0) scaleY(1)}
        70%{transform:translate(0,0) scaleY(0.12)}
        76%{transform:translate(0,0) scaleY(1)}
      }
      @keyframes liftCube {
        0%{transform:translateY(42px) rotate(0deg);opacity:0}
        25%{opacity:.9}
        85%{opacity:.85}
        100%{transform:translateY(-44px) rotate(120deg);opacity:0}
      }
      @keyframes haloSpin { from{transform:rotate(0deg)} to{transform:rotate(360deg)} }
      @keyframes twinkle { 0%,100%{opacity:.25} 50%{opacity:1} }
      @keyframes rainFall { from{transform:translate(0,0)} to{transform:translate(-190px,960px)} }
      @keyframes snowFall { from{transform:translate(0,0)} to{transform:translate(56px,940px)} }
      @keyframes cloudDrift { 0%,100%{transform:translateX(-18px)} 50%{transform:translateX(38px)} }
      @keyframes fogDrift { 0%,100%{transform:translateX(-28px)} 50%{transform:translateX(28px)} }
      @keyframes lightning { 0%,90%,94%,100%{opacity:0} 91%{opacity:.20} 92.5%{opacity:.05} }
      @keyframes greetCycle {
        0%,28%{opacity:1;transform:translateY(0)}
        33%,95%{opacity:0;transform:translateY(-5px)}
        100%{opacity:1;transform:translateY(0)}
      }
      .patrol{animation:patrolWide 20s ease-in-out infinite}
      .bob{animation:bobZeroG 4.2s ease-in-out infinite}
      .finL{animation:finWaveL 2.1s ease-in-out infinite}
      .finR{animation:finWaveR 2.1s ease-in-out infinite}
      .eyes{animation:eyeMove 6.4s ease-in-out infinite}
      .cube1{animation:liftCube 3.8s ease-in-out infinite}
      .cube2{animation:liftCube 4.6s ease-in-out infinite 1.2s}
      .cube3{animation:liftCube 4.1s ease-in-out infinite 2.3s}
      .ringSpin{animation:haloSpin 12s linear infinite}
      .twinkle{animation:twinkle 3.2s ease-in-out infinite}
      .rain{animation:rainFall 1.5s linear infinite}
      .snow{animation:snowFall 8s linear infinite}
      .cloud{animation:cloudDrift 24s ease-in-out infinite}
      .fog{animation:fogDrift 16s ease-in-out infinite}
      .flash{animation:lightning 10s ease-in-out infinite}
      .g1{animation:greetCycle 18s ease-in-out infinite}
      .g2{animation:greetCycle 18s ease-in-out infinite -6s}
      .g3{animation:greetCycle 18s ease-in-out infinite -12s}
      @media (prefers-reduced-motion: reduce){
        .patrol,.bob,.finL,.finR,.eyes,.cube1,.cube2,.cube3,.ringSpin,.twinkle,.rain,.snow,.cloud,.fog,.flash{animation:none}
        .g2,.g3{opacity:0}
      }
    </style>
  </defs>

  <rect width="1600" height="900" fill="${tp.bg}"/>
  <rect width="1600" height="900" fill="url(#meshA)"/>
  <rect width="1600" height="900" fill="url(#meshB)"/>
  <rect width="1600" height="900" fill="url(#meshC)"/>
  <rect width="1600" height="900" fill="url(#microGrid)"/>
  ${renderStars(tp)}
  ${renderWeather(w, sa.accent)}
  ${renderSeasonParticles(s, sa)}

  <path d="M -80 420 Q 800 180 1680 410" fill="none" stroke="url(#horizonArc)" stroke-width="1.4"/>
  <path d="M -80 510 Q 800 280 1680 500" fill="none" stroke="url(#horizonArc)" stroke-width="0.9" stroke-opacity="0.6"/>

  <g transform="translate(800 54)">
    <rect x="-220" y="-17" width="440" height="32" rx="16" fill="${card}" fill-opacity="0.64" stroke="url(#edge)" stroke-opacity="0.34" stroke-width="1"/>
    <text class="g1" x="0" y="3.5" text-anchor="middle" font-size="13" font-weight="600" fill="${fg}" font-family="system-ui,Segoe UI,sans-serif">${escXml(g1)}</text>
    <text class="g2" x="0" y="3.5" text-anchor="middle" font-size="13" font-weight="500" fill="${sa.accent}" font-family="system-ui,Segoe UI,sans-serif">${escXml(g2)}</text>
    <text class="g3" x="0" y="3.5" text-anchor="middle" font-size="13" font-weight="500" fill="${link}" font-family="system-ui,Segoe UI,sans-serif">${escXml(g3)}</text>
  </g>

  <g transform="translate(800 242)">
    <g class="patrol">
      <g class="bob">
        <circle r="92" fill="url(#orbHalo)"/>
        <polygon points="-32,36 32,36 58,96 -58,96" fill="url(#beam)"/>
        <g transform="translate(-26 62)"><rect class="cube1" x="-5" y="-5" width="10" height="10" rx="2" fill="${sa.accent}" fill-opacity="0.85"/></g>
        <g transform="translate(4 72)"><rect class="cube2" x="-4" y="-4" width="8" height="8" rx="2" fill="${codeFg}" fill-opacity="0.9"/></g>
        <g transform="translate(26 60)"><rect class="cube3" x="-4.5" y="-4.5" width="9" height="9" rx="2" fill="${link}" fill-opacity="0.85"/></g>
        <g class="ringSpin">
          <ellipse cx="0" cy="40" rx="56" ry="12" fill="none" stroke="${codeFg}" stroke-opacity="0.58" stroke-width="2" stroke-dasharray="28 10"/>
          <circle cx="56" cy="40" r="3.6" fill="${sa.accent}"/>
        </g>
        <g transform="translate(-52 2)"><rect class="finL" x="-14" y="-6" width="18" height="12" rx="6" fill="url(#shell)" stroke="url(#edge)" stroke-width="1.4"/></g>
        <g transform="translate(52 2)"><rect class="finR" x="-4" y="-6" width="18" height="12" rx="6" fill="url(#shell)" stroke="url(#edge)" stroke-width="1.4"/></g>
        <path d="M -46 6 C -46 -34 -26 -48 0 -48 C 26 -48 46 -34 46 6 C 46 28 28 38 0 38 C -28 38 -46 28 -46 6 Z" fill="url(#shell)" stroke="url(#edge)" stroke-width="2.2"/>
        <rect x="-34" y="-22" width="68" height="30" rx="15" fill="${visor}" fill-opacity="0.94" stroke="${fgPure}" stroke-opacity="0.18" stroke-width="1"/>
        <ellipse cx="-24" cy="-1" rx="5" ry="2.4" fill="${blush}" fill-opacity="0.5"/>
        <ellipse cx="24" cy="-1" rx="5" ry="2.4" fill="${blush}" fill-opacity="0.5"/>
        <g class="eyes">
          <ellipse cx="-14" cy="-9" rx="5.2" ry="6.5" fill="${codeFg}"/>
          <circle cx="-12.5" cy="-11.5" r="2" fill="${fgPure}"/>
          <ellipse cx="14" cy="-9" rx="5.2" ry="6.5" fill="${codeFg}"/>
          <circle cx="15.5" cy="-11.5" r="2" fill="${fgPure}"/>
          <path d="M -5 -1 Q 0 4 5 -1" fill="none" stroke="${codeFg}" stroke-width="1.8" stroke-linecap="round"/>
        </g>
        <path d="M -10 20 L 0 12 L 10 20" fill="none" stroke="${fg}" stroke-opacity="0.86" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>
        <circle cx="0" cy="24" r="2.2" fill="${sa.accent}"/>
        <path d="M -30 -32 A 34 28 0 0 1 28 -36" fill="none" stroke="${fgPure}" stroke-opacity="0.48" stroke-width="2.2" stroke-linecap="round"/>
        ${renderAccessory(s, w, sa)}
      </g>
    </g>
  </g>
</svg>
`;

  const chatSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <defs>
    <radialGradient id="topAura" cx="14%" cy="6%" r="50%">
      <stop offset="0%" stop-color="${tp.meshA}" stop-opacity="0.18"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="botAura" cx="90%" cy="94%" r="48%">
      <stop offset="0%" stop-color="${sa.accent}" stop-opacity="0.12"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="cShell" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${fgPure}" stop-opacity="0.26"/>
      <stop offset="50%" stop-color="${primary}" stop-opacity="0.24"/>
      <stop offset="100%" stop-color="${card}" stop-opacity="0.92"/>
    </linearGradient>
    <linearGradient id="cEdge" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${fgPure}" stop-opacity="0.58"/>
      <stop offset="55%" stop-color="${link}" stop-opacity="0.46"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0.34"/>
    </linearGradient>
    <linearGradient id="cBeam" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${codeFg}" stop-opacity="0.26"/>
      <stop offset="100%" stop-color="${primary}" stop-opacity="0"/>
    </linearGradient>
    <pattern id="dots" width="42" height="42" patternUnits="userSpaceOnUse">
      <circle cx="1.2" cy="1.2" r="0.8" fill="${fgPure}" fill-opacity="0.030"/>
    </pattern>
    <style>
      @keyframes chatPatrol {
        0%,100%{transform:translate(0px,0px) rotate(0deg)}
        25%{transform:translate(-18px,-160px) rotate(-6deg)}
        50%{transform:translate(10px,-310px) rotate(5deg)}
        75%{transform:translate(-12px,-120px) rotate(-4deg)}
      }
      @keyframes cFinL { 0%,100%{transform:rotate(-8deg)} 50%{transform:rotate(-34deg)} }
      @keyframes cFinR { 0%,100%{transform:rotate(8deg)} 50%{transform:rotate(34deg)} }
      @keyframes cEyes { 0%,24%,100%{transform:scaleY(1)} 28%,32%{transform:scaleY(0.12)} 62%,72%{transform:translateX(-3px)} }
      @keyframes cCube { 0%{transform:translateY(28px);opacity:0} 30%{opacity:.85} 100%{transform:translateY(-26px);opacity:0} }
      .cBot { animation: chatPatrol 18s ease-in-out infinite; }
      .cFinL { animation: cFinL 2.2s ease-in-out infinite; }
      .cFinR { animation: cFinR 2.2s ease-in-out infinite; }
      .cEyes { animation: cEyes 6.5s ease-in-out infinite; }
      .cCube1 { animation: cCube 3.6s ease-in-out infinite; }
      .cCube2 { animation: cCube 4.4s ease-in-out infinite 1.4s; }
      @media (prefers-reduced-motion: reduce) {
        .cBot,.cFinL,.cFinR,.cEyes,.cCube1,.cCube2 { animation: none; }
      }
    </style>
  </defs>
  <rect width="1600" height="900" fill="${tp.bg}"/>
  <rect width="1600" height="900" fill="url(#topAura)"/>
  <rect width="1600" height="900" fill="url(#botAura)"/>
  <rect width="1600" height="900" fill="url(#dots)"/>

  <g transform="translate(1365 610)" opacity="0.68">
    <g class="cBot">
      <polygon points="-22,26 22,26 38,68 -38,68" fill="url(#cBeam)"/>
      <g transform="translate(-14 42)"><rect class="cCube1" x="-3.5" y="-3.5" width="7" height="7" rx="1.5" fill="${sa.accent}"/></g>
      <g transform="translate(14 46)"><rect class="cCube2" x="-3" y="-3" width="6" height="6" rx="1.5" fill="${codeFg}"/></g>
      <ellipse cx="0" cy="30" rx="40" ry="9" fill="none" stroke="${codeFg}" stroke-opacity="0.52" stroke-width="1.6" stroke-dasharray="18 8"/>
      <g transform="translate(-38 2)"><rect class="cFinL" x="-10" y="-4.5" width="13" height="9" rx="4.5" fill="url(#cShell)" stroke="url(#cEdge)" stroke-width="1.2"/></g>
      <g transform="translate(38 2)"><rect class="cFinR" x="-3" y="-4.5" width="13" height="9" rx="4.5" fill="url(#cShell)" stroke="url(#cEdge)" stroke-width="1.2"/></g>
      <g transform="scale(0.74)">
        <path d="M -46 6 C -46 -34 -26 -48 0 -48 C 26 -48 46 -34 46 6 C 46 28 28 38 0 38 C -28 38 -46 28 -46 6 Z" fill="url(#cShell)" stroke="url(#cEdge)" stroke-width="2.2"/>
        <rect x="-34" y="-22" width="68" height="30" rx="15" fill="${visor}" fill-opacity="0.94" stroke="${fgPure}" stroke-opacity="0.18" stroke-width="1"/>
        <ellipse cx="-24" cy="-1" rx="5" ry="2.4" fill="${blush}" fill-opacity="0.48"/>
        <ellipse cx="24" cy="-1" rx="5" ry="2.4" fill="${blush}" fill-opacity="0.48"/>
        <g class="cEyes">
          <ellipse cx="-14" cy="-9" rx="5.2" ry="6.5" fill="${codeFg}"/>
          <circle cx="-12.5" cy="-11.5" r="2" fill="${fgPure}"/>
          <ellipse cx="14" cy="-9" rx="5.2" ry="6.5" fill="${codeFg}"/>
          <circle cx="15.5" cy="-11.5" r="2" fill="${fgPure}"/>
          <path d="M -5 -1 Q 0 4 5 -1" fill="none" stroke="${codeFg}" stroke-width="1.8" stroke-linecap="round"/>
        </g>
        <path d="M -10 20 L 0 12 L 10 20" fill="none" stroke="${fg}" stroke-opacity="0.86" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>
        ${renderAccessory(s, w, sa)}
      </g>
    </g>
  </g>
</svg>
`;

  const chatColumnSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1000 1000" preserveAspectRatio="none">
  <defs>
    <linearGradient id="colBg" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${card}" stop-opacity="0.26"/>
      <stop offset="50%" stop-color="${card}" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="${card}" stop-opacity="0.24"/>
    </linearGradient>
    <linearGradient id="railGlow" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${link}" stop-opacity="0.34"/>
      <stop offset="45%" stop-color="${fgPure}" stop-opacity="0.10"/>
      <stop offset="100%" stop-color="${sa.accent}" stop-opacity="0.26"/>
    </linearGradient>
    <linearGradient id="pulse" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${sa.accent}" stop-opacity="0"/>
      <stop offset="50%" stop-color="${sa.accent}" stop-opacity="0.52"/>
      <stop offset="100%" stop-color="${sa.accent}" stop-opacity="0"/>
    </linearGradient>
    <style>
      @keyframes railPulse { 0%{transform:translateY(-220px)} 100%{transform:translateY(1120px)} }
      .rp { animation: railPulse 12s ease-in-out infinite; }
      @media (prefers-reduced-motion: reduce) { .rp { animation: none; opacity: 0; } }
    </style>
  </defs>
  <rect x="0" y="0" width="1000" height="1000" fill="url(#colBg)"/>
  <line x1="1" y1="0" x2="1" y2="1000" stroke="url(#railGlow)" stroke-width="2" vector-effect="non-scaling-stroke"/>
  <line x1="999" y1="0" x2="999" y2="1000" stroke="url(#railGlow)" stroke-width="2" vector-effect="non-scaling-stroke"/>
  <rect class="rp" x="0" y="0" width="2" height="180" fill="url(#pulse)"/>
  <rect class="rp" x="998" y="0" width="2" height="180" fill="url(#pulse)"/>
</svg>
`;

  return { homeSvg, chatSvg, chatColumnSvg };
}
