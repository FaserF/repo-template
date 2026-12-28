import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import {
  convertGithubAlertsToHtml,
  convertMermaidFencesToHtml,
  deriveTitle,
  ingestWebsiteDocs,
  splitFrontmatter,
} from "../scripts/ingest-docs-helper.mjs";
import { extractProjectReference } from "../scripts/extract-project-ref.mjs";
import { interpolateDynamicText, interpolateDeep } from "../scripts/dynamic-vars.mjs";
import { loadWebsiteConfig, withBase } from "../src/lib/config.ts";

describe("website-template ingest-docs-helper", () => {
  it("parses frontmatter, derives title, and converts alerts and mermaid fences", () => {
    const { data, body } = splitFrontmatter("---\ntitle: Setup\nnav_order: 2\n---\n\n# Setup\nBody");
    assert.equal(data.title, "Setup");
    assert.equal(data.nav_order, 2);
    assert.equal(deriveTitle("docs/my-guide.md", {}, "# Custom Heading\nText"), "Custom Heading");
    assert.equal(deriveTitle("docs/index.md", {}, "Intro"), "Overview");

    const alertHtml = convertGithubAlertsToHtml("> [!WARNING]\n> Watch out");
    assert.match(alertHtml, /<aside class="wt-alert wt-alert--warning" role="note">/);
    assert.match(alertHtml, /<span class="wt-alert__title">WARNING<\/span>/);

    const mermaidHtml = convertMermaidFencesToHtml("```mermaid\nflowchart LR\n  A --> B\n```");
    assert.match(mermaidHtml, /data-mermaid-b64="/);
  });

  it("interpolates dynamic tokens while preserving unknown Jinja templates and fenced code blocks", () => {
    const metrics = new Map([
      ["plugins.total", "69"],
      ["plugins.summary", "69 modular plugins (4 core OS, 56 default-on, 9 opt-in)"],
    ]);
    const input = [
      "Ships {{plugins.summary}}.",
      "Keep HA {{ states('light.lamp') }} untouched.",
      "```yaml",
      "count: {{plugins.total}}",
      "```",
    ].join("\n");
    const out = interpolateDynamicText(input, metrics);
    assert.match(out, /Ships 69 modular plugins \(4 core OS, 56 default-on, 9 opt-in\)\./);
    assert.match(out, /\{\{ states\('light\.lamp'\) \}\}/);
    assert.match(out, /count: \{\{plugins\.total\}\}/);
    const deep = interpolateDeep({ nested: ["Total: {{plugins.total}}"] }, metrics);
    assert.equal(deep.nested[0], "Total: 69");
  });

  it("ingests markdown docs, root extras, and search index cleanly", async () => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "wt-ingest-"));
    try {
      const src = path.join(tmp, "src");
      const docsDest = path.join(tmp, "out-docs");
      const publicDest = path.join(tmp, "public");
      fs.mkdirSync(path.join(src, "docs"), { recursive: true });
      fs.writeFileSync(
        path.join(src, "docs", "getting-started.md"),
        "---\ntitle: Getting Started\nnav_order: 1\n---\n\n# Getting Started\n\n> [!NOTE]\n> Ready.\n",
        "utf-8",
      );
      fs.writeFileSync(
        path.join(src, "README.md"),
        "# Demo\n\nOverview text.\n",
        "utf-8",
      );
      const res = await ingestWebsiteDocs({
        sourceDir: src,
        docsCfg: { dir: "docs" },
        docsDest,
        publicDest,
        basePrefix: "/demo",
        repoUrl: "https://github.com/example/demo",
        branch: "main",
      });
      assert.ok(res.pages.some((p) => p.slug === "getting-started" && p.url === "/demo/docs/getting-started/"));
      assert.ok(res.pages.some((p) => p.slug === "readme"));
      assert.ok(res.searchIndex.length >= 2);
      const ingested = fs.readFileSync(path.join(docsDest, "getting-started.md"), "utf-8");
      assert.match(ingested, /wt-alert--note/);
      assert.doesNotMatch(ingested, /\n# Getting Started\n/);
    } finally {
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  });
});

describe("website-template extract-project-ref", () => {
  it("extracts HA integration, add-on, and FastAPI endpoint docs", async () => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "wt-ref-"));
    try {
      const src = path.join(tmp, "src");
      const docsDest = path.join(tmp, "docs");
      const publicDest = path.join(tmp, "public");
      fs.mkdirSync(path.join(src, "custom_components", "demo_int"), { recursive: true });
      fs.writeFileSync(
        path.join(src, "custom_components", "demo_int", "manifest.json"),
        JSON.stringify({ domain: "demo_int", name: "Demo Integration", version: "1.0.0", iot_class: "local_push" }),
        "utf-8",
      );
      fs.writeFileSync(path.join(src, "custom_components", "demo_int", "sensor.py"), "# platform\n", "utf-8");

      fs.mkdirSync(path.join(src, "my_addon"), { recursive: true });
      fs.writeFileSync(
        path.join(src, "my_addon", "config.yaml"),
        "name: My Addon\nslug: my_addon\nversion: '2.0.0'\ndescription: Test addon\narch:\n  - aarch64\ningress: true\n",
        "utf-8",
      );

      fs.mkdirSync(path.join(src, "backend", "app", "api"), { recursive: true });
      fs.writeFileSync(
        path.join(src, "backend", "app", "api", "health.py"),
        '@router.get("/api/health")\ndef health(): pass\n',
        "utf-8",
      );

      const res = await extractProjectReference({ sourceDir: src, docsDest, publicDest, basePrefix: "/app" });
      assert.equal(res.pages.length, 3);
      assert.ok(res.pages.some((p) => p.slug === "reference/demo_int" && p.url === "/app/docs/reference/demo_int/"));
      assert.ok(res.pages.some((p) => p.slug === "addons/my_addon"));
      assert.ok(res.pages.some((p) => p.slug === "reference/api-endpoints"));
      assert.ok(fs.existsSync(path.join(publicDest, "demo", "addons-catalog.json")));
    } finally {
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  });
});

describe("website-template config.ts", () => {
  it("normalizes internal and external links via withBase", () => {
    assert.equal(withBase(undefined, "/demo"), "#");
    assert.equal(withBase("https://example.com", "/demo"), "https://example.com");
    assert.equal(withBase("#features", "/demo"), "#features");
    assert.equal(withBase("/docs/", ""), "/docs/");
    assert.equal(withBase("docs/", ""), "/docs/");
    assert.equal(withBase("/docs/", "/demo"), "/demo/docs/");
    assert.equal(withBase("/demo/docs/", "/demo"), "/demo/docs/");
  });

  it("loads fallback config when generated-website.json is absent and reads it when present", () => {
    const prevCwd = process.cwd();
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), "wt-cfg-"));
    try {
      process.chdir(tmp);
      const fallback = loadWebsiteConfig();
      assert.equal(fallback.site.title, "Website");
      assert.equal(fallback.docs.enabled, false);

      fs.writeFileSync(
        path.join(tmp, "generated-website.json"),
        JSON.stringify({
          site: { title: "Demo Site", url: "https://example.com", basePath: "/d", basePrefix: "/d" },
          theme: { default_mode: "dark", eco: "infra" },
          hero: { title: "Hi" },
          docs: { enabled: true, title: "Docs", pages: [] },
          i18n: { en: { a: "b" }, de: {} },
        }),
        "utf-8",
      );
      const loaded = loadWebsiteConfig();
      assert.equal(loaded.site.title, "Demo Site");
      assert.equal(loaded.theme.eco, "infra");
      assert.equal(loaded.docs.enabled, true);
    } finally {
      process.chdir(prevCwd);
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  });
});
