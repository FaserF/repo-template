#!/usr/bin/env node
/**
 * Zero-dependency Post-Deploy Live Site Verifier (v5.1)
 *
 * Verifies a deployed static / Astro / SPA site over HTTP(S):
 *   1. All target routes (auto-discovered from --dist/*.html or --routes)
 *      return HTTP 200 with Content-Type: text/html and non-empty HTML body.
 *   2. Every local <link rel="stylesheet">, <script src>, and <img src>
 *      referenced by those pages returns HTTP 200 (and CSS/JS are not text/html).
 *   3. Forbidden source-leak paths (/package.json, /README.md, /.env, ...)
 *      return HTTP 404/403 (never 200).
 *   4. Optional redirect assertions (--check-redirects "/go/sponsor=302").
 */
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const getArg = (flag, def = "") => {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : def;
};

const rawUrl = getArg("--url").replace(/\/+$/, "");
if (!rawUrl) {
  console.error("❌ verify_live_site: missing required --url <baseUrl>");
  process.exit(1);
}

const distArg = getArg("--dist");
const routesArg = getArg("--routes");
const forbidArg = getArg("--forbid", "/package.json,/README.md,/.env,/astro.config.mjs,/.git/config");
const redirectsArg = getArg("--check-redirects");
const retries = Math.max(1, parseInt(getArg("--retries", "5"), 10) || 5);
const retryDelayMs = 2000;

function sleep(ms) {
  return new Promise((r) => setTimeout(r, ms));
}

function discoverRoutes() {
  const set = new Set();
  if (routesArg) {
    for (const r of routesArg.split(",").map((s) => s.trim()).filter(Boolean)) {
      set.add(r.startsWith("/") ? r : `/${r}`);
    }
  }
  if (distArg) {
    const distDir = path.resolve(distArg);
    if (fs.existsSync(distDir)) {
      for (const entry of fs.readdirSync(distDir, { withFileTypes: true })) {
        if (entry.isFile() && entry.name.endsWith(".html") && entry.name !== "404.html") {
          set.add(entry.name === "index.html" ? "/" : `/${entry.name}`);
        }
      }
    }
  }
  if (set.size === 0) set.add("/");
  return [...set].sort();
}

function isLocalRef(ref) {
  if (!ref) return false;
  const trimmed = ref.trim();
  if (!trimmed) return false;
  return !/^(?:https?:|\/\/|data:|blob:|mailto:|tel:|javascript:|#)/i.test(trimmed);
}

function extractAssets(html, pageUrl) {
  const assets = [];
  const patterns = [
    { kind: "css", regex: /<link\b[^>]*rel=["']stylesheet["'][^>]*href=["']([^"']+)["'][^>]*>/gi },
    { kind: "css", regex: /<link\b[^>]*href=["']([^"']+)["'][^>]*rel=["']stylesheet["'][^>]*>/gi },
    { kind: "js", regex: /<script\b[^>]*src=["']([^"']+)["'][^>]*>/gi },
    { kind: "img", regex: /<img\b[^>]*src=["']([^"']+)["'][^>]*>/gi },
  ];
  for (const { kind, regex } of patterns) {
    let m;
    while ((m = regex.exec(html)) !== null) {
      const ref = m[1].trim();
      if (!isLocalRef(ref)) continue;
      try {
        const resolved = new URL(ref, pageUrl);
        if (resolved.origin === new URL(rawUrl).origin) {
          assets.push({ kind, url: resolved.toString(), path: resolved.pathname });
        }
      } catch {
        // Ignore malformed URLs handled elsewhere.
      }
    }
  }
  return assets;
}

async function fetchWithRetry(url, opts = {}, expectOk = false) {
  let lastErr = null;
  let lastRes = null;
  for (let attempt = 1; attempt <= retries; attempt++) {
    try {
      const res = await fetch(url, {
        ...opts,
        headers: {
          "Cache-Control": "no-cache",
          "User-Agent": "FaserF-LiveSiteVerifier/1.0",
          ...(opts.headers || {}),
        },
      });
      lastRes = res;
      if (!expectOk || res.ok) return res;
    } catch (err) {
      lastErr = err;
    }
    if (attempt < retries) await sleep(retryDelayMs);
  }
  if (lastRes) return lastRes;
  throw lastErr || new Error(`Failed to fetch ${url}`);
}

const routes = discoverRoutes();
const forbidden = forbidArg.split(",").map((s) => s.trim()).filter(Boolean).map((p) => (p.startsWith("/") ? p : `/${p}`));
const redirects = redirectsArg
  ? redirectsArg.split(",").map((s) => s.trim()).filter(Boolean).map((pair) => {
      const [p, code] = pair.split("=");
      return { path: p.startsWith("/") ? p.trim() : `/${p.trim()}`, expectedStatus: parseInt(code || "302", 10) };
    })
  : [];

const errors = [];
const checkedAssets = new Map();

console.log(`🔎 Verifying live site ${rawUrl} (${routes.length} route(s), ${forbidden.length} forbidden, ${redirects.length} redirect(s))...`);

// 1. Verify HTML routes
for (const route of routes) {
  const fullUrl = `${rawUrl}${route}`;
  try {
    const res = await fetchWithRetry(fullUrl, { redirect: "follow" }, true);
    const ct = (res.headers.get("content-type") || "").toLowerCase();
    const body = await res.text();
    if (res.status !== 200) {
      errors.push(`[ROUTE ${res.status}] ${route} (expected 200)`);
      continue;
    }
    if (!ct.includes("text/html")) {
      errors.push(`[ROUTE BAD MIME] ${route} returned Content-Type: "${ct}"`);
    }
    if (body.length < 200 || !/<html\b/i.test(body) || !/<\/html>/i.test(body)) {
      errors.push(`[ROUTE INVALID HTML] ${route} body too short (${body.length} bytes) or missing <html> tags`);
    }
    for (const asset of extractAssets(body, fullUrl)) {
      if (!checkedAssets.has(asset.url)) checkedAssets.set(asset.url, asset);
    }
  } catch (err) {
    errors.push(`[ROUTE ERROR] ${route}: ${err.message}`);
  }
}

// 2. Verify referenced local assets
for (const asset of checkedAssets.values()) {
  try {
    const res = await fetchWithRetry(asset.url, { redirect: "follow" }, true);
    const ct = (res.headers.get("content-type") || "").toLowerCase();
    if (res.status !== 200) {
      errors.push(`[ASSET ${res.status}] ${asset.path} (${asset.kind})`);
      continue;
    }
    if ((asset.kind === "css" || asset.kind === "js") && ct.includes("text/html")) {
      errors.push(`[ASSET HTML FALLBACK] ${asset.path} (${asset.kind}) returned Content-Type: "${ct}"`);
    }
  } catch (err) {
    errors.push(`[ASSET ERROR] ${asset.path} (${asset.kind}): ${err.message}`);
  }
}

// 3. Verify forbidden source-leak paths return 404 or 403
for (const fp of forbidden) {
  const fullUrl = `${rawUrl}${fp}`;
  try {
    const res = await fetch(fullUrl, {
      redirect: "manual",
      headers: { "Cache-Control": "no-cache", "User-Agent": "FaserF-LiveSiteVerifier/1.0" },
    });
    if (res.status === 200) {
      errors.push(`[SOURCE LEAK 200] Forbidden path ${fp} is publicly accessible!`);
    } else if (res.status !== 404 && res.status !== 403 && res.status !== 410) {
      errors.push(`[FORBIDDEN UNEXPECTED ${res.status}] ${fp} (expected 404/403)`);
    }
  } catch (err) {
    errors.push(`[FORBIDDEN ERROR] ${fp}: ${err.message}`);
  }
}

// 4. Verify redirects
for (const rd of redirects) {
  const fullUrl = `${rawUrl}${rd.path}`;
  try {
    const res = await fetch(fullUrl, {
      redirect: "manual",
      headers: { "Cache-Control": "no-cache", "User-Agent": "FaserF-LiveSiteVerifier/1.0" },
    });
    if (res.status !== rd.expectedStatus) {
      errors.push(`[REDIRECT ${res.status}] ${rd.path} (expected ${rd.expectedStatus})`);
    }
  } catch (err) {
    errors.push(`[REDIRECT ERROR] ${rd.path}: ${err.message}`);
  }
}

console.log(`📊 Checked ${routes.length} route(s), ${checkedAssets.size} unique local asset(s), ${forbidden.length} forbidden path(s), ${redirects.length} redirect(s).`);

if (errors.length > 0) {
  console.error(`❌ Live Site Verification FAIL (${errors.length} issue(s)):`);
  for (const e of errors) console.error(`   - ${e}`);
  process.exit(1);
}

console.log(`✅ Live Site Verification PASS for ${rawUrl}`);
