#!/usr/bin/env node
/**
 * Sync canonical logging & issue-reporter SharedSpecs from repo-template/shared/
 * into packages/faserf-agy-suite/scripts/vendor_shared/ for zero-dep standalone ZIPs.
 * Supports --check for CI drift gates.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const pkgRoot = path.resolve(__dirname, "..");
const repoRoot = path.resolve(pkgRoot, "..", "..");
const dstDir = path.join(__dirname, "vendor_shared");
const checkOnly = process.argv.includes("--check");

const FILES = [
  ["shared/agy/execution-modes.json", "execution-modes.json"],
  ["shared/logging/log-spec.json", "log-spec.json"],
  ["shared/issue-reporter/redactor-rules.json", "redactor-rules.json"],
  ["shared/issue-reporter/error-filters.json", "error-filters.json"],
  ["shared/issue-reporter/dedup-spec.json", "dedup-spec.json"],
  ["shared/issue-reporter/template-conventions.json", "template-conventions.json"],
  ["shared/issue-reporter/github_helpers.py", "github_helpers.py"],
  ["shared/issue-reporter/reporter_submit.py", "reporter_submit.py"],
  ["shared/issue-reporter/reporter.py", "reporter.py"],
];

let drifted = false;
for (const [srcRel, dstName] of FILES) {
  const srcPath = path.join(repoRoot, srcRel);
  const dstPath = path.join(dstDir, dstName);
  const srcContent = fs.readFileSync(srcPath, "utf8").replace(/\r\n/g, "\n");
  if (checkOnly) {
    const existing = fs.existsSync(dstPath) ? fs.readFileSync(dstPath, "utf8").replace(/\r\n/g, "\n") : "";
    if (existing !== srcContent) {
      console.error(`Drift in vendor_shared/${dstName} (source: ${srcRel})`);
      drifted = true;
    }
  } else {
    fs.mkdirSync(dstDir, { recursive: true });
    fs.writeFileSync(dstPath, srcContent, "utf8");
  }
}

if (checkOnly) {
  if (drifted) {
    console.error("Run: node packages/faserf-agy-suite/scripts/sync-shared-specs.mjs");
    process.exit(1);
  }
  console.log("vendor_shared specs are up to date.");
} else {
  console.log(`Synced ${FILES.length} SharedSpec files -> ${dstDir}`);
}
