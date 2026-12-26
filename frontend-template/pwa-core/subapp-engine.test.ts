import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { describe, expect, it, vi } from "vitest";
import {
  ALL_SUBAPP_SPECS,
  PLUGIN_SUBAPP_APPS,
  VIRTUAL_SUBAPP_APPS,
  buildSubAppManifest,
  buildSubAppOriginUrl,
  findSubAppById,
  findSubAppBySlug,
  handlePushEvent,
  resolveSubAppContext,
  type SwLike,
} from "./src/index";

describe("subapp-catalog parity with contracts/virtual-subapps.v1.json", () => {
  it("matches contract 1:1 for all 25 virtual apps and 3 plugin sub-apps", () => {
    const raw = readFileSync(
      resolve(__dirname, "../../contracts/virtual-subapps.v1.json"),
      "utf-8",
    );
    const contract = JSON.parse(raw) as {
      apps: Array<{ id: string; pwaSubdomainSlug: string; hasSystemAlias: boolean; notificationChannel: { channelId: string } }>;
      pluginSubApps: Array<{ id: string; pwaSubdomainSlug: string; hasSystemAlias: boolean }>;
    };

    expect(VIRTUAL_SUBAPP_APPS).toHaveLength(25);
    expect(PLUGIN_SUBAPP_APPS).toHaveLength(3);
    expect(ALL_SUBAPP_SPECS).toHaveLength(28);
    expect(VIRTUAL_SUBAPP_APPS.filter((a) => a.hasSystemAlias)).toHaveLength(13);

    expect(VIRTUAL_SUBAPP_APPS.map((a) => a.id)).toEqual(contract.apps.map((a) => a.id));
    expect(VIRTUAL_SUBAPP_APPS.map((a) => a.pwaSubdomainSlug)).toEqual(
      contract.apps.map((a) => a.pwaSubdomainSlug),
    );
    expect(VIRTUAL_SUBAPP_APPS.map((a) => a.notificationChannel.channelId)).toEqual(
      contract.apps.map((a) => a.notificationChannel.channelId),
    );
    expect(PLUGIN_SUBAPP_APPS.map((a) => a.id)).toEqual(contract.pluginSubApps.map((a) => a.id));
    expect(findSubAppBySlug("webapps")?.id).toBe("pwa_host");
    expect(findSubAppBySlug("messages")?.id).toBe("messaging_hub");
    expect(findSubAppById("music")?.notificationChannel.supportsLiveUpdates).toBe(true);
    expect(findSubAppById("chats")?.notificationChannel.supportsBubbles).toBe(true);
  });
});

describe("subdomain-resolver", () => {
  it("resolves wildcard baseDomain subdomains", () => {
    const ctx = resolveSubAppContext({
      hostname: "music.example.com",
      pathname: "/",
      baseDomain: "example.com",
    });
    expect(ctx.isSubApp).toBe(true);
    expect(ctx.mode).toBe("standalone-subapp");
    expect(ctx.subApp?.id).toBe("music");
    expect(ctx.launcherOrigin).toBe("https://example.com");
  });

  it("resolves explicit domain overrides", () => {
    const ctx = resolveSubAppContext({
      hostname: "ai.example.com",
      pathname: "/",
      subappDomains: { hermes: "ai.example.com" },
    });
    expect(ctx.isSubApp).toBe(true);
    expect(ctx.subApp?.id).toBe("hermes");
  });

  it("preserves Home Assistant Ingress paths as launcher-hub", () => {
    const ctx = resolveSubAppContext({
      hostname: "music.example.com",
      pathname: "/api/hassio_ingress/abc123/",
      baseDomain: "example.com",
    });
    expect(ctx.isSubApp).toBe(false);
    expect(ctx.isHaIngress).toBe(true);
    expect(ctx.mode).toBe("launcher-hub");
  });

  it("builds sub-app origin URLs cleanly", () => {
    expect(buildSubAppOriginUrl("music", "example.com")).toBe("https://music.example.com");
    expect(buildSubAppOriginUrl("hermes", "example.com", { hermes: "bot.example.com" })).toBe(
      "https://bot.example.com",
    );
    expect(buildSubAppOriginUrl("music", "")).toBeNull();
  });
});

describe("subapp-manifest & scoped web push", () => {
  it("builds a valid standalone Sub-App manifest with share target for Media", () => {
    const media = findSubAppById("media")!;
    const manifest = buildSubAppManifest(media);
    expect(manifest.id).toBe("faserf-subapp-media");
    expect(manifest.display).toBe("standalone");
    expect(manifest.display_override).toContain("window-controls-overlay");
    expect(manifest.launch_handler.client_mode).toBe("focus-existing");
    expect(manifest.theme_color).toBe(media.accentColorHex);
    expect(manifest.share_target).toBeDefined();
    expect(manifest.shortcuts.length).toBeGreaterThan(0);
  });

  it("scopes web push notification tag and filters mismatched subAppId", async () => {
    const showNotification = vi.fn().mockResolvedValue(undefined);
    const setAppBadge = vi.fn().mockResolvedValue(undefined);
    const sw: SwLike = {
      location: { origin: "https://music.example.com" },
      navigator: { setAppBadge },
      registration: { scope: "https://music.example.com/", showNotification },
      clients: { matchAll: vi.fn().mockResolvedValue([]) },
      addEventListener: vi.fn(),
    };

    await handlePushEvent(
      sw,
      {
        data: { json: () => ({ id: "track1", title: "Now Playing", body: "Artist", subAppId: "music", badgeCount: 2 }) },
        waitUntil: vi.fn(),
      },
      { subAppId: "music" },
    );
    expect(showNotification).toHaveBeenCalledTimes(1);
    expect(showNotification.mock.calls[0][1]?.tag).toBe("vapp:music:track1");
    expect(setAppBadge).toHaveBeenCalledWith(2);

    // Mismatched subAppId is ignored when SW is scoped to "music"
    await handlePushEvent(
      sw,
      {
        data: { json: () => ({ id: "msg1", title: "Chat", body: "Hi", subAppId: "messaging_hub" }) },
        waitUntil: vi.fn(),
      },
      { subAppId: "music" },
    );
    expect(showNotification).toHaveBeenCalledTimes(1);
  });
});
