import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { extractProjectReference } from "../scripts/extract-project-ref.mjs";
import { extractDemoSubRoute } from "../scripts/build-demo.mjs";
import { ingestWebsiteDocs } from "../scripts/ingest-docs-helper.mjs";

function createSyntheticLauncherFixture(sourceDir) {
  const pluginsDir = path.join(sourceDir, "plugins");
  fs.mkdirSync(path.join(pluginsDir, "media-hub", "translations"), { recursive: true });
  fs.mkdirSync(path.join(pluginsDir, "audio-extensions"), { recursive: true });
  fs.mkdirSync(path.join(pluginsDir, "examples", "demo-ex"), { recursive: true });

  fs.writeFileSync(
    path.join(pluginsDir, "repository.json"),
    JSON.stringify({
      name: "Test Official Plugins",
      url: "https://github.com/example/launcher",
      schema_version: "2.1",
      audio_extensions_index: "audio-extensions/index.json",
      plugins: [
        { slug: "media-hub", name: "Media Hub", version: "2.0.0", path: "media-hub", kind: "hybrid", category: "media" },
      ],
    }),
    "utf-8",
  );
  fs.writeFileSync(
    path.join(pluginsDir, "media-hub", "config.yaml"),
    'slug: media-hub\nname: Media Hub\nversion: "2.0.0"\nschema_version: "2.1"\ndescription: Native media\nkind: hybrid\ncategory: media\nbuiltin: true\nremovable: true\ndefault_enabled: true\nplatforms:\n  - android_tv\n  - web\noptions:\n  enabled: true\nschema:\n  enabled: bool\nsecrets:\n  - token\n',
    "utf-8",
  );
  fs.writeFileSync(path.join(pluginsDir, "media-hub", "DOCS.md"), "# Media Hub\n\n## Usage\n\nUse `media-hub` cleanly.\n", "utf-8");
  fs.writeFileSync(path.join(pluginsDir, "media-hub", "icon.svg"), '<svg xmlns="http://www.w3.org/2000/svg"></svg>', "utf-8");
  fs.writeFileSync(path.join(pluginsDir, "media-hub", "translations", "en.yaml"), "configuration:\n  enabled:\n    name: Enable Media Hub\n    description: Toggle\n", "utf-8");
  fs.writeFileSync(path.join(pluginsDir, "audio-extensions", "index.json"), JSON.stringify({ extensions: [{ id: "spotify-bridge", name: "Spotify", version: "2.0.0" }] }), "utf-8");
  fs.writeFileSync(path.join(pluginsDir, "examples", "demo-ex", "config.yaml"), 'slug: demo-ex\nname: Demo Example\nversion: "2.0.0"\ndescription: Example\n', "utf-8");

  fs.mkdirSync(path.join(sourceDir, "docs"), { recursive: true });
  fs.writeFileSync(path.join(sourceDir, "docs", "plugins.md"), "# Plugins Overview\n\nGuide text.\n", "utf-8");
  fs.writeFileSync(path.join(sourceDir, "docs", "guide.md"), "# Guide\n\nSee [plugins](./plugins.md).\n", "utf-8");
}

describe("extract-launcher-plugins v2.0 clean-slate", () => {
  it("emits ONLY public/store/catalog.json with rendered docs_html and no legacy duplicates", async () => {
    const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "launcher-v2-docs-"));
    const sourceDir = path.join(tmpRoot, "repo");
    const docsDest = path.join(tmpRoot, "docs");
    const publicDest = path.join(tmpRoot, "public");

    try {
      createSyntheticLauncherFixture(sourceDir);
      const res = await extractProjectReference({
        sourceDir,
        docsDest,
        publicDest,
        basePrefix: "/example-launcher",
        siteUrl: "https://example.github.io/example-launcher",
      });

      const storeCatalogPath = path.join(publicDest, "store", "catalog.json");
      const legacyCatalogPath = path.join(publicDest, "demo", "plugins-catalog.json");
      assert.ok(fs.existsSync(storeCatalogPath), "Missing public/store/catalog.json");
      assert.ok(!fs.existsSync(legacyCatalogPath), "Legacy plugins-catalog.json must NOT be emitted");
      assert.ok(!fs.existsSync(path.join(docsDest, "plugins", "media-hub.md")), "Duplicate docs/plugins/*.md must NOT be generated");

      const store = JSON.parse(fs.readFileSync(storeCatalogPath, "utf-8"));
      assert.equal(store.schema_version, "2.1");
      assert.equal(store.plugins.length, 1);
      assert.equal(store.audio_extensions.length, 1);
      assert.equal(store.examples.length, 1);
      const mh = store.plugins[0];
      assert.equal(mh.store_href, "/example-launcher/store/media-hub/");
      assert.equal(mh.docs_href, mh.store_href);
      assert.match(mh.docs_html, /<h3>Usage<\/h3>/);
      assert.match(mh.docs_html, /<code>media-hub<\/code>/);
      assert.equal(res.pages.length, 1);
      assert.equal(res.pages[0].slug, "reference/plugins-catalog");

      const ingested = await ingestWebsiteDocs({
        sourceDir,
        docsCfg: { dir: "docs" },
        docsDest: path.join(tmpRoot, "ingested-docs"),
        publicDest: path.join(tmpRoot, "ingested-public"),
        basePrefix: "/example-launcher",
        repoUrl: "https://github.com/example/launcher",
        branch: "main",
      });
      assert.ok(ingested.pages.some((p) => p.slug === "plugins-overview"));
    } finally {
      fs.rmSync(tmpRoot, { recursive: true, force: true });
    }
  });

  it("normalizes demo sub-routes with and without basePrefix", () => {
    assert.equal(extractDemoSubRoute("/demo/web-hub/", ""), "web-hub");
    assert.equal(extractDemoSubRoute("/demo/web-hub/", "/my-app"), "web-hub");
    assert.equal(extractDemoSubRoute("/my-app/demo/web-hub/", "/my-app"), "web-hub");
  });
});
