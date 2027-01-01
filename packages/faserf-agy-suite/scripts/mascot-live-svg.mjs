/**
 * Live activity chatColumn SVG renderer for the FaserF Living Cyber-Orb mascot.
 * Combines CSS @keyframes ambient motion with SMIL prop animations and respects
 * prefers-reduced-motion. Zero hardcoded palette hex literals.
 */
import { C, SEASON_ACCENT, escXml } from "./mascot-palette.mjs";
import { normalizeHat, renderHat } from "./mascot-hats.mjs";
import { WORKING_ACTS, getActivitySpec, normalizeAct, renderSubagentBuddies } from "./mascot-props.mjs";

export const VALID_PERCHES = ["auto", "box", "above-queue", "top-right"];

export function resolvePerchCoords(perch, act) {
  const mode = VALID_PERCHES.includes(perch) ? perch : "auto";
  if (mode === "top-right") return { x: 810, y: 165, scale: 0.92, resolved: "top-right" };
  if (mode === "above-queue") return { x: 500, y: 742, scale: 0.95, resolved: "above-queue" };
  if (mode === "auto" && WORKING_ACTS.has(act)) return { x: 500, y: 742, scale: 0.95, resolved: "above-queue" };
  return { x: 500, y: 842, scale: 0.95, resolved: "box" };
}

function renderEyes(eyesMode, eyeColor, glintEyes) {
  const glint = glintEyes
    ? `<g class="glint">
        <circle cx="-11.5" cy="-12.5" r="2.2" fill="${C.fgPure}">
          <animate attributeName="opacity" values="0.5;1;0.5" dur="1.8s" repeatCount="indefinite"/>
        </circle>
        <circle cx="16.5" cy="-12.5" r="2.2" fill="${C.fgPure}">
          <animate attributeName="opacity" values="0.5;1;0.5" dur="1.8s" begin="0.3s" repeatCount="indefinite"/>
        </circle>
      </g>`
    : `<circle cx="-12.5" cy="-11.5" r="2" fill="${C.fgPure}"/><circle cx="15.5" cy="-11.5" r="2" fill="${C.fgPure}"/>`;

  if (eyesMode === "sleepy") {
    return `<path d="M -20 -9 Q -14 -4 -8 -9" fill="none" stroke="${eyeColor}" stroke-width="2.6" stroke-linecap="round"/>
      <path d="M 8 -9 Q 14 -4 20 -9" fill="none" stroke="${eyeColor}" stroke-width="2.6" stroke-linecap="round"/>
      <circle cx="0" cy="1" r="2.2" fill="${eyeColor}" opacity="0.6"/>`;
  }
  if (eyesMode === "happy") {
    return `<path d="M -20 -7 Q -14 -16 -8 -7" fill="none" stroke="${eyeColor}" stroke-width="3" stroke-linecap="round"/>
      <path d="M 8 -7 Q 14 -16 20 -7" fill="none" stroke="${eyeColor}" stroke-width="3" stroke-linecap="round"/>
      <path d="M -7 -1 Q 0 6 7 -1" fill="none" stroke="${eyeColor}" stroke-width="2.2" stroke-linecap="round"/>`;
  }
  if (eyesMode === "starry") {
    return `<path d="M -14 -16 L -12 -11 L -7 -11 L -11 -7 L -9 -2 L -14 -5 L -19 -2 L -17 -7 L -21 -11 L -16 -11 Z" fill="${C.gold}"/>
      <path d="M 14 -16 L 16 -11 L 21 -11 L 17 -7 L 19 -2 L 14 -5 L 9 -2 L 11 -7 L 7 -11 L 12 -11 Z" fill="${C.gold}"/>
      <path d="M -6 0 Q 0 6 6 0" fill="none" stroke="${eyeColor}" stroke-width="2" stroke-linecap="round"/>`;
  }
  if (eyesMode === "alert") {
    return `<ellipse cx="-14" cy="-9" rx="5.8" ry="7" fill="${C.errSoft}"/>
      <ellipse cx="14" cy="-9" rx="5.8" ry="7" fill="${C.errSoft}"/>
      ${glint}
      <path d="M -6 2 Q 0 -3 6 2" fill="none" stroke="${C.errSoft}" stroke-width="2" stroke-linecap="round"/>`;
  }
  if (eyesMode === "focused") {
    return `<rect x="-20" y="-12" width="12" height="7" rx="3.2" fill="${eyeColor}"/>
      <rect x="8" y="-12" width="12" height="7" rx="3.2" fill="${eyeColor}"/>
      ${glint}
      <line x1="-5" y1="0" x2="5" y2="0" stroke="${eyeColor}" stroke-width="1.9" stroke-linecap="round"/>`;
  }
  return `<ellipse cx="-14" cy="-9" rx="5.2" ry="6.5" fill="${eyeColor}"/>
    <ellipse cx="14" cy="-9" rx="5.2" ry="6.5" fill="${eyeColor}"/>
    ${glint}
    <path d="M -5 -1 Q 0 4 5 -1" fill="none" stroke="${eyeColor}" stroke-width="1.8" stroke-linecap="round"/>`;
}

export function renderLiveChatColumnSvg(state = {}) {
  const act = normalizeAct(state.act);
  const hat = normalizeHat(state.hat);
  const season = SEASON_ACCENT[state.season] ? state.season : "winter";
  const weather = String(state.weather || "clear");
  const glintEyes = state.glintEyes !== false;
  const subagentCount = Math.max(0, Math.min(5, Number.parseInt(state.subagentCount, 10) || 0));
  const detail = escXml(String(state.detail || act).slice(0, 64));
  const sa = SEASON_ACCENT[season];
  const spec = getActivitySpec(act);
  const pos = resolvePerchCoords(state.perch, act);
  const eyeColor = act === "error" ? C.errSoft : C.codeFg;

  return `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 1000 1000" preserveAspectRatio="xMidYMid meet">
  <title>FaserF Cyber-Orb Live — ${escXml(act)} (${escXml(hat)}, ${escXml(pos.resolved)})</title>
  <desc>${detail}</desc>
  <defs>
    <linearGradient id="colBg" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${C.surface}" stop-opacity="0.16"/>
      <stop offset="50%" stop-color="${C.surface}" stop-opacity="0.08"/>
      <stop offset="100%" stop-color="${C.surface}" stop-opacity="0.18"/>
    </linearGradient>
    <linearGradient id="railGlow" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${C.link}" stop-opacity="0.32"/>
      <stop offset="45%" stop-color="${C.fgPure}" stop-opacity="0.10"/>
      <stop offset="100%" stop-color="${spec.auraColor}" stop-opacity="0.34"/>
    </linearGradient>
    <linearGradient id="pulse" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${spec.auraColor}" stop-opacity="0"/>
      <stop offset="50%" stop-color="${spec.auraColor}" stop-opacity="0.56"/>
      <stop offset="100%" stop-color="${spec.auraColor}" stop-opacity="0"/>
    </linearGradient>
    <radialGradient id="liveHalo" cx="50%" cy="50%" r="50%">
      <stop offset="0%" stop-color="${spec.auraColor}" stop-opacity="0.44"/>
      <stop offset="58%" stop-color="${C.primary}" stop-opacity="0.16"/>
      <stop offset="100%" stop-color="${C.surface}" stop-opacity="0"/>
    </radialGradient>
    <linearGradient id="liveShell" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${C.fgPure}" stop-opacity="0.30"/>
      <stop offset="48%" stop-color="${C.primary}" stop-opacity="0.28"/>
      <stop offset="100%" stop-color="${C.surface}" stop-opacity="0.94"/>
    </linearGradient>
    <linearGradient id="liveEdge" x1="0%" y1="0%" x2="100%" y2="100%">
      <stop offset="0%" stop-color="${C.fgPure}" stop-opacity="0.62"/>
      <stop offset="52%" stop-color="${spec.auraColor}" stop-opacity="0.56"/>
      <stop offset="100%" stop-color="${C.codeFg}" stop-opacity="0.38"/>
    </linearGradient>
    <linearGradient id="liveBeam" x1="0%" y1="0%" x2="0%" y2="100%">
      <stop offset="0%" stop-color="${spec.auraColor}" stop-opacity="0.32"/>
      <stop offset="100%" stop-color="${C.primary}" stop-opacity="0"/>
    </linearGradient>
    <style>
      @keyframes railPulse { 0%{transform:translateY(-220px)} 100%{transform:translateY(1120px)} }
      @keyframes orbFloat { 0%,100%{transform:translateY(0px)} 50%{transform:translateY(-10px)} }
      @keyframes orbWork { 0%,100%{transform:translateY(0px) rotate(-2deg)} 50%{transform:translateY(-6px) rotate(2deg)} }
      @keyframes orbBounce { 0%,100%{transform:translateY(0px) scale(1,1)} 40%{transform:translateY(-16px) scale(0.96,1.04)} 72%{transform:translateY(3px) scale(1.04,0.96)} }
      @keyframes orbAlert { 0%,100%{transform:translateX(0px)} 25%{transform:translateX(-4px)} 75%{transform:translateX(4px)} }
      @keyframes finL { 0%,100%{transform:rotate(-8deg)} 50%{transform:rotate(-34deg)} }
      @keyframes finR { 0%,100%{transform:rotate(8deg)} 50%{transform:rotate(34deg)} }
      @keyframes blink { 0%,86%,100%{transform:scaleY(1)} 91%{transform:scaleY(0.14)} }
      .rp { animation: railPulse 11s ease-in-out infinite; }
      .orbFloat { animation: orbFloat 3.8s ease-in-out infinite; }
      .orbWork { animation: orbWork 1.9s ease-in-out infinite; }
      .orbBounce { animation: orbBounce 1.4s ease-in-out infinite; }
      .orbAlert { animation: orbAlert 0.45s ease-in-out infinite; }
      .orbIdle { animation: orbFloat 4.6s ease-in-out infinite; }
      .finL { animation: finL 2.1s ease-in-out infinite; }
      .finR { animation: finR 2.1s ease-in-out infinite; }
      .eyeBox { animation: blink 5.6s ease-in-out infinite; transform-origin: 0 -8px; }
      @media (prefers-reduced-motion: reduce) {
        .rp,.orbFloat,.orbWork,.orbBounce,.orbAlert,.orbIdle,.finL,.finR,.eyeBox { animation: none; }
      }
    </style>
  </defs>

  <rect x="0" y="0" width="1000" height="1000" fill="url(#colBg)"/>
  <line x1="2" y1="0" x2="2" y2="1000" stroke="url(#railGlow)" stroke-width="2"/>
  <line x1="998" y1="0" x2="998" y2="1000" stroke="url(#railGlow)" stroke-width="2"/>
  <rect class="rp" x="0" y="0" width="3" height="190" fill="url(#pulse)"/>
  <rect class="rp" x="997" y="0" width="3" height="190" fill="url(#pulse)"/>

  <g data-mascot="cyber-orb" data-act="${escXml(act)}" data-hat="${escXml(hat)}" data-perch="${escXml(pos.resolved)}" transform="translate(${pos.x} ${pos.y}) scale(${pos.scale})">
    <g class="${spec.orbClass}">
      <circle r="86" fill="url(#liveHalo)"/>
      <polygon points="-28,34 28,34 50,84 -50,84" fill="url(#liveBeam)"/>
      <ellipse cx="0" cy="38" rx="52" ry="11" fill="none" stroke="${spec.auraColor}" stroke-opacity="0.56" stroke-width="2" stroke-dasharray="22 9"/>
      <g transform="translate(-50 2)"><rect class="finL" x="-13" y="-6" width="16" height="12" rx="6" fill="url(#liveShell)" stroke="url(#liveEdge)" stroke-width="1.4"/></g>
      <g transform="translate(50 2)"><rect class="finR" x="-3" y="-6" width="16" height="12" rx="6" fill="url(#liveShell)" stroke="url(#liveEdge)" stroke-width="1.4"/></g>
      <path d="M -46 6 C -46 -34 -26 -48 0 -48 C 26 -48 46 -34 46 6 C 46 28 28 38 0 38 C -28 38 -46 28 -46 6 Z" fill="url(#liveShell)" stroke="url(#liveEdge)" stroke-width="2.2"/>
      <rect x="-34" y="-22" width="68" height="30" rx="15" fill="${C.visor}" fill-opacity="0.94" stroke="${C.fgPure}" stroke-opacity="0.18" stroke-width="1"/>
      <ellipse cx="-24" cy="-1" rx="5" ry="2.4" fill="${C.blush}" fill-opacity="0.5"/>
      <ellipse cx="24" cy="-1" rx="5" ry="2.4" fill="${C.blush}" fill-opacity="0.5"/>
      <g class="eyeBox">${renderEyes(spec.eyesMode, eyeColor, glintEyes)}</g>
      <path d="M -10 20 L 0 12 L 10 20" fill="none" stroke="${C.fg}" stroke-opacity="0.86" stroke-width="2.4" stroke-linecap="round" stroke-linejoin="round"/>
      <circle cx="0" cy="24" r="2.2" fill="${sa.accent}"/>
      <path d="M -30 -32 A 34 28 0 0 1 28 -36" fill="none" stroke="${C.fgPure}" stroke-opacity="0.46" stroke-width="2.2" stroke-linecap="round"/>
      ${renderHat(hat, { season, weather })}
      ${spec.propSvg}
      ${renderSubagentBuddies(subagentCount, act)}
    </g>
    <g transform="translate(0 70)">
      <rect x="-56" y="-12" width="112" height="22" rx="11" fill="${C.surface2}" fill-opacity="0.86" stroke="${spec.auraColor}" stroke-opacity="0.6" stroke-width="1"/>
      <text x="0" y="3" text-anchor="middle" font-size="11" font-weight="600" fill="${C.fg}" font-family="system-ui,Segoe UI,sans-serif">${escXml(act)}${subagentCount > 0 ? ` (${subagentCount})` : ""}</text>
    </g>
  </g>
</svg>
`;
}
