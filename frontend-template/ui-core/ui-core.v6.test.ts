import { describe, expect, it, vi } from "vitest";
import { render } from "lit";
import {
  FASERF_MISSING,
  errorMessage,
  fmtBytes,
  fmtCurrency,
  fmtDate,
  fmtDuration,
  fmtNumber,
  fmtRelative,
  fmtValue,
  matchAsyncView,
  renderAsyncView,
  resolveAsyncViewState,
  resolveLocale,
  type FaserfDataTable,
} from "./src/index";
import * as haUi from "../ha-ui/index";
import * as addonUi from "../addon-ui/dist/index.js";
import { readFileSync, readdirSync } from "node:fs";
import { resolve } from "node:path";

describe("@faserf/ui-core v6 formatters", () => {
  it("never returns undefined, null, NaN, Invalid Date, or [object Object]", () => {
    const badValues: unknown[] = [undefined, null, "", "   ", Number.NaN, Infinity, -Infinity, new Date("bad"), {}];
    for (const v of badValues) {
      expect(fmtNumber(v)).toBe(FASERF_MISSING);
      expect(fmtCurrency(v)).toBe(FASERF_MISSING);
      expect(fmtBytes(v)).toBe(FASERF_MISSING);
      expect(fmtDuration(v)).toBe(FASERF_MISSING);
      expect(fmtValue(v)).toBe(FASERF_MISSING);
    }
    expect(fmtDate("not-a-date")).toBe(FASERF_MISSING);
    expect(fmtRelative("not-a-date")).toBe(FASERF_MISSING);
    expect(fmtValue("undefined")).toBe(FASERF_MISSING);
    expect(fmtValue("NaN")).toBe(FASERF_MISSING);
    expect(fmtValue("Invalid Date")).toBe(FASERF_MISSING);
    expect(fmtValue("[object Object]")).toBe(FASERF_MISSING);
  });

  it("formats numbers, currency, dates, relative time, bytes, and durations with hass/locale", () => {
    const hassDe = { locale: { language: "de-DE" } };
    expect(resolveLocale({ hass: hassDe })).toBe("de-DE");
    expect(fmtNumber(1234.5, { hass: hassDe })).toContain("1.234,5");
    expect(fmtCurrency(42.5, "EUR", { locale: "en-US" })).toContain("€42.50");
    expect(fmtDate("2026-12-21T00:00:00Z", { locale: "en-US", timeZone: "UTC" })).toContain("2026");
    expect(fmtRelative(Date.now() - 120_000, { locale: "en-US", now: Date.now() })).toContain("2 minutes ago");
    expect(fmtBytes(1500, { locale: "en-US" })).toBe("1.5 kB");
    expect(fmtBytes(1024, { locale: "en-US", binary: true })).toBe("1 KiB");
    expect(fmtDuration(65_000, { locale: "en-US" })).toMatch(/1m.*5s/);
    expect(errorMessage(new Error("Network down"))).toBe("Network down");
    expect(errorMessage({ detail: "Bad gateway" })).toBe("Bad gateway");
  });

  it("faserf-data-table sanitizes missing/invalid cell values to em-dash", async () => {
    const table = document.createElement("faserf-data-table") as FaserfDataTable;
    table.columns = [
      { key: "name", label: "Name" },
      { key: "bad", label: "Bad" },
      { key: "obj", label: "Obj" },
    ];
    table.rows = [{ name: "Node A", bad: Number.NaN, obj: {} }];
    document.body.appendChild(table);
    await table.updateComplete;
    const text = table.shadowRoot?.textContent ?? "";
    expect(text).toContain("Node A");
    expect(text).toContain(FASERF_MISSING);
    expect(text).not.toContain("NaN");
    expect(text).not.toContain("[object Object]");
    expect(text).not.toContain("undefined");
    table.remove();
  });
});

describe("@faserf/ui-core v6 async view state contract", () => {
  it("resolves loading, error, empty, and data states deterministically", () => {
    expect(resolveAsyncViewState({ loading: true, data: [] }).status).toBe("loading");
    expect(resolveAsyncViewState({ loading: false, error: new Error("fail"), data: [] })).toMatchObject({
      status: "error",
      message: "fail",
    });
    expect(resolveAsyncViewState({ loading: false, data: [] }).status).toBe("empty");
    expect(resolveAsyncViewState({ loading: false, data: null }).status).toBe("empty");
    expect(resolveAsyncViewState({ loading: false, data: [1, 2] })).toEqual({ status: "data", data: [1, 2] });
  });

  it("renderAsyncView renders skeleton, error with retry, empty, and data templates", () => {
    const container = document.createElement("div");
    const onRetry = vi.fn();

    render(renderAsyncView({ loading: true }, { renderData: () => "ok" }), container);
    expect(container.querySelector("faserf-skeleton")).toBeTruthy();

    render(renderAsyncView({ data: [] }, { renderData: () => "ok", emptyHeading: "Nothing" }), container);
    expect(container.querySelector("faserf-empty-state")).toBeTruthy();

    render(renderAsyncView({ error: "Timeout" }, { renderData: () => "ok", onRetry }), container);
    const errEl = container.querySelector("faserf-error-state") as HTMLElement;
    expect(errEl).toBeTruthy();
    errEl.dispatchEvent(new CustomEvent("retry", { bubbles: true, composed: true }));
    expect(onRetry).toHaveBeenCalledTimes(1);

    const matched = matchAsyncView(
      { data: ["a"] },
      { loading: () => "L", empty: () => "E", error: () => "X", data: (d) => `D:${d.length}` },
    );
    expect(matched).toBe("D:1");
  });

  it("re-exports formatters & state helpers from @faserf/ha-ui and @faserf/addon-ui, and ha-ui registers no SW", () => {
    for (const fn of ["fmtNumber", "fmtCurrency", "fmtDate", "fmtRelative", "fmtBytes", "fmtDuration"] as const) {
      expect(typeof haUi[fn]).toBe("function");
      expect(typeof addonUi[fn]).toBe("function");
    }
    expect(typeof haUi.renderAsyncView).toBe("function");
    expect(typeof haUi.resolveAsyncViewState).toBe("function");
    expect(typeof addonUi.useAsyncView).toBe("function");
    expect(typeof addonUi.AsyncView).toBe("function");

    const haDir = resolve(__dirname, "../ha-ui");
    for (const file of readdirSync(haDir)) {
      if (!file.endsWith(".ts")) continue;
      const src = readFileSync(resolve(haDir, file), "utf-8");
      expect(src).not.toMatch(/serviceWorker\.register/);
    }
  });
});
