/**
 * Pure CSS-animated SVG scene renderer for FaserF Dark v4 — Original Zero-G Mascot.
 * Nested (0,0) transform wrappers guarantee smooth high-visibility choreography
 * in Chromium/Electron <img> SVG mode. Zero scripts, zero external URLs.
 */
import { buildGreetings } from "./greetings.mjs";

export const SEASONS = ["winter", "spring", "summer", "autumn"];
export const TIMES = ["dawn", "day", "dusk", "night"];
export const WEATHERS = ["clear", "cloudy", "rain", "snow", "storm", "fog"];

const TIME_PALETTE = {
  dawn:  { bg: "#080c18", meshA: "#3b5bdb", meshB: "#c084fc", meshC: "#f59e8b", moon: false, stars: false, rays: true  },
  day:   { bg: "#070b14", meshA: "#3b5bdb", meshB: "#56b6c2", meshC: "#7c5cff", moon: false, stars: false, rays: true  },
  dusk:  { bg: "#090a16", meshA: "#3b5bdb", meshB: "#f59e6b", meshC: "#a855f7", moon: true,  stars: true,  rays: false },
  night: { bg: "#040710", meshA: "#2541b2", meshB: "#38bdf8", meshC: "#6d28d9", moon: true,  stars: true,  rays: false },
};

const SEASON_ACCENT = {
  winter: { accent: "#7dd3fc", secondary: "#3b5bdb", prop: "#60a5fa", emote: "✦" },
  spring: { accent: "#f9a8d4", secondary: "#86efac", prop: "#f472b6", emote: "❀" },
  summer: { accent: "#fcd34d", secondary: "#38bdf8", prop: "#f59e0b", emote: "✦" },
  autumn: { accent: "#fb923c", secondary: "#d97706", prop: "#ea580c", emote: "●" },
};

const esc = (v) => String(v).replace(/[<>&"]/g, "");

function renderStars(tp) {
  if (!tp.stars) return "";
  const pts = [
    [140, 110, 1.6, 0], [290, 82, 1.2, 0.7], [460, 146, 1.8, 1.4], [640, 72, 1.3, 2.0],
    [960, 80, 1.7, 0.4], [1135, 130, 1.2, 1.7], [1295, 88, 1.9, 1.0], [1460, 158, 1.3, 2.4],
    [220, 260, 1.1, 1.8], [1390, 268, 1.4, 0.6],
  ];
  const stars = pts.map(([x, y, r, d]) => `<circle class="twinkle" cx="${x}" cy="${y}" r="${r}" fill="#e2e8f0" style="animation-delay:${d}s"/>`).join("");
  const moon = tp.moon ? `<g opacity="0.68"><circle cx="1380" cy="138" r="24" fill="#cbd5e1"/><circle cx="1390" cy="130" r="22" fill="${tp.bg}"/></g>` : "";
  return `${stars}${moon}`;
}

function renderWeather(weather, accent) {
  if (weather === "rain" || weather === "storm") {
    const drops = Array.from({ length: 22 }, (_, i) => {
      const x = 50 + ((i * 73) % 1520);
      const y = -40 - ((i * 39) % 190);
      const dur = (1.35 + (i % 4) * 0.22).toFixed(2);
      const del = ((i % 7) * 0.20).toFixed(2);
      return `<line class="rain" x1="${x}" y1="${y}" x2="${x - 18}" y2="${y + 44}" stroke="#7dd3fc" stroke-opacity="0.38" stroke-width="1.5" stroke-linecap="round" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
    const flash = weather === "storm" ? `<rect class="flash" width="1600" height="900" fill="#93c5fd" opacity="0"/>` : "";
    return `<g class="cloud" opacity="0.16"><ellipse cx="260" cy="126" rx="125" ry="34" fill="#cbd5e1"/><ellipse cx="1330" cy="112" rx="145" ry="38" fill="#cbd5e1"/></g>${drops}${flash}`;
  }
  if (weather === "snow") {
    return Array.from({ length: 24 }, (_, i) => {
      const x = 40 + ((i * 67) % 1520);
      const r = (1.8 + (i % 3) * 1.1).toFixed(1);
      const dur = (6 + (i % 5) * 1.4).toFixed(1);
      const del = ((i % 8) * 0.65).toFixed(1);
      return `<circle class="snow" cx="${x}" cy="-20" r="${r}" fill="#e2f1ff" fill-opacity="0.65" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
  }
  if (weather === "cloudy") {
    return `<g class="cloud" opacity="0.16"><ellipse cx="280" cy="142" rx="140" ry="36" fill="#cbd5e1"/><ellipse cx="1300" cy="126" rx="150" ry="38" fill="#cbd5e1"/></g>`;
  }
  if (weather === "fog") {
    return `<g class="fog" opacity="0.15"><rect x="-120" y="340" width="1840" height="44" rx="22" fill="#cbd5e1"/><rect x="-180" y="418" width="1960" height="54" rx="27" fill="#94a3b8"/></g>`;
  }
  return `<g opacity="0.5"><circle class="twinkle" cx="650" cy="140" r="2.4" fill="${accent}"/><circle class="twinkle" cx="960" cy="156" r="2.2" fill="#56b6c2" style="animation-delay:1.1s"/></g>`;
}

function renderSeasonParticles(season, sa) {
  if (season === "spring" || season === "autumn") {
    return Array.from({ length: 11 }, (_, i) => {
      const x = 90 + ((i * 139) % 1420);
      const dur = (7.5 + (i % 4) * 1.5).toFixed(1);
      const del = ((i % 6) * 0.8).toFixed(1);
      const col = i % 2 === 0 ? sa.accent : sa.prop;
      return `<ellipse class="snow" cx="${x}" cy="-20" rx="5" ry="2.6" fill="${col}" fill-opacity="0.6" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
  }
  if (season === "summer") {
    return Array.from({ length: 9 }, (_, i) => {
      const x = 200 + ((i * 163) % 1200);
      const y = 160 + ((i * 53) % 250);
      return `<circle class="twinkle" cx="${x}" cy="${y}" r="2.5" fill="${sa.accent}" style="animation-delay:${(i * 0.5).toFixed(2)}s"/>`;
    }).join("");
  }
  return "";
}

function renderAccessory(season, weather, sa) {
  if (weather === "rain" || weather === "storm") {
    return `<g transform="translate(0 -76)">
      <path d="M -52 14 Q 0 -30 52 14 Z" fill="#3b5bdb" fill-opacity="0.90" stroke="#93c5fd" stroke-width="1.6"/>
      <line x1="0" y1="14" x2="0" y2="34" stroke="#cbd5e1" stroke-width="2" stroke-linecap="round"/>
      <circle cx="0" cy="-9" r="3.2" fill="#7dd3fc"/>
    </g>`;
  }
  if (season === "winter") {
    return `<g>
      <path d="M -42 -28 Q 0 -68 42 -28 Z" fill="${sa.secondary}" stroke="#93c5fd" stroke-width="1.5"/>
      <rect x="-46" y="-34" width="92" height="11" rx="5.5" fill="#e2e8f0" fill-opacity="0.94"/>
      <circle cx="0" cy="-60" r="7.5" fill="#f8fafc"/>
      <path d="M -38 26 Q 0 42 38 26" fill="none" stroke="${sa.accent}" stroke-width="7.5" stroke-linecap="round"/>
    </g>`;
  }
  if (season === "spring") {
    return `<g><path d="M 0 -46 Q -2 -62 -16 -68" fill="none" stroke="#4ade80" stroke-width="2.6" stroke-linecap="round"/>
      <ellipse cx="-20" cy="-70" rx="8" ry="4" fill="#4ade80" transform="rotate(-24 -20 -70)"/>
      <ellipse cx="10" cy="-67" rx="7" ry="3.8" fill="#86efac" transform="rotate(22 10 -67)"/></g>`;
  }
  if (season === "summer") {
    return `<g><rect x="-31" y="-17" width="25" height="14" rx="5" fill="#0f172a" stroke="${sa.accent}" stroke-width="1.8"/>
      <rect x="6" y="-17" width="25" height="14" rx="5" fill="#0f172a" stroke="${sa.accent}" stroke-width="1.8"/>
      <line x1="-6" y1="-10" x2="6" y2="-10" stroke="${sa.accent}" stroke-width="2"/></g>`;
  }
  if (season === "autumn") {
    return `<g><ellipse cx="0" cy="-42" rx="38" ry="12" fill="${sa.prop}" stroke="#fdba74" stroke-width="1.2" transform="rotate(-7)"/>
      <path d="M -36 26 Q 0 42 36 26" fill="none" stroke="${sa.accent}" stroke-width="7" stroke-linecap="round"/></g>`;
  }
  return "";
}

export function renderSceneSvgs({ season = "winter", time = "day", weather = "clear", name = "Fabian", lang = "de" } = {}) {
  const s = SEASONS.includes(season) ? season : "winter";
  const t = TIMES.includes(time) ? time : "day";
  const w = WEATHERS.includes(weather) ? weather : "clear";
  const tp = TIME_PALETTE[t];
  const sa = SEASON_ACCENT[s];
  const [g1, g2, g3] = buildGreetings({ name, lang, season: s, time: t, weather: w });
  const primary = "#3b5bdb";
  const link = "#6d8dff";
  const codeFg = "#56b6c2";
  const card = "#0e1422";
  const fg = "#eef2f9";

  const rays = tp.rays ? `<polygon points="580,0 1020,0 1160,440 440,440" fill="${sa.accent}" fill-opacity="0.036"/>` : "";

  const homeSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <title>FaserF Dark v4 — ${esc(s)} ${esc(t)} ${esc(w)}</title>
  <defs>
    <radialGradient id="meshA" cx="50%" cy="22%" r="58%">
      <stop offset="0%" stop-color="${tp.meshA}" stop-opacity="0.52"/>
      <stop offset="45%" stop-color="${tp.meshA}" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshB" cx="79%" cy="34%" r="42%">
      <stop offset="0%" stop-color="${tp.meshB}" stop-opacity="0.22"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshC" cx="21%" cy="38%" r="42%">
      <stop offset="0%" stop-color="${tp.meshC}" stop-opacity="0.18"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbHalo" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="${link}" stop-opacity="0.50"/>
      <stop offset="50%" stop-color="${primary}" stop-opacity="0.20"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="beam" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${codeFg}" stop-opacity="0.34"/>
      <stop offset="100%" stop-color="${primary}" stop-opacity="0"/>
    </linearGradient>
    <linearGradient id="shell" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0.28"/>
      <stop offset="46%" stop-color="${primary}" stop-opacity="0.26"/>
      <stop offset="100%" stop-color="${card}" stop-opacity="0.92"/>
    </linearGradient>
    <linearGradient id="edge" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0.62"/>
      <stop offset="50%" stop-color="${link}" stop-opacity="0.48"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0.34"/>
    </linearGradient>
    <linearGradient id="shimmerGrad" x1="0%" y1="0%" x2="100%" y2="0%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0"/>
      <stop offset="50%" stop-color="#ffffff" stop-opacity="0.18"/>
      <stop offset="100%" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <pattern id="microGrid" width="56" height="56" patternUnits="userSpaceOnUse">
      <path d="M 56 0 L 0 0 0 56" fill="none" stroke="#ffffff" stroke-opacity="0.032" stroke-width="1"/>
    </pattern>
    <style>
      @keyframes patrolZeroG {
        0%,100%{transform:translateX(0px) rotate(0deg)}
        20%{transform:translateX(-150px) rotate(-9deg)}
        42%{transform:translateX(-60px) rotate(4deg)}
        64%{transform:translateX(150px) rotate(9deg)}
        84%{transform:translateX(55px) rotate(-5deg)}
      }
      @keyframes bobZeroG {
        0%,100%{transform:translateY(0px) scale(1,1)}
        25%{transform:translateY(-18px) scale(0.97,1.03)}
        50%{transform:translateY(6px) scale(1.04,0.96)}
        75%{transform:translateY(-22px) scale(0.97,1.03)}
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
      @keyframes shimmerSweep { 0%{transform:translateX(-900px)} 100%{transform:translateX(1700px)} }
      @keyframes twinkle { 0%,100%{opacity:.25} 50%{opacity:1} }
      @keyframes rainFall { from{transform:translate(0,0)} to{transform:translate(-190px,960px)} }
      @keyframes snowFall { from{transform:translate(0,0)} to{transform:translate(56px,940px)} }
      @keyframes cloudDrift { 0%,100%{transform:translateX(0)} 50%{transform:translateX(44px)} }
      @keyframes fogDrift { 0%,100%{transform:translateX(-28px)} 50%{transform:translateX(28px)} }
      @keyframes lightning { 0%,90%,94%,100%{opacity:0} 91%{opacity:.22} 92.5%{opacity:.05} }
      @keyframes greetCycle {
        0%,28%{opacity:1;transform:translateY(0)}
        33%,95%{opacity:0;transform:translateY(-6px)}
        100%{opacity:1;transform:translateY(0)}
      }
      .patrol{animation:patrolZeroG 14s ease-in-out infinite}
      .bob{animation:bobZeroG 4.4s ease-in-out infinite}
      .finL{animation:finWaveL 2.2s ease-in-out infinite}
      .finR{animation:finWaveR 2.2s ease-in-out infinite}
      .eyes{animation:eyeMove 6.4s ease-in-out infinite}
      .cube1{animation:liftCube 3.8s ease-in-out infinite}
      .cube2{animation:liftCube 4.6s ease-in-out infinite 1.2s}
      .cube3{animation:liftCube 4.1s ease-in-out infinite 2.3s}
      .ringSpin{animation:haloSpin 12s linear infinite}
      .shimmer{animation:shimmerSweep 11s linear infinite}
      .twinkle{animation:twinkle 3.2s ease-in-out infinite}
      .rain{animation:rainFall 1.5s linear infinite}
      .snow{animation:snowFall 8s linear infinite}
      .cloud{animation:cloudDrift 20s ease-in-out infinite}
      .fog{animation:fogDrift 16s ease-in-out infinite}
      .flash{animation:lightning 10s ease-in-out infinite}
      .g1{animation:greetCycle 18s ease-in-out infinite}
      .g2{animation:greetCycle 18s ease-in-out infinite -6s}
      .g3{animation:greetCycle 18s ease-in-out infinite -12s}
      @media (prefers-reduced-motion: reduce){
        .patrol,.bob,.finL,.finR,.eyes,.cube1,.cube2,.cube3,.ringSpin,.shimmer,.twinkle,.rain,.snow,.cloud,.fog,.flash{animation:none}
        .g2,.g3{opacity:0}
      }
    </style>
  </defs>

  <rect width="1600" height="900" fill="${tp.bg}"/>
  <rect width="1600" height="900" fill="url(#meshA)"/>
  <rect width="1600" height="900" fill="url(#meshB)"/>
  <rect width="1600" height="900" fill="url(#meshC)"/>
  ${rays}
  <rect width="1600" height="900" fill="url(#microGrid)"/>
  ${renderStars(tp)}
  ${renderWeather(w, sa.accent)}
  ${renderSeasonParticles(s, sa)}

  <!-- 3-tier frosted glass horizon panels -->
  <rect x="260" y="90" width="1080" height="258" rx="34" fill="#ffffff" fill-opacity="0.025" stroke="#ffffff" stroke-opacity="0.09" stroke-width="1"/>
  <rect x="310" y="110" width="980" height="218" rx="28" fill="${card}" fill-opacity="0.24" stroke="url(#edge)" stroke-opacity="0.34" stroke-width="1"/>
  <rect class="shimmer" x="0" y="110" width="220" height="218" fill="url(#shimmerGrad)" opacity="0.45"/>

  <!-- Personalized rotating frosted greeting pill -->
  <g transform="translate(800 132)">
    <rect x="-215" y="-20" width="430" height="36" rx="18" fill="${card}" fill-opacity="0.72" stroke="url(#edge)" stroke-opacity="0.42" stroke-width="1"/>
    <text class="g1" x="0" y="3" text-anchor="middle" font-size="14" font-weight="600" fill="${fg}" font-family="system-ui,Segoe UI,sans-serif">${esc(g1)}</text>
    <text class="g2" x="0" y="3" text-anchor="middle" font-size="13.5" font-weight="500" fill="${sa.accent}" font-family="system-ui,Segoe UI,sans-serif">${esc(g2)}</text>
    <text class="g3" x="0" y="3" text-anchor="middle" font-size="13.5" font-weight="500" fill="${link}" font-family="system-ui,Segoe UI,sans-serif">${esc(g3)}</text>
  </g>

  <!-- Original Zero-G Levitation Pod Mascot (patrols + lifts cubes) -->
  <g transform="translate(800 228)">
    <g class="patrol">
      <g class="bob">
        <circle r="92" fill="url(#orbHalo)"/>
        <!-- Anti-gravity tractor beam lifting tiny glass cubes upward -->
        <polygon points="-32,36 32,36 58,96 -58,96" fill="url(#beam)"/>
        <g transform="translate(-26 62)"><rect class="cube1" x="-5" y="-5" width="10" height="10" rx="2" fill="${sa.accent}" fill-opacity="0.85"/></g>
        <g transform="translate(4 72)"><rect class="cube2" x="-4" y="-4" width="8" height="8" rx="2" fill="${codeFg}" fill-opacity="0.9"/></g>
        <g transform="translate(26 60)"><rect class="cube3" x="-4.5" y="-4.5" width="9" height="9" rx="2" fill="${link}" fill-opacity="0.85"/></g>

        <!-- Spinning magnetic anti-gravity ring -->
        <g class="ringSpin">
          <ellipse cx="0" cy="40" rx="56" ry="12" fill="none" stroke="${codeFg}" stroke-opacity="0.58" stroke-width="2" stroke-dasharray="28 10"/>
          <circle cx="56" cy="40" r="3.6" fill="${sa.accent}"/>
        </g>

        <!-- 3 Magnetic stabilizer fins (left/right wave actively!) -->
        <g transform="translate(-52 2)"><rect class="finL" x="-14" y="-6" width="18" height="12" rx="6" fill="url(#shell)" stroke="url(#edge)" stroke-width="1.4"/></g>
        <g transform="translate(52 2)"><rect class="finR" x="-4" y="-6" width="18" height="12" rx="6" fill="url(#shell)" stroke="url(#edge)" stroke-width="1.4"/></g>

        <!-- Sleek pebble-capsule Zero-G chassis -->
        <path d="M -46 6 C -46 -34 -26 -48 0 -48 C 26 -48 46 -34 46 6 C 46 28 28 38 0 38 C -28 38 -46 28 -46 6 Z" fill="url(#shell)" stroke="url(#edge)" stroke-width="2.2"/>
        <!-- Visor screen -->
        <rect x="-34" y="-22" width="68" height="30" rx="15" fill="#040812" fill-opacity="0.94" stroke="#ffffff" stroke-opacity="0.18" stroke-width="1"/>
        <!-- Cheek blushes -->
        <ellipse cx="-24" cy="-1" rx="5" ry="2.4" fill="#f472b6" fill-opacity="0.5"/>
        <ellipse cx="24" cy="-1" rx="5" ry="2.4" fill="#f472b6" fill-opacity="0.5"/>
        <!-- Expressive animated eyes + happy smile -->
        <g class="eyes">
          <ellipse cx="-14" cy="-9" rx="5.2" ry="6.5" fill="${codeFg}"/>
          <circle cx="-12.5" cy="-11.5" r="2" fill="#ffffff"/>
          <ellipse cx="14" cy="-9" rx="5.2" ry="6.5" fill="${codeFg}"/>
          <circle cx="15.5" cy="-11.5" r="2" fill="#ffffff"/>
          <path d="M -5 -1 Q 0 4 5 -1" fill="none" stroke="${codeFg}" stroke-width="1.8" stroke-linecap="round"/>
        </g>
        <!-- Original zero-G chevron chest core (no trademarked mark) -->
        <path d="M -10 20 L 0 12 L 10 20" fill="none" stroke="${fg}" stroke-opacity="0.86" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>
        <circle cx="0" cy="24" r="2.2" fill="${sa.accent}"/>
        <!-- Top specular reflection -->
        <path d="M -30 -32 A 34 28 0 0 1 28 -36" fill="none" stroke="#ffffff" stroke-opacity="0.48" stroke-width="2.2" stroke-linecap="round"/>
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
      <stop offset="0%" stop-color="${sa.accent}" stop-opacity="0.10"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <pattern id="dots" width="42" height="42" patternUnits="userSpaceOnUse">
      <circle cx="1.2" cy="1.2" r="0.8" fill="#ffffff" fill-opacity="0.030"/>
    </pattern>
    <style>
      @keyframes wmFloat { 0%,100%{transform:translateY(0)} 50%{transform:translateY(-10px)} }
      .wm { animation: wmFloat 6s ease-in-out infinite; }
      @media (prefers-reduced-motion: reduce) { .wm { animation: none; } }
    </style>
  </defs>
  <rect width="1600" height="900" fill="${tp.bg}"/>
  <rect width="1600" height="900" fill="url(#topAura)"/>
  <rect width="1600" height="900" fill="url(#botAura)"/>
  <rect width="1600" height="900" fill="url(#dots)"/>
  <g transform="translate(1496 804)" opacity="0.15">
    <g class="wm">
      <path d="M -28 4 C -28 -20 -16 -30 0 -30 C 16 -30 28 -20 28 4 C 28 18 17 24 0 24 C -17 24 -28 18 -28 4 Z" fill="${card}" stroke="${link}" stroke-width="1.6"/>
      <ellipse cx="0" cy="26" rx="34" ry="8" fill="none" stroke="${sa.accent}" stroke-width="1"/>
      <rect x="-20" y="-12" width="40" height="17" rx="8.5" fill="#050912"/>
      <circle cx="-8" cy="-3.5" r="2.8" fill="${codeFg}"/>
      <circle cx="8" cy="-3.5" r="2.8" fill="${codeFg}"/>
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
      <stop offset="45%" stop-color="#ffffff" stop-opacity="0.10"/>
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
