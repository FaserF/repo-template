#!/usr/bin/env node
/**
 * Centralized FaserF UI/UX Contract Validator (v5.1)
 * Modes: astro | pages | addon-ui | ha-panel | web-spa
 *
 * Flags:
 *   --dist <dir>        Built output directory (default: dist)
 *   --mode <mode>       Contract mode (default: astro)
 *   --all-pages         Validate all HTML files under dist/ (default ON for astro/pages)
 *   --index-only        Opt out of --all-pages
 *   --check-assets      Verify internal href/src references resolve in dist/ or _redirects
 *                       (default ON for astro/pages)
 */
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const distIdx = args.indexOf("--dist");
const distDir = path.resolve(distIdx >= 0 && args[distIdx + 1] ? args[distIdx + 1] : "dist");
const modeIdx = args.indexOf("--mode");
const mode = modeIdx >= 0 && args[modeIdx + 1] ? args[modeIdx + 1] : "astro";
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

function collectHtmlFiles(dir, base = dir) {
  const results = [];
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      results.push(...collectHtmlFiles(full, base));
    } else if (entry.isFile() && entry.name.endsWith(".html")) {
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
  return !/^(?:https?:|\/\/|data:|blob:|mailto:|tel:|javascript:|#)/i.test(trimmed);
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

const redirectSources = checkAssets ? loadRedirectSources(distDir) : new Set();
const htmlFiles = allPages ? collectHtmlFiles(distDir) : [{ full: indexHtmlPath, rel: "index.html" }];

for (const { full, rel } of htmlFiles) {
  const html = fs.readFileSync(full, "utf-8");
  const isIndex = rel === "index.html";
  const isPartial = /^assets\/html\//.test(rel);
  const isStandaloneHub = rel === "go/index.html";
  const isRedirectStub = /^go\//.test(rel) && /http-equiv=["']refresh["']/i.test(html);
  const label = isIndex ? "index.html" : rel;

  if (isPartial) continue;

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

  // Structural & v5 contract checks (skip minimal meta-refresh redirect stubs and standalone link hubs)
  if (!isRedirectStub && !isStandaloneHub) {
    const h1Count = (html.match(/<h1\b/gi) || []).length;
    if (h1Count > 1) {
      errors.push(`[${label}] Expected at most 1 <h1> element, found ${h1Count}`);
    }
    const footerCount = (html.match(/<footer\b/gi) || []).length;
    if (footerCount > 1) {
      errors.push(`[${label}] Expected at most 1 <footer> element, found ${footerCount}`);
    }

    if (mode === "astro" || mode === "pages") {
      requireMatch("v5 theme attribute (data-faserf-theme)", /data-faserf-theme/);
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

if (errors.length > 0) {
  console.error(`❌ UI Contract FAIL (${errors.length} violation(s)) in ${distDir}:`);
  for (const err of errors) console.error(`   - ${err}`);
  process.exit(1);
}

console.log(`✅ UI Contract PASS (mode=${mode}, pages=${htmlFiles.length}, checkAssets=${checkAssets}) in ${distDir}`);
