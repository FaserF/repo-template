// SPDX-License-Identifier: MIT
import { cosineSimilarity, embedText, LEARNING_THRESHOLD, normalizeVec } from "./scorer.js";
import type { SearchScopeId, UniversalSearchItem, UserContextMode } from "./types.js";

export type TimeBucket = "MORNING" | "DAY" | "EVENING" | "NIGHT";
export type DayType = "WEEKDAY" | "WEEKEND";

export interface SearchUsageRecord {
  id: string;
  s: string;
  c: number;
  t: number;
  q: Record<string, number>;
  b: Record<string, number>;
  ctx: Record<string, number>;
  eq: Record<string, number>;
  sk: Record<string, number>;
  dw: Record<string, number>;
  v?: number[];
}

export interface SearchHabitProfile {
  records: SearchUsageRecord[];
  recents: string[];
}

export function getTimeBucket(hour: number): TimeBucket {
  if (hour >= 5 && hour <= 10) return "MORNING";
  if (hour >= 11 && hour <= 16) return "DAY";
  if (hour >= 17 && hour <= 22) return "EVENING";
  return "NIGHT";
}

export function getDayType(isWeekend: boolean): DayType {
  return isWeekend ? "WEEKEND" : "WEEKDAY";
}

function isWeekendNow(): boolean {
  const d = new Date().getDay();
  return d === 0 || d === 6;
}

function normalizePrefix(raw: string): string {
  return raw.trim().toLowerCase().slice(0, 12);
}

function normalizeExact(raw: string): string {
  return raw.trim().toLowerCase().replace(/\s+/g, " ").slice(0, 48);
}

function timePrior(scope: SearchScopeId, bucket: TimeBucket): number {
  if (bucket === "MORNING") {
    if (["scrum", "hermes", "finance", "paperless", "system"].includes(scope)) return 4;
    if (scope === "apps") return 3;
    return 0;
  }
  if (bucket === "DAY") {
    return ["apps", "scrum", "hermes", "settings", "finance"].includes(scope) ? 3 : 0;
  }
  return ["smart_home", "media", "music"].includes(scope) ? 5 : 0;
}

function contextPrior(scope: SearchScopeId, mode: UserContextMode): number {
  switch (mode) {
    case "home": return ["smart_home", "media", "music"].includes(scope) ? 5 : 0;
    case "transit":
    case "car": return ["music", "people", "apps"].includes(scope) ? 5 : 0;
    case "work": return ["scrum", "hermes", "paperless", "finance", "files"].includes(scope) ? 5 : 0;
    case "vacation": return ["media", "google", "people"].includes(scope) ? 4 : 0;
    default: return 0;
  }
}

export interface PersonalizerOptions {
  storageKey?: string;
  clockMs?: () => number;
  isWeekend?: () => boolean;
  apiBaseUrl?: string;
  fetchImpl?: typeof fetch;
}

export class UniversalSearchPersonalizer {
  private records = new Map<string, SearchUsageRecord>();
  private recents: string[] = [];
  private readonly storageKey: string;
  private readonly clockMs: () => number;
  private readonly isWeekendFn: () => boolean;
  private apiBaseUrl?: string;
  private readonly fetchImpl?: typeof fetch;

  constructor(opts: PersonalizerOptions = {}) {
    this.storageKey = opts.storageKey ?? "faserf_universal_search_habits_v2";
    this.clockMs = opts.clockMs ?? (() => Date.now());
    this.isWeekendFn = opts.isWeekend ?? isWeekendNow;
    this.apiBaseUrl = opts.apiBaseUrl;
    this.fetchImpl = opts.fetchImpl ?? (typeof fetch !== "undefined" ? fetch.bind(globalThis) : undefined);
    this.loadLocal();
  }

  setApiBaseUrl(baseUrl?: string): void {
    this.apiBaseUrl = baseUrl;
  }

  getRecentQueries(limit = 5): string[] {
    return this.recents.slice(0, limit);
  }

  clearRecentQueries(): void {
    this.recents = [];
    this.saveLocal();
  }

  recordSelection(
    item: Pick<UniversalSearchItem, "id" | "scope" | "title" | "subtitle">,
    rawQuery: string,
    hour = new Date().getHours(),
    contextMode: UserContextMode = "home",
  ): void {
    const now = this.clockMs();
    const prefix = normalizePrefix(rawQuery);
    const full = normalizeExact(rawQuery);
    const bucket = getTimeBucket(hour);
    const dw = getDayType(this.isWeekendFn());
    const prev = this.records.get(item.id) ?? {
      id: item.id, s: item.scope, c: 0, t: now, q: {}, b: {}, ctx: {}, eq: {}, sk: {}, dw: {},
    };
    const next: SearchUsageRecord = {
      ...prev,
      s: item.scope,
      c: prev.c + 1,
      t: now,
      q: { ...prev.q, ...(prefix.length >= 2 ? { [prefix]: (prev.q[prefix] ?? 0) + 1 } : {}) },
      b: { ...prev.b, [bucket]: (prev.b[bucket] ?? 0) + 1 },
      ctx: { ...prev.ctx, [contextMode]: (prev.ctx[contextMode] ?? 0) + 1 },
      eq: { ...prev.eq, ...(full.length >= 2 ? { [full]: (prev.eq[full] ?? 0) + 1 } : {}) },
      sk: { ...prev.sk },
      dw: { ...prev.dw, [dw]: (prev.dw[dw] ?? 0) + 1 },
    };
    if (full.length >= 2) delete next.sk[full];
    if (prefix.length >= 2) {
      const qv = embedText(rawQuery);
      next.v = prev.v ? normalizeVec(prev.v.map((val, i) => val * 0.65 + qv[i] * 0.35)) : qv;
    }
    this.records.set(item.id, next);
    this.trim();
    const cleaned = rawQuery.trim();
    if (cleaned.length >= 2) {
      this.recents = [cleaned, ...this.recents.filter((r) => r.toLowerCase() !== cleaned.toLowerCase())].slice(0, 12);
    }
    this.saveLocal();
    void this.pushSignal("select", item, rawQuery, hour, contextMode);
  }

  recordImpressionSkip(
    skippedItemId: string,
    chosenItemId: string,
    rawQuery: string,
    hour = new Date().getHours(),
    contextMode: UserContextMode = "home",
  ): void {
    if (!skippedItemId || skippedItemId === chosenItemId) return;
    const full = normalizeExact(rawQuery);
    if (full.length < 2) return;
    const now = this.clockMs();
    const prev = this.records.get(skippedItemId) ?? {
      id: skippedItemId, s: "apps", c: 0, t: now, q: {}, b: {}, ctx: {}, eq: {}, sk: {}, dw: {},
    };
    const nextSkips = Math.min(10, (prev.sk[full] ?? 0) + 1);
    this.records.set(skippedItemId, { ...prev, sk: { ...prev.sk, [full]: nextSkips }, t: Math.max(prev.t, now) });
    this.trim();
    this.saveLocal();
    void this.pushSignal("skip", { id: skippedItemId, scope: (prev.s as SearchScopeId) || "apps", title: skippedItemId }, rawQuery, hour, contextMode);
  }

  boostFor(
    item: Pick<UniversalSearchItem, "id" | "scope" | "title" | "subtitle">,
    query: string,
    hour = new Date().getHours(),
    contextMode: UserContextMode = "home",
  ): number {
    const now = this.clockMs();
    const prefix = normalizePrefix(query);
    const full = normalizeExact(query);
    const bucket = getTimeBucket(hour);
    const dw = getDayType(this.isWeekendFn());
    const otherDw: DayType = dw === "WEEKEND" ? "WEEKDAY" : "WEEKEND";
    const rec = this.records.get(item.id);
    let totalCount = 0;
    for (const r of this.records.values()) totalCount += r.c;

    let boost = timePrior(item.scope, bucket) + contextPrior(item.scope, contextMode) * 0.6;
    if (prefix.length >= 3) {
      const sim = cosineSimilarity(embedText(query), embedText(`${item.title} ${item.subtitle ?? ""} ${item.scope}`));
      if (sim > 0.25) boost += sim * 12;
    }
    if (!rec) return Math.max(-30, Math.min(60, boost));

    const ageDays = Math.max(0, now - rec.t) / 86_400_000;
    const decay = Math.exp(-ageDays / 14);
    const ramp = totalCount >= LEARNING_THRESHOLD ? 1 : 0.55 + 0.45 * (totalCount / LEARNING_THRESHOLD);
    boost += Math.min(14, rec.c * 2.5) * decay * ramp;

    if (full.length >= 2) {
      if ((rec.eq[full] ?? 0) >= 2) boost += 38 * decay;
      if ((rec.sk[full] ?? 0) > 0) boost -= Math.min(30, rec.sk[full] * 7.5) * decay;
    }
    if (prefix.length >= 2) {
      const direct = rec.q[prefix] ?? 0;
      let partial = 0;
      if (direct === 0) {
        const entry = Object.entries(rec.q).find(([k]) => k.startsWith(prefix) || prefix.startsWith(k));
        partial = entry ? entry[1] : 0;
      }
      boost += Math.min(24, direct * 9 + partial * 5) * decay;
      if (rec.v) {
        const sim = cosineSimilarity(rec.v, embedText(query));
        if (sim > 0.25) boost += sim * 16 * decay * ramp;
      }
    }
    boost += Math.min(6, (rec.b[bucket] ?? 0) * 1.8) * ramp;
    const dwDiff = (rec.dw[dw] ?? 0) - (rec.dw[otherDw] ?? 0);
    if (dwDiff > 0) boost += Math.min(6, dwDiff * 2) * decay;
    boost += Math.min(14, (rec.ctx[contextMode] ?? 0) * 3.5) * decay;
    return Math.max(-30, Math.min(60, boost));
  }

  sectionAffinity(scope: SearchScopeId, hour = new Date().getHours(), contextMode: UserContextMode = "home"): number {
    const bucket = getTimeBucket(hour);
    let learned = 0;
    for (const r of this.records.values()) {
      if (r.s === scope) learned += (r.b[bucket] ?? 0) * 1.2 + (r.ctx[contextMode] ?? 0) * 1.6;
    }
    return timePrior(scope, bucket) + contextPrior(scope, contextMode) + Math.min(22, learned);
  }

  zeroQueryScore(itemId: string, scope: SearchScopeId, hour = new Date().getHours(), isWeekend = this.isWeekendFn(), contextMode: UserContextMode = "home"): number {
    const bucket = getTimeBucket(hour);
    const dw = getDayType(isWeekend);
    const rec = this.records.get(itemId);
    let score = timePrior(scope, bucket) + contextPrior(scope, contextMode) * 0.5;
    if (!rec) return score;
    const decay = Math.exp(-Math.max(0, this.clockMs() - rec.t) / 86_400_000 / 14);
    score += Math.min(40, rec.c * 4) * decay;
    score += Math.min(18, (rec.b[bucket] ?? 0) * 3) * decay;
    score += Math.min(10, (rec.dw[dw] ?? 0) * 2) * decay;
    score += Math.min(16, (rec.ctx[contextMode] ?? 0) * 3.5) * decay;
    return score;
  }

  exportProfile(): SearchHabitProfile {
    return { records: Array.from(this.records.values()), recents: [...this.recents] };
  }

  mergeRemoteProfile(profile: Partial<SearchHabitProfile>): void {
    const mergeMap = (a: Record<string, number> = {}, b: Record<string, number> = {}) => {
      const out = { ...a };
      for (const [k, v] of Object.entries(b)) out[k] = Math.max(out[k] ?? 0, Number(v) || 0);
      return out;
    };
    for (const remote of profile.records ?? []) {
      if (!remote?.id) continue;
      const local = this.records.get(remote.id);
      if (!local) {
        this.records.set(remote.id, {
          id: remote.id, s: remote.s ?? "apps", c: remote.c ?? 0, t: remote.t ?? 0,
          q: remote.q ?? {}, b: remote.b ?? {}, ctx: remote.ctx ?? {},
          eq: remote.eq ?? {}, sk: remote.sk ?? {}, dw: remote.dw ?? {}, v: remote.v,
        });
      } else {
        this.records.set(remote.id, {
          ...local,
          c: Math.max(local.c, remote.c ?? 0),
          t: Math.max(local.t, remote.t ?? 0),
          q: mergeMap(local.q, remote.q),
          b: mergeMap(local.b, remote.b),
          ctx: mergeMap(local.ctx, remote.ctx),
          eq: mergeMap(local.eq, remote.eq),
          sk: mergeMap(local.sk, remote.sk),
          dw: mergeMap(local.dw, remote.dw),
        });
      }
    }
    for (const rq of profile.recents ?? []) {
      const trimmed = String(rq).trim();
      if (trimmed.length >= 2 && !this.recents.some((x) => x.toLowerCase() === trimmed.toLowerCase()) && this.recents.length < 12) {
        this.recents.push(trimmed);
      }
    }
    this.trim();
    this.saveLocal();
  }

  async pullRemoteProfile(): Promise<boolean> {
    if (!this.apiBaseUrl || !this.fetchImpl) return false;
    try {
      const res = await this.fetchImpl(`${this.apiBaseUrl.replace(/\/+$/, "")}/api/v1/search/profile`, { credentials: "include" });
      if (!res.ok) return false;
      const json = (await res.json()) as Partial<SearchHabitProfile> & { ok?: boolean };
      if (!json?.records) return false;
      this.mergeRemoteProfile(json);
      return true;
    } catch {
      return false;
    }
  }

  private async pushSignal(
    eventType: "select" | "skip",
    item: Pick<UniversalSearchItem, "id" | "scope" | "title" | "subtitle">,
    rawQuery: string,
    hour: number,
    contextMode: UserContextMode,
  ): Promise<void> {
    if (!this.apiBaseUrl || !this.fetchImpl) return;
    try {
      await this.fetchImpl(`${this.apiBaseUrl.replace(/\/+$/, "")}/api/v1/search/signals`, {
        method: "POST",
        credentials: "include",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          event_type: eventType,
          item_id: item.id,
          scope_id: item.scope,
          title: item.title,
          subtitle: item.subtitle ?? "",
          query: rawQuery,
          hour_of_day: hour,
          day_type: getDayType(this.isWeekendFn()).toLowerCase(),
          context_mode: contextMode,
        }),
      });
    } catch {
      // Offline / local-only mode keeps habits in localStorage
    }
  }

  private trim(): void {
    if (this.records.size <= 240) return;
    const sorted = Array.from(this.records.values()).sort((a, b) => a.t - b.t);
    const drop = this.records.size - 240;
    for (let i = 0; i < drop; i++) this.records.delete(sorted[i].id);
  }

  private loadLocal(): void {
    try {
      if (typeof localStorage === "undefined") return;
      const raw = localStorage.getItem(this.storageKey);
      if (!raw) return;
      this.mergeRemoteProfile(JSON.parse(raw) as Partial<SearchHabitProfile>);
    } catch {
      // ignore corrupted local storage
    }
  }

  private saveLocal(): void {
    try {
      if (typeof localStorage === "undefined") return;
      localStorage.setItem(this.storageKey, JSON.stringify(this.exportProfile()));
    } catch {
      // ignore quota errors
    }
  }
}
