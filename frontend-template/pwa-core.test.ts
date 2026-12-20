import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  FaserfPerformanceEngine,
  NetworkSupervisor,
  OfflineMutationQueue,
  createFaserfPwaConfig,
} from "./pwa-core/src/index";

function createMemoryStorage() {
  const store = new Map<string, string>();
  return {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, v),
    removeItem: (k: string) => void store.delete(k),
    clear: () => store.clear(),
  };
}

describe("@faserf/pwa-core", () => {
  beforeEach(() => {
    vi.stubGlobal("localStorage", createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("queues mutations, excludes read/auth endpoints, and enforces max cap", () => {
    const q = new OfflineMutationQueue({ appId: "test", maxItems: 2 });
    expect(q.enqueue({ url: "/api/items", method: "GET" })).toBeNull();
    expect(q.enqueue({ url: "/api/auth/login", method: "POST" })).toBeNull();
    expect(q.enqueue({ url: "/api/items", method: "POST", data: '{"a":1}' })).toBeTruthy();
    expect(q.enqueue({ url: "/api/items/1", method: "PATCH", data: { a: 2 } })).toBeTruthy();
    expect(q.enqueue({ url: "/api/items/2", method: "DELETE" })).toBeNull();
    expect(q.count()).toBe(2);
    expect(q.getAll()[0].data).toEqual({ a: 1 });
  });

  it("flushes successfully, discards 4xx, and aborts on 503", async () => {
    const q = new OfflineMutationQueue({ appId: "flush", baseBackoffMs: 1 });
    q.enqueue({ url: "/api/ok", method: "POST" });
    q.enqueue({ url: "/api/bad", method: "POST" });
    q.enqueue({ url: "/api/down", method: "POST" });
    q.enqueue({ url: "/api/after", method: "POST" });

    const calls: string[] = [];
    const res = await q.flush(async (action) => {
      calls.push(action.url);
      if (action.url === "/api/ok") return { status: 200 };
      if (action.url === "/api/bad") return { status: 422 };
      if (action.url === "/api/down") return { status: 503 };
      return { status: 200 };
    });

    expect(res.succeeded).toBe(1);
    expect(res.discarded).toBe(1);
    expect(res.abortedOffline).toBe(true);
    expect(calls).toEqual(["/api/ok", "/api/bad", "/api/down"]);
    expect(q.count()).toBe(2);
  });

  it("tracks expiration and caches user decision for cooldown window", () => {
    const q = new OfflineMutationQueue({ appId: "exp", maxRetentionMs: 1000, decisionCooldownMs: 60_000 });
    q.enqueue({ url: "/api/old", method: "POST" });
    const expired = q.checkExpired(Date.now() + 2000);
    expect(expired).toHaveLength(1);
    q.recordUserDecision("keep", 10_000);
    expect(q.getCachedDecision(20_000)).toBe("keep");
    expect(q.getCachedDecision(90_000)).toBeNull();
  });

  it("steps reconnect backoff in NetworkSupervisor and recovers on ok probe", async () => {
    let healthy = false;
    let reconnected = 0;
    const sup = new NetworkSupervisor({
      initialIntervalSec: 15,
      stepSec: 15,
      maxIntervalSec: 60,
      probe: async () => healthy,
      onReconnect: () => {
        reconnected += 1;
      },
    });
    expect(await sup.checkNow()).toBe(false);
    expect(sup.getSnapshot().status).toBe("offline");
    expect(sup.getSnapshot().retryIntervalSec).toBe(30);
    healthy = true;
    expect(await sup.checkNow()).toBe(true);
    expect(sup.getSnapshot().status).toBe("online");
    expect(sup.getSnapshot().retryIntervalSec).toBe(15);
    expect(reconnected).toBe(1);
  });

  it("applies .faserf-low-perf with asymmetric hysteresis in FaserfPerformanceEngine", () => {
    const classes = new Set<string>();
    const fakeDoc = {
      documentElement: {
        classList: {
          contains: (c: string) => classes.has(c),
          toggle: (c: string, force?: boolean) => {
            if (force === undefined) classes.has(c) ? classes.delete(c) : classes.add(c);
            else if (force) classes.add(c);
            else classes.delete(c);
          },
        },
      },
    };
    vi.stubGlobal("document", fakeDoc);

    const t0 = Date.now();
    const engine = new FaserfPerformanceEngine({ cooldownOnMs: 15_000, cooldownOffMs: 180_000 });
    expect(engine.applyMode(true, "high cpu", false, t0)).toBe(true);
    expect(classes.has("faserf-low-perf")).toBe(true);
    // Blocked before 180s cooldown
    expect(engine.applyMode(false, "recovered", false, t0 + 50_000)).toBe(false);
    expect(classes.has("faserf-low-perf")).toBe(true);
    // Allowed after 180s cooldown
    expect(engine.applyMode(false, "recovered", false, t0 + 200_000)).toBe(true);
    expect(classes.has("faserf-low-perf")).toBe(false);
  });

  it("builds safe vite-plugin-pwa preset excluding API/docs/auth paths", () => {
    const cfg = createFaserfPwaConfig({ name: "Demo App" });
    expect(cfg.manifest.name).toBe("Demo App");
    expect(cfg.workbox.importScripts).toContain("sw-custom.js");
    expect(cfg.workbox.navigateFallbackDenylist.some((re) => re.test("/api/v1/health"))).toBe(true);
    expect(cfg.workbox.navigateFallbackDenylist.some((re) => re.test("/docs"))).toBe(true);
  });
});
