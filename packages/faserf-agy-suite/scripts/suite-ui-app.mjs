/**
 * FaserF AGY Suite v1.4 MCP App UI controller (8 tabs, FE->BE log bridge, opt-in GitHub Issue Reporter, @faserf/tokens v10).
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
  let deviceState = null, fleetProbe = null, logsLoading = false, logsError = "", themeApplied = false;
  let statsData = null, statsLoading = false, statsError = "";
  const statsFilters = { range: "24h", category: "", backend: "", status: "", repo: "" };
  const feQueue = [];

  const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => ({ "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]));
  const setSafeHtml = (el, html) => {
    if (!el) return;
    if (typeof DOMParser === "undefined") { el.textContent = ""; return; }
    const doc = new DOMParser().parseFromString(String(html || ""), "text/html");
    doc.body.querySelectorAll("script,iframe,object,embed,link,meta,base").forEach((n) => n.remove());
    doc.body.querySelectorAll("*").forEach((n) => {
      for (const a of Array.from(n.attributes)) {
        const k = a.name.toLowerCase();
        if (k.startsWith("on") || k === "srcdoc" || ((k === "href" || k === "src") && /^\s*(?:javascript|vbscript|data):/i.test(a.value))) n.removeAttribute(a.name);
      }
    });
    el.replaceChildren(...doc.body.childNodes);
  };
  const runSuiteVt = (fn) => {
    const rm = typeof window !== "undefined" && window.matchMedia?.("(prefers-reduced-motion: reduce)").matches;
    if (rm || typeof document.startViewTransition !== "function") { fn(); return; }
    try { document.startViewTransition(fn); } catch { fn(); }
  };
  const syncTabThumb = () => {
    const nav = document.getElementById("tabs");
    const active = nav?.querySelector("[role='tab'][aria-selected='true']");
    if (!nav || !active || !active.offsetWidth) return;
    nav.style.setProperty("--tx", `${active.offsetLeft}px`);
    nav.style.setProperty("--ty", `${active.offsetTop}px`);
    nav.style.setProperty("--tw", `${active.offsetWidth}px`);
    nav.style.setProperty("--th", `${active.offsetHeight}px`);
    nav.dataset.thumbReady = "true";
  };
  const statsUi = typeof createStatsHelpers === "function" ? createStatsHelpers(esc) : null;
  const toast = (msg, isErr = false) => {
    const el = document.getElementById("toast");
    if (!el) return;
    el.setAttribute("role", isErr ? "alert" : "status"); el.setAttribute("aria-live", isErr ? "assertive" : "polite");
    el.textContent = msg; el.className = isErr ? "show err" : "show";
    clearTimeout(el._t); el._t = setTimeout(() => { el.className = ""; }, isErr ? 4200 : 2400);
  };
  const applySavedTheme = (st) => {
    const v = st?.config?.modules?.theme?.variant;
    if (v && st?.config?.modules?.theme?.enabled !== false) bridge.applyDocumentTheme(v);
  };
  const withBusy = async (btn, fn) => {
    if (btn?.disabled) return;
    if (btn) { btn.disabled = true; btn.setAttribute("aria-busy", "true"); }
    try { return await fn(); } finally { if (btn?.isConnected) { btn.disabled = false; btn.removeAttribute("aria-busy"); } }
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
  const logFlushTimer = setInterval(flushFeLogs, 2000);
  window.addEventListener("pagehide", () => { clearInterval(pollTimer); pollTimer = null; clearInterval(logFlushTimer); });

  const callTool = async (name, args = {}, { silent = false } = {}) => {
    try {
      const res = await bridge.callServerTool(name, args);
      if (res?.isError) {
        const msg = res?.content?.[0]?.text || `Tool error: ${name}`;
        pushFeLog("warning", msg, "ToolError"); if (!silent) toast(msg, true); return res;
      }
      if (res?.structuredContent?.config) { state = res.structuredContent; if (!themeApplied) { applySavedTheme(state); themeApplied = true; } if (!silent) render(); }
      return res;
    } catch (err) {
      const msg = err?.message || String(err);
      pushFeLog("error", `${name}: ${msg}`, "BridgeError", err?.stack || ""); if (!silent) toast(msg, true); return { isError: true };
    }
  };

  const refreshStats = async () => {
    statsLoading = true; statsError = "";
    if (["overview", "swarm", "logs"].includes(activeTab)) render();
    try {
      const r = await bridge.callServerTool("suite_stats_get", { ...statsFilters });
      if (r?.isError) statsError = r?.content?.[0]?.text || "Failed to load stats";
      else if (r?.structuredContent) statsData = r.structuredContent;
    } catch (err) {
      statsError = err?.message || String(err);
    }
    statsLoading = false;
    if (["overview", "swarm", "logs"].includes(activeTab)) render();
  };

  const setStatsFilter = (key, val) => {
    statsFilters[key] = val;
    refreshStats();
  };

  const switchTab = (tab, focusTab = false) => {
    runSuiteVt(() => {
      activeTab = tab;
      document.querySelectorAll("#tabs [role='tab']").forEach((b) => {
        const sel = b.dataset.tab === tab;
        b.classList.toggle("active", sel); b.setAttribute("aria-selected", sel ? "true" : "false"); b.setAttribute("tabindex", sel ? "0" : "-1");
        if (sel && focusTab) b.focus();
      });
      syncTabThumb();
      document.getElementById("content")?.setAttribute("aria-labelledby", `tab-${tab}`);
      if (tab === "logs") refreshLogsAndIssues();
      if (["overview", "swarm", "logs"].includes(tab) && !statsData && !statsLoading) refreshStats();
      render();
    });
  };

  const refreshLogsAndIssues = async () => {
    logsLoading = true; logsError = ""; if (activeTab === "logs") render();
    const [lr, ir] = await Promise.all([
      bridge.callServerTool("suite_logs_get", { limit: 60, origin: logOrigin, level: logLevel }).catch((err) => ({ isError: true, error: err?.message || String(err) })),
      bridge.callServerTool("suite_issues_status", {}).catch((err) => ({ isError: true, error: err?.message || String(err) })),
    ]);
    logsLoading = false; const errs = [];
    if (lr?.structuredContent) { logRows = lr.structuredContent.logs || []; logJsonl = lr.structuredContent.jsonl || ""; }
    else if (lr?.isError) errs.push(lr.error || lr.content?.[0]?.text || "Failed to load logs");
    if (ir?.structuredContent) { issueDrafts = ir.structuredContent.drafts || []; if (state) state.issue_reporter = ir.structuredContent; }
    else if (ir?.isError) errs.push(ir.error || ir.content?.[0]?.text || "Failed to load issues");
    if (errs.length) { logsError = errs.join(" · "); toast(logsError, true); }
    if (activeTab === "logs") render();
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
    ${statsUi ? statsUi.renderOverviewStats(statsData, statsFilters, statsLoading, statsError) : ""}
    <div class="card faserf-glass-refractive">
      <div class="row"><span>Prompt Optimizer (OmniRoute)</span><span class="pill ${mods.prompt_optimizer.enabled ? "ok" : ""}">${mods.prompt_optimizer.enabled ? "ON" : "OFF"}</span></div>
      <div class="row"><span>Quota Fallback</span><span class="pill ${mods.relay.mode === "off" ? "ok" : "warn"}">${mods.relay.mode === "off" ? "Standby" : esc(mods.relay.mode)}</span></div>
      <div class="row"><span>HA OIDC SSO</span><span class="pill ${auth.oidc.signed_in ? "ok" : "warn"}">${auth.oidc.signed_in ? esc(auth.oidc.subject || "Signed in") : "Not signed in"}</span></div>
      <div class="row"><span>agy CLI statusLine</span><button class="ghost" id="btn-copy-sl">Copy JSON</button></div>
      <pre class="code-box">${esc(statusJson)}</pre>
    </div>`;
  }

  const renderFleetProbeRows = () => {
    if (!fleetProbe) return "";
    if (fleetProbe.error) return `<div class="row"><span class="muted">Probe error: ${esc(fleetProbe.error)}</span><span class="pill warn">ERR</span></div>`;
    const list = fleetProbe.nodes || [];
    if (!list.length) return '<div class="muted" style="padding:4px 0">Probe returned no fleet nodes.</div>';
    return `<div style="padding-top:4px">${list.map((n) => { const ok = Boolean(n.online ?? n.ok); const meta = [n.state || "", n.transport || "", n.detail || ""].filter(Boolean).join(" · "); return `<div class="row"><span><strong>${esc(n.name || n.node || "node")}</strong> <span class="muted">${esc(meta)}</span></span><span class="pill ${ok ? "ok" : "warn"}">${ok ? "ONLINE" : esc(n.state || "OFFLINE")}</span></div>`; }).join("")}</div>`;
  };

  function renderSwarm(mods) {
    const fs = state.fswarm || {}, fm = mods.fswarm || { mode: "hybrid", low_quota_threshold_pct: 15, auto_wake_nodes: true }, nodes = state.fleet_nodes || [];
    const planHtml = lastPlan ? `<div class="card faserf-glass-refractive"><div class="row"><strong>Last Plan (${esc(lastPlan.mode)})</strong><span class="pill ok">${(lastPlan.tasks || []).length} task(s)</span></div>${(lastPlan.tasks || []).map((t) => `<div class="row"><span><strong>${esc(t.id)}</strong> ${esc(t.title)}</span><span class="pill ${t.requires_approval ? "warn" : "info"}">${esc(t.primary_backend)}${t.target_node ? ":" + esc(t.target_node) : ""}</span></div>`).join("")}</div>` : "";
    return `${statsUi ? statsUi.renderSwarmStats(statsData, statsFilters, statsLoading) : ""}<div class="card faserf-glass-refractive">
      <div class="row"><span>Execution Mode</span><select id="fs-mode" aria-label="Execution mode"><option value="hybrid" ${fm.mode === "hybrid" ? "selected" : ""}>Hybrid (AGY Swarm + Fleet)</option><option value="zero_host_dag" ${fm.mode === "zero_host_dag" ? "selected" : ""}>Zero-Host-Token DAG</option></select></div>
      <div class="row"><span>Auto-switch to DAG below quota (%)</span><input id="fs-thresh" aria-label="Low quota DAG threshold percent" type="number" min="0" max="100" value="${esc(fm.low_quota_threshold_pct ?? 15)}" style="width:76px" /></div>
      <div class="row"><span>Auto-wake sleeping fleet nodes</span><input type="checkbox" id="fs-wake" aria-label="Auto-wake sleeping fleet nodes" ${fm.auto_wake_nodes ? "checked" : ""} /></div>
      <div class="row"><span>Paseo Provider</span><input id="fs-paseo" aria-label="Paseo provider" value="${esc(fm.paseo_provider || "")}" placeholder="e.g. opencode/auto" style="width:220px" /></div>
      <div class="row"><span>Default Wake Tool (MCPHub)</span><input id="fs-wtool" aria-label="Default wake tool" value="${esc(fm.default_wake_tool || "")}" placeholder="optional wake tool name" style="width:220px" /></div>
      <div class="row"><span>Fleet Dispatch Tool (MCPHub)</span><input id="fs-dtool" aria-label="Fleet dispatch tool" value="${esc(fm.fleet_dispatch_tool || "")}" placeholder="optional fleet dispatch tool" style="width:220px" /></div>
      <div class="row"><span>Hermes Tool (MCPHub)</span><input id="fs-htool" aria-label="Hermes tool" value="${esc(fm.hermes_tool || "")}" placeholder="optional delegate tool name" style="width:220px" /></div>
      <div class="row"><span>Max Load Ratio (CPU × N)</span><input id="fs-load" aria-label="Max load ratio" type="number" min="1" max="32" step="0.5" value="${esc(fm.max_load_ratio ?? 4)}" style="width:76px" /></div>
      <div class="row"><span>Last Run</span><span class="muted">${fs.last_run ? `${esc(fs.last_run.mode)} (${(fs.last_run.results || []).length} external)` : "none yet"}</span></div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>/swarm-review (Modular 7+2 Pillars)</strong><span class="pill ok">Official Pattern</span></div>
      <div class="row"><span>Default Mode</span><select id="sr-mode" aria-label="Swarm review default mode"><option value="autopilot" ${(mods.swarm_review?.default_mode || "autopilot") === "autopilot" ? "selected" : ""}>Autopilot (Audit→Plan→Fix→Verify)</option><option value="confirm-plan" ${mods.swarm_review?.default_mode === "confirm-plan" ? "selected" : ""}>Confirm Plan</option><option value="audit-only" ${mods.swarm_review?.default_mode === "audit-only" ? "selected" : ""}>Audit Only</option></select></div>
      <div class="row"><span>Auto-select pillars by archetype</span><input type="checkbox" id="sr-auto" aria-label="Auto-select pillars by archetype" ${mods.swarm_review?.auto_select_by_archetype !== false ? "checked" : ""} /></div>
      <div class="row"><span>Browser / Motion Checks (Playwright)</span><input type="checkbox" id="sr-browser" aria-label="Enable browser checks" ${mods.swarm_review?.enable_browser_checks !== false ? "checked" : ""} /></div>
      <div class="row"><span>Stall Monitor (swarm_monitor cron)</span><input type="checkbox" id="sr-monitor" aria-label="Enable stall monitor" ${mods.swarm_review?.enable_monitor !== false ? "checked" : ""} /></div>
      <div class="row"><span>Independent Final Reviewer Gate</span><input type="checkbox" id="sr-final" aria-label="Enable independent final reviewer" ${mods.swarm_review?.enable_final_reviewer !== false ? "checked" : ""} /></div>
      <div class="row"><span>Swarm UI Overview (auto plan.json)</span><input type="checkbox" id="sr-pane" aria-label="Auto write swarm plan.json" ${mods.swarm_review?.write_swarm_pane !== false ? "checked" : ""} /></div>
      <div class="row"><span>Screenshot Timeline (UI workers)</span><input type="checkbox" id="sr-shots" aria-label="Enable screenshot timeline" ${mods.swarm_review?.screenshot_timeline !== false ? "checked" : ""} /></div>
      <div class="row"><span>Allow Fork Workers (fixers/reviewer)</span><input type="checkbox" id="sr-fork" aria-label="Allow fork workers" ${mods.swarm_review?.allow_fork_workers !== false ? "checked" : ""} /></div>
      <div class="row"><span>Model Hot-Swap on Quota</span><input type="checkbox" id="sr-hotswap" aria-label="Model hot-swap on quota" ${mods.swarm_review?.model_hotswap_on_quota !== false ? "checked" : ""} /></div>
      <div class="row"><span>Live Adapters (HA / Jellyfin / Seerr)</span><span class="muted">HA: ${esc(mods.swarm_review?.live_adapters?.ha?.ssh_host || "unset")} · JF: ${mods.swarm_review?.live_adapters?.jellyfin?.info_tool ? "on" : "unset"}</span></div>
      <div class="actions"><button type="button" class="ghost" id="btn-sr-plan">Preview Plan</button>${canMsg() ? '<button type="button" class="primary" id="btn-sr-run">Start /swarm-review</button>' : ""}</div>
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Configured Fleet Nodes (${nodes.length})</strong><button type="button" class="ghost" id="btn-fleet-probe">Probe</button></div>${renderFleetProbeRows()}
      ${nodes.map((n) => `<div class="row"><span><strong>${esc(n.name)}</strong> <span class="muted">${esc(n.url)} (${esc(n.role || "worker")}${(n.domains || []).length ? " · " + esc(n.domains.join(",")) : ""})</span></span><span class="actions-inline"><span class="pill ${n.require_approval ? "warn" : "ok"}">${n.require_approval ? "approval" : "ready"}</span><button type="button" class="ghost" data-del-node="${esc(n.name)}">Del</button></span></div>`).join("") || '<div class="muted">No fleet nodes configured.</div>'}
      <div class="row" style="flex-wrap:wrap"><input id="fn-name" aria-label="Fleet node name" placeholder="name" style="width:90px" /><input id="fn-url" aria-label="Fleet node base URL" placeholder="Base URL" style="flex:1;min-width:140px" /><input id="fn-role" aria-label="Fleet node role" value="worker" style="width:74px" /><input id="fn-dom" aria-label="Fleet node domains" placeholder="domains (ha,heavy)" style="width:120px" /><input id="fn-wake" aria-label="Fleet node wake tool" placeholder="wake_tool" style="width:120px" /><label class="muted"><input type="checkbox" id="fn-appr" /> gate</label><button type="button" class="primary" id="btn-fn-save">Save</button></div>
    </div>
    <div class="card faserf-glass-refractive"><textarea id="fs-goal" aria-label="Swarm goal" rows="2" placeholder="Update HA integration diagnostics; Triage OmniRoute logs"></textarea><div class="actions"><button type="button" class="ghost" id="btn-fs-plan">Plan</button><button type="button" class="primary" id="btn-fs-dry">Dry-Run</button>${canMsg() ? '<button type="button" class="ghost" id="btn-fs-chat">Chat</button><button type="button" class="ghost" id="btn-fs-bg">Background</button>' : ""}</div></div>${planHtml}`;
  }

  function renderAuth(cfg, auth) {
    const svcs = [["mcphub", "MCPHub ($smart)", "mcphub_url"], ["omniroute", "OmniRoute (/v1)", "omniroute_url"], ["paseo", "Paseo", "paseo_url"], ["opencode", "OpenCode", "opencode_url"], ["vector", "Vector Memory", "embed_url"]];
    const oidcPending = pendingAuthUrl ? `<div class="muted" style="margin-top:6px">Remote/headless? Paste callback URL or code:</div><div class="row"><input id="oidc-cb" aria-label="OIDC callback URL or code" placeholder="Paste callback URL or code" style="flex:1" /><button type="button" class="primary" id="btn-oidc-complete">Complete</button></div>` : "";
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>HA OIDC SSO (PKCE Web Login)</strong><span class="actions-inline">${auth.oidc.signed_in ? '<button type="button" class="ghost" id="btn-oidc-out">Sign out</button>' : ""}<button type="button" class="primary" id="btn-oidc">${auth.oidc.signed_in ? "Re-auth" : "Sign in with HA"}</button></span></div><div class="row"><input id="oidc-issuer" aria-label="OIDC issuer URL" placeholder="OIDC Issuer URL" value="${esc(cfg.services.oidc_issuer_url)}" style="flex:1" /><input id="oidc-cid" aria-label="OIDC client ID or CIMD URL" placeholder="Client ID / CIMD URL" value="${esc(cfg.services.oidc_client_id)}" style="flex:1" /></div>${oidcPending}</div>` +
      svcs.map(([k, label, ck]) => `<div class="card faserf-glass-refractive"><div class="row"><strong>${label}</strong><span class="actions-inline"><span class="pill ${auth.services[k]?.url_configured ? "ok" : ""}">${auth.services[k]?.url_configured ? "url ok" : "no url"}</span><span class="pill ${auth.services[k]?.has_token ? "ok" : ""}">${auth.services[k]?.has_token ? "token ok" : "no token"}</span></span></div><div class="row"><input id="url-${k}" aria-label="${label} base URL" placeholder="Base URL" value="${esc(cfg.services[ck])}" style="flex:1" /><input id="tok-${k}" aria-label="${label} token" type="password" placeholder="Token (blank = keep)" style="width:155px" /><button type="button" class="ghost" data-save-svc="${k}">Save</button></div></div>`).join("") +
      `<div class="card faserf-glass-refractive"><div class="row"><span>Verify all endpoints live</span><button type="button" class="primary" id="btn-doctor-auth">Test All</button></div>${renderDoctorRows()}</div>`;
  }

  function renderRelay(mods) {
    const prev = optPreview ? `<div class="muted" style="margin-top:8px">Preview: <strong>${esc(optPreview.reason || optPreview.model)}</strong> — ${esc(optPreview.text || "")}</div>` : "";
    return `<div class="card faserf-glass-refractive"><div class="row"><span><strong>Emergency 0%-Quota Fallback</strong></span><select id="relay-sel" aria-label="Emergency quota fallback mode"><option value="off" ${mods.relay.mode === "off" ? "selected" : ""}>Standby (Off — normal AGY quota)</option><option value="omniroute" ${mods.relay.mode === "omniroute" ? "selected" : ""}>OmniRoute Relay</option><option value="paseo" ${mods.relay.mode === "paseo" ? "selected" : ""}>Paseo Relay</option></select></div><div class="muted">Standby = normal Antigravity answers with OmniRoute prompt optimization. Switch only when quota hits 0%.</div></div>
    <div class="card faserf-glass-refractive"><div class="row"><span>Daily Prompt Optimizer (auto/fast -&gt; auto/smart)</span><input type="checkbox" id="opt-en" aria-label="Enable daily prompt optimizer" ${mods.prompt_optimizer.enabled ? "checked" : ""} /></div><div class="row"><span>Caveman Compression (lossless)</span><input type="checkbox" id="opt-cave" aria-label="Enable lossless caveman compression" ${mods.prompt_optimizer.caveman_mode ? "checked" : ""} /></div><textarea id="opt-input" aria-label="Prompt optimization test input" rows="2" placeholder="Test live optimization..." style="margin-top:6px"></textarea><div class="actions"><button type="button" class="primary" id="btn-opt-test">Preview</button></div>${prev}</div>`;
  }

  function renderLogsAndIssues(mods) {
    const irCfg = mods.issue_reporter || { enabled: false, mode: "preview", repo: "FaserF/repo-template" };
    const irSt = state.issue_reporter || {};
    const ghAuth = irSt.auth || {};
    const devBox = deviceState ? `<div class="muted" style="margin-top:6px">Open <strong>${esc(deviceState.verification_uri)}</strong> and enter code <strong>${esc(deviceState.user_code)}</strong> <button type="button" class="ghost" id="btn-gh-poll">Check Approval</button></div>` : "";
    const statusLine = logsLoading ? '<div class="muted" role="status" aria-live="polite" style="padding:4px 0">Loading logs &amp; drafts&hellip;</div>' : (logsError ? `<div class="row" role="alert"><span class="muted">${esc(logsError)}</span><span class="pill warn">ERR</span></div>` : "");
    return `${statsUi ? statsUi.renderLogsStats(statsData, statsFilters, statsLoading) : ""}<div class="card faserf-glass-refractive">
      <div class="row"><strong>Opt-In GitHub Issue Reporter</strong><input type="checkbox" id="ir-en" aria-label="Enable GitHub issue reporter" ${irCfg.enabled ? "checked" : ""} /></div>
      <div class="row"><span>Mode</span><select id="ir-mode" aria-label="Issue reporter mode"><option value="preview" ${irCfg.mode === "preview" ? "selected" : ""}>Preview (drafts only)</option><option value="comment_on_duplicate" ${irCfg.mode === "comment_on_duplicate" ? "selected" : ""}>Comment on Duplicate</option><option value="auto_submit" ${irCfg.mode === "auto_submit" ? "selected" : ""}>Auto Submit (leak-guard + dedup)</option></select></div>
      <div class="row"><span>Target Repo</span><input id="ir-repo" aria-label="Target GitHub repository" value="${esc(irCfg.repo)}" style="flex:1;max-width:240px" /><button type="button" class="ghost" id="btn-ir-repo">Save</button></div>
      <div class="row"><span>GitHub Auth</span><span class="pill ${ghAuth.authenticated ? "ok" : "warn"}">${ghAuth.authenticated ? `${esc(ghAuth.source)}${ghAuth.login ? " · " + esc(ghAuth.login) : ""}` : "Not signed in"}</span></div>
      <div class="row" style="flex-wrap:wrap"><input id="gh-pat" aria-label="Optional GitHub PAT" type="password" placeholder="Optional PAT (gh CLI auto-detected)" style="flex:1;min-width:170px" /><button type="button" class="ghost" id="btn-gh-pat">Save PAT</button><input id="gh-cid" aria-label="GitHub Device Flow client ID" placeholder="Device Flow Client ID" value="${esc(irCfg.github_device_client_id || "")}" style="width:140px" /><button type="button" class="ghost" id="btn-gh-dev">Device Login</button></div>${devBox}
      <div class="actions"><button type="button" class="ghost" id="btn-ir-prev">Generate Preview</button><button type="button" class="ghost" id="btn-ir-flush">Flush Outbox (${irSt.outbox_count || 0})</button></div>
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Issue Drafts (${issueDrafts.length})</strong><button type="button" class="ghost" id="btn-logs-ref">Refresh</button></div>${statusLine}
      ${issueDrafts.slice(0, 8).map((d) => `<div class="row"><span><strong>${esc(d.status)}</strong> ${esc(d.title)}</span><span class="actions-inline">${d.status === "preview" ? `<button type="button" class="primary" data-sub-draft="${esc(d.fingerprint)}">Submit</button>` : ""}${d.issue_url ? `<span class="pill ok">sent</span>` : ""}</span></div>`).join("") || '<div class="muted">No drafts yet.</div>'}
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Unified Logs (${logRows.length})</strong><span class="actions-inline"><select id="lg-orig" aria-label="Filter logs by origin"><option value="" ${!logOrigin ? "selected" : ""}>All</option><option value="backend" ${logOrigin === "backend" ? "selected" : ""}>BE</option><option value="frontend" ${logOrigin === "frontend" ? "selected" : ""}>FE</option></select><select id="lg-lvl" aria-label="Filter logs by level"><option value="" ${!logLevel ? "selected" : ""}>Any</option><option value="warning" ${logLevel === "warning" ? "selected" : ""}>Warn+</option><option value="error" ${logLevel === "error" ? "selected" : ""}>Err+</option></select><button type="button" class="ghost" id="btn-lg-copy">JSONL</button><button type="button" class="ghost" id="btn-lg-clr">Clear</button></span></div>
      ${logRows.slice(-15).reverse().map((r) => `<div class="row"><span><span class="pill ${r.level === "error" || r.level === "critical" ? "warn" : ""}">${esc(r.origin === "frontend" ? "FE" : "BE")}·${esc(r.level)}</span> <strong>${esc(r.source)}</strong> <span class="muted">${esc(String(r.message || "").slice(0, 110))}</span></span></div>`).join("") || '<div class="muted">Log ring buffer empty.</div>'}
    </div>`;
  }

  const renderSkillsGridItems = (skills, query) => {
    const rec = new Set(state.recommended_skills || []), q = query.trim().toLowerCase();
    return Object.keys(skills).sort().filter((k) => !q || k.toLowerCase().includes(q)).map((k) => `<label class="skill-item faserf-glass-refractive"><span>${esc(k)} ${rec.has(k) ? '<span class="accent-txt">★</span>' : ""}</span><input type="checkbox" data-skill="${esc(k)}" ${skills[k] ? "checked" : ""} /></label>`).join("");
  };

  function renderSkills(skills, onCount) {
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>Skills (${onCount}/${Object.keys(skills).length})</strong><input id="sk-filter" aria-label="Filter skills" placeholder="Filter skills..." value="${esc(skillQuery)}" style="width:160px" /><button type="button" class="ghost" id="btn-reset-sk">Reset</button></div></div><div class="skills-grid">${renderSkillsGridItems(skills, skillQuery)}</div>`;
  }

  function renderSsh(mods) {
    const hosts = state.ssh_hosts || [];
    const sc = state.config.ssh || {};
    return `<div class="card faserf-glass-refractive"><div class="row"><span>Preferred Transport</span><select id="tr-sel" aria-label="Preferred transport"><option value="mcphub-first" ${mods.fleet.prefer_transport === "mcphub-first" ? "selected" : ""}>MCPHub First</option><option value="ssh-first" ${mods.fleet.prefer_transport === "ssh-first" ? "selected" : ""}>Direct SSH First</option></select></div><div class="row" style="flex-wrap:wrap"><span class="muted">Connect timeout (s)</span><input id="ssh-ct" type="number" min="2" max="30" aria-label="SSH connect timeout seconds" value="${esc(sc.connect_timeout_s ?? 8)}" style="width:65px" /><span class="muted">Retries</span><input id="ssh-ret" type="number" min="1" max="5" aria-label="SSH retries" value="${esc(sc.retries ?? 2)}" style="width:60px" /></div></div>
      <div class="card faserf-glass-refractive"><div class="row" style="flex-wrap:wrap"><input id="sh-alias" aria-label="SSH host alias" placeholder="alias" style="width:80px" /><input id="sh-host" aria-label="SSH hostname" placeholder="ssh host" style="flex:1;min-width:110px" /><input id="sh-fb" aria-label="SSH fallback hosts" placeholder="fallback hosts (a,b)" style="width:130px" /><input id="sh-mcp" aria-label="SSH MCPHub tool" placeholder="mcphub tool" style="width:130px" /><input id="sh-role" aria-label="SSH host role" value="node" style="width:72px" /><label class="muted"><input type="checkbox" id="sh-appr" /> gate</label><button type="button" class="primary" id="btn-sh-save">Save</button></div></div>
      <div class="card faserf-glass-refractive">${hosts.map((h) => `<div class="row"><span><strong>${esc(h.alias)}</strong> <span class="muted">(${esc(h.role)})</span> ${(h.fallback_hosts || []).length ? `<span class="pill info">fb:${esc(h.fallback_hosts.length)}</span>` : ""} ${h.mcphub_tool ? `<span class="pill info">mcp</span>` : ""}</span><span class="actions-inline">${h.require_approval ? "" : `<button type="button" class="ghost" data-test-ssh="${esc(h.alias)}">Test</button>`}${canCtx() ? `<button type="button" class="ghost" data-attach-ssh="${esc(h.alias)}">@ssh</button>` : ""}${h.source === "config" ? `<button type="button" class="ghost" data-del-ssh="${esc(h.alias)}">Del</button>` : ""}<span class="pill ${h.require_approval ? "warn" : "ok"}">${h.require_approval ? "gate" : "ready"}</span></span></div>`).join("") || '<div class="muted">No SSH hosts discovered.</div>'}</div>`;
  }

  function renderTheme(mods) {
    const rs = mods.repo_scaffold || { enabled: true, template_repo: "FaserF/repo-template", default_visibility: "private" };
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>Auto Repo-Template Scaffolding (opt-out)</strong><input type="checkbox" id="rs-en" aria-label="Enable auto repo-template scaffolding" ${rs.enabled !== false ? "checked" : ""} /></div><div class="row"><span>Template Repository</span><input id="rs-tpl" aria-label="Template repository" value="${esc(rs.template_repo || "FaserF/repo-template")}" style="width:220px" /></div><div class="row"><span>Default Visibility</span><select id="rs-vis" aria-label="Default repository visibility"><option value="private" ${rs.default_visibility !== "public" ? "selected" : ""}>private</option><option value="public" ${rs.default_visibility === "public" ? "selected" : ""}>public</option></select></div><div class="muted">When enabled, new repositories created inside AGY use this template by default (soft rule + CLI/MCP).</div></div>
      <div class="card faserf-glass-refractive"><div class="row"><span>Enable FaserF Themes (opt-out)</span><input type="checkbox" id="th-en" aria-label="Enable FaserF themes" ${mods.theme.enabled ? "checked" : ""} /></div><div class="row"><span>Variant</span><select id="th-var" aria-label="Theme variant"><option value="faserf-dark" ${mods.theme.variant === "faserf-dark" ? "selected" : ""}>FaserF Dark</option><option value="faserf-light" ${mods.theme.variant === "faserf-light" ? "selected" : ""}>FaserF Light</option><option value="faserf-oled" ${mods.theme.variant === "faserf-oled" ? "selected" : ""}>FaserF OLED</option></select></div><div class="row"><span>Mascot Scene</span><button type="button" class="ghost" id="btn-scene">Refresh Scene</button></div></div>`;
  }

  const runDoctorUi = (e) => withBusy(e?.currentTarget, async () => {
    toast("Running live health checks...");
    const r = await bridge.callServerTool("suite_doctor", {});
    if (r?.structuredContent) { lastDoctor = r.structuredContent; render(); toast(lastDoctor.ok ? "All core backends healthy" : "Some backends need attention", !lastDoctor.ok); }
  });
  const bindSkillToggles = (root) => { root?.querySelectorAll("[data-skill]").forEach((cb) => cb.addEventListener("change", (e) => callTool("suite_toggle_skill", { name: cb.dataset.skill, enabled: e.target.checked }).then(() => toast(`${cb.dataset.skill}: ${e.target.checked ? "ON" : "OFF"}`)))); };

  function bindTabHandlers(c) {
    const on = (id, ev, fn) => { const el = document.getElementById(id); if (el) el.addEventListener(ev, fn); };
    statsUi?.bindStatsHandlers(c, {
      setFilter: setStatsFilter,
      refreshStats,
      syncStats: (btn) => withBusy(btn, async () => { const r = await bridge.callServerTool("suite_stats_sync", {}); const sc = r?.structuredContent || {}; toast(sc.ok ? `PG Sync: ${sc.synced || 0} synced (${sc.reason || "ok"})` : `PG Sync: ${sc.error || sc.reason}`, !sc.ok); }),
      applyTune: (id, btn) => withBusy(btn, async () => { const r = await bridge.callServerTool("suite_stats_apply_tuning", { suggestion_id: id, range: statsFilters.range }); const sc = r?.structuredContent || {}; if (sc.ok) { if (sc.config) state.config = sc.config; toast(`Applied: ${sc.applied?.title || id}`); refreshStats(); } else toast(sc.error || "Tuning failed", true); }),
    });
    on("btn-doctor", "click", runDoctorUi); on("btn-doctor-auth", "click", runDoctorUi);
    on("btn-fleet-probe", "click", (e) => withBusy(e.currentTarget, async () => {
      toast("Probing fleet nodes...");
      try {
        const r = await bridge.callServerTool("suite_fleet_status", {});
        if (r?.isError) { fleetProbe = { error: r?.content?.[0]?.text || "Probe failed" }; toast(fleetProbe.error, true); }
        else { const nodes = r?.structuredContent?.nodes || []; fleetProbe = { nodes }; const onCnt = nodes.filter((n) => n.online ?? n.ok).length; toast(`Fleet probe: ${onCnt}/${nodes.length} online`, onCnt < nodes.length && nodes.length > 0); }
      } catch (err) { fleetProbe = { error: err?.message || String(err) }; toast(fleetProbe.error, true); }
      render();
    }));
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
    on("sr-pane", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.write_swarm_pane", value: e.target.checked }).then(() => toast("Swarm UI plan.json updated")));
    on("sr-shots", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.screenshot_timeline", value: e.target.checked }).then(() => toast("Screenshot timeline updated")));
    on("sr-fork", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.allow_fork_workers", value: e.target.checked }).then(() => toast("Fork workers updated")));
    on("sr-hotswap", "change", (e) => callTool("suite_update_config", { key: "modules.swarm_review.model_hotswap_on_quota", value: e.target.checked }).then(() => toast("Model hot-swap updated")));
    on("btn-sr-plan", "click", (e) => withBusy(e.currentTarget, async () => { const r = await bridge.callServerTool("suite_swarm_review_plan", { repo_path: "." }); if (r?.structuredContent) { lastPlan = { mode: r.structuredContent.fswarm_mode, tasks: (r.structuredContent.phase1_audits || []).map((a) => ({ id: a.id, title: a.title, primary_backend: a.domain, requires_approval: false })) }; render(); toast("Swarm review planned"); } }));
    on("btn-sr-run", "click", () => bridge.sendMessage("/swarm-review").then(() => toast("Started /swarm-review")));
    on("rs-en", "change", (e) => callTool("suite_update_config", { key: "modules.repo_scaffold.enabled", value: e.target.checked }).then(() => toast("Auto-scaffold updated")));
    on("rs-tpl", "change", (e) => callTool("suite_update_config", { key: "modules.repo_scaffold.template_repo", value: e.target.value.trim() }).then(() => toast("Template repo saved")));
    on("rs-vis", "change", (e) => callTool("suite_update_config", { key: "modules.repo_scaffold.default_visibility", value: e.target.value }).then(() => toast("Default visibility saved")));
    on("fs-load", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.max_load_ratio", value: Number(e.target.value) }).then(() => toast("Load ratio saved")));
    on("btn-fn-save", "click", () => { const n = document.getElementById("fn-name").value.trim(), u = document.getElementById("fn-url").value.trim(); if (!n || !u) return toast("Name and URL required", true); const doms = (document.getElementById("fn-dom")?.value || "").split(",").map((s) => s.trim()).filter(Boolean); callTool("suite_upsert_fleet_node", { name: n, url: u, role: document.getElementById("fn-role").value.trim() || "worker", domains: doms, wake_tool: (document.getElementById("fn-wake")?.value || "").trim(), require_approval: document.getElementById("fn-appr").checked }).then(() => toast(`Saved ${n}`)); });
    c.querySelectorAll("[data-del-node]").forEach((b) => b.addEventListener("click", () => callTool("suite_delete_fleet_node", { name: b.dataset.delNode }).then(() => toast(`Removed ${b.dataset.delNode}`))));
    on("btn-fs-plan", "click", (e) => withBusy(e.currentTarget, async () => { const g = document.getElementById("fs-goal")?.value.trim(); if (!g) return toast("Enter a goal", true); const r = await callTool("suite_fswarm_plan", { goal: g }); if (r?.structuredContent) { lastPlan = r.structuredContent; render(); toast("Route planned"); } }));
    on("btn-fs-dry", "click", (e) => withBusy(e.currentTarget, async () => { const g = document.getElementById("fs-goal")?.value.trim(); if (!g) return toast("Enter a goal", true); const r = await callTool("suite_fswarm_dispatch", { goal: g, dry_run: true }); if (r?.structuredContent) { lastPlan = r.structuredContent; render(); toast("Dry-run done"); } }));
    on("btn-fs-chat", "click", () => { const g = document.getElementById("fs-goal")?.value.trim(); if (g) bridge.sendMessage(`/fswarm ${g}`).then(() => toast("Sent to chat")); });
    on("btn-fs-bg", "click", () => { const g = document.getElementById("fs-goal")?.value.trim(); if (g) bridge.sendMessage(`/fswarm ${g}`, { target: "new" }).then(() => toast("Background swarm started")); });
    on("btn-oidc", "click", (e) => withBusy(e.currentTarget, async () => { const issuer_url = document.getElementById("oidc-issuer").value.trim(), client_id = document.getElementById("oidc-cid").value.trim(); if (!issuer_url || !client_id) return toast("Issuer & Client ID required", true); await callTool("suite_update_config", { key: "services.oidc_issuer_url", value: issuer_url }); await callTool("suite_update_config", { key: "services.oidc_client_id", value: client_id }); const r = await callTool("suite_start_oidc_login", { issuer_url, client_id }); const u = r?.structuredContent?.oidc_flow?.auth_url; if (u) { pendingAuthUrl = u; bridge.openLink(u).catch(() => {}); render(); toast("Opened HA login"); clearInterval(pollTimer); let t = 0; pollTimer = setInterval(async () => { t += 1; const was = Boolean(state?.auth?.oidc?.signed_in); const st = await callTool("suite_get_config", {}, { silent: true }); const now = Boolean(st?.structuredContent?.auth?.oidc?.signed_in); if (now || t > 36) { clearInterval(pollTimer); pollTimer = null; if (now && !was) { pendingAuthUrl = ""; render(); toast("HA OIDC signed in!"); } } }, 2500); } }));
    on("btn-oidc-complete", "click", (e) => withBusy(e.currentTarget, async () => { const cb = document.getElementById("oidc-cb")?.value.trim(); if (!cb) return toast("Paste callback URL/code", true); const r = await callTool("suite_complete_oidc_login", { callback_input: cb }); if (!r?.isError) { pendingAuthUrl = ""; clearInterval(pollTimer); pollTimer = null; render(); toast("HA OIDC signed in!"); } }));
    on("btn-oidc-out", "click", () => { pendingAuthUrl = ""; clearInterval(pollTimer); pollTimer = null; callTool("suite_oidc_logout").then(() => toast("Signed out")); });
    c.querySelectorAll("[data-save-svc]").forEach((btn) => btn.addEventListener("click", () => { const s = btn.dataset.saveSvc; callTool("suite_set_service_cred", { service: s, url: document.getElementById(`url-${s}`).value.trim(), token: document.getElementById(`tok-${s}`).value.trim() }).then((r) => { if (!r?.isError) toast(`Saved ${s}`); }); }));
    on("relay-sel", "change", (e) => callTool("suite_set_relay_mode", { mode: e.target.value }).then(() => toast("Fallback updated")));
    on("opt-en", "change", (e) => callTool("suite_update_config", { key: "modules.prompt_optimizer.enabled", value: e.target.checked }).then(() => toast("Optimizer updated")));
    on("opt-cave", "change", (e) => callTool("suite_update_config", { key: "modules.prompt_optimizer.caveman_mode", value: e.target.checked }).then(() => toast("Caveman updated")));
    on("btn-opt-test", "click", (e) => withBusy(e.currentTarget, async () => { const p = document.getElementById("opt-input")?.value.trim(); if (!p) return; const r = await bridge.callServerTool("suite_omniroute_optimize", { prompt: p }); optPreview = r?.structuredContent || { text: r?.content?.[0]?.text || "" }; render(); }));
    on("ir-en", "change", (e) => callTool("suite_update_config", { key: "modules.issue_reporter.enabled", value: e.target.checked }).then(() => toast("Issue reporter toggled")));
    on("ir-mode", "change", (e) => callTool("suite_update_config", { key: "modules.issue_reporter.mode", value: e.target.value }).then(() => toast("Issue mode saved")));
    on("btn-ir-repo", "click", () => callTool("suite_update_config", { key: "modules.issue_reporter.repo", value: document.getElementById("ir-repo").value.trim() }).then(() => toast("Repo saved")));
    on("btn-gh-pat", "click", () => { const t = document.getElementById("gh-pat").value.trim(); if (!t) return toast("Enter PAT", true); callTool("suite_github_pat_save", { token: t }).then((r) => { if (!r?.isError) toast("GitHub PAT saved"); }); });
    on("btn-gh-dev", "click", (e) => withBusy(e.currentTarget, async () => { const cid = document.getElementById("gh-cid").value.trim(); if (!cid) return toast("Device Flow Client ID required", true); await callTool("suite_update_config", { key: "modules.issue_reporter.github_device_client_id", value: cid }); const r = await callTool("suite_github_device_start", { client_id: cid }); if (r?.structuredContent?.user_code) { deviceState = r.structuredContent; bridge.openLink(deviceState.verification_uri).catch(() => {}); render(); } }));
    on("btn-gh-poll", "click", (e) => withBusy(e.currentTarget, async () => { if (!deviceState) return; const r = await callTool("suite_github_device_poll", { client_id: document.getElementById("gh-cid").value.trim(), device_code: deviceState.device_code }); if (r?.structuredContent?.config) { deviceState = null; render(); toast("GitHub connected!"); } else toast(r?.structuredContent?.error || "Still waiting..."); }));
    on("btn-ir-prev", "click", (e) => withBusy(e.currentTarget, async () => { const r = await bridge.callServerTool("suite_issues_preview", { error_type: "ManualPreview", message: "Redacted preview draft from Suite UI" }); if (r?.structuredContent?.drafts) { issueDrafts = r.structuredContent.drafts; render(); toast("Preview draft generated"); } }));
    on("btn-ir-flush", "click", (e) => withBusy(e.currentTarget, async () => { const r = await callTool("suite_issues_flush"); toast(`Flushed: ${r?.structuredContent?.submitted || 0} sent, ${r?.structuredContent?.remaining || 0} queued`); }));
    c.querySelectorAll("[data-sub-draft]").forEach((b) => b.addEventListener("click", (e) => withBusy(e.currentTarget, async () => { const r = await callTool("suite_issues_submit", { fingerprint: b.dataset.subDraft }); if (!r?.isError) { toast("GitHub issue submitted!"); refreshLogsAndIssues(); } })));
    on("btn-logs-ref", "click", refreshLogsAndIssues);
    on("lg-orig", "change", (e) => { logOrigin = e.target.value; refreshLogsAndIssues(); });
    on("lg-lvl", "change", (e) => { logLevel = e.target.value; refreshLogsAndIssues(); });
    on("btn-lg-copy", "click", () => { navigator.clipboard?.writeText(logJsonl).catch(() => {}); toast("JSONL copied"); });
    on("btn-lg-clr", "click", () => callTool("suite_logs_clear").then(() => { logRows = []; logJsonl = ""; render(); toast("Logs cleared"); }));
    on("sk-filter", "input", (e) => { skillQuery = e.target.value; const grid = c.querySelector(".skills-grid"); if (grid && state) { setSafeHtml(grid, renderSkillsGridItems(state.skills || {}, skillQuery)); bindSkillToggles(grid); } });
    on("btn-reset-sk", "click", () => callTool("suite_reset_skills").then(() => toast("Skills reset")));
    bindSkillToggles(c);
    on("tr-sel", "change", (e) => callTool("suite_update_config", { key: "modules.fleet.prefer_transport", value: e.target.value }).then(() => toast("Transport updated")));
    on("ssh-ct", "change", (e) => callTool("suite_update_config", { key: "ssh.connect_timeout_s", value: Number(e.target.value) }).then(() => toast("Connect timeout saved")));
    on("ssh-ret", "change", (e) => callTool("suite_update_config", { key: "ssh.retries", value: Number(e.target.value) }).then(() => toast("SSH retries saved")));
    on("btn-sh-save", "click", () => { const a = document.getElementById("sh-alias").value.trim(); if (!a) return toast("Alias required", true); const fb = (document.getElementById("sh-fb")?.value || "").split(",").map((s) => s.trim()).filter(Boolean); callTool("suite_upsert_ssh_host", { alias: a, ssh_host: document.getElementById("sh-host").value.trim() || a, fallback_hosts: fb, mcphub_tool: (document.getElementById("sh-mcp")?.value || "").trim(), role: document.getElementById("sh-role").value.trim() || "node", require_approval: document.getElementById("sh-appr").checked }).then(() => toast(`Saved ${a}`)); });
    c.querySelectorAll("[data-del-ssh]").forEach((b) => b.addEventListener("click", () => callTool("suite_delete_ssh_host", { alias: b.dataset.delSsh }).then(() => toast(`Removed ${b.dataset.delSsh}`))));
    c.querySelectorAll("[data-test-ssh]").forEach((b) => b.addEventListener("click", (e) => withBusy(e.currentTarget, async () => { const r = await bridge.callServerTool("suite_ssh_exec", { host: b.dataset.testSsh, command: "uptime" }); const sc = r?.structuredContent || {}; toast(sc.ok ? `${b.dataset.testSsh}: ${sc.output || "OK"}` : `${b.dataset.testSsh}: ${sc.error || "ERR"}`, !sc.ok); })));
    c.querySelectorAll("[data-attach-ssh]").forEach((btn) => btn.addEventListener("click", () => { const a = btn.dataset.attachSsh; bridge.updateModelContext([{ type: "text", text: `Use SSH host alias '${a}' via suite_ssh_exec or suite_cli.py ssh.`, _meta: { "com.google.antigravity/ui": { label: `@ssh:${a}`, description: `Attach SSH target ${a}` } } }]).then(() => toast(`Attached @ssh:${a}`)); }));
    on("th-en", "change", (e) => callTool("suite_update_config", { key: "modules.theme.enabled", value: e.target.checked }).then(() => toast("Theme updated")));
    on("th-var", "change", (e) => { const v = e.target.value; bridge.applyDocumentTheme(v); callTool("suite_update_config", { key: "modules.theme.variant", value: v }).then(() => toast("Variant saved")); });
    on("btn-scene", "click", (e) => withBusy(e.currentTarget, () => callTool("suite_refresh_theme_scene").then(() => toast("Scene refreshed"))));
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
    setSafeHtml(c, (views[activeTab] || views.overview)());
    bindTabHandlers(c);
    syncTabThumb();
  }

  window.addEventListener("resize", syncTabThumb);
  requestAnimationFrame(syncTabThumb);
  document.getElementById("tabs")?.addEventListener("click", (e) => { const btn = e.target.closest("button[data-tab]"); if (btn) switchTab(btn.dataset.tab); });
  document.getElementById("tabs")?.addEventListener("keydown", (e) => { const tabs = [...document.querySelectorAll("#tabs [role='tab']")]; const i = tabs.indexOf(e.target.closest("[role='tab']")); if (i < 0) return; let n = -1; if (e.key === "ArrowRight") n = (i + 1) % tabs.length; else if (e.key === "ArrowLeft") n = (i - 1 + tabs.length) % tabs.length; else if (e.key === "Home") n = 0; else if (e.key === "End") n = tabs.length - 1; if (n >= 0) { e.preventDefault(); switchTab(tabs[n].dataset.tab, true); } });
  document.getElementById("opt-badge")?.addEventListener("click", () => switchTab("relay"));
  document.getElementById("fleet-badge")?.addEventListener("click", () => switchTab("swarm"));
  document.getElementById("relay-badge")?.addEventListener("click", () => switchTab("relay"));
  bridge.onToolInput?.(() => { const c = document.getElementById("content"); if (c && !state) c.setAttribute("aria-busy", "true"); });
  bridge.onToolResult((res) => { if (res?.structuredContent?.config) { state = res.structuredContent; if (!themeApplied) { applySavedTheme(state); themeApplied = true; } document.getElementById("content")?.removeAttribute("aria-busy"); render(); } });
  bridge.connect().then(() => callTool("suite_get_config")).then(() => refreshStats()).catch((err) => { const c = document.getElementById("content"); if (c) { const box = document.createElement("div"); box.className = "card muted"; box.textContent = `Failed to connect: ${err?.message || err}`; c.replaceChildren(box); } });
}
