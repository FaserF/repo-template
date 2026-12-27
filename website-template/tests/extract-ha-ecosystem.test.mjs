import assert from "node:assert/strict";
import fs from "node:fs";
import os from "node:os";
import path from "node:path";
import { describe, it } from "node:test";
import { extractProjectReference } from "../scripts/extract-project-ref.mjs";
import { ingestWebsiteDocs } from "../scripts/ingest-docs-helper.mjs";
import { loadFleetHaIntegrations } from "../scripts/extract-ha-github.mjs";

function createSyntheticHaFixture(tmpRoot) {
  const sourceDir = path.join(tmpRoot, "hassio-addons");
  const reposDir = path.join(tmpRoot, "repos");
  fs.mkdirSync(path.join(sourceDir, "shielddns", "translations"), { recursive: true });
  fs.mkdirSync(path.join(sourceDir, "docs", "addons"), { recursive: true });
  fs.writeFileSync(
    path.join(sourceDir, "shielddns", "config.yaml"),
    [
      "name: ShieldDNS",
      "version: '1.2.3'",
      "slug: shielddns",
      "description: Privacy DNS proxy",
      "stage: stable",
      "ingress: true",
      "ingress_port: 8080",
      "arch:",
      "  - amd64",
      "  - aarch64",
      "options:",
      "  log_level: info",
      "schema:",
      "  log_level: list(debug|info|warn)",
    ].join("\n"),
    "utf-8",
  );
  fs.writeFileSync(
    path.join(sourceDir, "shielddns", "translations", "en.yaml"),
    "configuration:\n  log_level:\n    name: Log Level\n    description: Verbosity\n",
    "utf-8",
  );
  fs.writeFileSync(path.join(sourceDir, "shielddns", "DOCS.md"), "# ShieldDNS\n\n## Setup\n\nInstall cleanly.\n", "utf-8");
  fs.writeFileSync(path.join(sourceDir, "shielddns", "icon.png"), "PNG", "utf-8");
  fs.writeFileSync(path.join(sourceDir, "docs", "addons", "shielddns.md"), "# Duplicate\n", "utf-8");
  fs.writeFileSync(path.join(sourceDir, "docs", "support.md"), "# Support\n\nHelp.\n", "utf-8");

  const fleetPath = path.join(tmpRoot, "fleet.yml");
  fs.writeFileSync(
    fleetPath,
    [
      "version: 1",
      "owner: FaserF",
      "repos:",
      "  - name: ha-openwrt",
      "    type: ha-integration",
      "    eco: ha",
      "  - name: hass-valetudo",
      "    type: ha-integration",
      "    eco: ha",
      "    fork: true",
      "  - name: ha-private-secret",
      "    type: ha-integration",
      "    eco: ha",
      "    visibility: private",
    ].join("\n"),
    "utf-8",
  );

  // Local sibling checkouts for deterministic testing
  fs.mkdirSync(path.join(reposDir, "ha-openwrt", "custom_components", "openwrt"), { recursive: true });
  fs.writeFileSync(
    path.join(reposDir, "ha-openwrt", "hacs.json"),
    JSON.stringify({ name: "OpenWrt", homeassistant: "2025.1.0" }),
    "utf-8",
  );
  fs.writeFileSync(
    path.join(reposDir, "ha-openwrt", "custom_components", "openwrt", "manifest.json"),
    JSON.stringify({ domain: "openwrt", name: "OpenWrt", version: "2.1.0", iot_class: "local_polling", config_flow: true, requirements: ["aiohttp>=3.9"] }),
    "utf-8",
  );
  fs.writeFileSync(path.join(reposDir, "ha-openwrt", "custom_components", "openwrt", "sensor.py"), "# sensor\n", "utf-8");
  fs.writeFileSync(
    path.join(reposDir, "ha-openwrt", "custom_components", "openwrt", "strings.json"),
    JSON.stringify({ config: { step: { user: { data: { host: "Host" }, data_description: { host: "Router IP" } } } } }),
    "utf-8",
  );
  fs.writeFileSync(
    path.join(reposDir, "ha-openwrt", "custom_components", "openwrt", "services.yaml"),
    "reboot:\n  name: Reboot\n  description: Reboot router\n",
    "utf-8",
  );
  fs.writeFileSync(path.join(reposDir, "ha-openwrt", "README.md"), "# OpenWrt\n\nManage OpenWrt routers.\n", "utf-8");

  fs.mkdirSync(path.join(reposDir, "hass-valetudo", "custom_components", "valetudo"), { recursive: true });
  fs.writeFileSync(
    path.join(reposDir, "hass-valetudo", "custom_components", "valetudo", "manifest.json"),
    JSON.stringify({ domain: "valetudo", name: "Valetudo", version: "1.0.0", iot_class: "local_push" }),
    "utf-8",
  );

  return { sourceDir, reposDir, fleetPath };
}

describe("extract-ha-ecosystem unified store", () => {
  it("loads fleet ha-integration entries including forks and excluding private repos", () => {
    const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "ha-fleet-test-"));
    try {
      const { fleetPath } = createSyntheticHaFixture(tmpRoot);
      const list = loadFleetHaIntegrations({ fleetPath, includeForks: true });
      assert.deepEqual(list.map((r) => r.name), ["ha-openwrt", "hass-valetudo"]);
      assert.equal(list.find((r) => r.name === "hass-valetudo").fork, true);
      const noForks = loadFleetHaIntegrations({ fleetPath, includeForks: false });
      assert.deepEqual(noForks.map((r) => r.name), ["ha-openwrt"]);
    } finally {
      fs.rmSync(tmpRoot, { recursive: true, force: true });
    }
  });

  it("emits canonical public/store/catalog.json with add-ons + integrations and skips docs/addons/*.md", async () => {
    const tmpRoot = fs.mkdtempSync(path.join(os.tmpdir(), "ha-store-test-"));
    const prevLocal = process.env.STORE_LOCAL_REPOS_DIR;
    const prevOffline = process.env.STORE_OFFLINE;
    try {
      const { sourceDir, reposDir, fleetPath } = createSyntheticHaFixture(tmpRoot);
      process.env.STORE_LOCAL_REPOS_DIR = reposDir;
      process.env.STORE_OFFLINE = "1";
      const publicDest = path.join(tmpRoot, "public");
      const docsDest = path.join(tmpRoot, "docs");
      const storeCfg = {
        enabled: true,
        mode: "ha-ecosystem",
        github_owner: "FaserF",
        include_forks: true,
        fleet_manifest: fleetPath,
        addon_repo_url: "https://github.com/FaserF/hassio-addons",
        demo_configurator_base: "/demo/?addon=",
      };

      const res = await extractProjectReference({
        sourceDir,
        docsDest,
        publicDest,
        basePrefix: "/hassio-addons",
        siteUrl: "https://faserf.github.io/hassio-addons",
        storeCfg,
        repoUrl: "https://github.com/FaserF/hassio-addons",
      });

      assert.equal(res.pages.length, 0);
      assert.ok(!fs.existsSync(path.join(docsDest, "addons", "shielddns.md")));
      const catalog = JSON.parse(fs.readFileSync(path.join(publicDest, "store", "catalog.json"), "utf-8"));
      assert.equal(catalog.mode, "ha-ecosystem");
      assert.equal(catalog.counts.addons, 1);
      assert.equal(catalog.counts.integrations, 2);
      assert.equal(catalog.counts.ingress, 1);
      assert.equal(catalog.counts.hacs, 1);

      const addon = catalog.plugins.find((p) => p.slug === "shielddns");
      assert.equal(addon.item_type, "addon");
      assert.equal(addon.demo_href, "/hassio-addons/demo/?addon=shielddns");
      assert.match(addon.supervisor_addon_slug, /^[a-f0-9]{8}_shielddns$/);
      assert.match(addon.my_ha_addon_url, /supervisor_addon\/\?addon=[a-f0-9]{8}_shielddns/);
      assert.match(addon.my_ha_repo_url, /supervisor_add_addon_repository/);
      assert.match(addon.docs_html, /<h3>Setup<\/h3>/);
      assert.equal(addon.icon, "/hassio-addons/docs-assets/store/shielddns.png");

      const fork = catalog.plugins.find((p) => p.slug === "hass-valetudo");
      assert.equal(fork.item_type, "integration");
      assert.equal(fork.is_fork, true);
      assert.match(fork.my_ha_url, /hacs_repository.*hass-valetudo/);

      const openwrt = catalog.plugins.find((p) => p.slug === "ha-openwrt");
      assert.equal(openwrt.hacs, true);
      assert.equal(openwrt.config_flow, true);
      assert.match(openwrt.my_ha_config_flow_url, /config_flow_start\/\?domain=openwrt/);
      assert.match(openwrt.my_ha_integration_url, /integration\/\?domain=openwrt/);
      assert.equal(openwrt.min_ha_version, "2025.1.0");
      assert.deepEqual(openwrt.platforms, ["sensor"]);
      assert.ok(openwrt.config_options.some((o) => o.key === "host" && o.flow === "setup"));
      assert.ok(openwrt.services.some((s) => s.service === "openwrt.reboot"));

      const ingested = await ingestWebsiteDocs({
        sourceDir,
        docsCfg: { dir: "docs" },
        docsDest: path.join(tmpRoot, "ingested-docs"),
        publicDest: path.join(tmpRoot, "ingested-public"),
        basePrefix: "/hassio-addons",
        storeCfg,
        repoUrl: "https://github.com/FaserF/hassio-addons",
        branch: "master",
      });
      assert.ok(ingested.pages.some((p) => p.slug === "support"));
      assert.ok(!ingested.pages.some((p) => p.slug.startsWith("addons/")));
    } finally {
      if (prevLocal === undefined) delete process.env.STORE_LOCAL_REPOS_DIR; else process.env.STORE_LOCAL_REPOS_DIR = prevLocal;
      if (prevOffline === undefined) delete process.env.STORE_OFFLINE; else process.env.STORE_OFFLINE = prevOffline;
      fs.rmSync(tmpRoot, { recursive: true, force: true });
    }
  });
});
