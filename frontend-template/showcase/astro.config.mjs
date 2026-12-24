import { defineConfig } from "astro/config";

export default defineConfig({
  site: "https://faserf.github.io/repo-template",
  base: process.env.SHOWCASE_BASE || "/repo-template/demo",
  output: "static",
  build: {
    format: "directory",
  },
  trailingSlash: "ignore",
  vite: {
    resolve: {
      preserveSymlinks: true,
    },
  },
});
