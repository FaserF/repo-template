#!/usr/bin/env node
/**
 * Validate CSS/Astro/TS/TSX/JSX files against canonical @faserf/tokens definitions.
 * Fails on:
 *  1. Undefined --faserf-* custom property references (var(--faserf-...))
 *  2. Unlayered overrides targeting shared chrome (.faserf-navbar*, .faserf-bottom-dock*, .faserf-banner*)
 */

import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const SCRIPT_DIR = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_TOKENS_DIRS = [
  path.resolve(process.cwd(), "node_modules/@faserf/tokens"),
  path.resolve(process.cwd(), "frontend-template/shared-tokens"),
  path.resolve(SCRIPT_DIR, "../frontend-template/shared-tokens"),
];

const CHROME_SELECTOR_RE = /^\s*(?:\.faserf-(?:navbar|bottom-dock|banner)[a-z0-9_-]*)/i;
const VAR_REF_RE = /var\(\s*(--faserf-[a-z0-9-]+)(?![a-z0-9_-]|\$\{)/gi;
const VAR_DEF_RE = /(--faserf-[a-z0-9-]+)\s*:/gi;
const SCAN_EXTS = [".css", ".astro", ".tsx", ".jsx", ".ts"];

function stripCommentsPreserveLines(text) {
  return text
    .replace(/\/\*[\s\S]*?\*\//g, (m) => m.replace(/[^\n]/g, " "))
    .replace(/<!--[\s\S]*?-->/g, (m) => m.replace(/[^\n]/g, " "))
    .replace(/(^|[^:\\])\/\/[^\r\n]*/g, "$1");
}

function loadDefinedTokens(tokensDir) {
  const defined = new Set();
  for (const name of ["faserf-tokens.css", "faserf-themes.css"]) {
    const p = path.join(tokensDir, name);
    if (!fs.existsSync(p)) continue;
    const text = fs.readFileSync(p, "utf8");
    for (const m of text.matchAll(VAR_DEF_RE)) {
      defined.add(m[1]);
    }
  }
  return defined;
}

function collectFiles(dir, exts, out = []) {
  if (!fs.existsSync(dir)) return out;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    if (entry.name === "node_modules" || entry.name === "dist" || entry.name === ".git") continue;
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) collectFiles(full, exts, out);
    else if (exts.some((e) => entry.name.endsWith(e)) && !entry.name.endsWith(".d.ts")) out.push(full);
  }
  return out;
}

function findIssues(filePath, defined, checkUnlayeredChrome) {
  const issues = [];
  const text = stripCommentsPreserveLines(fs.readFileSync(filePath, "utf8"));
  const lines = text.split(/\r?\n/);

  let braceDepth = 0;
  let layerOpenDepths = [];
  let seenNonImportRule = false;
  let nonImportLine = 0;

  lines.forEach((line, idx) => {
    const trimmed = line.trim();
    if (!trimmed) return;

    if (filePath.endsWith(".css")) {
      const isImport = /^@import\b/i.test(trimmed);
      const isCharsetOrEmptyLayer = /^@charset\b/i.test(trimmed) || /^@layer\s+[a-z0-9_.,\s-]+;\s*$/i.test(trimmed);
      if (isImport && seenNonImportRule) {
        issues.push(
          `${filePath}:${idx + 1} @import must precede all other CSS statements (first non-import statement was on line ${nonImportLine})`
        );
      } else if (!isImport && !isCharsetOrEmptyLayer && !seenNonImportRule && /^@(?:source|variant|theme|config|utility|plugin|apply|layer)\b|^[.#a-z[:]/i.test(trimmed)) {
        seenNonImportRule = true;
        nonImportLine = idx + 1;
      }
    }

    for (const m of line.matchAll(VAR_REF_RE)) {
      const token = m[1];
      const after = line.slice(m.index + m[0].length);
      if (token.endsWith("-") || after.startsWith("${")) continue;
      if (!defined.has(token)) {
        issues.push(`${filePath}:${idx + 1} undefined token "${token}"`);
      }
    }

    if (checkUnlayeredChrome && filePath.endsWith(".css")) {
      if (/@layer\s+[a-z0-9_.-]+\s*\{/i.test(line)) {
        layerOpenDepths.push(braceDepth);
      }
      if (layerOpenDepths.length === 0 && CHROME_SELECTOR_RE.test(line)) {
        issues.push(`${filePath}:${idx + 1} unlayered override of shared chrome selector "${trimmed}"`);
      }
      for (const ch of line) {
        if (ch === "{") braceDepth += 1;
        else if (ch === "}") {
          braceDepth = Math.max(0, braceDepth - 1);
          while (layerOpenDepths.length > 0 && braceDepth <= layerOpenDepths[layerOpenDepths.length - 1]) {
            layerOpenDepths.pop();
          }
        }
      }
    }
  });

  return issues;
}

function checkKotlinDrift() {
  return import("./tokens/json.mjs").then(({ buildTokenOutputs, loadTokenSource, ROOT }) => {
    const outputs = buildTokenOutputs(loadTokenSource());
    const drifted = [];
    for (const [filePath, expected] of outputs) {
      const normalized = expected.replace(/\r\n/g, "\n");
      const actual = fs.existsSync(filePath) ? fs.readFileSync(filePath, "utf8").replace(/\r\n/g, "\n") : null;
      if (actual !== normalized) drifted.push(path.relative(ROOT, filePath));
    }
    return drifted;
  });
}

function findTokensDir(startDir) {
  let cur = path.resolve(startDir);
  if (fs.existsSync(cur) && fs.statSync(cur).isFile()) cur = path.dirname(cur);
  while (true) {
    const candidate = path.join(cur, "node_modules/@faserf/tokens");
    if (fs.existsSync(path.join(candidate, "faserf-tokens.css"))) return candidate;
    const parent = path.dirname(cur);
    if (parent === cur) break;
    cur = parent;
  }
  return DEFAULT_TOKENS_DIRS.find((d) => fs.existsSync(path.join(d, "faserf-tokens.css"))) || null;
}

async function main() {
  const rawArgs = process.argv.slice(2);
  const withKotlin = rawArgs.includes("--with-kotlin");
  const args = rawArgs.filter((a) => a !== "--with-kotlin");
  if (withKotlin) {
    const drifted = await checkKotlinDrift();
    if (drifted.length > 0) {
      console.error(`Token drift detected (${drifted.length} file(s)):\n  - ${drifted.join("\n  - ")}`);
      console.error("Run: node scripts/generate_tokens.mjs");
      process.exit(1);
    }
    if (args.length === 0) {
      console.log("Design token SSoT + Kotlin drift check passed.");
      return;
    }
  }
  const targets = args.length > 0 ? args : ["src/styles", "src/pages", "src/layouts"];
  const tokenCache = new Map();
  const resolveDefined = (startDir) => {
    const tokensDir = findTokensDir(startDir);
    if (!tokensDir) {
      console.error("Could not locate @faserf/tokens directory.");
      process.exit(1);
    }
    if (!tokenCache.has(tokensDir)) {
      const defs = loadDefinedTokens(tokensDir);
      if (defs.size === 0) {
        console.error(`No --faserf-* tokens loaded from ${tokensDir}`);
        process.exit(1);
      }
      tokenCache.set(tokensDir, defs);
    }
    return tokenCache.get(tokensDir);
  };

  const allIssues = [];
  let maxTokens = 0;
  for (const t of targets) {
    const full = path.resolve(process.cwd(), t);
    const defined = resolveDefined(full);
    maxTokens = Math.max(maxTokens, defined.size);
    const files = fs.existsSync(full) && fs.statSync(full).isFile()
      ? [full]
      : collectFiles(full, SCAN_EXTS);
    for (const f of files) {
      allIssues.push(...findIssues(f, defined, !f.includes("astro-ui")));
    }
  }

  if (allIssues.length > 0) {
    console.error(`CSS token validation failed (${allIssues.length} issue(s)):`);
    for (const issue of allIssues) console.error(`  - ${issue}`);
    process.exit(1);
  }

  console.log(`CSS token validation passed (${maxTokens} canonical tokens checked).`);
}

main();
