import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import { runInNewContext } from "node:vm";
import { afterEach, describe, expect, it, vi } from "vitest";
import {
  DEFAULT_DENY_SEGMENTS,
  SW_NEED_REFRESH_EVENT,
  SW_OFFLINE_READY_EVENT,
  SW_SKIP_WAITING_MESSAGE,
  buildDenylist,
  faserfManifestIcons,
  faserfPwa,
  faserfPwaColors,
  joinBase,
  oklchToHex,
  pwaHeadTags,
  registerFaserfSW,
  renderPwaHeadHtml,
} from "./src/index";

class FakeEventTarget {
  private readonly listeners = new Map<string, Array<(ev: Event) => void>>();

  addEventListener(type: string, cb: (ev: Event) => void): void {
    const list = this.listeners.get(type) ?? [];
    list.push(cb);
    this.listeners.set(type, list);
  }

  removeEventListener(type: string, cb: (ev: Event) => void): void {
    const list = this.listeners.get(type) ?? [];
    this.listeners.set(
      type,
      list.filter((fn) => fn !== cb),
    );
  }

  dispatchEvent(ev: Event): boolean {
    const list = this.listeners.get(ev.type) ?? [];
    for (const cb of list) cb(ev);
    return true;
  }
}

class FakeWorker extends FakeEventTarget {
  state: ServiceWorkerState = "installing";
  postMessage = vi.fn();
}

describe("pwa-core v5", () => {
  afterEach(() => {
    vi.unstubAllGlobals();
  });

  describe("pwa-colors", () => {
    it("converts eco accents and light/dark backgrounds to valid #rrggbb hex", () => {
      for (const eco of ["ha", "jellyfin", "infra", "app"] as const) {
        const c = faserfPwaColors(eco);
        expect(c.accent).toMatch(/^#[0-9a-f]{6}$/);
        expect(c.light.themeColor).toMatch(/^#[0-9a-f]{6}$/);
        expect(c.dark.themeColor).toMatch(/^#[0-9a-f]{6}$/);
        expect(c.light.backgroundColor).not.toBe(c.dark.backgroundColor);
      }
      expect(oklchToHex({ l: 1, c: 0, h: 0 })).toBe("#ffffff");
      expect(oklchToHex({ l: 0, c: 0, h: 0 })).toBe("#000000");
    });
  });

  describe("faserfPwa preset", () => {
    it("produces relative id/scope/start_url, prompt registerType, display_override, and icon purposes", () => {
      const cfg = faserfPwa({
        name: "Demo App",
        shortName: "Demo",
        description: "Test PWA",
        eco: "ha",
        lang: "de",
        shortcuts: [{ name: "Home", url: "./" }],
        screenshots: [{ src: "shot.png", sizes: "1280x720", type: "image/png", form_factor: "wide" }],
      });

      expect(cfg.registerType).toBe("prompt");
      expect(cfg.injectRegister).toBe(false);
      expect(cfg.manifest.id).toBe("./");
      expect(cfg.manifest.scope).toBe("./");
      expect(cfg.manifest.start_url).toBe("./");
      expect(cfg.manifest.lang).toBe("de");
      expect(cfg.manifest.display_override).toEqual(["window-controls-overlay", "standalone"]);
      expect(cfg.manifest.shortcuts).toHaveLength(1);
      expect(cfg.manifest.screenshots).toHaveLength(1);
      expect(cfg.manifest.theme_color).toBe(faserfPwaColors("ha").dark.themeColor);
      expect(cfg.manifest.background_color).toBe(faserfPwaColors("ha").dark.backgroundColor);

      const purposes = new Set(cfg.manifest.icons.map((i) => i.purpose));
      expect(purposes).toEqual(new Set(["any", "maskable", "monochrome"]));
      expect(cfg.workbox.skipWaiting).toBe(false);
      expect(cfg.workbox.clientsClaim).toBe(true);
      expect(cfg.workbox.importScripts).toContain("sw-custom.js");
      expect(cfg.workbox.runtimeCaching[0]?.options.precacheFallback.fallbackURL).toBe("offline.html");
    });

    it("supports spa mode and absolute base paths", () => {
      const cfg = faserfPwa({ name: "SPA", base: "/my-app/", mode: "spa", manifestScheme: "light" });
      expect(cfg.manifest.id).toBe("/my-app/");
      expect(cfg.manifest.scope).toBe("/my-app/");
      expect(cfg.manifest.theme_color).toBe(faserfPwaColors("app").light.themeColor);
      expect(cfg.workbox.navigateFallback).toBe("index.html");
      expect(faserfManifestIcons("/my-app/")[0]?.src).toBe("/my-app/icon-192.png");
      expect(joinBase("./", "a.png")).toBe("a.png");
      expect(joinBase("/sub", "a.png")).toBe("/sub/a.png");
    });

    it("builds base-relative denylist regexes matching /api, /ws, /auth without blocking HA Ingress", () => {
      const rel = buildDenylist(DEFAULT_DENY_SEGMENTS, "./");
      const matchesRel = (p: string) => rel.some((re) => re.test(p));

      expect(matchesRel("/api/v1/health")).toBe(true);
      expect(matchesRel("/repo/api/v1/health")).toBe(true);
      expect(matchesRel("/ws")).toBe(true);
      expect(matchesRel("/repo/ws?token=1")).toBe(true);
      expect(matchesRel("/auth/login")).toBe(true);
      expect(matchesRel("/api/hassio_ingress/abc123/api/foo")).toBe(true);
      expect(matchesRel("/api/hassio_ingress/abc123/ws")).toBe(true);
      expect(matchesRel("/api/hassio_ingress/abc123/")).toBe(false);
      expect(matchesRel("/api/hassio_ingress/abc123/dashboard")).toBe(false);
      expect(matchesRel("/settings")).toBe(false);

      const abs = buildDenylist(DEFAULT_DENY_SEGMENTS, "/repo-template/");
      const matchesAbs = (p: string) => abs.some((re) => re.test(p));
      expect(matchesAbs("/repo-template/api/items")).toBe(true);
      expect(matchesAbs("/repo-template/ws")).toBe(true);
      expect(matchesAbs("/repo-template/auth")).toBe(true);
      expect(matchesAbs("/other/api/items")).toBe(false);
      expect(buildDenylist([], "./")).toEqual([]);
    });
  });

  describe("pwaHeadTags", () => {
    it("emits color-scheme, light/dark theme-color, manifest, icons, and renders valid HTML", () => {
      const tags = pwaHeadTags({ eco: "jellyfin", base: "./", appTitle: "StreamHub" });
      const html = renderPwaHeadHtml(tags);
      const colors = faserfPwaColors("jellyfin");

      expect(html).toContain('<meta name="color-scheme" content="light dark">');
      expect(html).toContain(
        `<meta name="theme-color" media="(prefers-color-scheme: light)" content="${colors.light.themeColor}">`,
      );
      expect(html).toContain(
        `<meta name="theme-color" media="(prefers-color-scheme: dark)" content="${colors.dark.themeColor}">`,
      );
      expect(html).toContain('<link rel="manifest" href="manifest.webmanifest">');
      expect(html).toContain('<link rel="icon" type="image/svg+xml" href="favicon.svg">');
      expect(html).toContain('<link rel="apple-touch-icon" sizes="180x180" href="apple-touch-icon.png">');
      expect(html).toContain('<meta name="apple-mobile-web-app-title" content="StreamHub">');
    });
  });

  describe("registerFaserfSW", () => {
    it("dispatches need-refresh and offline-ready events and posts SKIP_WAITING on update()", async () => {
      const swContainer = new FakeEventTarget() as FakeEventTarget & {
        controller: ServiceWorker | null;
        register: ReturnType<typeof vi.fn>;
      };
      const installing = new FakeWorker();
      const waiting = new FakeWorker();
      const reg = new FakeEventTarget() as FakeEventTarget & {
        installing: ServiceWorker | null;
        waiting: ServiceWorker | null;
        unregister: ReturnType<typeof vi.fn>;
      };
      reg.installing = installing as unknown as ServiceWorker;
      reg.waiting = waiting as unknown as ServiceWorker;
      reg.unregister = vi.fn().mockResolvedValue(true);

      swContainer.controller = {} as ServiceWorker;
      swContainer.register = vi.fn().mockResolvedValue(reg);

      const reload = vi.fn();
      const eventTarget = new FakeEventTarget();
      const events: string[] = [];
      eventTarget.addEventListener(SW_NEED_REFRESH_EVENT, () => events.push(SW_NEED_REFRESH_EVENT));
      eventTarget.addEventListener(SW_OFFLINE_READY_EVENT, () => events.push(SW_OFFLINE_READY_EVENT));

      vi.stubGlobal("navigator", { serviceWorker: swContainer });
      vi.stubGlobal("window", { location: { reload } });

      const onNeedRefresh = vi.fn();
      const onOfflineReady = vi.fn();
      const handle = registerFaserfSW({ onNeedRefresh, onOfflineReady, eventTarget });

      await Promise.resolve();
      await Promise.resolve();

      expect(swContainer.register).toHaveBeenCalledWith("./sw.js", { scope: "./" });
      expect(onNeedRefresh).toHaveBeenCalledTimes(1);
      expect(events).toContain(SW_NEED_REFRESH_EVENT);

      // Simulate installing finishing with no controller -> offline ready
      swContainer.controller = null;
      installing.state = "installed";
      installing.dispatchEvent(new Event("statechange"));
      expect(onOfflineReady).toHaveBeenCalledTimes(1);
      expect(events).toContain(SW_OFFLINE_READY_EVENT);

      // Explicit update triggers SKIP_WAITING and single reload on controllerchange
      await handle.update();
      expect(waiting.postMessage).toHaveBeenCalledWith(SW_SKIP_WAITING_MESSAGE);
      swContainer.dispatchEvent(new Event("controllerchange"));
      swContainer.dispatchEvent(new Event("controllerchange"));
      expect(reload).toHaveBeenCalledTimes(1);
      expect(await handle.unregister()).toBe(true);
    });

    it("returns a no-op handle when serviceWorker is unavailable", async () => {
      vi.stubGlobal("navigator", {});
      const handle = registerFaserfSW();
      expect(handle.getRegistration()).toBeNull();
      await expect(handle.update()).resolves.toBeUndefined();
      await expect(handle.unregister()).resolves.toBe(false);
    });
  });

  describe("sw-custom.js", () => {
    it("calls skipWaiting only on SKIP_WAITING message and cleans old faserf caches on activate", async () => {
      const code = readFileSync(resolve(__dirname, "src/sw-custom.js"), "utf-8");
      const listeners = new Map<string, (ev: unknown) => void>();
      const skipWaiting = vi.fn();
      const claim = vi.fn().mockResolvedValue(undefined);
      const deleted: string[] = [];
      const cacheKeys = ["faserf-v4-runtime", "faserf-v5-runtime", "workbox-precache-v2"];

      runInNewContext(code, {
        URL,
        self: {
          location: { origin: "https://example.test" },
          registration: { scope: "https://example.test/app/" },
          skipWaiting,
          clients: { claim, matchAll: vi.fn().mockResolvedValue([]) },
          caches: {
            keys: vi.fn().mockResolvedValue(cacheKeys),
            delete: vi.fn(async (k: string) => {
              deleted.push(k);
              return true;
            }),
          },
          addEventListener: (type: string, fn: (ev: unknown) => void) => listeners.set(type, fn),
        },
      });

      const onMessage = listeners.get("message");
      const onActivate = listeners.get("activate");
      expect(onMessage).toBeDefined();
      expect(onActivate).toBeDefined();

      onMessage?.({ data: { type: "OTHER" } });
      expect(skipWaiting).not.toHaveBeenCalled();

      onMessage?.({ data: { type: "SKIP_WAITING" } });
      expect(skipWaiting).toHaveBeenCalledTimes(1);

      let pending: Promise<unknown> = Promise.resolve();
      onActivate?.({ waitUntil: (p: Promise<unknown>) => (pending = p) });
      await pending;

      expect(deleted).toEqual(["faserf-v4-runtime"]);
      expect(claim).toHaveBeenCalledTimes(1);
    });
  });
});
