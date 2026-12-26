import fs from "node:fs";
import path from "node:path";
import yaml from "js-yaml";

const PLATFORMS = [
  { id: "android_tv", label: "Android TV" },
  { id: "android_phone", label: "Android Phone" },
  { id: "windows", label: "Windows Desktop" },
  { id: "web", label: "Web PWA" },
];
const PRESETS = ["minimal_standalone", "default", "faserf_default"];
const MODE_LABELS = { native: "Native", remote_relay: "Remote Relay", unsupported: "Unsupported" };

function readJson(p) {
  try { return JSON.parse(fs.readFileSync(p, "utf-8").replace(/^\uFEFF/, "")); } catch { return null; }
}

function readYaml(p) {
  try {
    const merged = {};
    for (const d of yaml.loadAll(fs.readFileSync(p, "utf-8").replace(/^\uFEFF/, ""))) {
      if (d && typeof d === "object") Object.assign(merged, d);
    }
    return Object.keys(merged).length > 0 ? merged : null;
  } catch { return null; }
}

const escapeCell = (value) => String(value ?? "").replace(/\r?\n/g, " ").replace(/\|/g, "\\|").trim();

function formatDefault(value) {
  if (value === undefined) return "—";
  if (value === null) return "`null`";
  if (typeof value === "string") return value === "" ? '`""`' : `\`${escapeCell(value)}\``;
  return `\`${escapeCell(typeof value === "object" ? JSON.stringify(value) : value)}\``;
}

function availabilityInfo(cfg) {
  if (cfg.core_protected === true || cfg.removable === false) return { id: "core_os", label: "Core OS" };
  const raw = typeof cfg.availability === "string" ? cfg.availability.trim().toLowerCase() : "";
  const isOptIn = raw === "opt_in" || (raw !== "default_on" && cfg.default_enabled === false);
  return isOptIn ? { id: "opt_in", label: "Opt-in" } : { id: "default_on", label: "Built-in (default on)" };
}

function resolvePlatformMode(cfg, platformId) {
  const mode = typeof cfg.platform_capabilities?.[platformId] === "string"
    ? cfg.platform_capabilities[platformId].trim().toLowerCase() : "";
  if (mode in MODE_LABELS) return mode;
  const platforms = Array.isArray(cfg.platforms) && cfg.platforms.length > 0
    ? cfg.platforms.map((p) => String(p).trim().toLowerCase()) : PLATFORMS.map((p) => p.id);
  return platforms.includes(platformId) ? "native" : "unsupported";
}

function resolvePresetEnabled(cfg, presetId) {
  return typeof cfg.preset_defaults?.[presetId] === "boolean"
    ? cfg.preset_defaults[presetId] : cfg.default_enabled !== false;
}

function writePage(docsDest, relSlug, title, body, group = "Plugins", order = 40) {
  const fm = yaml.dump({ title, group, order }).trim();
  const out = path.join(docsDest, `${relSlug}.md`);
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, `---\n${fm}\n---\n\n${body.trim()}\n`, "utf-8");
  return { slug: relSlug.toLowerCase(), title, group, order, body };
}

function buildConfigSection(cfg, trEn, hasDe) {
  const options = cfg.options && typeof cfg.options === "object" ? cfg.options : {};
  const schema = cfg.schema && typeof cfg.schema === "object" ? cfg.schema : {};
  const keys = Array.from(new Set([...Object.keys(schema), ...Object.keys(options)]));
  if (!keys.length) return [];
  const trConfig = trEn?.configuration && typeof trEn.configuration === "object" ? trEn.configuration : {};
  const lines = [
    "## Configuration Options", "",
    "| Option | Label | Type | Default | Description |",
    "| :--- | :--- | :--- | :--- | :--- |",
  ];
  for (const key of keys) {
    const entry = trConfig[key] && typeof trConfig[key] === "object" ? trConfig[key] : {};
    const type = schema[key] !== undefined ? `\`${escapeCell(schema[key])}\`` : "—";
    lines.push(`| \`${escapeCell(key)}\` | ${escapeCell(entry.name || key)} | ${type} | ${formatDefault(options[key])} | ${escapeCell(entry.description || "—")} |`);
  }
  if (hasDe) lines.push("", "_German (`de`) translations are available for this plugin._");
  return lines;
}

function buildSecretsSection(cfg, trEn) {
  const secrets = Array.isArray(cfg.secrets) ? cfg.secrets.filter(Boolean) : [];
  if (!secrets.length) return [];
  const trSecrets = trEn?.secrets && typeof trEn.secrets === "object" ? trEn.secrets : {};
  return [
    "## Secrets", "",
    "| Key | Label | Description |",
    "| :--- | :--- | :--- |",
    ...secrets.map((key) => {
      const e = trSecrets[key] && typeof trSecrets[key] === "object" ? trSecrets[key] : {};
      return `| \`${escapeCell(key)}\` | ${escapeCell(e.name || key)} | ${escapeCell(e.description || "Stored encrypted in the platform secret vault.")} |`;
    }),
  ];
}

function buildListSection(heading, items) {
  const clean = Array.isArray(items) ? items.map((i) => String(i).trim()).filter(Boolean) : [];
  return clean.length ? [`## ${heading}`, "", ...clean.map((i) => `- \`${escapeCell(i)}\``)] : [];
}

function buildPluginPage({ slug, cfg, entry, relPath, repoUrl, trEn, hasDe, hasIcon, docsMd, basePrefix }) {
  const name = String(cfg.name || entry.name || slug);
  const version = String(cfg.version || entry.version || "0.0.0");
  const description = String(cfg.description || entry.description || name);
  const kind = String(cfg.kind || entry.kind || "hybrid");
  const category = String(cfg.category || entry.category || "general");
  const engine = String(cfg.engine || entry.engine || "sandboxed:js");
  const removable = cfg.removable !== undefined ? Boolean(cfg.removable) : !Boolean(cfg.builtin);
  const avail = availabilityInfo(cfg);
  const companionReqs = Array.isArray(cfg.companion_requirements)
    ? cfg.companion_requirements.map((r) => String(r).trim()).filter(Boolean) : [];

  const platformModes = Object.fromEntries(PLATFORMS.map((p) => [p.id, resolvePlatformMode(cfg, p.id)]));
  const presetDefaults = Object.fromEntries(PRESETS.map((id) => [id, resolvePresetEnabled(cfg, id)]));

  const lines = [];
  if (hasIcon) {
    lines.push(`![${escapeCell(name)} icon](${`${basePrefix}/docs-assets/plugins/${slug}.svg`.replace(/\/+/g, "/")})`, "");
  }
  lines.push(
    `> ${description}`, "",
    "| Field | Value |", "| :--- | :--- |",
    `| Slug | \`${escapeCell(slug)}\` |`,
    `| Version | \`${escapeCell(version)}\` |`,
    `| Kind | \`${escapeCell(kind)}\` |`,
    `| Category | \`${escapeCell(category)}\` |`,
    `| Availability | **${avail.label}** |`,
    `| Engine | \`${escapeCell(engine)}\` |`,
    `| Removable | ${removable ? "Yes" : "No"} |`, "",
    "## Platform Support Matrix", "",
    "| Platform | Mode |", "| :--- | :--- |",
    ...PLATFORMS.map((p) => `| ${p.label} | ${MODE_LABELS[platformModes[p.id]]} |`),
  );
  if (companionReqs.length) {
    lines.push("", `**Companion Requirements:** ${companionReqs.map((r) => `\`${escapeCell(r)}\``).join(", ")}`);
  }
  lines.push(
    "", "## Preset Availability Matrix", "",
    "| Preset | Default State |", "| :--- | :--- |",
    ...PRESETS.map((id) => `| \`${id}\` | ${presetDefaults[id] ? "Enabled" : "Disabled"} |`),
  );
  for (const sec of [
    buildConfigSection(cfg, trEn, hasDe),
    buildSecretsSection(cfg, trEn),
    buildListSection("Permissions", cfg.permissions),
    buildListSection("Allowed Domains", cfg.allowed_domains),
    buildListSection("Facets", cfg.facets),
    buildListSection("Capabilities", cfg.capabilities),
  ]) {
    if (sec.length) lines.push("", ...sec);
  }
  if (docsMd) {
    const stripped = docsMd.replace(/^\uFEFF/, "").replace(/^#\s+.+\r?\n+/, "").trim();
    if (stripped) lines.push("", "## Usage & Guides", "", stripped.slice(0, 12000));
  }
  const configRel = `plugins/${relPath}/config.yaml`.replace(/\\/g, "/");
  const sourceLink = repoUrl ? `[${configRel}](${repoUrl.replace(/\/+$/, "")}/blob/main/${configRel})` : `\`${configRel}\``;
  lines.push("", "## Source", "", `- Manifest: ${sourceLink}`);

  return {
    name, version, description, kind, category, engine, removable,
    availability: avail.label, availabilityId: avail.id,
    platformModes, presetDefaults, companionRequirements: companionReqs,
    hasDe, hasIcon, body: lines.join("\n"),
  };
}

function buildDirectoryIndex(catalog, basePrefix) {
  const byKind = new Map();
  for (const item of catalog) {
    if (!byKind.has(item.kind)) byKind.set(item.kind, []);
    byKind.get(item.kind).push(item);
  }
  const count = (id) => catalog.filter((c) => c.availability_id === id).length;
  const lines = [
    `SmartHome Launcher ships **${catalog.length}** plugins across **${byKind.size}** kinds.`, "",
    "| Metric | Count |", "| :--- | :--- |",
    `| Total Plugins | ${catalog.length} |`,
    `| Core OS | ${count("core_os")} |`,
    `| Built-in (default on) | ${count("default_on")} |`,
    `| Opt-in | ${count("opt_in")} |`,
  ];
  for (const [kind, items] of [...byKind.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
    lines.push(
      "", `## \`${escapeCell(kind)}\` (${items.length})`, "",
      "| Plugin | Availability | Platforms | Description |",
      "| :--- | :--- | :--- | :--- |",
    );
    for (const item of items) {
      const pageUrl = `${basePrefix}/docs/plugins/${item.slug}/`.replace(/\/+/g, "/");
      const badges = PLATFORMS
        .filter((p) => item.platform_modes[p.id] !== "unsupported")
        .map((p) => `${p.label}${item.platform_modes[p.id] === "remote_relay" ? " (Relay)" : ""}`)
        .join(", ");
      lines.push(`| [${escapeCell(item.name)}](${pageUrl}) | ${item.availability} | ${badges || "None"} | ${escapeCell(item.description)} |`);
    }
  }
  return lines.join("\n");
}

/**
 * Extracts Home-Assistant-style plugin documentation pages, icon assets,
 * directory overview, and client-side catalog JSON from `plugins/repository.json`.
 */
export function extractLauncherPlugins(sourceDir, docsDest, publicDest, basePrefix = "") {
  const pluginsDir = path.join(sourceDir, "plugins");
  const repo = readJson(path.join(pluginsDir, "repository.json"));
  if (!repo || !Array.isArray(repo.plugins) || !repo.plugins.length) return [];

  const repoUrl = typeof repo.url === "string" && repo.url.startsWith("https://github.com/") ? repo.url : "";
  const results = [];
  const catalog = [];

  for (const entry of repo.plugins) {
    if (!entry || typeof entry !== "object") continue;
    const rawSlug = String(entry.slug || "").trim();
    const relPath = String(entry.path || rawSlug).replace(/^\/+|\/+$/g, "");
    const slug = rawSlug.toLowerCase().replace(/[^a-z0-9_-]/g, "");
    if (!slug || !relPath || relPath.includes("..")) continue;

    const pluginDir = path.join(pluginsDir, relPath);
    const cfg = readYaml(path.join(pluginDir, "config.yaml"));
    if (!cfg) continue;

    const trEn = readYaml(path.join(pluginDir, "translations", "en.yaml"));
    const hasDe = fs.existsSync(path.join(pluginDir, "translations", "de.yaml"));
    const docsPath = path.join(pluginDir, "DOCS.md");
    const docsMd = fs.existsSync(docsPath) ? fs.readFileSync(docsPath, "utf-8") : "";

    const iconSrc = path.join(pluginDir, "icon.svg");
    const hasIcon = Boolean(fs.existsSync(iconSrc) && publicDest);
    if (hasIcon) {
      const iconDest = path.join(publicDest, "docs-assets", "plugins", `${slug}.svg`);
      fs.mkdirSync(path.dirname(iconDest), { recursive: true });
      fs.copyFileSync(iconSrc, iconDest);
    }

    const built = buildPluginPage({ slug, cfg, entry, relPath, repoUrl, trEn, hasDe, hasIcon, docsMd, basePrefix });
    results.push(writePage(docsDest, `plugins/${slug}`, built.name, built.body, "Plugins", 40));
    catalog.push({
      slug, name: built.name, version: built.version, description: built.description,
      kind: built.kind, category: built.category, engine: built.engine, removable: built.removable,
      availability: built.availability, availability_id: built.availabilityId,
      platform_modes: built.platformModes, preset_defaults: built.presetDefaults,
      companion_requirements: built.companionRequirements,
      facets: Array.isArray(cfg.facets) ? cfg.facets : [],
      capabilities: Array.isArray(cfg.capabilities) ? cfg.capabilities : [],
      permissions: Array.isArray(cfg.permissions) ? cfg.permissions : [],
      has_de: hasDe,
      icon: hasIcon ? `${basePrefix}/docs-assets/plugins/${slug}.svg`.replace(/\/+/g, "/") : null,
      url: `${basePrefix}/docs/plugins/${slug}/`.replace(/\/+/g, "/"),
    });
  }

  if (!results.length) return [];
  const dirEntry = writePage(docsDest, "plugins/index", "Plugins Directory", buildDirectoryIndex(catalog, basePrefix), "Plugins", 39);
  dirEntry.slug = "plugins";
  results.unshift(dirEntry);
  if (publicDest) {
    const catalogOut = path.join(publicDest, "demo", "plugins-catalog.json");
    fs.mkdirSync(path.dirname(catalogOut), { recursive: true });
    fs.writeFileSync(catalogOut, `${JSON.stringify(catalog, null, 2)}\n`, "utf-8");
  }
  return results;
}
