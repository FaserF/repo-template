// SPDX-License-Identifier: MIT
import { evaluateWorldClock, looksLikeMathExpression, parseDirectUrl } from "./parser.js";
import type { UniversalSearchItem } from "./types.js";

const CACHE_TTL_MS = 15 * 60 * 1000;
const WEATHER_RE = /^(?:weather|wetter)\s+(?:in\s+)?(.+)$/i;
const FX_RE = /^\s*(-?\d+(?:[.,]\d+)?)\s*(eur|€|usd|\$|gbp|£|chf|jpy|cad|aud|pln|sek|nok|dkk)\s+(?:in|to|nach|zu|=)\s*(eur|€|usd|\$|gbp|£|chf|jpy|cad|aud|pln|sek|nok|dkk)\s*$/i;
const DEFINE_RE = /^(?:define|definition|meaning|bedeutung|was ist)\s+([a-zA-ZäöüÄÖÜß-]+)$/i;
const UNIT_RE = /^\s*(-?\d+(?:[.,]\d+)?)\s*(km|mi|m|cm|mm|in|inch|ft|kg|g|lb|lbs|oz|l|ml|gb|mb|tb|kb|°?c|°?f|eur|€|usd|\$|gbp|£|chf)\s+(?:in|to|nach|zu|=)\s*(km|mi|m|cm|mm|in|inch|ft|kg|g|lb|lbs|oz|l|ml|gb|mb|tb|kb|°?c|°?f|eur|€|usd|\$|gbp|£|chf)\s*$/i;

const EUR_PER_UNIT: Record<string, number> = { eur: 1, usd: 0.92, gbp: 1.17, chf: 1.06 };
const responseCache = new Map<string, { expiresAt: number; value: UniversalSearchItem | null }>();

function normUnit(u: string): string {
  const l = u.toLowerCase();
  if (l === "°c") return "c";
  if (l === "°f") return "f";
  if (l === "€") return "eur";
  if (l === "$") return "usd";
  if (l === "£") return "gbp";
  if (l === "inch") return "in";
  if (l === "lbs") return "lb";
  return l;
}

function safeEvalArithmetic(expr: string): number | null {
  const norm = expr.replace(/,/g, ".").replace(/×/g, "*").replace(/÷/g, "/").replace(/\s+/g, "");
  if (!/^[0-9+\-*/%^().]+$/.test(norm)) return null;
  let pos = 0;
  const peek = () => norm[pos] ?? "";
  const parseNum = (): number => {
    const start = pos;
    while (/[0-9.]/.test(peek())) pos++;
    if (start === pos) throw new Error("num");
    return Number(norm.slice(start, pos));
  };
  const parseUnary = (): number => {
    if (peek() === "+") { pos++; return parseUnary(); }
    if (peek() === "-") { pos++; return -parseUnary(); }
    if (peek() === "(") {
      pos++;
      const v = parseAdd();
      if (peek() !== ")") throw new Error("paren");
      pos++;
      return v;
    }
    return parseNum();
  };
  const parsePow = (): number => {
    const b = parseUnary();
    return peek() === "^" ? (pos++, b ** parsePow()) : b;
  };
  const parseMul = (): number => {
    let left = parsePow();
    while (peek() === "*" || peek() === "/" || peek() === "%") {
      const op = norm[pos++];
      const r = parsePow();
      left = op === "*" ? left * r : op === "/" ? left / r : left % r;
    }
    return left;
  };
  const parseAdd = (): number => {
    let left = parseMul();
    while (peek() === "+" || peek() === "-") {
      const op = norm[pos++];
      const r = parseMul();
      left = op === "+" ? left + r : left - r;
    }
    return left;
  };
  try {
    const val = parseAdd();
    return pos === norm.length && Number.isFinite(val) ? val : null;
  } catch {
    return null;
  }
}

export function evaluateLocalInstantAnswer(rawQuery: string, german = true): UniversalSearchItem | null {
  const q = rawQuery.trim();
  if (q.length < 2) return null;

  const url = parseDirectUrl(q);
  if (url) {
    return {
      id: `url:${url}`,
      kind: "direct_url",
      scope: "system",
      title: q,
      subtitle: german ? `Website öffnen · ${url}` : `Open website · ${url}`,
      badge: "URL",
      iconKey: "google",
      baseScore: 132,
      payload: { url },
    };
  }

  const clock = evaluateWorldClock(q, german);
  if (clock) {
    return {
      id: `clock:${q.toLowerCase()}`,
      kind: "instant_answer",
      scope: "system",
      title: clock.time,
      subtitle: clock.subtitle,
      badge: german ? "Weltzeit" : "World Clock",
      iconKey: "system",
      baseScore: 135,
      payload: { copyValue: clock.time },
    };
  }

  const unitMatch = UNIT_RE.exec(q);
  if (unitMatch) {
    const amt = Number(unitMatch[1].replace(",", "."));
    const from = normUnit(unitMatch[2]);
    const to = normUnit(unitMatch[3]);
    if (Number.isFinite(amt) && from !== to) {
      let out: number | null = null;
      let label = to.toUpperCase();
      let sub = german ? "Einheit · Offline" : "Unit · Offline";
      if (from === "c" && to === "f") { out = amt * 9 / 5 + 32; label = "°F"; }
      else if (from === "f" && to === "c") { out = (amt - 32) * 5 / 9; label = "°C"; }
      else {
        const tables = [
          { mm: 0.001, cm: 0.01, m: 1, km: 1000, in: 0.0254, ft: 0.3048, mi: 1609.344 },
          { g: 1, kg: 1000, oz: 28.3495, lb: 453.592 },
          { ml: 0.001, l: 1 },
          { kb: 1, mb: 1024, gb: 1048576, tb: 1073741824 },
        ] as Record<string, number>[];
        const tbl = tables.find((t) => from in t && to in t);
        if (tbl) out = (amt * tbl[from]) / tbl[to];
        else if (from in EUR_PER_UNIT && to in EUR_PER_UNIT) {
          out = (amt * EUR_PER_UNIT[from]) / EUR_PER_UNIT[to];
          sub = german ? "Richtkurs (Offline)" : "Reference rate (Offline)";
        }
      }
      if (out !== null) {
        const formatted = out.toLocaleString(german ? "de-DE" : "en-US", { maximumFractionDigits: 2 });
        return {
          id: `calc:${q.toLowerCase()}`,
          kind: "calculator_converter",
          scope: "system",
          title: `${formatted} ${label}`,
          subtitle: sub,
          badge: german ? "Rechner" : "Converter",
          iconKey: "calc",
          baseScore: 130,
          payload: { copyValue: formatted },
        };
      }
    }
  }

  if (looksLikeMathExpression(q)) {
    const val = safeEvalArithmetic(q);
    if (val !== null) {
      const formatted = val.toLocaleString(german ? "de-DE" : "en-US", { maximumFractionDigits: 4 });
      return {
        id: `calc:${q}`,
        kind: "calculator_converter",
        scope: "system",
        title: formatted,
        subtitle: german ? "Rechner · Klicken zum Kopieren" : "Calculator · Click to copy",
        badge: german ? "Rechner" : "Calc",
        iconKey: "calc",
        baseScore: 132,
        payload: { copyValue: formatted },
      };
    }
  }
  return null;
}

export async function fetchLiveInstantAnswer(
  rawQuery: string,
  german = true,
  fetchImpl: typeof fetch = fetch,
  nowMs = Date.now(),
): Promise<UniversalSearchItem | null> {
  const q = rawQuery.trim();
  if (q.length < 4) return null;
  const cacheKey = `${german ? "de" : "en"}:${q.toLowerCase()}`;
  const cached = responseCache.get(cacheKey);
  if (cached && cached.expiresAt > nowMs) return cached.value;

  let result: UniversalSearchItem | null = null;
  try {
    const wx = WEATHER_RE.exec(q);
    if (wx) {
      const city = encodeURIComponent(wx[1].trim());
      const geo = await (await fetchImpl(`https://geocoding-api.open-meteo.com/v1/search?name=${city}&count=1&language=${german ? "de" : "en"}`)).json();
      const first = geo?.results?.[0];
      if (first?.latitude != null && first?.longitude != null) {
        const forecast = await (await fetchImpl(`https://api.open-meteo.com/v1/forecast?latitude=${first.latitude}&longitude=${first.longitude}&current=temperature_2m,apparent_temperature,wind_speed_10m&timezone=auto`)).json();
        const cur = forecast?.current;
        if (cur?.temperature_2m != null) {
          const tempStr = `${Number(cur.temperature_2m).toFixed(1)}°C`;
          result = {
            id: `instant:weather:${String(first.name).toLowerCase()}`,
            kind: "instant_answer",
            scope: "system",
            title: `${first.name}: ${tempStr}`,
            subtitle: german
              ? `Gefühlt ${Number(cur.apparent_temperature ?? cur.temperature_2m).toFixed(1)}°C · Wind ${Math.round(Number(cur.wind_speed_10m ?? 0))} km/h`
              : `Feels ${Number(cur.apparent_temperature ?? cur.temperature_2m).toFixed(1)}°C · Wind ${Math.round(Number(cur.wind_speed_10m ?? 0))} km/h`,
            badge: german ? "Wetter" : "Weather",
            iconKey: "system",
            baseScore: 138,
            payload: { copyValue: `${first.name} ${tempStr}` },
          };
        }
      }
    } else {
      const fx = FX_RE.exec(q);
      if (fx) {
        const amt = Number(fx[1].replace(",", "."));
        const from = normUnit(fx[2]).toUpperCase();
        const to = normUnit(fx[3]).toUpperCase();
        if (Number.isFinite(amt) && from !== to) {
          const data = await (await fetchImpl(`https://api.frankfurter.app/latest?amount=${amt}&from=${from}&to=${to}`)).json();
          const rate = data?.rates?.[to];
          if (typeof rate === "number") {
            const val = rate.toLocaleString(german ? "de-DE" : "en-US", { minimumFractionDigits: 2, maximumFractionDigits: 2 });
            result = {
              id: `instant:fx:${from}:${to}:${amt}`,
              kind: "instant_answer",
              scope: "system",
              title: `${val} ${to}`,
              subtitle: `${amt} ${from} → ${to} · Live-Kurs (Frankfurter)`,
              badge: "FX Live",
              iconKey: "finance",
              baseScore: 139,
              payload: { copyValue: val },
            };
          }
        }
      } else {
        const def = DEFINE_RE.exec(q);
        if (def) {
          const word = def[1].trim().toLowerCase();
          const arr = await (await fetchImpl(`https://api.dictionaryapi.dev/api/v2/entries/en/${encodeURIComponent(word)}`)).json();
          const meaning = arr?.[0]?.meanings?.[0];
          const text = meaning?.definitions?.[0]?.definition;
          if (text) {
            result = {
              id: `instant:dict:${word}`,
              kind: "instant_answer",
              scope: "system",
              title: word.charAt(0).toUpperCase() + word.slice(1),
              subtitle: meaning?.partOfSpeech ? `(${meaning.partOfSpeech}) ${text}` : String(text),
              badge: german ? "Wörterbuch" : "Dictionary",
              iconKey: "document",
              baseScore: 134,
              payload: { copyValue: `${word}: ${text}` },
            };
          }
        }
      }
    }
  } catch {
    return null;
  }
  responseCache.set(cacheKey, { expiresAt: nowMs + CACHE_TTL_MS, value: result });
  return result;
}
