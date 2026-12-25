/**
 * FaserF AGY Suite v1.3 MCP App UI controller (8 tabs, FE->BE log bridge, opt-in GitHub Issue Reporter, @faserf/tokens v10).
 */
export function bootSuiteApp(createBridge) {
  const bridge = createBridge({ name: "FaserF AGY Suite", version: "1.4.0" });
  let state = null;
  let activeTab = "overview";
  let skillQuery = "";
  let lastPlan = null;
  let lastDoctor = null;
  let optPreview = null;
  let pendingAuthUrl = "";
  let pollTimer = null;
  let logRows = [];
  let logJsonl = "";
  let logOrigin = "";
  let logLevel = "";
  let issueDrafts = [];
  let deviceState = null;
  const feQueue = [];

  const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const toast = (msg, isErr = false) => {
    const el = document.getElementById("toast");
    if (!el) return;
    el.textContent = msg;
    el.className = isErr ? "show err" : "show";
    clearTimeout(el._t);
    el._t = setTimeout(() => { el.className = ""; }, isErr ? 4200 : 2400);
  };
  const caps = () => bridge.getHostCapabilities() || {};
  const canMsg = () => Boolean(caps().message);
  const canCtx = () => Boolean(caps().updateModelContext);

  const flushFeLogs = () => {
    if (!feQueue.length || !state) return;
    const batch = feQueue.splice(0, 20);
    bridge.callServerTool("suite_logs_ingest", { events: batch }).catch(() => {});
  };
  const pushFeLog = (level, message, errorType = "", stack = "") => {
    feQueue.push({ level, source: "suite-ui", message: String(message || ""), error_type: errorType, stack: String(stack || "").slice(0, 2000) });
    if (feQueue.length > 20) feQueue.shift();
  };
  window.addEventListener("error", (ev) => pushFeLog("error", ev.message || "UI error", "WindowError", ev.error?.stack || ""));
  window.addEventListener("unhandledrejection", (ev) => pushFeLog("error", ev.reason?.message || String(ev.reason || "Unhandled rejection"), "UnhandledRejection", ev.reason?.stack || ""));
  setInterval(flushFeLogs, 2000);

  const callTool = async (name, args = {}) => {
    try {
      const res = await bridge.callServerTool(name, args);
      if (res?.isError) {
        const msg = res?.content?.[0]?.text || `Tool error: ${name}`;
        pushFeLog("warning", msg, "ToolError");
        toast(msg, true);
        return res;
      }
      if (res?.structuredContent?.config) { state = res.structuredContent; render(); }
      return res;
    } catch (err) {
      const msg = err?.message || String(err);
      pushFeLog("error", `${name}: ${msg}`, "BridgeError", err?.stack || "");
      toast(msg, true);
      return { isError: true };
    }
  };

  const switchTab = (tab) => {
    activeTab = tab;
    document.querySelectorAll("#tabs button").forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
    if (tab === "logs") refreshLogsAndIssues();
    render();
  };

  const refreshLogsAndIssues = async () => {
    const lr = await bridge.callServerTool("suite_logs_get", { limit: 60, origin: logOrigin, level: logLevel }).catch(() => null);
    if (lr?.structuredContent) { logRows = lr.structuredContent.logs || []; logJsonl = lr.structuredContent.jsonl || ""; }
    const ir = await bridge.callServerTool("suite_issues_status", {}).catch(() => null);
    if (ir?.structuredContent) { issueDrafts = ir.structuredContent.drafts || []; state.issue_reporter = ir.structuredContent; }
    render();
  };

  const renderDoctorRows = () => {
    if (!lastDoctor?.checks) return "";
    return Object.entries(lastDoctor.checks).map(([k, v]) => {
      const ok = Boolean(v?.ok);
      const meta = v?.http_status ? `HTTP ${v.http_status}${v.latency_ms ? ` · ${v.latency_ms}ms` : ""}` : (v?.online !== undefined ? `${v.online}/${v.total} online` : (v?.count !== undefined ? `${v.count}` : (v?.error || "")));
      return `<div class="row"><span><strong>${esc(k.toUpperCase())}</strong> <span class="muted">${esc(meta)}</span></span><span class="pill ${ok ? "ok" : "warn"}">${ok ? "OK" : esc(v?.error || "ERR")}</span></div>`;
    }).join("");
  };

  function renderOverview(cfg, mods, auth, skills, onCount) {
    const fs = state.fswarm || {};
    const ir = state.issue_reporter || {};
    const statusJson = JSON.stringify({ statusLine: { command: "python3 ~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py statusline", stack_with_default: true } }, null, 2);
    return `<div class="kpi-grid">
      <div class="kpi faserf-glass-refractive"><span class="muted">Skills Active</span><strong class="faserf-num">${onCount} / ${Object.keys(skills).length}</strong></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">/fswarm Mode</span><strong>${esc(fs.effective_mode === "zero_host_dag" ? "Zero-Host DAG" : "Hybrid Swarm")}</strong></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">Fleet Nodes</span><strong class="faserf-num">${(state.fleet_nodes || []).length}</strong></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">Issue Reporter</span><strong>${ir.enabled ? esc(ir.mode) : "OFF (opt-in)"}</strong></div>
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Live Health Check (Doctor)</strong><button class="primary" id="btn-doctor">Run Doctor</button></div>${renderDoctorRows() || '<div class="muted" style="padding-top:4px">Click "Run Doctor" to probe all backends, logging &amp; GitHub issue reporter.</div>'}</div>
    <div class="card faserf-glass-refractive">
      <div class="row"><span>Prompt Optimizer (OmniRoute)</span><span class="pill ${mods.prompt_optimizer.enabled ? "ok" : ""}">${mods.prompt_optimizer.enabled ? "ON" : "OFF"}</span></div>
      <div class="row"><span>Quota Fallback</span><span class="pill ${mods.relay.mode === "off" ? "ok" : "warn"}">${mods.relay.mode === "off" ? "Standby" : esc(mods.relay.mode)}</span></div>
      <div class="row"><span>HA OIDC SSO</span><span class="pill ${auth.oidc.signed_in ? "ok" : "warn"}">${auth.oidc.signed_in ? esc(auth.oidc.subject || "Signed in") : "Not signed in"}</span></div>
      <div class="row"><span>agy CLI statusLine</span><button class="ghost" id="btn-copy-sl">Copy JSON</button></div>
      <pre class="code-box">${esc(statusJson)}</pre>
    </div>`;
  }

  function renderSwarm(mods) {
    const fs = state.fswarm || {}, fm = mods.fswarm || { mode: "hybrid", low_quota_threshold_pct: 15, auto_wake_nodes: true }, nodes = state.fleet_nodes || [];
    const planHtml = lastPlan ? `<div class="card faserf-glass-refractive"><div class="row"><strong>Last Plan (${esc(lastPlan.mode)})</strong><span class="pill ok">${(lastPlan.tasks || []).length} task(s)</span></div>${(lastPlan.tasks || []).map((t) => `<div class="row"><span><strong>${esc(t.id)}</strong> ${esc(t.title)}</span><span class="pill ${t.requires_approval ? "warn" : "info"}">${esc(t.primary_backend)}${t.target_node ? ":" + esc(t.target_node) : ""}</span></div>`).join("")}</div>` : "";
    return `<div class="card faserf-glass-refractive">
      <div class="row"><span>Execution Mode</span><select id="fs-mode"><option value="hybrid" ${fm.mode === "hybrid" ? "selected" : ""}>Hybrid (AGY Swarm + Fleet)</option><option value="zero_host_dag" ${fm.mode === "zero_host_dag" ? "selected" : ""}>Zero-Host-Token DAG</option></select></div>
      <div class="row"><span>Auto-switch to DAG below quota (%)</span><input id="fs-thresh" type="number" min="0" max="100" value="${esc(fm.low_quota_threshold_pct ?? 15)}" style="width:76px" /></div>
      <div class="row"><span>Auto-wake sleeping fleet nodes</span><input type="checkbox" id="fs-wake" ${fm.auto_wake_nodes ? "checked" : ""} /></div>
      <div class="row"><span>Paseo Provider</span><input id="fs-paseo" value="${esc(fm.paseo_provider || "")}" placeholder="e.g. opencode/auto" style="width:220px" /></div>
      <div class="row"><span>Default Wake Tool (MCPHub)</span><input id="fs-wtool" value="${esc(fm.default_wake_tool || "")}" placeholder="optional wake tool name" style="width:220px" /></div>
      <div class="row"><span>Fleet Dispatch Tool (MCPHub)</span><input id="fs-dtool" value="${esc(fm.fleet_dispatch_tool || "")}" placeholder="optional fleet dispatch tool" style="width:220px" /></div>
      <div class="row"><span>Hermes Tool (MCPHub)</span><input id="fs-htool" value="${esc(fm.hermes_tool || "")}" placeholder="optional delegate tool name" style="width:220px" /></div>
      <div class="row"><span>Max Load Ratio (CPU × N)</span><input id="fs-load" type="number" min="1" max="32" step="0.5" value="${esc(fm.max_load_ratio ?? 4)}" style="width:76px" /></div>
      <div class="row"><span>Last Run</span><span class="muted">${fs.last_run ? `${esc(fs.last_run.mode)} (${(fs.last_run.results || []).length} external)` : "none yet"}</span></div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>/swarm-review (Modular 7+2 Pillars)</strong><span class="pill ok">Official Pattern</span></div>
      <div class="row"><span>Default Mode</span><select id="sr-mode"><option value="autopilot" ${(mods.swarm_review?.default_mode || "autopilot") === "autopilot" ? "selected" : ""}>Autopilot (Audit→Plan→Fix→Verify)</option><option value="confirm-plan" ${mods.swarm_review?.default_mode === "confirm-plan" ? "selected" : ""}>Confirm Plan</option><option value="audit-only" ${mods.swarm_review?.default_mode === "audit-only" ? "selected" : ""}>Audit Only</option></select></div>
      <div class="row"><span>Auto-select pillars by archetype</span><input type="checkbox" id="sr-auto" ${mods.swarm_review?.auto_select_by_archetype !== false ? "checked" : ""} /></div>
      <div class="row"><span>Browser / Motion Checks (Playwright)</span><input type="checkbox" id="sr-browser" ${mods.swarm_review?.enable_browser_checks !== false ? "checked" : ""} /></div>
      <div class="row"><span>Stall Monitor (swarm_monitor cron)</span><input type="checkbox" id="sr-monitor" ${mods.swarm_review?.enable_monitor !== false ? "checked" : ""} /></div>
      <div class="row"><span>Independent Final Reviewer Gate</span><input type="checkbox" id="sr-final" ${mods.swarm_review?.enable_final_reviewer !== false ? "checked" : ""} /></div>
      <div class="row"><span>Live Adapters (HA / Jellyfin / Seerr)</span><span class="muted">HA: ${mods.swarm_review?.live_adapters?.ha?.ssh_host || "unset"} · JF: ${mods.swarm_review?.live_adapters?.jellyfin?.info_tool ? "on" : "unset"}</span></div>
      <div class="actions"><button class="ghost" id="btn-sr-plan">Preview Plan</button>${canMsg() ? '<button class="primary" id="btn-sr-run">Start /swarm-review</button>' : ""}</div>
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Configured Fleet Nodes (${nodes.length})</strong><button class="ghost" id="btn-fleet-probe">Probe</button></div>
      ${nodes.map((n) => `<div class="row"><span><strong>${esc(n.name)}</strong> <span class="muted">${esc(n.url)} (${esc(n.role || "worker")}${(n.domains || []).length ? " · " + esc(n.domains.join(",")) : ""})</span></span><span class="actions-inline"><span class="pill ${n.require_approval ? "warn" : "ok"}">${n.require_approval ? "approval" : "ready"}</span><button class="ghost" data-del-node="${esc(n.name)}">Del</button></span></div>`).join("") || '<div class="muted">No fleet nodes configured.</div>'}
      <div class="row" style="flex-wrap:wrap"><input id="fn-name" placeholder="name" style="width:90px" /><input id="fn-url" placeholder="Base URL" style="flex:1;min-width:140px" /><input id="fn-role" value="worker" style="width:74px" /><input id="fn-dom" placeholder="domains (ha,heavy)" style="width:120px" /><input id="fn-wake" placeholder="wake_tool" style="width:120px" /><label class="muted"><input type="checkbox" id="fn-appr" /> gate</label><button class="primary" id="btn-fn-save">Save</button></div>
    </div>
    <div class="card faserf-glass-refractive"><textarea id="fs-goal" rows="2" placeholder="Update HA integration diagnostics; Triage OmniRoute logs"></textarea><div class="actions"><button class="ghost" id="btn-fs-plan">Plan</button><button class="primary" id="btn-fs-dry">Dry-Run</button>${canMsg() ? '<button class="ghost" id="btn-fs-chat">Chat</button><button class="ghost" id="btn-fs-bg">Background</button>' : ""}</div></div>${planHtml}`;
  }

  function renderAuth(cfg, auth) {
    const svcs = [["mcphub", "MCPHub ($smart)", "mcphub_url"], ["omniroute", "OmniRoute (/v1)", "omniroute_url"], ["paseo", "Paseo", "paseo_url"], ["opencode", "OpenCode", "opencode_url"], ["vector", "Vector Memory", "embed_url"]];
    const oidcPending = pendingAuthUrl ? `<div class="muted" style="margin-top:6px">Remote/headless? Paste callback URL or code:</div><div class="row"><input id="oidc-cb" placeholder="Paste callback URL or code" style="flex:1" /><button class="primary" id="btn-oidc-complete">Complete</button></div>` : "";
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>HA OIDC SSO (PKCE Web Login)</strong><span class="actions-inline">${auth.oidc.signed_in ? '<button class="ghost" id="btn-oidc-out">Sign out</button>' : ""}<button class="primary" id="btn-oidc">${auth.oidc.signed_in ? "Re-auth" : "Sign in with HA"}</button></span></div><div class="row"><input id="oidc-issuer" placeholder="OIDC Issuer URL" value="${esc(cfg.services.oidc_issuer_url)}" style="flex:1" /><input id="oidc-cid" placeholder="Client ID / CIMD URL" value="${esc(cfg.services.oidc_client_id)}" style="flex:1" /></div>${oidcPending}</div>` +
      svcs.map(([k, label, ck]) => `<div class="card faserf-glass-refractive"><div class="row"><strong>${label}</strong><span class="actions-inline"><span class="pill ${auth.services[k]?.url_configured ? "ok" : ""}">${auth.services[k]?.url_configured ? "url ok" : "no url"}</span><span class="pill ${auth.services[k]?.has_token ? "ok" : ""}">${auth.services[k]?.has_token ? "token ok" : "no token"}</span></span></div><div class="row"><input id="url-${k}" placeholder="Base URL" value="${esc(cfg.services[ck])}" style="flex:1" /><input id="tok-${k}" type="password" placeholder="Token (blank = keep)" style="width:155px" /><button class="ghost" data-save-svc="${k}">Save</button></div></div>`).join("") +
      `<div class="card faserf-glass-refractive"><div class="row"><span>Verify all endpoints live</span><button class="primary" id="btn-doctor-auth">Test All</button></div>${renderDoctorRows()}</div>`;
  }

  function renderRelay(mods) {
    const prev = optPreview ? `<div class="muted" style="margin-top:8px">Preview: <strong>${esc(optPreview.reason || optPreview.model)}</strong> — ${esc(optPreview.text || "")}</div>` : "";
    return `<div class="card faserf-glass-refractive"><div class="row"><span><strong>Emergency 0%-Quota Fallback</strong></span><select id="relay-sel"><option value="off" ${mods.relay.mode === "off" ? "selected" : ""}>Standby (Off — normal AGY quota)</option><option value="omniroute" ${mods.relay.mode === "omniroute" ? "selected" : ""}>OmniRoute Relay</option><option value="paseo" ${mods.relay.mode === "paseo" ? "selected" : ""}>Paseo Relay</option></select></div><div class="muted">Standby = normal Antigravity answers with OmniRoute prompt optimization. Switch only when quota hits 0%.</div></div>
    <div class="card faserf-glass-refractive"><div class="row"><span>Daily Prompt Optimizer (auto/fast -&gt; auto/smart)</span><input type="checkbox" id="opt-en" ${mods.prompt_optimizer.enabled ? "checked" : ""} /></div><div class="row"><span>Caveman Compression (lossless)</span><input type="checkbox" id="opt-cave" ${mods.prompt_optimizer.caveman_mode ? "checked" : ""} /></div><textarea id="opt-input" rows="2" placeholder="Test live optimization..." style="margin-top:6px"></textarea><div class="actions"><button class="primary" id="btn-opt-test">Preview</button></div>${prev}</div>`;
  }

  function renderLogsAndIssues(mods) {
    const irCfg = mods.issue_reporter || { enabled: false, mode: "preview", repo: "FaserF/repo-template" };
    const irSt = state.issue_reporter || {};
    const ghAuth = irSt.auth || {};
    const devBox = deviceState ? `<div class="muted" style="margin-top:6px">Open <strong>${esc(deviceState.verification_uri)}</strong> and enter code <strong>${esc(deviceState.user_code)}</strong> <button class="ghost" id="btn-gh-poll">Check Approval</button></div>` : "";
    return `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Opt-In GitHub Issue Reporter</strong><input type="checkbox" id="ir-en" ${irCfg.enabled ? "checked" : ""} /></div>
      <div class="row"><span>Mode</span><select id="ir-mode"><option value="preview" ${irCfg.mode === "preview" ? "selected" : ""}>Preview (drafts only)</option><option value="comment_on_duplicate" ${irCfg.mode === "comment_on_duplicate" ? "selected" : ""}>Comment on Duplicate</option><option value="auto_submit" ${irCfg.mode === "auto_submit" ? "selected" : ""}>Auto Submit (leak-guard + dedup)</option></select></div>
      <div class="row"><span>Target Repo</span><input id="ir-repo" value="${esc(irCfg.repo)}" style="flex:1;max-width:240px" /><button class="ghost" id="btn-ir-repo">Save</button></div>
      <div class="row"><span>GitHub Auth</span><span class="pill ${ghAuth.authenticated ? "ok" : "warn"}">${ghAuth.authenticated ? `${esc(ghAuth.source)}${ghAuth.login ? " · " + esc(ghAuth.login) : ""}` : "Not signed in"}</span></div>
      <div class="row" style="flex-wrap:wrap"><input id="gh-pat" type="password" placeholder="Optional PAT (gh CLI auto-detected)" style="flex:1;min-width:170px" /><button class="ghost" id="btn-gh-pat">Save PAT</button><input id="gh-cid" placeholder="Device Flow Client ID" value="${esc(irCfg.github_device_client_id || "")}" style="width:140px" /><button class="ghost" id="btn-gh-dev">Device Login</button></div>${devBox}
      <div class="actions"><button class="ghost" id="btn-ir-prev">Generate Preview</button><button class="ghost" id="btn-ir-flush">Flush Outbox (${irSt.outbox_count || 0})</button></div>
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Issue Drafts (${issueDrafts.length})</strong><button class="ghost" id="btn-logs-ref">Refresh</button></div>
      ${issueDrafts.slice(0, 8).map((d) => `<div class="row"><span><strong>${esc(d.status)}</strong> ${esc(d.title)}</span><span class="actions-inline">${d.status === "preview" ? `<button class="primary" data-sub-draft="${esc(d.fingerprint)}">Submit</button>` : ""}${d.issue_url ? `<span class="pill ok">sent</span>` : ""}</span></div>`).join("") || '<div class="muted">No drafts yet.</div>'}
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Unified Logs (${logRows.length})</strong><span class="actions-inline"><select id="lg-orig"><option value="" ${!logOrigin ? "selected" : ""}>All</option><option value="backend" ${logOrigin === "backend" ? "selected" : ""}>BE</option><option value="frontend" ${logOrigin === "frontend" ? "selected" : ""}>FE</option></select><select id="lg-lvl"><option value="" ${!logLevel ? "selected" : ""}>Any</option><option value="warning" ${logLevel === "warning" ? "selected" : ""}>Warn+</option><option value="error" ${logLevel === "error" ? "selected" : ""}>Err+</option></select><button class="ghost" id="btn-lg-copy">JSONL</button><button class="ghost" id="btn-lg-clr">Clear</button></span></div>
      ${logRows.slice(-15).reverse().map((r) => `<div class="row"><span><span class="pill ${r.level === "error" || r.level === "critical" ? "warn" : ""}">${esc(r.origin === "frontend" ? "FE" : "BE")}·${esc(r.level)}</span> <strong>${esc(r.source)}</strong> <span class="muted">${esc(String(r.message || "").slice(0, 110))}</span></span></div>`).join("") || '<div class="muted">Log ring buffer empty.</div>'}
    </div>`;
  }

  function renderSkills(skills, onCount) {
    const rec = new Set(state.recommended_skills || []), q = skillQuery.trim().toLowerCase();
    const names = Object.keys(skills).sort().filter((k) => !q || k.toLowerCase().includes(q));
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>Skills (${onCount}/${Object.keys(skills).length})</strong><input id="sk-filter" placeholder="Filter skills..." value="${esc(skillQuery)}" style="width:160px" /><button class="ghost" id="btn-reset-sk">Reset</button></div></div><div class="skills-grid">${names.map((k) => `<label class="skill-item faserf-glass-refractive"><span>${esc(k)} ${rec.has(k) ? '<span class="accent-txt">★</span>' : ""}</span><input type="checkbox" data-skill="${esc(k)}" ${skills[k] ? "checked" : ""} /></label>`).join("")}</div>`;
  }

  function renderSsh(mods) {
    const hosts = state.ssh_hosts || [];
    return `<div class="card faserf-glass-refractive"><div class="row"><span>Preferred Transport</span><select id="tr-sel"><option value="mcphub-first" ${mods.fleet.prefer_transport === "mcphub-first" ? "selected" : ""}>MCPHub First</option><option value="ssh-first" ${mods.fleet.prefer_transport === "ssh-first" ? "selected" : ""}>Direct SSH First</option></select></div></div>
      <div class="card faserf-glass-refractive"><div class="row" style="flex-wrap:wrap"><input id="sh-alias" placeholder="alias" style="width:85px" /><input id="sh-host" placeholder="ssh host" style="flex:1;min-width:120px" /><input id="sh-role" value="node" style="width:80px" /><label class="muted"><input type="checkbox" id="sh-appr" /> gate</label><button class="primary" id="btn-sh-save">Save</button></div></div>
      <div class="card faserf-glass-refractive">${hosts.map((h) => `<div class="row"><span><strong>${esc(h.alias)}</strong> <span class="muted">(${esc(h.role)})</span></span><span class="actions-inline">${h.require_approval ? "" : `<button class="ghost" data-test-ssh="${esc(h.alias)}">Test</button>`}${canCtx() ? `<button class="ghost" data-attach-ssh="${esc(h.alias)}">@ssh</button>` : ""}${h.source === "config" ? `<button class="ghost" data-del-ssh="${esc(h.alias)}">Del</button>` : ""}<span class="pill ${h.require_approval ? "warn" : "ok"}">${h.require_approval ? "gate" : "ready"}</span></span></div>`).join("") || '<div class="muted">No SSH hosts discovered.</div>'}</div>`;
  }

  function renderTheme(mods) {
    const rs = mods.repo_scaffold || { enabled: true, template_repo: "FaserF/repo-template", default_visibility: "private" };
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>Auto Repo-Template Scaffolding (opt-out)</strong><input type="checkbox" id="rs-en" ${rs.enabled !== false ? "checked" : ""} /></div><div class="row"><span>Template Repository</span><input id="rs-tpl" value="${esc(rs.template_repo || "FaserF/repo-template")}" style="width:220px" /></div><div class="row"><span>Default Visibility</span><select id="rs-vis"><option value="private" ${rs.default_visibility !== "public" ? "selected" : ""}>private</option><option value="public" ${rs.default_visibility === "public" ? "selected" : ""}>public</option></select></div><div class="muted">When enabled, new repositories created inside AGY use this template by default (soft rule + CLI/MCP).</div></div>
      <div class="card faserf-glass-refractive"><div class="row"><span>Enable FaserF Themes (opt-out)</span><input type="checkbox" id="th-en" ${mods.theme.enabled ? "checked" : ""} /></div><div class="row"><span>Variant</span><select id="th-var"><option value="faserf-dark" ${mods.theme.variant === "faserf-dark" ? "selected" : ""}>FaserF Dark</option><option value="faserf-light" ${mods.theme.variant === "faserf-light" ? "selected" : ""}>FaserF Light</option><option value="faserf-oled" ${mods.theme.variant === "faserf-oled" ? "selected" : ""}>FaserF OLED</option></select></div><div class="row"><span>Mascot Scene</span><button class="ghost" id="btn-scene">Refresh Scene</button></div></div>`;
  }

  const runDoctorUi = async () => {
    toast("Running live health checks...");
    const r = await bridge.callServerTool("suite_doctor", {});
    if (r?.structuredContent) { lastDoctor = r.structuredContent; render(); toast(lastDoctor.ok ? "All core backends healthy" : "Some backends need attention", !lastDoctor.ok); }
  };

  function bindTabHandlers(c) {
    const on = (id, ev, fn) => { const el = document.getElementById(id); if (el) el.addEventListener(ev, fn); };
    on("btn-doctor", "click", runDoctorUi); on("btn-doctor-auth", "click", runDoctorUi); on("btn-fleet-probe", "click", runDoctorUi);
    on("btn-copy-sl", "click", () => { navigator.clipboard?.writeText(JSON.stringify({ statusLine: { command: "python3 ~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py statusline", stack_with_default: true } })).catch(() => {}); toast("statusLine JSON copied"); });
    on("fs-mode", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.mode", value: e.target.value }).then(() => toast("fswarm mode saved")));
    on("fs-thresh", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.low_quota_threshold_pct", value: Number(e.target.value) }).then(() => toast("Threshold updated")));
    on("fs-wake", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.auto_wake_nodes", value: e.target.checked }).then(() => toast("Auto-wake updated")));
    on("fs-paseo", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.paseo_provider", value: e.target.value.trim() }).then(() => toast("Paseo provider saved")));
    on("fs-wtool", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.default_wake_tool", value: e.target.value.trim() }).then(() => toast("Wake tool saved")));
    on("fs-dtool", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.fleet_dispatch_tool", value: e.target.value.trim() }).then(() => toast("Fleet dispatch tool saved")));
    on("fs-htool", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.hermes_tool", value: e.target.value.trim() }).then(() => toast("Hermes tool saved")));
    on("sr-mode", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.default_mode", value: e.target.value }).then(() => toast("Review mode saved")));
    on("sr-auto", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.auto_select_by_archetype", value: e.target.checked }).then(() => toast("Archetype auto-select updated")));
    on("sr-browser", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.enable_browser_checks", value: e.target.checked }).then(() => toast("Browser checks updated")));
    on("sr-monitor", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.enable_monitor", value: e.target.checked }).then(() => toast("Monitor setting updated")));
    on("sr-final", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.enable_final_reviewer", value: e.target.checked }).then(() => toast("Final reviewer updated")));
    on("btn-sr-plan", "click", async () => { const r = await bridge.callServerTool("suite_swarm_review_plan", { repo_path: "." }); if (r?.structuredContent) { lastPlan = { mode: r.structuredContent.fswarm_mode, tasks: (r.structuredContent.phase1_audits || []).map((a) => ({ id: a.id, title: a.title, primary_backend: a.domain, requires_approval: false })) }; render(); toast("Swarm review planned"); } });
    on("btn-sr-run", "click", () => bridge.sendMessage("/swarm-review").then(() => toast("Started /swarm-review")));
    on("rs-en", "change", (e) => callTool("suite_update_config", { key: "modules.repo_scaffold.enabled", value: e.target.checked }).then(() => toast("Auto-scaffold updated")));
    on("rs-tpl", "change", (e) => callTool("suite_update_config", { key: "modules.repo_scaffold.template_repo", value: e.target.value.trim() }).then(() => toast("Template repo saved")));
    on("rs-vis", "change", (e) => callTool("suite_update_config", { key: "modules.repo_scaffold.default_visibility", value: e.target.value }).then(() => toast("Default visibility saved")));
    on("fs-load", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.max_load_ratio", value: Number(e.target.value) }).then(() => toast("Load ratio saved")));
    on("btn-fn-save", "click", () => { const n = document.getElementById("fn-name").value.trim(), u = document.getElementById("fn-url").value.trim(); if (!n || !u) return toast("Name and URL required", true); const doms = (document.getElementById("fn-dom")?.value || "").split(",").map((s) => s.trim()).filter(Boolean); callTool("suite_upsert_fleet_node", { name: n, url: u, role: document.getElementById("fn-role").value.trim() || "worker", domains: doms, wake_tool: (document.getElementById("fn-wake")?.value || "").trim(), require_approval: document.getElementById("fn-appr").checked }).then(() => toast(`Saved ${n}`)); });
    c.querySelectorAll("[data-del-node]").forEach((b) => b.addEventListener("click", () => callTool("suite_delete_fleet_node", { name: b.dataset.delNode }).then(() => toast(`Removed ${b.dataset.delNode}`))));
    on("btn-fs-plan", "click", async () => { const g = document.getElementById("fs-goal")?.value.trim(); if (!g) return toast("Enter a goal", true); const r = await callTool("suite_fswarm_plan", { goal: g }); if (r?.structuredContent) { lastPlan = r.structuredContent; render(); toast("Route planned"); } });
    on("btn-fs-dry", "click", async () => { const g = document.getElementById("fs-goal")?.value.trim(); if (!g) return toast("Enter a goal", true); const r = await callTool("suite_fswarm_dispatch", { goal: g, dry_run: true }); if (r?.structuredContent) { lastPlan = r.structuredContent; render(); toast("Dry-run done"); } });
    on("btn-fs-chat", "click", () => { const g = document.getElementById("fs-goal")?.value.trim(); if (g) bridge.sendMessage(`/fswarm ${g}`).then(() => toast("Sent to chat")); });
    on("btn-fs-bg", "click", () => { const g = document.getElementById("fs-goal")?.value.trim(); if (g) bridge.sendMessage(`/fswarm ${g}`, { target: "new" }).then(() => toast("Background swarm started")); });
    on("btn-oidc", "click", async () => { const issuer_url = document.getElementById("oidc-issuer").value.trim(), client_id = document.getElementById("oidc-cid").value.trim(); if (!issuer_url || !client_id) return toast("Issuer & Client ID required", true); await callTool("suite_update_config", { key: "services.oidc_issuer_url", value: issuer_url }); await callTool("suite_update_config", { key: "services.oidc_client_id", value: client_id }); const r = await callTool("suite_start_oidc_login", { issuer_url, client_id }); const u = r?.structuredContent?.oidc_flow?.auth_url; if (u) { pendingAuthUrl = u; bridge.openLink(u).catch(() => {}); render(); toast("Opened HA login"); clearInterval(pollTimer); let t = 0; pollTimer = setInterval(async () => { t += 1; const st = await callTool("suite_get_config"); if (st?.structuredContent?.auth?.oidc?.signed_in || t > 36) { clearInterval(pollTimer); if (st?.structuredContent?.auth?.oidc?.signed_in) { pendingAuthUrl = ""; render(); toast("HA OIDC signed in!"); } } }, 2500); } });
    on("btn-oidc-complete", "click", async () => { const cb = document.getElementById("oidc-cb")?.value.trim(); if (!cb) return toast("Paste callback URL/code", true); const r = await callTool("suite_complete_oidc_login", { callback_input: cb }); if (!r?.isError) { pendingAuthUrl = ""; clearInterval(pollTimer); render(); toast("HA OIDC signed in!"); } });
    on("btn-oidc-out", "click", () => { pendingAuthUrl = ""; clearInterval(pollTimer); callTool("suite_oidc_logout").then(() => toast("Signed out")); });
    c.querySelectorAll("[data-save-svc]").forEach((btn) => btn.addEventListener("click", () => { const s = btn.dataset.saveSvc; callTool("suite_set_service_cred", { service: s, url: document.getElementById(`url-${s}`).value.trim(), token: document.getElementById(`tok-${s}`).value.trim() }).then((r) => { if (!r?.isError) toast(`Saved ${s}`); }); }));
    on("relay-sel", "change", (e) => callTool("suite_set_relay_mode", { mode: e.target.value }).then(() => toast("Fallback updated")));
    on("opt-en", "change", (e) => callTool("suite_update_config", { key: "modules.prompt_optimizer.enabled", value: e.target.checked }).then(() => toast("Optimizer updated")));
    on("opt-cave", "change", (e) => callTool("suite_update_config", { key: "modules.prompt_optimizer.caveman_mode", value: e.target.checked }).then(() => toast("Caveman updated")));
    on("btn-opt-test", "click", async () => { const p = document.getElementById("opt-input")?.value.trim(); if (!p) return; const r = await bridge.callServerTool("suite_omniroute_optimize", { prompt: p }); optPreview = r?.structuredContent || { text: r?.content?.[0]?.text || "" }; render(); });
    on("ir-en", "change", (e) => callTool("suite_update_config", { key: "modules.issue_reporter.enabled", value: e.target.checked }).then(() => toast("Issue reporter toggled")));
    on("ir-mode", "change", (e) => callTool("suite_update_config", { key: "modules.issue_reporter.mode", value: e.target.value }).then(() => toast("Issue mode saved")));
    on("btn-ir-repo", "click", () => callTool("suite_update_config", { key: "modules.issue_reporter.repo", value: document.getElementById("ir-repo").value.trim() }).then(() => toast("Repo saved")));
    on("btn-gh-pat", "click", () => { const t = document.getElementById("gh-pat").value.trim(); if (!t) return toast("Enter PAT", true); callTool("suite_github_pat_save", { token: t }).then((r) => { if (!r?.isError) toast("GitHub PAT saved"); }); });
    on("btn-gh-dev", "click", async () => { const cid = document.getElementById("gh-cid").value.trim(); if (!cid) return toast("Device Flow Client ID required", true); await callTool("suite_update_config", { key: "modules.issue_reporter.github_device_client_id", value: cid }); const r = await callTool("suite_github_device_start", { client_id: cid }); if (r?.structuredContent?.user_code) { deviceState = r.structuredContent; bridge.openLink(deviceState.verification_uri).catch(() => {}); render(); } });
    on("btn-gh-poll", "click", async () => { if (!deviceState) return; const r = await callTool("suite_github_device_poll", { client_id: document.getElementById("gh-cid").value.trim(), device_code: deviceState.device_code }); if (r?.structuredContent?.config) { deviceState = null; render(); toast("GitHub connected!"); } else toast(r?.structuredContent?.error || "Still waiting..."); });
    on("btn-ir-prev", "click", async () => { const r = await bridge.callServerTool("suite_issues_preview", { error_type: "ManualPreview", message: "Redacted preview draft from Suite UI" }); if (r?.structuredContent?.drafts) { issueDrafts = r.structuredContent.drafts; render(); toast("Preview draft generated"); } });
    on("btn-ir-flush", "click", async () => { const r = await callTool("suite_issues_flush"); toast(`Flushed: ${r?.structuredContent?.submitted || 0} sent, ${r?.structuredContent?.remaining || 0} queued`); });
    c.querySelectorAll("[data-sub-draft]").forEach((b) => b.addEventListener("click", async () => { const r = await callTool("suite_issues_submit", { fingerprint: b.dataset.subDraft }); if (!r?.isError) { toast("GitHub issue submitted!"); refreshLogsAndIssues(); } }));
    on("btn-logs-ref", "click", refreshLogsAndIssues);
    on("lg-orig", "change", (e) => { logOrigin = e.target.value; refreshLogsAndIssues(); });
    on("lg-lvl", "change", (e) => { logLevel = e.target.value; refreshLogsAndIssues(); });
    on("btn-lg-copy", "click", () => { navigator.clipboard?.writeText(logJsonl).catch(() => {}); toast("JSONL copied"); });
    on("btn-lg-clr", "click", () => callTool("suite_logs_clear").then(() => { logRows = []; logJsonl = ""; render(); toast("Logs cleared"); }));
    on("sk-filter", "input", (e) => { skillQuery = e.target.value; render(); document.getElementById("sk-filter")?.focus(); });
    on("btn-reset-sk", "click", () => callTool("suite_reset_skills").then(() => toast("Skills reset")));
    c.querySelectorAll("[data-skill]").forEach((cb) => cb.addEventListener("change", (e) => callTool("suite_toggle_skill", { name: cb.dataset.skill, enabled: e.target.checked }).then(() => toast(`${cb.dataset.skill}: ${e.target.checked ? "ON" : "OFF"}`))));
    on("tr-sel", "change", (e) => callTool("suite_update_config", { key: "modules.fleet.prefer_transport", value: e.target.value }).then(() => toast("Transport updated")));
    on("btn-sh-save", "click", () => { const a = document.getElementById("sh-alias").value.trim(); if (!a) return toast("Alias required", true); callTool("suite_upsert_ssh_host", { alias: a, ssh_host: document.getElementById("sh-host").value.trim() || a, role: document.getElementById("sh-role").value.trim() || "node", require_approval: document.getElementById("sh-appr").checked }).then(() => toast(`Saved ${a}`)); });
    c.querySelectorAll("[data-del-ssh]").forEach((b) => b.addEventListener("click", () => callTool("suite_delete_ssh_host", { alias: b.dataset.delSsh }).then(() => toast(`Removed ${b.dataset.delSsh}`))));
    c.querySelectorAll("[data-test-ssh]").forEach((b) => b.addEventListener("click", async () => { const r = await bridge.callServerTool("suite_ssh_exec", { host: b.dataset.testSsh, command: "uptime" }); const sc = r?.structuredContent || {}; toast(sc.ok ? `${b.dataset.testSsh}: ${sc.output || "OK"}` : `${b.dataset.testSsh}: ${sc.error || "ERR"}`, !sc.ok); }));
    c.querySelectorAll("[data-attach-ssh]").forEach((btn) => btn.addEventListener("click", () => { const a = btn.dataset.attachSsh; bridge.updateModelContext([{ type: "text", text: `Use SSH host alias '${a}' via suite_ssh_exec or suite_cli.py ssh.`, _meta: { "com.google.antigravity/ui": { label: `@ssh:${a}`, description: `Attach SSH target ${a}` } } }]).then(() => toast(`Attached @ssh:${a}`)); }));
    on("th-en", "change", (e) => callTool("suite_update_config", { key: "modules.theme.enabled", value: e.target.checked }).then(() => toast("Theme updated")));
    on("th-var", "change", (e) => { const v = e.target.value; bridge.applyDocumentTheme(v.includes("light") ? "light" : "dark"); callTool("suite_update_config", { key: "modules.theme.variant", value: v }).then(() => toast("Variant saved")); });
    on("btn-scene", "click", () => callTool("suite_refresh_theme_scene").then(() => toast("Scene refreshed")));
  }

  function render() {
    if (!state) return;
    const cfg = state.config, mods = cfg.modules, auth = state.auth, skills = state.skills || {}, onCount = Object.values(skills).filter(Boolean).length;
    const ob = document.getElementById("opt-badge"), fb = document.getElementById("fleet-badge"), rb = document.getElementById("relay-badge");
    if (ob) { ob.textContent = `Opt: ${mods.prompt_optimizer.enabled ? "ON" : "OFF"}`; ob.className = "pill " + (mods.prompt_optimizer.enabled ? "ok" : ""); }
    if (fb) fb.textContent = `Fleet: ${(state.fleet_nodes || []).length}`;
    if (rb) { rb.textContent = mods.relay.mode === "off" ? "Fallback: Standby" : `Fallback: ${mods.relay.mode}`; rb.className = "pill " + (mods.relay.mode === "off" ? "ok" : "warn"); }
    const c = document.getElementById("content");
    if (!c) return;
    const views = { overview: () => renderOverview(cfg, mods, auth, skills, onCount), swarm: () => renderSwarm(mods), auth: () => renderAuth(cfg, auth), relay: () => renderRelay(mods), logs: () => renderLogsAndIssues(mods), skills: () => renderSkills(skills, onCount), ssh: () => renderSsh(mods), theme: () => renderTheme(mods) };
    c.innerHTML = (views[activeTab] || views.overview)();
    bindTabHandlers(c);
  }

  document.getElementById("tabs")?.addEventListener("click", (e) => { const btn = e.target.closest("button[data-tab]"); if (btn) switchTab(btn.dataset.tab); });
  document.getElementById("opt-badge")?.addEventListener("click", () => switchTab("relay"));
  document.getElementById("fleet-badge")?.addEventListener("click", () => switchTab("swarm"));
  document.getElementById("relay-badge")?.addEventListener("click", () => switchTab("relay"));
  bridge.onToolInput?.(() => { const c = document.getElementById("content"); if (c && !state) c.setAttribute("aria-busy", "true"); });
  bridge.onToolResult((res) => { if (res?.structuredContent?.config) { state = res.structuredContent; document.getElementById("content")?.removeAttribute("aria-busy"); render(); } });
  bridge.connect().then(() => callTool("suite_get_config")).catch((err) => { const c = document.getElementById("content"); if (c) c.innerHTML = `<div class="card muted">Failed to connect: ${esc(err?.message || err)}</div>`; });
}
