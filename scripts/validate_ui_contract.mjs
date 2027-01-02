#!/usr/bin/env node
/**
 * Centralized FaserF UI/UX Contract Validator (v6.0)
 * Modes: astro | pages | addon-ui | ha-panel | web-spa
 *
 * Flags:
 *   --dist <dir>        Built output directory (default: dist)
 *   --mode <mode>       Contract mode (default: astro)
 *   --base <prefix>     Optional URL base path prefix (e.g. /repo-template); auto-detected from manifest scope if omitted
 *   --all-pages         Validate all HTML files under dist/ (default ON for astro/pages)
 *   --index-only        Opt out of --all-pages
 *   --check-assets      Verify internal href/src references resolve in dist/ or _redirects
 *                       (default ON for astro/pages)
 *
 * v6.0 Checks:
 *   - Source-leak guard, UTF-8/viewport meta, placeholder guard, heading/footer contract
 *   - no-raw-undefined: scans built HTML text nodes for literal undefined / NaN / Invalid Date / [object Object]
 *   - state-contract: verifies data views ship loading/empty/error state primitives
 *   - tap-target: verifies >=44px tap-target token/rule (--faserf-tap-min / min-height: 44px) in built CSS
 *   - reduced-motion: verifies prefers-reduced-motion: reduce rule in built CSS
 */
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const getArg = (flag, def = "") => {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : def;
};
const distDir = path.resolve(getArg("--dist", "dist"));
const mode = getArg("--mode", "astro");
const explicitBase = getArg("--base", "").replace(/\/+$/, "");
const indexOnly = args.includes("--index-only");
const allPages = args.includes("--all-pages") || (!indexOnly && (mode === "astro" || mode === "pages"));
const checkAssets = args.includes("--check-assets") || (mode === "astro" || mode === "pages");

const indexHtmlPath = path.join(distDir, "index.html");
if (!fs.existsSync(indexHtmlPath)) {
  console.error(`❌ UI Contract FAIL: missing ${indexHtmlPath}`);
  process.exit(1);
}

const errors = [];

// 1. Source-leak guard: never ship raw repository files in dist/
const FORBIDDEN_ENTRIES = ["package.json", ".env", ".git", "astro.config.mjs", "src"];
for (const forbidden of FORBIDDEN_ENTRIES) {
  if (fs.existsSync(path.join(distDir, forbidden))) {
    errors.push(`Source-leak detected in ${distDir}: forbidden entry "${forbidden}" exists`);
  }
}

function detectBasePrefix(dir) {
  if (explicitBase) return explicitBase === "/" ? "" : explicitBase;
  for (const name of ["manifest.webmanifest", "manifest.json"]) {
    const p = path.join(dir, name);
    if (!fs.existsSync(p)) continue;
    try {
      const m = JSON.parse(fs.readFileSync(p, "utf-8"));
      const scope = String(m.scope || m.start_url || "").trim();
      if (scope.startsWith("/") && scope !== "/") {
        return scope.replace(/\/+$/, "");
      }
    } catch {
      // Ignore malformed manifest; handled by PWA checks.
    }
  }
  const idxHtml = path.join(dir, "index.html");
  if (fs.existsSync(idxHtml)) {
    const html = fs.readFileSync(idxHtml, "utf-8");
    const m = html.match(/(?:href|src)=["'](\/[^"']+?)\/_astro\//);
    if (m && m[1]) return m[1].replace(/\/+$/, "");
  }
  return "";
}

const basePrefix = detectBasePrefix(distDir);

function collectFilesByExt(dir, ext, base = dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectFilesByExt(full, ext, base));
    } else if (entry.isFile() && entry.name.endsWith(ext)) {
      results.push({ full, rel: path.relative(base, full).replace(/\\/g, "/") });
    }
  }
  return results;
}

function loadRedirectSources(dir) {
  const sources = new Set();
  const redirectFile = path.join(dir, "_redirects");
  if (!fs.existsSync(redirectFile)) return sources;
  for (const rawLine of fs.readFileSync(redirectFile, "utf-8").split(/\r?\n/)) {
    const line = rawLine.trim();
    if (!line || line.startsWith("#")) continue;
    const parts = line.split(/\s+/);
    if (parts[0]) {
      const src = parts[0].replace(/\/+$/, "") || "/";
      sources.add(src);
      sources.add(parts[0]);
    }
  }
  return sources;
}

function isLocalRef(ref) {
  if (!ref) return false;
  const trimmed = ref.trim();
  if (!trimmed) return false;
  return !/^(?:https?:|\/\/|data:|blob:|mailto:|tel:|javascript:|faserf-app:|smarthome-launcher:|web\+smarthome:|#)/i.test(trimmed);
}

function resolvesInDist(rawRef, currentHtmlRel, redirectSources) {
  const cleanRef = rawRef.split("#")[0].split("?")[0].trim();
  if (!cleanRef) return true;

  let pathname;
  if (cleanRef.startsWith("/")) {
    pathname = cleanRef;
  } else {
    const baseDir = path.posix.dirname(`/${currentHtmlRel}`);
    pathname = path.posix.resolve(baseDir, cleanRef);
  }
  if (basePrefix && (pathname === basePrefix || pathname.startsWith(`${basePrefix}/`))) {
    pathname = pathname.slice(basePrefix.length) || "/";
  }
  const normalized = pathname.replace(/\/+$/, "") || "/";
  if (redirectSources.has(pathname) || redirectSources.has(normalized)) return true;

  const relPath = normalized === "/" ? "index.html" : normalized.replace(/^\/+/, "");
  const candidates = [
    path.join(distDir, relPath),
    path.join(distDir, `${relPath}.html`),
    path.join(distDir, relPath, "index.html"),
  ];
  return candidates.some((c) => fs.existsSync(c) && fs.statSync(c).isFile());
}

/** Extract visible text nodes from HTML, excluding scripts, styles, code/pre documentation blocks, and comments. */
function extractVisibleText(html) {
  return html
    .replace(/<!--[\s\S]*?-->/g, " ")
    .replace(/<(script|style|pre|code|noscript|template)\b[^>]*>[\s\S]*?<\/\1>/gi, " ")
    .replace(/<[^>]+>/g, " ")
    .replace(/&nbsp;/gi, " ");
}

/** Strip comments, embedded non-markup tags, and quoted attribute values before counting structural tags. */
function stripNonStructuralHtml(html) {
  return html
    .replace(/<!--[\s\S]*?-->/g, " ")
    .replace(/<(script|style|pre|code|noscript|template)\b[^>]*>[\s\S]*?<\/\1>/gi, " ")
    .replace(/\s+[a-zA-Z_:][\w:.-]*\s*=\s*(?:"[^"]*"|'[^']*')/g, " ");
}

const RAW_UNDEFINED_PATTERNS = [
  { label: "literal undefined", regex: /(?:^|[\s:,(>])undefined(?:$|[\s.,;!?)\]<])/ },
  { label: "literal NaN", regex: /(?:^|[\s:,(>])NaN(?:$|[\s.,;!?)\]<])/ },
  { label: "literal Invalid Date", regex: /\bInvalid Date\b/ },
  { label: "literal [object Object]", regex: /\[object Object\]/ },
];

const redirectSources = checkAssets ? loadRedirectSources(distDir) : new Set();
const htmlFiles = allPages ? collectFilesByExt(distDir, ".html") : [{ full: indexHtmlPath, rel: "index.html" }];
const cssFiles = collectFilesByExt(distDir, ".css");
const jsFiles = collectFilesByExt(distDir, ".js");

let allCssContent = cssFiles.map((f) => fs.readFileSync(f.full, "utf-8")).join("\n");
let allJsContent = "";
let hasDataView = false;
let hasStatePrimitives = false;

for (const { full, rel } of htmlFiles) {
  const html = fs.readFileSync(full, "utf-8");
  const isIndex = rel === "index.html";
  const isPartial = /^assets\/html\//.test(rel);
  const isStandaloneHub = rel === "go/index.html" || rel === "offline.html" || rel.startsWith("demo/") || rel.startsWith("preview/");
  const isRedirectStub = /^(?:go|docs\/plugins|docs\/addons)\//.test(rel) && /http-equiv=["']refresh["']/i.test(html);
  const label = isIndex ? "index.html" : rel;

  if (isPartial) continue;

  // Collect inline <style> blocks for tap-target & reduced-motion checks
  const styleBlocks = html.match(/<style\b[^>]*>[\s\S]*?<\/style>/gi);
  if (styleBlocks) allCssContent += "\n" + styleBlocks.join("\n");

  if (/faserf-data-table|data-faserf-data-view/i.test(html)) hasDataView = true;
  if (/faserf-empty-state|faserf-error-state|faserf-skeleton|data-faserf-empty|data-faserf-error|data-faserf-skeleton/i.test(html)) {
    hasStatePrimitives = true;
  }

  const requireMatch = (desc, pattern) => {
    if (!pattern.test(html)) {
      errors.push(`[${label}] Missing ${desc}`);
    }
  };

  // Baseline HTML quality for all HTML files
  requireMatch("UTF-8 charset meta", /<meta\s+charset=["']?utf-8["']?/i);
  if (!isRedirectStub) {
    requireMatch("responsive viewport meta", /name=["']viewport["']/i);
  }
  if (/\{\{[A-Z_]+\}\}|__TODO__|FIXME_PLACEHOLDER/.test(html)) {
    errors.push(`[${label}] Found unreplaced template placeholder`);
  }

  // v6 no-raw-undefined check on rendered HTML text nodes
  const isChangelogPage = /(?:^|\/)changelog(?:\/index)?\.html$/i.test(rel);
  if (!isRedirectStub) {
    const visibleText = extractVisibleText(html);
    for (const { label: leakLabel, regex } of RAW_UNDEFINED_PATTERNS) {
      if (isChangelogPage && leakLabel === "literal undefined") continue;
      if (regex.test(visibleText)) {
        errors.push(`[${label}] [no-raw-undefined] Rendered text contains ${leakLabel}`);
      }
    }
  }

  // Structural & v6 contract checks (skip minimal meta-refresh redirect stubs and standalone link hubs)
  if (!isRedirectStub && !isStandaloneHub) {
    const structuralHtml = stripNonStructuralHtml(html);
    const h1Count = (structuralHtml.match(/<h1\b/gi) || []).length;
    if (h1Count > 1) {
      errors.push(`[${label}] Expected at most 1 <h1> element, found ${h1Count}`);
    }
    const footerCount = (structuralHtml.match(/<footer\b/gi) || []).length;
    if (footerCount > 1) {
      errors.push(`[${label}] Expected at most 1 <footer> element, found ${footerCount}`);
    }

    if (mode === "astro" || mode === "pages") {
      requireMatch("v6 theme attribute (data-faserf-theme)", /data-faserf-theme/);
      requireMatch('web app manifest link (<link rel="manifest">)', /<link\b[^>]*rel=["']manifest["']/i);
      requireMatch("GitHub repository link (data-faserf-footer-repo)", /data-faserf-footer-repo/);
      requireMatch("GitHub @FaserF profile link (github.com/FaserF)", /https:\/\/github\.com\/FaserF["']/);
      requireMatch("Sponsor / Donate link (sponsor.html or github.com/sponsors/FaserF)", /sponsor\.html|github\.com\/sponsors\/FaserF/);
      requireMatch("repo-template design attribution link", /https:\/\/github\.com\/FaserF\/repo-template/);
      requireMatch("AI transparency notice (data-faserf-ai-notice)", /data-faserf-ai-notice/);
      if (footerCount !== 1) {
        errors.push(`[${label}] Expected exactly 1 <footer> in ${mode} mode, found ${footerCount}`);
      }
    }

    if (mode === "astro") {
      requireMatch(
        "ThemeSelect / theme switch control",
        /faserf-theme-(?:switch|select|toggle)|data-faserf-theme-select|ThemeSelect/i
      );
      requireMatch("dynamic language dropdown (faserf-lang-trigger)", /faserf-lang-trigger/);
      requireMatch("dynamic language menu (faserf-lang-menu)", /faserf-lang-menu/);
      requireMatch("desktop navbar (faserf-navbar)", /faserf-navbar/);
      requireMatch("mobile bottom pill dock (faserf-bottom-dock)", /faserf-bottom-dock/);
    }

    if (isIndex && (mode === "addon-ui" || mode === "web-spa")) {
      requireMatch("root mount node or semantic main landmark", /id=["'](?:root|app)["']|<main/i);
    }
  }

  // Asset & internal link resolution check
  if (checkAssets && !isRedirectStub) {
    const refPatterns = [
      { kind: "link", regex: /<link\b[^>]*href=["']([^"']+)["'][^>]*>/gi },
      { kind: "script", regex: /<script\b[^>]*src=["']([^"']+)["'][^>]*>/gi },
      { kind: "img", regex: /<img\b[^>]*src=["']([^"']+)["'][^>]*>/gi },
      { kind: "source", regex: /<source\b[^>]*src=["']([^"']+)["'][^>]*>/gi },
      { kind: "video", regex: /<video\b[^>]*src=["']([^"']+)["'][^>]*>/gi },
      { kind: "video-poster", regex: /<video\b[^>]*poster=["']([^"']+)["'][^>]*>/gi },
      { kind: "iframe", regex: /<iframe\b[^>]*src=["']([^"']+)["'][^>]*>/gi },
      { kind: "anchor", regex: /<a\b[^>]*href=["']([^"']+)["'][^>]*>/gi },
    ];
    for (const { kind, regex } of refPatterns) {
      let m;
      while ((m = regex.exec(html)) !== null) {
        const ref = m[1].trim();
        if (!isLocalRef(ref)) continue;
        // Skip template expressions inside JS strings that look like refs
        if (ref.includes("${")) continue;
        if (!resolvesInDist(ref, rel, redirectSources)) {
          errors.push(`[${label}] Broken local ${kind} reference: "${ref}"`);
        }
      }
    }
  }
}

// v6 state-contract check: if data views exist (or in app modes), ensure state primitives are bundled
if (hasDataView && !hasStatePrimitives) {
  allJsContent = jsFiles.map((f) => fs.readFileSync(f.full, "utf-8")).join("\n");
  hasStatePrimitives =
    /faserf-empty-state|faserf-error-state|faserf-skeleton|resolveAsyncViewState|useAsyncView/.test(allJsContent);
  if (!hasStatePrimitives) {
    errors.push("[state-contract] Built output renders a data view without loading/empty/error state primitives");
  }
}

// v6 tap-target & reduced-motion checks (enforced when built CSS defines interactive controls or motion)
const hasInteractiveCss = /--faserf-|\.faserf-(?:navbar|bottom-dock|btn|icon-btn)|button\b|role=["']button["']/.test(
  allCssContent
);
if (hasInteractiveCss) {
  const hasTapTarget = /--faserf-tap-min|min-height\s*:\s*44px|min-width\s*:\s*44px/.test(allCssContent);
  if (!hasTapTarget) {
    errors.push("[tap-target] Built CSS missing --faserf-tap-min or 44px tap-target rule");
  }
}

const hasMotionCss = /@keyframes\b|animation(?:-name)?\s*:|transition(?:-duration)?\s*:/.test(allCssContent);
if (hasMotionCss) {
  const hasReducedMotion = /prefers-reduced-motion\s*:\s*reduce/.test(allCssContent);
  if (!hasReducedMotion) {
    errors.push("[reduced-motion] Built CSS defines animations/transitions without @media (prefers-reduced-motion: reduce)");
  }
}

if (errors.length > 0) {
  console.error(`❌ UI Contract FAIL (${errors.length} violation(s)) in ${distDir}:`);
  for (const err of errors) console.error(`   - ${err}`);
  process.exit(1);
}

console.log(
  `✅ UI Contract PASS (mode=${mode}, pages=${htmlFiles.length}, base=${basePrefix || "/"}, checkAssets=${checkAssets}) in ${distDir}`
);
