import { beforeEach, describe, expect, it, vi } from "vitest";
import {
  FASERF_OLED_ATTR,
  FASERF_OLED_STORAGE_KEY,
  FASERF_THEME_ATTR,
  FASERF_THEME_STORAGE_KEY,
  applyTheme,
  getStoredThemeState,
} from "./ui-core/src/theme";
import "./ui-core/src/index";
import { buildSmoothPath } from "./ui-core/src/components/charts";
import {
  renderMultiSeriesAreaChart,
  renderPairedBarChart,
  renderStackedMonthlyBarChart,
} from "./ui-core/src/components/charts-advanced";
import { fmtCompactCurrency, getTimeGreeting } from "./ui-core/src/format";
import {
  DEFAULT_MEDIA_ACCENT,
  clearPaletteCache,
  extractPaletteFromImageUrl,
  extractPaletteFromPixels,
} from "./ui-core/src/palette-extractor";
import type { FaserfAboutSheet, FaserfDataTable, FaserfThemeSwitch } from "./ui-core/src/index";

describe("@faserf/ui-core theme runtime", () => {
  beforeEach(() => {
    localStorage.clear();
    document.documentElement.removeAttribute(FASERF_THEME_ATTR);
    document.documentElement.removeAttribute(FASERF_OLED_ATTR);
    document.documentElement.removeAttribute("data-theme");
  });

  it("migrates legacy glass -> dark and minimal -> light and oled -> dark+oled", () => {
    localStorage.setItem("faserf_addon_theme", "glass");
    expect(getStoredThemeState()).toEqual({ theme: "dark", oled: false });
    expect(localStorage.getItem(FASERF_THEME_STORAGE_KEY)).toBe("dark");

    localStorage.clear();
    localStorage.setItem("faserf_theme", "minimal");
    expect(getStoredThemeState()).toEqual({ theme: "light", oled: false });
    expect(localStorage.getItem(FASERF_THEME_STORAGE_KEY)).toBe("light");

    localStorage.clear();
    document.documentElement.setAttribute("data-theme", "oled");
    expect(getStoredThemeState()).toEqual({ theme: "dark", oled: true });
    expect(localStorage.getItem(FASERF_THEME_STORAGE_KEY)).toBe("dark");
    expect(localStorage.getItem(FASERF_OLED_STORAGE_KEY)).toBe("1");
  });

  it("only applies data-faserf-oled attribute when resolved theme is dark", () => {
    applyTheme("dark", true);
    expect(document.documentElement.getAttribute(FASERF_THEME_ATTR)).toBe("dark");
    expect(document.documentElement.hasAttribute(FASERF_OLED_ATTR)).toBe(true);

    applyTheme("light", true);
    expect(document.documentElement.getAttribute(FASERF_THEME_ATTR)).toBe("light");
    expect(document.documentElement.hasAttribute(FASERF_OLED_ATTR)).toBe(false);
  });

  it("follows HA darkMode when theme is auto", () => {
    const darkState = applyTheme("auto", false, { hass: { themes: { darkMode: true } } });
    expect(darkState.resolved).toBe("dark");
    const lightState = applyTheme("auto", false, { hass: { themes: { darkMode: false } } });
    expect(lightState.resolved).toBe("light");
  });
});

describe("@faserf/ui-core custom elements", () => {
  beforeEach(() => {
    localStorage.clear();
    document.body.innerHTML = "";
    document.documentElement.removeAttribute(FASERF_THEME_ATTR);
    document.documentElement.removeAttribute(FASERF_OLED_ATTR);
  });

  it("faserf-theme-switch updates storage and html attributes", async () => {
    const el = document.createElement("faserf-theme-switch") as FaserfThemeSwitch;
    document.body.appendChild(el);
    await el.updateComplete;

    const darkBtn = el.shadowRoot?.querySelector('[data-theme-option="dark"]') as HTMLButtonElement;
    darkBtn.click();
    await el.updateComplete;

    expect(localStorage.getItem(FASERF_THEME_STORAGE_KEY)).toBe("dark");
    expect(document.documentElement.getAttribute(FASERF_THEME_ATTR)).toBe("dark");

    const oledBtn = el.shadowRoot?.querySelector("[data-oled-toggle]") as HTMLButtonElement;
    oledBtn.click();
    await el.updateComplete;

    expect(localStorage.getItem(FASERF_OLED_STORAGE_KEY)).toBe("1");
    expect(document.documentElement.hasAttribute(FASERF_OLED_ATTR)).toBe(true);
  });

  it("faserf-about-sheet uses native dialog and restores focus on close", async () => {
    const trigger = document.createElement("button");
    trigger.textContent = "Open";
    document.body.appendChild(trigger);
    trigger.focus();

    const sheet = document.createElement("faserf-about-sheet") as FaserfAboutSheet;
    sheet.heading = "About Test";
    document.body.appendChild(sheet);
    await sheet.updateComplete;

    sheet.open = true;
    await sheet.updateComplete;
    const dialog = sheet.shadowRoot?.querySelector("dialog");
    expect(dialog?.open).toBe(true);

    sheet.open = false;
    await sheet.updateComplete;
    expect(dialog?.open).toBe(false);
    expect(document.activeElement).toBe(trigger);
  });

  it("faserf-data-table renders loading skeleton, empty state, and error state with retry event", async () => {
    const table = document.createElement("faserf-data-table") as FaserfDataTable;
    document.body.appendChild(table);

    table.loading = true;
    await table.updateComplete;
    expect(table.shadowRoot?.querySelector("faserf-skeleton")).toBeTruthy();

    table.loading = false;
    table.rows = [];
    await table.updateComplete;
    expect(table.shadowRoot?.querySelector("faserf-empty-state")).toBeTruthy();

    const onRetry = vi.fn();
    table.addEventListener("retry", onRetry);
    table.error = "Boom";
    await table.updateComplete;
    const errEl = table.shadowRoot?.querySelector("faserf-error-state") as HTMLElement;
    expect(errEl).toBeTruthy();
    errEl.dispatchEvent(new CustomEvent("retry", { bubbles: true, composed: true }));
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it("faserf-status-banner reacts to sw custom events", async () => {
    const banner = document.createElement("faserf-status-banner") as HTMLElement & {
      updateComplete: Promise<boolean>;
      mode: string;
    };
    document.body.appendChild(banner);
    await banner.updateComplete;

    window.dispatchEvent(new CustomEvent("faserf:sw-offline-ready", { detail: { message: "Ready" } }));
    await banner.updateComplete;
    expect(banner.mode).toBe("offline-ready");
    expect(banner.shadowRoot?.querySelector('[data-faserf-status-banner="offline-ready"]')).toBeTruthy();

    window.dispatchEvent(new CustomEvent("faserf:sw-need-refresh", { detail: { message: "Update!" } }));
    await banner.updateComplete;
    expect(banner.mode).toBe("update");
  });

  it("buildSmoothPath uses monotone cubic interpolation without overshooting cliff data", () => {
    const pts = [
      { x: 0, y: 16 },
      { x: 100, y: 16 },
      { x: 200, y: 180 },
      { x: 300, y: 180 },
      { x: 400, y: 16 },
    ];
    const path = buildSmoothPath(pts);
    expect(path.startsWith("M 0.0,16.0")).toBe(true);
    const coords = [...path.matchAll(/[MLC]\s*([^CML]+)/g)].flatMap((m) =>
      m[1]
        .trim()
        .split(/\s+/)
        .map((pair) => Number(pair.split(",")[1])),
    );
    expect(Math.min(...coords)).toBeGreaterThanOrEqual(16);
    expect(Math.max(...coords)).toBeLessThanOrEqual(180);
  });

  it("extractPaletteFromImageUrl falls back to Apple Music crimson and caches pixel palettes", async () => {
    clearPaletteCache();
    const fallback = await extractPaletteFromImageUrl("");
    expect(fallback.dominant).toBe(DEFAULT_MEDIA_ACCENT);

    const pixels = new Uint8ClampedArray(64 * 4);
    for (let i = 0; i < 64; i += 1) {
      pixels[i * 4] = 20;
      pixels[i * 4 + 1] = 180;
      pixels[i * 4 + 2] = 220;
      pixels[i * 4 + 3] = 255;
    }
    const first = extractPaletteFromPixels(pixels, "test-cover");
    const second = extractPaletteFromPixels(new Uint8ClampedArray(4), "test-cover");
    expect(second.dominant).toBe(first.dominant);
    clearPaletteCache();
  });

  it("formats compact currency, localized time greetings, and renders v10.2 charts", () => {
    expect(fmtCompactCurrency(1250000, "EUR", { locale: "de-DE" })).toMatch(/1,3|1,25/);
    expect(getTimeGreeting("de", "Alex", new Date(2026, 0, 1, 9, 0))).toBe("Guten Morgen, Alex");
    expect(getTimeGreeting("en", "", new Date(2026, 0, 1, 19, 0))).toBe("Good evening");

    expect(
      renderMultiSeriesAreaChart({
        labels: ["Jan", "Feb", "Mar"],
        series: [{ id: "nw", label: "Net Worth", values: [100, 120, 115], area: true }],
        zeroBaseline: true,
      }),
    ).toBeTruthy();
    expect(renderPairedBarChart([{ label: "Jan", primary: 3000, secondary: 2100 }])).toBeTruthy();
    expect(
      renderStackedMonthlyBarChart([{ label: "Jan", segments: [{ label: "ETF", value: 42 }] }]),
    ).toBeTruthy();
  });
});
