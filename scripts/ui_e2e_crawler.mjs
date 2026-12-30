/**
 * Autonomous SPA Route & Sidebar Crawler for scripts/test_ui_e2e.mjs (--crawl).
 * Harvested & generalized from CUSM autonomous-validation.spec.js + UiAutomationTest.jsx:
 *   - Discovers sidebar/nav buttons & internal SPA routes
 *   - Intercepts external links, window.open, downloads, and native dialogs
 *   - Waits for .animate-pulse / skeleton / progressbar elements to clear
 *   - Asserts zero console/pageerrors, zero /api/ 5xx, non-empty #root (>100 chars),
 *     no "Application Error" / "Uncaught TypeError", and 1024x600 scrollability check.
 */

const IGNORE_CONSOLE_RE =
  /favicon\.ico|ERR_NAME_NOT_RESOLVED|ERR_BLOCKED_BY_RESPONSE|blocked by CORS policy|Rate limit exceeded|rateLimitLow/i;

const SKELETON_SELECTOR =
  '.animate-pulse, [class*="skeleton"], .loading, .spinner, [role="progressbar"], .loading-spinner';

async function waitForSkeletonsToClear(page, maxWaitMs = 3500) {
  const start = Date.now();
  while (Date.now() - start < maxWaitMs) {
    const count = await page
      .evaluate((sel) => document.querySelectorAll(sel).length, SKELETON_SELECTOR)
      .catch(() => 0);
    if (count === 0) break;
    await page.waitForTimeout(100);
  }
  await page.waitForTimeout(200);
}

async function installInterceptors(ctx) {
  await ctx.addInitScript(() => {
    window.__FASERF_CRAWLER_RUNNING__ = true;
    window.__FASERF_BLOCKED_NAV__ = [];
    const record = (kind, val) => {
      try {
        window.__FASERF_BLOCKED_NAV__.push(`${kind}:${String(val || "").slice(0, 80)}`);
      } catch {
        // ignore
      }
    };
    window.open = (url) => {
      record("window.open", url);
      return null;
    };
    window.alert = (msg) => record("alert", msg);
    window.confirm = (msg) => {
      record("confirm", msg);
      return true;
    };
    window.prompt = (msg, defVal) => {
      record("prompt", msg);
      return defVal || "";
    };
    const origFetch = window.fetch;
    window.__FASERF_FETCH_COUNT__ = 0;
    window.fetch = function () {
      window.__FASERF_FETCH_COUNT__ += 1;
      return origFetch.apply(this, arguments);
    };
    const origClick = HTMLAnchorElement.prototype.click;
    HTMLAnchorElement.prototype.click = function () {
      const href = this.getAttribute("href") || "";
      if (this.hasAttribute("download") || href.startsWith("blob:") || /\.(csv|xlsx|pdf|zip)(\?|$)/i.test(href)) {
        record("download", href);
        return;
      }
      return origClick.apply(this, arguments);
    };
    window.addEventListener(
      "click",
      (e) => {
        const el = e.target && e.target.closest ? e.target.closest("a") : null;
        if (!el) return;
        const href = el.getAttribute("href") || "";
        const isDownload =
          el.hasAttribute("download") ||
          href.startsWith("blob:") ||
          /\.(csv|xlsx|pdf|zip)(\?|$)/i.test(href);
        const isExternal =
          href &&
          !href.startsWith("/") &&
          !href.startsWith("#") &&
          !href.startsWith(window.location.origin);
        if (isDownload || isExternal) {
          e.preventDefault();
          e.stopPropagation();
          record(isDownload ? "download" : "external", href);
        }
      },
      true,
    );
  });
}

async function discoverInternalTargets(page, baseOrigin) {
  return page.evaluate((origin) => {
    const routes = new Set();
    const buttonLabels = [];
    const seenButtons = new Set();
    const dangerousRe = /\b(logout|log out|sign out|delete|remove|reset|purge|download|export)\b/i;

    for (const el of document.querySelectorAll(
      'nav a[href], aside a[href], [role="navigation"] a[href], main a[href], header a[href]',
    )) {
      const href = (el.getAttribute("href") || "").trim();
      if (!href || href === "#" || href.startsWith("mailto:") || href.startsWith("tel:") || href.startsWith("javascript:")) {
        continue;
      }
      if (el.hasAttribute("download") || /\.(csv|xlsx|pdf|zip)(\?|$)/i.test(href)) continue;
      if (dangerousRe.test(el.textContent || "")) continue;
      try {
        const u = new URL(href, origin);
        if (u.origin === origin) {
          const p = u.pathname + u.search;
          if (p) routes.add(p);
        }
      } catch {
        // ignore invalid href
      }
    }

    for (const el of document.querySelectorAll(
      'nav button, aside button, [role="navigation"] button, [data-nav-route]',
    )) {
      const dataRoute = (el.getAttribute("data-nav-route") || el.getAttribute("data-route") || "").trim();
      if (dataRoute && dataRoute.startsWith("/")) {
        routes.add(dataRoute);
        continue;
      }
      const label = (el.textContent || "").trim().replace(/\s+/g, " ");
      if (!label || label.length > 48 || seenButtons.has(label) || dangerousRe.test(label)) continue;
      if (el.hasAttribute("disabled")) continue;
      seenButtons.add(label);
      buttonLabels.push(label);
    }

    return { routes: [...routes], buttonLabels };
  }, baseOrigin);
}

async function auditCurrentView(page, label, errs) {
  const result = await page.evaluate(() => {
    const bodyText = document.body ? document.body.textContent || "" : "";
    const rootEl = document.querySelector("#root");
    const rootHtmlLen = rootEl ? rootEl.innerHTML.length : -1;
    return {
      bodyLen: bodyText.trim().length,
      rootHtmlLen,
      hasAppError: bodyText.includes("Application Error"),
      hasUncaughtTypeError: bodyText.includes("Uncaught TypeError"),
    };
  });
  if (result.hasAppError) errs.push(`[crawl ${label}] body contains "Application Error"`);
  if (result.hasUncaughtTypeError) errs.push(`[crawl ${label}] body contains "Uncaught TypeError"`);
  if (result.rootHtmlLen >= 0 && result.rootHtmlLen <= 100) {
    errs.push(`[crawl ${label}] #root innerHTML too short (${result.rootHtmlLen} <= 100 chars)`);
  } else if (result.rootHtmlLen < 0 && result.bodyLen === 0) {
    errs.push(`[crawl ${label}] page rendered empty body`);
  }
}

async function checkCompactScrollability(page, base, route, errs) {
  await page.setViewportSize({ width: 1024, height: 600 });
  await page.goto(`${base}${route}`, { waitUntil: "domcontentloaded", timeout: 25000 });
  await waitForSkeletonsToClear(page, 2500);
  const status = await page.evaluate(() => {
    const overflowX = document.documentElement.scrollWidth > document.documentElement.clientWidth + 2;
    const scrollContainers = [...document.querySelectorAll('main, main > div, [class*="overflow-auto"], [class*="overflow-y-auto"]')];
    const hasScrollableInner = scrollContainers.some(
      (el) => el.scrollHeight > el.clientHeight && getComputedStyle(el).overflowY !== "hidden",
    );
    const docScrollable = document.documentElement.scrollHeight > window.innerHeight;
    const bodyCutOff =
      document.documentElement.scrollHeight > window.innerHeight + 2 &&
      getComputedStyle(document.body).overflowY === "hidden" &&
      !hasScrollableInner;
    return { overflowX, docScrollable, hasScrollableInner, bodyCutOff };
  });
  if (status.overflowX) errs.push(`[crawl 1024x600 ${route}] horizontal overflow detected`);
  if (status.bodyCutOff) errs.push(`[crawl 1024x600 ${route}] content exceeds 600px height with no scrollable container`);
}

/**
 * Dynamically click every visible, enabled control on the current route using realistic
 * pointerDown -> pointerMove(+2,+2) -> pointerUp -> click jitter, asserting an observable
 * DOM, URL, ARIA, blocked-nav, or fetch delta (strict NO_OP detection).
 */
export async function auditRouteButtons({
  page,
  routeLabel,
  errs,
  allowlistLabels = [],
  maxButtons = 25,
  strictNoOp = true,
}) {
  const dangerousRe = /\b(logout|log out|sign out|delete|remove|reset|purge|uninstall|factory|wipe)\b/i;
  const allowSet = new Set(allowlistLabels.map((s) => s.toLowerCase()));
  const candidates = await page.evaluate(() => {
    const out = [];
    const seen = new Set();
    const els = document.querySelectorAll('button, [role="button"], [role="tab"], [role="switch"]');
    for (let i = 0; i < els.length; i += 1) {
      const el = els[i];
      const rect = el.getBoundingClientRect();
      if (rect.width < 4 || rect.height < 4) continue;
      if (el.disabled || el.getAttribute("aria-disabled") === "true") continue;
      if (el.getAttribute("aria-current") === "page") continue;
      const label = (
        el.getAttribute("aria-label") ||
        el.getAttribute("title") ||
        el.textContent ||
        ""
      ).trim().replace(/\s+/g, " ").slice(0, 64);
      const key = `${label}#${el.getAttribute("role") || el.tagName}`;
      if (!label || seen.has(key)) continue;
      seen.add(key);
      el.setAttribute("data-faserf-audit-idx", String(out.length));
      out.push({ idx: out.length, label, x: rect.left + rect.width / 2, y: rect.top + rect.height / 2 });
    }
    return out;
  });

  let tested = 0;
  for (const cand of candidates.slice(0, maxButtons)) {
    if (dangerousRe.test(cand.label) || allowSet.has(cand.label.toLowerCase())) continue;
    const before = await page.evaluate(() => ({
      url: location.href,
      htmlLen: document.body ? document.body.innerHTML.length : 0,
      ariaSnap: [...document.querySelectorAll("[aria-expanded],[aria-selected],[aria-checked],[aria-pressed]")]
        .map((e) => `${e.getAttribute("aria-expanded")}:${e.getAttribute("aria-selected")}:${e.getAttribute("aria-checked")}:${e.getAttribute("aria-pressed")}`)
        .join("|"),
      blockedLen: (window.__FASERF_BLOCKED_NAV__ || []).length,
      fetchCount: window.__FASERF_FETCH_COUNT__ || 0,
      activeTag: document.activeElement ? document.activeElement.tagName : "",
    }));
    const target = page.locator(`[data-faserf-audit-idx="${cand.idx}"]`).first();
    if ((await target.count()) === 0 || !(await target.isVisible().catch(() => false))) continue;
    const box = await target.boundingBox().catch(() => null);
    if (box) {
      const cx = box.x + box.width / 2;
      const cy = box.y + box.height / 2;
      await page.mouse.move(cx, cy);
      await page.mouse.down();
      await page.mouse.move(cx + 2, cy + 2);
      await page.mouse.up();
    } else {
      await target.click({ timeout: 2500 }).catch(() => {});
    }
    await page.waitForTimeout(180);
    const after = await page.evaluate(() => ({
      url: location.href,
      htmlLen: document.body ? document.body.innerHTML.length : 0,
      ariaSnap: [...document.querySelectorAll("[aria-expanded],[aria-selected],[aria-checked],[aria-pressed]")]
        .map((e) => `${e.getAttribute("aria-expanded")}:${e.getAttribute("aria-selected")}:${e.getAttribute("aria-checked")}:${e.getAttribute("aria-pressed")}`)
        .join("|"),
      blockedLen: (window.__FASERF_BLOCKED_NAV__ || []).length,
      fetchCount: window.__FASERF_FETCH_COUNT__ || 0,
      activeTag: document.activeElement ? document.activeElement.tagName : "",
    }));
    const changed =
      before.url !== after.url ||
      before.htmlLen !== after.htmlLen ||
      before.ariaSnap !== after.ariaSnap ||
      before.blockedLen !== after.blockedLen ||
      before.fetchCount !== after.fetchCount ||
      (before.activeTag !== after.activeTag && after.activeTag === "INPUT");
    tested += 1;
    if (!changed && strictNoOp) {
      errs.push(`[crawl ${routeLabel}] [NO_OP] button="${cand.label}" produced no DOM/URL/ARIA/fetch/nav delta`);
    }
    if (before.url !== after.url) {
      await page.goBack({ waitUntil: "domcontentloaded", timeout: 10000 }).catch(() => {});
      await waitForSkeletonsToClear(page, 1500);
    } else {
      await page.keyboard.press("Escape").catch(() => {});
      await page.waitForTimeout(80);
    }
  }
  return tested;
}

/**
 * Run autonomous SPA crawler over discovered routes & sidebar nav buttons.
 */
export async function runSpaCrawl({
  browser,
  base,
  seedRoutes = ["/"],
  maxRoutes = 25,
  waitMs = 3500,
  haMockScriptPath = "",
  haMock = false,
  auditButtons = false,
  allowlistLabels = [],
  errs,
}) {
  const baseOrigin = new URL(base).origin;
  const ctx = await browser.newContext({
    viewport: { width: 1440, height: 900 },
    colorScheme: "dark",
  });
  await installInterceptors(ctx);
  if (haMock && haMockScriptPath) {
    await ctx.addInitScript({ path: haMockScriptPath });
  }

  const page = await ctx.newPage();
  let currentLabel = "/";
  page.on("pageerror", (e) => errs.push(`[crawl ${currentLabel} pageerror] ${e.message}`));
  page.on("response", (res) => {
    try {
      const u = new URL(res.url());
      if (u.origin === baseOrigin && u.pathname.includes("/api/") && res.status() >= 500) {
        errs.push(`[crawl ${currentLabel} API HTTP ${res.status()}] ${u.pathname}`);
      }
    } catch {
      // ignore non-HTTP URLs
    }
  });
  page.on("console", (msg) => {
    if (msg.type() !== "error") return;
    const text = msg.text();
    if (IGNORE_CONSOLE_RE.test(text)) return;
    errs.push(`[crawl ${currentLabel} console.error] ${text}`);
  });

  const visited = new Set();
  const queue = [...new Set(seedRoutes.length > 0 ? seedRoutes : ["/"])];
  const clickedButtons = new Set();
  const firstRoute = queue[0] || "/";

  try {
    while (queue.length > 0 && visited.size < maxRoutes) {
      const route = queue.shift();
      if (!route || visited.has(route)) continue;
      visited.add(route);
      currentLabel = route;

      await page.goto(`${base}${route}`, { waitUntil: "domcontentloaded", timeout: 25000 });
      await waitForSkeletonsToClear(page, waitMs);
      await auditCurrentView(page, route, errs);
      if (auditButtons) {
        await auditRouteButtons({ page, routeLabel: route, errs, allowlistLabels });
      }

      const discovered = await discoverInternalTargets(page, baseOrigin);
      for (const r of discovered.routes) {
        if (!visited.has(r) && !queue.includes(r) && visited.size + queue.length < maxRoutes) {
          queue.push(r);
        }
      }

      for (const label of discovered.buttonLabels.slice(0, 8)) {
        if (clickedButtons.has(label) || visited.size >= maxRoutes) continue;
        clickedButtons.add(label);
        const btn = page
          .locator("nav button, aside button, [role='navigation'] button")
          .filter({ hasText: label })
          .first();
        if ((await btn.count()) === 0 || !(await btn.isVisible().catch(() => false))) continue;
        currentLabel = `btn:${label}`;
        await btn.click({ timeout: 2500 }).catch(() => {});
        await waitForSkeletonsToClear(page, Math.min(waitMs, 2000));
        await auditCurrentView(page, currentLabel, errs);
        const nextUrl = page.url();
        try {
          const u = new URL(nextUrl);
          if (u.origin === baseOrigin && !visited.has(u.pathname + u.search)) {
            visited.add(u.pathname + u.search);
          }
        } catch {
          // ignore
        }
      }
    }

    await checkCompactScrollability(page, base, firstRoute, errs);
    console.log(`🕷️  SPA Crawl visited ${visited.size} route(s), ${clickedButtons.size} nav button(s)`);
  } finally {
    await ctx.close();
  }
}
