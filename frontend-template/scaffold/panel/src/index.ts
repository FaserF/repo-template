import { LitElement, html, nothing, svg } from "lit";
import { customElement, property, state } from "lit/decorators.js";
import repoMeta from "virtual:ha-repo-meta";
import {
  type AboutViewState,
  type ConfigHassApi,
  type ConfigViewState,
  type HaNavItem,
  fetchOpenGitHubIssues,
  haAboutStyles,
  haConfigStyles,
  haPanelShellStyles,
  haUiPrimitiveStyles,
  haUiTokens,
  loadIntegrationOptionsFlow,
  renderAboutView,
  renderConfigView,
  renderHaNav,
  renderHaTopBar,
  submitIntegrationOptionsFlow,
} from "../../shared/ha-ui";
import { renderHomeView } from "./views/home-view";

type PrimaryTab = "home";
type SystemSubTab = "config" | "about";

@customElement("ha-integration-panel")
export class HaIntegrationPanel extends LitElement {
  static styles = [haUiTokens, haPanelShellStyles, haUiPrimitiveStyles, haAboutStyles, haConfigStyles];

  @property({ attribute: false }) public hass?: ConfigHassApi;
  @state() private _tab: PrimaryTab | "system" = "home";
  @state() private _sysTab: SystemSubTab = "config";
  @state() private _about: AboutViewState = {
    subTab: "overview",
    readmeSectionId: repoMeta.readmeSections[0]?.id ?? "overview",
  };
  @state() private _cfg: ConfigViewState = { values: {} };

  private _openSystem(sub: SystemSubTab = "config"): void {
    this._tab = "system";
    this._sysTab = sub;
    if (sub === "config" && this.hass && !this._cfg.entries && !this._cfg.loading) {
      void this._loadConfig();
    }
    if (sub === "about" && this._about.subTab === "issues" && !this._about.issues && !this._about.issuesLoading) {
      void this._loadIssues();
    }
  }

  private async _loadConfig(entryId?: string): Promise<void> {
    if (!this.hass) return;
    this._cfg = { ...this._cfg, loading: true, error: "", savedMsg: "" };
    try {
      const patch = await loadIntegrationOptionsFlow(this.hass, repoMeta.domain, entryId);
      this._cfg = { ...this._cfg, ...patch };
    } catch (err) {
      this._cfg = { ...this._cfg, loading: false, error: err instanceof Error ? err.message : String(err) };
    }
  }

  private async _saveConfig(): Promise<void> {
    if (!this.hass || !this._cfg.flow?.flow_id) return;
    this._cfg = { ...this._cfg, saving: true, error: "", savedMsg: "" };
    try {
      await submitIntegrationOptionsFlow(this.hass, this._cfg.flow.flow_id, this._cfg.values);
      this._cfg = { ...this._cfg, saving: false, savedMsg: "Options saved." };
    } catch (err) {
      this._cfg = { ...this._cfg, saving: false, error: err instanceof Error ? err.message : String(err) };
    }
  }

  private async _loadIssues(): Promise<void> {
    this._about = { ...this._about, issuesLoading: true, issuesError: "" };
    try {
      const issues = await fetchOpenGitHubIssues(repoMeta.githubRepo);
      this._about = { ...this._about, issues, issuesLoading: false };
    } catch (err) {
      this._about = { ...this._about, issuesLoading: false, issuesError: err instanceof Error ? err.message : String(err) };
    }
  }

  render() {
    const tabs: HaNavItem<PrimaryTab>[] = [
      { id: "home", label: "Home", icon: svg`<svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor"><path d="M10 20v-6h4v6h5v-8h3L12 3 2 12h3v8z"/></svg>` },
    ];
    const icon = svg`<svg width="18" height="18" viewBox="0 0 24 24" fill="currentColor"><path d="M12 2L2 7l10 5 10-5-10-5zm0 9l2.5-1.25L12 8.5l-2.5 1.25L12 11zm0 2.5l-5-2.5-5 2.5L12 22l10-8.5-5-2.5-5 2.5z"/></svg>`;
    return html`
      ${renderHaTopBar({
        host: this,
        title: repoMeta.name,
        icon,
        showBack: this._tab !== "home",
        onBack: () => (this._tab = "home"),
      })}
      <div class="ha-content">
        ${this._tab === "home"
          ? renderHomeView(repoMeta)
          : html`
              <div class="ha-subtabs">
                <button class="ha-subtab ${this._sysTab === "config" ? "active" : ""}" @click=${() => this._openSystem("config")}>
                  Integration Config
                </button>
                <button class="ha-subtab ${this._sysTab === "about" ? "active" : ""}" @click=${() => this._openSystem("about")}>
                  About & README
                </button>
              </div>
              ${this._sysTab === "config"
                ? renderConfigView(
                    repoMeta.domain,
                    this._cfg,
                    (k, v) => (this._cfg = { ...this._cfg, values: { ...this._cfg.values, [k]: v } }),
                    () => void this._saveConfig(),
                    (eid) => void this._loadConfig(eid),
                    this,
                  )
                : renderAboutView(
                    repoMeta,
                    this._about,
                    (patch) => {
                      this._about = { ...this._about, ...patch };
                      if (patch.subTab === "issues" && !this._about.issues && !this._about.issuesLoading) {
                        void this._loadIssues();
                      }
                    },
                    () => void this._loadIssues(),
                  )}
            `}
      </div>
      ${renderHaNav(tabs, this._tab === "system" ? "home" : this._tab, (id) => (this._tab = id), "Navigation", {
        active: this._tab === "system",
        label: "Config & About",
        onClick: () => this._openSystem(this._sysTab),
      })}
    `;
  }
}
