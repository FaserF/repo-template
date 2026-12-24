import { defineConfig } from "vitest/config";
import { resolve } from "node:path";

export default defineConfig({
  resolve: {
    extensions: [".mts", ".ts", ".tsx", ".mjs", ".js", ".json"],
    alias: {
      "@faserf/ui-core/pure": resolve(__dirname, "ui-core/src/pure.ts"),
      "@faserf/ui-core/theme": resolve(__dirname, "ui-core/src/theme.ts"),
      "@faserf/ui-core": resolve(__dirname, "ui-core/src/index.ts"),
      "@faserf/pwa-core": resolve(__dirname, "pwa-core/src/index.ts"),
    },
  },
  test: {
    environment: "happy-dom",
    exclude: ["**/node_modules/**", "**/dist/**", "shared-tokens/tokens.test.ts", "scaffold/**"],
  },
});
