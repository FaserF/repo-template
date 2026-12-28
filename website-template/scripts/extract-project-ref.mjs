import fs from "node:fs";
import path from "node:path";
import yaml from "js-yaml";
import { extractLauncherPlugins } from "./extract-launcher-plugins.mjs";
import { extractHaEcosystem } from "./extract-ha-ecosystem.mjs";

function readJson(p) {
  try { return JSON.parse(fs.readFileSync(p, "utf-8").replace(/^\uFEFF/, "")); }
  catch { return null; }
}

function readYaml(p) {
  try {
    const docs = yaml.loadAll(fs.readFileSync(p, "utf-8").replace(/^\uFEFF/, ""));
    const merged = {};
    for (const d of docs) {
      if (d && typeof d === "object") Object.assign(merged, d);
    }
    return Object.keys(merged).length > 0 ? merged : null;
  } catch { return null; }
}

function writeRefPage(docsDest, relSlug, title, body, group = "Reference", order = 70) {
  const fm = yaml.dump({ title, group, order }).trim();
  const out = path.join(docsDest, `${relSlug}.md`);
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, `---\n${fm}\n---\n\n${body.trim()}\n`, "utf-8");
  return { slug: relSlug.toLowerCase(), title, group, order, body };
}

function extractHaIntegration(sourceDir, docsDest) {
  const ccDir = path.join(sourceDir, "custom_components");
  if (!fs.existsSync(ccDir)) return [];
  const results = [];
  for (const entry of fs.readdirSync(ccDir, { withFileTypes: true })) {
    if (!entry.isDirectory()) continue;
    const compDir = path.join(ccDir, entry.name);
    const manifest = readJson(path.join(compDir, "manifest.json"));
    if (!manifest) continue;
    const hacs = readJson(path.join(sourceDir, "hacs.json"));
    const services = readYaml(path.join(compDir, "services.yaml"));
    const strings = readJson(path.join(compDir, "strings.json")) || readJson(path.join(compDir, "translations/en.json"));
    const platforms = fs.readdirSync(compDir).filter((f) => f.endsWith(".py") && !f.startsWith("_")).map((f) => f.replace(/\.py$/, ""));

    const lines = [
      `## Metadata (\`${manifest.domain || entry.name}\`)`,
      "",
      "| Field | Value |",
      "| :--- | :--- |",
      `| Name | ${manifest.name || entry.name} |`,
      `| Version | \`${manifest.version || "n/a"}\` |`,
      `| Domain | \`${manifest.domain || entry.name}\` |`,
      `| IoT Class | \`${manifest.iot_class || "n/a"}\` |`,
      `| Platforms / Modules | ${platforms.map((p) => `\`${p}\``).join(", ") || "none"} |`,
    ];
    if (hacs?.homeassistant) lines.push(`| Min Home Assistant | \`${hacs.homeassistant}\` |`);
    if (Array.isArray(manifest.requirements) && manifest.requirements.length) {
      lines.push(`| Requirements | ${manifest.requirements.map((r) => `\`${r}\``).join(", ")} |`);
    }
    if (services) {
      lines.push("", "## Services", "");
      for (const [svc, info] of Object.entries(services)) {
        const sObj = info && typeof info === "object" ? info : {};
        lines.push(`### \`${manifest.domain || entry.name}.${svc}\``);
        if (sObj.description) lines.push("", String(sObj.description));
        lines.push("", "```yaml", `service: ${manifest.domain || entry.name}.${svc}`, "```", "");
      }
    }
    if (strings?.config?.step) {
      lines.push("", "## Config Flow Steps", "");
      for (const step of Object.keys(strings.config.step)) lines.push(`- \`${step}\``);
    }
    results.push(writeRefPage(docsDest, `reference/${entry.name}`, `${manifest.name || entry.name} Reference`, lines.join("\n"), "Reference", 70));
  }
  return results;
}

function extractHaAddons(sourceDir, docsDest, publicDest) {
  const results = [];
  const catalog = [];
  for (const entry of fs.readdirSync(sourceDir, { withFileTypes: true })) {
    if (!entry.isDirectory() || entry.name.startsWith(".") || entry.name === "docs" || entry.name === "scripts") continue;
    const cfgPath = path.join(sourceDir, entry.name, "config.yaml");
    if (!fs.existsSync(cfgPath)) continue;
    const cfg = readYaml(cfgPath);
    if (!cfg || !cfg.name) continue;
    const slug = String(cfg.slug || entry.name).toLowerCase().replace(/[^a-z0-9_-]/g, "");
    const existingDocPath = path.join(docsDest, "addons", `${slug}.md`);
    if (fs.existsSync(existingDocPath)) continue;
    const lines = [
      `> ${cfg.description || cfg.name}`,
      "",
      "| Field | Value |",
      "| :--- | :--- |",
      `| Slug | \`${slug}\` |`,
      `| Version | \`${cfg.version || "n/a"}\` |`,
      `| Architectures | ${(cfg.arch || []).map((a) => `\`${a}\``).join(", ") || "all"} |`,
      `| Ingress | ${cfg.ingress ? "Yes" : "No"} |`,
      `| Startup | \`${cfg.startup || "services"}\` |`,
    ];
    if (cfg.options && typeof cfg.options === "object") {
      lines.push("", "## Options", "", "```yaml", yaml.dump(cfg.options).trim(), "```");
    }
    for (const extra of ["DOCS.md", "README.md", "CHANGELOG.md"]) {
      const p = path.join(sourceDir, entry.name, extra);
      if (fs.existsSync(p)) {
        const content = fs.readFileSync(p, "utf-8").replace(/^#\s+.+\n+/, "");
        lines.push("", `## ${extra.replace(/\.md$/, "")}`, "", content.slice(0, 6000));
      }
    }
    results.push(writeRefPage(docsDest, `addons/${slug}`, String(cfg.name), lines.join("\n"), "Add-ons", 50));
    catalog.push({
      slug,
      name: String(cfg.name),
      version: String(cfg.version || ""),
      description: String(cfg.description || ""),
      arch: cfg.arch || [],
      ingress: Boolean(cfg.ingress),
      ports: cfg.ports || {},
      options: cfg.options || {},
      schema: cfg.schema || {},
    });
  }
  if (catalog.length > 0 && publicDest) {
    const out = path.join(publicDest, "demo", "addons-catalog.json");
    if (!fs.existsSync(out)) {
      fs.mkdirSync(path.dirname(out), { recursive: true });
      fs.writeFileSync(out, `${JSON.stringify(catalog, null, 2)}\n`, "utf-8");
    }
  }
  return results;
}

function extractApiRoutes(sourceDir, docsDest) {
  const candidates = [
    path.join(sourceDir, "backend", "app", "api"),
    path.join(sourceDir, "server"),
  ].filter((d) => fs.existsSync(d));
  if (!candidates.length) return [];
  const seen = new Set();
  const rows = [];
  const routePatterns = [
    /@(?:router|app|[a-z0-9_]*routes?)\.(get|post|put|patch|delete)\(\s*r?["']([^"']+)["']/gi,
    /\bweb\.(get|post|put|patch|delete)\(\s*r?["']([^"']+)["']/gi,
    /\.router\.add_(get|post|put|patch|delete)\(\s*r?["']([^"']+)["']/gi,
  ];
  const walk = (dir) => {
    for (const e of fs.readdirSync(dir, { withFileTypes: true })) {
      if (e.name === "__pycache__" || e.name === "tests" || e.name.startsWith(".")) continue;
      const full = path.join(dir, e.name);
      if (e.isDirectory()) walk(full);
      else if (e.isFile() && e.name.endsWith(".py")) {
        const txt = fs.readFileSync(full, "utf-8");
        const rel = path.relative(sourceDir, full).replace(/\\/g, "/");
        for (const re of routePatterns) {
          re.lastIndex = 0;
          let m;
          while ((m = re.exec(txt)) !== null) {
            const method = m[1].toUpperCase();
            const routePath = m[2];
            const key = `${method} ${routePath} ${rel}`;
            if (seen.has(key)) continue;
            seen.add(key);
            rows.push(`| \`${method}\` | \`${routePath}\` | \`${rel}\` |`);
          }
        }
      }
    }
  };
  for (const dir of candidates) walk(dir);
  if (!rows.length) return [];
  const scanned = candidates.map((d) => `\`${path.relative(sourceDir, d).replace(/\\/g, "/")}/\``).join(", ");
  const body = [`Auto-extracted FastAPI and aiohttp endpoints from ${scanned}.`, "", "| Method | Path | Source |", "| :--- | :--- | :--- |", ...rows].join("\n");
  return [writeRefPage(docsDest, "reference/api-endpoints", "API Endpoints Reference", body, "Reference", 75)];
}

export async function extractProjectReference({ sourceDir, docsDest, publicDest, basePrefix = "", siteUrl = "", storeCfg = null, repoUrl = "" }) {
  const isHaMode = storeCfg?.mode === "ha-ecosystem";
  const pluginStoreRes = isHaMode
    ? await extractHaEcosystem(sourceDir, docsDest, publicDest, basePrefix, { siteUrl, storeCfg, repoUrl })
    : extractLauncherPlugins(sourceDir, docsDest, publicDest, basePrefix, { siteUrl, storeCfg });
  const pluginPages = Array.isArray(pluginStoreRes) ? pluginStoreRes : pluginStoreRes.pages;
  const storeMeta = Array.isArray(pluginStoreRes) ? null : pluginStoreRes.storeMeta;
  const extracted = [
    ...pluginPages,
    ...(isHaMode ? [] : extractHaIntegration(sourceDir, docsDest)),
    ...(isHaMode ? [] : extractHaAddons(sourceDir, docsDest, publicDest)),
    ...extractApiRoutes(sourceDir, docsDest),
  ];
  const pages = [];
  const searchIndex = [];
  for (const r of extracted) {
    const url = `${basePrefix}/docs/${r.slug}/`.replace(/\/+/g, "/");
    pages.push({
      slug: r.slug,
      title: r.title,
      ...(r.description ? { description: r.description } : {}),
      group: r.group,
      url,
      order: r.order,
    });
    searchIndex.push({
      title: r.title,
      group: r.group,
      url,
      excerpt: r.body.replace(/```[\s\S]*?```/g, " ").replace(/[#*_>`[\]|()]/g, " ").replace(/\s+/g, " ").trim().slice(0, 220),
    });
  }
  return { pages, searchIndex, storeMeta };
}
