import { defineConfig } from "vite";
import { resolve } from "node:path";

export default defineConfig({
  build: {
    emptyOutDir: false,
    lib: {
      entry: resolve(__dirname, "src/bundle.ts"),
      formats: ["es"],
      fileName: () => "ui-core.js",
    },
    cssFileName: "ui-core",
    rollupOptions: {
      output: {
        assetFileNames: (assetInfo) =>
          assetInfo.name?.endsWith(".css") ? "ui-core.css" : "assets/[name]-[hash][extname]",
      },
    },
  },
});
