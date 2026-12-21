import { defineHaPanelConfig, type HaPanelConfigOptions } from "./ha-panel.js";
import type { UserConfig } from "vite";

export interface HaDashboardConfigOptions
  extends Omit<HaPanelConfigOptions, "kind" | "repoMeta"> {
  /** Optional custom entry (defaults to `dashboard/src/index.ts`). */
  entry?: string;
}

/**
 * Vite preset for Home Assistant Lovelace custom dashboard card bundles.
 * Emits ES module + `.gz`/`.br` sidecars into `../custom_components/<domain>/static/dashboard`.
 */
export function defineHaDashboardConfig(options: HaDashboardConfigOptions): UserConfig {
  return defineHaPanelConfig({
    ...options,
    kind: "dashboard",
    repoMeta: false,
  });
}
