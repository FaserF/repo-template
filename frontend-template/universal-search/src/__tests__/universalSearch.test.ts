// SPDX-License-Identifier: MIT
import { describe, expect, it } from "vitest";
import {
  buildInAppDeepSearchItems,
  deduplicateItems,
  evaluateLocalInstantAnswer,
  looksLikeMathExpression,
  parseDirectUrl,
  parseSearchQuery,
  rankSearchState,
  SearchPluginRegistry,
  shouldTriggerExternalSearch,
  UniversalSearchPersonalizer,
  type UniversalSearchItem,
} from "../index.js";

describe("@faserf/universal-search", () => {
  const app = (id: string, title: string, baseScore = 80): UniversalSearchItem => ({
    id,
    kind: "app",
    scope: "apps",
    title,
    baseScore,
  });

  it("restricts 1-2 char queries to apps only unless math or slash", () => {
    const p = new UniversalSearchPersonalizer({ clockMs: () => 1_000_000 });
    const items: UniversalSearchItem[] = [
      app("app:yt", "YouTube", 90),
      { id: "ha:1", kind: "ha_device", scope: "smart_home", title: "Yard", baseScore: 95 },
      { id: "m:1", kind: "media_item", scope: "media", title: "Yellow", baseScore: 99 },
    ];
    const s = rankSearchState("yt", items, p);
    expect(s.isAppOnlyMode).toBe(true);
    const ids = [...(s.topHit ? [s.topHit] : []), ...s.sections.flatMap((g) => g.items)].map((x) => x.id);
    expect(ids).toEqual(["app:yt"]);

    expect(looksLikeMathExpression("2+2")).toBe(true);
    const calc = evaluateLocalInstantAnswer("2+2")!;
    const ms = rankSearchState("2+2", [...items, calc], p);
    expect(ms.topHit?.kind).toBe("calculator_converter");
    expect(shouldTriggerExternalSearch(parseSearchQuery("abc"))).toBe(false);
    expect(shouldTriggerExternalSearch(parseSearchQuery("abcd"))).toBe(true);
    expect(shouldTriggerExternalSearch(parseSearchQuery("/ha li"))).toBe(true);
  });

  it("deduplicates, caps sections at 4, and records overflow & hidden sections", () => {
    const p = new UniversalSearchPersonalizer({ clockMs: () => 1_000_000 });
    const deduped = deduplicateItems([
      { id: "store:play:com.spotify.music", kind: "store_app", scope: "store", title: "Spotify", baseScore: 99 },
      app("app:com.spotify.music", "Spotify", 80),
    ]);
    expect(deduped).toHaveLength(1);
    expect(deduped[0].id).toBe("app:com.spotify.music");

    const many: UniversalSearchItem[] = [
      ...Array.from({ length: 10 }, (_, i) => app(`app:${i}`, `App ${i}`, 95 - i)),
      ...Array.from({ length: 6 }, (_, i) => ({ id: `ha:${i}`, kind: "ha_device" as const, scope: "smart_home" as const, title: `Light ${i}`, baseScore: 90 - i })),
      { id: "set:1", kind: "launcher_setting", scope: "settings", title: "Theme", baseScore: 86 },
      { id: "sc:1", kind: "scrum_task", scope: "scrum", title: "Task 1", baseScore: 85 },
      { id: "m:1", kind: "media_item", scope: "media", title: "Movie", baseScore: 84 },
      { id: "d:1", kind: "paperless_doc", scope: "paperless", title: "Invoice", baseScore: 82 },
      { id: "noise:1", kind: "finance_metric", scope: "finance", title: "Low", baseScore: 10 },
    ];
    const st = rankSearchState("test", many, p);
    expect(st.sections).toHaveLength(4);
    expect(st.hiddenSections.length).toBeGreaterThan(0);
    const ha = st.sections.find((g) => g.scope === "smart_home");
    expect(ha?.items).toHaveLength(4);
    expect(ha?.overflowItems).toHaveLength(2);
  });

  it("learns exact shortcuts, skip demotions, and zero-query predictions", () => {
    const p = new UniversalSearchPersonalizer({ clockMs: () => 1_000_000_000, isWeekend: () => true });
    const yt = app("app:yt", "YouTube", 80);
    const ym = app("app:ym", "YT Music", 80);
    p.recordSelection(yt, "yt", 20);
    p.recordSelection(yt, "yt", 20);
    expect(p.boostFor(yt, "yt", 20)).toBeGreaterThan(45);

    p.recordImpressionSkip(yt.id, ym.id, "music", 20);
    p.recordImpressionSkip(yt.id, ym.id, "music", 20);
    p.recordImpressionSkip(yt.id, ym.id, "music", 20);
    expect(p.boostFor(yt, "music", 20)).toBeLessThan(0);

    const zq = rankSearchState("", [ym, yt], p, { zeroQueryApps: [ym, yt], isWeekend: true });
    expect(zq.zeroQueryApps[0].id).toBe("app:yt");
    expect(zq.recentQueries).toContain("yt");
  });

  it("handles direct urls, world clock, and in-app deep search chips", () => {
    expect(parseDirectUrl("github.com")).toBe("https://github.com");
    expect(evaluateLocalInstantAnswer("time in tokyo")?.kind).toBe("instant_answer");
    const chips = buildInAppDeepSearchItems("cats", false, 4);
    expect(chips).toHaveLength(4);
    expect(chips[0].kind).toBe("in_app_search");
  });

  it("registers and toggles search plugin extensions", () => {
    const reg = new SearchPluginRegistry(["disabled-one"]);
    reg.register({
      pluginSlug: "notes",
      displayName: "Notes",
      commands: [{ command: "/notes", aliases: ["/notes"], scope: "paperless", labelEn: "Notes", labelDe: "Notizen" }],
      deepSearchTargets: [{ id: "wiki", labelEn: "Wiki", labelDe: "Wiki", androidPackage: "", urlTemplate: "https://example.org/?q={query}", iconKey: "wiki" }],
      synonyms: { notiz: ["memo", "note"] },
      priority: 80,
    });
    expect(reg.isEnabled("notes")).toBe(true);
    expect(reg.getCustomCommands()).toHaveLength(1);
    expect(reg.getActiveDeepSearchTargets()).toHaveLength(1);
    expect(reg.getExtraSynonyms().notiz).toEqual(["memo", "note"]);
    reg.setEnabled("notes", false);
    expect(reg.getCustomCommands()).toHaveLength(0);
    expect(reg.getActiveDeepSearchTargets()).toHaveLength(0);
  });
});
