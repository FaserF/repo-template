import { defineConfig } from "astro/config";

export default defineConfig({
  site: "https://faserf.github.io/repo-template",
  output: "static",
  build: {
    format: "file",
  },
  trailingSlash: "ignore",
  vite: {
    resolve: {
      preserveSymlinks: true,
    },
  },
});
