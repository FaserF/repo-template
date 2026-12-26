/**
 * Swarm & Fleet tab renderer and event binders for FaserF AGY Suite MCP App UI.
 * Strictly uses @faserf/tokens v11 CSS variables — zero hardcoded colors or external URLs.
 */
export function createSwarmTabHelpers(esc) {
  function renderSwarmTab({ state, mods, lastPlan, fleetProbe, statsUi, statsData, statsFilters, statsLoading, canMsg, missionUi, missionData, swarmSubTab, missionFilter, activeWtDiff, replayIdx }) {
    const subNav = missionUi ? missionUi.renderSubNav(swarmSubTab || "control", missionData) : "";
    if (missionUi && swarmSubTab === "board") return `${subNav}${missionUi.renderBoardView(missionData, missionFilter || {})}`;
    if (missionUi && swarmSubTab === "members") return `${subNav}${missionUi.renderMembersView(missionData, activeWtDiff)}`;
    if (missionUi && swarmSubTab === "graph") return `${subNav}${missionUi.renderGraphView(missionData, replayIdx)}`;
    const fs = state.fswarm || {};
    const fm = mods.fswarm || { mode: "hybrid", low_quota_threshold_pct: 15, auto_wake_nodes: true };
    const sr = mods.swarm_review || {};
    const la = sr.live_adapters || {};
    const bk = fm.backends || {};
    const nodes = state.fleet_nodes || [];
    const probeRows = !fleetProbe ? "" : fleetProbe.error
      ? `<div class="row"><span class="muted">Probe error: ${esc(fleetProbe.error)}</span><span class="pill warn">ERR</span></div>`
      : !(fleetProbe.nodes || []).length ? '<div class="muted" style="padding:4px 0">Probe returned no fleet nodes.</div>'
      : `<div style="padding-top:4px">${(fleetProbe.nodes || []).map((n) => {
        const ok = Boolean(n.online ?? n.ok);
        const meta = [n.state || "", n.transport || "", n.detail || ""].filter(Boolean).join(" · ");
        return `<div class="row"><span><strong>${esc(n.name || n.node || "node")}</strong> <span class="muted">${esc(meta)}</span></span><span class="pill ${ok ? "ok" : "warn"}">${ok ? "ONLINE" : esc(n.state || "OFFLINE")}</span></div>`;
      }).join("")}</div>`;
    const planHtml = lastPlan
      ? `<div class="card faserf-glass-refractive"><div class="row"><strong>Last Plan (${esc(lastPlan.mode)})</strong><span class="pill ok">${(lastPlan.tasks || []).length} task(s)</span></div>${(lastPlan.tasks || []).map((t) => `<div class="row"><span><strong>${esc(t.id)}</strong> ${esc(t.title)}</span><span class="pill ${t.requires_approval ? "warn" : "info"}">${esc(t.primary_backend)}${t.target_node ? ":" + esc(t.target_node) : ""}</span></div>`).join("")}</div>`
      : "";
    const backendCbs = ["agx", "omniroute", "paseo", "hermes", "remote_a2a"]
      .map((b) => `<label class="muted"><input type="checkbox" data-fs-backend="${b}" ${bk[b] !== false ? "checked" : ""} /> ${b}</label>`)
      .join(" ");
    const agxMode = fm.agx_feature_mode || "chat";
    return `${subNav}${missionUi ? missionUi.renderGuardrailsCard(mods) : ""}${statsUi ? statsUi.renderSwarmStats(statsData, statsFilters, statsLoading) : ""}<div class="card faserf-glass-refractive">
      <div class="row"><span>Execution Mode</span><select id="fs-mode" aria-label="Execution mode"><option value="hybrid" ${fm.mode === "hybrid" ? "selected" : ""}>Hybrid (AGY Swarm + Fleet)</option><option value="subagent_hybrid" ${fm.mode === "subagent_hybrid" ? "selected" : ""}>Subagent Hybrid (Disjoint Surface Workers)</option><option value="zero_host_dag" ${fm.mode === "zero_host_dag" ? "selected" : ""}>Zero-Host-Token DAG</option></select></div>
      <div class="row"><span>Auto-switch to DAG below quota (%)</span><input id="fs-thresh" aria-label="Low quota DAG threshold percent" type="number" min="0" max="100" value="${esc(fm.low_quota_threshold_pct ?? 15)}" style="width:76px" /></div>
      <div class="row"><span>AGX Feature Mode</span><select id="fs-agx-mode" aria-label="AGX feature mode">${["auto", "chat", "remy", "janus", "vesper"].map((m) => `<option value="${m}" ${agxMode === m ? "selected" : ""}>${m}</option>`).join("")}</select></div>
      <div class="row"><span>AGX Model / Tools</span><span class="actions-inline" style="flex-wrap:wrap"><input id="fs-agx-model" aria-label="AGX default model" value="${esc(fm.agx_model || "neon")}" placeholder="neon" style="width:82px" /><input id="fs-agx-tool" aria-label="AGX MCPHub tool" value="${esc(fm.agx_tool || "")}" placeholder="agx_tool" style="width:120px" /></span></div>
      <div class="row"><span>Enabled Backends</span><span class="actions-inline" style="flex-wrap:wrap">${backendCbs}</span></div>
      <div class="row"><span>Guards</span><span class="actions-inline" style="flex-wrap:wrap"><label class="muted"><input type="checkbox" id="fs-wake" ${fm.auto_wake_nodes !== false ? "checked" : ""} /> auto-wake</label><label class="muted"><input type="checkbox" id="fs-qg" ${fm.quality_guard !== false ? "checked" : ""} /> quality-guard</label><label class="muted"><input type="checkbox" id="fs-strict" ${fm.strict_zero_host ? "checked" : ""} /> strict-zero-host</label><label class="muted"><input type="checkbox" id="fs-pane" ${fm.write_swarm_pane !== false ? "checked" : ""} /> swarm-pane</label></span></div>
      <div class="row"><span>Paseo Provider</span><input id="fs-paseo" aria-label="Paseo provider" value="${esc(fm.paseo_provider || "")}" placeholder="e.g. opencode/auto" style="width:220px" /></div>
      <div class="row"><span>Default Wake Tool (MCPHub)</span><input id="fs-wtool" aria-label="Default wake tool" value="${esc(fm.default_wake_tool || "")}" placeholder="optional wake tool name" style="width:220px" /></div>
      <div class="row"><span>Fleet Dispatch Tool (MCPHub)</span><input id="fs-dtool" aria-label="Fleet dispatch tool" value="${esc(fm.fleet_dispatch_tool || "")}" placeholder="optional fleet dispatch tool" style="width:220px" /></div>
      <div class="row"><span>Hermes Tool (MCPHub)</span><input id="fs-htool" aria-label="Hermes tool" value="${esc(fm.hermes_tool || "")}" placeholder="optional delegate tool name" style="width:220px" /></div>
      <div class="row"><span>Max Load Ratio (CPU × N)</span><input id="fs-load" aria-label="Max load ratio" type="number" min="1" max="32" step="0.5" value="${esc(fm.max_load_ratio ?? 4)}" style="width:76px" /></div>
      <div class="row"><span>Last Run</span><span class="muted">${fs.last_run ? `${esc(fs.last_run.mode)} (${(fs.last_run.results || []).length} external)` : "none yet"}</span></div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>/swarm-review (Modular 7+3 Pillars)</strong><span class="pill ok">v1.5</span></div>
      <div class="row"><span>Default Mode</span><select id="sr-mode" aria-label="Swarm review default mode"><option value="autopilot" ${(sr.default_mode || "autopilot") === "autopilot" ? "selected" : ""}>Autopilot (auto deep-sharded)</option><option value="grill-critical" ${sr.default_mode === "grill-critical" ? "selected" : ""}>Grill Critical (gate via /grill-me)</option><option value="live-sync-audit" ${sr.default_mode === "live-sync-audit" ? "selected" : ""}>Live Sync Audit (git vs live drift)</option><option value="ui-multiplatform" ${sr.default_mode === "ui-multiplatform" ? "selected" : ""}>ui-multiplatform (TV/Phone/Desktop/Web)</option><option value="deep-sharded" ${sr.default_mode === "deep-sharded" ? "selected" : ""}>Deep Sharded (Polyglot Surfaces)</option><option value="confirm-plan" ${sr.default_mode === "confirm-plan" ? "selected" : ""}>Confirm Plan</option><option value="audit-only" ${sr.default_mode === "audit-only" ? "selected" : ""}>Audit Only</option><option value="autofix" ${sr.default_mode === "autofix" ? "selected" : ""}>Autofix</option></select></div>
      <div class="row"><span>Auto deep-sharded surface threshold</span><input id="sr-shd" aria-label="Auto deep-sharded surfaces threshold" type="number" min="2" max="12" value="${esc(sr.auto_deep_sharded_surfaces ?? 3)}" style="width:68px" /></div>
      <div class="row"><span>Archetype Override</span><input id="sr-arch" aria-label="Archetype override" value="${esc(sr.archetype_override || "auto")}" placeholder="auto" style="width:180px" /></div>
      <div class="row"><span>Auto-select pillars by archetype</span><input type="checkbox" id="sr-auto" aria-label="Auto-select pillars by archetype" ${sr.auto_select_by_archetype !== false ? "checked" : ""} /></div>
      <div class="row"><span>Browser / Motion Checks (Playwright)</span><input type="checkbox" id="sr-browser" aria-label="Enable browser checks" ${sr.enable_browser_checks !== false ? "checked" : ""} /></div>
      <div class="row"><span>Stall Monitor (swarm_monitor cron)</span><input type="checkbox" id="sr-monitor" aria-label="Enable stall monitor" ${sr.enable_monitor !== false ? "checked" : ""} /></div>
      <div class="row"><span>Independent Final Reviewer Gate</span><input type="checkbox" id="sr-final" aria-label="Enable independent final reviewer" ${sr.enable_final_reviewer !== false ? "checked" : ""} /></div>
      <div class="row"><span>Swarm UI Overview (auto plan.json)</span><input type="checkbox" id="sr-pane" aria-label="Auto write swarm plan.json" ${sr.write_swarm_pane !== false ? "checked" : ""} /></div>
      <div class="row"><span>Screenshot Timeline (UI workers)</span><input type="checkbox" id="sr-shots" aria-label="Enable screenshot timeline" ${sr.screenshot_timeline !== false ? "checked" : ""} /></div>
      <div class="row"><span>Allow Fork Workers (fixers/reviewer)</span><input type="checkbox" id="sr-fork" aria-label="Allow fork workers" ${sr.allow_fork_workers !== false ? "checked" : ""} /></div>
      <div class="row"><span>Model Hot-Swap on Quota</span><input type="checkbox" id="sr-hotswap" aria-label="Model hot-swap on quota" ${sr.model_hotswap_on_quota !== false ? "checked" : ""} /></div>
      <div class="row" style="flex-wrap:wrap"><span>Live Adapters</span><span class="actions-inline" style="flex-wrap:wrap"><input id="la-ha" aria-label="HA SSH host" value="${esc(la.ha?.ssh_host || "")}" placeholder="HA ssh host" style="width:100px" /><input id="la-hadev" aria-label="HA Dev SSH host" value="${esc(la.ha_dev?.ssh_host || "")}" placeholder="HA Dev host" style="width:100px" /><input id="la-jf" aria-label="Jellyfin info tool" value="${esc(la.jellyfin?.info_tool || "")}" placeholder="JF info tool" style="width:120px" /><input id="la-adb" aria-label="Android ADB host" value="${esc(la.android?.adb_host || "")}" placeholder="ADB host:port" style="width:130px" /><input id="la-pkg" aria-label="Android package ID" value="${esc(la.android?.package_id || "")}" placeholder="package id" style="width:130px" /></span></div>
      <div class="actions"><button type="button" class="ghost" id="btn-sr-plan">Preview Plan</button>${canMsg ? '<button type="button" class="primary" id="btn-sr-run">Start /swarm-review</button>' : ""}</div>
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Configured Fleet Nodes (${nodes.length})</strong><button type="button" class="ghost" id="btn-fleet-probe">Probe</button></div>${probeRows}
      ${nodes.map((n) => `<div class="row"><span><strong>${esc(n.name)}</strong> <span class="muted">${esc(n.url)} (${esc(n.role || "worker")}${(n.domains || []).length ? " · " + esc(n.domains.join(",")) : ""})</span></span><span class="actions-inline"><span class="pill ${n.require_approval ? "warn" : "ok"}">${n.require_approval ? "approval" : "ready"}</span><button type="button" class="ghost" data-del-node="${esc(n.name)}">Del</button></span></div>`).join("") || '<div class="muted">No fleet nodes configured.</div>'}
      <div class="row" style="flex-wrap:wrap"><input id="fn-name" aria-label="Fleet node name" placeholder="name" style="width:90px" /><input id="fn-url" aria-label="Fleet node base URL" placeholder="Base URL" style="flex:1;min-width:140px" /><input id="fn-role" aria-label="Fleet node role" value="worker" style="width:74px" /><input id="fn-dom" aria-label="Fleet node domains" placeholder="domains (ha,heavy)" style="width:120px" /><input id="fn-wake" aria-label="Fleet node wake tool" placeholder="wake_tool" style="width:120px" /><label class="muted"><input type="checkbox" id="fn-appr" /> gate</label><button type="button" class="primary" id="btn-fn-save">Save</button></div>
    </div>
    <div class="card faserf-glass-refractive"><textarea id="fs-goal" aria-label="Swarm goal" rows="2" placeholder="Update HA integration diagnostics; Triage OmniRoute logs"></textarea><div class="actions"><button type="button" class="ghost" id="btn-fs-plan">Plan</button><button type="button" class="primary" id="btn-fs-dry">Dry-Run</button>${canMsg ? '<button type="button" class="ghost" id="btn-fs-chat">Chat</button><button type="button" class="ghost" id="btn-fs-bg">Background</button>' : ""}</div></div>${planHtml}`;
  }

  function bindSwarmHandlers(c, { on, callTool, bridge, toast, withBusy, setPlan, render }) {
    const cfg = (id, key, msg, fn = (e) => e.target.value) => on(id, "change", (e) => callTool("suite_update_config", { key, value: fn(e) }).then(() => toast(msg)));
    const num = (e) => Number(e.target.value), chk = (e) => e.target.checked, trm = (e) => e.target.value.trim();
    cfg("fs-mode", "modules.fswarm.mode", "fswarm mode saved");
    cfg("fs-thresh", "modules.fswarm.low_quota_threshold_pct", "Threshold updated", num);
    cfg("fs-agx-mode", "modules.fswarm.agx_feature_mode", "AGX feature mode saved");
    cfg("fs-agx-model", "modules.fswarm.agx_model", "AGX model saved", trm);
    cfg("fs-agx-tool", "modules.fswarm.agx_tool", "AGX tool saved", trm);
    cfg("fs-wake", "modules.fswarm.auto_wake_nodes", "Auto-wake updated", chk);
    cfg("fs-qg", "modules.fswarm.quality_guard", "Quality guard updated", chk);
    cfg("fs-strict", "modules.fswarm.strict_zero_host", "Strict zero-host updated", chk);
    cfg("fs-pane", "modules.fswarm.write_swarm_pane", "Swarm pane updated", chk);
    c.querySelectorAll("[data-fs-backend]").forEach((cb) => cb.addEventListener("change", (e) => callTool("suite_update_config", { key: `modules.fswarm.backends.${cb.dataset.fsBackend}`, value: e.target.checked }).then(() => toast(`${cb.dataset.fsBackend}: ${e.target.checked ? "ON" : "OFF"}`))));
    cfg("fs-paseo", "modules.fswarm.paseo_provider", "Paseo provider saved", trm);
    cfg("fs-wtool", "modules.fswarm.default_wake_tool", "Wake tool saved", trm);
    cfg("fs-dtool", "modules.fswarm.fleet_dispatch_tool", "Fleet dispatch tool saved", trm);
    cfg("fs-htool", "modules.fswarm.hermes_tool", "Hermes tool saved", trm);
    cfg("fs-load", "modules.fswarm.max_load_ratio", "Load ratio saved", num);
    cfg("sr-mode", "modules.swarm_review.default_mode", "Review mode saved");
    cfg("sr-shd", "modules.swarm_review.auto_deep_sharded_surfaces", "Shard threshold saved", num);
    cfg("sr-arch", "modules.swarm_review.archetype_override", "Archetype override saved", trm);
    cfg("sr-auto", "modules.swarm_review.auto_select_by_archetype", "Archetype auto-select updated", chk);
    cfg("sr-browser", "modules.swarm_review.enable_browser_checks", "Browser checks updated", chk);
    cfg("sr-monitor", "modules.swarm_review.enable_monitor", "Monitor setting updated", chk);
    cfg("sr-final", "modules.swarm_review.enable_final_reviewer", "Final reviewer updated", chk);
    cfg("sr-pane", "modules.swarm_review.write_swarm_pane", "Swarm UI plan.json updated", chk);
    cfg("sr-shots", "modules.swarm_review.screenshot_timeline", "Screenshot timeline updated", chk);
    cfg("sr-fork", "modules.swarm_review.allow_fork_workers", "Fork workers updated", chk);
    cfg("sr-hotswap", "modules.swarm_review.model_hotswap_on_quota", "Model hot-swap updated", chk);
    cfg("la-ha", "modules.swarm_review.live_adapters.ha.ssh_host", "HA SSH host saved", trm);
    cfg("la-hadev", "modules.swarm_review.live_adapters.ha_dev.ssh_host", "HA Dev SSH host saved", trm);
    cfg("la-jf", "modules.swarm_review.live_adapters.jellyfin.info_tool", "JF info tool saved", trm);
    cfg("la-adb", "modules.swarm_review.live_adapters.android.adb_host", "Android ADB host saved", trm);
    cfg("la-pkg", "modules.swarm_review.live_adapters.android.package_id", "Android package ID saved", trm);
    on("btn-sr-plan", "click", (e) => withBusy(e.currentTarget, async () => { const r = await bridge.callServerTool("suite_swarm_review_plan", { repo_path: "." }); if (r?.structuredContent) { setPlan({ mode: `${r.structuredContent.mode} / ${r.structuredContent.fswarm_mode}`, tasks: (r.structuredContent.phase1_audits || []).map((a) => ({ id: a.id, title: a.title, primary_backend: a.domain, requires_approval: false })) }); render(); toast("Swarm review planned"); } }));
    on("btn-sr-run", "click", () => bridge.sendMessage("/swarm-review").then(() => toast("Started /swarm-review")));
  }

  return { renderSwarmTab, bindSwarmHandlers };
}
