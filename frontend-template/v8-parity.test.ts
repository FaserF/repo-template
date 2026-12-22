import { beforeEach, describe, expect, it } from "vitest";
import {
  FASERF_BRAND_ATTR,
  FASERF_THEME_STORAGE_KEY,
  applyTheme,
  migrateLegacyThemeKey,
  setBrand,
} from "./ui-core/src/pure";
import { HaWsSnapshotCache, computeRangeDelta } from "./ha-ui/ws-cache";
import { renderRouterFlyoutCard } from "./ha-ui/router-flyout-card";

describe("v8.0 UI/UX parity additions", () => {
  beforeEach(() => {
    localStorage.clear();
    sessionStorage.clear();
    document.documentElement.removeAttribute(FASERF_BRAND_ATTR);
  });

  it("migrates legacy theme storage key and removes old key", () => {
    localStorage.setItem("theme", "dark");
    const migrated = migrateLegacyThemeKey();
    expect(migrated).toBe("dark");
    expect(localStorage.getItem(FASERF_THEME_STORAGE_KEY)).toBe("dark");
    expect(localStorage.getItem("theme")).toBeNull();
  });

  it("applies brand preset attribute via applyTheme and setBrand", () => {
    applyTheme("dark", false, { brand: "indigo-emerald", eco: "app", persist: false });
    expect(document.documentElement.getAttribute(FASERF_BRAND_ATTR)).toBe("indigo-emerald");
    setBrand("navy-cyan");
    expect(document.documentElement.getAttribute(FASERF_BRAND_ATTR)).toBe("navy-cyan");
  });

  it("caches, retrieves, and invalidates WS snapshots", () => {
    const cache = new HaWsSnapshotCache({ ttlMs: 10_000, storageKeyPrefix: "test:" });
    cache.set("summary", { total: 42 });
    expect(cache.get<{ total: number }>("summary")?.total).toBe(42);
    cache.invalidate("summary");
    expect(cache.get("summary")).toBeNull();
  });

  it("computes range deltas accurately", () => {
    const now = Date.UTC(2026, 11, 22);
    const day = 86_400_000;
    const series = [
      { ts: now - 10 * day, value: 100 },
      { ts: now - 5 * day, value: 120 },
      { ts: now, value: 150 },
    ];
    const d7 = computeRangeDelta(series, "7d", now);
    expect(d7.absolute).toBe(30);
    expect(d7.percent).toBeCloseTo(25, 5);
  });

  it("renders router flyout card template with actions and metrics", () => {
    const tpl = renderRouterFlyoutCard({
      title: "OpenWrt Main",
      online: true,
      expanded: true,
      metrics: [{ label: "Clients", value: "24" }],
      onRefresh: () => undefined,
      onToggle: () => undefined,
    });
    expect(tpl.values).toContain("OpenWrt Main");
  });
});
