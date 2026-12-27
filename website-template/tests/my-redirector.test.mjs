import assert from "node:assert/strict";
import { describe, it } from "node:test";
import { buildMyBadgeMarkdown, buildMyRedirectTargets } from "../src/lib/myRedirector.ts";

describe("unified myRedirector", () => {
  const haBase = {
    storeMode: "ha-ecosystem",
    basePrefix: "/hassio-addons",
    siteUrl: "https://faserf.github.io/hassio-addons",
    siteTitle: "FaserF Home Assistant Store",
    appScheme: "homeassistant",
    androidPkg: "io.homeassistant.companion.android",
    pwaProtocol: "web+ha",
    addonRepoUrl: "https://github.com/FaserF/hassio-addons",
    edgeRepoUrl: "https://github.com/FaserF/hassio-addons#edge",
    haOwner: "FaserF",
    instanceUrl: "https://ha.example.invalid:8123",
  };

  it("builds supervisor_addon targets with official, /_my_redirect/, and Companion App URIs", () => {
    const t = buildMyRedirectTargets({
      ...haBase,
      redirect: "addon",
      params: { slug: "aegisbot" },
      catalogItem: { slug: "aegisbot", name: "AegisBot", repo_name: "AegisBot", supervisor_addon_slug: "c1e285b7_aegisbot", stage: "stable" },
    });
    assert.match(t.nativeUrl, /^https:\/\/my\.home-assistant\.io\/redirect\/supervisor_addon\/\?addon=c1e285b7_aegisbot/);
    assert.match(t.pwaUrl, /^https:\/\/ha\.example\.invalid:8123\/_my_redirect\/supervisor_addon\?addon=c1e285b7_aegisbot/);
    assert.match(t.intentUrl, /^homeassistant:\/\/navigate\/_my_redirect\/supervisor_addon\?addon=c1e285b7_aegisbot/);
    assert.equal(t.webStoreFallback, "/hassio-addons/store/aegisbot/");
  });

  it("builds hacs_repository, config_flow_start, ha_integration, and developer_services targets", () => {
    const hacs = buildMyRedirectTargets({
      ...haBase,
      redirect: "integration",
      params: { slug: "hass-valetudo" },
      catalogItem: { slug: "hass-valetudo", name: "Valetudo", repo_name: "hass-valetudo", domain: "valetudo" },
    });
    assert.match(hacs.nativeUrl, /hacs_repository\/\?owner=FaserF&repository=hass-valetudo&category=integration/);
    assert.match(hacs.protoUrl, /config_flow_start\/\?domain=valetudo/);

    const cf = buildMyRedirectTargets({ ...haBase, redirect: "config_flow_start", params: { domain: "openwrt" } });
    assert.equal(cf.nativeUrl, "https://my.home-assistant.io/redirect/config_flow_start/?domain=openwrt");
    assert.equal(cf.pwaUrl, "https://ha.example.invalid:8123/_my_redirect/config_flow_start?domain=openwrt");

    const info = buildMyRedirectTargets({ ...haBase, redirect: "ha_integration", params: { domain: "openwrt" } });
    assert.equal(info.nativeUrl, "https://my.home-assistant.io/redirect/integration/?domain=openwrt");

    const svc = buildMyRedirectTargets({ ...haBase, redirect: "developer_services", params: { service: "openwrt.reboot" } });
    assert.equal(svc.nativeUrl, "https://my.home-assistant.io/redirect/developer_services/?service=openwrt.reboot");
  });

  it("preserves launcher-plugins targets identically", () => {
    const t = buildMyRedirectTargets({
      storeMode: "launcher-plugins",
      redirect: "plugin",
      params: { slug: "media-hub" },
      basePrefix: "/smarthome-launcher",
      siteUrl: "https://faserf.github.io/smarthome-launcher",
      siteTitle: "Smart Home Launcher",
      appScheme: "faserf-app",
      androidPkg: "de.fabiseitz.launcher",
      pwaProtocol: "web+smarthome",
      addonRepoUrl: "",
      instanceUrl: "https://hub.example.invalid",
    });
    assert.equal(t.nativeUrl, "faserf-app://store/plugin/media-hub");
    assert.equal(t.pwaUrl, "https://hub.example.invalid/#plugins?plugin=media-hub");
    assert.equal(t.protoUrl, "web+smarthome://store/plugin/media-hub");
    assert.match(t.intentUrl, /^intent:\/\/store\/plugin\/media-hub#Intent;scheme=faserf-app;package=de\.fabiseitz\.launcher;/);
  });

  it("generates mode-aware markdown badges", () => {
    const ha = buildMyBadgeMarkdown({
      siteUrl: haBase.siteUrl,
      siteTitle: haBase.siteTitle,
      redirectType: "config_flow_start",
      value: "openwrt",
      isHaMode: true,
    });
    assert.equal(ha.url, "https://faserf.github.io/hassio-addons/my/?redirect=config_flow_start&domain=openwrt");
    assert.match(ha.badge, /Open in Home Assistant/);
  });
});
