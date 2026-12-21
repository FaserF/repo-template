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

for (const entry of dirs) {
  console.log(`\n=== Frontend: ${entry.dir} (mode=${entry.mode}, tier=${tier}) ===`);
  const opts = { cwd: entry.dir, stdio: "inherit" };
  execSync(
    fs.existsSync(path.join(entry.dir, "package-lock.json"))
      ? "npm ci || npm install"
      : "npm install",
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
    if (entry.mode !== "astro" && entry.mode !== "pages") continue;
    const dist = path.join(entry.dir, "dist");
    if (!fs.existsSync(dist)) continue;
    execFileSync(
      "node",
      [contractScript, "--dist", dist, "--mode", entry.mode, "--all-pages", "--check-assets"],
      { stdio: "inherit" },
    );
  }
}

if (tier !== "short" && uxCheck && fs.existsSync(uxScript)) {
  const args = [uxScript, "--dir", "."];
  if (tier === "full" && pwaCheck) args.push("--check-pwa");
  execFileSync("node", args, { stdio: "inherit" });
}
