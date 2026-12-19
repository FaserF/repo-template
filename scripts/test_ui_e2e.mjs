#!/usr/bin/env node
/**
 * Centralized FaserF Interactive Playwright E2E Suite
 * Serves a built dist/ directory locally and verifies desktop (1440x900) & mobile (390x844):
 *   - Zero uncaught pageerrors, zero broken images, zero horizontal overflow
 *   - Adaptive Shell (desktop top navbar vs mobile bottom pill dock)
 *   - Auto-theme default + full 5-state cycle (auto -> dark -> oled -> light -> minimal -> auto)
 *   - Dynamic language glass dropdown open & switch
 *   - Mandatory footer links & AI transparency notice
 *   - No-cookie banner dismissal (when present)
 */
import http from "node:http";
import fs from "node:fs";
import path from "node:path";
import { createRequire } from "node:module";

const require = createRequire(import.meta.url);
const { chromium } = require("playwright");

const args = process.argv.slice(2);
const distIdx = args.indexOf("--dist");
const distDir = path.resolve(distIdx >= 0 && args[distIdx + 1] ? args[distIdx + 1] : "dist");
const modeIdx = args.indexOf("--mode");
const mode = modeIdx >= 0 && args[modeIdx + 1] ? args[modeIdx + 1] : "astro";

const mime = {
  ".html": "text/html; charset=utf-8",
  ".css": "text/css; charset=utf-8",
  ".js": "application/javascript; charset=utf-8",
  ".mjs": "application/javascript; charset=utf-8",
  ".json": "application/json; charset=utf-8",
  ".png": "image/png",
  ".jpg": "image/jpeg",
  ".svg": "image/svg+xml",
  ".ico": "image/x-icon",
  ".woff2": "font/woff2",
  ".webmanifest": "application/manifest+json",
};

const server = http.createServer((req, res) => {
  const urlPath = (req.url || "/").split("?")[0];
  let file = path.join(distDir, urlPath === "/" ? "index.html" : urlPath);
  if (!fs.existsSync(file) || fs.statSync(file).isDirectory()) {
    const htmlCand = path.join(distDir, urlPath.replace(/\/$/, "") + ".html");
    file = fs.existsSync(htmlCand) ? htmlCand : path.join(distDir, "index.html");
  }
  res.setHeader("Content-Type", mime[path.extname(file)] || "application/octet-stream");
  fs.createReadStream(file).pipe(res);
});

await new Promise((resolve) => server.listen(0, "127.0.0.1", resolve));
const { port } = server.address();
const base = `http://127.0.0.1:${port}`;
const browser = await chromium.launch();
const errs = [];

try {
  for (const vp of [
    { name: "desktop", width: 1440, height: 900 },
    { name: "mobile", width: 390, height: 844 },
  ]) {
    const ctx = await browser.newContext({ viewport: { width: vp.width, height: vp.height } });
    const page = await ctx.newPage();
    page.on("pageerror", (e) => errs.push(`[${vp.name} pageerror] ${e.message}`));

    await page.goto(base, { waitUntil: "domcontentloaded", timeout: 25000 });
    await page.waitForTimeout(700);

    // 1. Horizontal overflow
    const overflow = await page.evaluate(() => document.documentElement.scrollWidth > document.documentElement.clientWidth + 2);
    if (overflow) errs.push(`[${vp.name}] horizontal overflow detected`);

    // 2. Broken images
    const brokenImgs = await page.evaluate(() =>
      [...document.querySelectorAll("img")]
        .filter((img) => img.complete && img.naturalWidth === 0 && !img.src.startsWith("https://media.licdn.com"))
        .map((img) => img.src)
    );
    if (brokenImgs.length > 0) errs.push(`[${vp.name}] broken images: ${brokenImgs.join(", ")}`);

    // 3. Mandatory footer items
    for (const sel of [
      "[data-faserf-footer-repo]",
      "[data-faserf-footer-profile]",
      "[data-faserf-footer-sponsor]",
      "[data-faserf-footer-attribution]",
      "[data-faserf-ai-notice]",
    ]) {
      const count = await page.locator(sel).count();
      if (count < 1) errs.push(`[${vp.name}] missing mandatory footer selector: ${sel}`);
    }

    if (mode === "astro") {
      // 4. Adaptive shell: desktop top nav vs mobile bottom pill dock
      const desktopNavVisible = await page.locator(".faserf-desktop-nav").isVisible();
      const bottomDockVisible = await page.locator(".faserf-bottom-dock").isVisible();
      if (vp.name === "desktop" && (!desktopNavVisible || bottomDockVisible)) {
        errs.push(`[desktop] expected desktop nav visible (${desktopNavVisible}) and bottom dock hidden (${bottomDockVisible})`);
      }
      if (vp.name === "mobile" && (desktopNavVisible || !bottomDockVisible)) {
        errs.push(`[mobile] expected desktop nav hidden (${desktopNavVisible}) and bottom dock visible (${bottomDockVisible})`);
      }

      // 5. Auto-theme default + full 5-state cycle
      const initialPref = await page.evaluate(() => document.documentElement.getAttribute("data-faserf-theme-pref"));
      if (initialPref !== "auto") {
        errs.push(`[${vp.name}] expected initial theme pref "auto", got "${initialPref}"`);
      }
      const expected = ["dark", "oled", "light", "minimal", "auto"];
      for (const nextExpected of expected) {
        await page.locator("#faserf-theme-toggle").click();
        const pref = await page.evaluate(() => document.documentElement.getAttribute("data-faserf-theme-pref"));
        if (pref !== nextExpected) {
          errs.push(`[${vp.name}] theme cycle expected "${nextExpected}", got "${pref}"`);
          break;
        }
      }

      // 6. Dynamic language glass dropdown
      await page.locator("#faserf-lang-trigger").click();
      const menuVisible = await page.locator("#faserf-lang-menu").isVisible();
      if (!menuVisible) {
        errs.push(`[${vp.name}] language dropdown menu did not open`);
      } else {
        const opts = await page.locator("[data-set-lang]").count();
        if (opts < 2) errs.push(`[${vp.name}] expected >=2 language options, got ${opts}`);
        await page.locator("[data-set-lang]").nth(1).click();
        const afterCode = (await page.locator("#faserf-lang-current").textContent())?.trim();
        if (!afterCode) errs.push(`[${vp.name}] language current label empty after switch`);
      }

      // 7. No-cookie banner dismiss (if visible)
      const okBtn = page.locator("#faserf-nocookie-ok");
      if (await okBtn.isVisible().catch(() => false)) {
        await okBtn.click();
        const stillVisible = await page.locator("#faserf-nocookie-banner").isVisible().catch(() => false);
        if (stillVisible) errs.push(`[${vp.name}] no-cookie banner did not dismiss`);
      }
    }

    await ctx.close();
  }
} finally {
  await browser.close();
  server.close();
}

if (errs.length > 0) {
  console.error(`❌ Playwright E2E FAIL (${errs.length} issue(s)):`);
  for (const e of errs) console.error(`   - ${e}`);
  process.exit(1);
}
console.log(`✅ Playwright E2E PASS (mode=${mode}) — Desktop 1440x900 + Mobile 390x844`);
