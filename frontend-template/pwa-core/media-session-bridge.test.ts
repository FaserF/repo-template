import { describe, expect, it, vi } from "vitest";
import { resolveUnifiedMediaRoute, syncMediaSessionMetadata } from "./src/media-session-bridge";

describe("@faserf/pwa-core media-session-bridge", () => {
  it("resolves unified media routes and legacy standalone aliases", () => {
    expect(resolveUnifiedMediaRoute("faserf-app://cinema")).toEqual({
      appId: "media",
      subTab: "cinema",
      isLegacyAlias: true,
      supersededId: "cinema",
    });
    expect(resolveUnifiedMediaRoute("video")).toEqual({
      appId: "media",
      subTab: "video",
      isLegacyAlias: true,
      supersededId: "video",
    });
    expect(resolveUnifiedMediaRoute("streaming_hub")).toEqual({
      appId: "media",
      subTab: "live_tv",
      isLegacyAlias: true,
      supersededId: "streaming_hub",
    });
    expect(resolveUnifiedMediaRoute("faserf-app://media?tab=offline")).toEqual({
      appId: "media",
      subTab: "offline",
      isLegacyAlias: false,
    });
    expect(resolveUnifiedMediaRoute("faserf-app://music")).toEqual({
      appId: "music",
      subTab: undefined,
      isLegacyAlias: false,
    });
    expect(resolveUnifiedMediaRoute("faserf-app://routines")).toEqual({
      appId: "routines",
      subTab: undefined,
      isLegacyAlias: false,
    });
    expect(resolveUnifiedMediaRoute("")).toBeNull();
  });

  it("syncs metadata and cleans up action handlers on MediaSession", () => {
    const handlers = new Map<string, (() => void) | null>();
    const fakeSession = {
      metadata: null as unknown,
      playbackState: "none",
      setActionHandler: vi.fn((action: string, fn: (() => void) | null) => {
        handlers.set(action, fn);
      }),
    };
    const onPlay = vi.fn();
    const onPause = vi.fn();
    const cleanup = syncMediaSessionMetadata(
      { title: "Dune", artist: "Cinema", playbackState: "playing", artworkUrl: "/poster.png" },
      { play: onPlay, pause: onPause },
      fakeSession,
    );

    expect(fakeSession.playbackState).toBe("playing");
    expect(fakeSession.metadata).toBeTruthy();
    expect(handlers.get("play")).toBe(onPlay);
    expect(handlers.get("pause")).toBe(onPause);

    cleanup();
    expect(handlers.get("play")).toBeNull();
    expect(handlers.get("pause")).toBeNull();
  });
});
