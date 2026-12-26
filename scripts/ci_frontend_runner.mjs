#!/usr/bin/env node
/** Multi-path frontend tiered validation helper extracted from reusable-ci-core.yml. */

import { execFileSync, execSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const dirs = JSON.parse(process.env.FRONTEND_DIRS || "[]");
const tier = process.env.TIER || "normal";
const uxCheck = process.env.UX_CHECK === "true";
const pwaCheck = process.env.PWA_CHECK === "true";
const uxScript = process.env.UX_SCRIPT || "scripts/test_ux_compliance.mjs";
const contractScript = process.env.CONTRACT_SCRIPT || "scripts/validate_ui_contract.mjs";
const tokensScript = process.env.TOKENS_SCRIPT || "scripts/check_css_tokens.mjs";
const e2eScript = process.env.E2E_SCRIPT || "scripts/test_ui_e2e.mjs";
const runE2e = process.env.RUN_UI_E2E === "true";

function discoverLocalFaserfWorkspaces(repoRoot = process.cwd()) {
  const ftDir = path.join(repoRoot, "frontend-template");
  const map = new Map();
  if (!fs.existsSync(ftDir)) return map;
  for (const name of fs.readdirSync(ftDir)) {
    const pkgFile = path.join(ftDir, name, "package.json");
    if (!fs.existsSync(pkgFile)) continue;
    try {
      const meta = JSON.parse(fs.readFileSync(pkgFile, "utf8"));
      if (meta?.name?.startsWith("@faserf/")) {
        map.set(meta.name, path.join(ftDir, name));
      }
    } catch {
      // Ignore unreadable workspace metadata
    }
  }
  return map;
}

function tryInstallWithLocalFaserfWorkspaces(entryDir, opts) {
  const localMap = discoverLocalFaserfWorkspaces();
  if (localMap.size === 0) return false;
  const pkgPath = path.join(entryDir, "package.json");
  if (!fs.existsSync(pkgPath)) return false;
  const raw = fs.readFileSync(pkgPath, "utf8");
  const pkg = JSON.parse(raw);
  let replaced = 0;
  for (const section of ["dependencies", "devDependencies", "peerDependencies", "optionalDependencies"]) {
    const deps = pkg[section];
    if (!deps || typeof deps !== "object") continue;
    for (const [depName, depVer] of Object.entries(deps)) {
      const localDir = localMap.get(depName);
      if (!localDir || typeof depVer !== "string" || depVer.startsWith("file:")) continue;
      deps[depName] = `file:${path.relative(entryDir, localDir).replaceAll("\\", "/")}`;
      replaced += 1;
    }
  }
  if (replaced === 0) return false;
  console.log(`::notice::Retrying ${entryDir} with ${replaced} local @faserf/* workspace link(s)`);
  fs.writeFileSync(pkgPath, JSON.stringify(pkg, null, 2) + "\n", "utf8");
  try {
    execSync("npm install --no-package-lock --legacy-peer-deps", opts);
    return true;
  } finally {
    fs.writeFileSync(pkgPath, raw, "utf8");
  }
}

for (const entry of dirs) {
  console.log(`\n=== Frontend: ${entry.dir} (mode=${entry.mode}, tier=${tier}) ===`);
  const env = {
    ...process.env,
    PATH: [
      path.resolve(entry.dir, "node_modules/.bin"),
      process.env.PATH,
      path.resolve(entry.dir, "node_modules/@faserf/toolchain/node_modules/.bin"),
    ]
      .filter(Boolean)
      .join(path.delimiter),
  };
  const opts = { cwd: entry.dir, stdio: "inherit", env };
  const installCmd = fs.existsSync(path.join(entry.dir, "package-lock.json"))
    ? "npm ci || npm ci --legacy-peer-deps || npm install --legacy-peer-deps"
    : "npm install --legacy-peer-deps";
  try {
    execSync(installCmd, opts);
  } catch (err) {
    if (!tryInstallWithLocalFaserfWorkspaces(entry.dir, opts)) {
      throw err;
    }
  }
  if (entry.has_typecheck) {
    execSync("npm run typecheck --if-present && npm run type-check --if-present", opts);
  }
  if (entry.has_lint) {
    execSync("npm run lint --if-present", opts);
  }
  if (tier !== "short") {
    const pkgScripts =
      JSON.parse(fs.readFileSync(path.join(entry.dir, "package.json"), "utf8")).scripts || {};
    if (entry.mode === "pages" && pkgScripts.ingest) execSync("npm run ingest", opts);
    if (pkgScripts["build:release"]) execSync("npm run build:release", opts);
    else if (pkgScripts.build) execSync("npm run build", opts);
    if (entry.has_test) execSync("npm test --if-present", opts);
  }
}

if (tier !== "short" && fs.existsSync(contractScript)) {
  for (const entry of dirs) {
    const dist = path.join(entry.dir, "dist");
    if (!fs.existsSync(path.join(dist, "index.html"))) continue;
    const args = [contractScript, "--dist", dist, "--mode", entry.mode || "web-spa"];
    if (entry.mode === "astro" || entry.mode === "pages") {
      const html = fs.readFileSync(path.join(dist, "index.html"), "utf8");
      const baseMatch = html.match(/(?:href|src)="(\/[^"']+)\/_astro\//);
      if (baseMatch) args.push("--base", baseMatch[1]);
      args.push("--all-pages", "--check-assets");
    }
    execFileSync("node", args, { stdio: "inherit", env: process.env });
  }
}

if (tier !== "short" && fs.existsSync(tokensScript)) {
  const absTokensScript = path.resolve(tokensScript);
  for (const entry of dirs) {
    const srcDir = path.join(entry.dir, "src");
    if (!fs.existsSync(srcDir)) continue;
    execFileSync("node", [absTokensScript, "src"], { cwd: entry.dir, stdio: "inherit" });
  }
}

if (tier !== "short" && uxCheck && fs.existsSync(uxScript)) {
  const args = [uxScript, "--dir", ".", "--strict"];
  const hasNonPanel = dirs.some((e) => e.mode !== "ha-panel");
  if (pwaCheck && hasNonPanel) args.push("--check-pwa");
  execFileSync("node", args, { stdio: "inherit" });
}

const skipStaticE2e =
  process.env.CONTAINER_E2E === "true" || process.env.STATIC_E2E === "false";
if (runE2e && tier !== "short" && fs.existsSync(e2eScript)) {
  if (skipStaticE2e) {
    console.log("::notice::Skipping static test_ui_e2e.mjs --dist (CONTAINER_E2E=true or STATIC_E2E=false).");
  } else {
    const e2eEnv = { ...process.env };
    let hasPw = false;
    try {
      execFileSync("node", ["-e", "require.resolve('playwright')"], { stdio: "ignore" });
      hasPw = true;
    } catch {
      hasPw = false;
    }
    if (!hasPw) {
      const pwDir = "/tmp/faserf-pw-e2e";
      fs.mkdirSync(pwDir, { recursive: true });
      execSync("npm init -y && npm install --no-save playwright @axe-core/playwright", { cwd: pwDir, stdio: "inherit" });
      execSync("npx playwright install --with-deps chromium", { cwd: pwDir, stdio: "inherit" });
      e2eEnv.NODE_PATH = [path.join(pwDir, "node_modules"), process.env.NODE_PATH].filter(Boolean).join(path.delimiter);
    }
    for (const entry of dirs) {
      const dist = path.join(entry.dir, "dist");
      if (!fs.existsSync(path.join(dist, "index.html"))) continue;
      const args = [e2eScript, "--dist", dist, "--mode", entry.mode || "web-spa"];
      const html = fs.readFileSync(path.join(dist, "index.html"), "utf8");
      const baseMatch = html.match(/(?:href|src)="(\/[^"']+)\/_astro\//);
      if (baseMatch) args.push("--base", baseMatch[1]);
      if (tier !== "full") args.push("--smoke", "--skip-axe");
      if (entry.mode === "ha-panel") args.push("--ha-mock");
      else if (pwaCheck) args.push("--check-pwa");
      execFileSync("node", args, { stdio: "inherit", env: e2eEnv });
    }
  }
}
