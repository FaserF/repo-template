#!/usr/bin/env node
/**
 * Centralized FaserF Interactive Playwright E2E Suite v6.0
 * Supports both static dist/ serving and live --url servers with --health-url warmup:
 *   - ZERO local/API HTTP 4xx/5xx responses (ignoring optional favicon/avatar 404s)
 *   - Zero uncaught pageerrors & console errors, zero broken images, zero horizontal overflow
 *   - Desktop (1440x900), Tablet (820x1180), Mobile (390x844), and compact (1024x600) checks
 *   - Light & Dark theme verification (--themes light,dark)
 *   - @axe-core/playwright WCAG 2.2 AA scan (fails on serious/critical) across viewports & themes
 *   - PWA installability check (manifest link, required fields, 192+512 incl. maskable, SW registered for non-HA apps)
 *   - Adaptive Shell (<=640px bottom dock, >=641px top pill) + data-faserf-theme + language dropdown (astro mode)
 *   - Runtime .faserf-low-perf check (verifies CSS disables transitions/animations)
 *   - Optional --check-offline resilience test (context.setOffline(true) -> recover)
 *   - Optional --screenshots directory for CI artifact inspection
 */
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const playwrightPath = process.env.PLAYWRIGHT_PATH || "playwright";
const { chromium } = require(playwrightPath);

let AxeBuilder = null;
try {
  ({ AxeBuilder } = require("@axe-core/playwright"));
} catch {
  // Handled when running axe check below.
}

const args = process.argv.slice(2);
const getArg = (flag, def) => {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : def;
};

const distDir = path.resolve(getArg("--dist", "dist"));
const liveUrl = getArg("--url", "").replace(/\/$/, "");
const healthUrl = getArg("--health-url", "");
const mode = getArg("--mode", "astro");
const routesArg = getArg("--routes", "/");
const autoRoutes = args.includes("--auto-routes");
const basePrefix = getArg("--base", "").replace(/\/$/, "");
const screenshotDir = getArg("--screenshots", "");
const checkOffline = args.includes("--check-offline");
const checkSsoUx = args.includes("--check-sso-ux");
const expectSsoOnly = args.includes("--expect-sso-only");
const skipAxe = args.includes("--skip-axe");
const smokeMode = args.includes("--smoke");
const haMock = args.includes("--ha-mock");
const maxCls = Number(getArg("--max-cls", "0.15"));
const themesArg = args.includes("--themes") ? getArg("--themes", "light,dark") : smokeMode ? "dark" : "light,dark";
const themes = themesArg
  .split(",")
  .map((t) => t.trim().toLowerCase())
  .filter((t) => t === "light" || t === "dark");
if (themes.length === 0) themes.push("dark");
const checkPwa =
  mode !== "ha-panel" && (args.includes("--check-pwa") || mode === "astro" || mode === "pages");

function buildRoutes() {
  const set = new Set(routesArg.split(",").map((r) => r.trim()).filter(Boolean));
  if (autoRoutes && !liveUrl && fs.existsSync(distDir)) {
    for (const entry of fs.readdirSync(distDir, { withFileTypes: true })) {
      if (entry.isFile() && entry.name.endsWith(".html") && entry.name !== "offline.html") {
        set.add(entry.name === "index.html" ? "/" : `/${entry.name}`);
      }
    }
  }
  if (set.size === 0) set.add("/");
  return [...set];
}

const routes = buildRoutes();

if (screenshotDir) fs.mkdirSync(path.resolve(screenshotDir), { recursive: true });

const mime = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".mjs": "application/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".jpeg": "image/jpeg",
  ".svg": "image/svg+xml",
  ".webp": "image/webp",
  ".ico": "image/x-icon",
  ".woff2": "font/woff2",
  ".webmanifest": "application/manifest+json",
};

const serverLogs = [];
const serverErrors = [];
let server = null;
let base = liveUrl;

if (!liveUrl) {
  server = http.createServer((req, res) => {
    let urlPath = (req.url || "/").split("?")[0];
    if (basePrefix && urlPath.startsWith(basePrefix + "/")) urlPath = urlPath.slice(basePrefix.length);
    else if (basePrefix && urlPath === basePrefix) urlPath = "/";
    let file = path.join(distDir, urlPath === "/" ? "index.html" : urlPath);
    if (!fs.existsSync(file) || fs.statSync(file).isDirectory()) {
      const htmlCand = path.join(distDir, urlPath.replace(/\/$/, "") + ".html");
      const indexCand = path.join(distDir, urlPath, "index.html");
      if (fs.existsSync(htmlCand)) file = htmlCand;
      else if (fs.existsSync(indexCand)) file = indexCand;
      else {
        serverLogs.push({ status: 404, url: urlPath });
        serverErrors.push(`[HTTP 404] ${urlPath}`);
        res.writeHead(404, { "Content-Type": "text/plain" });
        res.end("Not Found");
        return;
      }
    }
    serverLogs.push({ status: 200, url: urlPath });
    res.writeHead(200, { "Content-Type": mime[path.extname(file)] || "application/octet-stream" });
    fs.createReadStream(file).pipe(res);
  });
  await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
  const { port } = server.address();
  base = `http://127.0.0.1:${port}`;
}

if (healthUrl) {
  let healthy = false;
  for (let i = 0; i < 20; i++) {
    try {
      const resp = await fetch(healthUrl);
      if (resp.ok) { healthy = true; break; }
    } catch { /* retrying */ }
    await new Promise((r) => setTimeout(r, 1000));
  }
  if (!healthy) {
    console.error(`❌ E2E warmup failed: ${healthUrl} did not respond OK within 20s`);
    process.exit(1);
  }
}

async function runAxeAudit(page, label, errs) {
  if (skipAxe) return;
  if (!AxeBuilder) {
    errs.push(`[${label}] @axe-core/playwright is not installed (pass --skip-axe to bypass locally)`);
    return;
  }
  const results = await new AxeBuilder({ page })
    .withTags(["wcag2a", "wcag2aa", "wcag21a", "wcag21aa", "wcag22aa"])
    .analyze();
  const blocking = results.violations.filter((v) => v.impact === "serious" || v.impact === "critical");
  for (const v of blocking) {
    const sample = v.nodes.slice(0, 3).map((n) => n.target.join(" ")).join("; ");
    errs.push(`[${label} axe ${v.impact}] ${v.id}: ${v.help} (${sample})`);
  }
}

async function runPwaCheck(page, label, errs) {
  if (!checkPwa) return;
  const manifestHref = await page.evaluate(() => {
    const link = document.querySelector('link[rel="manifest"]');
    return link ? link.href : "";
  });
  if (!manifestHref) {
    errs.push(`[${label} pwa] missing <link rel="manifest">`);
    return;
  }
  const manifestRes = await page.evaluate(async (href) => {
    try {
      const res = await fetch(href);
      if (!res.ok) return { ok: false, status: res.status };
      return { ok: true, data: await res.json() };
    } catch (e) {
      return { ok: false, error: String(e) };
    }
  }, manifestHref);
  if (!manifestRes.ok || !manifestRes.data) {
    errs.push(`[${label} pwa] failed to fetch/parse manifest at ${manifestHref}`);
    return;
  }
  const m = manifestRes.data;
  for (const key of ["name", "id", "start_url", "scope"]) {
    if (!m[key]) errs.push(`[${label} pwa] manifest missing required field "${key}"`);
  }
  const icons = Array.isArray(m.icons) ? m.icons : [];
  const has192 = icons.some((ic) => String(ic.sizes || "").includes("192x192"));
  const has512 = icons.some((ic) => String(ic.sizes || "").includes("512x512"));
  const hasMaskable = icons.some((ic) => String(ic.purpose || "").toLowerCase().includes("maskable"));
  if (!has192) errs.push(`[${label} pwa] manifest missing 192x192 icon`);
  if (!has512) errs.push(`[${label} pwa] manifest missing 512x512 icon`);
  if (!hasMaskable) errs.push(`[${label} pwa] manifest missing maskable icon`);

  const swCount = await page.evaluate(async () => {
    if (!("serviceWorker" in navigator)) return -1;
    try {
      const regs = await navigator.serviceWorker.getRegistrations();
      return regs.length;
    } catch {
      return -1;
    }
  });
  if (swCount === 0) {
    errs.push(`[${label} pwa] no Service Worker registered`);
  }
}

const browser = await chromium.launch();
const errs = [];

try {
  const viewports = smokeMode
    ? [
        { name: "desktop", width: 1440, height: 900 },
        { name: "mobile", width: 390, height: 844 },
      ]
    : [
        { name: "desktop", width: 1440, height: 900 },
        { name: "tablet", width: 820, height: 1180 },
        { name: "mobile", width: 390, height: 844 },
      ];

  const haMockScriptPath = path.resolve(
    path.dirname(new URL(import.meta.url).pathname.replace(/^\/([A-Za-z]:)/, "$1")),
    "../pages-template/src/preview/ha-mock-runtime.js",
  );

  for (const theme of themes) {
    for (const vp of viewports) {
      const tag = `${vp.name}-${theme}`;
      const ctx = await browser.newContext({
        viewport: { width: vp.width, height: vp.height },
        colorScheme: theme,
      });
      await ctx.addInitScript(() => {
        window.__faserfCls = 0;
        window.__faserfClsSources = [];
        if (typeof PerformanceObserver !== "undefined") {
          try {
            new PerformanceObserver((list) => {
              for (const entry of list.getEntries()) {
                if (!entry.hadRecentInput) {
                  window.__faserfCls += entry.value || 0;
                  for (const s of entry.sources || []) {
                    const n = s.node;
                    if (!n) continue;
                    const cls = String(n.className?.baseVal ?? n.className ?? "").trim().replace(/\s+/g, ".");
                    window.__faserfClsSources.push(`${n.tagName}${n.id ? "#" + n.id : ""}${cls ? "." + cls : ""}(${(entry.value || 0).toFixed(3)})`);
                  }
                }
              }
            }).observe({ type: "layout-shift", buffered: true });
          } catch {
            // layout-shift unsupported
          }
        }
      });
      if (haMock && fs.existsSync(haMockScriptPath)) {
        await ctx.addInitScript({ path: haMockScriptPath });
      }
      const page = await ctx.newPage();
      page.on("pageerror", (e) => errs.push(`[${tag} pageerror] ${e.message}`));
      page.on("response", (res) => {
        try {
          const resUrl = new URL(res.url());
          const baseOrigin = new URL(base).origin;
          if (resUrl.origin === baseOrigin && res.status() >= 400 && !/\/favicon\.ico$/i.test(resUrl.pathname)) {
            errs.push(`[${tag} HTTP ${res.status()}] ${resUrl.pathname}`);
          }
        } catch {
          // Ignore non-HTTP URLs.
        }
      });
      page.on("console", (msg) => {
        if (msg.type() === "error") {
          const text = msg.text();
          if (
            /favicon\.ico/i.test(text) ||
            /ERR_NAME_NOT_RESOLVED/i.test(text) ||
            /ERR_BLOCKED_BY_RESPONSE/i.test(text) ||
            /blocked by CORS policy/i.test(text) ||
            /VHS Calendar: All proxies failed/i.test(text) ||
            /Rate limit exceeded|rateLimitLow/i.test(text) ||
            (/Failed to load resource/i.test(text) && /status of 403|ERR_FAILED/i.test(text))
          ) {
            return;
          }
          errs.push(`[${tag} console.error] ${text}`);
        }
      });

      for (let i = 0; i < routes.length; i++) {
        const route = routes[i];
        await page.goto(`${base}${route}`, { waitUntil: "domcontentloaded", timeout: 25000 });
        await page.waitForTimeout(450);

        if (mode === "astro" || mode === "pages") {
          const sheetCount = await page.evaluate(() => document.styleSheets.length);
          if (sheetCount === 0) {
            errs.push(`[${tag} ${route}] no stylesheets loaded (document.styleSheets.length === 0)`);
          }
        }

        const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth + 2);
        if (overflow) errs.push(`[${tag} ${route}] horizontal overflow detected`);

        const clipIssues = await page.evaluate(() => {
          const vw = window.innerWidth;
          const issues = [];
          const targets = document.querySelectorAll('dialog[open], .faserf-bento-card, .faserf-showcase__panel-inner, #faserf-demo-bar, .faserf-bottom-dock__pill, header, nav');
          for (const el of targets) {
            const st = getComputedStyle(el);
            if (st.display === 'none' || st.visibility === 'hidden') continue;
            const r = el.getBoundingClientRect();
            if (r.width === 0 || r.height === 0) continue;
            if (r.right > vw + 2) issues.push(`${el.tagName}${el.id ? '#' + el.id : ''} right=${Math.round(r.right)}>${vw}`);
            if (el.id === 'faserf-demo-bar' && vw <= 640 && (r.left < 7 || vw - r.right < 7)) {
              issues.push(`#faserf-demo-bar mobile inset < 8px (left=${Math.round(r.left)}, rightGap=${Math.round(vw - r.right)})`);
            }
            if (el.tagName === 'DIALOG' && el.scrollWidth > el.clientWidth + 2) {
              issues.push(`dialog#${el.id || ''} inner overflow ${el.scrollWidth}>${el.clientWidth}`);
            }
          }
          return issues.slice(0, 6);
        });
        if (clipIssues.length > 0) errs.push(`[${tag} ${route}] element clipping: ${clipIssues.join("; ")}`);

        const clsVal = await page.evaluate(() => Number(window.__faserfCls || 0));
        if (Number.isFinite(clsVal) && clsVal > maxCls) {
          const srcs = await page.evaluate(() => (window.__faserfClsSources || []).slice(0, 5).join(", "));
          errs.push(`[${tag} ${route}] CLS too high: ${clsVal.toFixed(3)} > ${maxCls}${srcs ? ` [sources: ${srcs}]` : ""}`);
        }

        if (i === 0 && vp.name === "desktop" && theme === themes[0]) {
          const deadLinks = await page.evaluate(() =>
            [...document.querySelectorAll('a[href="#"], a[href=""], a[href^="javascript:void"]')]
              .filter((el) => el.getAttribute("role") !== "button")
              .map((el) => (el.textContent || "").trim().slice(0, 40) || el.getAttribute("href")),
          );
          if (deadLinks.length > 0) {
            errs.push(`[${tag} ${route}] dead/placeholder link(s): ${deadLinks.slice(0, 5).join(", ")}`);
          }
          const primaryBtn = page.locator("button:not([disabled]):not([type='submit'])").first();
          if ((await primaryBtn.count()) > 0 && (await primaryBtn.isVisible().catch(() => false))) {
            await primaryBtn.click({ timeout: 3000 }).catch(() => {});
            await primaryBtn.click({ timeout: 3000 }).catch(() => {});
            await primaryBtn.click({ timeout: 3000 }).catch(() => {});
            await page.waitForTimeout(150);
          }
        }

        const brokenImgs = await page.evaluate(() =>
          [...document.querySelectorAll("img")]
            .filter(
              (img) =>
                img.complete &&
                img.naturalWidth === 0 &&
                !img.src.startsWith("https://media.licdn.com") &&
                !img.src.startsWith("https://raw.githubusercontent.com/")
            )
            .map((img) => img.src)
        );
        if (brokenImgs.length > 0) errs.push(`[${tag} ${route}] broken images: ${brokenImgs.join(", ")}`);

        const routeIsLogin = /^\/login(?:\?|$|\/)/i.test(route);
        if ((checkSsoUx || routeIsLogin) && vp.width <= 480) {
          const ssoAudit = await page.evaluate(() => {
            const buttons = [...document.querySelectorAll("button, a")]
              .map((el) => {
                const r = el.getBoundingClientRect();
                const text = (el.textContent || "").trim().replace(/\s+/g, " ");
                return { text, top: r.top, bottom: r.bottom, height: r.height, width: r.width };
              })
              .filter((b) => b.width > 0 && b.height > 0 && /telegram sso|home assistant sso|continue with/i.test(b.text));
            const bodyText = (document.body.innerText || "").toLowerCase();
            return {
              vh: window.innerHeight,
              buttons,
              hasResetText: bodyText.includes("reset token"),
              hasLocalAccess: bodyText.includes("local access"),
            };
          });
          for (const btn of ssoAudit.buttons) {
            if (btn.height < 44) {
              errs.push(`[${tag} ${route}] SSO button "${btn.text}" height ${Math.round(btn.height)}px < 44px minimum tap target`);
            }
            if (btn.bottom > ssoAudit.vh) {
              errs.push(`[${tag} ${route}] SSO button "${btn.text}" extends below mobile fold (bottom=${Math.round(btn.bottom)}px > vh=${ssoAudit.vh}px)`);
            }
          }
          if (expectSsoOnly && (ssoAudit.hasResetText || ssoAudit.hasLocalAccess)) {
            errs.push(`[${tag} ${route}] SSO-only mode leaked local login/reset controls (reset=${ssoAudit.hasResetText}, local=${ssoAudit.hasLocalAccess})`);
          }
        }

        if (mode === "astro" || mode === "pages") {
          for (const sel of [
            "[data-faserf-footer-repo]",
            "[data-faserf-footer-profile]",
            "[data-faserf-footer-sponsor]",
            "[data-faserf-footer-attribution]",
            "[data-faserf-ai-notice]",
          ]) {
            if ((await page.locator(sel).count()) < 1) {
              errs.push(`[${tag} ${route}] missing mandatory footer selector: ${sel}`);
            }
          }
        }

        if (i === 0) {
          await runAxeAudit(page, `${tag} ${route}`, errs);
          if (theme === themes[0] && vp.name === "desktop") {
            await runPwaCheck(page, `${tag} ${route}`, errs);
          }
        }

        if (screenshotDir && i < 2) {
          const slug = route === "/" ? "home" : route.replace(/[^a-z0-9]/gi, "_");
          await page.screenshot({ path: path.join(screenshotDir, `${tag}-${slug}.png`), fullPage: false });
        }

        if (i === 0 && mode === "astro") {
          const desktopNavVisible = await page.locator(".faserf-desktop-nav").isVisible();
          const bottomDockVisible = await page.locator(".faserf-bottom-dock").isVisible();
          if (vp.width >= 1024 && (!desktopNavVisible || bottomDockVisible)) {
            errs.push(`[${tag}] expected desktop top pill nav visible (${desktopNavVisible}) and bottom dock hidden (${bottomDockVisible})`);
          }
          if (vp.width <= 640 && (desktopNavVisible || !bottomDockVisible)) {
            errs.push(`[${tag}] expected desktop nav hidden (${desktopNavVisible}) and bottom dock visible (${bottomDockVisible})`);
          }
          const initialTheme = await page.evaluate(() => document.documentElement.getAttribute("data-faserf-theme"));
          if (!["auto", "light", "dark"].includes(initialTheme || "")) {
            errs.push(`[${tag}] expected data-faserf-theme in auto|light|dark, got "${initialTheme}"`);
          }
          if (theme === themes[0]) {
            const themeToggle = page.locator("#faserf-theme-toggle, [data-faserf-theme-switch] button").first();
            if ((await themeToggle.count()) > 0 && await themeToggle.isVisible().catch(() => false)) {
              await themeToggle.click();
              const afterClick = await page.evaluate(() => document.documentElement.getAttribute("data-faserf-theme"));
              if (!["auto", "light", "dark"].includes(afterClick || "")) {
                errs.push(`[${tag}] invalid data-faserf-theme after toggle: "${afterClick}"`);
              }
            }
            const langTrigger = page.locator("#faserf-lang-trigger");
            if ((await langTrigger.count()) > 0) {
              await langTrigger.click();
              if (!(await page.locator("#faserf-lang-menu").isVisible())) {
                errs.push(`[${tag}] language dropdown menu did not open`);
              } else {
                await page.locator("[data-set-lang]").nth(1).click();
              }
            }
            const okBtn = page.locator("#faserf-nocookie-ok");
            if (await okBtn.isVisible().catch(() => false)) {
              await okBtn.click();
            }
          }
        }
      }

      if (vp.name === "desktop" && theme === themes[0]) {
        await page.evaluate(() => document.documentElement.classList.add("faserf-low-perf"));
        const perfState = await page.evaluate(() => ({
          hasClass: document.documentElement.classList.contains("faserf-low-perf"),
          bodyAnim: getComputedStyle(document.body).animationName,
        }));
        if (!perfState.hasClass || perfState.bodyAnim !== "none") {
          errs.push(`[${tag}] low-perf mode failed to suppress animations (${JSON.stringify(perfState)})`);
        }
        if (screenshotDir) {
          await page.screenshot({ path: path.join(screenshotDir, "desktop-low-perf.png"), fullPage: false });
        }
        await page.evaluate(() => document.documentElement.classList.remove("faserf-low-perf"));

        await page.setViewportSize({ width: 1024, height: 600 });
        await page.waitForTimeout(150);
        const compactOverflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth + 2);
        if (compactOverflow) errs.push("[1024x600] horizontal overflow detected");

        if (checkOffline) {
          await ctx.setOffline(true);
          await page.evaluate(() => window.dispatchEvent(new Event("offline")));
          await page.waitForTimeout(200);
          const bodyLen = await page.evaluate(() => (document.body.textContent || "").trim().length);
          if (bodyLen === 0) errs.push("[offline] page rendered blank while offline");
          await ctx.setOffline(false);
          await page.evaluate(() => window.dispatchEvent(new Event("online")));
        }
      }

      await ctx.close();
    }
  }
} finally {
  await browser.close();
  if (server) server.close();
}

const failedReqs = serverErrors.length;
console.log(`📡 HTTP Server Logs: ${serverLogs.length} requests served, ${failedReqs} errors`);
if (failedReqs > 0) for (const se of serverErrors) console.error(`   - ${se}`);

if (errs.length > 0 || failedReqs > 0) {
  console.error(`❌ Playwright E2E FAIL (${errs.length} UI issue(s), ${failedReqs} HTTP error(s)):`);
  for (const e of errs) console.error(`   - ${e}`);
  process.exit(1);
}
console.log(`✅ Playwright E2E PASS (mode=${mode}, smoke=${smokeMode}, routes=${routes.join(",")}, offline=${checkOffline}, axe=${!skipAxe}, pwa=${checkPwa})`);
