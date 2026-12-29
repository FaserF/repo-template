import { afterEach, beforeEach, describe, expect, it, vi } from "vitest";
import {
  TvInlinePreviewCoordinator,
  buildFullscreenContinueUrl,
  getCoverDwellMs,
  getHeroDwellMs,
} from "./src/tv-inline-preview";

describe("tv-inline-preview", () => {
  beforeEach(() => {
    vi.useFakeTimers();
  });

  afterEach(() => {
    vi.useRealTimers();
  });

  it("returns canonical dwell durations for hero and cover surfaces", () => {
    expect(getHeroDwellMs("fast")).toBe(450);
    expect(getHeroDwellMs("normal")).toBe(650);
    expect(getHeroDwellMs("relaxed")).toBe(1000);
    expect(getCoverDwellMs("fast")).toBe(650);
    expect(getCoverDwellMs("normal")).toBe(900);
    expect(getCoverDwellMs("relaxed")).toBe(1300);
  });

  it("gates previews by isTv, enabled, and reducedMotion", () => {
    const onStart = vi.fn();
    const nonTv = new TvInlinePreviewCoordinator({ isTv: false, enabled: true, reducedMotion: false, onStart });
    expect(nonTv.requestPreview({ id: "m1", surface: "hero" })).toBe(false);

    const disabled = new TvInlinePreviewCoordinator({ isTv: true, enabled: false, reducedMotion: false, onStart });
    expect(disabled.requestPreview({ id: "m1", surface: "hero" })).toBe(false);

    const reduced = new TvInlinePreviewCoordinator({ isTv: true, enabled: true, reducedMotion: true, onStart });
    expect(reduced.requestPreview({ id: "m1", surface: "hero" })).toBe(false);

    vi.advanceTimersByTime(2000);
    expect(onStart).not.toHaveBeenCalled();
  });

  it("enforces dwell timer, instant cancel, max 1 active id, and handoff position", () => {
    const onStart = vi.fn();
    const onStop = vi.fn();
    const coord = new TvInlinePreviewCoordinator({
      isTv: true,
      enabled: true,
      reducedMotion: false,
      dwellMode: "fast",
      onStart,
      onStop,
    });

    expect(coord.requestPreview({ id: "item-1", surface: "cover" })).toBe(true);
    expect(coord.getState().pendingId).toBe("item-1");
    vi.advanceTimersByTime(300);
    coord.cancelFocus("item-1");
    vi.advanceTimersByTime(1000);
    expect(onStart).not.toHaveBeenCalled();

    coord.requestPreview({ id: "item-2", surface: "hero", isTrailer: false });
    vi.advanceTimersByTime(450);
    expect(coord.getState().activeId).toBe("item-2");
    expect(coord.getState().isPlaying).toBe(true);
    coord.reportPositionMs(14250.9);
    expect(coord.captureHandoffPositionMs()).toBe(14250);

    coord.requestPreview({ id: "item-3", surface: "hero", isTrailer: true });
    expect(onStop).toHaveBeenCalledWith("item-2", 14250);
    vi.advanceTimersByTime(450);
    expect(coord.getState().activeId).toBe("item-3");
    coord.reportPositionMs(9000);
    expect(coord.captureHandoffPositionMs()).toBe(0);
    expect(coord.stop()).toBe(0);
  });

  it("auto-releases on blur and hidden visibilitychange", () => {
    const onStop = vi.fn();
    const coord = new TvInlinePreviewCoordinator({
      isTv: true,
      enabled: true,
      reducedMotion: false,
      dwellMode: "fast",
      onStop,
    });
    coord.attachAutoReleaseListeners(window, document);
    coord.requestPreview({ id: "item-a", surface: "hero" });
    vi.advanceTimersByTime(450);
    expect(coord.getState().activeId).toBe("item-a");

    window.dispatchEvent(new Event("blur"));
    expect(coord.getState().activeId).toBeNull();
    expect(onStop).toHaveBeenCalledTimes(1);
    coord.dispose();
  });

  it("appends startMs only for non-trailer direct streams with positive position", () => {
    expect(buildFullscreenContinueUrl("app://play/42", 12500, false)).toBe("app://play/42?startMs=12500");
    expect(buildFullscreenContinueUrl("app://play/42?hd=1#top", 5000, false)).toBe(
      "app://play/42?hd=1&startMs=5000#top",
    );
    expect(buildFullscreenContinueUrl("app://play/42", 12500, true)).toBe("app://play/42");
    expect(buildFullscreenContinueUrl("app://play/42", 0, false)).toBe("app://play/42");
  });
});
