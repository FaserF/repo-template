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

const executablePath = process.env.CHROMIUM_PATH || undefined;
const browser = await chromium.launch({
  ...(executablePath ? { executablePath } : {}),
});
const viewports = [
  { name: "desktop", width: 1440, height: 900 },
  { name: "mobile", width: 375, height: 812 },
];
const errors = [];

const routes = manifest.discovered_routes?.length ? manifest.discovered_routes : ["/demo/"];
const interactiveSelectors = Array.isArray(manifest.interactive_selectors) ? manifest.interactive_selectors : [];

async function exerciseInteractiveSelectors(page, vpName, fullPath, matchedSelectors) {
  for (const entry of interactiveSelectors) {
    const selector = typeof entry === "string" ? entry : entry?.selector;
    const optional = typeof entry === "object" && Boolean(entry?.optional);
    if (!selector) continue;

    // Expand collapsed mobile demo bar before interacting with bar controls.
    if (vpName === "mobile" && /^#faserf-demo-(?:reset|api)-btn$/.test(selector)) {
      const collapsedToggle = page.locator("#faserf-demo-bar[data-collapsed='true'] #faserf-demo-toggle-btn").first();
      if ((await collapsedToggle.count()) > 0 && (await collapsedToggle.isVisible())) {
        await collapsedToggle.click({ timeout: 5000 });
        await page.waitForTimeout(100);
      }
    }

    const loc = page.locator(selector).first();
    const count = await loc.count();
    if (count === 0) {
      continue;
    }
    matchedSelectors.add(selector);

    const visible = await loc.isVisible().catch(() => false);
    if (!visible) {
      if (!optional) errors.push(`[${vpName}] Hidden interactive selector "${selector}" on ${fullPath}`);
      continue;
    }

    const disabled = await loc.isDisabled().catch(() => false);
    if (disabled) {
      errors.push(`[${vpName}] Disabled interactive selector "${selector}" on ${fullPath}`);
      continue;
    }

    try {
      if (selector === "#faserf-demo-reset-btn") {
        await Promise.all([
          page.waitForNavigation({ waitUntil: "networkidle", timeout: 5000 }).catch(() => null),
          loc.click({ timeout: 5000 }),
        ]);
        await page.waitForTimeout(200);
        const barStillPresent = (await page.locator("#faserf-demo-bar").count()) > 0;
        if (!barStillPresent) {
          errors.push(`[${vpName}] #faserf-demo-bar missing after reset click on ${fullPath}`);
        }
      } else {
        await loc.click({ timeout: 5000 });
        await page.waitForTimeout(150);
      }

      if (typeof entry === "object" && entry.assertVisible) {
        const targetVisible = await page.locator(entry.assertVisible).first().isVisible().catch(() => false);
        if (!targetVisible) {
          errors.push(`[${vpName}] Expected "${entry.assertVisible}" visible after clicking "${selector}" on ${fullPath}`);
        }
      }
      if (typeof entry === "object" && entry.assertText) {
        const bodyText = await page.evaluate(() => document.body?.innerText || "");
        if (!bodyText.includes(entry.assertText)) {
          errors.push(`[${vpName}] Expected text "${entry.assertText}" after clicking "${selector}" on ${fullPath}`);
        }
      }

      const postLeak = await page.evaluate(() => {
        const bodyText = document.body?.innerText || "";
        return /\b(?:undefined|NaN|Invalid Date)\b|\[object Object\]/.test(bodyText);
      });
      if (postLeak) {
        errors.push(`[${vpName}] Raw JS leak detected after clicking "${selector}" on ${fullPath}`);
      }
    } catch (err) {
      errors.push(`[${vpName}] Click failed for "${selector}" on ${fullPath}: ${err?.message || err}`);
    }
  }
}

for (const vp of viewports) {
  const ctx = await browser.newContext({ viewport: { width: vp.width, height: vp.height }, colorScheme: "dark" });
  const page = await ctx.newPage();
  const matchedSelectors = new Set();
  page.on("pageerror", (e) => errors.push(`[${vp.name}] pageerror: ${e.message}`));
  page.on("console", (m) => { if (m.type() === "error") errors.push(`[${vp.name}] console.error: ${m.text()}`); });
  for (const route of routes) {
    const normalizedRoute = route.startsWith("/") ? route : `/${route}`;
    const fullPath = (basePrefix && normalizedRoute.startsWith(`${basePrefix}/`)
      ? normalizedRoute
      : `${basePrefix}${normalizedRoute}`
    ).replace(/\/+/g, "/");
    const resp = await page.goto(`${origin}${fullPath}`, { waitUntil: "networkidle" });
    if (!resp || resp.status() >= 400) errors.push(`[${vp.name}] HTTP ${resp?.status() || "err"} on ${fullPath}`);
    await page.waitForTimeout(250);
    const check = await page.evaluate(() => {
      const vw = window.innerWidth;
      const bodyText = document.body?.innerText || "";
      const leak = /\b(?:undefined|NaN|Invalid Date)\b|\[object Object\]/.test(bodyText);
      const docOverflow = document.documentElement.scrollWidth > document.documentElement.clientWidth + 2;
      const clips = [];
      for (const el of document.querySelectorAll("dialog[open], #faserf-demo-bar, .toolbar, header, main button, main select")) {
        const st = getComputedStyle(el);
        if (st.display === "none" || st.visibility === "hidden") continue;
        let inScroller = false;
        for (let p = el.parentElement; p && p !== document.body; p = p.parentElement) {
          const ox = getComputedStyle(p).overflowX;
          if (ox === "auto" || ox === "scroll") { inScroller = true; break; }
        }
        if (inScroller) continue;
        const r = el.getBoundingClientRect();
        if (r.width > 0 && r.height > 0 && r.right > vw + 2) clips.push(`${el.tagName}${el.id ? "#" + el.id : ""}:${Math.round(r.right)}>${vw}`);
      }
      return { leak, docOverflow, clips: clips.slice(0, 5) };
    });
    if (check.leak) errors.push(`[${vp.name}] Raw JS leak detected on ${fullPath}`);
    if (check.docOverflow) errors.push(`[${vp.name}] Horizontal overflow on ${fullPath}`);
    if (check.clips.length) errors.push(`[${vp.name}] Element clipping on ${fullPath}: ${check.clips.join(", ")}`);
    if (vp.name === "desktop" && AxeBuilder) {
      const axe = await new AxeBuilder({ page }).analyze();
      const serious = axe.violations.filter((v) => v.impact === "critical" || v.impact === "serious");
      if (serious.length) errors.push(`[${vp.name}] Axe (${fullPath}): ${serious.map((v) => `${v.id}(${(v.nodes?.[0]?.target || []).join(" ")})`).join(", ")}`);
    }
    if (interactiveSelectors.length > 0) {
      await exerciseInteractiveSelectors(page, vp.name, fullPath, matchedSelectors);
    }
  }
  for (const entry of interactiveSelectors) {
    const selector = typeof entry === "string" ? entry : entry?.selector;
    const optional = typeof entry === "object" && Boolean(entry?.optional);
    if (selector && !optional && !matchedSelectors.has(selector)) {
      errors.push(`[${vp.name}] Missing interactive selector "${selector}" across all demo routes`);
    }
  }
  await ctx.close();
}

await browser.close();
if (server) server.close();

if (errors.length) {
  console.error(`❌ Live Demo E2E FAIL (${errors.length} issue(s)):\n  - ${errors.join("\n  - ")}`);
  process.exit(1);
}
console.log(`✅ Live Demo E2E PASS (${routes.length} route(s), mode=${manifest.mode || "custom"})`);
