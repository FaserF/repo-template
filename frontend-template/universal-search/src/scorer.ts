// SPDX-License-Identifier: MIT
import type { SearchResultKind, UniversalSearchItem } from "./types.js";

export const LEARNING_THRESHOLD = 20;
const VECTOR_DIMS = 64;
const TOKEN_SPLIT = /[^a-z0-9äöüß]+/g;

const BILINGUAL_SYNONYMS: Record<string, string[]> = {
  music: ["musik", "song", "songs", "spotify", "audio", "radio", "track", "album"],
  media: ["medien", "video", "videos", "film", "filme", "movie", "movies", "series", "serie", "tv", "cinema", "kino", "jellyfin", "seerr"],
  light: ["licht", "lamp", "lampe", "bulb", "helligkeit"],
  climate: ["klima", "heizung", "thermostat", "temp", "temperatur", "heating"],
  settings: ["einstellungen", "config", "konfiguration", "theme", "design", "optionen", "setup"],
  finance: ["finanzen", "geld", "rechnung", "rechnungen", "invoice", "bill", "budget", "konto"],
  docs: ["dokument", "dokumente", "pdf", "paperless", "vertrag", "scan"],
  files: ["datei", "dateien", "download", "downloads", "ordner", "folder"],
  tasks: ["task", "tasks", "aufgabe", "aufgaben", "scrum", "kanban", "board", "ticket", "sprint"],
};

export function expandSynonyms(token: string): string[] {
  const t = token.toLowerCase();
  for (const [k, vals] of Object.entries(BILINGUAL_SYNONYMS)) {
    if (k === t || vals.includes(t)) return [k, ...vals];
  }
  return [t];
}

export function embedText(text: string): number[] {
  const vec = new Array<number>(VECTOR_DIMS).fill(0);
  const norm = text.trim().toLowerCase();
  if (!norm) return vec;
  const tokens = norm.split(TOKEN_SPLIT).filter(Boolean);
  for (const tok of tokens) {
    addHashed(vec, `w:${tok}`, 2.0);
    if (tok.length >= 3) {
      for (let i = 0; i <= tok.length - 3; i++) addHashed(vec, `g:${tok.slice(i, i + 3)}`, 1.0);
    } else {
      addHashed(vec, `g:${tok}`, 1.0);
    }
  }
  return normalizeVec(vec);
}

function addHashed(vec: number[], feature: string, weight: number): void {
  let h = 0x811c9dc5;
  for (let i = 0; i < feature.length; i++) {
    h ^= feature.charCodeAt(i);
    h = Math.imul(h, 0x01000193);
  }
  const idx = (h & 0x7fffffff) % VECTOR_DIMS;
  vec[idx] += (h & 1) === 0 ? weight : -weight;
}

export function normalizeVec(vec: number[]): number[] {
  let sum = 0;
  for (const v of vec) sum += v * v;
  if (sum <= 1e-12) return vec;
  const inv = 1 / Math.sqrt(sum);
  return vec.map((v) => v * inv);
}

export function cosineSimilarity(a: number[] | undefined, b: number[]): number {
  if (!a || a.length !== VECTOR_DIMS || b.length !== VECTOR_DIMS) return 0;
  let dot = 0;
  let na = 0;
  let nb = 0;
  for (let i = 0; i < VECTOR_DIMS; i++) {
    dot += a[i] * b[i];
    na += a[i] * a[i];
    nb += b[i] * b[i];
  }
  if (na <= 1e-12 || nb <= 1e-12) return 0;
  return Math.max(0, Math.min(1, dot / (Math.sqrt(na) * Math.sqrt(nb))));
}

function levenshteinBounded(a: string, b: string, maxDist = 2): number {
  if (Math.abs(a.length - b.length) > maxDist) return maxDist + 1;
  const prev = Array.from({ length: b.length + 1 }, (_, j) => j);
  for (let i = 1; i <= a.length; i++) {
    const curr = [i];
    let rowMin = i;
    for (let j = 1; j <= b.length; j++) {
      const cost = a[i - 1] === b[j - 1] ? 0 : 1;
      const val = Math.min(prev[j] + 1, curr[j - 1] + 1, prev[j - 1] + cost);
      curr.push(val);
      if (val < rowMin) rowMin = val;
    }
    if (rowMin > maxDist) return maxDist + 1;
    for (let j = 0; j < curr.length; j++) prev[j] = curr[j];
  }
  return prev[b.length];
}

export function scoreCusmMatch(query: string, title: string, subtitle = "", keywords: string[] = []): number {
  const q = query.trim().toLowerCase();
  if (!q) return 0;
  const t = title.toLowerCase();
  const s = subtitle.toLowerCase();
  const kwJoined = keywords.join(" ").toLowerCase();
  let score = 0;

  if (t === q) score += 118;
  else if (t.startsWith(q)) score += 98;
  else if (t.split(/\s+/).some((w) => w.startsWith(q))) score += 84;
  else if (t.includes(q)) score += 62;
  else if (q.length > 2) {
    let qi = 0;
    for (let ti = 0; ti < t.length && qi < q.length; ti++) {
      if (q[qi] === t[ti]) qi++;
    }
    if (qi === q.length) score += 42;
  }

  if (s.includes(q)) score += 26;
  const qWords = q.split(/\s+/).filter(Boolean);
  const haystackWords = `${t} ${s} ${kwJoined}`.split(/[^a-z0-9äöüß]+/).filter(Boolean);
  for (const qw of qWords) {
    const syns = expandSynonyms(qw);
    for (const syn of syns) {
      if (haystackWords.some((hw) => hw === syn)) { score += syn === qw ? 18 : 14; break; }
      if (haystackWords.some((hw) => hw.startsWith(syn))) { score += syn === qw ? 11 : 8; break; }
      if (syn.length >= 4 && haystackWords.some((hw) => levenshteinBounded(syn, hw, 1) <= 1)) { score += 10; break; }
    }
  }
  return Math.min(130, score);
}

const NOISY_HA_DOMAINS = new Set(["sensor", "binary_sensor", "device_tracker", "person", "update", "sun", "weather", "zone", "stt", "tts", "todo", "calendar"]);
const NOISY_HA_PATTERNS = ["_battery", "_rssi", "_signal", "_linkquality", "_voltage", "_current", "_power", "_energy", "_uptime", "_firmware", "_diagnostic", "_last_seen", "_ip_address", "_mac", "batterie", "signalstärke", "spannung"];

export function isSearchableHaEntity(entityId: string, name: string, entityCategory = "", hidden = false): boolean {
  if (hidden) return false;
  if (entityCategory === "diagnostic" || entityCategory === "config") return false;
  const domain = entityId.split(".")[0]?.toLowerCase() ?? "";
  if (NOISY_HA_DOMAINS.has(domain)) return false;
  const blob = `${entityId} ${name}`.toLowerCase();
  return !NOISY_HA_PATTERNS.some((p) => blob.includes(p));
}

export function rankMediaScore(query: string, title: string, year?: number | string, rating?: number): number {
  let score = scoreCusmMatch(query, title);
  if (score <= 0) return 0;
  const numYear = Number(year);
  if (Number.isFinite(numYear) && numYear >= 2020) score += 6;
  if (typeof rating === "number" && rating >= 7.0) score += Math.min(8, rating - 5);
  return Math.min(130, score);
}

function kindPriority(kind: SearchResultKind): number {
  switch (kind) {
    case "app": return 10;
    case "instant_answer":
    case "calculator_converter":
    case "direct_url": return 9;
    case "app_shortcut": return 6;
    case "store_app": return 4;
    default: return 5;
  }
}

export function deduplicateItems<T>(items: UniversalSearchItem<T>[]): UniversalSearchItem<T>[] {
  if (items.length <= 1) return items;
  const best = new Map<string, UniversalSearchItem<T>>();
  for (const item of items) {
    const normTitle = item.title.trim().toLowerCase().replace(/\s+/g, " ");
    const pkgMatch = /^(?:app:|store:play:|store:fdroid:|store:fleet:|store:)([^:]+)$/.exec(item.id);
    const key =
      pkgMatch && pkgMatch[1].includes(".") && (item.kind === "app" || item.kind === "store_app")
        ? `pkg:${pkgMatch[1].toLowerCase()}`
        : `${item.scope}:${item.kind}:${normTitle}`;
    const existing = best.get(key);
    if (!existing) {
      best.set(key, item);
      continue;
    }
    const ep = kindPriority(existing.kind);
    const cp = kindPriority(item.kind);
    if (cp > ep || (cp === ep && item.baseScore > existing.baseScore)) {
      best.set(key, item);
    }
  }
  return Array.from(best.values());
}
