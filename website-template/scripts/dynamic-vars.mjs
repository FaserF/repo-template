import fs from "node:fs";
import path from "node:path";
import yaml from "js-yaml";

function readJsonSafe(filePath) {
  try {
    return JSON.parse(fs.readFileSync(filePath, "utf-8").replace(/^\uFEFF/, ""));
  } catch {
    return null;
  }
}

function readYamlSafe(filePath) {
  try {
    const docs = yaml.loadAll(fs.readFileSync(filePath, "utf-8").replace(/^\uFEFF/, ""));
    const merged = {};
    for (const d of docs) {
      if (d && typeof d === "object") Object.assign(merged, d);
    }
    return Object.keys(merged).length > 0 ? merged : null;
  } catch {
    return null;
  }
}

function collectVirtualAppMetrics(sourceDir, plugins = []) {
  const demoData = readJsonSafe(path.join(sourceDir, "demo-site", "demo-data.json"));
  if (demoData?.virtualAppSummary && typeof demoData.virtualAppSummary.total === "number") {
    return demoData.virtualAppSummary;
  }
  if (Array.isArray(demoData?.virtualApps) && demoData.virtualApps.length > 0) {
    const core = demoData.virtualApps.filter((v) => String(v?.group || v?.category || "").toLowerCase() === "core").length;
    const hermes = demoData.virtualApps.filter((v) => String(v?.group || v?.category || "").toLowerCase().includes("hermes")).length;
    const pluginSubapps = demoData.virtualApps.filter((v) => String(v?.group || v?.category || "").toLowerCase().includes("plugin")).length;
    const total = core + hermes > 0 ? core + hermes : demoData.virtualApps.length;
    return { total, core, hermes, pluginSubapps };
  }
  const fromPlugins = new Set();
  for (const p of plugins) {
    if (p && p.virtual_app_id) fromPlugins.add(String(p.virtual_app_id).trim());
  }
  return { total: fromPlugins.size, core: 0, hermes: 0, pluginSubapps: 0 };
}

function buildKindsSummary(plugins) {
  const counts = new Map();
  for (const p of plugins) {
    const k = String(p.kind || "other").trim();
    counts.set(k, (counts.get(k) || 0) + 1);
  }
  return [...counts.entries()]
    .sort((a, b) => b[1] - a[1] || a[0].localeCompare(b[0]))
    .map(([k, n]) => `${n} \`${k}\``)
    .join(", ");
}

/**
 * Computes canonical dynamic metrics from a repository's live manifests.
 * Keys use dot notation (e.g. "plugins.total", "plugins.summary") so docs and
 * .website.yml can embed {{plugins.total}} without manual maintenance.
 */
export function collectDynamicMetrics({ sourceDir, rawCfg = null, storeMeta = null }) {
  const metrics = new Map();

  const identity = readJsonSafe(path.join(sourceDir, "app-identity.json")) || {};
  const title = String(rawCfg?.site?.title || identity.displayName || identity.name || "");
  if (title) metrics.set("site.title", title);

  const versionFile = path.join(sourceDir, "VERSION");
  if (fs.existsSync(versionFile)) {
    const ver = fs.readFileSync(versionFile, "utf-8").trim();
    if (ver) metrics.set("site.version", ver);
  }

  // Canonical plugin scan from plugins/repository.json + plugins/*/config.yaml
  const pluginsDir = path.join(sourceDir, "plugins");
  const repo = readJsonSafe(path.join(pluginsDir, "repository.json"));
  const rawPlugins = Array.isArray(repo?.plugins) ? repo.plugins : [];

  const resolvedPlugins = [];
  for (const entry of rawPlugins) {
    if (!entry || typeof entry !== "object") continue;
    const relPath = String(entry.path || entry.slug || "").replace(/^\/+|\/+$/g, "");
    const cfg = relPath && !relPath.includes("..")
      ? readYamlSafe(path.join(pluginsDir, relPath, "config.yaml"))
      : null;
    const coreProtected = Boolean((cfg?.core_protected ?? entry.core_protected) === true || (cfg?.removable ?? entry.removable) === false);
    const rawAvail = String(cfg?.availability ?? entry.availability ?? "").trim().toLowerCase();
    const isOptIn = !coreProtected && (rawAvail === "opt_in" || (rawAvail !== "default_on" && (cfg?.default_enabled ?? entry.default_enabled) === false));
    resolvedPlugins.push({
      slug: String(entry.slug || ""),
      name: String(cfg?.name || entry.name || entry.slug || ""),
      kind: String(cfg?.kind || entry.kind || "hybrid"),
      virtual_app_id: String(cfg?.virtual_app_id || entry.virtual_app_id || ""),
      availability_id: coreProtected ? "core_os" : (isOptIn ? "opt_in" : "default_on"),
    });
  }

  const audioDir = path.join(pluginsDir, "audio-extensions");
  const audioCount = storeMeta?.counts?.audioExtensions
    ?? (fs.existsSync(audioDir)
      ? fs.readdirSync(audioDir, { withFileTypes: true }).filter((d) => d.isDirectory() && !d.name.startsWith(".")).length
      : 0);
  const examplesDir = path.join(pluginsDir, "examples");
  const examplesCount = storeMeta?.counts?.examples
    ?? (fs.existsSync(examplesDir)
      ? fs.readdirSync(examplesDir, { withFileTypes: true }).filter((d) => d.isDirectory() && !d.name.startsWith(".")).length
      : 0);

  if (resolvedPlugins.length > 0 || storeMeta?.counts?.plugins) {
    const total = storeMeta?.counts?.plugins ?? resolvedPlugins.length;
    const coreOs = storeMeta?.counts?.coreOs ?? resolvedPlugins.filter((p) => p.availability_id === "core_os").length;
    const optIn = storeMeta?.counts?.optIn ?? resolvedPlugins.filter((p) => p.availability_id === "opt_in").length;
    const defaultOn = storeMeta?.counts?.defaultOn ?? Math.max(0, total - coreOs - optIn);
    const optInNames = resolvedPlugins.filter((p) => p.availability_id === "opt_in").map((p) => p.name);

    metrics.set("plugins.total", String(total));
    metrics.set("plugins.core_os", String(coreOs));
    metrics.set("plugins.default_on", String(defaultOn));
    metrics.set("plugins.opt_in", String(optIn));
    metrics.set("plugins.audio_extensions", String(audioCount));
    metrics.set("plugins.examples", String(examplesCount));
    metrics.set("plugins.summary", `${total} modular plugins (${coreOs} core OS, ${defaultOn} default-on, ${optIn} opt-in)`);
    metrics.set("plugins.summary_de", `${total} modulare Plugins (${coreOs} Core-OS, ${defaultOn} Standard, ${optIn} Opt-in)`);
    if (optInNames.length > 0) metrics.set("plugins.opt_in_list", optInNames.join(", "));
    const kindsSummary = buildKindsSummary(resolvedPlugins);
    if (kindsSummary) metrics.set("plugins.kinds_summary", kindsSummary);
  }

  const va = collectVirtualAppMetrics(sourceDir, resolvedPlugins);
  if (va.total > 0) {
    metrics.set("virtual_apps.total", String(va.total));
    if (va.core > 0) metrics.set("virtual_apps.core", String(va.core));
    if (va.hermes > 0) metrics.set("virtual_apps.hermes", String(va.hermes));
    if (va.pluginSubapps > 0) metrics.set("virtual_apps.plugin_subapps", String(va.pluginSubapps));
    metrics.set(
      "virtual_apps.summary",
      va.core > 0 && va.hermes > 0
        ? `${va.total} Virtual Apps (${va.core} Core + ${va.hermes} Hermes${va.pluginSubapps > 0 ? ` + ${va.pluginSubapps} plugin sub-apps` : ""})`
        : `${va.total} Virtual Apps`,
    );
  }

  if (typeof storeMeta?.counts?.addons === "number") metrics.set("addons.total", String(storeMeta.counts.addons));
  if (typeof storeMeta?.counts?.integrations === "number") metrics.set("integrations.total", String(storeMeta.counts.integrations));

  const demoData = readJsonSafe(path.join(sourceDir, "demo-site", "demo-data.json"));
  if (Array.isArray(demoData?.presets) && demoData.presets.length > 0) {
    metrics.set("presets.total", String(demoData.presets.length));
  }

  return metrics;
}

const TOKEN_RE = /\{\{\s*([a-z][a-z0-9_]*(?:\.[a-z0-9_]+)+)\s*\}\}/gi;

/**
 * Replaces known {{key.subkey}} tokens outside fenced code blocks.
 * Unknown placeholders (such as Jinja / Home Assistant templates) are preserved verbatim.
 */
export function interpolateDynamicText(text, metrics) {
  if (!text || !metrics || metrics.size === 0 || !String(text).includes("{{")) return text;
  let inFence = false;
  return String(text)
    .split("\n")
    .map((line) => {
      if (/^\s*(?:`{3,}|~{3,})/.test(line)) {
        inFence = !inFence;
        return line;
      }
      if (inFence) return line;
      return line.replace(TOKEN_RE, (full, rawKey) => {
        const key = String(rawKey).toLowerCase();
        return metrics.has(key) ? metrics.get(key) : full;
      });
    })
    .join("\n");
}

/**
 * Recursively interpolates known {{key.subkey}} tokens in strings inside objects/arrays.
 */
export function interpolateDeep(value, metrics) {
  if (!metrics || metrics.size === 0) return value;
  if (typeof value === "string") return interpolateDynamicText(value, metrics);
  if (Array.isArray(value)) return value.map((item) => interpolateDeep(item, metrics));
  if (value && typeof value === "object") {
    const out = {};
    for (const [k, v] of Object.entries(value)) out[k] = interpolateDeep(v, metrics);
    return out;
  }
  return value;
}
