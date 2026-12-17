import { describe, expect, it } from "vitest";
import { resolveInitialPanelRoute } from "./ha-panel-shell.ts";
import { extractFlowValues } from "./ha-ui/config-view";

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
