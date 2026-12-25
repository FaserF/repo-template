/**
 * Shared Home Assistant Mini-App Shell helpers for zero-build WebComponent panels.
 * Mirrors frontend-template/ha-panel-shell.ts for vanilla HTMLElement integrations.
 */

export const HA_PANEL_SHELL_CSS = `
  :host {
    display: block;
    min-height: 100vh;
    background: var(--primary-background-color, Canvas);
    color: var(--primary-text-color, CanvasText);
    font-family: var(--paper-font-body1_-_font-family, Roboto, system-ui, -apple-system, sans-serif);
    --accent: var(--primary-color, var(--faserf-accent, oklch(0.60 0.15 240)));
    --surface: var(--ha-card-background, var(--card-background-color, Canvas));
    --surface-2: var(--secondary-background-color, rgba(127, 127, 127, 0.08));
    --border: var(--divider-color, rgba(127, 127, 127, 0.22));
    --muted: var(--secondary-text-color, color-mix(in srgb, CanvasText 62%, transparent));
    --pos: var(--success-color, var(--faserf-ok, oklch(0.72 0.16 150)));
    --neg: var(--error-color, var(--faserf-err, oklch(0.68 0.19 25)));
    --warn: var(--warning-color, var(--faserf-warn, oklch(0.79 0.16 75)));
    --card-radius: var(--ha-card-border-radius, 12px);
  }
  * { box-sizing: border-box; }
  .ha-topbar {
    position: sticky; top: 0; z-index: 30; height: 56px;
    padding: 0 8px 0 6px;
    display: flex; align-items: center; justify-content: space-between; gap: 8px;
    background: var(--app-header-background-color, var(--surface));
    color: var(--app-header-text-color, var(--primary-text-color));
    border-bottom: 1px solid var(--border);
  }
  .ha-topbar-left, .ha-topbar-right { display: flex; align-items: center; gap: 4px; min-width: 0; }
  .ha-topbar-title-wrap { display: flex; align-items: center; gap: 8px; min-width: 0; margin-left: 2px; }
  .ha-topbar-icon {
    width: 28px; height: 28px; border-radius: 8px; display: grid; place-items: center; flex-shrink: 0;
    background: color-mix(in srgb, var(--accent) 16%, transparent); color: var(--accent);
  }
  .ha-topbar-title {
    margin: 0; font-size: 1.05rem; font-weight: 600; letter-spacing: -0.01em;
    white-space: nowrap; overflow: hidden; text-overflow: ellipsis;
  }
  .ha-icon-btn {
    width: 40px; height: 40px; padding: 0; border: none; border-radius: 50%;
    background: transparent; color: var(--app-header-text-color, var(--primary-text-color));
    display: inline-flex; align-items: center; justify-content: center; cursor: pointer; flex-shrink: 0;
  }
  .ha-icon-btn:hover:not(:disabled) { background: var(--surface-2); }
  .ha-icon-btn:disabled { opacity: 0.45; cursor: not-allowed; }
  @keyframes ha-spin { to { transform: rotate(360deg); } }
  .ha-spin { animation: ha-spin 0.9s linear infinite; }
  .ha-content { max-width: 1120px; margin: 0 auto; padding: 14px 12px 48px; }
  .ha-toast {
    position: fixed; left: 12px; right: 12px; bottom: calc(16px + env(safe-area-inset-bottom, 0px)); z-index: 40;
    padding: 10px 14px; border-radius: 10px; background: var(--surface); color: var(--primary-text-color);
    border: 1px solid var(--border); border-left: 4px solid var(--accent);
    box-shadow: 0 6px 20px rgba(0, 0, 0, 0.22); font-size: 0.85rem;
  }
  @media (min-width: 640px) {
    .ha-content { padding: 18px 20px 48px; }
    .ha-toast { left: auto; right: 20px; bottom: 20px; max-width: 420px; }
  }
`;

export function toggleHaSidebar(host) {
  host.dispatchEvent(new CustomEvent("hass-toggle-menu", { bubbles: true, composed: true }));
  try {
    const ha = window.parent?.document?.querySelector("home-assistant");
    ha?.dispatchEvent(new CustomEvent("hass-toggle-menu", { bubbles: true, composed: true }));
  } catch {
    // ignore cross-origin restrictions
  }
}

export function navigateBackToHa() {
  try {
    if (window.parent && window.parent !== window) {
      if (window.parent.history.length > 1) {
        window.parent.history.back();
        return;
      }
      window.parent.location.assign("/");
      return;
    }
  } catch {
    // ignore
  }
  if (window.history.length > 1) window.history.back();
  else window.location.assign("/");
}
