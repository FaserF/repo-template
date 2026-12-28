#!/usr/bin/env node
/**
 * FaserF Website Template Ingestion Engine
 * Validates .website.yml against website.schema.json, copies local assets,
 * ingests docs markdown files (excluding docs/index.html) + root markdown extras,
 * generates PWA files, public/_headers (noindex on legal routes), and generated-website.json.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import yaml from "js-yaml";
import Ajv from "ajv";
import { generateDocsPwaAssets } from "../../pages-template/scripts/generate-pwa.mjs";
import {
  ingestWebsiteDocs,
  convertGithubAlertsToHtml,
  convertMermaidFencesToHtml,
} from "./ingest-docs-helper.mjs";
import { buildDemo, extractDemoSubRoute } from "./build-demo.mjs";
import { collectDynamicMetrics, interpolateDeep } from "./dynamic-vars.mjs";
import { execSync } from "node:child_process";

function copyStaticDir(src, dest) {
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, entry.name);
    const d = path.join(dest, entry.name);
    if (entry.isDirectory()) copyStaticDir(s, d);
    else fs.copyFileSync(s, d);
  }
}

function buildStaticMounts({ sourceDir, publicDest, mounts }) {
  if (!Array.isArray(mounts) || mounts.length === 0) return [];
  const realRoot = fs.realpathSync(sourceDir);
  const mounted = [];
  for (const m of mounts) {
    const srcDir = path.resolve(sourceDir, String(m.source_dir));
    const relSrc = path.relative(sourceDir, srcDir);
    if (path.isAbsolute(String(m.source_dir)) || relSrc.startsWith("..") || path.isAbsolute(relSrc)) {
      console.warn(`Skipping static_mounts[${m.name}] outside sourceDir: ${m.source_dir}`);
      continue;
    }
    if (!fs.existsSync(srcDir) || !fs.statSync(srcDir).isDirectory()) {
      console.warn(`Missing static_mounts[${m.name}] source_dir: ${m.source_dir}`);
      continue;
    }
    const realSrcRel = path.relative(realRoot, fs.realpathSync(srcDir));
    if (realSrcRel.startsWith("..") || path.isAbsolute(realSrcRel)) {
      console.warn(`Skipping static_mounts[${m.name}] symlink outside sourceDir`);
      continue;
    }
    if (m.build_cmd) {
      execSync(String(m.build_cmd), { cwd: srcDir, stdio: "inherit" });
    }
    const distSub = m.dist_subdir ? path.join(srcDir, String(m.dist_subdir)) : srcDir;
    const copyFrom = fs.existsSync(distSub) ? distSub : srcDir;
    const cleanMount = String(m.mount_path).replace(/^\/+|\/+$/g, "");
    if (!cleanMount || cleanMount.includes("..")) {
      console.warn(`Skipping invalid static_mounts[${m.name}] mount_path: ${m.mount_path}`);
      continue;
    }
    const targetDir = path.join(publicDest, cleanMount);
    copyStaticDir(copyFrom, targetDir);
    mounted.push({ name: m.name, mountPath: `/${cleanMount}/` });
  }
  return mounted;
}

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCHEMA_PATH = path.resolve(__dirname, "../schema/website.schema.json");

function parseArgs(argv) {
  const args = {
    source: ".",
    out: path.resolve(__dirname, ".."),
    configPath: ".website.yml",
    basePath: process.env.INPUT_BASE_PATH || "",
    siteUrl: process.env.INPUT_SITE_URL || "",
    customDomain: process.env.INPUT_CUSTOM_DOMAIN || "",
  };
  for (let i = 0; i < argv.length; i += 1) {
    const k = argv[i];
    const v = argv[i + 1];
    if (k === "--source" && v) { args.source = v; i += 1; }
    else if (k === "--out" && v) { args.out = v; i += 1; }
    else if (k === "--config-path" && v) { args.configPath = v; i += 1; }
    else if (k === "--base-path" && v) { args.basePath = v; i += 1; }
    else if (k === "--site-url" && v) { args.siteUrl = v; i += 1; }
    else if (k === "--custom-domain" && v) { args.customDomain = v; i += 1; }
  }
  return args;
}

function flattenDict(obj, prefix = "", out = {}) {
  if (!obj || typeof obj !== "object") return out;
  for (const [k, v] of Object.entries(obj)) {
    const key = prefix ? `${prefix}.${k}` : k;
    if (v && typeof v === "object" && !Array.isArray(v)) flattenDict(v, key, out);
    else if (typeof v === "string" || typeof v === "number" || typeof v === "boolean") out[key] = String(v);
  }
  return out;
}

function normalizeBasePath(raw) {
  const trimmed = String(raw || "/").trim();
  if (!trimmed || trimmed === "/") return "/";
  return `/${trimmed.replace(/^\/+|\/+$/g, "")}`;
}

function renderCustomSectionHtml(raw) {
  const enhanced = convertMermaidFencesToHtml(convertGithubAlertsToHtml(String(raw || "").replace(/\r\n/g, "\n")));
  return enhanced
    .split(/\n{2,}/)
    .map((block) => {
      const trimmed = block.trim();
      if (!trimmed) return "";
      return /^<(?:\/?[a-zA-Z]|!)/.test(trimmed) ? trimmed : `<p>${trimmed}</p>`;
    })
    .filter(Boolean)
    .join("\n");
}

function buildCustomSections(rawSections, sourceDir) {
  if (!Array.isArray(rawSections)) return [];
  const realRoot = fs.realpathSync(sourceDir);
  return rawSections.map((sec) => {
    let raw = sec.body || "";
    if (sec.markdown_file) {
      const mdPath = path.resolve(sourceDir, String(sec.markdown_file));
      const rel = path.relative(sourceDir, mdPath);
      if (path.isAbsolute(String(sec.markdown_file)) || rel.startsWith("..") || path.isAbsolute(rel)) {
        console.warn(`Skipping custom_sections[${sec.id}] markdown_file outside sourceDir: ${sec.markdown_file}`);
      } else if (fs.existsSync(mdPath) && fs.statSync(mdPath).isFile()) {
        const realRel = path.relative(realRoot, fs.realpathSync(mdPath));
        if (realRel.startsWith("..") || path.isAbsolute(realRel)) {
          console.warn(`Skipping custom_sections[${sec.id}] symlink outside sourceDir: ${sec.markdown_file}`);
        } else {
          raw = fs.readFileSync(mdPath, "utf-8").replace(/^\uFEFF/, "");
        }
      } else {
        console.warn(`Missing custom_sections[${sec.id}] markdown_file: ${sec.markdown_file}`);
      }
    }
    return { id: sec.id, slot: sec.slot, heading: sec.heading, lead: sec.lead, html: renderCustomSectionHtml(raw) };
  });
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const sourceDir = path.resolve(args.source);
  const outDir = path.resolve(args.out);
  const cfgFile = path.isAbsolute(args.configPath) ? args.configPath : path.join(sourceDir, args.configPath);
  if (!fs.existsSync(cfgFile)) {
    console.error(`Missing website config: ${cfgFile}`);
    process.exit(1);
  }

  const rawCfgLoaded = yaml.load(fs.readFileSync(cfgFile, "utf-8").replace(/^\uFEFF/, ""));
  const schema = JSON.parse(fs.readFileSync(SCHEMA_PATH, "utf-8"));
  const ajv = new Ajv({ allErrors: true, useDefaults: true });
  const validate = ajv.compile(schema);
  if (!validate(rawCfgLoaded)) {
    console.error("Invalid .website.yml:", validate.errors);
    process.exit(1);
  }
  const metrics = collectDynamicMetrics({ sourceDir, rawCfg: rawCfgLoaded });
  const rawCfg = interpolateDeep(rawCfgLoaded, metrics);

  const customDomain = args.customDomain || rawCfg.site.custom_domain || "";
  const basePath = customDomain ? "/" : normalizeBasePath(args.basePath || rawCfg.site.base_path || "/");
  const basePrefix = basePath === "/" ? "" : basePath;
  const siteUrl = args.siteUrl || (customDomain ? `https://${customDomain}` : rawCfg.site.url || "https://faserf.github.io");

  const publicDest = path.join(outDir, "public");
  const docsDest = path.join(outDir, "src", "content", "docs");
  fs.rmSync(publicDest, { recursive: true, force: true });
  fs.mkdirSync(publicDest, { recursive: true });

  const copySiteAsset = (val) => {
    if (!val || /^(?:https?:|\/\/|data:)/i.test(val)) return val;
    const clean = String(val).replace(/^\/+/, "");
    const abs = path.join(sourceDir, clean);
    if (!fs.existsSync(abs) || !fs.statSync(abs).isFile()) {
      return `${basePrefix}/${clean}`.replace(/\/+/g, "/");
    }
    const relOut = path.join("assets", path.basename(clean));
    const dest = path.join(publicDest, relOut);
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    // Avoid name collisions if different subdirs share basename
    let finalRel = relOut.replace(/\\/g, "/");
    if (fs.existsSync(dest)) {
      const safeRel = clean.replace(/[^a-zA-Z0-9._/-]/g, "-");
      finalRel = `assets/${safeRel}`;
      const altDest = path.join(publicDest, finalRel);
      fs.mkdirSync(path.dirname(altDest), { recursive: true });
      fs.copyFileSync(abs, altDest);
    } else {
      fs.copyFileSync(abs, dest);
    }
    return `${basePrefix}/${finalRel}`.replace(/\/+/g, "/");
  };

  const resolveMedia = (obj) => {
    if (!obj || typeof obj !== "object") return obj;
    const copy = { ...obj };
    if (copy.light_image) copy.light_image = copySiteAsset(copy.light_image);
    if (copy.dark_image) copy.dark_image = copySiteAsset(copy.dark_image);
    return copy;
  };

  const hero = resolveMedia(rawCfg.hero);
  const showcaseTabs = rawCfg.showcase_tabs
    ? { ...rawCfg.showcase_tabs, tabs: (rawCfg.showcase_tabs.tabs || []).map(resolveMedia) }
    : null;
  const bento = rawCfg.bento
    ? { ...rawCfg.bento, cards: (rawCfg.bento.cards || []).map(resolveMedia) }
    : null;
  const customSections = buildCustomSections(rawCfg.custom_sections, sourceDir);

  const docsRes = await ingestWebsiteDocs({
    sourceDir,
    docsCfg: rawCfg.docs || {},
    docsDest,
    publicDest,
    basePrefix,
    siteUrl: `${siteUrl.replace(/\/+$/, "")}${basePrefix}`,
    storeCfg: rawCfg.store || null,
    repoUrl: rawCfg.site.repo_url || "",
    branch: rawCfg.site.branch || "main",
    metrics,
  });

  const demoMeta = buildDemo({
    sourceDir,
    publicDest,
    demoCfg: rawCfg.demo || null,
    basePrefix,
  });

  const staticMounts = buildStaticMounts({
    sourceDir,
    publicDest,
    mounts: rawCfg.static_mounts || [],
  });

  generateDocsPwaAssets({
    publicDest,
    title: rawCfg.site.title,
    shortName: rawCfg.site.title.slice(0, 20),
    description: rawCfg.site.description || rawCfg.site.title,
    basePrefix,
    repoUrl: rawCfg.site.repo_url || "https://github.com/FaserF/repo-template",
    eco: rawCfg.theme?.eco || "app",
  });

  fs.writeFileSync(path.join(publicDest, "docs-search.json"), `${JSON.stringify(docsRes.searchIndex, null, 2)}\n`, "utf-8");

  const headers = [
    "/impressum*",
    "  X-Robots-Tag: noindex, nofollow, noarchive",
    "",
    "/datenschutzerklaerung*",
    "  X-Robots-Tag: noindex, nofollow, noarchive",
    "",
    "/*",
    "  X-Content-Type-Options: nosniff",
    "  Referrer-Policy: strict-origin-when-cross-origin",
    "",
  ].join("\n");
  fs.writeFileSync(path.join(publicDest, "_headers"), headers, "utf-8");

  if (demoMeta?.enabled) {
    const demoBase = `${basePrefix}/demo`.replace(/\/+/g, "/");
    const subPrefixes = new Set();
    for (const rawRoute of demoMeta.routes || []) {
      const relSub = extractDemoSubRoute(rawRoute, basePrefix);
      if (!relSub || relSub.includes("..")) continue;
      const firstSeg = relSub.split("/")[0];
      if (!firstSeg || firstSeg.includes(".") || firstSeg === "assets") continue;
      subPrefixes.add(`${demoBase}/${firstSeg}`);
    }
    if (subPrefixes.size > 0) {
      const redirects = [...subPrefixes]
        .sort()
        .map((prefix) => `${prefix}/* ${demoBase}/index.html 200`)
        .concat([""])
        .join("\n");
      fs.writeFileSync(path.join(publicDest, "_redirects"), redirects, "utf-8");
    }
  }

  if (customDomain) {
    fs.writeFileSync(path.join(publicDest, "CNAME"), `${customDomain}\n`, "utf-8");
  }

  const generated = {
    site: {
      ...rawCfg.site,
      url: siteUrl,
      basePath,
      basePrefix,
      logo: rawCfg.site.logo ? copySiteAsset(rawCfg.site.logo) : "",
    },
    theme: rawCfg.theme || { default_mode: "auto", eco: "app" },
    hero,
    notice: rawCfg.notice || null,
    installTabs: rawCfg.install_tabs || null,
    showcaseTabs,
    bento,
    comparison: rawCfg.comparison || null,
    editionsOrDownloads: rawCfg.editions_or_downloads || null,
    customSections,
    contactModal: rawCfg.contact_modal || { enabled: false },
    demo: demoMeta,
    staticMounts,
    store: docsRes.storeMeta || (rawCfg.store?.enabled ? {
      enabled: true,
      title: rawCfg.store.title || `${rawCfg.site.title} Store`,
      subtitle: rawCfg.store.subtitle || "",
      appScheme: rawCfg.store.app_scheme || "faserf-app",
      altSchemes: Array.isArray(rawCfg.store.alt_schemes) ? rawCfg.store.alt_schemes : [],
      androidPackage: rawCfg.store.android_package || "",
      pwaProtocol: rawCfg.store.pwa_protocol || "",
      releasesUrl: rawCfg.store.releases_url || "",
      myEnabled: rawCfg.store.my_enabled !== false,
    } : null),
    docs: {
      enabled: rawCfg.docs?.enabled !== false,
      title: rawCfg.docs?.title || "Documentation",
      pages: docsRes.pages,
    },
    i18n: {
      en: flattenDict(rawCfg.i18n?.en || {}),
      de: flattenDict(rawCfg.i18n?.de || {}),
    },
  };

  fs.writeFileSync(path.join(outDir, "generated-website.json"), `${JSON.stringify(generated, null, 2)}\n`, "utf-8");
  console.log(`Ingested website "${generated.site.title}" (base=${basePath}, docs=${docsRes.pages.length} page(s))`);
}

main().catch((err) => {
  console.error("Failed to ingest website:", err);
  process.exit(1);
});
