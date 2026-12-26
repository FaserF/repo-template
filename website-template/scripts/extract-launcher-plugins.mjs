import fs from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";
import yaml from "js-yaml";

const PLATFORMS = [
  { id: "android_tv", label: "Android TV" },
  { id: "android_phone", label: "Android Phone" },
  { id: "windows", label: "Windows Desktop" },
  { id: "web", label: "Web PWA" },
];
const PRESETS = ["minimal_standalone", "default", "faserf_default"];
const MODE_LABELS = { native: "Native", remote_relay: "Remote Relay", unsupported: "Unsupported" };
const CONV_RE = /^(feat|fix|refactor|docs|chore|perf|test|style|build|ci)(?:\([^)]*\))?!?:\s*/i;
const ISO_RE = /^\d{4}-\d{2}-\d{2}$/;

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

function parseCommitType(subject) {
  const m = String(subject || "").trim().match(CONV_RE);
  if (!m) return "change";
  const raw = m[1].toLowerCase();
  return ["feat", "fix", "refactor", "docs", "chore", "perf", "test"].includes(raw) ? raw : "change";
}

function collectGitFallback(sourceDir, relTarget, repoUrl, maxCommits = 12) {
  const run = (args) => {
    try {
      return execFileSync("git", args, {
        cwd: sourceDir,
        encoding: "utf-8",
        stdio: ["ignore", "pipe", "ignore"],
      }).split(/\r?\n/).map((l) => l.trim()).filter(Boolean);
    } catch { return []; }
  };
  const cleanRepo = repoUrl.replace(/\/+$/, "");
  const changelog = run([
    "log", "--follow", `--max-count=${maxCommits}`, "--format=%H%x1f%h%x1f%cs%x1f%s", "--", relTarget,
  ]).map((line) => {
    const [sha, short_sha, date, subject] = line.split("\x1f");
    if (!sha || !ISO_RE.test(date || "")) return null;
    return { date, sha, short_sha, subject: subject || "", type: parseCommitType(subject), commit_url: cleanRepo ? `${cleanRepo}/commit/${sha}` : "" };
  }).filter(Boolean);
  const added = run(["log", "--diff-filter=A", "--follow", "--format=%cs", "--", relTarget]).filter((d) => ISO_RE.test(d));
  const countRaw = run(["rev-list", "--count", "HEAD", "--", relTarget])[0] || "";
  const commit_count = /^\d+$/.test(countRaw) ? Math.max(Number(countRaw), changelog.length) : changelog.length;
  return {
    updated_at: changelog[0]?.date || "",
    created_at: added[added.length - 1] || changelog[changelog.length - 1]?.date || "",
    commit_count,
    changelog,
  };
}

function availabilityInfo(cfg) {
  if (cfg.core_protected === true || cfg.removable === false) return { id: "core_os", label: "Core OS" };
  const raw = typeof cfg.availability === "string" ? cfg.availability.trim().toLowerCase() : "";
  const isOptIn = raw === "opt_in" || (raw !== "default_on" && cfg.default_enabled === false);
  return isOptIn ? { id: "opt_in", label: "Opt-in" } : { id: "default_on", label: "Built-in (default on)" };
}

function qualityTier(availId, builtin) {
  if (availId === "core_os") return "core";
  return builtin ? "official" : "community";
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

function buildConfigRows(cfg, trEn) {
  const options = cfg.options && typeof cfg.options === "object" ? cfg.options : {};
  const schema = cfg.schema && typeof cfg.schema === "object" ? cfg.schema : {};
  const keys = Array.from(new Set([...Object.keys(schema), ...Object.keys(options)]));
  const trConfig = trEn?.configuration && typeof trEn.configuration === "object" ? trEn.configuration : {};
  return keys.map((key) => {
    const entry = trConfig[key] && typeof trConfig[key] === "object" ? trConfig[key] : {};
    return {
      key,
      label: String(entry.name || key),
      type: schema[key] !== undefined ? String(schema[key]) : "",
      default_value: options[key] === undefined ? null : options[key],
      description: String(entry.description || ""),
    };
  });
}

function buildSecretRows(cfg, trEn) {
  const secrets = Array.isArray(cfg.secrets) ? cfg.secrets.filter(Boolean).map(String) : [];
  const trSecrets = trEn?.secrets && typeof trEn.secrets === "object" ? trEn.secrets : {};
  return secrets.map((key) => {
    const e = trSecrets[key] && typeof trSecrets[key] === "object" ? trSecrets[key] : {};
    return {
      key,
      label: String(e.name || key),
      description: String(e.description || "Stored encrypted in the platform secret vault."),
    };
  });
}

function writePage(docsDest, relSlug, title, body, group = "Plugins", order = 40) {
  const fm = yaml.dump({ title, group, order }).trim();
  const out = path.join(docsDest, `${relSlug}.md`);
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, `---\n${fm}\n---\n\n${body.trim()}\n`, "utf-8");
  return { slug: relSlug.toLowerCase(), title, group, order, body };
}

function buildConfigSection(rows, hasDe) {
  if (!rows.length) return [];
  const lines = [
    "## Configuration Options", "",
    "| Option | Label | Type | Default | Description |",
    "| :--- | :--- | :--- | :--- | :--- |",
    ...rows.map((r) => `| \`${escapeCell(r.key)}\` | ${escapeCell(r.label)} | ${r.type ? `\`${escapeCell(r.type)}\`` : "—"} | ${formatDefault(r.default_value)} | ${escapeCell(r.description || "—")} |`),
  ];
  if (hasDe) lines.push("", "_German (`de`) translations are available for this plugin._");
  return lines;
}

function buildSecretsSection(rows) {
  if (!rows.length) return [];
  return [
    "## Secrets", "",
    "| Key | Label | Description |",
    "| :--- | :--- | :--- |",
    ...rows.map((r) => `| \`${escapeCell(r.key)}\` | ${escapeCell(r.label)} | ${escapeCell(r.description)} |`),
  ];
}

function buildListSection(heading, items) {
  const clean = Array.isArray(items) ? items.map((i) => String(i).trim()).filter(Boolean) : [];
  return clean.length ? [`## ${heading}`, "", ...clean.map((i) => `- \`${escapeCell(i)}\``)] : [];
}

function buildChangelogSection(changelog, sourceUrl) {
  if (!Array.isArray(changelog) || !changelog.length) return [];
  const lines = [
    "## Recent Changelog", "",
    "| Date | Type | Summary | Commit |",
    "| :--- | :--- | :--- | :--- |",
    ...changelog.slice(0, 10).map((c) => {
      const sha = c.commit_url ? `[\`${escapeCell(c.short_sha)}\`](${c.commit_url})` : `\`${escapeCell(c.short_sha)}\``;
      return `| ${escapeCell(c.date)} | \`${escapeCell(c.type)}\` | ${escapeCell(c.subject)} | ${sha} |`;
    }),
  ];
  if (sourceUrl) lines.push("", `[View full commit history on GitHub](${sourceUrl})`);
  return lines;
}

function buildPluginPage({ slug, cfg, entry, relPath, repoUrl, trEn, hasDe, hasIcon, docsMd, basePrefix, history, urls }) {
  const name = String(cfg.name || entry.name || slug);
  const version = String(cfg.version || entry.version || "0.0.0");
  const author = String(cfg.author || entry.author || "");
  const description = String(cfg.description || entry.description || name);
  const kind = String(cfg.kind || entry.kind || "hybrid");
  const category = String(cfg.category || entry.category || "general");
  const engine = String(cfg.engine || entry.engine || "sandboxed:js");
  const builtin = cfg.builtin !== undefined ? Boolean(cfg.builtin) : Boolean(entry.builtin);
  const coreProtected = Boolean(cfg.core_protected ?? entry.core_protected);
  const removable = cfg.removable !== undefined ? Boolean(cfg.removable) : !builtin;
  const avail = availabilityInfo(cfg);
  const companionReqs = Array.isArray(cfg.companion_requirements)
    ? cfg.companion_requirements.map((r) => String(r).trim()).filter(Boolean) : [];
  const platformModes = Object.fromEntries(PLATFORMS.map((p) => [p.id, resolvePlatformMode(cfg, p.id)]));
  const presetDefaults = Object.fromEntries(PRESETS.map((id) => [id, resolvePresetEnabled(cfg, id)]));
  const configRows = buildConfigRows(cfg, trEn);
  const secretRows = buildSecretRows(cfg, trEn);
  const strippedDocs = docsMd ? docsMd.replace(/^\uFEFF/, "").replace(/^#\s+.+\r?\n+/, "").trim().slice(0, 12000) : "";

  const storeHref = `${basePrefix}/store/${slug}/`.replace(/\/+/g, "/");
  const myHref = `${basePrefix}/my/?redirect=plugin&slug=${encodeURIComponent(slug)}`.replace(/\/+/g, "/");
  const lines = [];
  if (hasIcon) {
    lines.push(`![${escapeCell(name)} icon](${`${basePrefix}/docs-assets/plugins/${slug}.svg`.replace(/\/+/g, "/")})`, "");
  }
  lines.push(
    `> ${description}`, "",
    `[Open in Marketplace](${storeHref}) · [Open in App (/my/)](${myHref}) · [Source Code](${urls.source_url}) · [Report Issue](${urls.issues_url})`, "",
    "| Field | Value |", "| :--- | :--- |",
    `| Slug | \`${escapeCell(slug)}\` |`,
    `| Version | \`${escapeCell(version)}\` |`,
    ...(history.updated_at ? [`| Updated | \`${escapeCell(history.updated_at)}\` |`] : []),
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
    buildConfigSection(configRows, hasDe),
    buildSecretsSection(secretRows),
    buildListSection("Permissions", cfg.permissions),
    buildListSection("Allowed Domains", cfg.allowed_domains),
    buildListSection("Facets", cfg.facets),
    buildListSection("Capabilities", cfg.capabilities),
  ]) {
    if (sec.length) lines.push("", ...sec);
  }
  if (strippedDocs) lines.push("", "## Usage & Guides", "", strippedDocs);
  const changelogSec = buildChangelogSection(history.changelog, urls.source_url);
  if (changelogSec.length) lines.push("", ...changelogSec);
  const configRel = `plugins/${relPath}/config.yaml`.replace(/\\/g, "/");
  const sourceLink = repoUrl ? `[${configRel}](${repoUrl.replace(/\/+$/, "")}/blob/main/${configRel})` : `\`${configRel}\``;
  lines.push("", "## Source", "", `- Manifest: ${sourceLink}`, `- Directory: [${escapeCell(urls.source_url)}](${urls.source_url})`);

  return {
    name, version, author, description, kind, category, engine, builtin, coreProtected, removable,
    virtualAppId: cfg.virtual_app_id ? String(cfg.virtual_app_id) : "",
    schemaVersion: String(cfg.schema_version || entry.schema_version || "2.0"),
    availability: avail.label, availabilityId: avail.id,
    qualityTier: qualityTier(avail.id, builtin),
    platformModes, presetDefaults, companionRequirements: companionReqs,
    configRows, secretRows, docsMarkdown: strippedDocs,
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
  const storeUrl = `${basePrefix}/store/`.replace(/\/+/g, "/");
  const lines = [
    `SmartHome Launcher ships **${catalog.length}** plugins across **${byKind.size}** kinds. [Browse the interactive Marketplace →](${storeUrl})`, "",
    "| Metric | Count |", "| :--- | :--- |",
    `| Total Plugins | ${catalog.length} |`,
    `| Core OS | ${count("core_os")} |`,
    `| Built-in (default on) | ${count("default_on")} |`,
    `| Opt-in | ${count("opt_in")} |`,
  ];
  for (const [kind, items] of [...byKind.entries()].sort((a, b) => a[0].localeCompare(b[0]))) {
    lines.push(
      "", `## \`${escapeCell(kind)}\` (${items.length})`, "",
      "| Plugin | Version | Updated | Availability | Description |",
      "| :--- | :--- | :--- | :--- | :--- |",
    );
    for (const item of items) {
      const pageUrl = `${basePrefix}/docs/plugins/${item.slug}/`.replace(/\/+/g, "/");
      lines.push(`| [${escapeCell(item.name)}](${pageUrl}) | \`v${escapeCell(item.version)}\` | ${escapeCell(item.updated_at || "—")} | ${item.availability} | ${escapeCell(item.description)} |`);
    }
  }
  return lines.join("\n");
}

function extractAudioExtensions(pluginsDir, repo, sourceDir, repoUrl, siteUrl, appScheme, cacheAudio) {
  const relIdx = String(repo.audio_extensions_index || "audio-extensions/index.json").replace(/^\/+/, "");
  const audioData = readJson(path.join(pluginsDir, relIdx));
  if (!audioData || !Array.isArray(audioData.extensions)) return [];
  const cleanRepo = repoUrl.replace(/\/+$/, "");
  const cleanSite = siteUrl.replace(/\/+$/, "");
  return audioData.extensions.filter((e) => e && e.id).map((ext) => {
    const id = String(ext.id).trim();
    const scriptPath = String(ext.script_path || ext.script || "").replace(/^\/+/, "");
    const relTarget = scriptPath ? `plugins/audio-extensions/${scriptPath}` : `plugins/${relIdx}`;
    const cached = cacheAudio[id];
    const hist = cached || collectGitFallback(sourceDir, relTarget, cleanRepo);
    const enc = encodeURIComponent(id);
    return {
      id,
      name: String(ext.name || id),
      version: String(ext.version || "1.0.0"),
      category: String(ext.category || "audio"),
      provider: String(ext.provider || ""),
      runtime: String(ext.runtime || "quickjs"),
      maintainer: String(ext.maintainer || ext.author || ""),
      description: String(ext.description || ""),
      capabilities: Array.isArray(ext.capabilities) ? ext.capabilities : [],
      script_path: scriptPath,
      updated_at: hist.updated_at || "",
      created_at: hist.created_at || "",
      commit_count: hist.commit_count || 0,
      changelog: Array.isArray(hist.changelog) ? hist.changelog : [],
      source_url: cached?.source_url || (cleanRepo ? `${cleanRepo}/blob/main/${relTarget}` : ""),
      issues_url: cached?.issues_url || (cleanRepo ? `${cleanRepo}/issues/new?title=${encodeURIComponent(`[Audio Extension: ${id}] `)}&labels=plugin` : ""),
      my_url: cleanSite ? `${cleanSite}/my/?redirect=audio&id=${enc}` : `/my/?redirect=audio&id=${enc}`,
      app_link: `${appScheme}://store/audio/${enc}`,
    };
  });
}

function extractExamples(pluginsDir, sourceDir, repoUrl, siteUrl, appScheme, cacheExamples) {
  const examplesDir = path.join(pluginsDir, "examples");
  if (!fs.existsSync(examplesDir)) return [];
  const cleanRepo = repoUrl.replace(/\/+$/, "");
  const cleanSite = siteUrl.replace(/\/+$/, "");
  const out = [];
  for (const entry of fs.readdirSync(examplesDir, { withFileTypes: true }).sort((a, b) => a.name.localeCompare(b.name))) {
    if (!entry.isDirectory()) continue;
    const cfg = readYaml(path.join(examplesDir, entry.name, "config.yaml"));
    if (!cfg) continue;
    const slug = entry.name;
    const relTarget = `plugins/examples/${slug}`;
    const cached = cacheExamples[slug];
    const hist = cached || collectGitFallback(sourceDir, relTarget, cleanRepo);
    const docsPath = path.join(examplesDir, slug, "DOCS.md");
    const docsMd = fs.existsSync(docsPath) ? fs.readFileSync(docsPath, "utf-8").slice(0, 4000) : "";
    out.push({
      slug,
      name: String(cfg.name || slug),
      version: String(cfg.version || "1.0.0"),
      kind: String(cfg.kind || "example"),
      category: String(cfg.category || "example"),
      engine: String(cfg.engine || "sandboxed:js"),
      description: String(cfg.description || ""),
      capabilities: Array.isArray(cfg.capabilities) ? cfg.capabilities : [],
      facets: Array.isArray(cfg.facets) ? cfg.facets : [],
      updated_at: hist.updated_at || "",
      created_at: hist.created_at || "",
      commit_count: hist.commit_count || 0,
      changelog: Array.isArray(hist.changelog) ? hist.changelog : [],
      docs_preview: docsMd.replace(/^\uFEFF/, "").replace(/^#\s+.+\r?\n+/, "").trim().slice(0, 600),
      source_url: cached?.source_url || (cleanRepo ? `${cleanRepo}/tree/main/${relTarget}` : ""),
      my_url: cleanSite ? `${cleanSite}/my/?redirect=store&tab=examples` : `/my/?redirect=store&tab=examples`,
      app_link: `${appScheme}://store?tab=official`,
    });
  }
  return out;
}

/**
 * Extracts Home-Assistant-style plugin docs, Marketplace catalog JSON, audio extensions,
 * examples, and icon assets from `plugins/repository.json` + optional `plugins/changelog-cache.json`.
 */
export function extractLauncherPlugins(sourceDir, docsDest, publicDest, basePrefix = "", opts = {}) {
  const pluginsDir = path.join(sourceDir, "plugins");
  const repo = readJson(path.join(pluginsDir, "repository.json"));
  if (!repo || !Array.isArray(repo.plugins) || !repo.plugins.length) return { pages: [], storeMeta: null };

  const storeCfg = opts.storeCfg || null;
  const repoUrl = typeof repo.url === "string" && repo.url.startsWith("https://github.com/") ? repo.url.replace(/\/+$/, "") : "";
  const siteUrl = String(opts.siteUrl || "").replace(/\/+$/, "");
  const appScheme = String(storeCfg?.app_scheme || "faserf-app");
  const cache = readJson(path.join(pluginsDir, "changelog-cache.json")) || {};
  const cachePlugins = cache.plugins && typeof cache.plugins === "object" ? cache.plugins : {};
  const cacheAudio = cache.audio_extensions && typeof cache.audio_extensions === "object" ? cache.audio_extensions : {};
  const cacheExamples = cache.examples && typeof cache.examples === "object" ? cache.examples : {};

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

    const cached = cachePlugins[slug];
    const history = cached || collectGitFallback(sourceDir, `plugins/${relPath}`, repoUrl);
    const enc = encodeURIComponent(slug);
    const urls = {
      store_url: cached?.store_url || (siteUrl ? `${siteUrl}/store/${enc}/` : `${basePrefix}/store/${enc}/`.replace(/\/+/g, "/")),
      docs_url: cached?.docs_url || (siteUrl ? `${siteUrl}/docs/plugins/${enc}/` : `${basePrefix}/docs/plugins/${enc}/`.replace(/\/+/g, "/")),
      source_url: cached?.source_url || (repoUrl ? `${repoUrl}/tree/main/plugins/${relPath}` : ""),
      edit_docs_url: repoUrl ? `${repoUrl}/edit/main/plugins/${relPath}/DOCS.md` : "",
      issues_url: cached?.issues_url || (repoUrl ? `${repoUrl}/issues/new?title=${encodeURIComponent(`[Plugin: ${slug}] `)}&labels=plugin` : ""),
      my_url: cached?.my_url || (siteUrl ? `${siteUrl}/my/?redirect=plugin&slug=${enc}` : `${basePrefix}/my/?redirect=plugin&slug=${enc}`.replace(/\/+/g, "/")),
      app_link: cached?.app_link || `${appScheme}://store/plugin/${enc}`,
    };

    const built = buildPluginPage({ slug, cfg, entry, relPath, repoUrl, trEn, hasDe, hasIcon, docsMd, basePrefix, history, urls });
    results.push(writePage(docsDest, `plugins/${slug}`, built.name, built.body, "Plugins", 40));
    catalog.push({
      slug, name: built.name, version: built.version, author: built.author, description: built.description,
      kind: built.kind, category: built.category, engine: built.engine, schema_version: built.schemaVersion,
      virtual_app_id: built.virtualAppId, builtin: built.builtin, core_protected: built.coreProtected,
      removable: built.removable, availability: built.availability, availability_id: built.availabilityId,
      quality_tier: built.qualityTier, platform_modes: built.platformModes, preset_defaults: built.presetDefaults,
      companion_requirements: built.companionRequirements,
      facets: Array.isArray(cfg.facets) ? cfg.facets : [],
      capabilities: Array.isArray(cfg.capabilities) ? cfg.capabilities : [],
      permissions: Array.isArray(cfg.permissions) ? cfg.permissions : [],
      allowed_domains: Array.isArray(cfg.allowed_domains) ? cfg.allowed_domains : [],
      config_options: built.configRows,
      secrets: built.secretRows,
      docs_markdown: built.docsMarkdown,
      has_de: hasDe,
      updated_at: history.updated_at || "",
      created_at: history.created_at || "",
      commit_count: history.commit_count || 0,
      changelog: Array.isArray(history.changelog) ? history.changelog : [],
      ...urls,
      icon: hasIcon ? `${basePrefix}/docs-assets/plugins/${slug}.svg`.replace(/\/+/g, "/") : null,
      store_href: `${basePrefix}/store/${slug}/`.replace(/\/+/g, "/"),
      docs_href: `${basePrefix}/docs/plugins/${slug}/`.replace(/\/+/g, "/"),
      my_href: `${basePrefix}/my/?redirect=plugin&slug=${enc}`.replace(/\/+/g, "/"),
      url: `${basePrefix}/docs/plugins/${slug}/`.replace(/\/+/g, "/"),
    });
  }

  if (!results.length) return { pages: [], storeMeta: null };
  const audioExtensions = extractAudioExtensions(pluginsDir, repo, sourceDir, repoUrl, siteUrl, appScheme, cacheAudio);
  const examples = extractExamples(pluginsDir, sourceDir, repoUrl, siteUrl, appScheme, cacheExamples);

  const dirEntry = writePage(docsDest, "plugins/index", "Plugins Directory", buildDirectoryIndex(catalog, basePrefix), "Plugins", 39);
  dirEntry.slug = "plugins";
  results.unshift(dirEntry);

  const counts = {
    plugins: catalog.length,
    coreOs: catalog.filter((c) => c.availability_id === "core_os").length,
    defaultOn: catalog.filter((c) => c.availability_id === "default_on").length,
    optIn: catalog.filter((c) => c.availability_id === "opt_in").length,
    audioExtensions: audioExtensions.length,
    examples: examples.length,
  };

  if (publicDest) {
    const legacyOut = path.join(publicDest, "demo", "plugins-catalog.json");
    fs.mkdirSync(path.dirname(legacyOut), { recursive: true });
    fs.writeFileSync(legacyOut, `${JSON.stringify(catalog, null, 2)}\n`, "utf-8");

    const storeOut = path.join(publicDest, "store", "catalog.json");
    fs.mkdirSync(path.dirname(storeOut), { recursive: true });
    fs.writeFileSync(
      storeOut,
      `${JSON.stringify({
        schema_version: "2.0",
        repo_url: repoUrl,
        site_url: siteUrl,
        app_scheme: appScheme,
        alt_schemes: Array.isArray(storeCfg?.alt_schemes) ? storeCfg.alt_schemes : ["smarthome-launcher"],
        android_package: String(storeCfg?.android_package || "de.fabiseitz.launcher"),
        pwa_protocol: String(storeCfg?.pwa_protocol || "web+smarthome"),
        releases_url: String(storeCfg?.releases_url || (repoUrl ? `${repoUrl}/releases` : "")),
        counts,
        plugins: catalog,
        audio_extensions: audioExtensions,
        examples,
      }, null, 2)}\n`,
      "utf-8",
    );
  }

  return {
    pages: results,
    storeMeta: {
      enabled: storeCfg?.enabled !== false,
      title: String(storeCfg?.title || "Plugin Store"),
      subtitle: String(storeCfg?.subtitle || ""),
      appScheme,
      altSchemes: Array.isArray(storeCfg?.alt_schemes) ? storeCfg.alt_schemes : ["smarthome-launcher"],
      androidPackage: String(storeCfg?.android_package || "de.fabiseitz.launcher"),
      pwaProtocol: String(storeCfg?.pwa_protocol || "web+smarthome"),
      releasesUrl: String(storeCfg?.releases_url || (repoUrl ? `${repoUrl}/releases` : "")),
      myEnabled: storeCfg?.my_enabled !== false,
      counts,
    },
  };
}
