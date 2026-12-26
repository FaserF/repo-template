/**
 * Modular static frontend UX & hygiene checks (ported & generalized from CUSM).
 * Imported by scripts/test_ux_compliance.mjs to keep both modules concise.
 */

const HARDCODED_DARK_RE =
  /(?<![a-zA-Z0-9:-])(bg-zinc-900|bg-zinc-950|bg-slate-900|bg-slate-950|border-white\/(?:5|10))(?![a-zA-Z0-9/_-])/;
const NATIVE_DIALOG_RE =
  /(?:^|[^\w.$])(?:window\.)?(alert|confirm|prompt)\s*\(/;
const WINDOW_LOCATION_RE = /\bwindow\.location\.href\s*=(?!=)/;
const COMMENT_LINE_RE = /^\s*(?:\/\/|\/\*|\*|\{\s*\/\*)/;

function stripInlineComment(line) {
  return line.replace(/\/\/.*$/, "").replace(/\/\*.*?\*\//g, "");
}

function isCommentLine(line) {
  return COMMENT_LINE_RE.test(line);
}

/**
 * 1. Low-performance mode CSS guard.
 */
export function checkLowPerfCss(cssTexts, uiTexts) {
  const hasLowPerfCss = cssTexts.some(
    (txt) =>
      txt.includes(".faserf-low-perf") ||
      txt.includes(".low-perf") ||
      txt.includes("@faserf/tokens"),
  );
  const usesHeavyMotion = uiTexts.some(
    (txt) => txt.includes("backdrop-blur") || txt.includes("animate-"),
  );
  if (usesHeavyMotion && !hasLowPerfCss) {
    return [
      "UI uses backdrop-blur/animate-* but no CSS imports @faserf/tokens or defines .faserf-low-perf/.low-perf.",
    ];
  }
  return [];
}

/**
 * 2. Non-linear motion guard (raw animate-spin).
 */
export function checkNonLinearMotion(rel, txt) {
  if (txt.includes("@allow-linear-spin")) return [];
  if (/\banimate-spin(?![a-zA-Z0-9_-])/.test(txt)) {
    return [
      `[non-linear-motion] ${rel}: uses raw animate-spin (prefer NonLinearLoader / faserf-nonlinear-spin or // @allow-linear-spin).`,
    ];
  }
  return [];
}

/**
 * 3. Responsive split-layout audit (incl. grid-cols-10 and w-60).
 */
const MOBILE_HINTS = [
  "mobileView",
  "showDetail",
  "detailView",
  "hidden md:",
  "md:hidden",
  "hidden lg:",
  "lg:hidden",
  "hidden xl:",
  "xl:hidden",
  "@allow-responsive-stacking",
];

export function checkResponsiveSplitLayout(rel, txt) {
  if (!/\.(tsx|jsx)$/.test(rel)) return [];
  const hasFixedSidebar =
    txt.includes("w-60") ||
    txt.includes("w-64") ||
    txt.includes("w-72") ||
    txt.includes("w-80");
  const hasSplit =
    txt.includes("grid-cols-12") ||
    txt.includes("grid-cols-10") ||
    (txt.includes("flex-col") &&
      (txt.includes("lg:flex-row") || txt.includes("md:flex-row")) &&
      hasFixedSidebar &&
      txt.includes("flex-1"));
  if (hasSplit && !MOBILE_HINTS.some((h) => txt.includes(h))) {
    return [
      `[responsive-layout] ${rel}: split layout without mobile adaptation indicator (or // @allow-responsive-stacking).`,
    ];
  }
  return [];
}

/**
 * 4. React modal createPortal guard (CUSM).
 * Flags centered fixed inset-0 overlays without createPortal.
 */
export function checkModalPortal(rel, txt) {
  if (!/\.(tsx|jsx)$/.test(rel)) return [];
  if (txt.includes("@allow-inline-overlay") || txt.includes("createPortal")) {
    return [];
  }
  const hasFixedOverlay =
    /fixed\s+inset-0|inset-0\s+fixed/.test(txt) &&
    (/items-center/.test(txt) || /justify-center/.test(txt) || /role=["']dialog["']/.test(txt));
  if (hasFixedOverlay) {
    return [
      `[modal-portal] ${rel}: uses 'fixed inset-0' overlay without createPortal (or // @allow-inline-overlay).`,
    ];
  }
  return [];
}

/**
 * 5. Hardcoded dark Tailwind classes without dark: prefix (CUSM).
 */
export function checkHardcodedDarkClasses(rel, txt) {
  if (!/\.(tsx|jsx|ts|js|astro)$/.test(rel)) return [];
  if (txt.includes("@allow-hardcoded-dark")) return [];
  const warnings = [];
  const lines = txt.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const raw = lines[i];
    if (isCommentLine(raw) || raw.includes("@allow-hardcoded-dark")) continue;
    const code = stripInlineComment(raw);
    const m = code.match(HARDCODED_DARK_RE);
    if (m) {
      warnings.push(
        `[hardcoded-dark] ${rel}:${i + 1}: hardcoded dark class '${m[1]}' without dark: prefix (or // @allow-hardcoded-dark).`,
      );
      break;
    }
  }
  return warnings;
}

/**
 * 6. Raw <select> dark-mode legibility check (CUSM).
 */
export function checkRawSelectLegibility(rel, txt, cssHasSelectDarkScheme) {
  if (!/\.(tsx|jsx)$/.test(rel)) return [];
  if (cssHasSelectDarkScheme || txt.includes("@allow-raw-select")) return [];
  const warnings = [];
  const selectRe = /<select\b([^>]*)>/gi;
  for (const m of txt.matchAll(selectRe)) {
    const attrs = m[1] || "";
    const hasThemeClass =
      /\bdark:(?:bg|text)-|\btext-(?:foreground|primary|inherit)|var\(--faserf-|\bfaserf-/.test(
        attrs,
      );
    if (!hasThemeClass) {
      warnings.push(
        `[select-dark-legibility] ${rel}: raw <select> lacks dark-mode CSS (color-scheme: dark / select option) or theme foreground class.`,
      );
      break;
    }
  }
  return warnings;
}

/**
 * 7. Ban native alert()/confirm()/prompt() and raw SPA window.location.href = (CUSM).
 */
export function checkNativeDialogsAndLocation(rel, txt) {
  if (!/\.(tsx|jsx|ts|js)$/.test(rel)) return [];
  const warnings = [];
  const allowDialog = txt.includes("@allow-native-dialog");
  const allowLocation = txt.includes("@allow-window-location");
  const lines = txt.split(/\r?\n/);
  for (let i = 0; i < lines.length; i++) {
    const raw = lines[i];
    if (isCommentLine(raw)) continue;
    const code = stripInlineComment(raw);
    if (!allowDialog && !raw.includes("@allow-native-dialog")) {
      const dm = code.match(NATIVE_DIALOG_RE);
      if (dm) {
        warnings.push(
          `[native-dialog] ${rel}:${i + 1}: avoid native ${dm[1]}() (use app dialog/modal or // @allow-native-dialog).`,
        );
        break;
      }
    }
    if (!allowLocation && !raw.includes("@allow-window-location")) {
      if (WINDOW_LOCATION_RE.test(code)) {
        warnings.push(
          `[window-location] ${rel}:${i + 1}: avoid raw 'window.location.href =' in SPA code (use router navigate or // @allow-window-location).`,
        );
        break;
      }
    }
  }
  return warnings;
}

/**
 * 8. Dropzone border-dashed + type="file" drag-handler check (CUSM).
 */
export function checkFileDropzoneHandlers(rel, txt) {
  if (!/\.(tsx|jsx)$/.test(rel)) return [];
  if (txt.includes("@no-dragdrop-required")) return [];
  const hasDashed = txt.includes("border-dashed");
  const hasFileInput = /type\s*=\s*["']file["']/.test(txt);
  if (!hasDashed || !hasFileInput) return [];
  const missing = ["onDragOver", "onDragLeave", "onDrop"].filter(
    (h) => !txt.includes(h),
  );
  if (missing.length > 0) {
    return [
      `[dropzone-drag] ${rel}: border-dashed file input missing drag handler(s): ${missing.join(", ")} (or // @no-dragdrop-required).`,
    ];
  }
  return [];
}

/**
 * Detect whether repository CSS handles dark-mode legibility for native <select>.
 */
export function hasSelectDarkSchemeCss(cssTexts) {
  return cssTexts.some(
    (txt) =>
      /color-scheme\s*:\s*[^;]*dark/i.test(txt) ||
      /select\s+option\b/i.test(txt) ||
      txt.includes("@faserf/tokens"),
  );
}
