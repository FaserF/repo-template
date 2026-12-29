// SPDX-License-Identifier: MIT
import { looksLikeMathExpression, parseDirectUrl, parseSearchQuery } from "./parser.js";
import type { UniversalSearchPersonalizer } from "./personalizer.js";
import { deduplicateItems } from "./scorer.js";
import type {
  InAppDeepSearchTarget,
  ParsedSearchQuery,
  SearchActionSuggestion,
  SearchScopeId,
  SearchSectionGroup,
  UniversalSearchConfig,
  UniversalSearchItem,
  UniversalSearchState,
  UserContextMode,
} from "./types.js";
import { DEFAULT_SEARCH_CONFIG, IN_APP_DEEP_SEARCH_TARGETS } from "./types.js";

const HERO_KINDS = new Set(["calculator_converter", "instant_answer", "direct_url"]);

const SECTION_BASE_WEIGHT: Record<SearchScopeId, number> = {
  apps: 14,
  smart_home: 11,
  scrum: 9.5,
  hermes: 9,
  system: 9,
  integrations: 8.5,
  settings: 8,
  media: 7.5,
  music: 7,
  finance: 7,
  paperless: 7,
  files: 6.5,
  people: 5,
  store: 4,
  google: 2,
  ai: 1,
  all: 1,
};

export function sectionTitle(scope: SearchScopeId, german = true): string {
  const labels: Record<SearchScopeId, [string, string]> = {
    all: ["Ergebnisse", "Results"],
    apps: ["Apps", "Apps"],
    smart_home: ["Smart Home", "Smart Home"],
    settings: ["Einstellungen", "Settings"],
    scrum: ["Scrum Board", "Scrum Board"],
    hermes: ["Hermes & Wiki", "Hermes & Wiki"],
    integrations: ["Integrationen", "Integrations"],
    finance: ["Finanzen", "Finance"],
    paperless: ["Dokumente", "Documents"],
    files: ["Dateien & Downloads", "Files & Downloads"],
    music: ["Musik Hub", "Music Hub"],
    media: ["Medien & Kino", "Media & Cinema"],
    store: ["Store", "Store"],
    system: ["System & Schnellaktionen", "System & Quick Actions"],
    people: ["Kontakte", "People"],
    google: ["Google & In-App", "Google & In-App"],
    ai: ["KI-Antwort", "AI Answer"],
  };
  return labels[scope][german ? 0 : 1];
}

export function buildInAppDeepSearchItems(
  query: string,
  german = true,
  maxTargets = 6,
): UniversalSearchItem<{ target: InAppDeepSearchTarget; url: string }>[] {
  const q = query.trim();
  if (q.length < 3 || looksLikeMathExpression(q) || parseDirectUrl(q)) return [];
  const encoded = encodeURIComponent(q);
  return IN_APP_DEEP_SEARCH_TARGETS.slice(0, maxTargets).map((target, idx) => {
    const url = target.urlTemplate.replace("{query}", encoded);
    const label = german ? target.labelDe : target.labelEn;
    return {
      id: `inapp:${target.id}:${q}`,
      kind: "in_app_search",
      scope: "google",
      title: label,
      subtitle: german ? `In ${label} suchen: „${q}“` : `Search in ${label}: "${q}"`,
      badge: label,
      iconKey: target.iconKey,
      baseScore: 44 - idx * 0.5,
      payload: { target, url },
    };
  });
}

export function recommendSearchActions(
  parsed: ParsedSearchQuery,
  hasLocalResults: boolean,
  isLoadingLive: boolean,
  german = true,
): SearchActionSuggestion[] {
  const q = parsed.cleanQuery.trim();
  if (!q) return [];
  if (parsed.isExplicitCommand) {
    if (parsed.scope === "ai") {
      return [
        { target: "google_ai", label: german ? "Google KI-Modus" : "Google AI Mode", query: q, isPrimary: true },
        { target: "gemini", label: "Gemini", query: q, isPrimary: false },
        { target: "hermes_chat", label: "Hermes", query: q, isPrimary: false },
      ];
    }
    if (parsed.scope === "google") {
      return [{ target: "google_web", label: german ? "Im Web suchen" : "Search Web", query: q, isPrimary: true }];
    }
    if (parsed.scope === "smart_home") {
      return [{ target: "ha_assist", label: "HA Assist", query: q, isPrimary: true }];
    }
    return [];
  }
  if (q.length < 4 && (hasLocalResults || isLoadingLive)) return [];
  return [
    { target: "google_web", label: german ? "Google Suche" : "Google Search", query: q, isPrimary: !parsed.isAiQuestion },
    { target: "google_ai", label: german ? "KI-Modus" : "AI Mode", query: q, isPrimary: parsed.isAiQuestion },
    { target: "gemini", label: "Gemini", query: q, isPrimary: false },
    { target: "ha_assist", label: "HA Assist", query: q, isPrimary: false },
  ];
}

export function rankSearchState<TPayload = unknown>(
  rawQuery: string,
  items: UniversalSearchItem<TPayload>[],
  personalizer: UniversalSearchPersonalizer,
  opts: {
    chipScope?: SearchScopeId;
    german?: boolean;
    hour?: number;
    isWeekend?: boolean;
    contextMode?: UserContextMode;
    isLoadingLive?: boolean;
    zeroQueryApps?: UniversalSearchItem<TPayload>[];
    config?: Partial<UniversalSearchConfig>;
  } = {},
): UniversalSearchState<TPayload> {
  const cfg: UniversalSearchConfig = { ...DEFAULT_SEARCH_CONFIG, ...opts.config };
  const chipScope = opts.chipScope ?? "all";
  const german = opts.german ?? true;
  const hour = opts.hour ?? new Date().getHours();
  const isWeekend = opts.isWeekend ?? (new Date().getDay() === 0 || new Date().getDay() === 6);
  const contextMode = opts.contextMode ?? "home";
  const parsed = parseSearchQuery(rawQuery, chipScope);

  if (parsed.showCommandPalette || (!parsed.cleanQuery && !parsed.isExplicitCommand)) {
    const predicted =
      chipScope === "all" && !parsed.showCommandPalette
        ? [...(opts.zeroQueryApps ?? [])]
            .sort(
              (a, b) =>
                personalizer.zeroQueryScore(b.id, b.scope, hour, isWeekend, contextMode) + b.baseScore * 0.1 -
                (personalizer.zeroQueryScore(a.id, a.scope, hour, isWeekend, contextMode) + a.baseScore * 0.1),
            )
            .slice(0, cfg.zeroQueryMaxApps)
        : [];
    return {
      parsed,
      topHit: null,
      sections: [],
      hiddenSections: [],
      zeroQueryApps: predicted,
      recentQueries: personalizer.getRecentQueries(cfg.zeroQueryMaxRecents),
      isAppOnlyMode: false,
      isLoadingLive: false,
    };
  }

  const cleanLen = parsed.cleanQuery.trim().length;
  const isAppOnlyMode = !parsed.isExplicitCommand && parsed.scope === "all" && cleanLen >= 1 && cleanLen <= cfg.appOnlyMaxQueryLength;
  const allowMath = looksLikeMathExpression(parsed.cleanQuery);

  const deduped = deduplicateItems(items);
  const scored = deduped
    .map((item) => ({ item, score: item.baseScore + personalizer.boostFor(item, parsed.cleanQuery, hour, contextMode) }))
    .filter(({ item, score }) => {
      if (isAppOnlyMode) {
        return item.scope === "apps" || (allowMath && item.kind === "calculator_converter");
      }
      if (parsed.scope !== "all" && item.scope !== parsed.scope) return false;
      if (parsed.isExplicitCommand || HERO_KINDS.has(item.kind)) return true;
      return score >= cfg.minAbsoluteScoreFloor;
    })
    .sort((a, b) => b.score - a.score);

  if (scored.length === 0) {
    return { parsed, topHit: null, sections: [], hiddenSections: [], zeroQueryApps: [], recentQueries: [], isAppOnlyMode, isLoadingLive: Boolean(opts.isLoadingLive) };
  }

  const best = scored[0];
  const isSynthetic =
    best.item.id.startsWith("music:spotify:") ||
    best.item.id.startsWith("music:ytm:") ||
    best.item.id.startsWith("store:play:") ||
    best.item.kind === "in_app_search";
  const promoteTopHit =
    !isSynthetic &&
    (best.score >= cfg.topHitThreshold ||
      HERO_KINDS.has(best.item.kind) ||
      (parsed.isExplicitCommand && best.score >= cfg.explicitTopHitThreshold));
  const topHit = promoteTopHit ? best.item : null;
  const rawRemaining = topHit ? scored.slice(1) : scored;

  const filteredRemaining =
    !parsed.isExplicitCommand && best.score >= cfg.relativeScoreCutoffAnchor
      ? rawRemaining.filter(
          ({ item, score }) =>
            HERO_KINDS.has(item.kind) ||
            item.kind === "app" ||
            item.kind === "in_app_search" ||
            item.kind === "google_suggestion" ||
            score >= best.score * cfg.relativeScoreCutoffRatio,
        )
      : rawRemaining;

  const grouped = new Map<SearchScopeId, typeof filteredRemaining>();
  for (const entry of filteredRemaining) {
    const arr = grouped.get(entry.item.scope) ?? [];
    arr.push(entry);
    grouped.set(entry.item.scope, arr);
  }

  const allSections: SearchSectionGroup<TPayload>[] = Array.from(grouped.entries())
    .map(([scope, entries]) => {
      const maxScore = Math.max(...entries.map((e) => e.score));
      const secScore = maxScore + personalizer.sectionAffinity(scope, hour, contextMode) + (SECTION_BASE_WEIGHT[scope] ?? 1);
      const cap = parsed.isExplicitCommand ? cfg.explicitSectionCap : scope === "apps" ? cfg.appsSectionCap : cfg.defaultSectionCap;
      const allItems = entries.map((e) => e.item);
      return {
        scope,
        title: sectionTitle(scope, german),
        items: allItems.slice(0, cap),
        overflowItems: allItems.slice(cap),
        totalAvailableCount: allItems.length,
        sectionScore: secScore,
      };
    })
    .sort((a, b) => b.sectionScore - a.sectionScore);

  const unrestricted = parsed.isExplicitCommand || parsed.scope !== "all";
  return {
    parsed,
    topHit,
    sections: unrestricted ? allSections : allSections.slice(0, cfg.maxVisibleSections),
    hiddenSections: unrestricted ? [] : allSections.slice(cfg.maxVisibleSections),
    zeroQueryApps: [],
    recentQueries: [],
    isAppOnlyMode,
    isLoadingLive: Boolean(opts.isLoadingLive),
  };
}
