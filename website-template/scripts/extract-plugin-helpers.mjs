import fs from "node:fs";
import path from "node:path";
import { execFileSync } from "node:child_process";
import yaml from "js-yaml";

export const PLATFORMS = [
  { id: "android_tv", label: "Android TV" },
  { id: "android_phone", label: "Android Phone" },
  { id: "windows", label: "Windows Desktop" },
  { id: "web", label: "Web PWA" },
];
export const PRESETS = ["minimal_standalone", "default", "faserf_default"];
export const MODE_LABELS = { native: "Native", remote_relay: "Remote Relay", unsupported: "Unsupported" };

const CONV_RE = /^(feat|fix|refactor|docs|chore|perf|test|style|build|ci)(?:\([^)]*\))?!?:\s*/i;
const ISO_RE = /^\d{4}-\d{2}-\d{2}$/;

export function readJson(p) {
  try { return JSON.parse(fs.readFileSync(p, "utf-8").replace(/^\uFEFF/, "")); } catch { return null; }
}

export function readYaml(p) {
  try {
    const merged = {};
    for (const d of yaml.loadAll(fs.readFileSync(p, "utf-8").replace(/^\uFEFF/, ""))) {
      if (d && typeof d === "object") Object.assign(merged, d);
    }
    return Object.keys(merged).length > 0 ? merged : null;
  } catch { return null; }
}

export const escapeHtml = (value) => String(value ?? "")
  .replace(/&/g, "&amp;")
  .replace(/</g, "&lt;")
  .replace(/>/g, "&gt;")
  .replace(/"/g, "&quot;")
  .replace(/'/g, "&#39;");

function sanitizeUrl(raw) {
  const s = String(raw || "").trim();
  if (/^(?:https?:\/\/|\/|#)/i.test(s)) return s;
  return "#";
}

function renderInlineMd(text) {
  return escapeHtml(text)
    .replace(/`([^`]+)`/g, "<code>$1</code>")
    .replace(/\*\*([^*]+)\*\*/g, "<strong>$1</strong>")
    .replace(/\*([^*]+)\*/g, "<em>$1</em>")
    .replace(/\[([^\]]+)\]\(([^)\s]+)\)/g, (_, label, url) => {
      const safe = sanitizeUrl(url);
      const ext = /^https?:\/\//i.test(safe) ? ' target="_blank" rel="noopener"' : "";
      return `<a href="${escapeHtml(safe)}"${ext}>${label}</a>`;
    });
}

/** Lightweight, XSS-safe Markdown-to-HTML renderer for plugin DOCS.md inside /store/<slug>/. */
export function renderMarkdownToSimpleHtml(markdown) {
  const lines = String(markdown || "").replace(/^\uFEFF/, "").replace(/\r\n/g, "\n").split("\n");
  const out = [];
  let inCode = false;
  let codeBuf = [];
  let listOpen = false;
  let tableBuf = [];

  const closeList = () => { if (listOpen) { out.push("</ul>"); listOpen = false; } };
  const flushTable = () => {
    if (!tableBuf.length) return;
    const rows = tableBuf.filter((r) => !/^\|[\s:|-]+\|$/.test(r.trim()));
    if (rows.length) {
      const cells = (r) => r.trim().replace(/^\|/, "").replace(/\|$/, "").split("|").map((c) => renderInlineMd(c.trim()));
      const head = cells(rows[0]).map((c) => `<th>${c}</th>`).join("");
      const body = rows.slice(1).map((r) => `<tr>${cells(r).map((c) => `<td>${c}</td>`).join("")}</tr>`).join("");
      out.push(`<div class="wt-store-table-wrap"><table class="wt-store-table"><thead><tr>${head}</tr></thead><tbody>${body}</tbody></table></div>`);
    }
    tableBuf = [];
  };

  for (const raw of lines) {
    if (/^\s*```/.test(raw)) {
      closeList(); flushTable();
      if (inCode) {
        out.push(`<pre class="wt-store-md-pre"><code>${escapeHtml(codeBuf.join("\n"))}</code></pre>`);
        codeBuf = []; inCode = false;
      } else { inCode = true; }
      continue;
    }
    if (inCode) { codeBuf.push(raw); continue; }
    const trimmed = raw.trim();
    if (!trimmed) { closeList(); flushTable(); continue; }
    if (trimmed.startsWith("|") && trimmed.endsWith("|")) { closeList(); tableBuf.push(trimmed); continue; }
    flushTable();
    const h = trimmed.match(/^(#{1,4})\s+(.+)$/);
    if (h) { closeList(); const lvl = Math.min(4, h[1].length + 1); out.push(`<h${lvl}>${renderInlineMd(h[2])}</h${lvl}>`); continue; }
    if (/^[-*]\s+/.test(trimmed)) {
      if (!listOpen) { out.push("<ul>"); listOpen = true; }
      out.push(`<li>${renderInlineMd(trimmed.replace(/^[-*]\s+/, ""))}</li>`);
      continue;
    }
    closeList();
    if (trimmed.startsWith(">")) {
      out.push(`<blockquote>${renderInlineMd(trimmed.replace(/^>\s?/, ""))}</blockquote>`);
    } else if (/^---+$/.test(trimmed)) {
      out.push("<hr />");
    } else {
      out.push(`<p>${renderInlineMd(trimmed)}</p>`);
    }
  }
  closeList(); flushTable();
  if (inCode && codeBuf.length) out.push(`<pre class="wt-store-md-pre"><code>${escapeHtml(codeBuf.join("\n"))}</code></pre>`);
  return out.join("\n");
}

function parseCommitType(subject) {
  const m = String(subject || "").trim().match(CONV_RE);
  if (!m) return "change";
  const raw = m[1].toLowerCase();
  return ["feat", "fix", "refactor", "docs", "chore", "perf", "test"].includes(raw) ? raw : "change";
}

export function collectGitFallback(sourceDir, relTarget, repoUrl, maxCommits = 12) {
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

export function buildConfigRows(cfg, trEn) {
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

export function buildSecretRows(cfg, trEn) {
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

export function extractAudioExtensions(pluginsDir, repo, sourceDir, repoUrl, siteUrl, appScheme, cacheAudio) {
  const relIdx = String(repo.audio_extensions_index || "").replace(/^\/+/, "");
  if (!relIdx) return [];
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
      id, name: String(ext.name || id), version: String(ext.version || "1.0.0"),
      category: String(ext.category || "audio"), provider: String(ext.provider || ""),
      runtime: String(ext.runtime || "quickjs"), maintainer: String(ext.maintainer || ext.author || ""),
      description: String(ext.description || ""), capabilities: Array.isArray(ext.capabilities) ? ext.capabilities : [],
      script_path: scriptPath, updated_at: hist.updated_at || "", created_at: hist.created_at || "",
      commit_count: hist.commit_count || 0, changelog: Array.isArray(hist.changelog) ? hist.changelog : [],
      source_url: cached?.source_url || (cleanRepo ? `${cleanRepo}/blob/main/${relTarget}` : ""),
      issues_url: cached?.issues_url || (cleanRepo ? `${cleanRepo}/issues/new?title=${encodeURIComponent(`[Audio Extension: ${id}] `)}&labels=plugin` : ""),
      my_url: cleanSite ? `${cleanSite}/my/?redirect=audio&id=${enc}` : `/my/?redirect=audio&id=${enc}`,
      app_link: `${appScheme}://store/audio/${enc}`,
    };
  });
}

export function extractExamples(pluginsDir, sourceDir, repoUrl, siteUrl, appScheme, cacheExamples) {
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
    out.push({
      slug, name: String(cfg.name || slug), version: String(cfg.version || "1.0.0"),
      kind: String(cfg.kind || "example"), category: String(cfg.category || "example"),
      engine: String(cfg.engine || "sandboxed:js"), description: String(cfg.description || ""),
      capabilities: Array.isArray(cfg.capabilities) ? cfg.capabilities : [],
      facets: Array.isArray(cfg.facets) ? cfg.facets : [],
      updated_at: hist.updated_at || "", created_at: hist.created_at || "",
      commit_count: hist.commit_count || 0, changelog: Array.isArray(hist.changelog) ? hist.changelog : [],
      source_url: cached?.source_url || (cleanRepo ? `${cleanRepo}/tree/main/${relTarget}` : ""),
      my_url: cleanSite ? `${cleanSite}/my/?redirect=store&tab=examples` : `/my/?redirect=store&tab=examples`,
      app_link: `${appScheme}://store?tab=official`,
    });
  }
  return out;
}
