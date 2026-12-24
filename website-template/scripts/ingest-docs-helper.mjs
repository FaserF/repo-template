import fs from "node:fs";
import path from "node:path";
import yaml from "js-yaml";
import picomatch from "picomatch";
import { extractProjectReference } from "./extract-project-ref.mjs";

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

export function convertMermaidFencesToHtml(markdown) {
  const lines = String(markdown || "").split("\n");
  const out = [];
  let fenceChar = "";
  let fenceLen = 0;
  let inMermaid = false;
  let mermaidLines = [];
  let mermaidOpenLine = "";

  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i];
    if (!fenceChar) {
      const openMatch = line.match(/^\s*(`{3,}|~{3,})(.*)$/);
      if (openMatch) {
        const marker = openMatch[1];
        const info = openMatch[2].trim().toLowerCase();
        fenceChar = marker[0];
        fenceLen = marker.length;
        if (/^mermaid(?:\s|$)/.test(info)) {
          inMermaid = true;
          mermaidLines = [];
          mermaidOpenLine = line;
        } else {
          out.push(line);
        }
        continue;
      }
      out.push(line);
      continue;
    }

    const closeRe = new RegExp(`^\\s*${fenceChar}{${fenceLen},}\\s*$`);
    if (closeRe.test(line)) {
      if (inMermaid) {
        const b64 = Buffer.from(mermaidLines.join("\n"), "utf-8").toString("base64");
        out.push(
          `<div class="wt-mermaid" data-wt-mermaid data-mermaid-b64="${b64}"><pre class="mermaid"></pre></div>`
        );
        inMermaid = false;
        mermaidLines = [];
        mermaidOpenLine = "";
      } else {
        out.push(line);
      }
      fenceChar = "";
      fenceLen = 0;
      continue;
    }

    if (inMermaid) mermaidLines.push(line);
    else out.push(line);
  }

  if (inMermaid) {
    out.push(mermaidOpenLine, ...mermaidLines);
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
      body = convertMermaidFencesToHtml(body);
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
    let body = stripLeadingDuplicateH1(markdown, title);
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
    const body = sanitizeRootExtra(rawBody, extra.title);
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

  const refRes = extractProjectReference({ sourceDir, docsDest, publicDest, basePrefix });
  for (const p of refRes.pages) {
    if (!pages.some((x) => x.slug === p.slug)) pages.push(p);
  }
  searchIndex.push(...refRes.searchIndex);

  pages.sort((a, b) => a.order - b.order || a.title.localeCompare(b.title));
  return { pages, searchIndex };
}
