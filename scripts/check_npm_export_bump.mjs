#!/usr/bin/env node
/**
 * Guard: fail PR CI when a frontend workspace's public exports change
 * without a corresponding version bump in its package.json.
 *
 * Usage:
 *   node scripts/check_npm_export_bump.mjs [--base origin/main]
 */

import { execFileSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const args = process.argv.slice(2);
const baseIdx = args.indexOf("--base");
const baseRef = baseIdx >= 0 && args[baseIdx + 1] ? args[baseIdx + 1] : "origin/main";

const ROOT = process.cwd();
const FT_DIR = path.join(ROOT, "frontend-template");
const ROOT_PKG = path.join(FT_DIR, "package.json");

function git(cmdArgs) {
  return execFileSync("git", cmdArgs, {
    cwd: ROOT,
    encoding: "utf-8",
    stdio: ["ignore", "pipe", "pipe"],
  }).trim();
}

function readJson(filePath) {
  return JSON.parse(fs.readFileSync(filePath, "utf-8"));
}

function readBaseVersion(relPkgPath, ref) {
  try {
    const raw = git(["show", `${ref}:${relPkgPath}`]);
    return JSON.parse(raw).version || "";
  } catch {
    return "";
  }
}

function gitDiff(extraArgs, effectiveBase, pathspec) {
  try {
    return git(["diff", ...extraArgs, `${effectiveBase}...HEAD`, "--", pathspec]);
  } catch {
    return git(["diff", ...extraArgs, effectiveBase, "HEAD", "--", pathspec]);
  }
}

function isVersionOnlyTokenHeaderSync(relFile, effectiveBase) {
  if (!relFile.endsWith("/src/tokens.generated.ts")) return false;
  let patch = "";
  try {
    patch = gitDiff(["-U0"], effectiveBase, relFile);
  } catch {
    return false;
  }
  const removed = [];
  const added = [];
  for (const line of patch.split("\n")) {
    if (line.startsWith("---") || line.startsWith("+++") || line.startsWith("@@") || line.startsWith("diff ") || line.startsWith("index ")) {
      continue;
    }
    if (line.startsWith("-")) removed.push(line.slice(1).replace(/\d+\.\d+\.\d+/g, "<VER>"));
    else if (line.startsWith("+")) added.push(line.slice(1).replace(/\d+\.\d+\.\d+/g, "<VER>"));
  }
  return removed.length > 0 && removed.length === added.length && removed.every((val, i) => val === added[i]);
}

function main() {
  if (!fs.existsSync(ROOT_PKG)) {
    console.log("check_npm_export_bump: no frontend-template/package.json; skipping.");
    return;
  }

  let effectiveBase = baseRef;
  try {
    git(["rev-parse", "--verify", effectiveBase]);
  } catch {
    try {
      effectiveBase = "HEAD~1";
      git(["rev-parse", "--verify", effectiveBase]);
    } catch {
      console.log("check_npm_export_bump: no base ref available; skipping.");
      return;
    }
  }

  let diffOutput = "";
  try {
    diffOutput = git(["diff", "--name-only", `${effectiveBase}...HEAD`, "--", "frontend-template/"]);
  } catch {
    diffOutput = git(["diff", "--name-only", effectiveBase, "HEAD", "--", "frontend-template/"]);
  }

  const changed = diffOutput ? diffOutput.split("\n").map((s) => s.trim()).filter(Boolean) : [];
  if (changed.length === 0) {
    console.log("check_npm_export_bump: no frontend-template changes.");
    return;
  }

  const workspaces = readJson(ROOT_PKG).workspaces || [];
  const errors = [];

  for (const ws of workspaces) {
    const wsPrefix = `frontend-template/${ws}/`;
    const wsChanged = changed.filter((f) => f.startsWith(wsPrefix));
    if (wsChanged.length === 0) continue;

    const exportChanged = wsChanged.some((f) => {
      const rel = f.slice(wsPrefix.length);
      if (rel.startsWith("dist/") || rel.startsWith("tests/") || rel.includes(".test.") || rel.endsWith(".md")) {
        return false;
      }
      if (isVersionOnlyTokenHeaderSync(f, effectiveBase)) {
        return false;
      }
      return (
        /(^|\/)index\.(ts|tsx|js|mjs)$/.test(rel) ||
        /^src\/.*\.(ts|tsx)$/.test(rel)
      );
    });
    if (!exportChanged) continue;

    const relPkg = `${wsPrefix}package.json`;
    const absPkg = path.join(ROOT, relPkg);
    if (!fs.existsSync(absPkg)) continue;

    const pkg = readJson(absPkg);
    const curVer = pkg.version || "";
    const oldVer = readBaseVersion(relPkg, effectiveBase);

    if (oldVer && curVer === oldVer) {
      errors.push(
        `Workspace ${pkg.name || ws} (${relPkg}) changed source/export files without bumping version (still ${curVer}). Bump e.g. patch/minor before merging.`
      );
    }
  }

  if (errors.length > 0) {
    console.error("check_npm_export_bump FAILED:");
    for (const err of errors) {
      console.error(`  - ${err}`);
    }
    process.exit(1);
  }

  console.log("check_npm_export_bump: PASS");
}

main();
