import { defineConfig } from "vitest/config";

export default defineConfig({
  resolve: {
    extensions: [".mts", ".ts", ".mjs", ".js", ".json"],
  },
  test: {
    environment: "node",
  },
});
