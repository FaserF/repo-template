import fs from "node:fs";
import path from "node:path";
import yaml from "js-yaml";
import picomatch from "picomatch";
import {
  splitFrontmatter as sharedSplitFrontmatter,
  deriveDocTitle,
  stripLeadingDuplicateH1,
  convertGithubAlerts,
  convertMermaidFencesToHtml,
} from "../../frontend-template/astro-ui/src/lib/docs-preprocess.mjs";
import { extractProjectReference } from "./extract-project-ref.mjs";
import { interpolateDynamicText } from "./dynamic-vars.mjs";

export { convertMermaidFencesToHtml };

export function splitFrontmatter(markdown) {
  return sharedSplitFrontmatter(markdown, yaml.load);
}

export function deriveTitle(filePath, fm, body) {
  return deriveDocTitle(filePath, fm, body, "Overview");
}

export function convertGithubAlertsToHtml(markdown) {
  return convertGithubAlerts(markdown, {
    format: "html",
    classPrefix: "wt-alert",
    allowLegacyBold: false,
  });
}

function walkFiles(dir, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) walkFiles(full, out);
    else if (entry.isFile()) out.push(full);
  }
  return out;
}

function slugFromRel(rel) {
  const noExt = rel.replace(/\\/g, "/").replace(/\.(?:md|mdx)$/i, "");
  return noExt.replace(/\/index$/i, "").toLowerCase();
}

export async function ingestWebsiteDocs({
  sourceDir,
  docsCfg,
  docsDest,
  publicDest,
  basePrefix,
  siteUrl = "",
  storeCfg = null,
  repoUrl,
  branch,
  metrics = null,
}) {
  fs.rmSync(docsDest, { recursive: true, force: true });
  fs.mkdirSync(docsDest, { recursive: true });
  if (docsCfg?.enabled === false) return { pages: [], searchIndex: [] };

  const docsRel = String(docsCfg?.dir || "docs").replace(/^\/+|\/+$/g, "");
  const docsSrc = path.join(sourceDir, docsRel);
  const excludeMatchers = (docsCfg?.exclude || []).map((g) => picomatch(g));
  const isHaStoreMode = storeCfg?.mode === "ha-ecosystem";
  const haAddonSlugs = new Set();
  if (isHaStoreMode) {
    excludeMatchers.push(picomatch("addons/**"));
    if (fs.existsSync(sourceDir)) {
      for (const e of fs.readdirSync(sourceDir, { withFileTypes: true })) {
        if (!e.isDirectory() || e.name.startsWith(".") || e.name.startsWith("_")) continue;
        const cfgFile = path.join(sourceDir, e.name, "config.yaml");
        if (!fs.existsSync(cfgFile)) continue;
        try {
          const parsed = yaml.loadAll(fs.readFileSync(cfgFile, "utf-8").replace(/^\uFEFF/, ""));
          const merged = Object.assign({}, ...parsed.filter((d) => d && typeof d === "object"));
          const slug = String(merged.slug || e.name).toLowerCase().replace(/[^a-z0-9_-]/g, "");
          if (slug) haAddonSlugs.add(slug);
        } catch {
          haAddonSlugs.add(e.name.toLowerCase().replace(/[^a-z0-9_-]/g, ""));
        }
      }
    }
  }
  const pages = [];
  const searchIndex = [];

  const pluginRepoPath = path.join(sourceDir, "plugins", "repository.json");
  let hasPluginRepo = false;
  if (fs.existsSync(pluginRepoPath)) {
    try {
      const parsed = JSON.parse(fs.readFileSync(pluginRepoPath, "utf-8").replace(/^\uFEFF/, ""));
      hasPluginRepo = Array.isArray(parsed?.plugins) && parsed.plugins.length > 0;
    } catch {
      hasPluginRepo = false;
    }
  }

  const copyDocAsset = (absPath, relFromDocs) => {
    const dest = path.join(publicDest, "docs-assets", relFromDocs);
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    fs.copyFileSync(absPath, dest);
  };

  if (fs.existsSync(docsSrc) && fs.statSync(docsSrc).isDirectory()) {
    const mdSet = new Set();
    for (const f of walkFiles(docsSrc)) {
      const rel = path.relative(docsSrc, f).replace(/\\/g, "/");
      if (rel.toLowerCase() === "index.html") continue;
      if (excludeMatchers.some((m) => m(rel))) continue;
      if (/\.(?:png|jpe?g|webp|gif|svg|ico)$/i.test(rel)) copyDocAsset(f, rel);
      else if (/\.(?:md|mdx)$/i.test(rel)) mdSet.add(rel);
    }

    const resolveDocSlug = (relPath) => {
      const s = slugFromRel(relPath);
      if (hasPluginRepo && s === "plugins") return "plugins-overview";
      return s;
    };

    const validSlugs = new Set([...mdSet].map(resolveDocSlug));
    const cleanRepo = String(repoUrl || "").replace(/\/+$/, "");

    for (const rel of [...mdSet].sort()) {
      const srcPath = path.join(docsSrc, rel);
      const raw = fs.readFileSync(srcPath, "utf-8");
      const { data, body: rawBody } = splitFrontmatter(raw);
      const rawSlug = slugFromRel(rel);
      const isRemappedPluginsOverview = hasPluginRepo && rawSlug === "plugins";
      const slug = isRemappedPluginsOverview ? "plugins-overview" : rawSlug;
      const title = isRemappedPluginsOverview ? "Plugins Overview" : deriveTitle(srcPath, data, rawBody);
      let body = stripLeadingDuplicateH1(rawBody, title, { stripAny: true });
      if (metrics) body = interpolateDynamicText(body, metrics);
      body = convertGithubAlertsToHtml(body);
      body = convertMermaidFencesToHtml(body);
      const relDir = path.posix.dirname(rel);

      body = body.replace(/(!?\[[^\]]*\]\()([^)\s]+)([^)]*\))/g, (match, pre, target, post) => {
        if (/^(?:https?:|\/\/|data:|mailto:|tel:|#)/i.test(target)) return match;
        const isImg = pre.startsWith("!");
        const [pPart, hash] = target.split("#");
        const anchor = hash ? `#${hash}` : "";
        const resolved = path.posix.normalize(path.posix.join(relDir === "." ? "" : relDir, pPart));
        if (resolved.startsWith("..")) {
          if (cleanRepo) {
            const fromRoot = path.posix.normalize(path.posix.join(docsRel, pPart));
            if (!fromRoot.startsWith("..")) {
              return `${pre}${cleanRepo}/${isImg ? "raw" : "blob"}/${branch}/${fromRoot}${anchor}${post}`;
            }
          }
          return match;
        }
        if (isImg) return `${pre}${basePrefix}/docs-assets/${resolved}${post}`.replace(/\/+/g, "/");
        if (/\.(?:md|mdx)$/i.test(resolved)) {
          const s = resolveDocSlug(resolved);
          if (isHaStoreMode && /^addons\/[^/]+$/.test(s)) {
            const addonSlug = s.slice("addons/".length);
            const href = addonSlug !== "index" && haAddonSlugs.has(addonSlug)
              ? `${basePrefix}/store/${addonSlug}/`
              : `${basePrefix}/store/?tab=addon`;
            return `${pre}${href.replace(/\/+/g, "/")}${anchor}${post}`;
          }
          if (validSlugs.has(s)) {
            const href = s === "index" ? `${basePrefix}/docs/` : `${basePrefix}/docs/${s}/`;
            return `${pre}${href.replace(/\/+/g, "/")}${anchor}${post}`;
          }
        }
        return match;
      });
      body = body.replace(/(<img\b[^>]*?\bsrc=["'])([^"']+)(["'])/gi, (match, pre, target, post) => {
        if (/^(?:https?:|\/\/|data:|\/)/i.test(target)) return match;
        const resolved = path.posix.normalize(path.posix.join(relDir === "." ? "" : relDir, target));
        if (resolved.startsWith("..")) return match;
        return `${pre}${`${basePrefix}/docs-assets/${resolved}`.replace(/\/+/g, "/")}${post}`;
      });

      const customGroup = typeof data.group === "string" ? data.group.trim() : "";
      const group = isRemappedPluginsOverview
        ? "Plugins"
        : customGroup
          ? customGroup
          : rel.includes("/")
            ? rel.split("/")[0].replace(/[-_]+/g, " ").replace(/\b\w/g, (c) => c.toUpperCase())
            : "General";
      const rawOrder = data.order ?? data.nav_order;
      const numericOrder = rawOrder !== undefined && rawOrder !== null && rawOrder !== "" ? Number(rawOrder) : NaN;
      const description = data.description
        ? (metrics ? interpolateDynamicText(String(data.description).trim(), metrics) : String(data.description).trim())
        : "";
      const fmObj = {
        title,
        ...(description ? { description } : {}),
        group,
        ...(Number.isFinite(numericOrder)
          ? { order: numericOrder }
          : isRemappedPluginsOverview
            ? { order: 38 }
            : {}),
      };
      const outRel = isRemappedPluginsOverview ? "plugins-overview.md" : rel.replace(/\.mdx$/i, ".md");
      const outFile = path.join(docsDest, outRel);
      fs.mkdirSync(path.dirname(outFile), { recursive: true });
      fs.writeFileSync(outFile, `---\n${yaml.dump(fmObj).trim()}\n---\n\n${body.trimStart()}\n`, "utf-8");

      const url = slug === "index" ? `${basePrefix}/docs/` : `${basePrefix}/docs/${slug}/`;
      const cleanExcerpt = body.replace(/```[\s\S]*?```/g, " ").replace(/<[^>]+>/g, " ").replace(/[#*_>`[\]()]/g, " ").replace(/\s+/g, " ").trim().slice(0, 220);
      pages.push({
        slug,
        title,
        ...(description ? { description } : {}),
        group,
        url: url.replace(/\/+/g, "/"),
        order: fmObj.order ?? 99,
      });
      searchIndex.push({ title, group, url: url.replace(/\/+/g, "/"), excerpt: cleanExcerpt });
    }
  }

  const rootExtras = [
    { enabled: true, file: "README.md", slug: "readme", title: "Overview (README)", order: 1, stripExclude: true },
    { enabled: true, file: "EXAMPLES.md", slug: "examples", title: "Examples", order: 20 },
    { enabled: true, file: "SETUP.md", slug: "setup", title: "Setup Guide", order: 25 },
    { enabled: true, file: "CONTRIBUTING.md", slug: "contributing", title: "Contributing", order: 88 },
    { enabled: docsCfg?.include_changelog !== false, file: "CHANGELOG.md", slug: "changelog", title: "Changelog", order: 90 },
    { enabled: docsCfg?.include_security !== false, file: "SECURITY.md", slug: "security", title: "Security Policy", order: 92 },
    { enabled: docsCfg?.include_architecture !== false, file: "ARCHITECTURE.md", slug: "architecture", title: "Architecture", order: 30 },
    { enabled: true, file: "THIRD_PARTY_NOTICES.md", slug: "third-party-notices", title: "Third-Party Notices", order: 95 },
  ];

  const sanitizeRootExtra = (markdown, title) => {
    let body = stripLeadingDuplicateH1(markdown, title, { stripAny: true });
    const cleanRepo = String(repoUrl || "").replace(/\/+$/, "");
    let inFence = false;
    body = body.split("\n").map((line) => {
      if (/^\s*(?:`{3,}|~{3,})/.test(line)) { inFence = !inFence; return line; }
      if (inFence) return line;
      let out = /^#\s+/.test(line) ? `#${line}` : line;
      out = out.replace(/(!?\[[^\]]*\]\()([^)\s]+)([^)]*\))/g, (match, pre, target, post) => {
        if (/^(?:https?:|\/\/|data:|mailto:|tel:|#)/i.test(target)) return match;
        const clean = target.replace(/^\.\//, "");
        if (/^security\.md$/i.test(clean)) return `${pre}${basePrefix}/docs/security/${post}`.replace(/\/+/g, "/");
        if (/^changelog\.md$/i.test(clean)) return `${pre}${basePrefix}/docs/changelog/${post}`.replace(/\/+/g, "/");
        if (cleanRepo) return `${pre}${cleanRepo}/${pre.startsWith("!") ? "raw" : "blob"}/${branch}/${clean}${post}`;
        return match;
      });
      out = out.replace(/(\b(?:src|srcset)=["'])([^"']+)(["'])/gi, (match, pre, target, post) => {
        if (/^(?:https?:|\/\/|data:|\/)/i.test(target)) return match;
        const clean = target.replace(/^\.\//, "");
        if (clean.startsWith(`${docsRel}/`)) {
          return `${pre}${basePrefix}/docs-assets/${clean.slice(docsRel.length + 1)}${post}`.replace(/\/+/g, "/");
        }
        if (cleanRepo) return `${pre}${cleanRepo}/raw/${branch}/${clean}${post}`;
        return match;
      });
      return out;
    }).join("\n");
    return convertMermaidFencesToHtml(convertGithubAlertsToHtml(body));
  };

  for (const extra of rootExtras) {
    if (!extra.enabled) continue;
    const abs = path.join(sourceDir, extra.file);
    if (!fs.existsSync(abs) || pages.some((p) => p.slug === extra.slug)) continue;
    let raw = fs.readFileSync(abs, "utf-8");
    if (extra.stripExclude) {
      raw = raw.replace(/<!--\s*ha-marketplace:exclude-start\s*-->[\s\S]*?<!--\s*ha-marketplace:exclude-end\s*-->/gi, "");
    }
    const { body: rawBody } = splitFrontmatter(raw);
    const interpolatedRaw = metrics ? interpolateDynamicText(rawBody, metrics) : rawBody;
    const body = sanitizeRootExtra(interpolatedRaw, extra.title);
    const fmObj = { title: extra.title, group: "Project", order: extra.order };
    fs.writeFileSync(path.join(docsDest, `${extra.slug}.md`), `---\n${yaml.dump(fmObj).trim()}\n---\n\n${body.trimStart()}\n`, "utf-8");
    const url = `${basePrefix}/docs/${extra.slug}/`.replace(/\/+/g, "/");
    pages.push({ slug: extra.slug, title: extra.title, group: "Project", url, order: extra.order });
    searchIndex.push({
      title: extra.title,
      group: "Project",
      url,
      excerpt: body.replace(/<[^>]+>/g, " ").replace(/[#*_>`[\]()]/g, " ").replace(/\s+/g, " ").trim().slice(0, 220),
    });
  }

  const refRes = await extractProjectReference({ sourceDir, docsDest, publicDest, basePrefix, siteUrl, storeCfg, repoUrl });
  for (const p of refRes.pages) {
    const existingIdx = pages.findIndex((x) => x.slug === p.slug);
    if (existingIdx >= 0) {
      // Live auto-generated reference docs (e.g. plugins-catalog) supersede static copies.
      pages[existingIdx] = p;
      const sIdx = searchIndex.findIndex((x) => x.url === p.url);
      const nextSearch = {
        title: p.title,
        group: p.group,
        url: p.url,
        excerpt: `${p.description || p.title}`.slice(0, 220),
      };
      if (sIdx >= 0) searchIndex[sIdx] = nextSearch;
      else searchIndex.push(nextSearch);
    } else {
      pages.push(p);
    }
  }
  searchIndex.push(...refRes.searchIndex.filter((s) => !searchIndex.some((x) => x.url === s.url)));

  const GROUP_RANK = [
    "Start Here",
    "Platforms",
    "Features & Media",
    "Media & Cast",
    "Smart Home",
    "Smart Home & Automation",
    "Plugins",
    "Plugins & Integrations",
    "Operations & Reference",
    "Reference",
    "General",
    "Project",
  ];
  const groupIndex = (g) => {
    const idx = GROUP_RANK.indexOf(g);
    return idx >= 0 ? idx : GROUP_RANK.length;
  };
  pages.sort((a, b) => groupIndex(a.group) - groupIndex(b.group) || a.order - b.order || a.title.localeCompare(b.title));
  return { pages, searchIndex, storeMeta: refRes.storeMeta || null };
}
