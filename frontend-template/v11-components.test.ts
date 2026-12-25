import { describe, expect, it, vi } from "vitest";
import { act, createElement } from "react";
import { createRoot } from "react-dom/client";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";
import {
  FASERF_REDACTOR_RULES,
  projectMomentum,
  redactSecrets,
  rubberbandOffset,
  runFaserfViewTransition,
} from "./ui-core/src/index";
import { redactDiagnosticsText } from "./ha-ui/issue-reporter-view";
import { redactReportText } from "./addon-ui/IssueReporterModal";
import { ModalSheet } from "./addon-ui/ModalSheet";
import { ImmersivePlayerSheet } from "./addon-ui/ImmersivePlayerSheet";
import { LangDropdown } from "./addon-ui/LangDropdown";
import { sanitizeChangelogHtml } from "./addon-ui/ChangelogModal";
import { SkeletonBlock } from "./addon-ui/SkeletonBlock";

(globalThis as unknown as { IS_REACT_ACT_ENVIRONMENT?: boolean }).IS_REACT_ACT_ENVIRONMENT = true;

function mount(element: React.ReactElement) {
  const container = document.createElement("div");
  document.body.appendChild(container);
  const root = createRoot(container);
  act(() => {
    root.render(element);
  });
  return {
    container,
    rerender: (next: React.ReactElement) =>
      act(() => {
        root.render(next);
      }),
    unmount: () => {
      act(() => {
        root.unmount();
      });
      container.remove();
    },
  };
}

describe("v11 unified redactor parity & rules", () => {
  it("matches shared/issue-reporter/redactor-rules.json scrubbers 1:1", () => {
    const raw = readFileSync(
      resolve(__dirname, "../shared/issue-reporter/redactor-rules.json"),
      "utf-8",
    );
    const json = JSON.parse(raw) as { scrubbers: Array<{ name: string; pattern: string; replacement: string; ignore_case: boolean }> };
    expect(FASERF_REDACTOR_RULES).toEqual(json.scrubbers);
  });

  it("redacts inline Bearer tokens and URL user:pass@host credentials across ui-core, ha-ui, and addon-ui", () => {
    const sample =
      "Bearer ya29.superSecretInlineToken123 https://admin:s3cr3tP4ss@router.tailnet.example.ts.net/api /home/alice/cfg";
    for (const fn of [redactSecrets, redactDiagnosticsText, redactReportText]) {
      const out = fn(sample);
      expect(out).not.toContain("ya29.superSecretInlineToken123");
      expect(out).not.toContain("admin:s3cr3tP4ss");
      expect(out).not.toContain("router.tailnet.example.ts.net");
      expect(out).not.toContain("/home/alice");
      expect(out).toContain("Bearer [REDACTED_TOKEN]");
      expect(out).toContain("https://[REDACTED_CRED]@");
      expect(out).toContain("[REDACTED_HOST]");
      expect(out).toContain("/home/[REDACTED_USER]");
    }
  });
});

describe("v11 motion & View Transitions helpers", () => {
  it("applies progressive rubber-band resistance and exponential momentum projection", () => {
    const small = rubberbandOffset(-40, 400);
    const large = rubberbandOffset(-400, 400);
    expect(small).toBeLessThan(0);
    expect(Math.abs(small)).toBeLessThan(40);
    expect(Math.abs(large)).toBeLessThan(400);
    expect(Math.abs(large)).toBeGreaterThan(Math.abs(small));

    const proj = projectMomentum(500, 0.992);
    expect(proj).toBeGreaterThan(0);
    expect(projectMomentum(0, 0.992)).toBe(0);
  });

  it("falls back cleanly when document.startViewTransition is absent", async () => {
    const spy = vi.fn();
    await runFaserfViewTransition(spy);
    expect(spy).toHaveBeenCalledTimes(1);
  });

  it("skips startViewTransition when prefers-reduced-motion: reduce", async () => {
    const startVt = vi.fn(() => ({ finished: Promise.resolve() }));
    const origVt = (document as unknown as Record<string, unknown>).startViewTransition;
    const origMm = window.matchMedia;
    (document as unknown as Record<string, unknown>).startViewTransition = startVt;
    window.matchMedia = vi.fn().mockReturnValue({
      matches: true,
      addEventListener: vi.fn(),
      removeEventListener: vi.fn(),
    });
    const spy = vi.fn();
    try {
      await runFaserfViewTransition(spy);
      expect(spy).toHaveBeenCalledTimes(1);
      expect(startVt).not.toHaveBeenCalled();
    } finally {
      (document as unknown as Record<string, unknown>).startViewTransition = origVt;
      window.matchMedia = origMm;
    }
  });
});

describe("v11 addon-ui rendered DOM & behavioral tests", () => {
  it("ModalSheet uses native <dialog>, Escape cancel, and rubber-band/dismiss drag", () => {
    const onClose = vi.fn();
    const opener = document.createElement("button");
    document.body.appendChild(opener);
    opener.focus();

    const { container, unmount } = mount(
      createElement(ModalSheet, {
        open: true,
        onClose,
        title: "Sheet Title",
        children: "Body content",
      }),
    );

    const dlg = container.querySelector("dialog");
    expect(dlg).not.toBeNull();
    expect(dlg?.getAttribute("aria-modal")).toBe("true");
    expect(dlg?.hasAttribute("open")).toBe(true);

    const handle = container.querySelector("[data-sheet-handle]")!;
    act(() => {
      handle.dispatchEvent(new PointerEvent("pointerdown", { clientY: 100, pointerId: 1, bubbles: true }));
      handle.dispatchEvent(new PointerEvent("pointermove", { clientY: 40, pointerId: 1, bubbles: true }));
    });
    // Upward drag applies rubber-band resistance (smaller than raw -60px)
    expect(dlg?.dataset.dragging).toBe("true");
    expect(dlg?.style.transform).toContain("translate3d(0, -");

    // Drag down past dismiss threshold triggers onClose
    act(() => {
      handle.dispatchEvent(new PointerEvent("pointerup", { clientY: 260, pointerId: 1, bubbles: true }));
    });
    expect(onClose).toHaveBeenCalledTimes(1);

    // Escape cancel event calls onClose
    act(() => {
      const ev = new Event("cancel", { cancelable: true });
      dlg?.dispatchEvent(ev);
    });
    expect(onClose).toHaveBeenCalledTimes(2);

    unmount();
    opener.remove();
  });

  it("ImmersivePlayerSheet renders native <dialog> with explicit artwork dimensions & decoding", () => {
    const onClose = vi.fn();
    const { container, unmount } = mount(
      createElement(ImmersivePlayerSheet, {
        open: true,
        onClose,
        title: "Track One",
        artwork: "https://example.com/art.jpg",
        isPlaying: true,
        positionSec: 12,
        durationSec: 180,
        onTogglePlayPause: vi.fn(),
      }),
    );
    const dlg = container.querySelector("dialog");
    expect(dlg).not.toBeNull();
    expect(dlg?.getAttribute("aria-modal")).toBe("true");
    const img = container.querySelector("img");
    expect(img?.getAttribute("width")).toBe("380");
    expect(img?.getAttribute("height")).toBe("380");
    expect(img?.getAttribute("decoding")).toBe("async");

    unmount();
  });

  it("LangDropdown binds matching unique anchor-name and position-anchor", () => {
    const { container, unmount } = mount(createElement(LangDropdown, { value: "en", onChange: vi.fn() }));
    const btn = container.querySelector<HTMLButtonElement>("button[popovertarget]");
    const menu = container.querySelector<HTMLDivElement>("[popover='auto']");
    expect(btn).not.toBeNull();
    expect(menu).not.toBeNull();
    const anchor = btn?.style.getPropertyValue("anchor-name");
    expect(anchor).toMatch(/^--faserf-lang-/);
    expect(menu?.style.getPropertyValue("--faserf-popover-anchor")).toBe(anchor);
    unmount();
  });

  it("ChangelogModal sanitizer strips scripts, handlers, and javascript URLs", () => {
    const dirty = '<p onclick="alert(1)">Hello</p><script>evil()</script><a href="javascript:alert(2)">Bad</a><a href="https://example.com">Good</a>';
    const clean = sanitizeChangelogHtml(dirty);
    expect(clean).not.toContain("<script");
    expect(clean).not.toContain("onclick");
    expect(clean).not.toContain("javascript:");
    expect(clean).toContain("Hello");
    expect(clean).toContain("https://example.com");
  });

  it("SkeletonBlock delegates to shared faserf-skeleton web component", () => {
    const { container, unmount } = mount(createElement(SkeletonBlock, { count: 2, height: "3rem" }));
    const el = container.querySelector("faserf-skeleton") as (HTMLElement & { count?: number; height?: string }) | null;
    expect(el).not.toBeNull();
    expect(el?.count).toBe(2);
    unmount();
  });
});
