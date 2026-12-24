import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";

const distDir = path.resolve(process.cwd(), "dist");
if (!fs.existsSync(distDir)) {
  console.log("postbuild-search: dist/ missing, skipping Pagefind");
  process.exit(0);
}

const bin = path.resolve(process.cwd(), "node_modules/.bin/pagefind");
if (!fs.existsSync(bin)) {
  console.log("postbuild-search: pagefind binary not found, using generated docs-search.json fallback");
  process.exit(0);
}

const res = spawnSync(bin, ["--site", "dist"], { stdio: "inherit" });
if (res.status !== 0) {
  console.warn("postbuild-search: pagefind exited with non-zero status; docs-search.json remains available");
}
