import { readdirSync, readFileSync, statSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";

const distDir = resolve(process.argv[2] || "dist");

function walk(dir) {
  for (const entry of readdirSync(dir, { withFileTypes: true })) {
    const full = join(dir, entry.name);
    if (entry.isDirectory()) walk(full);
    else if (entry.name.endsWith(".js") || entry.name.endsWith(".d.ts")) {
      const src = readFileSync(full, "utf-8");
      const out = src.replace(/(from\s+["'])(\.\.?\/[^"']+?)(["'])/g, (m, pre, spec, post) => {
        if (spec.endsWith(".js") || spec.endsWith(".json") || spec.endsWith(".css")) return m;
        const target = resolve(dirname(full), spec);
        try {
          if (statSync(`${target}.js`).isFile() || statSync(`${target}.d.ts`).isFile()) {
            return `${pre}${spec}.js${post}`;
          }
        } catch {}
        try {
          if (statSync(target).isDirectory()) {
            return `${pre}${spec}/index.js${post}`;
          }
        } catch {}
        return m;
      });
      if (out !== src) writeFileSync(full, out, "utf-8");
    }
  }
}

walk(distDir);
