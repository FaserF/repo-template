/**
 * Color math (OKLCH -> sRGB/hex8), identifier casing, and palette extraction.
 */

export function parseOklch(str) {
  const m = String(str).match(
    /^oklch\(\s*([\d.]+)(%?)\s+([\d.]+)\s+([\d.]+)(?:\s*\/\s*([\d.]+))?\s*\)$/i
  );
  if (!m) {
    throw new Error(`Unsupported color format in faserf-tokens.json: ${str}`);
  }
  const L = m[2] === "%" ? parseFloat(m[1]) / 100 : parseFloat(m[1]);
  const C = parseFloat(m[3]);
  const H = parseFloat(m[4]);
  const alpha = m[5] !== undefined ? parseFloat(m[5]) : 1;
  return { L, C, H, alpha };
}

export function linearToSrgb(x) {
  const v = Math.max(0, Math.min(1, x));
  return v <= 0.0031308 ? 12.92 * v : 1.055 * Math.pow(v, 1 / 2.4) - 0.055;
}

export function oklchToRgba(str) {
  const { L, C, H, alpha } = parseOklch(str);
  const hRad = (H * Math.PI) / 180;
  const a = C * Math.cos(hRad);
  const b = C * Math.sin(hRad);
  const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
  const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
  const s_ = L - 0.0894841775 * a - 1.291485548 * b;
  const l = l_ * l_ * l_;
  const m = m_ * m_ * m_;
  const s = s_ * s_ * s_;
  const lr = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s;
  const lg = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s;
  const lb = -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s;
  return {
    r: Math.round(linearToSrgb(lr) * 255),
    g: Math.round(linearToSrgb(lg) * 255),
    b: Math.round(linearToSrgb(lb) * 255),
    a: Math.round(Math.max(0, Math.min(1, alpha)) * 255),
  };
}

export function toHex8(str) {
  const { r, g, b, a } = oklchToRgba(str);
  const h = (n) => n.toString(16).toUpperCase().padStart(2, "0");
  return `0x${h(a)}${h(r)}${h(g)}${h(b)}`;
}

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
  return {
    version: tokens.meta.version,
    light,
    dark,
    oled,
    ecos,
    brands,
    defaultEco: ecos.app,
  };
}
