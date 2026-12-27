import crypto from "node:crypto";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import {
  buildConfigRows,
  collectGitFallback,
  readYaml,
  renderMarkdownToSimpleHtml,
} from "./extract-plugin-helpers.mjs";
import { fetchHaIntegrations, inferHaCategory } from "./extract-ha-github.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SKIP_DIRS = new Set(["docs", "scripts", "demo", "tests", "node_modules", "dist", "public", "src"]);
const MY_HA_ADDON_REPO = "https://my.home-assistant.io/redirect/supervisor_add_addon_repository/?repository_url=";
const MY_HA_ADDON = "https://my.home-assistant.io/redirect/supervisor_addon/?addon=";
const repoHash = (url) => crypto.createHash("sha1").update(String(url).trim()).digest("hex").slice(0, 8);

function buildAddonConfigRows(cfg, trEn, trDe) {
  const rows = buildConfigRows(cfg, trEn);
  const schema = cfg.schema && typeof cfg.schema === "object" ? cfg.schema : {};
  const deCfg = trDe?.configuration && typeof trDe.configuration === "object" ? trDe.configuration : {};
  return rows.map((r) => {
    const rawType = schema[r.key] !== undefined ? String(schema[r.key]) : r.type;
    const deEntry = deCfg[r.key] && typeof deCfg[r.key] === "object" ? deCfg[r.key] : {};
    return {
      ...r,
      required: rawType ? !rawType.trim().endsWith("?") : false,
      ...(deEntry.name ? { de_label: String(deEntry.name) } : {}),
      ...(deEntry.description ? { de_description: String(deEntry.description) } : {}),
    };
  });
}

function buildPortsRows(cfg) {
  const ports = cfg.ports && typeof cfg.ports === "object" ? cfg.ports : {};
  const desc = cfg.ports_description && typeof cfg.ports_description === "object" ? cfg.ports_description : {};
  return Object.entries(ports).map(([container, host]) => ({
    container: String(container),
    host: host === null || host === undefined ? null : (typeof host === "number" ? host : String(host)),
    description: desc[container] ? String(desc[container]) : "",
  }));
}

function sanitizeText(value) {
  return String(value ?? "").replace(/\r\n/g, "\n").trim();
}

function resolveAddonIcon(addonDir, slug, publicDest, basePrefix) {
  for (const name of ["icon.svg", "icon.png", "logo.png"]) {
    const src = path.join(addonDir, name);
    if (!fs.existsSync(src) || !fs.statSync(src).isFile()) continue;
    if (!publicDest) return null;
    const ext = path.extname(name).toLowerCase();
    const dest = path.join(publicDest, "docs-assets", "store", `${slug}${ext}`);
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    fs.copyFileSync(src, dest);
    return `${basePrefix}/docs-assets/store/${slug}${ext}`.replace(/\/+/g, "/");
  }
  return null;
}

function readAddonDocs(addonDir) {
  const parts = [];
  for (const file of ["DOCS.md", "README.md"]) {
    const full = path.join(addonDir, file);
    if (!fs.existsSync(full)) continue;
    const raw = fs.readFileSync(full, "utf-8").replace(/^\uFEFF/, "").replace(/^#\s+.+\r?\n+/, "").trim();
    if (raw) {
      parts.push(raw);
      break;
    }
  }
  return parts.join("\n\n").slice(0, 14000);
}

function extractLocalAddons(sourceDir, publicDest, basePrefix, siteUrl, storeCfg, repoUrl) {
  const cleanRepo = String(storeCfg?.addon_repo_url || repoUrl || "").replace(/\/+$/, "");
  const edgeRepo = String(storeCfg?.edge_repo_url || (cleanRepo ? `${cleanRepo}#edge` : ""));
  const demoBase = String(storeCfg?.demo_configurator_base || `${basePrefix}/demo/?addon=`);
  const myHaStable = cleanRepo ? `${MY_HA_ADDON_REPO}${encodeURIComponent(cleanRepo)}` : "";
  const myHaEdge = edgeRepo ? `${MY_HA_ADDON_REPO}${encodeURIComponent(edgeRepo)}` : "";
  const branch = String(storeCfg?.branch || "master");

  const entries = fs.readdirSync(sourceDir, { withFileTypes: true })
    .filter((e) => e.isDirectory() && !e.name.startsWith(".") && !e.name.startsWith("_") && !SKIP_DIRS.has(e.name))
    .sort((a, b) => a.name.localeCompare(b.name, "en", { sensitivity: "base" }));

  const addons = [];
  for (const entry of entries) {
    const addonDir = path.join(sourceDir, entry.name);
    const cfgPath = path.join(addonDir, "config.yaml");
    if (!fs.existsSync(cfgPath)) continue;
    const cfg = readYaml(cfgPath);
    if (!cfg || !cfg.name) continue;

    const rawSlug = String(cfg.slug || entry.name);
    const slug = rawSlug.toLowerCase().replace(/[^a-z0-9_-]/g, "");
    if (!slug) continue;

    const trEn = readYaml(path.join(addonDir, "translations", "en.yaml"));
    const trDe = readYaml(path.join(addonDir, "translations", "de.yaml"));
    const hasDe = Boolean(trDe);
    const stage = String(cfg.stage || "stable").toLowerCase();
    const ingress = Boolean(cfg.ingress);
    const arch = Array.isArray(cfg.arch) ? cfg.arch.map(String) : [];
    const name = sanitizeText(cfg.name);
    const description = sanitizeText(cfg.description || name);
    const category = inferHaCategory(`${entry.name} ${name} ${description}`, "devops");
    const docsMd = readAddonDocs(addonDir);
    const icon = resolveAddonIcon(addonDir, slug, publicDest, basePrefix);
    const hist = collectGitFallback(sourceDir, entry.name, cleanRepo);
    const enc = encodeURIComponent(slug);
    const storeHref = `${basePrefix}/store/${slug}/`.replace(/\/+/g, "/");
    const storeUrl = siteUrl ? `${siteUrl.replace(/\/+$/, "")}/store/${enc}/` : storeHref;
    const myHref = `${basePrefix}/my/?redirect=addon&slug=${enc}`.replace(/\/+/g, "/");
    const myUrl = siteUrl ? `${siteUrl.replace(/\/+$/, "")}/my/?redirect=addon&slug=${enc}` : myHref;
    const normalizedDemoBase = demoBase.startsWith("http")
      ? demoBase
      : `${demoBase.startsWith(basePrefix) ? demoBase : `${basePrefix}${demoBase.startsWith("/") ? "" : "/"}${demoBase}`}`.replace(/\/+/g, "/");
    const demoHref = `${normalizedDemoBase}${encodeURIComponent(entry.name)}`;
    const repoForStage = stage === "experimental" && edgeRepo ? edgeRepo : cleanRepo;
    const supervisorSlug = repoForStage ? `${repoHash(repoForStage)}_${slug}` : slug;
    const myHaAddonUrl = repoForStage
      ? `${MY_HA_ADDON}${encodeURIComponent(supervisorSlug)}&repository_url=${encodeURIComponent(repoForStage)}`
      : "";
    const volumes = Array.isArray(cfg.map)
      ? cfg.map.map((m) => (typeof m === "string" ? m : String(m?.folder || m?.type || ""))).filter(Boolean)
      : [];

    addons.push({
      slug,
      name,
      version: sanitizeText(cfg.version || "0.0.0"),
      author: String(storeCfg?.github_owner || "FaserF"),
      description,
      kind: "addon",
      category,
      engine: ingress ? "ingress" : "supervisor",
      availability: stage === "experimental" ? "Edge / Experimental" : stage === "deprecated" ? "Deprecated" : "Stable Add-on",
      availability_id: stage === "experimental" ? "experimental" : stage === "deprecated" ? "archived" : "stable",
      quality_tier: "official",
      item_type: "addon",
      repo_name: entry.name,
      stage,
      arch,
      ingress,
      ingress_port: cfg.ingress_port ?? null,
      startup: String(cfg.startup || "services"),
      archived: stage === "deprecated",
      supervisor_addon_slug: supervisorSlug,
      my_ha_addon_url: myHaAddonUrl,
      my_ha_repo_url: myHaStable,
      my_ha_url: myHaAddonUrl || (stage === "experimental" && myHaEdge ? myHaEdge : myHaStable),
      my_ha_edge_url: myHaEdge,
      ports: buildPortsRows(cfg),
      volumes,
      demo_href: demoHref,
      platform_modes: {},
      config_options: buildAddonConfigRows(cfg, trEn, trDe),
      secrets: [],
      docs_markdown: docsMd,
      docs_html: renderMarkdownToSimpleHtml(docsMd),
      has_de: hasDe,
      updated_at: hist.updated_at || "",
      created_at: hist.created_at || "",
      commit_count: hist.commit_count || 0,
      changelog: hist.changelog || [],
      store_url: storeUrl,
      docs_url: storeUrl,
      source_url: cleanRepo ? `${cleanRepo}/tree/${branch}/${entry.name}` : "",
      edit_docs_url: cleanRepo ? `${cleanRepo}/edit/${branch}/${entry.name}/DOCS.md` : "",
      issues_url: cleanRepo ? `${cleanRepo}/issues/new?title=${encodeURIComponent(`[Add-on: ${entry.name}] `)}` : "",
      my_url: myUrl,
      app_link: myHaAddonUrl || myHaStable,
      icon,
      store_href: storeHref,
      docs_href: storeHref,
      my_href: myHref,
      url: storeHref,
    });
  }
  return addons;
}

export async function extractHaEcosystem(sourceDir, _docsDest, publicDest, basePrefix = "", opts = {}) {
  const storeCfg = opts.storeCfg || {};
  const repoUrl = String(opts.repoUrl || storeCfg.addon_repo_url || "").replace(/\/+$/, "");
  const siteUrl = String(opts.siteUrl || "").replace(/\/+$/, "");
  const owner = String(storeCfg.github_owner || "FaserF");
  const includeForks = storeCfg.include_forks !== false;
  const fleetPath = storeCfg.fleet_manifest
    ? path.resolve(sourceDir, String(storeCfg.fleet_manifest))
    : path.resolve(__dirname, "../../fleet.yml");

  const addons = extractLocalAddons(sourceDir, publicDest, basePrefix, siteUrl, storeCfg, repoUrl);
  const integrations = await fetchHaIntegrations({
    owner,
    fleetPath,
    includeForks,
    basePrefix,
    siteUrl,
    publicDest,
    localReposDir: opts.localReposDir ?? process.env.STORE_LOCAL_REPOS_DIR ?? "",
    offline: opts.offline ?? (process.env.STORE_OFFLINE === "1"),
  });

  const usedSlugs = new Set(addons.map((a) => a.slug));
  const merged = [...addons];
  for (const item of integrations) {
    let next = item;
    if (usedSlugs.has(item.slug)) {
      const altSlug = item.slug.startsWith("ha-") ? `${item.slug}-integration` : `ha-${item.slug}`;
      const enc = encodeURIComponent(altSlug);
      const storeHref = `${basePrefix}/store/${altSlug}/`.replace(/\/+/g, "/");
      next = {
        ...item,
        slug: altSlug,
        store_href: storeHref,
        docs_href: storeHref,
        url: storeHref,
        store_url: siteUrl ? `${siteUrl}/store/${enc}/` : storeHref,
        docs_url: siteUrl ? `${siteUrl}/store/${enc}/` : storeHref,
        my_href: `${basePrefix}/my/?redirect=integration&slug=${enc}`.replace(/\/+/g, "/"),
        my_url: siteUrl ? `${siteUrl}/my/?redirect=integration&slug=${enc}` : `${basePrefix}/my/?redirect=integration&slug=${enc}`.replace(/\/+/g, "/"),
      };
    }
    usedSlugs.add(next.slug);
    merged.push(next);
  }

  const counts = {
    plugins: merged.length,
    coreOs: 0,
    defaultOn: merged.filter((i) => !i.archived && i.stage !== "experimental").length,
    optIn: merged.filter((i) => i.stage === "experimental").length,
    audioExtensions: 0,
    examples: 0,
    addons: addons.length,
    integrations: integrations.length,
    stable: addons.filter((a) => a.stage === "stable").length,
    experimental: addons.filter((a) => a.stage === "experimental").length,
    archived: merged.filter((i) => i.archived).length,
    ingress: addons.filter((a) => a.ingress).length,
    hacs: integrations.filter((i) => i.hacs).length,
  };

  const addonRepoUrl = String(storeCfg.addon_repo_url || repoUrl || "");
  const edgeRepoUrl = String(storeCfg.edge_repo_url || (addonRepoUrl ? `${addonRepoUrl}#edge` : ""));

  if (publicDest) {
    const storeOut = path.join(publicDest, "store", "catalog.json");
    fs.mkdirSync(path.dirname(storeOut), { recursive: true });
    fs.writeFileSync(
      storeOut,
      `${JSON.stringify({
        schema_version: "2.0",
        mode: "ha-ecosystem",
        repo_url: repoUrl,
        site_url: siteUrl,
        github_owner: owner,
        addon_repo_url: addonRepoUrl,
        edge_repo_url: edgeRepoUrl,
        live_github_refresh: storeCfg.live_github_refresh !== false,
        app_scheme: String(storeCfg.app_scheme || "homeassistant"),
        releases_url: String(storeCfg.releases_url || (repoUrl ? `${repoUrl}/releases` : "")),
        counts,
        plugins: merged,
        audio_extensions: [],
        examples: [],
      }, null, 2)}\n`,
      "utf-8",
    );
  }

  return {
    pages: [],
    storeMeta: {
      enabled: storeCfg.enabled !== false,
      mode: "ha-ecosystem",
      title: String(storeCfg.title || "Home Assistant Ecosystem Store"),
      subtitle: String(storeCfg.subtitle || ""),
      githubOwner: owner,
      includeForks,
      addonRepoUrl,
      edgeRepoUrl,
      demoConfiguratorBase: String(storeCfg.demo_configurator_base || "/demo/?addon="),
      liveGithubRefresh: storeCfg.live_github_refresh !== false,
      appScheme: String(storeCfg.app_scheme || "homeassistant"),
      releasesUrl: String(storeCfg.releases_url || (repoUrl ? `${repoUrl}/releases` : "")),
      myEnabled: storeCfg.my_enabled !== false,
      counts,
    },
  };
}
