/**
 * Shared Home Assistant Mini-App Shell helpers for zero-build WebComponent panels.
 * Mirrors frontend-template/ha-panel-shell.ts for vanilla HTMLElement integrations.
 */

export const HA_PANEL_SHELL_CSS = `
  :host {
    display: block;
    min-height: 100vh;
    background: var(--primary-background-color, #111827);
    color: var(--primary-text-color, #f3f4f6);
    font-family: var(--paper-font-body1_-_font-family, Roboto, system-ui, -apple-system, sans-serif);
    --accent: var(--primary-color, #03a9f4);
    --surface: var(--ha-card-background, var(--card-background-color, #1c1c1c));
    --surface-2: var(--secondary-background-color, rgba(127, 127, 127, 0.08));
    --border: var(--divider-color, rgba(127, 127, 127, 0.22));
    --muted: var(--secondary-text-color, #9ca3af);
    --pos: var(--success-color, #10b981);
    --neg: var(--error-color, #ef4444);
    --warn: var(--warning-color, #f59e0b);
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
  .ha-content { max-width: 1120px; margin: 0 auto; padding: 14px 12px 40px; }
  @media (min-width: 720px) { .ha-content { padding: 18px 20px 48px; } }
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

export function renderHaTopBarHtml({ title, iconSvg, actionsHtml = "" }) {
  return `
    <header class="ha-topbar">
      <div class="ha-topbar-left">
        <button class="ha-icon-btn" id="ha-btn-menu" title="Toggle Home Assistant sidebar" aria-label="Toggle Home Assistant sidebar">
          <svg width="22" height="22" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M3 6h18v2H3V6zm0 5h18v2H3v-2zm0 5h18v2H3v-2z"/></svg>
        </button>
        <button class="ha-icon-btn" id="ha-btn-back" title="Back to Home Assistant" aria-label="Back to Home Assistant">
          <svg width="21" height="21" viewBox="0 0 24 24" fill="currentColor" aria-hidden="true"><path d="M20 11H7.83l5.59-5.59L12 4l-8 8 8 8 1.41-1.41L7.83 13H20v-2z"/></svg>
        </button>
        <div class="ha-topbar-title-wrap">
          <div class="ha-topbar-icon" aria-hidden="true">${iconSvg}</div>
          <h1 class="ha-topbar-title">${title}</h1>
        </div>
      </div>
      <div class="ha-topbar-right">${actionsHtml}</div>
    </header>
  `;
}

export function bindHaTopBarEvents(shadowRoot, host) {
  shadowRoot.getElementById("ha-btn-menu")?.addEventListener("click", () => toggleHaSidebar(host));
  shadowRoot.getElementById("ha-btn-back")?.addEventListener("click", () => navigateBackToHa());
}
