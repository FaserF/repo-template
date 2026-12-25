import { beforeAll, describe, expect, it, vi } from "vitest";
import { readFileSync } from "node:fs";
import { resolve } from "node:path";

interface JellyfinUiGlobal {
  initTabs: (root: HTMLElement, opts?: { defaultTab?: string; onChange?: (id: string) => void }) => {
    activate: (id: string, focusTab?: boolean, immediate?: boolean) => void;
  };
  runViewTransition: (cb: () => void) => Promise<void>;
  renderStatsGrid: (container: HTMLElement, stats: Array<{ label: string; value: string | number; sub?: string }>) => void;
  renderState: (container: HTMLElement, state: string, opts?: { message?: string }) => void;
  confirmModal: (opts?: { title?: string; message?: string }) => Promise<boolean>;
}

interface JellyfinConfigFormGlobal {
  sanitizeSectionNodes: (rawHtml: string) => Node[];
  loadSections: (root: HTMLElement, sections: Array<{ target: string; url: string }>) => Promise<void>;
}

describe("@faserf/jellyfin-ui DOM & security behavior", () => {
  let ui: JellyfinUiGlobal;
  let cfg: JellyfinConfigFormGlobal;

  beforeAll(() => {
    const uiSrc = readFileSync(resolve(__dirname, "jellyfin-ui/jellyfin-ui.js"), "utf-8");
    const cfgSrc = readFileSync(resolve(__dirname, "jellyfin-ui/config-form.js"), "utf-8");
    new Function(uiSrc)();
    new Function(cfgSrc)();
    ui = (window as unknown as { FaserFJellyfinUI: JellyfinUiGlobal }).FaserFJellyfinUI;
    cfg = (window as unknown as { FaserFJellyfinConfigForm: JellyfinConfigFormGlobal }).FaserFJellyfinConfigForm;
  });

  it("wires tabs with ARIA roles and invokes startViewTransition on user tab switches", async () => {
    const root = document.createElement("div");
    root.innerHTML = `
      <div class="fj-tabs">
        <button data-fj-tab="a">A</button>
        <button data-fj-tab="b">B</button>
      </div>
      <div data-fj-panel="a">Panel A</div>
      <div data-fj-panel="b">Panel B</div>
    `;
    document.body.appendChild(root);

    const startVt = vi.fn((cb: () => void) => {
      cb();
      return { finished: Promise.resolve() };
    });
    const origVt = (document as unknown as Record<string, unknown>).startViewTransition;
    (document as unknown as Record<string, unknown>).startViewTransition = startVt;

    try {
      const onChange = vi.fn();
      ui.initTabs(root, { defaultTab: "a", onChange });
      expect(startVt).not.toHaveBeenCalled();

      root.querySelector<HTMLButtonElement>('[data-fj-tab="b"]')?.click();
      await Promise.resolve();

      expect(startVt).toHaveBeenCalledTimes(1);
      expect(onChange).toHaveBeenCalledWith("b");
      expect(root.querySelector('[data-fj-tab="b"]')?.getAttribute("aria-selected")).toBe("true");
      expect((root.querySelector('[data-fj-panel="a"]') as HTMLElement).hidden).toBe(true);
      expect((root.querySelector('[data-fj-panel="b"]') as HTMLElement).hidden).toBe(false);
    } finally {
      (document as unknown as Record<string, unknown>).startViewTransition = origVt;
      root.remove();
    }
  });

  it("sanitizes fetched HTML sections in config-form.js without raw innerHTML XSS", async () => {
    const root = document.createElement("div");
    const target = document.createElement("div");
    target.id = "sec-1";
    root.appendChild(target);

    const origFetch = globalThis.fetch;
    globalThis.fetch = vi.fn().mockResolvedValue({
      ok: true,
      text: async () =>
        '<div id="ok" onclick="alert(1)">Safe</div><script>window.__xss=1</script><img src="javascript:alert(2)" onerror="alert(3)">',
    }) as unknown as typeof fetch;

    try {
      await cfg.loadSections(root, [{ target: "#sec-1", url: "/section.html" }]);
      expect(target.querySelector("script")).toBeNull();
      expect(target.querySelector("#ok")?.textContent).toBe("Safe");
      expect(target.querySelector("#ok")?.getAttribute("onclick")).toBeNull();
      const img = target.querySelector("img");
      expect(img?.getAttribute("onerror")).toBeNull();
      expect(img?.getAttribute("src")).toBeNull();
    } finally {
      globalThis.fetch = origFetch;
    }
  });

  it("renders stats grid and error state cleanly via replaceChildren", () => {
    const box = document.createElement("div");
    ui.renderStatsGrid(box, [{ label: "Items", value: 42, sub: "cached" }]);
    expect(box.textContent).toContain("Items");
    expect(box.textContent).toContain("42");

    ui.renderState(box, "error", { message: "Boom" });
    expect(box.textContent).toContain("Boom");
  });
});
