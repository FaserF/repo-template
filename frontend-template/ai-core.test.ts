import { describe, expect, it, vi } from "vitest";
import {
  DEFAULT_EVENING_PRESETS,
  SwrTtlCache,
  extractBalancedJson,
  extractChoiceContent,
  fetchEveningFeed,
  fetchWeeklyDigest,
  parseLlmJson,
  stripCodeFences,
  stripThinkTags,
  type EveningFeedResponse,
  type WeeklyDigestResponse,
} from "./ai-core/src/index";

describe("@faserf/ai-core parser", () => {
  it("strips think tags and markdown fences and extracts balanced JSON", () => {
    const raw = '<think>reasoning {ignored}</think>\n```json\n{"ok":true,"nested":{"brace":"}"}}\n```';
    expect(stripThinkTags(raw).startsWith("```json")).toBe(true);
    expect(stripCodeFences(stripThinkTags(raw))).toBe('{"ok":true,"nested":{"brace":"}"}}');
    expect(extractBalancedJson('lead [1, {"a": 2}] tail')).toBe('[1, {"a": 2}]');
    expect(parseLlmJson<{ ok: boolean; nested: { brace: string } }>(raw)).toEqual({
      ok: true,
      nested: { brace: "}" },
    });
    expect(parseLlmJson("not json", { fallback: true })).toEqual({ fallback: true });
  });

  it("extracts choice content across string, parts array, reasoning, and legacy text", () => {
    expect(extractChoiceContent({ choices: [{ message: { content: "hi" } }] })).toBe("hi");
    expect(
      extractChoiceContent({ choices: [{ message: { content: [{ text: "a" }, { text: "b" }] } }] }),
    ).toBe("ab");
    expect(
      extractChoiceContent({ choices: [{ message: { content: "", reasoning_content: "think" } }] }),
    ).toBe("think");
    expect(extractChoiceContent({ choices: [{ text: "legacy" }] })).toBe("legacy");
  });
});

describe("@faserf/ai-core SWR TTL cache", () => {
  it("serves fresh hits, returns stale while revalidating, and expires past staleUntil", async () => {
    let now = 1_000;
    const store = new Map<string, string>();
    const storage = {
      getItem: (k: string) => store.get(k) ?? null,
      setItem: (k: string, v: string) => {
        store.set(k, v);
      },
      removeItem: (k: string) => {
        store.delete(k);
      },
    };
    const cache = new SwrTtlCache({ storage, now: () => now, defaultTtlMs: 100, defaultStaleMs: 500 });

    const fetcher = vi.fn().mockResolvedValueOnce({ v: 1 }).mockResolvedValueOnce({ v: 2 });
    const onRevalidate = vi.fn();

    expect(await cache.getOrRevalidate("k", fetcher)).toEqual({ v: 1 });
    expect(fetcher).toHaveBeenCalledTimes(1);

    // Fresh hit
    expect(await cache.getOrRevalidate("k", fetcher)).toEqual({ v: 1 });
    expect(fetcher).toHaveBeenCalledTimes(1);

    // Stale window -> returns v1 immediately while revalidating to v2
    now = 1_150;
    const staleVal = await cache.getOrRevalidate("k", fetcher, { onRevalidate });
    expect(staleVal).toEqual({ v: 1 });
    await Promise.resolve();
    await Promise.resolve();
    expect(fetcher).toHaveBeenCalledTimes(2);
    expect(onRevalidate).toHaveBeenCalledWith({ v: 2 });
    expect(cache.get("k")).toEqual({ v: 2 });

    // Past staleUntil -> expired
    now = 5_000;
    expect(cache.getSnapshot("k")).toBeNull();
  });
});

describe("@faserf/ai-core recommendations client", () => {
  it("fetches evening feed and weekly digest with SWR caching", async () => {
    const sampleFeed: EveningFeedResponse = {
      generatedAt: "2026-12-25T18:00:00Z",
      presetId: "quick_anime",
      availablePresets: [...DEFAULT_EVENING_PRESETS],
      items: [
        {
          id: "1",
          title: "Sample Series",
          mediaType: "series",
          score: 81.0,
          genres: ["Science Fiction"],
          isAnime: true,
        },
      ],
      catchUpEpisodes: [
        {
          seriesId: "s1",
          seriesTitle: "Long-Arc Anime",
          seasonNumber: 2,
          episodeNumber: 1,
          newEpisodeCount: 2,
          windowDays: 60,
          isAnime: true,
        },
      ],
    };
    const sampleDigest: WeeklyDigestResponse = {
      weekStart: "2026-12-18",
      weekEnd: "2026-12-25",
      generatedAt: "2026-12-25T18:00:00Z",
      headline: "Weekly Picks",
      summary: "Top highlights",
      topPicks: sampleFeed.items,
      catchUpHighlights: sampleFeed.catchUpEpisodes,
      activityTier: "active",
    };

    const fetchImpl = vi.fn<typeof fetch>().mockImplementation(async (input) => {
      const url = String(input);
      const body = url.includes("/StreamHub/Newsletter/Digest") ? sampleDigest : sampleFeed;
      return new Response(JSON.stringify(body), {
        status: 200,
        headers: { "Content-Type": "application/json" },
      });
    });

    const cache = new SwrTtlCache({ storage: null, defaultTtlMs: 60_000 });
    const feed = await fetchEveningFeed({
      baseUrl: "https://example.test",
      presetId: "quick_anime",
      limit: 10,
      fetchImpl,
      cache,
    });
    expect(feed.items[0].score).toBe(81.0);
    expect(feed.catchUpEpisodes[0].windowDays).toBe(60);

    const feedCached = await fetchEveningFeed({
      baseUrl: "https://example.test",
      presetId: "quick_anime",
      limit: 10,
      fetchImpl,
      cache,
    });
    expect(feedCached).toEqual(feed);

    const digest = await fetchWeeklyDigest({
      baseUrl: "https://example.test",
      fetchImpl,
    });
    expect(digest.headline).toBe("Weekly Picks");
    expect(fetchImpl).toHaveBeenCalledTimes(2);
    expect(DEFAULT_EVENING_PRESETS.map((p) => p.id)).toEqual([
      "all",
      "catch_up_new",
      "anime",
      "binge_series",
      "movie_night",
      "hidden_gems",
      "surprise",
    ]);
  });
});
