#!/usr/bin/env node
/**
 * Universal FaserF Frontend UX, Performance & PWA Compliance Scanner.
 * Ported & generalized from CUSM CI guards:
 *   1. Low-Performance Mode CSS guard (.faserf-low-perf / .low-perf)
 *   2. Non-Linear Motion guard (flags raw animate-spin unless whitelisted)
 *   3. Responsive Split-Layout Audit (grid-cols-10/12 / w-60/64/72/80 fixed sidebar)
 *   4. React modal createPortal check (@allow-inline-overlay)
 *   5. Hardcoded dark Tailwind class guard (@allow-hardcoded-dark)
 *   6. Raw <select> dark-mode legibility check (@allow-raw-select)
 *   7. Native alert/confirm/prompt & window.location.href guard
 *   8. Dropzone border-dashed + type="file" drag-handler check
 *   9. Optional PWA Manifest / SW Asset Audit (--check-pwa)
 *  10. Auto-SSO logout safety guard
 */
import fs from "node:fs";
import path from "node:path";
import {
  checkFileDropzoneHandlers,
  checkHardcodedDarkClasses,
  checkLowPerfCss,
  checkModalPortal,
  checkNativeDialogsAndLocation,
  checkNonLinearMotion,
  checkRawSelectLegibility,
  checkResponsiveSplitLayout,
  hasSelectDarkSchemeCss,
} from "./ux_compliance_checks.mjs";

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
  "skills.disabled",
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
    } else {
      out.push(full);
    }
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
    !f.endsWith("test_ux_compliance.mjs") &&
    !f.endsWith("ux_compliance_checks.mjs"),
);

const cssTexts = cssFiles.map((f) => fs.readFileSync(f, "utf-8"));
const uiEntries = uiFiles.map((f) => ({
  rel: path.relative(rootDir, f).replace(/\\/g, "/"),
  txt: fs.readFileSync(f, "utf-8"),
}));
const cssHasSelectDark = hasSelectDarkSchemeCss(cssTexts);

const errors = [];
const warnings = [];

warnings.push(...checkLowPerfCss(cssTexts, uiEntries.map((e) => e.txt)));

for (const { rel, txt } of uiEntries) {
  warnings.push(
    ...checkNonLinearMotion(rel, txt),
    ...checkResponsiveSplitLayout(rel, txt),
    ...checkModalPortal(rel, txt),
    ...checkHardcodedDarkClasses(rel, txt),
    ...checkRawSelectLegibility(rel, txt, cssHasSelectDark),
    ...checkNativeDialogsAndLocation(rel, txt),
    ...checkFileDropzoneHandlers(rel, txt),
  );
}

// Optional PWA Manifest & SW check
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

// Auto-SSO logout safety guard
const usesAutoSso = uiEntries.some(
  ({ txt }) => txt.includes("faserf_auto_sso_attempted_") || txt.includes("telegram_auto_sso"),
);
if (usesAutoSso) {
  for (const { rel, txt } of uiEntries) {
    if (!/handleLogout|onLogout/i.test(txt)) continue;
    if (/(?:location\.href\s*=\s*['"]\/login['"]|navigate\(\s*['"]\/login['"]\s*\))/.test(txt)) {
      warnings.push(
        `[auto-sso-logout] ${rel}: logout redirects to bare '/login' while Auto-SSO is active; use '/login?logout=1' to prevent instant re-login loops.`,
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

console.log(`✅ UX Compliance PASS (${uiEntries.length} UI file(s), ${warnings.length} warning(s)) in ${rootDir}`);
