import { describe, expect, it } from "vitest";
import {
  extractFlowValues,
  haFintechStyles,
  haPanelShellStyles,
  renderBriefingStrip,
  renderGreetingHeader,
  resolveInitialPanelRoute,
  syncPanelUrl,
  HaPanelBase,
  type HaPanelTabDef,
} from "./ha-ui/index";

describe("resolveInitialPanelRoute", () => {
  it("redirects directly to settings when config_entry query param is present", () => {
    const res = resolveInitialPanelRoute({ startTab: "overview" }, "?config_entry=abc123");
    expect(res).toEqual({ tab: "system", sysTab: "config", entryId: "abc123" });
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

describe("extractFlowValues", () => {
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

  it("includes mobile topbar overflow guards and universal fintech primitives", () => {
    const shellCss = haPanelShellStyles.cssText;
    expect(shellCss).toContain("max-width: 519px");
    expect(shellCss).toContain(".ha-topbar-left");
    expect(shellCss).toContain("overflow: hidden");
    expect(shellCss).toContain("flex: 0 0 auto");

    const finCss = haFintechStyles.cssText;
    expect(finCss).toContain(".ha-seg-group");
    expect(finCss).toContain(".ha-status-pill");
    expect(finCss).toContain(".ha-briefing-strip");
    expect(finCss).toContain(".ha-brand-badge");
    expect(finCss).toContain(".ha-disclosure");

    const greeting = renderGreetingHeader({
      greeting: "Good day, Alex",
      subtitle: "Healthy trend",
      statusPill: { label: "Cached", tone: "warn" },
    });
    expect(greeting).toBeTruthy();
    const strip = renderBriefingStrip([{ id: "b1", tone: "pos", text: "Runway solid" }]);
    expect(strip).toBeTruthy();
  });
});
