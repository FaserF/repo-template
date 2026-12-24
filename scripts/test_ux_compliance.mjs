#!/usr/bin/env node
/**
 * Universal FaserF Frontend UX, Performance & PWA Compliance Scanner.
 * Ported & generalized from CUSM CI guards:
 *   1. Low-Performance Mode CSS guard (.faserf-low-perf / .low-perf)
 *   2. Non-Linear Motion guard (flags raw animate-spin / Loader2 unless whitelisted)
 *   3. Responsive Split-Layout Audit (grid-cols-12 / fixed-sidebar flex without mobile adaptation)
 *   4. Optional PWA Manifest / SW Asset Audit (--check-pwa)
 */
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const getArg = (flag, def) => {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : def;
};
const rootDir = path.resolve(getArg("--dir", "."));
const checkPwa = args.includes("--check-pwa");
const strict = args.includes("--strict");

const IGNORE_DIRS = new Set([
  ".git",
  "node_modules",
  "dist",
  "build",
  "coverage",
  ".astro",
  ".venv",
  "__pycache__",
  ".tmp-e2e-shots",
  ".tmp-ui-shots",
]);

function walk(dir, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (IGNORE_DIRS.has(entry.name)) continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) {
      const norm = full.replace(/\\/g, "/");
      if (norm.endsWith("/static/assets") || norm.endsWith("/app/static")) continue;
      walk(full, out);
    }
    else out.push(full);
  }
  return out;
}

const files = walk(rootDir);
const cssFiles = files.filter((f) => f.endsWith(".css") || f.endsWith("tokens.css.ts"));
const uiFiles = files.filter(
  (f) =>
    /\.(tsx|jsx|ts|js|astro)$/.test(f) &&
    !f.includes(".test.") &&
    !f.includes(".spec.") &&
    !f.endsWith("test_ux_compliance.mjs")
);

const errors = [];
const warnings = [];

// 1. Low-Performance Mode CSS guard
const hasLowPerfCss = cssFiles.some((f) => {
  const txt = fs.readFileSync(f, "utf-8");
  return txt.includes(".faserf-low-perf") || txt.includes(".low-perf") || txt.includes("@faserf/tokens");
});
const usesHeavyMotion = uiFiles.some((f) => {
  const txt = fs.readFileSync(f, "utf-8");
  return txt.includes("backdrop-blur") || txt.includes("animate-");
});
if (usesHeavyMotion && !hasLowPerfCss) {
  warnings.push("UI uses backdrop-blur/animate-* but no CSS imports @faserf/tokens or defines .faserf-low-perf/.low-perf.");
}

// 2. Non-Linear Motion guard (raw linear spinner warning)
for (const f of uiFiles) {
  const txt = fs.readFileSync(f, "utf-8");
  if (txt.includes("@allow-linear-spin")) continue;
  const rel = path.relative(rootDir, f).replace(/\\/g, "/");
  if (/\banimate-spin(?![a-zA-Z0-9_-])/.test(txt)) {
    warnings.push(`[non-linear-motion] ${rel}: uses raw animate-spin (prefer NonLinearLoader / faserf-nonlinear-spin or // @allow-linear-spin).`);
  }
}

// 3. Responsive Split-Layout audit
const mobileHints = [
  "mobileView",
  "showDetail",
  "detailView",
  "hidden md:",
  "md:hidden",
  "hidden lg:",
  "lg:hidden",
  "hidden xl:",
  "xl:hidden",
  "@allow-responsive-stacking",
];
for (const f of uiFiles) {
  if (!/\.(tsx|jsx)$/.test(f)) continue;
  const txt = fs.readFileSync(f, "utf-8");
  const hasSplit =
    txt.includes("grid-cols-12") ||
    (txt.includes("flex-col") &&
      (txt.includes("lg:flex-row") || txt.includes("md:flex-row")) &&
      (txt.includes("w-64") || txt.includes("w-72") || txt.includes("w-80")) &&
      txt.includes("flex-1"));
  if (hasSplit && !mobileHints.some((h) => txt.includes(h))) {
    const rel = path.relative(rootDir, f).replace(/\\/g, "/");
    warnings.push(`[responsive-layout] ${rel}: split layout without mobile adaptation indicator (or // @allow-responsive-stacking).`);
  }
}

// 4. Optional PWA Manifest & SW check
if (checkPwa) {
  const manifestCandidates = files.filter((f) => f.endsWith(".webmanifest") || f.endsWith("manifest.json"));
  const validManifest = manifestCandidates.find((f) => {
    try {
      const m = JSON.parse(fs.readFileSync(f, "utf-8"));
      return Array.isArray(m.icons) && m.name;
    } catch {
      return false;
    }
  });
  const hasSw = files.some((f) => /(?:sw-custom|sw)\.js$/.test(f));
  if (!validManifest) errors.push("[pwa] Missing valid manifest.webmanifest/manifest.json with name & icons.");
  if (!hasSw) warnings.push("[pwa] No sw-custom.js or sw.js found in repository.");
}

// 5. Auto-SSO logout safety guard (avoid redirect loops back into Auto-SSO)
const usesAutoSso = uiFiles.some((f) => {
  const txt = fs.readFileSync(f, "utf-8");
  return txt.includes("faserf_auto_sso_attempted_") || txt.includes("telegram_auto_sso");
});
if (usesAutoSso) {
  for (const f of uiFiles) {
    const txt = fs.readFileSync(f, "utf-8");
    if (!/handleLogout|onLogout/i.test(txt)) continue;
    const rel = path.relative(rootDir, f).replace(/\\/g, "/");
    if (/(?:location\.href\s*=\s*['"]\/login['"]|navigate\(\s*['"]\/login['"]\s*\))/.test(txt)) {
      warnings.push(
        `[auto-sso-logout] ${rel}: logout redirects to bare '/login' while Auto-SSO is active; use '/login?logout=1' to prevent instant re-login loops.`
      );
    }
  }
}

for (const w of warnings) {
  console.log(`⚠️  ${w}`);
  if (strict) errors.push(w);
}

if (errors.length > 0) {
  console.error(`❌ UX Compliance FAIL (${errors.length} violation(s)) in ${rootDir}`);
  for (const e of errors) console.error(`   - ${e}`);
  process.exit(1);
}

console.log(`✅ UX Compliance PASS (${uiFiles.length} UI file(s), ${warnings.length} warning(s)) in ${rootDir}`);
