#!/usr/bin/env node
/**
 * Validate that every installed @faserf/* package's @faserf/* peerDependencies
 * are explicitly declared in the consumer's package.json, preventing Docker/CI
 * Rolldown unresolved-import failures when --legacy-peer-deps is used.
 *
 * Usage:
 *   node scripts/check_frontend_peer_deps.mjs --dir frontend
 *   node scripts/check_frontend_peer_deps.mjs --dir frontend --check-fallback-script scripts/install_frontend_with_fallback.sh
 */

import fs from "node:fs";
import path from "node:path";

const REQUIRED_FALLBACK_PACKAGES = [
  "shared-tokens",
  "update-client",
  "ui-core",
  "pwa-core",
  "addon-ui",
  "toolchain",
];

function getArg(args, flag, def) {
  const idx = args.indexOf(flag);
  return idx >= 0 && args[idx + 1] ? args[idx + 1] : def;
}

function main() {
  const args = process.argv.slice(2);
  const dir = path.resolve(getArg(args, "--dir", "."));
  const fallbackScriptArg = getArg(args, "--check-fallback-script", "");
  const pkgPath = path.join(dir, "package.json");

  if (!fs.existsSync(pkgPath)) {
    console.error(`❌ package.json not found in ${dir}`);
    process.exit(1);
  }

  const pkg = JSON.parse(fs.readFileSync(pkgPath, "utf8"));
  const declared = new Set([
    ...Object.keys(pkg.dependencies || {}),
    ...Object.keys(pkg.devDependencies || {}),
  ]);

  const errors = [];
  const faserfModulesDir = path.join(dir, "node_modules", "@faserf");

  if (fs.existsSync(faserfModulesDir)) {
    for (const entry of fs.readdirSync(faserfModulesDir, { withFileTypes: true })) {
      if (!entry.isDirectory() && !entry.isSymbolicLink()) continue;
      const modPkgPath = path.join(faserfModulesDir, entry.name, "package.json");
      if (!fs.existsSync(modPkgPath)) continue;
      const modPkg = JSON.parse(fs.readFileSync(modPkgPath, "utf8"));
      const peers = modPkg.peerDependencies || {};
      const peersMeta = modPkg.peerDependenciesMeta || {};
      for (const [peerName, peerRange] of Object.entries(peers)) {
        if (!peerName.startsWith("@faserf/")) continue;
        if (peersMeta[peerName] && peersMeta[peerName].optional === true) continue;
        if (!declared.has(peerName)) {
          errors.push(
            `Missing peer dependency "${peerName}": "${peerRange}" required by ${modPkg.name}@${modPkg.version} (add it to dependencies/devDependencies in ${path.relative(process.cwd(), pkgPath)})`
          );
        }
      }
    }
  } else {
    console.log(`ℹ️  No node_modules/@faserf directory found in ${dir}; skipping installed peer check.`);
  }

  if (fallbackScriptArg) {
    const scriptPath = path.resolve(fallbackScriptArg);
    if (!fs.existsSync(scriptPath)) {
      errors.push(`Fallback script not found: ${fallbackScriptArg}`);
    } else {
      const scriptText = fs.readFileSync(scriptPath, "utf8");
      for (const ws of REQUIRED_FALLBACK_PACKAGES) {
        if (!scriptText.includes(ws)) {
          errors.push(`Fallback script ${fallbackScriptArg} does not reference workspace "${ws}"`);
        }
      }
    }
  }

  if (errors.length > 0) {
    console.error(`❌ Frontend @faserf peer dependency check FAILED (${errors.length} issue(s)):`);
    for (const e of errors) console.error(`  - ${e}`);
    process.exit(1);
  }

  console.log(`✅ Frontend @faserf peer dependency check passed for ${dir}.`);
}

main();
