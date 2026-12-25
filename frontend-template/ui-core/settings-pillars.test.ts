import { describe, expect, it } from "vitest";
import {
  DEFAULT_SOUNDSCAPE_CONFIG,
  IN_APP_SETTINGS_MODULES,
  SOUNDSCAPE_PROFILES,
  WEB_PWA_SETTINGS_PILLARS,
  getSettingsPillarsForPlatform,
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
});
