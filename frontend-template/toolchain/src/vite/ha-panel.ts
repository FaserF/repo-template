import { brotliCompressSync, constants as zlibConstants } from "node:zlib";
import type { Plugin, PluginOption, UserConfig } from "vite";
import { compression } from "vite-plugin-compression2";
import { lazyHaRepoMetaPlugin } from "./repo-meta.js";

export interface HaPanelConfigOptions {
  /** Integration domain, e.g. `grocery_hub` -> `../custom_components/grocery_hub/static/<kind>`. */
  domain: string;
  /** Output bundle file name. Default: `<domain-slug>-panel.js` (`<domain-slug>.js` for `kind: "dashboard"`). */
  fileName?: string;
  /** Library entry. Default: `panel/src/index.ts` (`dashboard/src/index.ts` for `kind: "dashboard"`). */
  entry?: string;
  /** Explicit output directory (overrides the `domain`/`kind` derived path). */
  outDir?: string;
  /** `panel` (sidebar panel, default) or `dashboard` (Lovelace card bundle). */
  kind?: "panel" | "dashboard";
  /** Inline `virtual:ha-repo-meta` via `@faserf/ha-ui/vite-repo-meta`. Default: `true` for panels. */
  repoMeta?: boolean;
  /** Fail the build when the Brotli size of the entry bundle exceeds this budget (KB). */
  sizeBudgetKb?: number;
  /** Build target. Default: `es2021`. */
  target?: string;
  /** Additional Vite config merged shallowly on top (plugins are appended). */
  extra?: UserConfig;
}

const COMPRESSED = [/\.(br|gz)$/];

/** gzip + Brotli sidecar files next to every emitted asset (served by HA's static path). */
export function haCompressionPlugins(): PluginOption[] {
  return [
    compression({ algorithms: ["gzip", "brotliCompress"], exclude: COMPRESSED }),
  ];
}

/** Rollup plugin enforcing a Brotli budget on the entry chunk. */
export function sizeBudgetPlugin(fileName: string, maxKb: number): Plugin {
  return {
    name: "faserf:size-budget",
    apply: "build",
    enforce: "post",
    generateBundle(_opts, bundle) {
      const chunk = bundle[fileName];
      if (!chunk) {
        this.warn(`size budget: entry ${fileName} not found in bundle`);
        return;
      }
      const source = chunk.type === "chunk" ? chunk.code : chunk.source;
      const brKb =
        brotliCompressSync(typeof source === "string" ? Buffer.from(source) : Buffer.from(source), {
          params: { [zlibConstants.BROTLI_PARAM_QUALITY]: 11 },
        }).length / 1024;
      const msg = `${fileName}: ${brKb.toFixed(2)} KB br (budget ${maxKb} KB)`;
      if (brKb > maxKb) this.error(`Bundle exceeds Brotli budget - ${msg}`);
      this.info(msg);
    },
  };
}

/**
 * Vite config for a Home Assistant integration frontend bundle (ES library build into
 * `custom_components/<domain>/static/<kind>` + gz/br sidecars + optional repo meta).
 */
export function defineHaPanelConfig(options: HaPanelConfigOptions): UserConfig {
  const kind = options.kind ?? "panel";
  const repoMeta = options.repoMeta ?? kind === "panel";
  const outDir = options.outDir ?? `../custom_components/${options.domain}/static/${kind}`;
  const entry = options.entry ?? `${kind}/src/index.ts`;
  const slug = options.domain.replace(/_/g, "-");
  const fileName = options.fileName ?? (kind === "panel" ? `${slug}-panel.js` : `${slug}.js`);
  const extra = options.extra ?? {};

  const plugins: PluginOption[] = [];
  if (repoMeta) plugins.push(lazyHaRepoMetaPlugin());
  plugins.push(...haCompressionPlugins());
  if (options.sizeBudgetKb) plugins.push(sizeBudgetPlugin(fileName, options.sizeBudgetKb));
  if (extra.plugins) plugins.push(...extra.plugins);

  const base: UserConfig = {
    ...(kind === "panel" ? { base: "./" } : {}),
    ...extra,
    build: {
      outDir,
      emptyOutDir: true,
      target: options.target ?? "es2021",
      ...extra.build,
      lib: {
        entry,
        formats: ["es"],
        fileName: () => fileName,
      },
      rollupOptions: {
        ...extra.build?.rollupOptions,
        output: {
          chunkFileNames: "chunks/[name]-[hash].js",
          ...(extra.build?.rollupOptions?.output as object | undefined),
        },
      },
    },
    plugins,
  };
  return base;
}

export interface HaPwaConfigOptions extends Omit<HaPanelConfigOptions, "kind"> {
  /** Public base URL serving the PWA assets (default: `/api/<domain>/static/pwa/`). */
  base?: string;
  /** Static public directory copied into `outDir` (default: `pwa/public`). */
  publicDir?: string;
}

/** Vite preset for a Home Assistant integration standalone PWA bundle. */
export function defineHaPwaConfig(options: HaPwaConfigOptions): UserConfig {
  const slug = options.domain.replace(/_/g, "-");
  return defineHaPanelConfig({
    ...options,
    kind: "panel",
    entry: options.entry ?? "pwa/src/main.ts",
    outDir: options.outDir ?? `../custom_components/${options.domain}/static/pwa`,
    fileName: options.fileName ?? `${slug}-pwa.js`,
    repoMeta: options.repoMeta ?? true,
    extra: {
      base: options.base ?? `/api/${options.domain}/static/pwa/`,
      publicDir: options.publicDir ?? "pwa/public",
      ...options.extra,
    },
  });
}
