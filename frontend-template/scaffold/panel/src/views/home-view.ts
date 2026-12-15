import { html, type TemplateResult } from "lit";
import { type HaRepoMeta, renderHeroCard, renderStatusPill } from "../../../shared/ha-ui";

/**
 * Default Starter Home View — customize this file per integration.
 */
export function renderHomeView(meta: HaRepoMeta): TemplateResult {
  return html`
    <div class="ha-tab-enter">
      ${renderHeroCard({
        eyebrow: meta.domain,
        value: meta.name,
        subtitle: "Integration active and ready.",
        badge: renderStatusPill(`v${meta.version}`, "pos"),
      })}
      <div class="ha-glass-card">
        <div class="ha-hero-eyebrow">Quick Start</div>
        <p style="margin:8px 0 0;font-size:0.86rem;color:var(--muted)">
          Customize <code>frontend/panel/src/views/home-view.ts</code> with your integration's live status and controls.
        </p>
      </div>
    </div>
  `;
}
