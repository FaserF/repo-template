// SPDX-License-Identifier: MIT
import type { ParsedSearchQuery, SearchCommandDef, SearchScopeId } from "./types.js";
import { DEFAULT_SEARCH_CONFIG } from "./types.js";

export const SEARCH_COMMANDS: SearchCommandDef[] = [
  { command: "/ha", aliases: ["/ha", "/h", "/home", "/licht"], scope: "smart_home", labelEn: "Smart Home", labelDe: "Smart Home" },
  { command: "/scrum", aliases: ["/scrum", "/task", "/board", "/kanban"], scope: "scrum", labelEn: "Scrum Board", labelDe: "Scrum Board" },
  { command: "/hermes", aliases: ["/hermes", "/wiki", "/mem", "/agent"], scope: "hermes", labelEn: "Hermes & Wiki", labelDe: "Hermes & Wiki" },
  { command: "/int", aliases: ["/int", "/hub", "/conn"], scope: "integrations", labelEn: "Integrations", labelDe: "Integrationen" },
  { command: "/set", aliases: ["/set", "/s", "/cfg", "/settings"], scope: "settings", labelEn: "Settings", labelDe: "Einstellungen" },
  { command: "/fin", aliases: ["/fin", "/f", "/geld", "/bill"], scope: "finance", labelEn: "Finance", labelDe: "Finanzen" },
  { command: "/doc", aliases: ["/doc", "/pdf", "/p", "/docs"], scope: "paperless", labelEn: "Docs", labelDe: "Dokumente" },
  { command: "/file", aliases: ["/file", "/files", "/datei", "/dl"], scope: "files", labelEn: "Files", labelDe: "Dateien" },
  { command: "/m", aliases: ["/m", "/mus", "/song", "/spotify"], scope: "music", labelEn: "Music", labelDe: "Musik" },
  { command: "/med", aliases: ["/med", "/vid", "/jf", "/seerr", "/tv"], scope: "media", labelEn: "Media & Cinema", labelDe: "Medien & Kino" },
  { command: "/play", aliases: ["/play", "/store", "/apk"], scope: "store", labelEn: "Store", labelDe: "Store" },
  { command: "/sys", aliases: ["/sys", "/cmd", "/os"], scope: "system", labelEn: "System", labelDe: "System" },
  { command: "/ai", aliases: ["/ai", "/ask", "/gemini"], scope: "ai", labelEn: "AI Mode", labelDe: "KI-Modus" },
  { command: "/g", aliases: ["/g", "/web", "/search"], scope: "google", labelEn: "Google Web", labelDe: "Google Web" },
  { command: "/a", aliases: ["/a", "/app", "/apps"], scope: "apps", labelEn: "Apps", labelDe: "Apps" },
  { command: "/c", aliases: ["/c", "/tel", "/call"], scope: "people", labelEn: "People", labelDe: "Kontakte" },
];

const QUESTION_WORDS = /^(wie|was|warum|wann|wo|wer|welche|erkläre|vergleich|how|what|why|when|where|who|explain|compare)\b/i;
const UNIT_RE = /^\s*(-?\d+(?:[.,]\d+)?)\s*(km|mi|m|cm|mm|in|inch|ft|kg|g|lb|lbs|oz|l|ml|gb|mb|tb|kb|°?c|°?f|eur|€|usd|\$|gbp|£|chf)\s+(?:in|to|nach|zu|=)\s*(km|mi|m|cm|mm|in|inch|ft|kg|g|lb|lbs|oz|l|ml|gb|mb|tb|kb|°?c|°?f|eur|€|usd|\$|gbp|£|chf)\s*$/i;
const URL_RE = /^(?:https?:\/\/\S+|localhost:\d{2,5}(?:\/\S*)?|[a-z0-9-]+(?:\.[a-z0-9-]+)*\.(?:com|de|org|net|io|dev|app|ai|eu|co|uk|ch|at|gov|edu|tv|me)(?:\/\S*)?)$/i;
const CLOCK_RE = /^(?:time|clock|zeit|uhrzeit)\s+(?:in|im)\s+(.+)$/i;

export const CITY_TIMEZONES: Record<string, string> = {
  berlin: "Europe/Berlin",
  munich: "Europe/Berlin",
  münchen: "Europe/Berlin",
  hamburg: "Europe/Berlin",
  vienna: "Europe/Vienna",
  wien: "Europe/Vienna",
  zurich: "Europe/Zurich",
  zürich: "Europe/Zurich",
  london: "Europe/London",
  paris: "Europe/Paris",
  madrid: "Europe/Madrid",
  rome: "Europe/Rome",
  rom: "Europe/Rome",
  amsterdam: "Europe/Amsterdam",
  "new york": "America/New_York",
  nyc: "America/New_York",
  "los angeles": "America/Los_Angeles",
  la: "America/Los_Angeles",
  "san francisco": "America/Los_Angeles",
  chicago: "America/Chicago",
  toronto: "America/Toronto",
  tokyo: "Asia/Tokyo",
  tokio: "Asia/Tokyo",
  seoul: "Asia/Seoul",
  singapore: "Asia/Singapore",
  dubai: "Asia/Dubai",
  sydney: "Australia/Sydney",
  utc: "UTC",
};

export function parseSearchQuery(raw: string, chipScope: SearchScopeId = "all"): ParsedSearchQuery {
  const trimmed = raw.trim();
  if (!trimmed) {
    return { raw, cleanQuery: "", scope: chipScope, isExplicitCommand: false, isAiQuestion: false, showCommandPalette: false };
  }
  if (trimmed === "/") {
    return { raw, cleanQuery: "", scope: chipScope, isExplicitCommand: false, isAiQuestion: false, showCommandPalette: true };
  }
  if (trimmed.startsWith("/")) {
    const spaceIdx = trimmed.indexOf(" ");
    const token = (spaceIdx === -1 ? trimmed : trimmed.slice(0, spaceIdx)).toLowerCase();
    const rest = spaceIdx === -1 ? "" : trimmed.slice(spaceIdx + 1).trim();
    const match = SEARCH_COMMANDS.find((c) => c.aliases.includes(token));
    if (match) {
      return { raw, cleanQuery: rest, scope: match.scope, isExplicitCommand: true, isAiQuestion: match.scope === "ai", showCommandPalette: false };
    }
    if (spaceIdx === -1) {
      return { raw, cleanQuery: token.slice(1), scope: chipScope, isExplicitCommand: false, isAiQuestion: false, showCommandPalette: true };
    }
  }
  if (trimmed.startsWith("?")) {
    return { raw, cleanQuery: trimmed.slice(1).trim(), scope: "ai", isExplicitCommand: true, isAiQuestion: true, showCommandPalette: false };
  }
  const isAiQuestion = trimmed.endsWith("?") || QUESTION_WORDS.test(trimmed);
  return { raw, cleanQuery: trimmed, scope: chipScope, isExplicitCommand: false, isAiQuestion, showCommandPalette: false };
}

export function shouldTriggerExternalSearch(
  parsed: ParsedSearchQuery,
  supportsEmptyExplicit = false,
  minLen = DEFAULT_SEARCH_CONFIG.externalMinQueryLength,
  explicitMinLen = DEFAULT_SEARCH_CONFIG.explicitExternalMinQueryLength,
): boolean {
  const len = parsed.cleanQuery.trim().length;
  if (parsed.isExplicitCommand) {
    if (len === 0 && supportsEmptyExplicit) return true;
    return len >= explicitMinLen;
  }
  return len >= minLen;
}

export function looksLikeMathExpression(rawQuery: string): boolean {
  const q = rawQuery.trim().replace(/,/g, ".").replace(/×/g, "*").replace(/÷/g, "/");
  if (q.length < 2) return false;
  if (UNIT_RE.test(q)) return true;
  return /[0-9]/.test(q) && /[+\-*/%^]/.test(q) && /^[0-9+\-*/%^().\s]+$/.test(q);
}

export function parseDirectUrl(rawQuery: string): string | null {
  const q = rawQuery.trim();
  if (q.length < 4 || q.includes(" ") || !URL_RE.test(q)) return null;
  if (/^https?:\/\//i.test(q)) return q;
  if (/^localhost:/i.test(q)) return `http://${q}`;
  return `https://${q}`;
}

export function evaluateWorldClock(rawQuery: string, german = true): { time: string; subtitle: string } | null {
  const match = CLOCK_RE.exec(rawQuery.trim());
  if (!match) return null;
  const city = match[1].trim().toLowerCase();
  const tz = CITY_TIMEZONES[city];
  if (!tz) return null;
  try {
    const locale = german ? "de-DE" : "en-US";
    const now = new Date();
    const time = new Intl.DateTimeFormat(locale, { hour: "2-digit", minute: "2-digit", hour12: false, timeZone: tz }).format(now);
    const date = new Intl.DateTimeFormat(locale, { weekday: "short", day: "2-digit", month: "2-digit", timeZone: tz }).format(now);
    const cityLabel = city.charAt(0).toUpperCase() + city.slice(1);
    return { time, subtitle: `${cityLabel} · ${date} · ${tz}` };
  } catch {
    return null;
  }
}

export function filterCommandPalette(query: string): SearchCommandDef[] {
  const q = query.replace(/^\//, "").trim().toLowerCase();
  if (!q) return SEARCH_COMMANDS;
  return SEARCH_COMMANDS.filter(
    (c) =>
      c.command.includes(q) ||
      c.aliases.some((a) => a.includes(q)) ||
      c.labelEn.toLowerCase().includes(q) ||
      c.labelDe.toLowerCase().includes(q),
  );
}
