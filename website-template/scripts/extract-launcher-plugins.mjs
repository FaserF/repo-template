import fs from "node:fs";
import path from "node:path";
import yaml from "js-yaml";
import {
  PLATFORMS,
  PRESETS,
  buildConfigRows,
  buildSecretRows,
  collectGitFallback,
  extractAudioExtensions,
  extractExamples,
  readJson,
  readYaml,
  renderMarkdownToSimpleHtml,
} from "./extract-plugin-helpers.mjs";

function availabilityInfo(cfg) {
  if (cfg.core_protected === true || cfg.removable === false) return { id: "core_os", label: "Core OS" };
  const raw = typeof cfg.availability === "string" ? cfg.availability.trim().toLowerCase() : "";
  const isOptIn = raw === "opt_in" || (raw !== "default_on" && cfg.default_enabled === false);
  return isOptIn ? { id: "opt_in", label: "Opt-in" } : { id: "default_on", label: "Built-in (default on)" };
}

function resolvePlatformMode(cfg, platformId) {
  const mode = typeof cfg.platform_capabilities?.[platformId] === "string"
    ? cfg.platform_capabilities[platformId].trim().toLowerCase() : "";
  if (mode === "native" || mode === "remote_relay" || mode === "unsupported") return mode;
  const platforms = Array.isArray(cfg.platforms) && cfg.platforms.length > 0
    ? cfg.platforms.map((p) => String(p).trim().toLowerCase()) : PLATFORMS.map((p) => p.id);
  return platforms.includes(platformId) ? "native" : "unsupported";
}

function resolvePresetEnabled(cfg, presetId) {
  return typeof cfg.preset_defaults?.[presetId] === "boolean"
    ? cfg.preset_defaults[presetId] : cfg.default_enabled !== false;
}

/**
 * Clean-slate Plugin Standard v2.0 extractor.
 * Emits ONLY canonical `public/store/catalog.json` (no legacy `plugins-catalog.json`,
 * no duplicate `docs/plugins/*.md` pages). `/docs/plugins/*` redirects to `/store/*`.
 */
function formatKindLabel(kind) {
  return String(kind || "other")
    .replace(/[_-]+/g, " ")
    .replace(/\b\w/g, (c) => c.toUpperCase());
}

function escapeCell(text) {
  return String(text || "").replace(/\|/g, "\\|").replace(/\r?\n/g, " ").trim();
}

function writeLivePluginsCatalogDoc(docsDest, catalog, counts, basePrefix, audioCount, examplesCount) {
  if (!docsDest || !catalog.length) return null;
  const storeUrl = `${basePrefix}/store/`.replace(/\/+/g, "/");
  const lines = [
    "> Auto-generated at build time from `plugins/repository.json` and each plugin's `config.yaml`. Click any plugin to open its live Store page with full docs, config schema, secrets, and changelog.",
    "",
    `- **Total plugins:** \`${counts.plugins}\` (\`${counts.coreOs}\` Core OS · \`${counts.defaultOn}\` default-on · \`${counts.optIn}\` opt-in)`,
    `- **Audio extensions:** \`${audioCount}\` · **SDK examples:** \`${examplesCount}\``,
    `- **Interactive marketplace:** [Open Plugin Store](${storeUrl})`,
    "",
  ];

  const byKind = new Map();
  for (const item of catalog) {
    const k = item.kind || "other";
    if (!byKind.has(k)) byKind.set(k, []);
    byKind.get(k).push(item);
  }
  const orderedKinds = [...byKind.keys()].sort((a, b) => byKind.get(b).length - byKind.get(a).length || a.localeCompare(b));
  for (const kind of orderedKinds) {
    const items = byKind.get(kind).sort((a, b) => a.name.localeCompare(b.name));
    lines.push(`## ${formatKindLabel(kind)} (${items.length})`, "");
    lines.push("| Plugin | Status & Platforms | Summary |");
    lines.push("| :--- | :--- | :--- |");
    for (const p of items) {
      const platforms = Object.entries(p.platform_modes || {})
        .filter(([, mode]) => mode && mode !== "unsupported")
        .map(([id]) => id.replace("android_", ""))
        .join(", ");
      const badge = p.availability_id === "core_os" ? "Core OS" : (p.availability_id === "opt_in" ? "Opt-in" : "Default-on");
      const meta = `\`${badge}\`${platforms ? `<br>${platforms}` : ""}`;
      lines.push(`| [**${escapeCell(p.name)}**](${p.store_href})<br>\`${p.slug}\` \`v${p.version}\` | ${meta} | ${escapeCell(p.description)} |`);
    }
    lines.push("");
  }

  const title = "Built-In Plugins Catalog";
  const description = `Live catalog of all ${counts.plugins} modular plugins (${counts.coreOs} core OS, ${counts.defaultOn} default-on, ${counts.optIn} opt-in) with links to full plugin docs.`;
  const group = "Operations & Reference";
  const order = 76;
  const fm = yaml.dump({ title, description, group, order }).trim();
  const body = lines.join("\n").trim();
  const out = path.join(docsDest, "reference", "plugins-catalog.md");
  fs.mkdirSync(path.dirname(out), { recursive: true });
  fs.writeFileSync(out, `---\n${fm}\n---\n\n${body}\n`, "utf-8");
  return { slug: "reference/plugins-catalog", title, description, group, order, body };
}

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
    const strippedDocs = docsMd.replace(/^\uFEFF/, "").replace(/^#\s+.+\r?\n+/, "").trim().slice(0, 14000);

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
    const storeHref = `${basePrefix}/store/${slug}/`.replace(/\/+/g, "/");
    const storeUrl = cached?.store_url || (siteUrl ? `${siteUrl}/store/${enc}/` : storeHref);
    const myHref = `${basePrefix}/my/?redirect=plugin&slug=${enc}`.replace(/\/+/g, "/");
    const myUrl = cached?.my_url || (siteUrl ? `${siteUrl}/my/?redirect=plugin&slug=${enc}` : myHref);
    const avail = availabilityInfo(cfg);
    const builtin = cfg.builtin !== undefined ? Boolean(cfg.builtin) : Boolean(entry.builtin);

    catalog.push({
      slug,
      name: String(cfg.name || entry.name || slug),
      version: String(cfg.version || entry.version || "0.0.0"),
      author: String(cfg.author || entry.author || ""),
      description: String(cfg.description || entry.description || slug),
      kind: String(cfg.kind || entry.kind || "hybrid"),
      category: String(cfg.category || entry.category || "general"),
      engine: String(cfg.engine || entry.engine || "sandboxed:js"),
      schema_version: "2.1",
      integration_type: String(cfg.integration_type || entry.integration_type || "service"),
      iot_class: String(cfg.iot_class || entry.iot_class || "local_polling"),
      quality_scale: String(cfg.quality_scale || entry.quality_scale || "silver"),
      entities: Array.isArray(cfg.entities) ? cfg.entities.map(String) : [],
      actions: cfg.actions && typeof cfg.actions === "object" && !Array.isArray(cfg.actions)
        ? Object.entries(cfg.actions).map(([service, description]) => ({ service, description: String(description) }))
        : [],
      events: Array.isArray(cfg.events) ? cfg.events.map(String) : [],
      virtual_app_id: cfg.virtual_app_id ? String(cfg.virtual_app_id) : "",
      builtin,
      core_protected: Boolean(cfg.core_protected ?? entry.core_protected),
      removable: cfg.removable !== undefined ? Boolean(cfg.removable) : !builtin,
      availability: avail.label,
      availability_id: avail.id,
      quality_tier: avail.id === "core_os" ? "core" : (builtin ? "official" : "community"),
      platform_modes: Object.fromEntries(PLATFORMS.map((p) => [p.id, resolvePlatformMode(cfg, p.id)])),
      preset_defaults: Object.fromEntries(PRESETS.map((id) => [id, resolvePresetEnabled(cfg, id)])),
      companion_requirements: Array.isArray(cfg.companion_requirements) ? cfg.companion_requirements.map(String) : [],
      facets: Array.isArray(cfg.facets) ? cfg.facets : [],
      capabilities: Array.isArray(cfg.capabilities) ? cfg.capabilities : [],
      permissions: Array.isArray(cfg.permissions) ? cfg.permissions : [],
      allowed_domains: Array.isArray(cfg.allowed_domains) ? cfg.allowed_domains : [],
      config_options: buildConfigRows(cfg, trEn),
      secrets: buildSecretRows(cfg, trEn),
      docs_markdown: strippedDocs,
      docs_html: renderMarkdownToSimpleHtml(strippedDocs),
      has_de: hasDe,
      updated_at: history.updated_at || "",
      created_at: history.created_at || "",
      commit_count: history.commit_count || 0,
      changelog: Array.isArray(history.changelog) ? history.changelog : [],
      store_url: storeUrl,
      docs_url: storeUrl,
      source_url: cached?.source_url || (repoUrl ? `${repoUrl}/tree/main/plugins/${relPath}` : ""),
      edit_docs_url: repoUrl ? `${repoUrl}/edit/main/plugins/${relPath}/DOCS.md` : "",
      issues_url: cached?.issues_url || (repoUrl ? `${repoUrl}/issues/new?title=${encodeURIComponent(`[Plugin: ${slug}] `)}&labels=plugin` : ""),
      my_url: myUrl,
      app_link: cached?.app_link || `${appScheme}://store/plugin/${enc}`,
      icon: hasIcon ? `${basePrefix}/docs-assets/plugins/${slug}.svg`.replace(/\/+/g, "/") : null,
      store_href: storeHref,
      docs_href: storeHref,
      my_href: myHref,
      url: storeHref,
    });
  }

  if (!catalog.length) return { pages: [], storeMeta: null };
  const audioExtensions = extractAudioExtensions(pluginsDir, repo, sourceDir, repoUrl, siteUrl, appScheme, cacheAudio);
  const examples = extractExamples(pluginsDir, sourceDir, repoUrl, siteUrl, appScheme, cacheExamples);

  const counts = {
    plugins: catalog.length,
    coreOs: catalog.filter((c) => c.availability_id === "core_os").length,
    defaultOn: catalog.filter((c) => c.availability_id === "default_on").length,
    optIn: catalog.filter((c) => c.availability_id === "opt_in").length,
    audioExtensions: audioExtensions.length,
    examples: examples.length,
  };

  if (publicDest) {
    const storeOut = path.join(publicDest, "store", "catalog.json");
    fs.mkdirSync(path.dirname(storeOut), { recursive: true });
    fs.writeFileSync(
      storeOut,
      `${JSON.stringify({
        schema_version: "2.1",
        repo_url: repoUrl,
        site_url: siteUrl,
        app_scheme: appScheme,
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

  const catalogDoc = writeLivePluginsCatalogDoc(docsDest, catalog, counts, basePrefix, audioExtensions.length, examples.length);

  return {
    pages: catalogDoc ? [catalogDoc] : [],
    storeMeta: {
      enabled: storeCfg?.enabled !== false,
      title: String(storeCfg?.title || "Plugin Store"),
      subtitle: String(storeCfg?.subtitle || ""),
      appScheme,
      androidPackage: String(storeCfg?.android_package || "de.fabiseitz.launcher"),
      pwaProtocol: String(storeCfg?.pwa_protocol || "web+smarthome"),
      releasesUrl: String(storeCfg?.releases_url || (repoUrl ? `${repoUrl}/releases` : "")),
      myEnabled: storeCfg?.my_enabled !== false,
      counts,
    },
  };
}
