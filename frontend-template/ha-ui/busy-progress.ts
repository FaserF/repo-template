import { css, html, nothing, type TemplateResult } from "lit";

export interface ActionProgressState {
  label: string;
  detail?: string;
  step?: number;
  totalSteps?: number;
  elapsedSec?: number;
  tone?: "info" | "ok" | "warn" | "err";
}

/** Shared styles for indeterminate action banners, inline busy button labels, and progress tracks. */
export const busyProgressCss = css`
  @keyframes ha-indeterminate {
    0% { transform: translate3d(-100%, 0, 0); }
    100% { transform: translate3d(250%, 0, 0); }
  }
  .ha-action-banner {
    --ha-action-accent: var(--primary-color, var(--faserf-accent, currentColor));
    display: flex;
    flex-direction: column;
    gap: 8px;
    padding: 10px 12px;
    border-radius: var(--faserf-radius-sm, 10px);
    border: 1px solid color-mix(in srgb, var(--ha-action-accent) 32%, var(--ha-ui-glass-border, transparent));
    background: color-mix(in srgb, var(--ha-action-accent) 9%, var(--ha-ui-glass-bg, var(--card-background-color, transparent)));
    color: var(--primary-text-color, inherit);
    font-size: 0.84rem;
    line-height: 1.35;
  }
  .ha-action-banner.tone-ok { --ha-action-accent: var(--ha-ui-gain, var(--pos, var(--faserf-ok, var(--primary-color)))); }
  .ha-action-banner.tone-warn { --ha-action-accent: var(--warn, var(--faserf-warn, var(--primary-color))); }
  .ha-action-banner.tone-err { --ha-action-accent: var(--ha-ui-loss, var(--neg, var(--faserf-err, var(--primary-color)))); }
  .ha-action-header { display: flex; align-items: center; justify-content: space-between; gap: 8px; flex-wrap: wrap; }
  .ha-action-label { font-weight: 600; }
  .ha-action-meta { display: inline-flex; align-items: center; gap: 6px; font-variant-numeric: tabular-nums; }
  .ha-action-step {
    display: inline-flex;
    align-items: center;
    padding: 2px 8px;
    border-radius: 999px;
    font-size: 0.72rem;
    font-weight: 600;
    background: color-mix(in srgb, var(--ha-action-accent) 16%, transparent);
    color: var(--ha-action-accent);
    white-space: nowrap;
  }
  .ha-action-elapsed { font-size: 0.74rem; color: var(--secondary-text-color, var(--muted, inherit)); }
  .ha-action-detail { font-size: 0.78rem; color: var(--secondary-text-color, var(--muted, inherit)); }
  .ha-action-bar {
    position: relative;
    height: 4px;
    width: 100%;
    overflow: hidden;
    border-radius: 999px;
    background: color-mix(in srgb, var(--ha-action-accent) 18%, transparent);
  }
  .ha-action-bar-fill {
    position: absolute;
    inset: 0 auto 0 0;
    width: 40%;
    border-radius: 999px;
    background: var(--ha-action-accent);
    animation: ha-indeterminate 1.35s var(--ha-ui-spring, cubic-bezier(0.22, 1, 0.36, 1)) infinite;
    will-change: transform;
  }
  .ha-action-banner.tone-ok .ha-action-bar-fill,
  .ha-action-banner.tone-warn .ha-action-bar-fill,
  .ha-action-banner.tone-err .ha-action-bar-fill { width: 100%; animation: none; }
  .ha-btn-busy { display: inline-flex; align-items: center; gap: 6px; }
  .ha-btn-busy .ha-nl-spinner {
    width: 14px;
    height: 14px;
    border-width: 2px;
    border-color: currentColor;
    border-top-color: transparent;
    flex-shrink: 0;
  }
  @media (prefers-reduced-motion: reduce) {
    .ha-action-bar-fill { animation: none !important; width: 100%; opacity: 0.65; }
  }
`;

/** Render a compact status banner with indeterminate progress bar, optional step pill, and elapsed counter. */
export function renderActionBanner(state: ActionProgressState): TemplateResult {
  const tone = state.tone ?? "info";
  const hasStep = state.step !== undefined && state.totalSteps !== undefined && state.totalSteps > 0;
  const hasElapsed = state.elapsedSec !== undefined && state.elapsedSec >= 0;
  return html`
    <div class="ha-action-banner tone-${tone}" role="status" aria-live=${tone === "err" ? "assertive" : "polite"}>
      <div class="ha-action-header">
        <span class="ha-action-label">${state.label}</span>
        ${hasStep || hasElapsed
          ? html`<span class="ha-action-meta">
              ${hasStep ? html`<span class="ha-action-step">Step ${state.step}/${state.totalSteps}</span>` : nothing}
              ${hasElapsed ? html`<span class="ha-action-elapsed">${Math.floor(state.elapsedSec!)}s</span>` : nothing}
            </span>`
          : nothing}
      </div>
      ${state.detail ? html`<div class="ha-action-detail">${state.detail}</div>` : nothing}
      <div class="ha-action-bar" aria-hidden="true"><div class="ha-action-bar-fill"></div></div>
    </div>
  `;
}

/** Render an inline mini-spinner + busy label when busy, otherwise the idle label. */
export function renderBusyButtonLabel(busy: boolean, idleLabel: string, busyLabel: string): TemplateResult | string {
  if (!busy) return idleLabel;
  return html`<span class="ha-btn-busy"><span class="ha-nl-spinner" aria-hidden="true"></span><span>${busyLabel}</span></span>`;
}

/** Lightweight auto-dismiss timer for transient toast messages (3.5s info/ok, 6s warn/err). */
export class ToastTimer {
  static readonly INFO_MS = 3500;
  static readonly WARN_MS = 6000;
  private timer: ReturnType<typeof setTimeout> | undefined;

  show(onApply: () => void, durationMs?: number, tone: NonNullable<ActionProgressState["tone"]> = "info"): void {
    this.clear();
    const ms = durationMs ?? (tone === "warn" || tone === "err" ? ToastTimer.WARN_MS : ToastTimer.INFO_MS);
    this.timer = setTimeout(() => {
      this.timer = undefined;
      onApply();
    }, ms);
  }

  clear(): void {
    if (this.timer !== undefined) {
      clearTimeout(this.timer);
      this.timer = undefined;
    }
  }
}
