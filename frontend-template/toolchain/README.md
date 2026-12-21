# @faserf/toolchain

Centralized JS/TS build, test, lint, and bundle-size toolchain for `@FaserF` repositories. Replaces duplicated `vite`, `vitest`, `typescript`, `lit`, `happy-dom`, `vite-plugin-compression2`, `eslint`, `prettier`, `@vitejs/plugin-react`, `tailwindcss`, and `scripts/check-size.mjs` across child repos.

## Registry Setup

Add `.npmrc` to your frontend directory:

```ini
@faserf:registry=https://npm.pkg.github.com
```

## Installation

For a Home Assistant integration panel:

```json
{
  "dependencies": {
    "@faserf/ha-ui": "^6.0.0"
  },
  "devDependencies": {
    "@faserf/toolchain": "^6.0.0"
  }
}
```

## Exports

### `@faserf/toolchain/vite/ha-panel`

`defineHaPanelConfig({ domain, fileName?, entry?, outDir?, kind?, repoMeta?, sizeBudgetKb?, target?, extra? })`

Builds an ES library bundle into `../custom_components/<domain>/static/<kind>` with gzip + Brotli sidecars, lazy `virtual:ha-repo-meta` injection (via `@faserf/ha-ui/vite-repo-meta`), and optional build-time Brotli size budget enforcement.

```ts
import { defineHaPanelConfig } from "@faserf/toolchain/vite/ha-panel";

export default defineHaPanelConfig({
  domain: "grocery_hub",
  fileName: "grocery-hub-panel.js",
  sizeBudgetKb: 95,
});
```

### `@faserf/toolchain/vite/addon`

`defineAddonConfig({ outDir?, base?, alias?, manualChunks?, tailwind?, sourcemap?, proxy?, extra? })`

Vite config for React 19 + Tailwind v4 Home Assistant add-on and standalone web UIs (`base: "./"` for HA Ingress compatibility).

```ts
import { defineAddonConfig } from "@faserf/toolchain/vite/addon";

export default defineAddonConfig({
  proxy: { "/api": "http://localhost:8099" },
});
```

### `@faserf/toolchain/vitest`

`defineFaserfVitest({ environment?, haRepoMeta?, coverage?, plugins?, test? })`

```ts
import { defineFaserfVitest } from "@faserf/toolchain/vitest";

export default defineFaserfVitest();
```

### `@faserf/toolchain/eslint`

Flat ESLint config array (`@eslint/js` recommended + `typescript-eslint` recommended + browser globals):

```js
export { default } from "@faserf/toolchain/eslint";
```

Or customize via `defineFaserfEslint({ ignores?, node? })`.

### TypeScript Presets

- `@faserf/toolchain/tsconfig/base.json` — strict ES2022 bundler base
- `@faserf/toolchain/tsconfig/lit.json` — Lit 3 / Home Assistant panel preset (`experimentalDecorators: true`, `useDefineForClassFields: false`)
- `@faserf/toolchain/tsconfig/react.json` — React 19 (`jsx: "react-jsx"`, `vite/client` types)

```json
{
  "extends": "@faserf/toolchain/tsconfig/lit.json",
  "include": ["panel/src/**/*.ts", "shared/**/*.ts"]
}
```

### CLI: `faserf-check-size`

Replaces `scripts/check-size.mjs`. Verifies `.br` and `.gz` sidecars exist and enforces Brotli KB budgets via CLI args or `package.json`:

```json
{
  "scripts": {
    "size": "faserf-check-size"
  },
  "faserf": {
    "sizeBudgets": [
      { "file": "../custom_components/grocery_hub/static/panel/grocery-hub-panel.js", "maxKb": 95, "label": "panel" }
    ]
  }
}
```

Or pass budgets inline: `faserf-check-size ../custom_components/openwrt/static/panel/openwrt-panel.js=80:panel`.
