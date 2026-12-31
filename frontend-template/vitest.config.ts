import { defineConfig } from "vitest/config";
import { resolve } from "node:path";

export default defineConfig({
  resolve: {
    extensions: [".mts", ".ts", ".tsx", ".mjs", ".js", ".json"],
    alias: {
      "@faserf/ui-core/pure": resolve(__dirname, "ui-core/src/pure.ts"),
      "@faserf/ui-core/theme": resolve(__dirname, "ui-core/src/theme.ts"),
      "@faserf/ui-core/format": resolve(__dirname, "ui-core/src/format.ts"),
      "@faserf/ui-core/view-state": resolve(__dirname, "ui-core/src/view-state.ts"),
      "@faserf/ui-core/logger": resolve(__dirname, "ui-core/src/logger.ts"),
      "@faserf/ui-core/motion": resolve(__dirname, "ui-core/src/motion.ts"),
      "@faserf/ui-core/motion-qol": resolve(__dirname, "ui-core/src/motion-qol.ts"),
      "@faserf/ui-core/media-connector": resolve(__dirname, "ui-core/src/media-connector.ts"),
      "@faserf/ui-core/config-backup": resolve(__dirname, "ui-core/src/config-backup.ts"),
      "@faserf/ui-core": resolve(__dirname, "ui-core/src/index.ts"),
      "@faserf/pwa-core": resolve(__dirname, "pwa-core/src/index.ts"),
    },
  },
  test: {
    environment: "happy-dom",
    exclude: ["**/node_modules/**", "**/dist/**", "shared-tokens/tokens.test.ts", "scaffold/**"],
  },
});
