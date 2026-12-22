/**
 * Pure CSS-animated SVG scene renderer for FaserF Dark v3 — Living Cyber-Orb Mascot.
 * Zero scripts, zero external URLs, strict prefers-reduced-motion compliance.
 */

export const SEASONS = ["winter", "spring", "summer", "autumn"];
export const TIMES = ["dawn", "day", "dusk", "night"];
export const WEATHERS = ["clear", "cloudy", "rain", "snow", "storm", "fog"];

const TIME_PALETTE = {
  dawn:  { bg: "#080c18", meshA: "#3b5bdb", meshB: "#c084fc", meshC: "#f59e8b", haloOp: "0.46", moon: false, stars: false, rays: true  },
  day:   { bg: "#070b14", meshA: "#3b5bdb", meshB: "#56b6c2", meshC: "#7c5cff", haloOp: "0.48", moon: false, stars: false, rays: true  },
  dusk:  { bg: "#090a16", meshA: "#3b5bdb", meshB: "#f59e6b", meshC: "#a855f7", haloOp: "0.52", moon: true,  stars: true,  rays: false },
  night: { bg: "#040710", meshA: "#2541b2", meshB: "#38bdf8", meshC: "#6d28d9", haloOp: "0.44", moon: true,  stars: true,  rays: false },
};

const SEASON_ACCENT = {
  winter: { accent: "#7dd3fc", secondary: "#3b5bdb", prop: "#60a5fa", emote: "✦" },
  spring: { accent: "#f9a8d4", secondary: "#86efac", prop: "#f472b6", emote: "❀" },
  summer: { accent: "#fcd34d", secondary: "#38bdf8", prop: "#f59e0b", emote: "✦" },
  autumn: { accent: "#fb923c", secondary: "#d97706", prop: "#ea580c", emote: "●" },
};

function esc(v) {
  return String(v).replace(/[<>&"]/g, "");
}

function renderStars(tp) {
  if (!tp.stars) return "";
  const pts = [
    [160, 120, 1.5, 0], [310, 88, 1.2, 0.8], [470, 150, 1.8, 1.5], [640, 74, 1.3, 2.2],
    [960, 82, 1.6, 0.4], [1130, 134, 1.2, 1.8], [1290, 92, 1.9, 1.1], [1440, 165, 1.3, 2.6],
    [220, 260, 1.1, 1.9], [1380, 275, 1.4, 0.6], [540, 240, 1.0, 2.8], [1070, 228, 1.3, 1.3],
  ];
  const stars = pts
    .map(([x, y, r, d]) => `<circle class="twinkle" cx="${x}" cy="${y}" r="${r}" fill="#e2e8f0" style="animation-delay:${d}s"/>`)
    .join("");
  const moon = tp.moon
    ? `<g opacity="0.65"><circle cx="1370" cy="142" r="24" fill="#cbd5e1"/><circle cx="1380" cy="134" r="22" fill="${tp.bg}"/></g>`
    : "";
  return `${stars}${moon}`;
}

function renderWeather(weather, accent) {
  if (weather === "rain" || weather === "storm") {
    const drops = Array.from({ length: 18 }, (_, i) => {
      const x = 60 + ((i * 89) % 1480);
      const y = -40 - ((i * 37) % 180);
      const dur = (1.6 + (i % 4) * 0.25).toFixed(2);
      const del = ((i % 7) * 0.22).toFixed(2);
      return `<line class="rain" x1="${x}" y1="${y}" x2="${x - 16}" y2="${y + 42}" stroke="#7dd3fc" stroke-opacity="0.34" stroke-width="1.4" stroke-linecap="round" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
    const flash = weather === "storm"
      ? `<rect class="flash" width="1600" height="900" fill="#93c5fd" opacity="0"/>`
      : "";
    const clouds = `<g class="cloud" opacity="0.16"><ellipse cx="260" cy="128" rx="120" ry="34" fill="#cbd5e1"/><ellipse cx="1340" cy="116" rx="140" ry="38" fill="#cbd5e1"/></g>`;
    return `${clouds}${drops}${flash}`;
  }
  if (weather === "snow") {
    const flakes = Array.from({ length: 22 }, (_, i) => {
      const x = 40 + ((i * 73) % 1520);
      const r = (1.8 + (i % 3) * 1.0).toFixed(1);
      const dur = (7 + (i % 5) * 1.6).toFixed(1);
      const del = ((i % 8) * 0.7).toFixed(1);
      return `<circle class="snow" cx="${x}" cy="-20" r="${r}" fill="#e2f1ff" fill-opacity="0.62" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
    return flakes;
  }
  if (weather === "cloudy") {
    return `<g class="cloud" opacity="0.14"><ellipse cx="290" cy="146" rx="135" ry="36" fill="#cbd5e1"/><ellipse cx="360" cy="134" rx="90" ry="30" fill="#e2e8f0"/><ellipse cx="1290" cy="130" rx="148" ry="38" fill="#cbd5e1"/><ellipse cx="1210" cy="144" rx="96" ry="28" fill="#e2e8f0"/></g>`;
  }
  if (weather === "fog") {
    return `<g class="fog" opacity="0.14"><rect x="-120" y="340" width="1840" height="44" rx="22" fill="#cbd5e1"/><rect x="-180" y="420" width="1960" height="54" rx="27" fill="#94a3b8"/></g>`;
  }
  return `<g opacity="0.45"><circle class="twinkle" cx="680" cy="150" r="2.2" fill="${accent}"/><circle class="twinkle" cx="925" cy="166" r="2.0" fill="#56b6c2" style="animation-delay:1.2s"/></g>`;
}

function renderSeasonParticles(season, sa) {
  if (season === "spring") {
    return Array.from({ length: 10 }, (_, i) => {
      const x = 100 + ((i * 147) % 1400);
      const dur = (9 + (i % 4) * 1.8).toFixed(1);
      const del = ((i % 6) * 0.9).toFixed(1);
      return `<ellipse class="snow" cx="${x}" cy="-20" rx="4.5" ry="2.4" fill="${sa.accent}" fill-opacity="0.58" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
  }
  if (season === "autumn") {
    return Array.from({ length: 10 }, (_, i) => {
      const x = 120 + ((i * 139) % 1360);
      const dur = (8.5 + (i % 4) * 1.7).toFixed(1);
      const del = ((i % 6) * 0.85).toFixed(1);
      const col = i % 2 === 0 ? sa.accent : sa.prop;
      return `<ellipse class="snow" cx="${x}" cy="-20" rx="5.2" ry="2.8" fill="${col}" fill-opacity="0.55" style="animation-duration:${dur}s;animation-delay:${del}s"/>`;
    }).join("");
  }
  if (season === "summer") {
    return Array.from({ length: 8 }, (_, i) => {
      const x = 220 + ((i * 173) % 1180);
      const y = 180 + ((i * 59) % 260);
      return `<circle class="twinkle" cx="${x}" cy="${y}" r="2.4" fill="${sa.accent}" style="animation-delay:${(i * 0.55).toFixed(2)}s"/>`;
    }).join("");
  }
  return "";
}

function renderMascotAccessory(season, weather, sa) {
  let acc = "";
  if (weather === "rain" || weather === "storm") {
    acc += `<g transform="translate(800 132)">
      <path d="M -52 14 Q 0 -30 52 14 Z" fill="#3b5bdb" fill-opacity="0.88" stroke="#93c5fd" stroke-width="1.6"/>
      <line x1="0" y1="14" x2="0" y2="38" stroke="#cbd5e1" stroke-width="2" stroke-linecap="round"/>
      <circle cx="0" cy="-9" r="3" fill="#7dd3fc"/>
    </g>`;
  } else if (season === "winter") {
    acc += `<g>
      <path d="M 759 188 Q 800 148 841 188 Z" fill="${sa.secondary}" stroke="#93c5fd" stroke-width="1.4"/>
      <rect x="755" y="182" width="90" height="11" rx="5.5" fill="#e2e8f0" fill-opacity="0.92"/>
      <circle cx="800" cy="155" r="7.5" fill="#f8fafc"/>
      <path d="M 762 248 Q 800 264 838 248" fill="none" stroke="${sa.accent}" stroke-width="8" stroke-linecap="round"/>
      <rect x="822" y="250" width="9" height="20" rx="4" fill="${sa.accent}"/>
    </g>`;
  } else if (season === "spring") {
    acc += `<g>
      <path d="M 800 168 Q 798 152 784 146" fill="none" stroke="#4ade80" stroke-width="2.6" stroke-linecap="round"/>
      <ellipse cx="780" cy="144" rx="8" ry="4.2" fill="#4ade80" transform="rotate(-24 780 144)"/>
      <ellipse cx="811" cy="147" rx="7" ry="3.8" fill="#86efac" transform="rotate(22 811 147)"/>
    </g>`;
  } else if (season === "summer") {
    acc += `<g opacity="0.92">
      <rect x="769" y="201" width="26" height="15" rx="6" fill="#0f172a" stroke="${sa.accent}" stroke-width="1.8"/>
      <rect x="805" y="201" width="26" height="15" rx="6" fill="#0f172a" stroke="${sa.accent}" stroke-width="1.8"/>
      <line x1="795" y1="208" x2="805" y2="208" stroke="${sa.accent}" stroke-width="2"/>
    </g>`;
  } else if (season === "autumn") {
    acc += `<g>
      <ellipse cx="800" cy="176" rx="38" ry="12" fill="${sa.prop}" stroke="#fdba74" stroke-width="1.2" transform="rotate(-7 800 176)"/>
      <path d="M 764 248 Q 800 264 836 248" fill="none" stroke="${sa.accent}" stroke-width="7.5" stroke-linecap="round"/>
    </g>`;
  }
  return acc;
}

export function renderSceneSvgs({ season = "winter", time = "day", weather = "clear" } = {}) {
  const s = SEASONS.includes(season) ? season : "winter";
  const t = TIMES.includes(time) ? time : "day";
  const w = WEATHERS.includes(weather) ? weather : "clear";
  const tp = TIME_PALETTE[t];
  const sa = SEASON_ACCENT[s];
  const primary = "#3b5bdb";
  const link = "#6d8dff";
  const codeFg = "#56b6c2";
  const card = "#0e1422";
  const fg = "#eef2f9";

  const rays = tp.rays
    ? `<polygon points="620,0 980,0 1120,420 480,420" fill="${sa.accent}" fill-opacity="0.035"/>`
    : "";

  const homeSvg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1600 900" preserveAspectRatio="xMidYMid slice">
  <title>FaserF Dark v3 — ${esc(s)} ${esc(t)} ${esc(w)}</title>
  <defs>
    <radialGradient id="meshA" cx="50%" cy="24%" r="58%">
      <stop offset="0%" stop-color="${tp.meshA}" stop-opacity="0.50"/>
      <stop offset="44%" stop-color="${tp.meshA}" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshB" cx="79%" cy="34%" r="42%">
      <stop offset="0%" stop-color="${tp.meshB}" stop-opacity="0.22"/>
      <stop offset="56%" stop-color="${tp.meshB}" stop-opacity="0.04"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="meshC" cx="21%" cy="38%" r="42%">
      <stop offset="0%" stop-color="${tp.meshC}" stop-opacity="0.19"/>
      <stop offset="58%" stop-color="${tp.meshC}" stop-opacity="0.04"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <radialGradient id="orbHalo" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="${link}" stop-opacity="${tp.haloOp}"/>
      <stop offset="48%" stop-color="${primary}" stop-opacity="0.24"/>
      <stop offset="100%" stop-color="${tp.bg}" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="glassShell" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0.26"/>
      <stop offset="42%" stop-color="${primary}" stop-opacity="0.24"/>
      <stop offset="100%" stop-color="${card}" stop-opacity="0.90"/>
    </linearGradient>
    <linearGradient id="glassEdge" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0.58"/>
      <stop offset="50%" stop-color="${link}" stop-opacity="0.46"/>
      <stop offset="100%" stop-color="${codeFg}" stop-opacity="0.30"/>
    </linearGradient>
    <linearGradient id="shimmerGrad" x1="0%" y1="0%" x2="100%" y2="0%">
      <stop offset="0%" stop-color="#ffffff" stop-opacity="0"/>
      <stop offset="50%" stop-color="#ffffff" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="#ffffff" stop-opacity="0"/>
    </linearGradient>
    <pattern id="microGrid" width="56" height="56" patternUnits="userSpaceOnUse">
      <path d="M 56 0 L 0 0 0 56" fill="none" stroke="#ffffff" stroke-opacity="0.030" stroke-width="1"/>
    </pattern>
    <style>
      @keyframes driftA { 0%,100%{transform:translate(0,0) scale(1)} 50%{transform:translate(30px,-16px) scale(1.06)} }
      @keyframes driftB { 0%,100%{transform:translate(0,0) scale(1)} 50%{transform:translate(-34px,20px) scale(1.07)} }
      @keyframes botPlay {
        0%,100%{transform:translateY(0px) scale(1,1)}
        24%{transform:translateY(-11px) scale(0.98,1.02)}
        48%{transform:translateY(2px) scale(1.03,0.97)}
        62%{transform:translateY(-14px) scale(0.98,1.02)}
        78%{transform:translateY(-3px) scale(1.01,0.99)}
      }
      @keyframes waveHand {
        0%,100%{transform:rotate(0deg)}
        20%{transform:rotate(-26deg)}
        35%{transform:rotate(8deg)}
        50%{transform:rotate(-22deg)}
        65%{transform:rotate(0deg)}
      }
      @keyframes eyeLook {
        0%,20%,100%{transform:translate(0,0) scaleY(1)}
        28%,36%{transform:translate(-4px,0) scaleY(1)}
        46%,54%{transform:translate(4px,0) scaleY(1)}
        68%{transform:translate(0,0) scaleY(0.14)}
        74%{transform:translate(0,0) scaleY(1)}
      }
      @keyframes orbitSpin { from{transform:rotate(0deg)} to{transform:rotate(360deg)} }
      @keyframes haloBreath { 0%,100%{opacity:.62;transform:scale(.95)} 50%{opacity:1;transform:scale(1.09)} }
      @keyframes shimmerSweep { 0%{transform:translateX(-900px)} 100%{transform:translateX(1700px)} }
      @keyframes twinkle { 0%,100%{opacity:.28} 50%{opacity:1} }
      @keyframes rainFall { from{transform:translate(0,0)} to{transform:translate(-180px,960px)} }
      @keyframes snowFall { from{transform:translate(0,0)} to{transform:translate(56px,940px)} }
      @keyframes cloudDrift { 0%,100%{transform:translateX(0)} 50%{transform:translateX(38px)} }
      @keyframes fogDrift { 0%,100%{transform:translateX(-24px)} 50%{transform:translateX(24px)} }
      @keyframes lightning { 0%,90%,94%,100%{opacity:0} 91%{opacity:.22} 92.5%{opacity:.05} }
      @keyframes emoteFloat { 0%,100%{transform:translateY(0);opacity:.45} 50%{transform:translateY(-14px);opacity:.95} }
      .mA{transform-origin:50% 24%;animation:driftA 24s ease-in-out infinite}
      .mB{transform-origin:76% 34%;animation:driftB 30s ease-in-out infinite}
      .mC{transform-origin:24% 38%;animation:driftA 28s ease-in-out infinite reverse}
      .bot{transform-origin:800px 220px;animation:botPlay 5.8s ease-in-out infinite}
      .handL{transform-origin:744px 228px;animation:waveHand 4.8s ease-in-out infinite}
      .handR{transform-origin:856px 228px;animation:waveHand 4.8s ease-in-out infinite reverse}
      .eyes{transform-origin:800px 214px;animation:eyeLook 7.5s ease-in-out infinite}
      .halo{transform-origin:800px 220px;animation:haloBreath 5.2s ease-in-out infinite}
      .orbit1{transform-origin:800px 220px;animation:orbitSpin 18s linear infinite}
      .orbit2{transform-origin:800px 220px;animation:orbitSpin 26s linear infinite reverse}
      .shimmer{animation:shimmerSweep 12s linear infinite}
      .twinkle{animation:twinkle 3.8s ease-in-out infinite}
      .rain{animation:rainFall 1.8s linear infinite}
      .snow{animation:snowFall 9s linear infinite}
      .cloud{animation:cloudDrift 22s ease-in-out infinite}
      .fog{animation:fogDrift 18s ease-in-out infinite}
      .flash{animation:lightning 11s ease-in-out infinite}
      .emote{animation:emoteFloat 4.2s ease-in-out infinite}
      @media (prefers-reduced-motion: reduce){
        .mA,.mB,.mC,.bot,.handL,.handR,.eyes,.halo,.orbit1,.orbit2,.shimmer,.twinkle,.rain,.snow,.cloud,.fog,.flash,.emote{animation:none}
      }
    </style>
  </defs>

  <rect width="1600" height="900" fill="${tp.bg}"/>
  <g class="mA"><rect width="1600" height="900" fill="url(#meshA)"/></g>
  <g class="mB"><rect width="1600" height="900" fill="url(#meshB)"/></g>
  <g class="mC"><rect width="1600" height="900" fill="url(#meshC)"/></g>
  ${rays}
  <rect width="1600" height="900" fill="url(#microGrid)"/>
  ${renderStars(tp)}
  ${renderWeather(w, sa.accent)}
  ${renderSeasonParticles(s, sa)}

  <!-- 3-tier frosted glass horizon panels -->
  <rect x="275" y="96" width="1050" height="248" rx="34" fill="#ffffff" fill-opacity="0.025" stroke="#ffffff" stroke-opacity="0.08" stroke-width="1"/>
  <rect x="325" y="116" width="950" height="208" rx="28" fill="${card}" fill-opacity="0.22" stroke="url(#glassEdge)" stroke-opacity="0.30" stroke-width="1"/>
  <rect class="shimmer" x="0" y="116" width="220" height="208" fill="url(#shimmerGrad)" opacity="0.45"/>

  <!-- Cute Living FaserF Cyber-Orb Companion -->
  <circle class="halo" cx="800" cy="220" r="112" fill="url(#orbHalo)"/>
  <g class="orbit1">
    <ellipse cx="800" cy="220" rx="96" ry="30" fill="none" stroke="${link}" stroke-opacity="0.32" stroke-width="1.2" transform="rotate(-14 800 220)"/>
    <circle cx="892" cy="201" r="4.2" fill="${sa.accent}"/>
  </g>
  <g class="orbit2">
    <ellipse cx="800" cy="220" rx="80" ry="24" fill="none" stroke="${codeFg}" stroke-opacity="0.26" stroke-width="1" transform="rotate(19 800 220)"/>
    <circle cx="728" cy="198" r="3.2" fill="${codeFg}"/>
  </g>

  <g class="bot">
    <!-- Cute waving floating hover-hands -->
    <ellipse class="handL" cx="734" cy="228" rx="11" ry="8" fill="url(#glassShell)" stroke="url(#glassEdge)" stroke-width="1.5"/>
    <ellipse class="handR" cx="866" cy="228" rx="11" ry="8" fill="url(#glassShell)" stroke="url(#glassEdge)" stroke-width="1.5"/>
    <!-- Rounded chubby glass chassis -->
    <rect x="748" y="170" width="104" height="96" rx="46" fill="url(#glassShell)" stroke="url(#glassEdge)" stroke-width="2"/>
    <!-- Dark visor -->
    <rect x="762" y="196" width="76" height="33" rx="16.5" fill="#050912" fill-opacity="0.92" stroke="#ffffff" stroke-opacity="0.16" stroke-width="1"/>
    <!-- Rosy-cyan cheek blushes -->
    <ellipse cx="772" cy="220" rx="5.5" ry="2.8" fill="#f472b6" fill-opacity="0.52"/>
    <ellipse cx="828" cy="220" rx="5.5" ry="2.8" fill="#f472b6" fill-opacity="0.52"/>
    <!-- Expressive moving eyes + tiny smile -->
    <g class="eyes">
      <ellipse cx="785" cy="211" rx="5.6" ry="6.8" fill="${codeFg}"/>
      <circle cx="787" cy="208.5" r="2.0" fill="#ffffff" opacity="0.9"/>
      <ellipse cx="815" cy="211" rx="5.6" ry="6.8" fill="${codeFg}"/>
      <circle cx="817" cy="208.5" r="2.0" fill="#ffffff" opacity="0.9"/>
      <path d="M 795 219 Q 800 224 805 219" fill="none" stroke="${codeFg}" stroke-width="1.8" stroke-linecap="round"/>
    </g>
    <!-- FaserF monogram chest core -->
    <path d="M793 238h14v3h-10v3.5h8v2.8h-8v5.5H793V238z" fill="${fg}" fill-opacity="0.82"/>
    <!-- Top specular reflection -->
    <path d="M768 188 A 40 36 0 0 1 828 183" fill="none" stroke="#ffffff" stroke-opacity="0.45" stroke-width="2.2" stroke-linecap="round"/>
    <!-- Seasonal / weather accessory -->
    ${renderMascotAccessory(s, w, sa)}
    <!-- Floating micro-emote -->
    <text class="emote" x="858" y="172" font-size="16" fill="${sa.accent}" font-family="sans-serif">${sa.emote}</text>
    <!-- Thruster glow -->
    <ellipse cx="800" cy="278" rx="24" ry="4.5" fill="${link}" fill-opacity="0.34"/>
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
      @keyframes auraBreath { 0%,100%{opacity:.72} 50%{opacity:1} }
      @keyframes wmFloat { 0%,100%{transform:translateY(0)} 50%{transform:translateY(-6px)} }
      .aura { animation: auraBreath 26s ease-in-out infinite; }
      .wm { animation: wmFloat 8s ease-in-out infinite; }
      @media (prefers-reduced-motion: reduce) { .aura,.wm { animation: none; opacity: 0.85; } }
    </style>
  </defs>
  <rect width="1600" height="900" fill="${tp.bg}"/>
  <g class="aura"><rect width="1600" height="900" fill="url(#topAura)"/><rect width="1600" height="900" fill="url(#botAura)"/></g>
  <rect width="1600" height="900" fill="url(#dots)"/>
  <g class="wm" opacity="0.14">
    <rect x="1464" y="774" width="64" height="58" rx="26" fill="${card}" stroke="${link}" stroke-width="1.6"/>
    <ellipse cx="1496" cy="804" rx="54" ry="15" fill="none" stroke="${sa.accent}" stroke-width="1" transform="rotate(-18 1496 804)"/>
    <rect x="1474" y="791" width="44" height="19" rx="9.5" fill="#050912"/>
    <circle cx="1487" cy="800.5" r="3" fill="${codeFg}"/>
    <circle cx="1505" cy="800.5" r="3" fill="${codeFg}"/>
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
      <stop offset="50%" stop-color="${sa.accent}" stop-opacity="0.48"/>
      <stop offset="100%" stop-color="${sa.accent}" stop-opacity="0"/>
    </linearGradient>
    <style>
      @keyframes railPulse { 0%{transform:translateY(-220px)} 100%{transform:translateY(1120px)} }
      .rp { animation: railPulse 14s ease-in-out infinite; }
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
