/**
 * Canonical OKLCH <-> sRGB color math for @faserf/tokens v11.0.0.
 * Pure erasable TypeScript (compatible with Node 22.6+/24/26 strip-types, tsc, Vite, and esbuild).
 */

export interface OklchColor {
  L: number;
  C: number;
  H: number;
  alpha: number;
}

export interface RgbaColor {
  r: number;
  g: number;
  b: number;
  a: number;
}

export interface RgbaFloat {
  r: number;
  g: number;
  b: number;
  a: number;
}

const OKLCH_RE =
  /^oklch\(\s*([\d.]+)(%?)\s+([\d.]+)\s+([\d.]+)(?:\s*\/\s*([\d.]+))?\s*\)$/i;

export function parseOklch(input: string): OklchColor {
  const m = String(input).trim().match(OKLCH_RE);
  if (!m) {
    throw new Error(`Unsupported color format in faserf-tokens.json: ${input}`);
  }
  const L = m[2] === "%" ? Number.parseFloat(m[1]) / 100 : Number.parseFloat(m[1]);
  const C = Number.parseFloat(m[3]);
  const H = Number.parseFloat(m[4]);
  const alpha = m[5] !== undefined ? Number.parseFloat(m[5]) : 1;
  return { L, C, H, alpha };
}

export function formatOklch(color: OklchColor): string {
  const l = Number(color.L.toFixed(4));
  const c = Number(color.C.toFixed(4));
  const h = Number((((color.H % 360) + 360) % 360).toFixed(2));
  const a = Math.max(0, Math.min(1, color.alpha));
  return a < 1 ? `oklch(${l} ${c} ${h} / ${Number(a.toFixed(4))})` : `oklch(${l} ${c} ${h})`;
}

export function withAlpha(input: string, alpha: number): string {
  const parsed = parseOklch(input);
  return formatOklch({ ...parsed, alpha });
}

export function linearToSrgb(x: number): number {
  const v = Math.max(0, Math.min(1, x));
  return v <= 0.0031308 ? 12.92 * v : 1.055 * v ** (1 / 2.4) - 0.055;
}

export function srgbToLinear(c: number): number {
  const v = Math.max(0, Math.min(1, c));
  return v <= 0.04045 ? v / 12.92 : ((v + 0.055) / 1.055) ** 2.4;
}

export function oklchToLinearSrgb(
  L: number,
  C: number,
  H: number,
): [number, number, number] {
  const hRad = (H * Math.PI) / 180;
  const a = C * Math.cos(hRad);
  const b = C * Math.sin(hRad);
  const l_ = L + 0.3963377774 * a + 0.2158037573 * b;
  const m_ = L - 0.1055613458 * a - 0.0638541728 * b;
  const s_ = L - 0.0894841775 * a - 1.291485548 * b;
  const l = l_ * l_ * l_;
  const m = m_ * m_ * m_;
  const s = s_ * s_ * s_;
  return [
    +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s,
    -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s,
    -0.0041960863 * l - 0.7034186147 * m + 1.707614701 * s,
  ];
}

export function srgbToOklch(r: number, g: number, b: number, alpha = 1): OklchColor {
  const lr = srgbToLinear(r);
  const lg = srgbToLinear(g);
  const lb = srgbToLinear(b);
  const l = 0.4122214708 * lr + 0.5363325363 * lg + 0.0514459929 * lb;
  const m = 0.2119034982 * lr + 0.6806995451 * lg + 0.1073969566 * lb;
  const s = 0.0883024619 * lr + 0.2817188376 * lg + 0.6299787005 * lb;
  const l_ = Math.cbrt(l);
  const m_ = Math.cbrt(m);
  const s_ = Math.cbrt(s);
  const L = 0.2104542553 * l_ + 0.793617785 * m_ - 0.0040720468 * s_;
  const aLab = 1.9779984951 * l_ - 2.428592205 * m_ + 0.4505937099 * s_;
  const bLab = 0.0259040371 * l_ + 0.7827717662 * m_ - 0.808675766 * s_;
  const C = Math.hypot(aLab, bLab);
  const H = ((Math.atan2(bLab, aLab) * 180) / Math.PI + 360) % 360;
  return { L, C, H, alpha: Math.max(0, Math.min(1, alpha)) };
}

export function oklchToRgbaFloat(input: string | OklchColor): RgbaFloat {
  const parsed = typeof input === "string" ? parseOklch(input) : input;
  const [lr, lg, lb] = oklchToLinearSrgb(parsed.L, parsed.C, parsed.H);
  return {
    r: linearToSrgb(lr),
    g: linearToSrgb(lg),
    b: linearToSrgb(lb),
    a: Math.max(0, Math.min(1, parsed.alpha)),
  };
}

export function oklchToRgba(input: string | OklchColor): RgbaColor {
  const f = oklchToRgbaFloat(input);
  return {
    r: Math.round(f.r * 255),
    g: Math.round(f.g * 255),
    b: Math.round(f.b * 255),
    a: Math.round(f.a * 255),
  };
}

export function oklchToHex(input: string | OklchColor, includeAlpha?: boolean): string {
  const { r, g, b, a } = oklchToRgba(input);
  const hexByte = (n: number): string =>
    Math.max(0, Math.min(255, n)).toString(16).padStart(2, "0");
  const base = `#${hexByte(r)}${hexByte(g)}${hexByte(b)}`;
  const useAlpha = includeAlpha ?? a < 255;
  return useAlpha ? `${base}${hexByte(a)}` : base;
}

export function oklchToOpaqueHex(input: string | OklchColor): string {
  return oklchToHex(input, false);
}

export function toHex8(input: string | OklchColor): string {
  const { r, g, b, a } = oklchToRgba(input);
  const h = (n: number): string => n.toString(16).toUpperCase().padStart(2, "0");
  return `0x${h(a)}${h(r)}${h(g)}${h(b)}`;
}

export function hexToRgbaFloat(hex: string): RgbaFloat {
  const clean = hex.replace("#", "").trim();
  const norm =
    clean.length === 3
      ? clean
          .split("")
          .map((ch) => `${ch}${ch}`)
          .join("")
      : clean;
  const r = Number.parseInt(norm.slice(0, 2), 16) / 255;
  const g = Number.parseInt(norm.slice(2, 4), 16) / 255;
  const b = Number.parseInt(norm.slice(4, 6), 16) / 255;
  const a = norm.length >= 8 ? Number.parseInt(norm.slice(6, 8), 16) / 255 : 1;
  return { r, g, b, a };
}

export function relativeLuminance(rgbLinear: [number, number, number]): number {
  return 0.2126 * rgbLinear[0] + 0.7152 * rgbLinear[1] + 0.0722 * rgbLinear[2];
}

export function relativeLuminanceHex(hex: string): number {
  const { r, g, b } = hexToRgbaFloat(hex);
  return relativeLuminance([srgbToLinear(r), srgbToLinear(g), srgbToLinear(b)]);
}

/**
 * Porter-Duff source-over alpha compositing in sRGB before WCAG 2.x contrast ratio.
 */
export function contrastRatioOklch(fgColor: string, bgColor: string): number {
  const fg = parseOklch(fgColor);
  const bg = parseOklch(bgColor);
  const bgLin = oklchToLinearSrgb(bg.L, bg.C, bg.H).map((v) =>
    Math.max(0, Math.min(1, v)),
  ) as [number, number, number];
  const bgSrgb = bgLin.map(linearToSrgb) as [number, number, number];
  const fgSrgb = oklchToLinearSrgb(fg.L, fg.C, fg.H)
    .map((v) => Math.max(0, Math.min(1, v)))
    .map(linearToSrgb) as [number, number, number];
  const compLin: [number, number, number] = [
    srgbToLinear(fgSrgb[0] * fg.alpha + bgSrgb[0] * (1 - fg.alpha)),
    srgbToLinear(fgSrgb[1] * fg.alpha + bgSrgb[1] * (1 - fg.alpha)),
    srgbToLinear(fgSrgb[2] * fg.alpha + bgSrgb[2] * (1 - fg.alpha)),
  ];
  const l1 = relativeLuminance(compLin);
  const l2 = relativeLuminance(bgLin);
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
}

export function contrastRatioHex(fgHex: string, bgHex: string): number {
  const l1 = relativeLuminanceHex(fgHex);
  const l2 = relativeLuminanceHex(bgHex);
  return (Math.max(l1, l2) + 0.05) / (Math.min(l1, l2) + 0.05);
}
