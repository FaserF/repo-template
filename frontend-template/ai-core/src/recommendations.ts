/**
 * Canonical Recommendation v2.1 DTOs and fetch helpers aligned with
 * `shared/recommendation-spec/recommendation-spec.json`.
 */

import type { SwrTtlCache } from "./cache";

export type MediaType = "movie" | "series";

export interface EveningPreset {
  id: string;
  label: string;
  mediaTypes: MediaType[];
  animeOnly: boolean;
  maxEpisodeRuntimeMin: number | null;
  minEpisodeCount: number | null;
  minBayesianRating: number | null;
  aliases?: readonly string[];
}

export const DEFAULT_EVENING_PRESETS: readonly EveningPreset[] = [
  { id: "all", label: "All Picks", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null, aliases: [] },
  { id: "catch_up_new", label: "New Episodes", mediaTypes: ["series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null, aliases: [] },
  { id: "anime", label: "Anime", mediaTypes: ["movie", "series"], animeOnly: true, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null, aliases: ["quick_anime"] },
  { id: "binge_series", label: "Binge Series", mediaTypes: ["series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: 8, minBayesianRating: null, aliases: [] },
  { id: "movie_night", label: "Movie Night", mediaTypes: ["movie"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: 7.0, aliases: [] },
  { id: "hidden_gems", label: "Hidden Gems", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: 7.2, aliases: [] },
  { id: "surprise", label: "Surprise", mediaTypes: ["movie", "series"], animeOnly: false, maxEpisodeRuntimeMin: null, minEpisodeCount: null, minBayesianRating: null, aliases: [] },
];

export type EveningPresetId =
  | "all"
  | "catch_up_new"
  | "anime"
  | "binge_series"
  | "movie_night"
  | "hidden_gems"
  | "surprise";

export function normalizeEveningPresetId(presetId?: string | null): EveningPresetId {
  const key = (presetId ?? "all").trim().toLowerCase();
  if (key === "quick_anime") return "anime";
  if (
    key === "all" ||
    key === "catch_up_new" ||
    key === "anime" ||
    key === "binge_series" ||
    key === "movie_night" ||
    key === "hidden_gems" ||
    key === "surprise"
  ) {
    return key;
  }
  return "all";
}

export interface EveningRecommendationItem {
  id: string;
  title: string;
  mediaType: MediaType;
  score: number;
  matchPercent?: number | null;
  bayesianRating?: number;
  year?: number | null;
  genres: string[];
  isAnime: boolean;
  isLocalLibrary?: boolean;
  episodeCount?: number | null;
  episodeRuntimeMinutes?: number | null;
  posterUrl?: string | null;
  reason?: string;
  tmdbId?: number | null;
  streamingProviders?: string[];
  latestSeason?: number | null;
  latestEpisode?: number | null;
  latestAddedUtc?: string | null;
}

export interface CatchUpEpisodeItem {
  seriesId: string;
  seriesTitle: string;
  seasonNumber: number;
  episodeNumber: number;
  episodeTitle?: string | null;
  newEpisodeCount: number;
  windowDays: 30 | 60;
  isAnime: boolean;
  isFavorite?: boolean;
  addedAt?: string | null;
  posterUrl?: string | null;
}

export interface EveningFeedResponse {
  generatedAt: string;
  presetId: string;
  availablePresets: EveningPreset[];
  items: EveningRecommendationItem[];
  catchUpEpisodes: CatchUpEpisodeItem[];
  totalCandidates?: number;
  fromCache?: boolean;
}

export interface WeeklyDigestResponse {
  weekStart: string;
  weekEnd: string;
  generatedAt: string;
  headline: string;
  summary: string;
  topPicks: EveningRecommendationItem[];
  catchUpHighlights: CatchUpEpisodeItem[];
  activityTier?: "active" | "moderate" | "low" | "dormant";
}

export interface RecommendationFetchOptions {
  baseUrl: string;
  presetId?: string;
  limit?: number;
  headers?: Record<string, string>;
  signal?: AbortSignal;
  fetchImpl?: typeof fetch;
  cache?: SwrTtlCache;
  ttlMs?: number;
  staleMs?: number;
  onRevalidate?: (fresh: unknown) => void;
}

function buildUrl(baseUrl: string, path: string, params?: Record<string, string | number | undefined>): string {
  const normalizedBase = baseUrl.replace(/\/+$/, "");
  const normalizedPath = path.startsWith("/") ? path : `/${path}`;
  const url = new URL(`${normalizedBase}${normalizedPath}`);
  if (params) {
    for (const [k, v] of Object.entries(params)) {
      if (v !== undefined) url.searchParams.set(k, String(v));
    }
  }
  return url.toString();
}

async function fetchJson<T>(url: string, options: RecommendationFetchOptions): Promise<T> {
  const impl = options.fetchImpl ?? globalThis.fetch;
  const resp = await impl(url, {
    method: "GET",
    headers: { Accept: "application/json", ...options.headers },
    signal: options.signal,
  });
  if (!resp.ok) {
    throw new Error(`Recommendation request failed (${resp.status}) for ${url}`);
  }
  return (await resp.json()) as T;
}

export async function fetchEveningFeed(options: RecommendationFetchOptions): Promise<EveningFeedResponse> {
  const url = buildUrl(options.baseUrl, "/StreamHub/Recommendations/EveningFeed", {
    preset: normalizeEveningPresetId(options.presetId),
    count: options.limit,
  });
  const loader = () => fetchJson<EveningFeedResponse>(url, options);
  if (options.cache) {
    return options.cache.getOrRevalidate(url, loader, {
      ttlMs: options.ttlMs,
      staleMs: options.staleMs,
      onRevalidate: options.onRevalidate as ((fresh: EveningFeedResponse) => void) | undefined,
    });
  }
  return loader();
}

export async function fetchWeeklyDigest(options: RecommendationFetchOptions): Promise<WeeklyDigestResponse> {
  const url = buildUrl(options.baseUrl, "/StreamHub/Newsletter/Digest", {
    count: options.limit,
  });
  const loader = () => fetchJson<WeeklyDigestResponse>(url, options);
  if (options.cache) {
    return options.cache.getOrRevalidate(url, loader, {
      ttlMs: options.ttlMs,
      staleMs: options.staleMs,
      onRevalidate: options.onRevalidate as ((fresh: WeeklyDigestResponse) => void) | undefined,
    });
  }
  return loader();
}
