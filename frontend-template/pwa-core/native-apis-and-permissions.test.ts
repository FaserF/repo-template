import { describe, expect, it, vi } from "vitest";
import {
  ALL_CAPABILITY_IDS,
  PermissionsManager,
  ShortcutRegistry,
  WakeLockManager,
  base64UrlToBuffer,
  bufferToBase64Url,
  faserfPwa,
  formatShortcutKeycaps,
  handleBackgroundSyncEvent,
  inspectCapability,
  matchesShortcutEvent,
  parseIncomingShareParams,
  setAppBadgeCount,
  vibrateHaptic,
} from "./src/index";

describe("pwa-core native APIs & permissions hub", () => {
  it("inspects all capability IDs without throwing in jsdom", async () => {
    const mgr = new PermissionsManager();
    const snap = await mgr.inspectAll();
    expect(Object.keys(snap.capabilities).sort()).toEqual([...ALL_CAPABILITY_IDS].sort());
    const single = await inspectCapability("screen-wake-lock");
    expect(single.id).toBe("screen-wake-lock");
    expect(["supported", "unsupported"]).toContain(single.state);
  });

  it("ref-counts WakeLockManager safely", async () => {
    const release = vi.fn(async () => undefined);
    const request = vi.fn(async () => ({ released: false, release }));
    Object.defineProperty(navigator, "wakeLock", { value: { request }, configurable: true });
    const wl = new WakeLockManager();
    expect(await wl.acquire("cinema")).toBe(true);
    expect(await wl.acquire("cast")).toBe(true);
    expect(request).toHaveBeenCalledTimes(1);
    await wl.release("cinema");
    expect(release).not.toHaveBeenCalled();
    await wl.release("cast");
    expect(release).toHaveBeenCalledTimes(1);
  });

  it("parses share params and handles app badge / haptics gracefully", async () => {
    expect(parseIncomingShareParams("?share_title=Hello&share_url=https://example.com")).toEqual({
      title: "Hello",
      text: undefined,
      url: "https://example.com",
    });
    expect(parseIncomingShareParams("?foo=bar")).toBeNull();

    const setAppBadge = vi.fn(async () => undefined);
    const clearAppBadge = vi.fn(async () => undefined);
    Object.defineProperty(navigator, "setAppBadge", { value: setAppBadge, configurable: true });
    Object.defineProperty(navigator, "clearAppBadge", { value: clearAppBadge, configurable: true });
    expect(await setAppBadgeCount(5)).toBe(true);
    expect(setAppBadge).toHaveBeenCalledWith(5);
    expect(await setAppBadgeCount(0)).toBe(true);
    expect(clearAppBadge).toHaveBeenCalledTimes(1);
    expect(typeof vibrateHaptic(10)).toBe("boolean");
  });

  it("round-trips WebAuthn base64url buffers", () => {
    const input = new Uint8Array([1, 2, 3, 250, 251, 252]).buffer;
    const enc = bufferToBase64Url(input);
    expect(enc).not.toMatch(/[+/=]/);
    const dec = new Uint8Array(base64UrlToBuffer(enc));
    expect(Array.from(dec)).toEqual([1, 2, 3, 250, 251, 252]);
  });

  it("formats and matches keyboard shortcuts", () => {
    expect(formatShortcutKeycaps("ctrl+alt+space")).toEqual(["Ctrl", "Alt", "Space"]);
    expect(matchesShortcutEvent({ key: "k", ctrlKey: true, altKey: false, shiftKey: false, metaKey: false }, "Ctrl+K")).toBe(true);
    expect(matchesShortcutEvent({ key: "?", ctrlKey: false, altKey: false, shiftKey: true, metaKey: false }, "?")).toBe(true);

    const reg = new ShortcutRegistry();
    reg.register({ id: "cmd", category: "Global", label: "Command Palette", combo: "Ctrl+K" });
    expect(reg.search("palette")).toHaveLength(1);
    expect(reg.grouped().Global).toHaveLength(1);
  });

  it("emits extended manifest options & background sync broadcast", async () => {
    const cfg = faserfPwa({
      name: "Test Hub",
      shareTarget: { action: "./#share", params: { title: "share_title", url: "share_url" } },
      protocolHandlers: [{ protocol: "web+test", url: "./#link=%s" }],
      categories: ["utilities"],
    });
    expect(cfg.manifest.launch_handler).toEqual({ client_mode: "focus-existing" });
    expect(cfg.manifest.share_target?.action).toBe("./#share");
    expect(cfg.manifest.protocol_handlers).toHaveLength(1);

    const posted: unknown[] = [];
    await handleBackgroundSyncEvent(
      {
        location: { origin: "https://example.com" },
        registration: { scope: "https://example.com/", showNotification: async () => undefined },
        clients: { matchAll: async () => [{ url: "https://example.com/", postMessage: (m) => posted.push(m) }] },
        addEventListener: () => undefined,
      },
      "offline-queue",
      "FASERF_SYNC_FLUSH",
    );
    expect(posted).toEqual([{ type: "FASERF_SYNC_FLUSH", tag: "offline-queue" }]);
  });
});
