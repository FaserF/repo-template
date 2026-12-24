import fs from "node:fs";
import path from "node:path";
import { defineConfig } from "astro/config";

const cfgPath = path.resolve(process.cwd(), "generated-website.json");
const cfg = fs.existsSync(cfgPath)
  ? JSON.parse(fs.readFileSync(cfgPath, "utf-8"))
  : { site: { url: "https://faserf.github.io", basePath: "/" } };

const astroUiDir = path.resolve(process.cwd(), "../frontend-template/astro-ui");
const tokensDir = path.resolve(process.cwd(), "../frontend-template/shared-tokens");

export default defineConfig({
  site: cfg.site?.url || "https://faserf.github.io",
  base: cfg.site?.basePath || "/",
  trailingSlash: "ignore",
  build: {
    format: "directory",
    inlineStylesheets: "always",
  },
  vite: {
    resolve: {
      alias: {
        "@faserf/astro-ui/styles.css": path.join(astroUiDir, "src/styles/astro-ui.css"),
        "@faserf/astro-ui/i18n": path.join(astroUiDir, "src/lib/i18n.ts"),
        "@faserf/astro-ui/icons": path.join(astroUiDir, "src/lib/icons.ts"),
        "@faserf/astro-ui/components": path.join(astroUiDir, "src/components"),
        "@faserf/astro-ui": astroUiDir,
        "@faserf/tokens/tokens.css": path.join(tokensDir, "faserf-tokens.css"),
        "@faserf/tokens/themes.css": path.join(tokensDir, "faserf-themes.css"),
        "@faserf/tokens/base.css": path.join(tokensDir, "faserf-base.css"),
        "@faserf/tokens/meta": path.join(tokensDir, "faserf-meta.json"),
        "@faserf/tokens": tokensDir,
      },
    },
  },
});
