import { describe, expect, it } from "vitest";
import { defineHaPanelConfig, defineHaPwaConfig } from "./src/vite/ha-panel";
import { defineAddonConfig } from "./src/vite/addon";
import { defineFaserfVitest } from "./src/vitest";
import { parseBudgetArg } from "./src/bin/check-size";

describe("@faserf/toolchain", () => {
  it("defineHaPanelConfig produces ES lib build with gz/br compression and repo meta", () => {
    const cfg = defineHaPanelConfig({
      domain: "grocery_hub",
      fileName: "grocery-hub-panel.js",
      sizeBudgetKb: 95,
    });

    expect(cfg.base).toBe("./");
    expect(cfg.build?.outDir).toBe("../custom_components/grocery_hub/static/panel");
    expect(cfg.build?.emptyOutDir).toBe(true);
    expect(cfg.build?.target).toBe("es2021");

    const lib = cfg.build?.lib;
    expect(lib && typeof lib === "object" && "entry" in lib ? lib.entry : undefined).toBe("panel/src/index.ts");
    expect(lib && typeof lib === "object" && "formats" in lib ? lib.formats : undefined).toEqual(["es"]);
    const fileNameFn = lib && typeof lib === "object" && "fileName" in lib ? lib.fileName : undefined;
    expect(typeof fileNameFn === "function" ? fileNameFn("es", "index") : fileNameFn).toBe("grocery-hub-panel.js");

    // repo-meta + compression(gzip+brotli) + size-budget = 3 plugins
    expect(Array.isArray(cfg.plugins)).toBe(true);
    expect(cfg.plugins?.length).toBe(3);
  });

  it("defineHaPanelConfig derives default fileName from domain when omitted", () => {
    const panelCfg = defineHaPanelConfig({ domain: "grocery_hub" });
    const lib = panelCfg.build?.lib;
    const fn = lib && typeof lib === "object" && "fileName" in lib ? lib.fileName : undefined;
    expect(typeof fn === "function" ? fn("es", "index") : fn).toBe("grocery-hub-panel.js");

    const dashCfg = defineHaPanelConfig({ domain: "openwrt", kind: "dashboard" });
    expect(dashCfg.build?.outDir).toBe("../custom_components/openwrt/static/dashboard");
    const dLib = dashCfg.build?.lib;
    const dFn = dLib && typeof dLib === "object" && "fileName" in dLib ? dLib.fileName : undefined;
    expect(typeof dFn === "function" ? dFn("es", "index") : dFn).toBe("openwrt.js");
  });

  it("defineAddonConfig configures React + Tailwind with relative base", () => {
    const cfg = defineAddonConfig({ proxy: { "/api": "http://localhost:8099" } });
    expect(cfg.base).toBe("./");
    expect(cfg.build?.outDir).toBe("dist");
    expect(cfg.server?.proxy).toEqual({ "/api": "http://localhost:8099" });
    expect(Array.isArray(cfg.plugins) && cfg.plugins.length).toBeGreaterThanOrEqual(2);
  });

  it("defineFaserfVitest defaults to happy-dom", () => {
    const cfg = defineFaserfVitest();
    expect(cfg.test?.environment).toBe("happy-dom");
    expect(Array.isArray(cfg.plugins) && cfg.plugins.length).toBe(1);
  });

  it("parseBudgetArg parses file, maxKb, and optional label", () => {
    expect(parseBudgetArg("../static/panel.js=95:panel")).toEqual({
      file: "../static/panel.js",
      maxKb: 95,
      label: "panel",
    });
  });

  it("defineHaPwaConfig configures base, publicDir, and pwa bundle name", () => {
    const cfg = defineHaPwaConfig({ domain: "finance_hub" });
    expect(cfg.base).toBe("/api/finance_hub/static/pwa/");
    expect(cfg.publicDir).toBe("pwa/public");
    expect(cfg.build?.outDir).toBe("../custom_components/finance_hub/static/pwa");
  });
});
