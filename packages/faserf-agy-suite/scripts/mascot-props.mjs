/**
 * 25 SMIL-animated activity props & subagent mini-buddies for the Living Cyber-Orb mascot.
 * Inspired by SaadBelal/busy-agy (MIT) — adapted to @faserf/tokens OKLCH vector geometry.
 */
import { C } from "./mascot-palette.mjs";

export const VALID_ACTS = [
  "idle", "thinking", "deepthink", "coding", "writing", "reading",
  "searching", "browsing", "running", "testing", "debugging", "git",
  "installing", "deploying", "waiting", "swarm", "compacting", "sleeping",
  "coffee", "juggling", "music", "gaming", "party", "error", "done",
];

export const WORKING_ACTS = new Set([
  "thinking", "deepthink", "coding", "writing", "reading", "searching",
  "browsing", "running", "testing", "debugging", "git", "installing",
  "deploying", "waiting", "swarm", "compacting", "error",
]);

export function normalizeAct(raw) {
  const key = String(raw || "idle").trim().toLowerCase();
  return VALID_ACTS.includes(key) ? key : "idle";
}

function miniOrb(cx, cy, r, fill, begin = "0s") {
  return `<g transform="translate(${cx} ${cy})">
    <animateTransform attributeName="transform" type="translate" additive="sum" values="0 0;0 -8;0 0" dur="1.8s" begin="${begin}" repeatCount="indefinite"/>
    <circle r="${r}" fill="${C.surface2}" stroke="${fill}" stroke-width="1.8"/>
    <rect x="${-r * 0.65}" y="${-r * 0.35}" width="${r * 1.3}" height="${r * 0.56}" rx="${r * 0.25}" fill="${C.visor}"/>
    <circle cx="${-r * 0.28}" cy="${-r * 0.08}" r="${r * 0.16}" fill="${fill}"/>
    <circle cx="${r * 0.28}" cy="${-r * 0.08}" r="${r * 0.16}" fill="${fill}"/>
  </g>`;
}

export function renderSubagentBuddies(count = 0, act = "idle") {
  const n = Math.max(0, Math.min(5, Number.parseInt(count, 10) || 0));
  if (n === 0 && act !== "swarm") return "";
  const effective = n > 0 ? n : 3;
  const slots = [
    [-82, -16, 12, C.codeFg, "0s"],
    [82, -12, 12, C.violet, "0.35s"],
    [-70, 38, 10, C.greenSoft, "0.7s"],
    [72, 36, 10, C.warnSoft, "1.05s"],
    [0, -90, 10, C.link, "1.4s"],
  ];
  const orbs = slots.slice(0, effective).map(([x, y, r, c, b]) => miniOrb(x, y, r, c, b)).join("");
  const plane = `<g>
    <animateTransform attributeName="transform" type="translate" values="-62 -28;0 -54;62 -24" dur="2.6s" repeatCount="indefinite"/>
    <animate attributeName="opacity" values="0;1;1;0" dur="2.6s" repeatCount="indefinite"/>
    <polygon points="-9,0 9,-5 4,6" fill="${C.fgPure}" stroke="${C.link}" stroke-width="1"/>
  </g>`;
  return `<g data-buddies="${effective}">${orbs}${act === "swarm" || effective >= 2 ? plane : ""}</g>`;
}

function propBubble(text, color = C.codeFg, x = 58, y = -44) {
  return `<g transform="translate(${x} ${y})">
    <animateTransform attributeName="transform" type="translate" additive="sum" values="0 0;0 -6;0 0" dur="2.4s" repeatCount="indefinite"/>
    <circle cx="-18" cy="20" r="3" fill="${color}" opacity="0.7"/>
    <circle cx="-12" cy="12" r="4.5" fill="${color}" opacity="0.82"/>
    <rect x="-12" y="-14" width="44" height="24" rx="12" fill="${C.surface2}" stroke="${color}" stroke-width="1.6"/>
    <text x="10" y="2" text-anchor="middle" font-size="11" font-weight="700" fill="${color}" font-family="ui-monospace,monospace">${text}</text>
  </g>`;
}

export function getActivitySpec(rawAct) {
  const act = normalizeAct(rawAct);
  const spec = (propSvg, eyesMode = "normal", auraColor = C.link, orbClass = "orbIdle") => ({
    act, propSvg, eyesMode, auraColor, orbClass,
  });

  switch (act) {
    case "thinking":
      return spec(propBubble("...", C.link), "focused", C.link, "orbFloat");
    case "deepthink":
      return spec(
        `${propBubble("?", C.violet)}
        <g transform="translate(0 -76)">
          <circle r="14" fill="none" stroke="${C.violet}" stroke-width="1.6" stroke-dasharray="6 4">
            <animateTransform attributeName="transform" type="rotate" from="0" to="360" dur="3.6s" repeatCount="indefinite"/>
          </circle>
          <circle r="5" fill="${C.violetDeep}">
            <animate attributeName="r" values="3.5;6.5;3.5" dur="1.5s" repeatCount="indefinite"/>
          </circle>
        </g>`,
        "focused", C.violet, "orbFloat",
      );
    case "coding":
      return spec(
        `<g transform="translate(56 26)">
          <rect x="-22" y="-18" width="44" height="28" rx="4" fill="${C.surface2}" stroke="${C.codeFg}" stroke-width="1.6"/>
          <rect x="-26" y="10" width="52" height="6" rx="2" fill="${C.cloudMid}"/>
          <rect x="-16" y="-12" width="20" height="3.2" rx="1.5" fill="${C.err}">
            <animate attributeName="fill" values="${C.err};${C.ok};${C.err}" dur="2.1s" repeatCount="indefinite"/>
          </rect>
          <rect x="-16" y="-5" width="30" height="3.2" rx="1.5" fill="${C.ok}">
            <animate attributeName="width" values="12;30;22;30" dur="1.8s" repeatCount="indefinite"/>
          </rect>
          <rect x="-16" y="2" width="24" height="3.2" rx="1.5" fill="${C.link}"/>
        </g>`,
        "focused", C.codeFg, "orbWork",
      );
    case "writing":
      return spec(
        `<g transform="translate(58 18)">
          <rect x="-16" y="-22" width="32" height="40" rx="3" fill="${C.surface2}" stroke="${C.fg}" stroke-width="1.4"/>
          <line x1="-10" y1="-12" x2="10" y2="-12" stroke="${C.muted}" stroke-width="2"/>
          <line x1="-10" y1="-4" x2="10" y2="-4" stroke="${C.muted}" stroke-width="2"/>
          <line x1="-10" y1="4" x2="4" y2="4" stroke="${C.link}" stroke-width="2"/>
          <g>
            <animateTransform attributeName="transform" type="translate" values="-8 -2;10 -2;-8 6;10 6;-8 -2" dur="2.2s" repeatCount="indefinite"/>
            <polygon points="0,0 16,-16 20,-12 4,4 -2,6" fill="${C.warn}" stroke="${C.fgPure}" stroke-width="0.9"/>
          </g>
        </g>`,
        "focused", C.warnSoft, "orbWork",
      );
    case "reading":
      return spec(
        `<g transform="translate(58 16)">
          <rect x="-18" y="-24" width="36" height="44" rx="4" fill="${C.surface2}" stroke="${C.sky}" stroke-width="1.6"/>
          <line x1="-11" y1="-14" x2="11" y2="-14" stroke="${C.cloudMid}" stroke-width="2"/>
          <line x1="-11" y1="-6" x2="11" y2="-6" stroke="${C.cloudMid}" stroke-width="2"/>
          <line x1="-11" y1="2" x2="11" y2="2" stroke="${C.cloudMid}" stroke-width="2"/>
          <line x1="-11" y1="10" x2="5" y2="10" stroke="${C.cloudMid}" stroke-width="2"/>
          <rect x="-16" y="-20" width="32" height="5" fill="${C.codeFg}" fill-opacity="0.55">
            <animateTransform attributeName="transform" type="translate" values="0 0;0 34;0 0" dur="2.0s" repeatCount="indefinite"/>
          </rect>
        </g>`,
        "focused", C.sky, "orbFloat",
      );
    case "searching":
      return spec(
        `<g transform="translate(58 12)">
          <animateTransform attributeName="transform" type="translate" additive="sum" values="-8 -6;8 6;-8 -6" dur="2.2s" repeatCount="indefinite"/>
          <circle cx="0" cy="0" r="16" fill="${C.skySoft}" fill-opacity="0.2" stroke="${C.link}" stroke-width="3.2"/>
          <line x1="11" y1="11" x2="24" y2="24" stroke="${C.warn}" stroke-width="4.5" stroke-linecap="round"/>
          <circle cx="-5" cy="-5" r="3" fill="${C.fgPure}" opacity="0.7"/>
        </g>`,
        "focused", C.link, "orbWork",
      );
    case "browsing":
      return spec(
        `<g transform="translate(58 12)">
          <circle r="19" fill="${C.primary}" fill-opacity="0.28" stroke="${C.sky}" stroke-width="2"/>
          <ellipse cx="0" cy="0" rx="9" ry="19" fill="none" stroke="${C.codeFg}" stroke-width="1.4">
            <animate attributeName="rx" values="16;4;16" dur="3.0s" repeatCount="indefinite"/>
          </ellipse>
          <line x1="-19" y1="0" x2="19" y2="0" stroke="${C.sky}" stroke-width="1.3"/>
        </g>`,
        "normal", C.sky, "orbFloat",
      );
    case "running":
      return spec(
        `<g transform="translate(58 24)">
          <rect x="-24" y="-18" width="48" height="34" rx="4" fill="${C.visor}" stroke="${C.codeFg}" stroke-width="1.6"/>
          <text x="-17" y="-2" font-size="11" font-weight="700" fill="${C.ok}" font-family="ui-monospace,monospace">&gt;_</text>
          <rect x="-2" y="-10" width="7" height="10" fill="${C.codeFg}">
            <animate attributeName="opacity" values="1;0;1" dur="0.9s" repeatCount="indefinite"/>
          </rect>
          <line x1="-17" y1="8" x2="14" y2="8" stroke="${C.muted}" stroke-width="2"/>
        </g>`,
        "focused", C.codeFg, "orbWork",
      );
    case "testing":
      return spec(
        `<g transform="translate(58 16)">
          <rect x="-18" y="-24" width="36" height="44" rx="4" fill="${C.surface2}" stroke="${C.ok}" stroke-width="1.6"/>
          <path d="M -11 -11 L -7 -7 L -1 -14" fill="none" stroke="${C.ok}" stroke-width="2.4" stroke-linecap="round"/>
          <line x1="3" y1="-10" x2="12" y2="-10" stroke="${C.fg}" stroke-width="2"/>
          <path d="M -11 2 L -7 6 L -1 -1" fill="none" stroke="${C.ok}" stroke-width="2.4" stroke-linecap="round">
            <animate attributeName="opacity" values="0.2;1;1" dur="1.8s" repeatCount="indefinite"/>
          </path>
          <line x1="3" y1="3" x2="12" y2="3" stroke="${C.fg}" stroke-width="2"/>
          <rect x="-11" y="12" width="16" height="3" rx="1.5" fill="${C.warn}">
            <animate attributeName="fill" values="${C.warn};${C.ok};${C.warn}" dur="2.2s" repeatCount="indefinite"/>
          </rect>
        </g>`,
        "focused", C.ok, "orbWork",
      );
    case "debugging":
      return spec(
        `<g transform="translate(60 12)">
          <animateTransform attributeName="transform" type="translate" additive="sum" values="0 0;3 -4;-3 2;0 0" dur="1.3s" repeatCount="indefinite"/>
          <ellipse cx="0" cy="2" rx="11" ry="13" fill="${C.coral}" stroke="${C.fgPure}" stroke-width="1.2"/>
          <circle cx="0" cy="-12" r="6" fill="${C.surface2}"/>
          <line x1="-11" y1="-2" x2="-19" y2="-6" stroke="${C.coralSoft}" stroke-width="2"/>
          <line x1="11" y1="-2" x2="19" y2="-6" stroke="${C.coralSoft}" stroke-width="2"/>
          <line x1="-11" y1="8" x2="-19" y2="12" stroke="${C.coralSoft}" stroke-width="2"/>
          <line x1="11" y1="8" x2="19" y2="12" stroke="${C.coralSoft}" stroke-width="2"/>
        </g>`,
        "alert", C.coral, "orbWork",
      );
    case "git":
      return spec(
        `<g transform="translate(58 14)">
          <line x1="-8" y1="-18" x2="-8" y2="18" stroke="${C.link}" stroke-width="2.6"/>
          <path d="M -8 10 Q 10 4 10 -12" fill="none" stroke="${C.violet}" stroke-width="2.4"/>
          <circle cx="-8" cy="-18" r="4.5" fill="${C.codeFg}"/>
          <circle cx="-8" cy="18" r="4.5" fill="${C.link}"/>
          <circle cx="10" cy="-12" r="4.5" fill="${C.violet}">
            <animate attributeName="r" values="3.8;6;3.8" dur="1.6s" repeatCount="indefinite"/>
          </circle>
        </g>`,
        "focused", C.violet, "orbFloat",
      );
    case "installing":
      return spec(
        `<g transform="translate(58 18)">
          <g>
            <animateTransform attributeName="transform" type="translate" values="0 -18;0 0;0 0" dur="1.8s" repeatCount="indefinite"/>
            <rect x="-15" y="-12" width="30" height="24" rx="3" fill="${C.orange}" stroke="${C.warnSoft}" stroke-width="1.5"/>
            <line x1="-15" y1="-2" x2="15" y2="-2" stroke="${C.fgPure}" stroke-width="2"/>
          </g>
          <path d="M -18 16 L 18 16" stroke="${C.codeFg}" stroke-width="2.6" stroke-linecap="round"/>
        </g>`,
        "normal", C.orange, "orbWork",
      );
    case "deploying":
      return spec(
        `<g transform="translate(62 4)">
          <animateTransform attributeName="transform" type="translate" additive="sum" values="0 8;0 -14;0 8" dur="1.7s" repeatCount="indefinite"/>
          <path d="M 0 -22 C 10 -12 10 8 10 14 L -10 14 C -10 8 -10 -12 0 -22 Z" fill="${C.fgPure}" stroke="${C.link}" stroke-width="1.6"/>
          <circle cx="0" cy="-2" r="4" fill="${C.codeFg}"/>
          <polygon points="-10,10 -18,18 -8,16" fill="${C.coral}"/>
          <polygon points="10,10 18,18 8,16" fill="${C.coral}"/>
          <polygon points="-6,14 0,28 6,14" fill="${C.warn}">
            <animate attributeName="opacity" values="0.6;1;0.4;1" dur="0.45s" repeatCount="indefinite"/>
          </polygon>
        </g>`,
        "starry", C.orangeSoft, "orbBounce",
      );
    case "waiting":
      return spec(
        `<g transform="translate(58 14)">
          <animateTransform attributeName="transform" type="rotate" additive="sum" values="0;0;180;180;360" dur="3.8s" repeatCount="indefinite"/>
          <polygon points="-12,-16 12,-16 2,0 12,16 -12,16 -2,0" fill="${C.warnSoft}" fill-opacity="0.35" stroke="${C.warn}" stroke-width="2"/>
        </g>`,
        "sleepy", C.warn, "orbFloat",
      );
    case "swarm":
      return spec("", "starry", C.violet, "orbBounce");
    case "compacting":
      return spec(
        `<g transform="translate(58 14)">
          <rect x="-12" y="-12" width="24" height="24" rx="4" fill="${C.primary}" fill-opacity="0.45" stroke="${C.link}" stroke-width="1.6">
            <animate attributeName="width" values="24;14;24" dur="1.7s" repeatCount="indefinite"/>
            <animate attributeName="x" values="-12;-7;-12" dur="1.7s" repeatCount="indefinite"/>
          </rect>
          <path d="M -26 0 L -16 0 M 26 0 L 16 0" stroke="${C.codeFg}" stroke-width="3" stroke-linecap="round"/>
        </g>`,
        "focused", C.primary, "orbWork",
      );
    case "sleeping":
      return spec(
        `<g fill="${C.skySoft}" font-family="system-ui,sans-serif" font-weight="700">
          <text x="48" y="-26" font-size="13">z<animateTransform attributeName="transform" type="translate" values="0 0;8 -18" dur="2.6s" repeatCount="indefinite"/><animate attributeName="opacity" values="0.9;0" dur="2.6s" repeatCount="indefinite"/></text>
          <text x="58" y="-42" font-size="17">Z<animateTransform attributeName="transform" type="translate" values="0 0;10 -22" dur="2.6s" begin="0.8s" repeatCount="indefinite"/><animate attributeName="opacity" values="0.9;0" dur="2.6s" begin="0.8s" repeatCount="indefinite"/></text>
        </g>`,
        "sleepy", C.violet, "orbFloat",
      );
    case "coffee":
      return spec(
        `<g transform="translate(58 22)">
          <rect x="-14" y="-12" width="26" height="26" rx="4" fill="${C.fgPure}" stroke="${C.coffee}" stroke-width="2"/>
          <path d="M 12 -6 C 21 -6 21 8 12 8" fill="none" stroke="${C.fgPure}" stroke-width="3.2"/>
          <path d="M -6 -16 Q -10 -24 -4 -30 M 4 -16 Q 0 -24 6 -30" fill="none" stroke="${C.cloudLight}" stroke-width="2" stroke-linecap="round">
            <animate attributeName="opacity" values="0.2;0.85;0.2" dur="2.0s" repeatCount="indefinite"/>
          </path>
        </g>`,
        "happy", C.orangeSoft, "orbFloat",
      );
    case "juggling":
      return spec(
        `<g transform="translate(0 -66)">
          <circle cx="-26" cy="14" r="6" fill="${C.coral}"><animateTransform attributeName="transform" type="translate" values="0 0;26 -24;52 0;26 10;0 0" dur="2.0s" repeatCount="indefinite"/></circle>
          <circle cx="0" cy="-10" r="6" fill="${C.codeFg}"><animateTransform attributeName="transform" type="translate" values="0 0;26 24;0 34;-26 24;0 0" dur="2.0s" repeatCount="indefinite"/></circle>
          <circle cx="26" cy="14" r="6" fill="${C.gold}"><animateTransform attributeName="transform" type="translate" values="0 0;-26 10;-52 0;-26 -24;0 0" dur="2.0s" repeatCount="indefinite"/></circle>
        </g>`,
        "happy", C.gold, "orbBounce",
      );
    case "music":
      return spec(
        `<g fill="${C.violet}" font-size="22" font-weight="700">
          <text x="48" y="-12">&#9834;<animateTransform attributeName="transform" type="translate" values="0 4;6 -18" dur="1.9s" repeatCount="indefinite"/><animate attributeName="opacity" values="1;0" dur="1.9s" repeatCount="indefinite"/></text>
          <text x="-66" y="-8">&#9835;<animateTransform attributeName="transform" type="translate" values="0 4;-6 -20" dur="2.2s" begin="0.5s" repeatCount="indefinite"/><animate attributeName="opacity" values="1;0" dur="2.2s" begin="0.5s" repeatCount="indefinite"/></text>
        </g>`,
        "happy", C.violet, "orbBounce",
      );
    case "gaming":
      return spec(
        `<g transform="translate(58 26)">
          <rect x="-24" y="-12" width="48" height="24" rx="11" fill="${C.surface2}" stroke="${C.violet}" stroke-width="1.8"/>
          <line x1="-14" y1="0" x2="-6" y2="0" stroke="${C.fg}" stroke-width="3"/>
          <line x1="-10" y1="-4" x2="-10" y2="4" stroke="${C.fg}" stroke-width="3"/>
          <circle cx="10" cy="-2" r="2.6" fill="${C.ok}"/>
          <circle cx="16" cy="2" r="2.6" fill="${C.coral}"/>
        </g>`,
        "happy", C.violet, "orbWork",
      );
    case "party":
      return spec(
        `<g>
          <rect x="-52" y="-58" width="7" height="7" rx="1.5" fill="${C.coral}"><animateTransform attributeName="transform" type="translate" values="0 -10;8 30" dur="1.8s" repeatCount="indefinite"/></rect>
          <rect x="44" y="-54" width="7" height="7" rx="1.5" fill="${C.gold}"><animateTransform attributeName="transform" type="translate" values="0 -8;-10 34" dur="1.6s" repeatCount="indefinite"/></rect>
          <circle cx="-30" cy="-64" r="4" fill="${C.ok}"><animate attributeName="opacity" values="1;0.2;1" dur="0.9s" repeatCount="indefinite"/></circle>
          <circle cx="32" cy="-62" r="4" fill="${C.codeFg}"><animate attributeName="opacity" values="0.2;1;0.2" dur="0.9s" repeatCount="indefinite"/></circle>
        </g>`,
        "starry", C.gold, "orbBounce",
      );
    case "error":
      return spec(
        `<g transform="translate(56 -42)">
          <circle r="18" fill="${C.err}" fill-opacity="0.24">
            <animate attributeName="r" values="12;24;12" dur="0.9s" repeatCount="indefinite"/>
          </circle>
          <polygon points="0,-16 16,12 -16,12" fill="${C.err}" stroke="${C.fgPure}" stroke-width="1.4"/>
          <rect x="-2" y="-6" width="4" height="9" rx="1.5" fill="${C.fgPure}"/>
          <circle cx="0" cy="7" r="2.2" fill="${C.fgPure}"/>
        </g>`,
        "alert", C.err, "orbAlert",
      );
    case "done":
      return spec(
        `<g>
          <g transform="translate(56 -38)">
            <circle r="15" fill="${C.ok}" stroke="${C.fgPure}" stroke-width="1.6"/>
            <path d="M -6 0 L -2 5 L 7 -6" fill="none" stroke="${C.fgPure}" stroke-width="3" stroke-linecap="round" stroke-linejoin="round"/>
          </g>
          <rect x="-48" y="-54" width="6" height="6" rx="1" fill="${C.gold}"><animateTransform attributeName="transform" type="translate" values="0 0;-8 -18" dur="1.8s" repeatCount="indefinite"/><animate attributeName="opacity" values="1;0" dur="1.8s" repeatCount="indefinite"/></rect>
          <rect x="34" y="-58" width="6" height="6" rx="1" fill="${C.codeFg}"><animateTransform attributeName="transform" type="translate" values="0 0;10 -16" dur="1.8s" begin="0.4s" repeatCount="indefinite"/><animate attributeName="opacity" values="1;0" dur="1.8s" begin="0.4s" repeatCount="indefinite"/></rect>
        </g>`,
        "happy", C.ok, "orbBounce",
      );
    default:
      return spec("", "normal", C.link, "orbFloat");
  }
}
