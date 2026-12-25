/**
 * Color math (re-exported from canonical shared-tokens/oklch.ts), identifier casing, and palette extraction.
 */
export {
  contrastRatioHex,
  contrastRatioOklch,
  formatOklch,
  linearToSrgb,
  oklchToHex,
  oklchToLinearSrgb,
  oklchToOpaqueHex,
  oklchToRgba,
  oklchToRgbaFloat,
  parseOklch,
  srgbToLinear,
  srgbToOklch,
  toHex8,
  withAlpha,
} from "../../frontend-template/shared-tokens/oklch.ts";

export function camelCase(str) {
  return str.replace(/-([a-z0-9])/g, (_, ch) => ch.toUpperCase());
}

export function pascalCase(str) {
  const c = camelCase(str);
  return c.charAt(0).toUpperCase() + c.slice(1);
}

export function extractPalette(tokens) {
  const light = tokens.color.theme.light;
  const dark = tokens.color.theme.dark;
  const oled = tokens.color.theme.oled;
  const ecos = tokens.color.eco;
  const brands = tokens.color.brand || {};
  const mesh = tokens.mesh || {};
  return {
    version: tokens.meta.version,
    light,
    dark,
    oled,
    ecos,
    brands,
    mesh,
    defaultEco: ecos.app,
  };
}
