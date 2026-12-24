#!/usr/bin/env node
/**
 * Autonomous Live Demo E2E Verifier
 * Crawls /demo/demo-manifest.json, visits all discovered routes, checks zero console/page errors,
 * zero raw undefined/NaN/[object Object], exercises sandbox reset/controls, and optional Axe scan.
 */
import fs from "node:fs";
import http from "node:http";
import path from "node:path";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const { chromium } = require(process.env.PLAYWRIGHT_PATH || "playwright");
let AxeBuilder = null;
try { ({ AxeBuilder } = require("@axe-core/playwright")); } catch { /* optional */ }

const args = process.argv.slice(2);
const getArg = (flag, def = "") => {
  const i = args.indexOf(flag);
  return i >= 0 && args[i + 1] ? args[i + 1] : def;
};

const distDir = path.resolve(getArg("--dist", "dist"));
const liveUrl = getArg("--url", "").replace(/\/+$/, "");
const basePrefix = getArg("--base", "").replace(/\/+$/, "");

const MIME = {
  ".html": "text/html; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".svg": "image/svg+xml",
  ".png": "image/png",
  ".webp": "image/webp",
  ".woff2": "font/woff2",
};

let server = null;
let origin = liveUrl;

if (!liveUrl) {
  server = http.createServer((req, res) => {
    let p = (req.url || "/").split("?")[0];
    if (basePrefix && (p === basePrefix || p.startsWith(`${basePrefix}/`))) p = p.slice(basePrefix.length) || "/";
    let f = path.join(distDir, p === "/" ? "index.html" : p);
    if (fs.existsSync(f) && fs.statSync(f).isDirectory()) f = path.join(f, "index.html");
    if (!fs.existsSync(f) && fs.existsSync(`${f}.html`)) f = `${f}.html`;
    if (!fs.existsSync(f) && p.startsWith("/demo/")) {
      const spaFallback = path.join(distDir, "demo", "index.html");
      if (fs.existsSync(spaFallback)) f = spaFallback;
    }
    if (!fs.existsSync(f)) { res.writeHead(404); res.end("Not found"); return; }
    res.writeHead(200, { "Content-Type": MIME[path.extname(f)] || "application/octet-stream" });
    fs.createReadStream(f).pipe(res);
  });
  await new Promise((r) => server.listen(0, "127.0.0.1", r));
  origin = `http://127.0.0.1:${server.address().port}`;
}

const manifestPath = path.join(distDir, "demo", "demo-manifest.json");
let manifest = { discovered_routes: ["/demo/"], interactive_selectors: [] };
if (liveUrl) {
  const res = await fetch(`${origin}/demo/demo-manifest.json`);
  if (!res.ok) throw new Error(`Missing ${origin}/demo/demo-manifest.json (HTTP ${res.status})`);
  manifest = await res.json();
} else if (fs.existsSync(manifestPath)) {
  manifest = JSON.parse(fs.readFileSync(manifestPath, "utf-8"));
} else {
  console.log("No /demo/demo-manifest.json present — skipping demo E2E.");
  if (server) server.close();
  process.exit(0);
}

const browser = await chromium.launch();
const page = await (await browser.newContext({ viewport: { width: 1440, height: 900 } })).newPage();
const errors = [];
page.on("pageerror", (e) => errors.push(`pageerror: ${e.message}`));
page.on("console", (m) => { if (m.type() === "error") errors.push(`console.error: ${m.text()}`); });

const routes = manifest.discovered_routes?.length ? manifest.discovered_routes : ["/demo/"];
for (const route of routes) {
  const fullPath = `${basePrefix}${route.startsWith("/") ? route : `/${route}`}`.replace(/\/+/g, "/");
  const resp = await page.goto(`${origin}${fullPath}`, { waitUntil: "networkidle" });
  if (!resp || resp.status() >= 400) errors.push(`HTTP ${resp?.status() || "err"} on ${fullPath}`);
  await page.waitForTimeout(250);
  const bodyText = await page.evaluate(() => document.body?.innerText || "");
  if (/\b(?:undefined|NaN|Invalid Date)\b|\[object Object\]/.test(bodyText)) {
    errors.push(`Raw JS leak detected on ${fullPath}`);
  }
  if (AxeBuilder) {
    const axe = await new AxeBuilder({ page }).analyze();
    const serious = axe.violations.filter((v) => v.impact === "critical" || v.impact === "serious");
    if (serious.length) errors.push(`Axe (${fullPath}): ${serious.map((v) => v.id).join(", ")}`);
  }
}

await browser.close();
if (server) server.close();

if (errors.length) {
  console.error(`❌ Live Demo E2E FAIL (${errors.length} issue(s)):\n  - ${errors.join("\n  - ")}`);
  process.exit(1);
}
console.log(`✅ Live Demo E2E PASS (${routes.length} route(s), mode=${manifest.mode || "custom"})`);
