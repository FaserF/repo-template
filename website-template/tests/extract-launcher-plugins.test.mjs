import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { extractDemoSubRoute } from "../scripts/build-demo.mjs";
import { extractProjectReference } from "../scripts/extract-project-ref.mjs";
import { ingestWebsiteDocs } from "../scripts/ingest-docs-helper.mjs";

function createSyntheticLauncherFixture(root) {
  const pluginsDir = path.join(root, "plugins");
  const serverDir = path.join(root, "server");
  const serverTestsDir = path.join(serverDir, "tests");
  const docsDir = path.join(root, "docs");
  fs.mkdirSync(pluginsDir, { recursive: true });
  fs.mkdirSync(serverTestsDir, { recursive: true });
  fs.mkdirSync(docsDir, { recursive: true });

  const plugins = [
    {
      slug: "media-hub",
      name: "Media Hub",
      version: "1.2.0",
      description: "Unified audio playback plugin.",
      path: "media-hub",
      kind: "hybrid",
      category: "media",
      engine: "native:media-hub",
      availability: "default_on",
      platforms: ["android_tv", "android_phone", "windows", "web"],
      platform_capabilities: { android_tv: "native", android_phone: "native", windows: "remote_relay", web: "native" },
      options: { enabled: true },
      schema: { enabled: "bool" },
      secrets: ["api_token"],
      translationsEn: "configuration:\n  enabled:\n    name: Enable Media Hub\n    description: Turns on audio playback.\nsecrets:\n  api_token:\n    name: API Token\n    description: Token for remote media sync.\n",
      hasDe: true,
      hasIcon: true,
      docsMd: "# Media Hub\n\nConfigure your playlists in Settings.\n",
    },
    {
      slug: "home-core",
      name: "Home Core",
      version: "2.0.0",
      description: "Protected core launcher module.",
      path: "home-core",
      kind: "system_feature",
      category: "system",
      engine: "native:core",
      core_protected: true,
      removable: false,
      platforms: ["android_tv", "android_phone"],
      hasIcon: true,
    },
    {
      slug: "retro-games",
      name: "Retro Games",
      version: "0.9.0",
      description: "Optional arcade launcher surface.",
      path: "retro-games",
      kind: "virtual_app",
      category: "games",
      engine: "sandboxed:js",
      availability: "opt_in",
      default_enabled: false,
      platforms: ["android_tv", "windows"],
    },
    {
      slug: "voice-ui",
      name: "Voice UI",
      version: "1.0.1",
      description: "Hands-free command interface.",
      path: "voice-ui",
      kind: "interface",
      category: "ai",
      engine: "native:voice",
      availability: "opt_in",
      default_enabled: false,
      platforms: ["android_phone", "web"],
    },
  ];

  fs.writeFileSync(
    path.join(pluginsDir, "repository.json"),
    JSON.stringify({ url: "https://github.com/example/launcher", plugins: plugins.map(({ slug, name, version, description, path: p, kind, category, engine }) => ({ slug, name, version, description, path: p, kind, category, engine })) }, null, 2),
    "utf-8",
  );

  for (const p of plugins) {
    const dir = path.join(pluginsDir, p.path);
    fs.mkdirSync(path.join(dir, "translations"), { recursive: true });
    const cfgLines = [
      `name: ${p.name}`,
      `version: "${p.version}"`,
      `description: ${p.description}`,
      `kind: ${p.kind}`,
      `category: ${p.category}`,
      `engine: ${p.engine}`,
      ...(p.availability ? [`availability: ${p.availability}`] : []),
      ...(p.default_enabled !== undefined ? [`default_enabled: ${p.default_enabled}`] : []),
      ...(p.core_protected !== undefined ? [`core_protected: ${p.core_protected}`] : []),
      ...(p.removable !== undefined ? [`removable: ${p.removable}`] : []),
      `platforms: [${p.platforms.map((x) => `"${x}"`).join(", ")}]`,
    ];
    if (p.platform_capabilities) {
      cfgLines.push("platform_capabilities:");
      for (const [k, v] of Object.entries(p.platform_capabilities)) cfgLines.push(`  ${k}: ${v}`);
    }
    if (p.options) {
      cfgLines.push("options:");
      for (const [k, v] of Object.entries(p.options)) cfgLines.push(`  ${k}: ${v}`);
    }
    if (p.schema) {
      cfgLines.push("schema:");
      for (const [k, v] of Object.entries(p.schema)) cfgLines.push(`  ${k}: ${v}`);
    }
    if (p.secrets) {
      cfgLines.push("secrets:");
      for (const s of p.secrets) cfgLines.push(`  - ${s}`);
    }
    fs.writeFileSync(path.join(dir, "config.yaml"), `${cfgLines.join("\n")}\n`, "utf-8");
    if (p.translationsEn) fs.writeFileSync(path.join(dir, "translations", "en.yaml"), p.translationsEn, "utf-8");
    if (p.hasDe) fs.writeFileSync(path.join(dir, "translations", "de.yaml"), "configuration: {}\n", "utf-8");
    if (p.docsMd) fs.writeFileSync(path.join(dir, "DOCS.md"), p.docsMd, "utf-8");
    if (p.hasIcon) fs.writeFileSync(path.join(dir, "icon.svg"), '<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><circle cx="12" cy="12" r="10"/></svg>\n', "utf-8");
  }

  fs.writeFileSync(
    path.join(serverDir, "app.py"),
    '@router.get("/api/v1/search")\ndef search(): pass\n\nweb.get("/api/auth/me", handler)\n',
    "utf-8",
  );
  fs.writeFileSync(
    path.join(serverTestsDir, "test_ignored.py"),
    '@router.get("/api/should-be-ignored")\ndef ignored(): pass\n',
    "utf-8",
  );
  fs.writeFileSync(
    path.join(docsDir, "plugins.md"),
    "---\ntitle: Plugins\nnav_order: 5\n---\n\n# Plugins\n\nHand-authored overview.\n",
    "utf-8",
  );
  fs.writeFileSync(
    path.join(docsDir, "guide.md"),
    "---\ntitle: Guide\n---\n\n# Guide\n\nSee [Plugins](./plugins.md).\n",
    "utf-8",
  );

  return plugins;
}

describe("extract-launcher-plugins (synthetic fixture)", () => {
  it("extracts plugin pages, SVG icons, catalog JSON, API routes, and avoids slug collisions", () => {
    const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "launcher-plugin-docs-"));
    const sourceDir = path.join(tmpRoot, "repo");
    const docsDest = path.join(tmpRoot, "docs");
    const publicDest = path.join(tmpRoot, "public");

    try {
      const expectedPlugins = createSyntheticLauncherFixture(sourceDir);

      const result = extractProjectReference({
        sourceDir,
        docsDest,
        publicDest,
        basePrefix: "/example-launcher",
      });

      const indexPath = path.join(docsDest, "plugins", "index.md");
      assert.ok(fs.existsSync(indexPath), "Missing docs/plugins/index.md");
      assert.ok(fs.readFileSync(indexPath, "utf-8").includes("Total Plugins"));

      const catalogPath = path.join(publicDest, "demo", "plugins-catalog.json");
      assert.ok(fs.existsSync(catalogPath), "Missing public/demo/plugins-catalog.json");
      const catalog = JSON.parse(fs.readFileSync(catalogPath, "utf-8"));
      assert.equal(catalog.length, expectedPlugins.length);

      const storeCatalogPath = path.join(publicDest, "store", "catalog.json");
      assert.ok(fs.existsSync(storeCatalogPath), "Missing public/store/catalog.json");
      const storeCatalog = JSON.parse(fs.readFileSync(storeCatalogPath, "utf-8"));
      assert.equal(storeCatalog.plugins.length, expectedPlugins.length);
      assert.equal(storeCatalog.counts.plugins, expectedPlugins.length);
      assert.ok(Array.isArray(storeCatalog.audio_extensions));
      assert.ok(Array.isArray(storeCatalog.examples));
      assert.ok(storeCatalog.plugins[0].store_href.startsWith("/example-launcher/store/"));
      assert.ok(storeCatalog.plugins[0].my_href.startsWith("/example-launcher/my/?redirect=plugin&slug="));

      for (const entry of expectedPlugins) {
        const pagePath = path.join(docsDest, "plugins", `${entry.slug}.md`);
        assert.ok(fs.existsSync(pagePath), `Missing docs/plugins/${entry.slug}.md`);
        const content = fs.readFileSync(pagePath, "utf-8");
        assert.ok(content.includes("group: Plugins"));
        assert.ok(content.includes("Platform Support Matrix"));
        assert.ok(content.includes("Preset Availability Matrix"));
        assert.ok(content.includes(`plugins/${entry.path}/config.yaml`));
        if (entry.hasIcon) {
          assert.ok(fs.existsSync(path.join(publicDest, "docs-assets", "plugins", `${entry.slug}.svg`)));
        }
      }

      const mediaHubMd = fs.readFileSync(path.join(docsDest, "plugins", "media-hub.md"), "utf-8");
      assert.ok(mediaHubMd.includes("Configuration Options"));
      assert.ok(mediaHubMd.includes("Enable Media Hub"));
      assert.ok(mediaHubMd.includes("## Secrets"));
      assert.ok(mediaHubMd.includes("## Usage & Guides"));
      assert.ok(mediaHubMd.includes("Open in Marketplace"));
      assert.ok(mediaHubMd.includes("Open in App (/my/)"));

      const apiMd = fs.readFileSync(path.join(docsDest, "reference", "api-endpoints.md"), "utf-8");
      assert.ok(apiMd.includes("server/"));
      assert.ok(apiMd.includes("/api/v1/search"));
      assert.ok(apiMd.includes("/api/auth/me"));
      assert.ok(!apiMd.includes("server/tests/"));

      const dirPage = result.pages.find((p) => p.slug === "plugins");
      assert.ok(dirPage, "pages missing normalized slug 'plugins'");
      assert.equal(dirPage.url, "/example-launcher/docs/plugins/");
      assert.ok(!result.pages.some((p) => p.url.includes("/docs/plugins/index/")));
      assert.equal(result.pages.length, result.searchIndex.length);

      // Verify full ingestWebsiteDocs remaps hand-authored docs/plugins.md to plugins-overview.md.
      const ingested = ingestWebsiteDocs({
        sourceDir,
        docsCfg: { dir: "docs" },
        docsDest: path.join(tmpRoot, "ingested-docs"),
        publicDest: path.join(tmpRoot, "ingested-public"),
        basePrefix: "/example-launcher",
        repoUrl: "https://github.com/example/launcher",
        branch: "main",
      });
      const pluginSlugs = ingested.pages.filter((p) => p.slug === "plugins");
      assert.equal(pluginSlugs.length, 1, "Expected single unique 'plugins' slug");
      assert.equal(pluginSlugs[0].url, "/example-launcher/docs/plugins/");
      const overview = ingested.pages.find((p) => p.slug === "plugins-overview");
      assert.ok(overview, "Expected hand-authored docs/plugins.md remapped to plugins-overview");
      assert.equal(overview.title, "Plugins Overview");
      assert.ok(fs.existsSync(path.join(tmpRoot, "ingested-docs", "plugins-overview.md")));
      const guideMd = fs.readFileSync(path.join(tmpRoot, "ingested-docs", "guide.md"), "utf-8");
      assert.ok(guideMd.includes("/example-launcher/docs/plugins-overview/"));
    } finally {
      fs.rmSync(tmpRoot, { recursive: true, force: true });
    }
  });

  it("normalizes demo sub-routes with and without basePrefix", () => {
    assert.equal(extractDemoSubRoute("/demo/web-hub/", ""), "web-hub");
    assert.equal(extractDemoSubRoute("/demo/web-hub/", "/my-app"), "web-hub");
    assert.equal(extractDemoSubRoute("/my-app/demo/web-hub/", "/my-app"), "web-hub");
    assert.equal(extractDemoSubRoute("/demo/web-hub/settings/", "/my-app"), "web-hub/settings");
    assert.equal(extractDemoSubRoute("/demo/", "/my-app"), "");
    assert.equal(extractDemoSubRoute("/my-app/demo/", "/my-app"), "");
  });
});

const externalTestDir = process.env.LAUNCHER_TEST_DIR;
describe("extract-launcher-plugins (optional LAUNCHER_TEST_DIR)", { skip: !externalTestDir || !fs.existsSync(externalTestDir) }, () => {
  it("extracts plugins from LAUNCHER_TEST_DIR cleanly", () => {
    const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "launcher-ext-docs-"));
    try {
      const result = extractProjectReference({
        sourceDir: externalTestDir,
        docsDest: path.join(tmpRoot, "docs"),
        publicDest: path.join(tmpRoot, "public"),
        basePrefix: "/launcher",
      });
      const catalog = JSON.parse(fs.readFileSync(path.join(tmpRoot, "public", "demo", "plugins-catalog.json"), "utf-8"));
      assert.ok(catalog.length > 0, "Expected non-empty plugin catalog");
      assert.ok(result.pages.some((p) => p.slug === "plugins" && p.url === "/launcher/docs/plugins/"));
    } finally {
      fs.rmSync(tmpRoot, { recursive: true, force: true });
    }
  });
});
