import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import { describe, expect, it } from "vitest";
import { ICON_NAMES, ICON_PATHS, resolveIconName } from "./astro-ui/src/lib/icons";
import {
  DEFAULT_CHROME_STRINGS,
  applyTranslations,
  resolveTranslation,
  sanitizeInlineHtml,
} from "./astro-ui/src/lib/i18n";
import {
  convertGithubAlerts,
  convertMermaidFencesToHtml,
  deriveDocTitle,
  hasMermaidFence,
  splitFrontmatter,
  stripLeadingBadgeRows,
  stripLeadingDuplicateH1,
} from "./astro-ui/src/lib/docs-preprocess.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const baseLayoutSrc = fs.readFileSync(
  path.join(__dirname, "astro-ui/src/components/BaseLayout.astro"),
  "utf-8",
);
const studioSrc = fs.readFileSync(
  path.join(__dirname, "astro-ui/src/components/TokenMotionStudio.astro"),
  "utf-8",
);

const REQUIRED_ICONS = [
  "shield",
  "bot",
  "tv",
  "home",
  "terminal",
  "sparkles",
  "lock",
  "globe",
  "mail",
  "arrow-right",
  "check",
  "x",
  "github",
  "linkedin",
  "calendar",
  "code",
  "server",
  "heart",
  "sun",
  "moon",
  "search",
  "book",
  "download",
  "external-link",
  "sliders",
  "cpu",
  "layers",
  "users",
  "play",
  "music",
  "video",
  "cast",
];

describe("@faserf/astro-ui icons", () => {
  it("exports all required self-hosted SVG icons", () => {
    for (const name of REQUIRED_ICONS) {
      expect(ICON_NAMES).toContain(name);
      expect(ICON_PATHS[name as keyof typeof ICON_PATHS]).toBeTruthy();
    }
  });

  it("resolves known icons case-insensitively and falls back safely", () => {
    expect(resolveIconName("SHIELD")).toBe("shield");
    expect(resolveIconName("nonexistent", "sparkles")).toBe("sparkles");
    expect(resolveIconName(undefined, "book")).toBe("book");
  });
});

describe("@faserf/astro-ui i18n & sanitization", () => {
  it("resolves custom dictionary keys and falls back to default chrome strings", () => {
    expect(resolveTranslation({ "hero.title": "Hello" }, "hero.title", "en")).toBe("Hello");
    expect(resolveTranslation({}, "a11y.skipToContent", "de")).toBe(
      DEFAULT_CHROME_STRINGS.de["a11y.skipToContent"],
    );
    expect(resolveTranslation({ "a.b": "a.b" }, "nav.more", "en")).toBe("More");
  });

  it("sanitizes unsafe HTML tags, event handlers, and javascript: URLs", () => {
    const dirty =
      '<strong onclick="evil()">Hi</strong> <script>alert(1)</script><img src=x onerror=alert(2)><a href="javascript:alert(3)">Bad</a> <a href="https://example.com" target="_blank">Safe</a>';
    const clean = sanitizeInlineHtml(dirty);
    expect(clean).toContain("<strong>Hi</strong>");
    expect(clean).not.toContain("<script");
    expect(clean).not.toContain("onclick");
    expect(clean).not.toContain("onerror");
    expect(clean).not.toContain("javascript:");
    expect(clean).toContain('<a href="https://example.com" target="_blank" rel="noopener noreferrer">Safe</a>');
  });

  it("applies translations without assigning raw innerHTML", () => {
    const textEl = {
      textContent: "",
      getAttribute: (k: string) => (k === "data-i18n" ? "title" : null),
    };
    const htmlEl = {
      textContent: "",
      innerHTML: "unchanged",
      getAttribute: (k: string) => (k === "data-i18n-html" ? "rich" : null),
    };
    const inputEl = {
      attrs: {} as Record<string, string>,
      getAttribute: (k: string) => (k === "data-i18n-placeholder" ? "ph" : null),
      setAttribute(k: string, v: string) {
        this.attrs[k] = v;
      },
    };
    const mockRoot = {
      querySelectorAll: (sel: string) => {
        if (sel === "[data-i18n]") return [textEl];
        if (sel === "[data-i18n-html]") return [htmlEl];
        if (sel === "[data-i18n-placeholder]") return [inputEl];
        return [];
      },
    } as unknown as ParentNode;

    applyTranslations(
      {
        title: "Welcome",
        rich: 'Read <b>docs</b> <script>alert("x")</script>',
        ph: "Search...",
      },
      mockRoot,
      "en",
    );

    expect(textEl.textContent).toBe("Welcome");
    expect(htmlEl.innerHTML).toBe("unchanged");
    expect(htmlEl.textContent).toBe("Read docs ");
    expect(inputEl.attrs.placeholder).toBe("Search...");
  });
});

describe("@faserf/astro-ui docs-preprocess", () => {
  it("splits frontmatter with built-in parser and derives titles", () => {
    const { data, body } = splitFrontmatter('---\ntitle: "Guide"\norder: 3\n---\n\n# Guide\nHello');
    expect(data).toEqual({ title: "Guide", order: 3 });
    expect(body.trim()).toBe("# Guide\nHello");
    expect(deriveDocTitle("docs/my-page.md", {}, "# :material-star: My Heading\nBody")).toBe("My Heading");
    expect(deriveDocTitle("docs/index.md", {}, "Intro", "Overview")).toBe("Overview");
  });

  it("strips duplicate H1, badge rows, and detects mermaid fences", () => {
    expect(stripLeadingDuplicateH1("# My Title 🚀\n\nContent", "My Title")).toBe("Content");
    expect(stripLeadingDuplicateH1("# Other\n\nContent", "My Title")).toBe("# Other\n\nContent");
    expect(stripLeadingBadgeRows("[![CI](https://img.shields.io/badge/a-b-c)](https://x)\n\n# H\nBody")).toBe("# H\nBody");
    expect(hasMermaidFence("```mermaid\ngraph TD\nA-->B\n```")).toBe(true);
    expect(hasMermaidFence("```js\nconst a = 1;\n```")).toBe(false);
  });

  it("converts GitHub alerts in both starlight and html formats while preserving code fences", () => {
    const md = "> [!TIP]\n> Useful hint\n\n```md\n> [!NOTE]\n> Literal\n```";
    const starlight = convertGithubAlerts(md, { format: "starlight" });
    expect(starlight).toContain(":::tip\nUseful hint\n:::");
    expect(starlight).toContain("```md\n> [!NOTE]\n> Literal\n```");

    const html = convertGithubAlerts(md, { format: "html", classPrefix: "wt-alert" });
    expect(html).toContain('<aside class="wt-alert wt-alert--tip" role="note">');
    expect(html).toContain('<span class="wt-alert__title">TIP</span>');
  });

  it("converts mermaid fences to base64 placeholder divs", () => {
    const html = convertMermaidFencesToHtml("```mermaid\ngraph LR\nA-->B\n```");
    expect(html).toContain('class="wt-mermaid"');
    expect(html).toContain("data-mermaid-b64=");
    const b64 = html.match(/data-mermaid-b64="([^"]+)"/)?.[1] || "";
    expect(Buffer.from(b64, "base64").toString("utf-8")).toBe("graph LR\nA-->B");
  });
});

describe("@faserf/astro-ui BaseLayout scroll-reveal & motion", () => {
  it("uses progressive scripting: enabled + CSS view() timeline with reduced-motion fallback", () => {
    expect(baseLayoutSrc).toContain("@media (scripting: enabled) and (prefers-reduced-motion: no-preference)");
    expect(baseLayoutSrc).toContain("animation-timeline: view()");
    expect(baseLayoutSrc).toContain("animation-range: entry 0% cover 24%");
    expect(baseLayoutSrc).toContain("@media (prefers-reduced-motion: reduce)");
    expect(baseLayoutSrc).toContain("opacity: 1 !important");
    expect(baseLayoutSrc).not.toContain("faserfRevealScrollBound");
  });
});

describe("@faserf/astro-ui TokenMotionStudio v11", () => {
  it("includes 6 eco presets, 6 brand presets incl. coral, and Light/Dark/OLED Zero-Blur", () => {
    for (const eco of ["app", "ha", "jellyfin", "infra", "nexscore", "switchcraft"]) {
      expect(studioSrc).toContain(`id: "${eco}"`);
    }
    for (const brand of ["indigo-emerald", "navy-cyan", "fintech", "media", "infra", "coral"]) {
      expect(studioSrc).toContain(`id: "${brand}"`);
    }
    expect(studioSrc).toContain("OLED Zero-Blur");
    expect(studioSrc).toContain("data-tms-mode=\"light\"");
    expect(studioSrc).toContain("data-tms-mode=\"dark\"");
    expect(studioSrc).toContain("data-tms-mode=\"oled\"");
  });

  it("includes live spring curve SVG, 4 device-tier frames, and 3 export tabs", () => {
    expect(studioSrc).toContain("tms-curve-svg");
    expect(studioSrc).toContain("--faserf-spring-");
    expect(studioSrc).toContain("Replay Spring");
    expect(studioSrc).toContain("Google Pixel 10 Pro");
    expect(studioSrc).toContain("Foldable 2-Pane");
    expect(studioSrc).toContain("Google TV 16 (10-ft D-pad Focus)");
    expect(studioSrc).toContain("Home Assistant Ingress");
    expect(studioSrc).toContain("CSS Variables");
    expect(studioSrc).toContain(".website.yml");
    expect(studioSrc).toContain("Kotlin :design-tokens");
  });
});
