import js from "@eslint/js";
import globals from "globals";
import tseslint from "typescript-eslint";

export interface FaserfEslintOptions {
  /** Extra ignore globs (merged with dist/build/coverage/node_modules/custom_components static output). */
  ignores?: string[];
  /** Enable Node globals in addition to browser globals. Default: `false`. */
  node?: boolean;
}

/** Shared ESLint flat config (JS recommended + typescript-eslint recommended, browser globals). */
export function defineFaserfEslint(options: FaserfEslintOptions = {}) {
  return tseslint.config(
    {
      ignores: [
        "**/dist/**",
        "**/build/**",
        "**/coverage/**",
        "**/node_modules/**",
        "**/static/panel/**",
        "**/static/dashboard/**",
        ...(options.ignores ?? []),
      ],
    },
    js.configs.recommended,
    ...tseslint.configs.recommended,
    {
      files: ["**/*.{ts,tsx,js,mjs,jsx}"],
      languageOptions: {
        ecmaVersion: "latest",
        sourceType: "module",
        globals: {
          ...globals.browser,
          ...(options.node ? globals.node : {}),
        },
      },
      rules: {
        "@typescript-eslint/no-unused-vars": [
          "warn",
          { argsIgnorePattern: "^_", caughtErrorsIgnorePattern: "^_" },
        ],
        "@typescript-eslint/no-explicit-any": "warn",
      },
    },
  );
}

/** Default flat config array: `export { default } from "@faserf/toolchain/eslint";` */
const config = defineFaserfEslint();
export default config;
