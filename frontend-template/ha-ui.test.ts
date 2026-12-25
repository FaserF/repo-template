import { describe, expect, it } from "vitest";
import {
  buildHaIntegrationUrl,
  buildPanelDeepLink,
  extractFlowValues,
  isFlowDirty,
  resolveFlowAbortReason,
  resolveFlowError,
  resolveFlowStepMeta,
  resolveInitialPanelRoute,
  resolveMenuOptionMeta,
  renderDisclosure,
  renderEntityBadge,
  renderGlassModal,
  renderInfoPopover,
  syncPanelUrl,
  HaPanelBase,
  type HaPanelTabDef,
} from "./ha-ui/index";

describe("resolveInitialPanelRoute", () => {
  it("redirects directly to settings when config_entry query param is present", () => {
    const res = resolveInitialPanelRoute({ startTab: "overview" }, "?config_entry=abc123");
    expect(res).toEqual({ tab: "system", sysTab: "config", entryId: "abc123" });
  });

  it("redirects directly to settings when hash contains config_entry", () => {
    const res = resolveInitialPanelRoute({ startTab: "overview" }, "", "/my-panel", "#config_entry=xyz789");
    expect(res).toEqual({ tab: "system", sysTab: "config", entryId: "xyz789" });
  });

  it("supports step query param and bare #about hash", () => {
    expect(resolveInitialPanelRoute({ startTab: "overview" }, "?tab=settings&step=advanced")).toEqual({
      tab: "system",
      sysTab: "config",
      entryId: undefined,
      stepId: "advanced",
    });
    expect(resolveInitialPanelRoute({ startTab: "overview" }, "", "/my-panel", "#about")).toEqual({
      tab: "system",
      sysTab: "about",
      aboutSubTab: undefined,
      readmeSectionId: undefined,
    });
  });

  it("redirects directly to settings when tab=settings or tab=config", () => {
    expect(resolveInitialPanelRoute({ startTab: "overview" }, "?tab=settings")).toEqual({
      tab: "system",
      sysTab: "config",
      entryId: undefined,
    });
    expect(resolveInitialPanelRoute({ startTab: "overview" }, "?view=config")).toEqual({
      tab: "system",
      sysTab: "config",
      entryId: undefined,
    });
  });

  it("respects disabled overview_mode by falling back to custom subpage", () => {
    expect(
      resolveInitialPanelRoute({ overviewMode: "disabled", customSubpage: { enabled: true } }, ""),
    ).toEqual({ tab: "custom", sysTab: "config" });
  });
});

describe("deep link builders", () => {
  it("builds canonical HA integration and panel deep links", () => {
    expect(buildHaIntegrationUrl("db_infoscreen")).toBe("/config/integrations/integration/db_infoscreen");
    expect(buildHaIntegrationUrl("db_infoscreen", "entry 1")).toBe(
      "/config/integrations/integration/db_infoscreen#config_entry=entry%201",
    );
    expect(
      buildPanelDeepLink("openwrt", { tab: "system", sysTab: "config", entryId: "abc", stepId: "wifi" }),
    ).toBe("/openwrt?tab=settings&config_entry=abc&step=wifi");
    expect(
      buildPanelDeepLink("/openwrt/", { tab: "system", sysTab: "about", aboutSubTab: "readme", readmeSectionId: "setup" }),
    ).toBe("/openwrt?tab=about&sub=readme&section=setup");
  });
});

describe("extractFlowValues & isFlowDirty", () => {
  it("extracts suggested_value, defaults, booleans, and multi-select arrays", () => {
    const vals = extractFlowValues({
      flow_id: "f1",
      type: "form",
      data_schema: [
        { name: "interval", type: "integer", default: 30, description: { suggested_value: 60 } },
        { name: "enabled", type: "boolean" },
        { name: "tags", type: "select", selector: { select: { multiple: true, options: ["a", "b"] } } },
      ],
    });
    expect(vals).toEqual({ interval: 60, enabled: false, tags: [] });
    expect(isFlowDirty(vals, { ...vals })).toBe(false);
    expect(isFlowDirty(vals, { ...vals, interval: 90 })).toBe(true);
    expect(isFlowDirty(vals, { ...vals, tags: ["a"] })).toBe(true);
  });
});

describe("config flow translation resolvers", () => {
  const translations = {
    "component.demo.options.step.init.title": "General Options",
    "component.demo.options.step.init.menu_options.network": "Network Settings",
    "component.demo.options.step.init.menu_option_descriptions.network": "Configure host & port",
    "component.demo.config.error.bad_token": "Token rejected by server",
    "component.demo.options.abort.unsupported": "Not supported on this device",
  };

  it("resolves step titles, menu options, errors, and abort reasons with config fallback", () => {
    expect(resolveFlowStepMeta("demo", "init", translations).title).toBe("General Options");
    expect(resolveMenuOptionMeta("demo", "init", "network", "Network", translations)).toEqual({
      label: "Network Settings",
      description: "Configure host & port",
    });
    expect(resolveFlowError("demo", "bad_token", translations, "en")).toBe("Token rejected by server");
    expect(resolveFlowError("demo", "cannot_connect", {}, "de")).toBe("Verbindung fehlgeschlagen.");
    expect(resolveFlowAbortReason("demo", "unsupported", translations, "en")).toBe(
      "Not supported on this device",
    );
    expect(resolveFlowAbortReason("demo", "already_configured", {}, "de")).toBe(
      "Dieser Dienst ist bereits eingerichtet.",
    );
  });
});

describe("HaPanelBase domain tabs", () => {
  it("exports HaPanelBase and HaPanelTabDef and syncs custom domain tab URLs", () => {
    expect(typeof HaPanelBase).toBe("function");
    const tab: HaPanelTabDef<"clients"> = {
      id: "clients",
      label: "Clients",
      icon: null as never,
      render: () => null as never,
    };
    expect(tab.id).toBe("clients");
    syncPanelUrl({ tab: "clients" });
    if (typeof window !== "undefined") {
      expect(window.location.search).toContain("tab=clients");
    }
  });

  it("exports v10.2 renderDisclosure, renderEntityBadge, renderInfoPopover, and renderGlassModal", () => {
    expect(renderDisclosure({ summary: "Details", badge: 3, content: "ok" as never })).toBeTruthy();
    expect(renderEntityBadge({ label: "Trade Republic" })).toBeTruthy();
    expect(renderInfoPopover({ id: "t1", label: "Info", content: "Help", open: true, onToggle: () => {} })).toBeTruthy();
    expect(renderGlassModal({ open: true, title: "Modal", onClose: () => {}, body: "hi" as never })).toBeTruthy();
  });
});
