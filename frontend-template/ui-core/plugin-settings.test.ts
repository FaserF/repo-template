import { describe, expect, it } from "vitest";
import {
  PLUGIN_MOUNT_RULES,
  enforcePluginMountPolicy,
  mergePluginSettingsIntoGroups,
  namespacePluginSettingId,
  schemaOptionsToPluginSettingsEntries,
  type PluginSettingsContribution,
} from "./src/plugin-settings";
import { UNIFIED_WEB_SETTINGS_GROUPS } from "./src/settings-pillars";

describe("plugin-settings", () => {
  it("namespaces plugin setting ids idempotently", () => {
    expect(namespacePluginSettingId("My Plugin!", "api_key")).toBe("plugin:my-plugin:api_key");
    expect(namespacePluginSettingId("my-plugin", "plugin:my-plugin:api_key")).toBe(
      "plugin:my-plugin:api_key",
    );
  });

  it("blocks os_settings for community plugins and clamps order >= 100", () => {
    const raw: PluginSettingsContribution = {
      slug: "weather",
      displayName: "Weather",
      placement: { targetGroup: "os_settings", order: 10, mountMode: "group_section" },
      entries: [{ id: "unit", kind: "single_choice", label: "Unit" }],
    };
    const res = enforcePluginMountPolicy(raw);
    expect(PLUGIN_MOUNT_RULES.forbiddenGroups).toContain("os_settings");
    expect(res.allowed).toBe(false);
    expect(res.isCommunityPlugin).toBe(true);
    expect(res.targetGroup).toBe("connections");
    expect(res.order).toBe(100);
    expect(res.contribution.placement.targetGroup).toBe("connections");
    expect(res.contribution.placement.order).toBe(100);
    expect(res.contribution.entries[0].id).toBe("plugin:weather:unit");
    expect(res.blockedReasons).toHaveLength(2);
  });

  it("preserves order and os_settings for explicit first-party plugins while still namespacing", () => {
    const raw: PluginSettingsContribution = {
      slug: "core-system",
      isCommunityPlugin: false,
      placement: { targetGroup: "os_settings", order: 5 },
      entries: [{ id: "debug", kind: "toggle", label: "Debug" }],
    };
    const res = enforcePluginMountPolicy(raw);
    expect(res.allowed).toBe(true);
    expect(res.isCommunityPlugin).toBe(false);
    expect(res.targetGroup).toBe("os_settings");
    expect(res.order).toBe(5);
    expect(res.contribution.entries[0].id).toBe("plugin:core-system:debug");
  });

  it("merges contributions into canonical groups ordered by order then slug", () => {
    const contributions: PluginSettingsContribution[] = [
      {
        slug: "zeta",
        placement: { targetGroup: "plugins_updates", order: 150 },
        entries: [],
      },
      {
        slug: "alpha",
        placement: { targetGroup: "plugins_updates", order: 150 },
        entries: [],
      },
      {
        slug: "early",
        placement: { targetGroup: "plugins_updates", order: 10 },
        entries: [],
      },
    ];
    const merged = mergePluginSettingsIntoGroups(UNIFIED_WEB_SETTINGS_GROUPS, contributions);
    const pluginsGroup = merged.find((g) => g.id === "plugins_updates");
    expect(pluginsGroup?.pluginContributions.map((c) => c.slug)).toEqual([
      "early",
      "alpha",
      "zeta",
    ]);
  });

  it("converts HA-style config.yaml schemas into typed plugin settings entries", () => {
    const entries = schemaOptionsToPluginSettingsEntries(
      {
        enabled: "bool",
        mode: "list(auto|dark|light)",
        volume: "int(0,100)",
        gain: "float(0.0,1.0)?",
        endpoint: "str",
        api_token: "password",
        tags: "[str]",
      },
      { enabled: true, mode: "dark", volume: 65, endpoint: "https://example.invalid", tags: ["tv"] },
      { api_token: "redacted-placeholder" },
    );
    const byId = Object.fromEntries(entries.map((e) => [e.id, e]));
    expect(byId.enabled.kind).toBe("toggle");
    expect(byId.enabled.required).toBe(true);
    expect(byId.mode.kind).toBe("single_choice");
    expect(byId.mode.options?.map((o) => o.value)).toEqual(["auto", "dark", "light"]);
    expect(byId.volume).toMatchObject({ kind: "slider", min: 0, max: 100, step: 1, value: 65 });
    expect(byId.gain).toMatchObject({ kind: "slider", min: 0, max: 1, step: 0.1, required: false });
    expect(byId.endpoint.kind).toBe("text_input");
    expect(byId.api_token).toMatchObject({ kind: "secret_input", secret: true, value: "redacted-placeholder" });
    expect(byId.tags.kind).toBe("list_input");
  });

  it("supports action and status_pill entry kinds in policy enforcement", () => {
    const res = enforcePluginMountPolicy({
      slug: "media-sync",
      placement: { targetGroup: "connections", order: 120 },
      entries: [
        { id: "run_sync", kind: "action", label: "Sync Now", actionId: "sync" },
        { id: "health", kind: "status_pill", label: "Status", value: "Healthy", statusTone: "ok" },
      ],
    });
    expect(res.allowed).toBe(true);
    expect(res.contribution.entries.map((e) => [e.id, e.kind])).toEqual([
      ["plugin:media-sync:run_sync", "action"],
      ["plugin:media-sync:health", "status_pill"],
    ]);
  });
});
