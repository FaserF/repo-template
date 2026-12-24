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
  execSync(
    fs.existsSync(path.join(entry.dir, "package-lock.json"))
      ? "npm ci || npm ci --legacy-peer-deps || npm install --legacy-peer-deps"
      : "npm install --legacy-peer-deps",
    opts,
  );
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

if (tier !== "short" && fs.existsSync(tokensScript) && fs.existsSync("src/styles")) {
  execFileSync("node", [tokensScript, "src/styles"], { stdio: "inherit" });
}

if (tier !== "short" && uxCheck && fs.existsSync(uxScript)) {
  const args = [uxScript, "--dir", ".", "--strict"];
  if (tier === "full" && pwaCheck) args.push("--check-pwa");
  execFileSync("node", args, { stdio: "inherit" });
}

if (runE2e && tier !== "short" && fs.existsSync(e2eScript)) {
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
    execSync("npx playwright install chromium", { cwd: pwDir, stdio: "inherit" });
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
    execFileSync("node", args, { stdio: "inherit", env: e2eEnv });
  }
}
