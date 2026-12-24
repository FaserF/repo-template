import fs from "node:fs";
import path from "node:path";
import yaml from "js-yaml";
import picomatch from "picomatch";

export function splitFrontmatter(markdown) {
  const norm = String(markdown || "").replace(/^\uFEFF/, "").replace(/\r\n/g, "\n");
  if (!norm.startsWith("---\n")) return { data: {}, body: norm };
  const end = norm.indexOf("\n---\n", 4);
  if (end === -1) return { data: {}, body: norm };
  try {
    const data = yaml.load(norm.slice(4, end)) || {};
    return { data: typeof data === "object" ? data : {}, body: norm.slice(end + 5) };
  } catch {
    return { data: {}, body: norm };
  }
}

export function deriveTitle(filePath, fm, body) {
  if (fm.title) return String(fm.title).trim();
  const h1 = body.match(/^#\s+(.+)$/m);
  if (h1) return h1[1].replace(/[*_`]/g, "").trim();
  const base = path.basename(filePath, path.extname(filePath));
  if (base.toLowerCase() === "index") return "Overview";
  return base.replace(/[-_]+/g, " ").replace(/\b\w/g, (c) => c.toUpperCase());
}

function stripLeadingDuplicateH1(body, title) {
  const normTitle = title.toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
  const lines = body.replace(/^\n+/, "").split("\n");
  if (lines[0] && /^#\s+/.test(lines[0])) {
    const h1Text = lines[0].replace(/^#\s+/, "").replace(/[*_`]/g, "").toLowerCase().replace(/[^a-z0-9]+/g, " ").trim();
    if (h1Text === normTitle || h1Text.length > 0) {
      return lines.slice(1).join("\n").replace(/^\n+/, "");
    }
  }
  return body;
}

export function convertGithubAlertsToHtml(markdown) {
  const lines = String(markdown || "").split("\n");
  const out = [];
  let inFence = false;
  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i];
    if (/^\s*(?:`{3,}|~{3,})/.test(line)) {
      inFence = !inFence;
      out.push(line);
      continue;
    }
    if (inFence) {
      out.push(line);
      continue;
    }
    const m = line.match(/^\s*>\s*\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*(.*)$/i);
    if (m) {
      const kind = m[1].toLowerCase();
      const bodyLines = [];
      if (m[2].trim()) bodyLines.push(m[2].trim());
      while (i + 1 < lines.length && /^\s*>/.test(lines[i + 1])) {
        i += 1;
        bodyLines.push(lines[i].replace(/^\s*>\s?/, ""));
      }
      out.push(`<aside class="wt-alert wt-alert--${kind}" role="note">`);
      out.push(`<span class="wt-alert__title">${m[1].toUpperCase()}</span>`);
      out.push("");
      out.push(...bodyLines);
      out.push("");
      out.push(`</aside>`);
      continue;
    }
    out.push(line);
  }
  return out.join("\n");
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

export function ingestWebsiteDocs({
  sourceDir,
  docsCfg,
  docsDest,
  publicDest,
  basePrefix,
  repoUrl,
  branch,
}) {
  fs.rmSync(docsDest, { recursive: true, force: true });
  fs.mkdirSync(docsDest, { recursive: true });
  if (docsCfg?.enabled === false) return { pages: [], searchIndex: [] };

  const docsRel = String(docsCfg?.dir || "docs").replace(/^\/+|\/+$/g, "");
  const docsSrc = path.join(sourceDir, docsRel);
  const excludeMatchers = (docsCfg?.exclude || []).map((g) => picomatch(g));
  const pages = [];
  const searchIndex = [];

  const copyDocAsset = (absPath, relFromDocs) => {
    const dest = path.join(publicDest, "docs-assets", relFromDocs);
    fs.mkdirSync(path.dirname(dest), { recursive: true });
    fs.copyFileSync(absPath, dest);
  };

  if (fs.existsSync(docsSrc) && fs.statSync(docsSrc).isDirectory()) {
    const all = walkFiles(docsSrc);
    const mdSet = new Set();
    for (const f of all) {
      const rel = path.relative(docsSrc, f).replace(/\\/g, "/");
      if (rel.toLowerCase() === "index.html") continue;
      if (excludeMatchers.some((m) => m(rel))) continue;
      if (/\.(?:png|jpe?g|webp|gif|svg|ico)$/i.test(rel)) {
        copyDocAsset(f, rel);
      } else if (/\.(?:md|mdx)$/i.test(rel)) {
        mdSet.add(rel);
      }
    }

    const validSlugs = new Set([...mdSet].map(slugFromRel));
    for (const rel of [...mdSet].sort()) {
      const srcPath = path.join(docsSrc, rel);
      const raw = fs.readFileSync(srcPath, "utf-8");
      const { data, body: rawBody } = splitFrontmatter(raw);
      const title = deriveTitle(srcPath, data, rawBody);
      let body = stripLeadingDuplicateH1(rawBody, title);
      body = convertGithubAlertsToHtml(body);
      const relDir = path.posix.dirname(rel);
      const cleanRepo = String(repoUrl || "").replace(/\/+$/, "");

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
        if (isImg) {
          return `${pre}${basePrefix}/docs-assets/${resolved}${post}`.replace(/\/+/g, "/");
        }
        if (/\.(?:md|mdx)$/i.test(resolved)) {
          const s = slugFromRel(resolved);
          if (validSlugs.has(s)) {
            const href = s === "index" ? `${basePrefix}/docs/` : `${basePrefix}/docs/${s}/`;
            return `${pre}${href.replace(/\/+/g, "/")}${anchor}${post}`;
          }
        }
        return match;
      });

      const slug = slugFromRel(rel);
      const group = rel.includes("/")
        ? rel.split("/")[0].replace(/[-_]+/g, " ").replace(/\b\w/g, (c) => c.toUpperCase())
        : "General";
      const fmObj = {
        title,
        ...(data.description ? { description: String(data.description) } : {}),
        group,
        ...(Number.isFinite(Number(data.nav_order)) ? { order: Number(data.nav_order) } : {}),
      };
      const outFile = path.join(docsDest, rel.replace(/\.mdx$/i, ".md"));
      fs.mkdirSync(path.dirname(outFile), { recursive: true });
      fs.writeFileSync(outFile, `---\n${yaml.dump(fmObj).trim()}\n---\n\n${body.trimStart()}\n`, "utf-8");

      const url = slug === "index" ? `${basePrefix}/docs/` : `${basePrefix}/docs/${slug}/`;
      const cleanExcerpt = body.replace(/```[\s\S]*?```/g, " ").replace(/<[^>]+>/g, " ").replace(/[#*_>`[\]()]/g, " ").replace(/\s+/g, " ").trim().slice(0, 220);
      pages.push({ slug, title, group, url: url.replace(/\/+/g, "/"), order: fmObj.order ?? 99 });
      searchIndex.push({ title, group, url: url.replace(/\/+/g, "/"), excerpt: cleanExcerpt });
    }
  }

  const rootExtras = [
    { enabled: docsCfg?.include_changelog !== false, file: "CHANGELOG.md", slug: "changelog", title: "Changelog" },
    { enabled: docsCfg?.include_security !== false, file: "SECURITY.md", slug: "security", title: "Security Policy" },
    { enabled: docsCfg?.include_architecture !== false, file: "ARCHITECTURE.md", slug: "architecture", title: "Architecture" },
  ];
  for (const extra of rootExtras) {
    if (!extra.enabled) continue;
    const abs = path.join(sourceDir, extra.file);
    if (!fs.existsSync(abs) || pages.some((p) => p.slug === extra.slug)) continue;
    const raw = fs.readFileSync(abs, "utf-8");
    const { body: rawBody } = splitFrontmatter(raw);
    const body = convertGithubAlertsToHtml(stripLeadingDuplicateH1(rawBody, extra.title));
    const fmObj = { title: extra.title, group: "Project", order: 90 };
    fs.writeFileSync(path.join(docsDest, `${extra.slug}.md`), `---\n${yaml.dump(fmObj).trim()}\n---\n\n${body.trimStart()}\n`, "utf-8");
    const url = `${basePrefix}/docs/${extra.slug}/`.replace(/\/+/g, "/");
    pages.push({ slug: extra.slug, title: extra.title, group: "Project", url, order: 90 });
    searchIndex.push({
      title: extra.title,
      group: "Project",
      url,
      excerpt: body.replace(/<[^>]+>/g, " ").replace(/[#*_>`[\]()]/g, " ").replace(/\s+/g, " ").trim().slice(0, 220),
    });
  }

  pages.sort((a, b) => a.order - b.order || a.title.localeCompare(b.title));
  return { pages, searchIndex };
}
