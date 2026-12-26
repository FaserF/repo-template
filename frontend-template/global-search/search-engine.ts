// SPDX-License-Identifier: MIT
// Centralized CommandPalette search engine ported from FaserF/CUSM + n-gram vector learning.

export type GlobalSearchCategory =
  | 'page'
  | 'setting'
  | 'action'
  | 'media'
  | 'device'
  | 'doc'
  | 'ai';

export interface GlobalSearchItem {
  id: string;
  label: string;
  description?: string;
  keywords?: string;
  aliases?: string[];
  category: GlobalSearchCategory;
  isCommand?: boolean;
  path?: string;
}

export interface RankedGlobalSearchItem {
  item: GlobalSearchItem;
  score: number;
}

const VECTOR_DIMS = 64;
const TOKEN_SPLIT = /[^a-z0-9äöüß]+/g;
const KW_SPLIT = /[\s\-_/\\,.:;()]+/;

export function embedText(text: string): number[] {
  const vec = new Array<number>(VECTOR_DIMS).fill(0);
  const norm = text.trim().toLowerCase();
  if (!norm) return vec;
  const tokens = norm.split(TOKEN_SPLIT).filter(Boolean);
  for (const tok of tokens) {
    addHashed(vec, `w:${tok}`, 2.0);
    if (tok.length >= 3) {
      for (let i = 0; i <= tok.length - 3; i++) {
        addHashed(vec, `g:${tok.slice(i, i + 3)}`, 1.0);
      }
    } else {
      addHashed(vec, `g:${tok}`, 1.0);
    }
  }
  return normalize(vec);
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

function normalize(vec: number[]): number[] {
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

export interface SearchUsageState {
  counts: Record<string, number>;
  vectors: Record<string, number[]>;
  recents: string[];
}

export function createEmptyUsageState(): SearchUsageState {
  return { counts: {}, vectors: {}, recents: [] };
}

export function recordSelection(
  state: SearchUsageState,
  itemId: string,
  query: string,
  maxRecents = 10,
): SearchUsageState {
  const qv = embedText(query);
  const prev = state.vectors[itemId];
  const nextVec = prev
    ? normalize(prev.map((v, i) => v * 0.65 + qv[i] * 0.35))
    : qv;
  const trimmed = query.trim();
  const nextRecents =
    trimmed.length >= 2
      ? [trimmed, ...state.recents.filter((r) => r.toLowerCase() !== trimmed.toLowerCase())].slice(0, maxRecents)
      : state.recents;
  return {
    counts: { ...state.counts, [itemId]: (state.counts[itemId] ?? 0) + 1 },
    vectors: { ...state.vectors, [itemId]: nextVec },
    recents: nextRecents,
  };
}

export function searchGlobal(
  rawQuery: string,
  items: GlobalSearchItem[],
  usage?: SearchUsageState,
): RankedGlobalSearchItem[] {
  const trimmed = rawQuery.trim();
  const isCommand = trimmed.startsWith('>');
  const body = (isCommand ? trimmed.slice(1) : trimmed).trim().toLowerCase();
  const queryVec = body ? embedText(body) : null;

  const ranked: RankedGlobalSearchItem[] = [];
  for (const item of items) {
    if (isCommand && !item.isCommand) continue;
    let score = isCommand && item.isCommand ? 500 : 0;
    const label = item.label.toLowerCase();
    const desc = (item.description ?? '').toLowerCase();
    const kw = `${item.keywords ?? ''} ${(item.aliases ?? []).join(' ')}`.toLowerCase();

    if (body) {
      if (label === body) score += 5000;
      else if (label.startsWith(body)) score += 2500;
      else if (label.includes(body)) score += 800;

      if (body.length > 2) {
        let i = 0;
        for (let j = 0; j < label.length && i < body.length; j++) {
          if (body[i] === label[j]) i++;
        }
        if (i === body.length) score += 150;
      }
      if (desc.includes(body)) score += 200;

      const words = body.split(/\s+/).filter(Boolean);
      const tokens = kw.split(KW_SPLIT).filter(Boolean);
      for (const w of words) {
        for (const t of tokens) {
          if (t === w) score += 40;
          else if (t.startsWith(w)) score += 25;
          else if (t.includes(w)) score += 15;
        }
      }
      if (usage && queryVec) {
        const sim = cosineSimilarity(usage.vectors[item.id], queryVec);
        if (sim > 0.25) score += Math.round(sim * 250);
      }
    }

    if (usage?.counts[item.id]) {
      score += Math.min(120, usage.counts[item.id] * 15);
    }
    if (score > 0 || !body) {
      ranked.push({ item, score });
    }
  }
  return ranked.sort((a, b) => b.score - a.score || a.item.label.localeCompare(b.item.label));
}
