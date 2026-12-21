import { describe, expect, it } from "vitest";
import { createMockHass, type DemoFixture } from "./ha-ui/index";
import { createMockFetch } from "./addon-ui/mock-fetch";

const SAMPLE_FIXTURE: DemoFixture = {
  schema_version: 1,
  domain: "boulderwelt",
  integration_name: "Boulderwelt",
  devices: [{ id: "dev_1", name: "Boulderwelt München Ost", manufacturer: "Boulderwelt" }],
  entities: [
    { entity_id: "sensor.boulderwelt_occupancy", platform: "boulderwelt", device_id: "dev_1" },
    { entity_id: "switch.boulderwelt_alerts", platform: "boulderwelt", device_id: "dev_1" },
    { entity_id: "button.boulderwelt_refresh", platform: "boulderwelt", device_id: "dev_1" },
  ],
  states: {
    "sensor.boulderwelt_occupancy": {
      entity_id: "sensor.boulderwelt_occupancy",
      state: "42",
      attributes: { friendly_name: "Auslastung", unit_of_measurement: "%" },
    },
    "switch.boulderwelt_alerts": {
      entity_id: "switch.boulderwelt_alerts",
      state: "off",
      attributes: { friendly_name: "Warnungen" },
    },
    "button.boulderwelt_refresh": {
      entity_id: "button.boulderwelt_refresh",
      state: "unknown",
      attributes: { friendly_name: "Aktualisieren" },
    },
  },
  options_flow: {
    flow_id: "bw_flow_1",
    type: "form",
    step_id: "init",
    data_schema: [
      { name: "scan_interval", type: "integer", default: 15 },
    ],
  },
  ws_responses: {
    "boulderwelt/summary": { status: "ok", peak: 68 },
  },
  scenarios: {
    crowded: {
      label: "Crowded Evening",
      states: {
        "sensor.boulderwelt_occupancy": { state: "92", attributes: { friendly_name: "Auslastung" } },
      },
    },
  },
};

describe("createMockHass", () => {
  it("serves registries, custom WS routes, options flow, and mutates state on callService", async () => {
    const ctrl = createMockHass(SAMPLE_FIXTURE);
    const { hass } = ctrl;

    const ents = await hass.callWS<unknown[]>({ type: "config/entity_registry/list" });
    expect(ents).toHaveLength(3);

    const summary = await hass.callWS<{ status: string; peak: number }>({ type: "boulderwelt/summary" });
    expect(summary).toEqual({ status: "ok", peak: 68 });

    await hass.callService("switch", "toggle", { entity_id: "switch.boulderwelt_alerts" });
    expect(hass.states["switch.boulderwelt_alerts"].state).toBe("on");

    await hass.callService("button", "press", { entity_id: "button.boulderwelt_refresh" });
    expect(hass.states["button.boulderwelt_refresh"].state).not.toBe("unknown");

    const flow = await hass.callApi<{ flow_id: string }>("POST", "config/config_entries/options/flow", {
      handler: "boulderwelt_demo_entry",
    });
    expect(flow.flow_id).toBe("bw_flow_1");

    const saved = await hass.callApi<{ type: string }>(
      "POST",
      "config/config_entries/options/flow/bw_flow_1",
      { scan_interval: 5 },
    );
    expect(saved.type).toBe("create_entry");

    expect(ctrl.applyScenario("crowded")).toBe(true);
    expect(hass.states["sensor.boulderwelt_occupancy"].state).toBe("92");

    ctrl.reset();
    expect(hass.states["sensor.boulderwelt_occupancy"].state).toBe("42");
    expect(hass.states["switch.boulderwelt_alerts"].state).toBe("off");
    expect(ctrl.getActivityLog().length).toBeGreaterThan(0);
  });
});

describe("createMockFetch", () => {
  it("serves mocked HTTP routes, persists POST mutations, and resets cleanly", async () => {
    const ctrl = createMockFetch({
      http_routes: {
        "/api/status": { running: true, queries: 1200 },
        "POST /api/rules": [{ id: 1, domain: "ads.example.com" }],
      },
    });

    const r1 = await ctrl.fetch("/api/status");
    expect(r1.status).toBe(200);
    expect(await r1.json()).toEqual({ running: true, queries: 1200 });

    const r2 = await ctrl.fetch("/api/rules", {
      method: "POST",
      body: JSON.stringify({ id: 2, domain: "track.example.com" }),
    });
    expect(r2.status).toBe(200);
    expect(await r2.json()).toHaveLength(2);

    ctrl.reset();
    expect(ctrl.getLog()).toHaveLength(0);
  });
});
