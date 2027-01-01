/**
 * Vector Cyber-Orb wardrobe hats for FaserF AGY Suite (reusing tamagotchi-meta.mjs IDs).
 * All colors come from mascot-palette.mjs (@faserf/tokens OKLCH).
 */
import { C, SEASON_ACCENT } from "./mascot-palette.mjs";

export const VALID_HATS = [
  "seasonal_auto",
  "none",
  "propeller_cap",
  "cyber_visor",
  "dj_headphones",
  "wizard_hat",
  "pirate_bandana",
  "astronaut_helmet",
  "halo_crown",
  "pixel_shades",
  "royal_crown",
];

export const HAT_ALIASES = {
  wizard: "wizard_hat",
  pirate: "pirate_bandana",
  crown: "royal_crown",
  headphones: "dj_headphones",
  halo: "halo_crown",
  orbit: "halo_crown",
  auto: "seasonal_auto",
};

export function normalizeHat(raw) {
  const key = String(raw || "seasonal_auto").trim().toLowerCase();
  if (VALID_HATS.includes(key)) return key;
  return HAT_ALIASES[key] || "seasonal_auto";
}

function renderSeasonalHat(season = "winter", weather = "clear") {
  const sa = SEASON_ACCENT[season] || SEASON_ACCENT.winter;
  if (weather === "rain" || weather === "storm") {
    return `<g data-hat="seasonal-umbrella" transform="translate(0 -72)">
      <path d="M -52 14 Q 0 -30 52 14 Z" fill="${C.primary}" fill-opacity="0.92" stroke="${C.skySoft}" stroke-width="1.6"/>
      <line x1="0" y1="14" x2="0" y2="30" stroke="${C.cloudMid}" stroke-width="2" stroke-linecap="round"/>
      <circle cx="0" cy="-9" r="3.2" fill="${C.sky}"/>
    </g>`;
  }
  if (season === "spring") {
    return `<g data-hat="seasonal-sprout">
      <path d="M 0 -46 Q -2 -62 -16 -68" fill="none" stroke="${C.green}" stroke-width="2.6" stroke-linecap="round"/>
      <ellipse cx="-20" cy="-70" rx="8" ry="4" fill="${C.green}" transform="rotate(-24 -20 -70)"/>
      <ellipse cx="10" cy="-67" rx="7" ry="3.8" fill="${C.greenSoft}" transform="rotate(22 10 -67)"/>
    </g>`;
  }
  if (season === "summer") {
    return `<g data-hat="seasonal-shades">
      <rect x="-31" y="-17" width="25" height="14" rx="5" fill="${C.surface2}" stroke="${sa.accent}" stroke-width="1.8"/>
      <rect x="6" y="-17" width="25" height="14" rx="5" fill="${C.surface2}" stroke="${sa.accent}" stroke-width="1.8"/>
      <line x1="-6" y1="-10" x2="6" y2="-10" stroke="${sa.accent}" stroke-width="2"/>
    </g>`;
  }
  if (season === "autumn") {
    return `<g data-hat="seasonal-beret">
      <ellipse cx="0" cy="-42" rx="38" ry="12" fill="${sa.prop}" stroke="${C.orangeSoft}" stroke-width="1.2" transform="rotate(-7)"/>
      <path d="M -36 26 Q 0 42 36 26" fill="none" stroke="${sa.accent}" stroke-width="7" stroke-linecap="round"/>
    </g>`;
  }
  return `<g data-hat="seasonal-beanie">
    <path d="M -42 -28 Q 0 -68 42 -28 Z" fill="${sa.secondary}" stroke="${C.skySoft}" stroke-width="1.5"/>
    <rect x="-46" y="-34" width="92" height="11" rx="5.5" fill="${C.cloudLight}" fill-opacity="0.94"/>
    <circle cx="0" cy="-60" r="7.5" fill="${C.fg}"/>
    <path d="M -38 26 Q 0 42 38 26" fill="none" stroke="${sa.accent}" stroke-width="7.5" stroke-linecap="round"/>
  </g>`;
}

export function renderHat(hatInput, { season = "winter", weather = "clear" } = {}) {
  const hat = normalizeHat(hatInput);
  if (hat === "none") return "";
  if (hat === "seasonal_auto") return renderSeasonalHat(season, weather);

  if (hat === "propeller_cap") {
    return `<g data-hat="propeller_cap">
      <path d="M -36 -30 A 36 26 0 0 1 36 -30 Z" fill="${C.primary}" stroke="${C.link}" stroke-width="1.5"/>
      <path d="M -36 -30 Q -12 -54 0 -54 Q 12 -54 36 -30" fill="${C.warn}" fill-opacity="0.6"/>
      <rect x="-40" y="-32" width="80" height="6" rx="3" fill="${C.coral}"/>
      <line x1="0" y1="-54" x2="0" y2="-65" stroke="${C.cloudLight}" stroke-width="2.6"/>
      <g transform="translate(0 -65)">
        <animateTransform attributeName="transform" type="scale" additive="sum" values="1 1;0.18 1;1 1" dur="0.55s" repeatCount="indefinite"/>
        <ellipse cx="-16" cy="0" rx="16" ry="3.5" fill="${C.codeFg}"/>
        <ellipse cx="16" cy="0" rx="16" ry="3.5" fill="${C.gold}"/>
        <circle cx="0" cy="0" r="3.4" fill="${C.fgPure}"/>
      </g>
    </g>`;
  }

  if (hat === "cyber_visor") {
    return `<g data-hat="cyber_visor">
      <path d="M -42 -16 L -34 -24 L 34 -24 L 42 -16 L 34 -2 L 8 -2 L 0 -7 L -8 -2 L -34 -2 Z" fill="${C.codeFg}" fill-opacity="0.28" stroke="${C.codeFg}" stroke-width="2"/>
      <line x1="-26" y1="-15" x2="26" y2="-15" stroke="${C.fgPure}" stroke-opacity="0.65" stroke-width="1.8" stroke-linecap="round">
        <animate attributeName="opacity" values="0.35;0.95;0.35" dur="2.1s" repeatCount="indefinite"/>
      </line>
      <rect x="-46" y="-20" width="8" height="12" rx="3" fill="${C.primary}" stroke="${C.link}" stroke-width="1"/>
      <rect x="38" y="-20" width="8" height="12" rx="3" fill="${C.primary}" stroke="${C.link}" stroke-width="1"/>
    </g>`;
  }

  if (hat === "dj_headphones") {
    return `<g data-hat="dj_headphones">
      <path d="M -47 -4 A 47 47 0 0 1 47 -4" fill="none" stroke="${C.surface2}" stroke-width="7" stroke-linecap="round"/>
      <path d="M -47 -4 A 47 47 0 0 1 47 -4" fill="none" stroke="${C.link}" stroke-width="2.2" stroke-linecap="round" opacity="0.8"/>
      <rect x="-56" y="-12" width="13" height="28" rx="6" fill="${C.surface2}" stroke="${C.codeFg}" stroke-width="2"/>
      <rect x="43" y="-12" width="13" height="28" rx="6" fill="${C.surface2}" stroke="${C.codeFg}" stroke-width="2"/>
      <circle cx="-49.5" cy="2" r="3.4" fill="${C.violet}">
        <animate attributeName="r" values="2.6;4.2;2.6" dur="0.9s" repeatCount="indefinite"/>
      </circle>
      <circle cx="49.5" cy="2" r="3.4" fill="${C.violet}">
        <animate attributeName="r" values="2.6;4.2;2.6" dur="0.9s" repeatCount="indefinite"/>
      </circle>
    </g>`;
  }

  if (hat === "wizard_hat") {
    return `<g data-hat="wizard_hat">
      <ellipse cx="0" cy="-34" rx="50" ry="11" fill="${C.violetDeep}" stroke="${C.violet}" stroke-width="1.6"/>
      <path d="M -30 -35 L -6 -86 Q 10 -78 30 -35 Z" fill="${C.violetDeep}" stroke="${C.violet}" stroke-width="1.6"/>
      <path d="M -24 -42 Q 0 -36 24 -42" fill="none" stroke="${C.gold}" stroke-width="5" stroke-linecap="round"/>
      <circle cx="-6" cy="-86" r="4" fill="${C.gold}">
        <animate attributeName="opacity" values="0.5;1;0.5" dur="1.8s" repeatCount="indefinite"/>
      </circle>
      <path d="M 6 -60 L 8 -55 L 13 -55 L 9 -52 L 10 -47 L 6 -50 L 2 -47 L 3 -52 L -1 -55 L 4 -55 Z" fill="${C.gold}"/>
    </g>`;
  }

  if (hat === "pirate_bandana") {
    return `<g data-hat="pirate_bandana">
      <path d="M -42 -26 Q 0 -58 42 -26 L 38 -20 Q 0 -32 -38 -20 Z" fill="${C.coral}" stroke="${C.surface2}" stroke-width="1.6"/>
      <path d="M -40 -24 L -56 -16 L -48 -8 L -34 -18 Z" fill="${C.coralSoft}"/>
      <circle cx="0" cy="-36" r="5.5" fill="${C.fgPure}"/>
      <line x1="-6" y1="-31" x2="6" y2="-39" stroke="${C.surface2}" stroke-width="2" stroke-linecap="round"/>
      <line x1="6" y1="-31" x2="-6" y2="-39" stroke="${C.surface2}" stroke-width="2" stroke-linecap="round"/>
    </g>`;
  }

  if (hat === "astronaut_helmet") {
    return `<g data-hat="astronaut_helmet">
      <circle cx="0" cy="-4" r="55" fill="${C.skySoft}" fill-opacity="0.11" stroke="${C.fgPure}" stroke-opacity="0.58" stroke-width="2.4"/>
      <path d="M -38 -28 A 42 42 0 0 1 18 -46" fill="none" stroke="${C.fgPure}" stroke-opacity="0.62" stroke-width="3.2" stroke-linecap="round"/>
      <rect x="-42" y="34" width="84" height="9" rx="4.5" fill="${C.cloudMid}" stroke="${C.fgPure}" stroke-opacity="0.4" stroke-width="1"/>
    </g>`;
  }

  if (hat === "halo_crown") {
    return `<g data-hat="halo_crown" transform="translate(0 -58)">
      <animateTransform attributeName="transform" type="translate" values="0 -56;0 -64;0 -56" dur="2.8s" repeatCount="indefinite"/>
      <ellipse cx="0" cy="0" rx="34" ry="8" fill="none" stroke="${C.gold}" stroke-width="4.2"/>
      <ellipse cx="0" cy="0" rx="34" ry="8" fill="none" stroke="${C.fgPure}" stroke-opacity="0.55" stroke-width="1.4"/>
    </g>`;
  }

  if (hat === "pixel_shades") {
    return `<g data-hat="pixel_shades">
      <rect x="-34" y="-18" width="28" height="12" fill="${C.surface}" stroke="${C.fgPure}" stroke-width="1.4"/>
      <rect x="-28" y="-6" width="16" height="4" fill="${C.surface}"/>
      <rect x="6" y="-18" width="28" height="12" fill="${C.surface}" stroke="${C.fgPure}" stroke-width="1.4"/>
      <rect x="12" y="-6" width="16" height="4" fill="${C.surface}"/>
      <rect x="-6" y="-16" width="12" height="4" fill="${C.surface}"/>
      <rect x="-30" y="-15" width="7" height="3" fill="${C.codeFg}"/>
      <rect x="10" y="-15" width="7" height="3" fill="${C.codeFg}"/>
    </g>`;
  }

  return `<g data-hat="royal_crown">
    <path d="M -28 -36 L -32 -60 L -14 -48 L 0 -68 L 14 -48 L 32 -60 L 28 -36 Z" fill="${C.gold}" stroke="${C.warn}" stroke-width="1.6" stroke-linejoin="round"/>
    <rect x="-28" y="-42" width="56" height="8" rx="3" fill="${C.warnSoft}"/>
    <circle cx="0" cy="-46" r="3.6" fill="${C.coral}"/>
    <circle cx="-18" cy="-44" r="2.6" fill="${C.codeFg}"/>
    <circle cx="18" cy="-44" r="2.6" fill="${C.violet}"/>
  </g>`;
}
