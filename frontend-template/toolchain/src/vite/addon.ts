import tailwindcss from "@tailwindcss/vite";
import react from "@vitejs/plugin-react";
import type { PluginOption, UserConfig } from "vite";

export interface AddonConfigOptions {
  /** Output directory. Default: `dist`. */
  outDir?: string;
  /** Public base. Default: `./` (required behind HA Ingress). */
  base?: string;
  /** Path aliases (`resolve.alias`). */
  alias?: Record<string, string>;
  /** `manualChunks` vendor split (object map or function). Default: `{ "vendor-react": ["react", "react-dom"] }`. */
  manualChunks?: Record<string, string[]> | ((id: string) => string | undefined);
  /** Enable Tailwind v4 (`@tailwindcss/vite`). Default: `true`. */
  tailwind?: boolean;
  /** Emit sourcemaps. Default: `false`. */
  sourcemap?: boolean;
  /** Dev-server proxy (`server.proxy`), e.g. `{ "/api": "http://localhost:8099" }`. */
  proxy?: Record<string, string>;
  /** Additional Vite config merged shallowly on top (plugins are appended, e.g. VitePWA). */
  extra?: UserConfig;
}

function toManualChunksFn(
  chunks: Record<string, string[]> | ((id: string) => string | undefined),
): (id: string) => string | undefined {
  if (typeof chunks === "function") return chunks;
  const entries = Object.entries(chunks);
  return (id: string) => {
    for (const [name, pkgs] of entries) {
      if (pkgs.some((pkg) => id.includes(`/node_modules/${pkg}/`) || id.includes(`\\node_modules\\${pkg}\\`))) {
        return name;
      }
    }
    return undefined;
  };
}

/** Vite config for a React 19 + Tailwind v4 Home Assistant add-on / standalone web UI. */
export function defineAddonConfig(options: AddonConfigOptions = {}): UserConfig {
  const extra = options.extra ?? {};
  const plugins: PluginOption[] = [react()];
  if (options.tailwind ?? true) plugins.push(tailwindcss());
  if (extra.plugins) plugins.push(...extra.plugins);

  return {
    base: options.base ?? "./",
    ...extra,
    plugins,
    resolve: {
      ...extra.resolve,
      alias: { ...(options.alias ?? {}), ...((extra.resolve?.alias as Record<string, string>) ?? {}) },
    },
    server: {
      ...(options.proxy ? { proxy: options.proxy } : {}),
      ...extra.server,
    },
    build: {
      outDir: options.outDir ?? "dist",
      assetsDir: "assets",
      sourcemap: options.sourcemap ?? false,
      ...extra.build,
      rollupOptions: {
        ...extra.build?.rollupOptions,
        output: {
          manualChunks: toManualChunksFn(options.manualChunks ?? { "vendor-react": ["react", "react-dom"] }),
          ...(extra.build?.rollupOptions?.output as object | undefined),
        },
      },
    },
  };
}
