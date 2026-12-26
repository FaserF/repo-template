import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { extractProjectReference } from "./extract-project-ref.mjs";

const sourceDir = "/root/GitHub/smarthome-launcher";
const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "launcher-plugin-docs-"));
const docsDest = path.join(tmpRoot, "docs");
const publicDest = path.join(tmpRoot, "public");

try {
  const repoIndex = JSON.parse(
    fs.readFileSync(path.join(sourceDir, "plugins", "repository.json"), "utf-8"),
  );
  const expectedPlugins = repoIndex.plugins;
  assert.ok(expectedPlugins.length >= 36, `Expected >= 36 plugins, found ${expectedPlugins.length}`);

  const result = extractProjectReference({
    sourceDir,
    docsDest,
    publicDest,
    basePrefix: "/smarthome-launcher",
  });

  // Verify index page and catalog JSON.
  const indexPath = path.join(docsDest, "plugins", "index.md");
  assert.ok(fs.existsSync(indexPath), "Missing docs/plugins/index.md");
  const indexContent = fs.readFileSync(indexPath, "utf-8");
  assert.ok(indexContent.includes("Plugins Directory"), "index.md missing title");
  assert.ok(indexContent.includes("Total Plugins"), "index.md missing counts table");

  const catalogPath = path.join(publicDest, "demo", "plugins-catalog.json");
  assert.ok(fs.existsSync(catalogPath), "Missing public/demo/plugins-catalog.json");
  const catalog = JSON.parse(fs.readFileSync(catalogPath, "utf-8"));
  assert.equal(catalog.length, expectedPlugins.length, "Catalog count mismatch");

  let iconCount = 0;
  for (const entry of expectedPlugins) {
    const slug = entry.slug.toLowerCase().replace(/[^a-z0-9_-]/g, "");
    const pagePath = path.join(docsDest, "plugins", `${slug}.md`);
    assert.ok(fs.existsSync(pagePath), `Missing docs/plugins/${slug}.md`);
    const content = fs.readFileSync(pagePath, "utf-8");
    assert.ok(content.includes('group: Plugins'), `${slug}.md missing group: Plugins`);
    assert.ok(content.includes("order: 40"), `${slug}.md missing order: 40`);
    assert.ok(content.includes("Platform Support Matrix"), `${slug}.md missing platform matrix`);
    assert.ok(content.includes("Preset Availability Matrix"), `${slug}.md missing preset matrix`);
    assert.ok(content.includes(`plugins/${entry.path || entry.slug}/config.yaml`), `${slug}.md missing source link`);

    const srcIcon = path.join(sourceDir, "plugins", entry.path || entry.slug, "icon.svg");
    if (fs.existsSync(srcIcon)) {
      const destIcon = path.join(publicDest, "docs-assets", "plugins", `${slug}.svg`);
      assert.ok(fs.existsSync(destIcon), `Missing copied icon for ${slug}`);
      iconCount++;
    }
  }

  // Verify sample rich content for media-hub.
  const mediaHubMd = fs.readFileSync(path.join(docsDest, "plugins", "media-hub.md"), "utf-8");
  assert.ok(mediaHubMd.includes("Configuration Options"), "media-hub.md missing config options");
  assert.ok(mediaHubMd.includes("Enable Media Hub"), "media-hub.md missing en.yaml label enrichment");
  assert.ok(mediaHubMd.includes("## Secrets"), "media-hub.md missing secrets section");
  assert.ok(mediaHubMd.includes("## Usage & Guides"), "media-hub.md missing DOCS.md enrichment");

  // Verify API endpoints extraction from server/.
  const apiPath = path.join(docsDest, "reference", "api-endpoints.md");
  assert.ok(fs.existsSync(apiPath), "Missing docs/reference/api-endpoints.md");
  const apiMd = fs.readFileSync(apiPath, "utf-8");
  assert.ok(apiMd.includes("server/"), "api-endpoints.md did not scan server/");
  assert.ok(apiMd.includes("/api/v1/search"), "api-endpoints.md missing FastAPI route");
  assert.ok(apiMd.includes("/api/auth/me") || apiMd.includes("/api/v1/accounts"), "api-endpoints.md missing aiohttp route");
  assert.ok(!apiMd.includes("server/tests/"), "api-endpoints.md should exclude server/tests/");

  // Verify searchIndex & pages include plugins and API reference.
  assert.ok(result.pages.some((p) => p.slug === "plugins/index"), "pages missing plugins/index");
  assert.ok(result.pages.some((p) => p.slug === "reference/api-endpoints"), "pages missing api-endpoints");
  assert.equal(result.pages.length, result.searchIndex.length, "pages/searchIndex length mismatch");

  console.log(
    `OK: ${catalog.length} plugins extracted, ${iconCount} SVG icons copied, ${result.pages.length} total pages, api-endpoints generated.`,
  );
} finally {
  fs.rmSync(tmpRoot, { recursive: true, force: true });
}
