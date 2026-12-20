import { css } from "lit";

export type FaserfThemeId = "auto" | "glass" | "oled" | "minimal";

export const FASERF_THEMES: ReadonlyArray<{ id: FaserfThemeId; label: string }> = [
  { id: "auto", label: "Auto" },
  { id: "glass", label: "FaserF Glass" },
  { id: "oled", label: "OLED Dark" },
  { id: "minimal", label: "Minimal" },
];

const THEME_STORAGE_KEY = "faserf_ui_theme";
const PRIVACY_STORAGE_KEY = "faserf_privacy_hidden";

/** Read persisted per-device privacy mask state (defaults to false). */
export function getStoredFaserfPrivacy(): boolean {
  try {
    return globalThis.localStorage?.getItem(PRIVACY_STORAGE_KEY) === "1";
  } catch {
    return false;
  }
}

/** Persist and apply privacy blur mask attribute onto a panel host element. */
export function setStoredFaserfPrivacy(hidden: boolean, host?: HTMLElement | null): boolean {
  try {
    globalThis.localStorage?.setItem(PRIVACY_STORAGE_KEY, hidden ? "1" : "0");
  } catch {
    // Ignore storage restrictions
  }
  if (host) {
    if (hidden) {
      host.setAttribute("data-faserf-privacy", "hidden");
    } else {
      host.removeAttribute("data-faserf-privacy");
    }
  }
  return hidden;
}

/** Read persisted per-device FaserF UI theme preset (defaults to "auto"). */
export function getStoredFaserfTheme(): FaserfThemeId {
  try {
    const raw = globalThis.localStorage?.getItem(THEME_STORAGE_KEY);
    if (raw === "auto" || raw === "oled" || raw === "minimal" || raw === "glass") return raw;
  } catch {
    // Storage unavailable in restricted WebViews
  }
  return "auto";
}

/** Persist and apply FaserF theme preset onto a panel host element. */
export function setStoredFaserfTheme(theme: FaserfThemeId, host?: HTMLElement | null): FaserfThemeId {
  try {
    globalThis.localStorage?.setItem(THEME_STORAGE_KEY, theme);
  } catch {
    // Ignore storage quota / sandbox restrictions
  }
  if (host) {
    host.setAttribute("data-faserf-theme", theme);
  }
  return theme;
}

/**
 * 120+Hz HA-Native Adaptive Glassmorphism & Spring Motion Tokens.
 * Uses GPU-only transform/opacity compositing, layout containment, and zero-delay touch.
 */
export const haUiTokens = css`
  :host {
    --ha-ui-spring: var(--faserf-spring, cubic-bezier(0.22, 1, 0.36, 1));
    --ha-ui-spring-fast: var(--faserf-spring-fast, 180ms cubic-bezier(0.22, 1, 0.36, 1));
    --ha-ui-spring-slow: var(--faserf-spring-slow, 320ms cubic-bezier(0.19, 1, 0.22, 1));

    --ha-ui-glass-bg: var(
      --faserf-glass-bg,
      color-mix(in srgb, var(--ha-card-background, var(--card-background-color, #1c1c1c)) 76%, transparent)
    );
    --ha-ui-glass-elevated: var(
      --faserf-glass-elevated,
      color-mix(in srgb, var(--ha-card-background, var(--card-background-color, #1c1c1c)) 88%, transparent)
    );
    --ha-ui-glass-border: var(
      --faserf-glass-border,
      var(--ha-card-border-color, color-mix(in srgb, var(--primary-text-color, #ffffff) 11%, transparent))
    );
    --ha-ui-glass-highlight: var(
      --faserf-glass-highlight,
      inset 0 1px 0 color-mix(in srgb, var(--primary-text-color, #ffffff) 8%, transparent)
    );
    --ha-ui-glass-blur: var(--faserf-glass-blur, blur(26px) saturate(170%));
    --ha-ui-shadow-soft: var(--faserf-shadow-soft, 0 8px 28px rgba(0, 0, 0, 0.14));
    --ha-ui-shadow-float: var(--faserf-shadow-float, 0 14px 36px rgba(0, 0, 0, 0.28));
    --ha-ui-focus-ring: var(--faserf-focus-ring, 0 0 0 2px color-mix(in srgb, var(--accent, #03a9f4) 45%, transparent));
    --ha-list-padding: 8px 0;
    --ha-list-gap: 4px;
    --ha-ui-hairline: var(--faserf-hairline, color-mix(in srgb, var(--primary-text-color, #ffffff) 9%, transparent));
    --ha-ui-hairline-strong: var(--faserf-hairline-strong, color-mix(in srgb, var(--primary-text-color, #ffffff) 16%, transparent));
    --ha-ui-sheet-bg: var(--faserf-sheet-bg, var(--ha-card-background, var(--card-background-color, #161b22)));
    --ha-ui-gain: var(--faserf-gain, #10b981);
    --ha-ui-gain-bg: var(--faserf-gain-bg, rgba(16, 185, 129, 0.14));
    --ha-ui-loss: var(--faserf-loss, #ef4444);
    --ha-ui-loss-bg: var(--faserf-loss-bg, rgba(239, 68, 68, 0.14));
  }

  .privacy-val,
  .faserf-privacy-val {
    transition: filter 160ms ease;
  }

  :host([data-faserf-privacy="hidden"]) .privacy-val,
  :host([data-faserf-privacy="hidden"]) .faserf-privacy-val {
    filter: blur(8px);
    user-select: none;
    pointer-events: none;
  }

  .faserf-num,
  .num {
    font-variant-numeric: tabular-nums;
    font-feature-settings: "tnum" 1, "lnum" 1;
  }

  :host([data-faserf-theme="light"]) {
    --primary-background-color: #f4f7fb;
    --ha-panel-background: #f4f7fb;
    --ha-panel-toolbar-background: rgba(255, 255, 255, 0.88);
    --card-background-color: #ffffff;
    --ha-card-background: #ffffff;
    --secondary-background-color: rgba(15, 23, 42, 0.05);
    --primary-text-color: #0f172a;
    --secondary-text-color: #475569;
    --divider-color: rgba(15, 23, 42, 0.12);
    --ha-ui-glass-bg: rgba(255, 255, 255, 0.84);
    --ha-ui-glass-elevated: rgba(255, 255, 255, 0.96);
    --ha-ui-glass-border: rgba(15, 23, 42, 0.1);
    --ha-ui-glass-highlight: inset 0 1px 0 rgba(255, 255, 255, 0.85);
    --ha-ui-hairline: rgba(15, 23, 42, 0.08);
    --ha-ui-sheet-bg: rgba(255, 255, 255, 0.98);
    --ha-ui-gain: #059669;
    --ha-ui-gain-bg: rgba(5, 150, 105, 0.11);
    --ha-ui-loss: #dc2626;
    --ha-ui-loss-bg: rgba(220, 38, 38, 0.1);
  }

  :host([data-faserf-theme="oled"]) {
    --primary-background-color: #000000;
    --ha-panel-background: #000000;
    --ha-panel-toolbar-background: rgba(10, 10, 14, 0.9);
    --card-background-color: #0a0a0e;
    --ha-card-background: #0a0a0e;
    --secondary-background-color: rgba(255, 255, 255, 0.045);
    --primary-text-color: #f8fafc;
    --secondary-text-color: #94a3b8;
    --divider-color: rgba(255, 255, 255, 0.12);
    --ha-ui-glass-bg: rgba(14, 14, 18, 0.84);
    --ha-ui-glass-elevated: rgba(20, 20, 26, 0.92);
    --ha-ui-glass-border: rgba(255, 255, 255, 0.13);
    --ha-ui-glass-highlight: inset 0 1px 0 rgba(255, 255, 255, 0.1);
  }

  :host([data-faserf-theme="minimal"]) {
    --ha-ui-glass-blur: blur(8px) saturate(110%);
    --ha-ui-glass-bg: var(--ha-card-background, var(--card-background-color, #181a1f));
    --ha-ui-glass-elevated: var(--ha-card-background, var(--card-background-color, #1e2128));
    --ha-ui-glass-highlight: none;
    --ha-ui-shadow-soft: 0 2px 10px rgba(0, 0, 0, 0.1);
    --ha-ui-shadow-float: 0 8px 24px rgba(0, 0, 0, 0.22);
    font-family: "IBM Plex Sans", var(--paper-font-body1_-_font-family, system-ui, -apple-system, sans-serif);
  }

  .gpu-layer {
    transform: translate3d(0, 0, 0);
    backface-visibility: hidden;
    will-change: transform, opacity;
    contain: layout style;
  }

  .ha-ui-spring {
    touch-action: manipulation;
    -webkit-tap-highlight-color: transparent;
    transition:
      transform var(--ha-ui-spring-slow),
      opacity 220ms var(--ha-ui-spring),
      border-color 160ms ease,
      background-color 160ms ease,
      box-shadow 180ms ease;
  }

  @keyframes ha-tab-enter {
    from {
      opacity: 0;
      transform: translate3d(0, 8px, 0);
    }
    to {
      opacity: 1;
      transform: translate3d(0, 0, 0);
    }
  }

  .ha-tab-enter {
    animation: ha-tab-enter 240ms var(--ha-ui-spring) both;
  }

  @keyframes ha-modal-in {
    from {
      opacity: 0;
      transform: translate3d(0, 12px, 0) scale(0.985);
    }
    to {
      opacity: 1;
      transform: translate3d(0, 0, 0) scale(1);
    }
  }

  @keyframes ha-nl-spin {
    0% { transform: rotate(0deg); }
    50% { transform: rotate(270deg); }
    100% { transform: rotate(360deg); }
  }

  @keyframes ha-nl-pulse {
    0%, 100% { opacity: 0.35; transform: scale(0.95); }
    50% { opacity: 1; transform: scale(1.08); }
  }

  .ha-nl-spinner {
    display: inline-block;
    width: 24px;
    height: 24px;
    border-radius: 999px;
    border: 2.5px solid var(--accent, #03a9f4);
    border-top-color: transparent;
    animation: ha-nl-spin 1.4s cubic-bezier(0.8, 0, 0.2, 1) infinite;
    will-change: transform;
  }

  .ha-nl-dots {
    display: inline-flex;
    align-items: center;
    gap: 5px;
  }

  .ha-nl-dot {
    width: 7px;
    height: 7px;
    border-radius: 999px;
    background: var(--accent, #03a9f4);
    animation: ha-nl-pulse 1.8s cubic-bezier(0.25, 0.8, 0.25, 1) infinite;
  }

  :host(.faserf-low-perf) *,
  :host(.low-perf) * {
    animation: none !important;
    transition: none !important;
    backdrop-filter: none !important;
    -webkit-backdrop-filter: none !important;
  }

  @media (prefers-reduced-motion: reduce) {
    .ha-ui-spring,
    .ha-tab-enter,
    .ha-skeleton,
    .ha-ui-skeleton,
    .ha-ui-skeleton::after,
    .ha-nl-spinner,
    .ha-nl-dot {
      animation: none !important;
      transition: none !important;
    }
  }
`;
