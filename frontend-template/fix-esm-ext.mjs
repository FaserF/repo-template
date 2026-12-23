import { readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";

const distDir = resolve(process.argv[2] || "dist");

function addExt(full, spec) {
  if (spec.endsWith(".js") || spec.endsWith(".json") || spec.endsWith(".css")) return spec;
  const target = resolve(dirname(full), spec);
  try {
    if (statSync(`${target}.js`).isFile() || statSync(`${target}.d.ts`).isFile()) {
      return `${spec}.js`;
    }
  } catch {}
  try {
    if (statSync(target).isDirectory()) {
      return `${spec}/index.js`;
    }
  } catch {}
  return spec;
}

function walk(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) walk(full);
    else if (entry.name.endsWith(".js") || entry.name.endsWith(".d.ts")) {
      const src = readFileSync(full, "utf-8");
      const out = src
        .replace(/(from\s+["'])(\.\.?\/[^"']+?)(["'])/g, (m, pre, spec, post) => `${pre}${addExt(full, spec)}${post}`)
        .replace(/(import\s+["'])(\.\.?\/[^"']+?)(["'])/g, (m, pre, spec, post) => `${pre}${addExt(full, spec)}${post}`)
        .replace(/(import\s*\(\s*["'])(\.\.?\/[^"']+?)(["']\s*\))/g, (m, pre, spec, post) => `${pre}${addExt(full, spec)}${post}`);
      if (out !== src) writeFileSync(full, out, "utf-8");
    }
  }
}

walk(distDir);
