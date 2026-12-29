import { describe, expect, it } from "vitest";
import {
  DEFAULT_SOUNDSCAPE_CONFIG,
  IN_APP_SETTINGS_MODULES,
  SOUNDSCAPE_PROFILES,
  UNIFIED_WEB_SETTINGS_GROUPS,
  WEB_PWA_SETTINGS_PILLARS,
  classifyLegacySectionId,
  getSettingsPillarsForPlatform,
  getUnifiedSettingsGroupsForPlatform,
} from "./src/settings-pillars";

describe("settings-pillars", () => {
  it("omits OS Settings on web_pwa and exposes 4 pillars", () => {
    expect(WEB_PWA_SETTINGS_PILLARS.map((p) => p.id)).toEqual([
      "launcher_settings",
      "in_app_settings",
      "updates",
      "about",
    ]);
    expect(WEB_PWA_SETTINGS_PILLARS[2].defaultHiddenInLauncher).toBe(true);
  });

  it("returns 5 pillars with platform-specific OS labels", () => {
    const tv = getSettingsPillarsForPlatform("android_tv");
    const phone = getSettingsPillarsForPlatform("android_phone");
    const win = getSettingsPillarsForPlatform("windows_desktop");
    expect(tv).toHaveLength(5);
    expect(tv[0].label).toBe("Android Settings");
    expect(phone[0].label).toBe("Android Settings");
    expect(win).toHaveLength(5);
    expect(win[0].label).toBe("Windows Settings");
  });

  it("keeps canonical 8 modules and strict opt-in soundscape defaults", () => {
    expect(IN_APP_SETTINGS_MODULES).toHaveLength(8);
    expect(SOUNDSCAPE_PROFILES).toHaveLength(3);
    expect(DEFAULT_SOUNDSCAPE_CONFIG).toEqual({
      enabled: false,
      profile: "warm_felt_marimba",
      volumePct: 65,
    });
  });

  it("emits 5 unified groups on web_pwa including badge-capable plugins_updates", () => {
    expect(UNIFIED_WEB_SETTINGS_GROUPS.map((g) => g.id)).toEqual([
      "general",
      "appearance",
      "connections",
      "plugins_updates",
      "advanced",
    ]);
    const pluginsGroup = UNIFIED_WEB_SETTINGS_GROUPS.find((g) => g.id === "plugins_updates");
    expect(pluginsGroup?.label).toBe("Plugins & Updates");
    expect(pluginsGroup?.iconKey).toBe("plugins_updates");
    expect(pluginsGroup?.order).toBe(4);
    expect(pluginsGroup?.supportsBadge).toBe(true);
    expect(UNIFIED_WEB_SETTINGS_GROUPS[4].order).toBe(5);

    const tvGroups = getUnifiedSettingsGroupsForPlatform("android_tv");
    expect(tvGroups.map((g) => g.id)).toEqual([
      "os_settings",
      "general",
      "appearance",
      "connections",
      "plugins_updates",
      "advanced",
    ]);
  });

  it("maps legacy plugin and update section ids to plugins_updates", () => {
    for (const legacy of ["plugins", "updates", "store_plugins", "plugins_extensions", "plugins_updates"]) {
      expect(classifyLegacySectionId(legacy)).toBe("plugins_updates");
    }
    expect(classifyLegacySectionId("about")).toBe("advanced");
    expect(classifyLegacySectionId("media_hub")).toBe("connections");
  });
});
