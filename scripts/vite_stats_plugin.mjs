import { spawnSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const PLUGIN_DIR = path.dirname(fileURLToPath(import.meta.url));

/**
 * Create a unified v2 placeholder JSON file when Python or collect_stats.py
 * is unavailable (e.g., frontend-only containers or Vitest cold runs).
 *
 * @param {string} outPath
 * @param {string} [version="0.0.0-dev"]
 * @returns {object}
 */
export function ensureStatsPlaceholder(outPath, version = "0.0.0-dev") {
  const placeholder = {
    repo: path.basename(process.cwd()),
    version,
    commit_id: "unknown",
    commit_count: 0,
    generated_at: new Date().toISOString(),
    addons_count: 0,
    code: {
      by_group: {},
      backend: { files: 0, lines: 0, subareas: {} },
      frontend: { files: 0, lines: 0, subareas: {} },
      other: { files: 0, lines: 0, subareas: {} },
      total: { files: 0, lines: 0 },
    },
    tests: {
      files: 0,
      cases: 0,
      backend: { files: 0, tests: 0, cases: 0 },
      frontend: { files: 0, tests: 0, cases: 0 },
      total: { files: 0, tests: 0, cases: 0 },
    },
  };
  if (!fs.existsSync(outPath)) {
    fs.mkdirSync(path.dirname(outPath), { recursive: true });
    fs.writeFileSync(outPath, `${JSON.stringify(placeholder, null, 2)}\n`, "utf-8");
  }
  return placeholder;
}

/**
 * Resolve version string from VERSION file if present.
 *
 * @param {string} repoRoot
 * @returns {string}
 */
function readRepoVersion(repoRoot) {
  const versionPath = path.join(repoRoot, "VERSION");
  if (!fs.existsSync(versionPath)) return "0.0.0-dev";
  try {
    return fs.readFileSync(versionPath, "utf-8").trim() || "0.0.0-dev";
  } catch {
    return "0.0.0-dev";
  }
}

/**
 * Vite plugin running repo-template/scripts/collect_stats.py on buildStart,
 * with graceful fallback to a valid v2 placeholder JSON.
 *
 * @param {object} [options]
 * @param {string} [options.repoRoot]
 * @param {string} [options.outPath]
 * @param {string} [options.scriptPath]
 * @param {string} [options.version]
 * @param {string[]} [options.extraArgs]
 * @param {boolean} [options.silent]
 * @returns {{ name: string, buildStart: () => void }}
 */
export function projectStatsPlugin(options = {}) {
  const repoRoot = options.repoRoot
    ? path.resolve(options.repoRoot)
    : process.cwd();
  const outPath = options.outPath
    ? path.resolve(options.outPath)
    : path.join(repoRoot, "frontend", "src", "assets", "project_stats.json");
  const scriptPath = options.scriptPath
    ? path.resolve(options.scriptPath)
    : path.join(PLUGIN_DIR, "collect_stats.py");
  const version = options.version || readRepoVersion(repoRoot);
  const extraArgs = Array.isArray(options.extraArgs) ? options.extraArgs : [];
  const log = options.silent ? () => {} : (msg) => console.warn(msg);

  return {
    name: "faserf-project-stats",
    buildStart() {
      if (!fs.existsSync(scriptPath)) {
        ensureStatsPlaceholder(outPath, version);
        log(`[faserf-stats] Collector not found at ${scriptPath}; ensured placeholder.`);
        return;
      }

      const args = [
        scriptPath,
        "--repo-root",
        repoRoot,
        "--json",
        "--out",
        outPath,
        ...extraArgs,
      ];
      const candidates =
        process.platform === "win32" ? ["python", "python3"] : ["python3", "python"];

      for (const bin of candidates) {
        const res = spawnSync(bin, args, {
          stdio: ["ignore", "pipe", "pipe"],
          encoding: "utf-8",
        });
        if (res.error && res.error.code === "ENOENT") continue;
        if (res.status === 0) return;
        const detail = res.stderr?.trim() || res.error?.message || `exit ${res.status}`;
        log(`[faserf-stats] Collector failed (${detail}); ensured placeholder.`);
        ensureStatsPlaceholder(outPath, version);
        return;
      }

      log("[faserf-stats] Python not found; ensured placeholder project_stats.json.");
      ensureStatsPlaceholder(outPath, version);
    },
  };
}

/**
 * Helper for Vitest globalSetup/setupFiles to guarantee stats JSON exists.
 *
 * @param {string} outPath
 * @param {string} [version]
 * @returns {() => void}
 */
export function createStatsVitestSetup(outPath, version) {
  return () => {
    const resolved = path.resolve(outPath);
    const repoRoot = process.cwd();
    ensureStatsPlaceholder(resolved, version || readRepoVersion(repoRoot));
  };
}

export default projectStatsPlugin;
