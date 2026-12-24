import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  LiveSyncNotificationStore,
  handleNotificationClickEvent,
  handlePushEvent,
  installFaserfWebPushSw,
  parsePushNotificationEnvelope,
  subscribeFaserfWebPush,
  urlBase64ToUint8Array,
  type SwClientLike,
  type SwLike,
} from "./pwa-core/src/index";
import "./ui-core/src/index";
import type { FaserfLiveCard } from "./ui-core/src/index";

function createMemoryStorage() {
  const store = new Map<string, string>();
  return {
    getItem: (k: string) => store.get(k) ?? null,
    setItem: (k: string, v: string) => void store.set(k, v),
    removeItem: (k: string) => void store.delete(k),
    clear: () => store.clear(),
  };
}

describe("Wave 1B @faserf/pwa-core Web Push SW & LiveSync client", () => {
  beforeEach(() => {
    vi.stubGlobal("localStorage", createMemoryStorage());
  });

  afterEach(() => {
    vi.unstubAllGlobals();
  });

  it("parses NotificationEnvelope from snake_case wire JSON", () => {
    const env = parsePushNotificationEnvelope(
      JSON.stringify({
        id: "washer-1",
        replace_tag: "appliance_washer",
        thread_id: "sp_laundry",
        title: "Washer Running",
        message: "Spin cycle active",
        source_label: "Home Assistant",
        occurrence_count: 3,
        triage_tier: "urgent",
        badge_count: 4,
        expandable_details: "Power: 420W\nDrum: 1200 rpm",
        callback_url: "https://hub.example.invalid/api/notify/ack",
        actions: [{ id: "snooze_1h", label: "Snooze 1h" }],
        live_card: {
          progress: 72,
          eta_text: "14m left",
          checklist: [{ id: "unload", label: "Unload laundry", checked: false }],
        },
      }),
    );
    expect(env?.replaceTag).toBe("appliance_washer");
    expect(env?.badge).toBe("Home Assistant");
    expect(env?.occurrenceCount).toBe(3);
    expect(env?.triageTier).toBe("urgent");
    expect(env?.silent).toBe(false);
    expect(env?.liveCard?.progress).toBe(72);
    expect(env?.liveCard?.etaText).toBe("14m left");
    expect(env?.actions).toEqual([{ id: "snooze_1h", label: "Snooze 1h", url: undefined, callbackUrl: undefined, destructive: false, undo: false }]);
  });

  it("handles SW push silent/badge updates, dismissId, and notificationclick callback POST + window focus", async () => {
    const shown: Array<{ title: string; options: Record<string, unknown> }> = [];
    const closedTags: string[] = [];
    const postedToClient: unknown[] = [];
    let badgeSet: number | undefined;
    let focused = false;
    let navigatedTo = "";

    const client: SwClientLike = {
      url: "https://app.example.invalid/ingress/panel/",
      focus: async () => {
        focused = true;
        return client;
      },
      navigate: async (u: string) => {
        navigatedTo = u;
        return client;
      },
      postMessage: (msg) => postedToClient.push(msg),
    };

    const listeners = new Map<string, (ev: unknown) => void>();
    const sw: SwLike = {
      location: { origin: "https://app.example.invalid" },
      navigator: {
        setAppBadge: async (n) => {
          badgeSet = n;
        },
        clearAppBadge: async () => {
          badgeSet = 0;
        },
      },
      registration: {
        scope: "https://app.example.invalid/ingress/panel/",
        showNotification: async (title, options = {}) => {
          shown.push({ title, options });
        },
        getNotifications: async (filter) => [
          {
            close: () => {
              if (filter?.tag) closedTags.push(filter.tag);
            },
          },
        ],
      },
      clients: {
        matchAll: async () => [client],
        openWindow: async () => client,
      },
      addEventListener: (type, fn) => listeners.set(type, fn as (ev: unknown) => void),
    };

    installFaserfWebPushSw(sw);
    expect(listeners.has("push")).toBe(true);
    expect(listeners.has("notificationclick")).toBe(true);

    // Silent push updates badge and broadcasts to open client without showing OS toast
    await handlePushEvent(sw, {
      data: { json: () => ({ id: "s1", title: "Bg Sync", triage_tier: "silent", badge_count: 5, dismiss_id: "old-tag" }) },
      waitUntil: () => {},
    });
    expect(badgeSet).toBe(5);
    expect(closedTags).toEqual(["old-tag"]);
    expect(shown).toHaveLength(0);
    expect(postedToClient).toHaveLength(1);

    // Visible push renders badge prefix & occurrence count
    await handlePushEvent(sw, {
      data: {
        json: () => ({
          id: "n2",
          thread_id: "th-1",
          title: "Dryer Finished",
          message: "Ready to fold",
          badge: "Laundry",
          occurrence_count: 2,
          url: "/appliances/dryer",
          callback_url: "https://app.example.invalid/api/ack",
          actions: [{ id: "ack_done", label: "Done" }],
        }),
      },
      waitUntil: () => {},
    });
    expect(shown).toHaveLength(1);
    expect(shown[0].title).toBe("[Laundry] Dryer Finished (×2)");

    // Notification click POSTs action callback and focuses/navigates client within Ingress scope
    const fetchSpy = vi.fn(async () => new Response("{}", { status: 200 }));
    let notifClosed = false;
    await handleNotificationClickEvent(
      sw,
      {
        action: "ack_done",
        notification: {
          data: shown[0].options.data as Record<string, unknown>,
          close: () => {
            notifClosed = true;
          },
        },
        waitUntil: () => {},
      },
      { fetchImpl: fetchSpy as unknown as typeof fetch },
    );
    expect(notifClosed).toBe(true);
    expect(fetchSpy).toHaveBeenCalledTimes(1);
    expect(navigatedTo).toBe("https://app.example.invalid/ingress/panel/appliances/dryer");
    expect(focused).toBe(true);
  });

  it("decodes VAPID keys, subscribes Web Push, coalesces LiveSync envelopes, and retries offline actions", async () => {
    const bytes = urlBase64ToUint8Array("SGVsbG8tV29ybGQ_");
    expect(bytes).toBeInstanceOf(Uint8Array);
    expect(bytes.length).toBe(12);

    const regCalls: unknown[] = [];
    const fakeReg = {
      pushManager: {
        getSubscription: async () => null,
        subscribe: async (opts: unknown) => {
          regCalls.push(opts);
          return { toJSON: () => ({ endpoint: "https://push.example.invalid/sub/1", keys: { p256dh: "k", auth: "a" } }) };
        },
      },
    } as unknown as ServiceWorkerRegistration;

    const subFetch = vi.fn(async () => new Response("{}", { status: 201 }));
    const subJson = await subscribeFaserfWebPush({
      vapidPublicKey: "SGVsbG8tV29ybGQ_",
      registration: fakeReg,
      subscribeUrl: "https://app.example.invalid/api/push/subscribe",
      deviceId: "pwa-test",
      fetchImpl: subFetch as unknown as typeof fetch,
    });
    expect(subJson.endpoint).toBe("https://push.example.invalid/sub/1");
    expect(subFetch).toHaveBeenCalledTimes(1);

    let online = false;
    const actionFetch = vi.fn(async () =>
      online ? new Response("{}", { status: 200 }) : new Response("unavailable", { status: 503 }),
    );
    const store = new LiveSyncNotificationStore({
      appId: "wave1b-test",
      baseUrl: "https://app.example.invalid",
      queueOptions: { baseBackoffMs: 0 },
      fetchImpl: actionFetch as unknown as typeof fetch,
    });

    let wsInstance: { onopen?: () => void; onmessage?: (e: { data: string }) => void; close: () => void } | null = null;
    store.connectWebSocket("wss://app.example.invalid/ws/notify", () => {
      wsInstance = { close: () => {} };
      return wsInstance as unknown as WebSocket;
    });
    wsInstance!.onopen?.();
    expect(store.getSnapshot().connection).toBe("live");

    wsInstance!.onmessage?.({
      data: JSON.stringify({ id: "1", replace_tag: "doorbell", thread_id: "front_door", title: "Front Door", message: "Motion" }),
    });
    wsInstance!.onmessage?.({
      data: JSON.stringify({ id: "2", replace_tag: "doorbell", thread_id: "front_door", title: "Front Door", message: "Ring" }),
    });
    expect(store.getSnapshot().items).toHaveLength(1);
    expect(store.getSnapshot().items[0].occurrenceCount).toBe(2);
    expect(store.getSnapshot().items[0].message).toBe("Ring");

    // Offline 503 queues action into OfflineMutationQueue, then flushPendingActions delivers when online
    const ok = await store.dispatchAction("doorbell", "unlock");
    expect(ok).toBe(false);
    expect(store.getSnapshot().pendingRetries).toBe(1);

    online = true;
    const flushed = await store.flushPendingActions();
    expect(flushed).toBe(1);
    expect(store.getSnapshot().pendingRetries).toBe(0);
  });
});

describe("Wave 1B @faserf/ui-core <faserf-live-card>", () => {
  beforeEach(() => {
    document.body.innerHTML = "";
  });

  it("renders badge, occurrenceCount, progress/ETA, expandable details, checklist, silent indicator, and action/undo events", async () => {
    const card = document.createElement("faserf-live-card") as FaserfLiveCard;
    card.heading = "3D Printer";
    card.message = "Printing enclosure lid";
    card.badge = "Autopilot";
    card.occurrenceCount = 4;
    card.progress = 65;
    card.eta = "22m remaining";
    card.details = "Nozzle: 215C | Bed: 60C";
    card.silent = true;
    card.undoLabel = "Undo Pause";
    card.checklist = [{ id: "filament", label: "Check spool", checked: false }];
    card.actions = [{ id: "pause", label: "Pause", tone: "primary" }];
    document.body.appendChild(card);
    await card.updateComplete;

    const root = card.shadowRoot!;
    expect(root.querySelector("[data-live-badge]")?.textContent).toBe("Autopilot");
    expect(root.querySelector("[data-occurrence-count]")?.textContent).toBe("×4");
    expect(root.querySelector("[data-silent-indicator]")?.textContent).toBe("Silent");
    expect(root.querySelector("[data-faserf-live-card]")?.getAttribute("aria-live")).toBe("off");
    expect(root.querySelector('[role="progressbar"]')?.getAttribute("aria-valuenow")).toBe("65");
    expect(root.querySelector("[data-live-eta]")?.textContent).toBe("22m remaining");
    expect(root.querySelector("[data-details-panel]")).toBeNull();

    // Expand details
    (root.querySelector("[data-details-toggle]") as HTMLButtonElement).click();
    await card.updateComplete;
    expect(root.querySelector("[data-details-panel]")?.textContent).toContain("Nozzle: 215C");

    // Checklist, action, undo, dismiss events
    const events: string[] = [];
    card.addEventListener("checklist-toggle", (e) => events.push(`check:${(e as CustomEvent).detail.id}`));
    card.addEventListener("live-action", (e) => events.push(`action:${(e as CustomEvent).detail.actionId}`));
    card.addEventListener("undo", () => events.push("undo"));
    card.addEventListener("dismiss", () => events.push("dismiss"));

    const checkbox = root.querySelector('input[type="checkbox"]') as HTMLInputElement;
    checkbox.checked = true;
    checkbox.dispatchEvent(new Event("change"));
    (root.querySelector('[data-action-id="pause"]') as HTMLButtonElement).click();
    (root.querySelector("[data-undo-btn]") as HTMLButtonElement).click();
    (root.querySelector("[data-dismiss-btn]") as HTMLButtonElement).click();
    await card.updateComplete;

    expect(events).toEqual(["check:filament", "action:pause", "undo", "dismiss"]);
    expect(card.open).toBe(false);
  });
});
