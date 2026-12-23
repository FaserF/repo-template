import { describe, expect, it, vi } from "vitest";
import {
  FASERF_ARTWORK_TOKENS,
  FASERF_DURATIONS_MS,
  FASERF_FOCUS_TOKENS,
  FASERF_SPRINGS,
  INITIAL_PLAYBACK_STATE,
  MediaHubClient,
  PlaybackSocket,
  computeBackoffDelay,
  createTweenTransition,
  dampingFromRatio,
  reducePlaybackState,
} from "./src/pure";

describe("motion tokens", () => {
  it("converts damping ratio to framer-motion damping", () => {
    expect(dampingFromRatio(1.0, 400, 1)).toBe(40);
    expect(FASERF_SPRINGS.snappy.type).toBe("spring");
    expect(FASERF_SPRINGS.fluid.damping).toBeGreaterThan(0);
    expect(FASERF_SPRINGS.bouncy.stiffness).toBe(420);
  });

  it("exposes focus, artwork, and tween helpers", () => {
    expect(FASERF_FOCUS_TOKENS.scale).toBe(1.06);
    expect(FASERF_ARTWORK_TOKENS.minContrast).toBe(4.5);
    expect(createTweenTransition("s", "standard")).toEqual({
      type: "tween",
      duration: FASERF_DURATIONS_MS.s / 1000,
      ease: [0.2, 0.0, 0.0, 1.0],
    });
  });
});

describe("media-connector", () => {
  it("computes bounded exponential backoff with jitter", () => {
    expect(computeBackoffDelay(0, 1000, 30000, 0)).toBe(1000);
    expect(computeBackoffDelay(2, 1000, 30000, 0)).toBe(4000);
    expect(computeBackoffDelay(10, 1000, 30000, 0)).toBe(30000);
    const jittered = computeBackoffDelay(0, 1000, 30000, 0.2, () => 1);
    expect(jittered).toBe(1200);
  });

  it("reduces snapshots and monotonic diffs cleanly", () => {
    const snap = reducePlaybackState(INITIAL_PLAYBACK_STATE, {
      type: "snapshot",
      rev: 5,
      state: { is_playing: true, position_ms: 12000, user_queue: [{ id: "a", title: "One" }] },
    });
    expect(snap.is_playing).toBe(true);
    expect(snap.rev).toBe(5);
    expect(snap.user_queue).toHaveLength(1);

    // Older rev is ignored
    const stale = reducePlaybackState(snap, {
      type: "state",
      rev: 4,
      state: { is_playing: false },
    });
    expect(stale.is_playing).toBe(true);

    const next = reducePlaybackState(snap, {
      type: "state",
      rev: 6,
      state: { is_playing: false, position_ms: 15000 },
    });
    expect(next.is_playing).toBe(false);
    expect(next.user_queue).toHaveLength(1);
    expect(next.rev).toBe(6);
  });

  it("builds authenticated WebSocket URL", () => {
    const client = new MediaHubClient({ baseUrl: "https://hub.example.test/", token: "tok 123" });
    expect(client.buildWebSocketUrl()).toBe("wss://hub.example.test/api/ws/playback?token=tok%20123");
  });

  it("resolves acked commands and handles ping/pong", async () => {
    const sent: string[] = [];
    let mockWs: {
      readyState: number;
      onopen: (() => void) | null;
      onmessage: ((e: MessageEvent) => void) | null;
      onclose: (() => void) | null;
      onerror: (() => void) | null;
      send: (d: string) => void;
      close: () => void;
    } | null = null;

    const sock = new PlaybackSocket({
      url: "ws://localhost/api/ws/playback",
      webSocketFactory: () => {
        mockWs = {
          readyState: 1,
          onopen: null,
          onmessage: null,
          onclose: null,
          onerror: null,
          send: (d) => sent.push(d),
          close: vi.fn(),
        };
        return mockWs as unknown as WebSocket;
      },
    });
    sock.connect();
    mockWs!.onopen?.();
    mockWs!.onmessage?.({ data: JSON.stringify({ type: "ping" }) } as MessageEvent);
    expect(JSON.parse(sent[0]!)).toEqual({ type: "pong" });

    const ackPromise = sock.sendCommand({ action: "pause" });
    const req = JSON.parse(sent[1]!);
    expect(req.action).toBe("pause");
    mockWs!.onmessage?.({ data: JSON.stringify({ type: "ack", request_id: req.request_id, ok: true }) } as MessageEvent);
    await expect(ackPromise).resolves.toMatchObject({ ok: true, request_id: req.request_id });
    sock.close();
  });
});
