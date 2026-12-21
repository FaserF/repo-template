import { describe, expect, it } from "vitest";
import { createMockHass, resolveInitialPanelRoute, type DemoFixture } from "@faserf/ha-ui";
import demoData from "../../../tests/fixtures/demo-data.json";

describe("__DOMAIN__ panel with shared demo-data.json", () => {
  it("resolves initial panel route", () => {
    expect(resolveInitialPanelRoute({ startTab: "overview" }, "")).toEqual({
      tab: "overview",
      sysTab: "config",
    });
  });

  it("serves shared demo fixture entities and handles service mutations", async () => {
    const fixture = demoData as unknown as DemoFixture;
    const ctrl = createMockHass(fixture);
    const entities = await ctrl.hass.callWS<unknown[]>({ type: "config/entity_registry/list" });
    expect(entities.length).toBeGreaterThan(0);

    const switchId = Object.keys(ctrl.hass.states).find((id) => id.startsWith("switch."));
    if (switchId) {
      const before = ctrl.hass.states[switchId].state;
      await ctrl.hass.callService("switch", "toggle", { entity_id: switchId });
      expect(ctrl.hass.states[switchId].state).not.toBe(before);
      ctrl.reset();
      expect(ctrl.hass.states[switchId].state).toBe(before);
    }
  });
});
