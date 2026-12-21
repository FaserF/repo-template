import type { PluginOption } from "vite";
import type { ViteUserConfig } from "vitest/config";
import { lazyHaRepoMetaPlugin } from "./vite/repo-meta.js";

export interface FaserfVitestOptions {
  /** Test environment. Default: `happy-dom`. */
  environment?: "happy-dom" | "node" | "jsdom";
  /** Provide `virtual:ha-repo-meta` (lazy, needs `@faserf/ha-ui` only when imported). Default: `true`. */
  haRepoMeta?: boolean;
  /** Enable v8 coverage (text + lcov). Default: `false`. */
  coverage?: boolean;
  /** Extra plugins (e.g. `@vitejs/plugin-react`). */
  plugins?: PluginOption[];
  /** Extra `test` options merged on top. */
  test?: NonNullable<ViteUserConfig["test"]>;
}

/** Shared Vitest config: happy-dom + repo meta virtual module + optional v8 coverage. */
export function defineFaserfVitest(options: FaserfVitestOptions = {}): ViteUserConfig {
  const plugins: PluginOption[] = [];
  if (options.haRepoMeta ?? true) plugins.push(lazyHaRepoMetaPlugin());
  if (options.plugins) plugins.push(...options.plugins);
  return {
    plugins,
    test: {
      environment: options.environment ?? "happy-dom",
      exclude: ["**/node_modules/**", "**/dist/**"],
      ...(options.coverage
        ? { coverage: { provider: "v8", reporter: ["text", "lcov"], reportsDirectory: "coverage" } }
        : {}),
      ...options.test,
    },
  };
}
