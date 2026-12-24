/**
 * FaserF AGY Suite v1.2 MCP App UI controller (7 tabs, full CRUD, live doctor, @faserf/tokens v10).
 */
export function bootSuiteApp(createBridge) {
  const bridge = createBridge({ name: "FaserF AGY Suite", version: "1.2.0" });
  let state = null;
  let activeTab = "overview";
  let skillQuery = "";
  let lastPlan = null;
  let lastDoctor = null;
  let optPreview = null;
  let pendingAuthUrl = "";
  let pollTimer = null;

  const esc = (s) => String(s ?? "").replace(/[&<>"']/g, (c) => (
    { "&": "&amp;", "<": "&lt;", ">": "&gt;", '"': "&quot;", "'": "&#39;" }[c]
  ));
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

  const callTool = async (name, args = {}) => {
    try {
      const res = await bridge.callServerTool(name, args);
      if (res?.isError) {
        toast(res?.content?.[0]?.text || `Tool error: ${name}`, true);
        return res;
      }
      if (res?.structuredContent?.config) {
        state = res.structuredContent;
        render();
      }
      return res;
    } catch (err) {
      toast(err?.message || String(err), true);
      return { isError: true };
    }
  };

  const switchTab = (tab) => {
    activeTab = tab;
    document.querySelectorAll("#tabs button").forEach((b) => b.classList.toggle("active", b.dataset.tab === tab));
    render();
  };

  const renderDoctorRows = () => {
    if (!lastDoctor?.checks) return "";
    return Object.entries(lastDoctor.checks).map(([k, v]) => {
      const ok = Boolean(v?.ok);
      const meta = v?.http_status ? `HTTP ${v.http_status}${v.latency_ms ? ` · ${v.latency_ms}ms` : ""}` : (v?.online !== undefined ? `${v.online}/${v.total} online` : (v?.count !== undefined ? `${v.count} hosts` : (v?.error || "")));
      return `<div class="row"><span><strong>${esc(k.toUpperCase())}</strong> <span class="muted">${esc(meta)}</span></span><span class="pill ${ok ? "ok" : "warn"}">${ok ? "OK" : esc(v?.error || "ERR")}</span></div>`;
    }).join("");
  };

  function renderOverview(cfg, mods, auth, skills, onCount) {
    const fs = state.fswarm || {};
    const statusJson = JSON.stringify({ statusLine: { command: "python3 ~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py statusline", stack_with_default: true } }, null, 2);
    return `<div class="kpi-grid">
      <div class="kpi faserf-glass-refractive"><span class="muted">Skills Active</span><strong class="faserf-num">${onCount} / ${Object.keys(skills).length}</strong></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">/fswarm Mode</span><strong>${esc(fs.effective_mode === "zero_host_dag" ? "Zero-Host DAG" : "Hybrid Swarm")}</strong></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">Fleet Nodes</span><strong class="faserf-num">${(state.fleet_nodes || []).length}</strong></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">Quota Fallback</span><strong>${mods.relay.mode === "off" ? "Standby" : esc(mods.relay.mode)}</strong></div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>Live Health Check (Doctor)</strong><button class="primary" id="btn-doctor">Run Doctor</button></div>
      ${renderDoctorRows() || '<div class="muted" style="padding-top:4px">Click "Run Doctor" to probe MCPHub, OmniRoute, Paseo, HA OIDC, Fleet &amp; SSH live.</div>'}
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><span>Prompt Optimizer (OmniRoute)</span><span class="pill ${mods.prompt_optimizer.enabled ? "ok" : ""}">${mods.prompt_optimizer.enabled ? "ON" : "OFF"}</span></div>
      <div class="row"><span>Vector Memory</span><span class="pill ${mods.memory.enabled ? "ok" : ""}">${mods.memory.enabled ? "ON (opt-out)" : "OFF"}</span></div>
      <div class="row"><span>FaserF Theme (opt-out)</span><span class="pill ${mods.theme.enabled ? "ok" : ""}">${mods.theme.enabled ? esc(mods.theme.variant) : "OFF"}</span></div>
      <div class="row"><span>HA OIDC SSO</span><span class="pill ${auth.oidc.signed_in ? "ok" : "warn"}">${auth.oidc.signed_in ? esc(auth.oidc.subject || "Signed in") : "Not signed in"}</span></div>
      <div class="row"><span>agy CLI statusLine</span><button class="ghost" id="btn-copy-sl">Copy JSON</button></div>
      <pre class="code-box">${esc(statusJson)}</pre>
    </div>`;
  }

  function renderSwarm(mods) {
    const fs = state.fswarm || {};
    const fm = mods.fswarm || { mode: "hybrid", low_quota_threshold_pct: 15, auto_wake_nodes: true };
    const nodes = state.fleet_nodes || [];
    const planHtml = lastPlan ? `<div class="card faserf-glass-refractive"><div class="row"><strong>Last Plan (${esc(lastPlan.mode)})</strong><span class="pill ok">${(lastPlan.tasks || []).length} task(s)</span></div>${(lastPlan.tasks || []).map((t) => `<div class="row"><span><strong>${esc(t.id)}</strong> ${esc(t.title)}</span><span class="pill ${t.requires_approval ? "warn" : "info"}">${esc(t.primary_backend)}${t.target_node ? ":" + esc(t.target_node) : ""}</span></div>`).join("")}</div>` : "";
    return `<div class="card faserf-glass-refractive">
      <div class="row"><span>Execution Mode</span><select id="fs-mode"><option value="hybrid" ${fm.mode === "hybrid" ? "selected" : ""}>Hybrid (AGY Swarm + Fleet)</option><option value="zero_host_dag" ${fm.mode === "zero_host_dag" ? "selected" : ""}>Zero-Host-Token DAG</option></select></div>
      <div class="row"><span>Auto-switch to DAG below quota (%)</span><input id="fs-thresh" type="number" min="0" max="100" value="${esc(fm.low_quota_threshold_pct ?? 15)}" style="width:76px" /></div>
      <div class="row"><span>Auto-wake sleeping HA / Dell nodes</span><input type="checkbox" id="fs-wake" ${fm.auto_wake_nodes ? "checked" : ""} /></div>
      <div class="row"><span>Last Run</span><span class="muted">${fs.last_run ? `${esc(fs.last_run.mode)} (${(fs.last_run.results || []).length} external)` : "none yet"}</span></div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>Configured Fleet Nodes (${nodes.length})</strong><button class="ghost" id="btn-fleet-probe">Probe</button></div>
      ${nodes.map((n) => `<div class="row"><span><strong>${esc(n.name)}</strong> <span class="muted">${esc(n.url)} (${esc(n.role || "worker")})</span></span><span class="actions-inline"><span class="pill ${n.require_approval ? "warn" : "ok"}">${n.require_approval ? "approval" : "ready"}</span><button class="ghost" data-del-node="${esc(n.name)}">Del</button></span></div>`).join("") || '<div class="muted">No fleet nodes configured yet.</div>'}
      <div class="row" style="flex-wrap:wrap"><input id="fn-name" placeholder="name (e.g. dell)" style="width:110px" /><input id="fn-url" placeholder="Base URL" style="flex:1;min-width:160px" /><input id="fn-role" placeholder="role" value="worker" style="width:90px" /><label class="muted"><input type="checkbox" id="fn-appr" /> gate</label><button class="primary" id="btn-fn-save">Add/Save</button></div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="muted" style="margin-bottom:6px">Launch /fswarm Goal (separate subtasks with <code>;</code>)</div>
      <textarea id="fs-goal" rows="2" placeholder="Update HA integration diagnostics; Triage OmniRoute logs"></textarea>
      <div class="actions"><button class="ghost" id="btn-fs-plan">Plan Route</button><button class="primary" id="btn-fs-dry">Dry-Run</button>${canMsg() ? '<button class="ghost" id="btn-fs-chat">Send to Chat</button><button class="ghost" id="btn-fs-bg">Background</button>' : ""}</div>
    </div>${planHtml}`;
  }

  function renderAuth(cfg, auth) {
    const svcs = [["mcphub", "MCPHub ($smart)", "mcphub_url"], ["omniroute", "OmniRoute (/v1)", "omniroute_url"], ["paseo", "Paseo", "paseo_url"], ["opencode", "OpenCode", "opencode_url"], ["vector", "Vector Memory", "embed_url"]];
    const oidcPending = pendingAuthUrl ? `<div class="muted" style="margin-top:6px">Browser opened. Headless/remote? Paste callback URL or code below:</div><div class="row"><input id="oidc-cb" placeholder="Paste callback URL or code" style="flex:1" /><button class="primary" id="btn-oidc-complete">Complete</button></div>` : "";
    return `<div class="card faserf-glass-refractive">
      <div class="row"><strong>HA OIDC SSO (PKCE Web Login)</strong><span class="actions-inline">${auth.oidc.signed_in ? '<button class="ghost" id="btn-oidc-out">Sign out</button>' : ""}<button class="primary" id="btn-oidc">${auth.oidc.signed_in ? "Re-authenticate" : "Sign in with HA"}</button></span></div>
      <div class="row"><input id="oidc-issuer" placeholder="OIDC Issuer URL" value="${esc(cfg.services.oidc_issuer_url)}" style="flex:1" /><input id="oidc-cid" placeholder="Client ID / metadata URL" value="${esc(cfg.services.oidc_client_id)}" style="flex:1" /></div>
      ${oidcPending}
    </div>` + svcs.map(([k, label, cfgKey]) => `<div class="card faserf-glass-refractive">
      <div class="row"><strong>${label}</strong><span class="actions-inline"><span class="pill ${auth.services[k]?.url_configured ? "ok" : ""}">${auth.services[k]?.url_configured ? "url ok" : "no url"}</span><span class="pill ${auth.services[k]?.has_token ? "ok" : ""}">${auth.services[k]?.has_token ? "token ok" : "no token"}</span></span></div>
      <div class="row"><input id="url-${k}" placeholder="Base URL" value="${esc(cfg.services[cfgKey])}" style="flex:1" /><input id="tok-${k}" type="password" placeholder="Token / DSN (blank = keep)" style="width:165px" /><button class="ghost" data-save-svc="${k}">Save</button></div>
    </div>`).join("") + `<div class="card faserf-glass-refractive"><div class="row"><span>Verify all endpoints live</span><button class="primary" id="btn-doctor-auth">Test All</button></div>${renderDoctorRows()}</div>`;
  }

  function renderRelay(mods) {
    const prev = optPreview ? `<div class="muted" style="margin-top:8px">Preview: <strong>${esc(optPreview.reason || optPreview.model)}</strong> — ${esc(optPreview.text || "")}</div>` : "";
    return `<div class="card faserf-glass-refractive">
      <div class="row"><span><strong>Emergency 0%-Quota Fallback</strong></span><select id="relay-sel"><option value="off" ${mods.relay.mode === "off" ? "selected" : ""}>Standby (Off — normal AGY quota)</option><option value="omniroute" ${mods.relay.mode === "omniroute" ? "selected" : ""}>OmniRoute Relay (active)</option><option value="paseo" ${mods.relay.mode === "paseo" ? "selected" : ""}>Paseo Relay (active)</option></select></div>
      <div class="muted"><strong>Standby</strong> is the normal state: Antigravity answers directly while OmniRoute optimizes prompts in the background. Switch to OmniRoute or Paseo only when your Antigravity quota hits 0%.</div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><span>Daily Prompt Optimizer (auto/fast -&gt; auto/smart)</span><input type="checkbox" id="opt-en" ${mods.prompt_optimizer.enabled ? "checked" : ""} /></div>
      <div class="row"><span>Caveman Compression (lossless)</span><input type="checkbox" id="opt-cave" ${mods.prompt_optimizer.caveman_mode ? "checked" : ""} /></div>
      <textarea id="opt-input" rows="2" placeholder="Paste a verbose prompt to test live optimization..." style="margin-top:6px"></textarea>
      <div class="actions"><button class="primary" id="btn-opt-test">Preview Optimization</button></div>${prev}
    </div>`;
  }

  function renderSkills(skills, onCount) {
    const rec = new Set(state.recommended_skills || []);
    const q = skillQuery.trim().toLowerCase();
    const names = Object.keys(skills).sort().filter((k) => !q || k.toLowerCase().includes(q));
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>Skills (${onCount}/${Object.keys(skills).length})</strong><input id="sk-filter" placeholder="Filter skills..." value="${esc(skillQuery)}" style="width:160px" /><button class="ghost" id="btn-reset-sk">Reset</button></div></div>
      <div class="skills-grid">${names.map((k) => `<label class="skill-item faserf-glass-refractive"><span>${esc(k)} ${rec.has(k) ? '<span class="accent-txt">★</span>' : ""}</span><input type="checkbox" data-skill="${esc(k)}" ${skills[k] ? "checked" : ""} /></label>`).join("")}</div>`;
  }

  function renderSsh(mods) {
    const hosts = state.ssh_hosts || [];
    return `<div class="card faserf-glass-refractive"><div class="row"><span>Preferred Transport</span><select id="tr-sel"><option value="mcphub-first" ${mods.fleet.prefer_transport === "mcphub-first" ? "selected" : ""}>MCPHub First</option><option value="ssh-first" ${mods.fleet.prefer_transport === "ssh-first" ? "selected" : ""}>Direct SSH First</option></select></div></div>
      <div class="card faserf-glass-refractive"><div class="muted" style="margin-bottom:6px">Add or Update SSH Server</div><div class="row" style="flex-wrap:wrap"><input id="sh-alias" placeholder="alias" style="width:90px" /><input id="sh-host" placeholder="ssh host" style="flex:1;min-width:120px" /><input id="sh-role" placeholder="role" value="node" style="width:85px" /><label class="muted"><input type="checkbox" id="sh-appr" /> gate</label><button class="primary" id="btn-sh-save">Save</button></div></div>
      <div class="card faserf-glass-refractive">${hosts.map((h) => `<div class="row"><span><strong>${esc(h.alias)}</strong> <span class="muted">(${esc(h.role)} · ${esc(h.source)})</span></span><span class="actions-inline">${h.require_approval ? "" : `<button class="ghost" data-test-ssh="${esc(h.alias)}">Test</button>`}${canCtx() ? `<button class="ghost" data-attach-ssh="${esc(h.alias)}">@ssh</button>` : ""}${h.source === "config" ? `<button class="ghost" data-del-ssh="${esc(h.alias)}">Del</button>` : ""}<span class="pill ${h.require_approval ? "warn" : "ok"}">${h.require_approval ? "gate" : "ready"}</span></span></div>`).join("") || '<div class="muted">No SSH hosts discovered.</div>'}</div>`;
  }

  function renderTheme(mods) {
    return `<div class="card faserf-glass-refractive">
      <div class="row"><span>Enable FaserF Themes (opt-out)</span><input type="checkbox" id="th-en" ${mods.theme.enabled ? "checked" : ""} /></div>
      <div class="row"><span>Variant</span><select id="th-var"><option value="faserf-dark" ${mods.theme.variant === "faserf-dark" ? "selected" : ""}>FaserF Dark</option><option value="faserf-light" ${mods.theme.variant === "faserf-light" ? "selected" : ""}>FaserF Light</option><option value="faserf-oled" ${mods.theme.variant === "faserf-oled" ? "selected" : ""}>FaserF OLED</option></select></div>
      <div class="row"><span>Mascot Scene</span><button class="ghost" id="btn-scene">Refresh Scene</button></div>
    </div>`;
  }

  const runDoctorUi = async () => {
    toast("Running live health checks...");
    const r = await bridge.callServerTool("suite_doctor", {});
    if (r?.structuredContent) { lastDoctor = r.structuredContent; render(); toast(lastDoctor.ok ? "All core backends healthy" : "Some backends need attention", !lastDoctor.ok); }
  };

  function bindTabHandlers(c) {
    const on = (id, ev, fn) => { const el = document.getElementById(id); if (el) el.addEventListener(ev, fn); };
    on("btn-doctor", "click", runDoctorUi);
    on("btn-doctor-auth", "click", runDoctorUi);
    on("btn-copy-sl", "click", () => { navigator.clipboard?.writeText(JSON.stringify({ statusLine: { command: "python3 ~/.gemini/config/plugins/faserf-agy-suite/scripts/suite_cli.py statusline", stack_with_default: true } })).catch(() => {}); toast("statusLine JSON copied"); });
    on("fs-mode", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.mode", value: e.target.value }).then(() => toast("fswarm mode saved")));
    on("fs-thresh", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.low_quota_threshold_pct", value: Number(e.target.value) }).then(() => toast("Threshold updated")));
    on("fs-wake", "change", (e) => callTool("suite_update_config", { key: "modules.fswarm.auto_wake_nodes", value: e.target.checked }).then(() => toast("Auto-wake updated")));
    on("btn-fleet-probe", "click", runDoctorUi);
    on("btn-fn-save", "click", () => {
      const name = document.getElementById("fn-name").value.trim(), url = document.getElementById("fn-url").value.trim();
      if (!name || !url) return toast("Name and URL required", true);
      callTool("suite_upsert_fleet_node", { name, url, role: document.getElementById("fn-role").value.trim() || "worker", require_approval: document.getElementById("fn-appr").checked }).then(() => toast(`Saved node ${name}`));
    });
    c.querySelectorAll("[data-del-node]").forEach((b) => b.addEventListener("click", () => callTool("suite_delete_fleet_node", { name: b.dataset.delNode }).then(() => toast(`Removed ${b.dataset.delNode}`))));
    on("btn-fs-plan", "click", async () => { const g = document.getElementById("fs-goal")?.value.trim(); if (!g) return toast("Enter a goal", true); const r = await callTool("suite_fswarm_plan", { goal: g }); if (r?.structuredContent) { lastPlan = r.structuredContent; render(); toast("Route planned"); } });
    on("btn-fs-dry", "click", async () => { const g = document.getElementById("fs-goal")?.value.trim(); if (!g) return toast("Enter a goal", true); const r = await callTool("suite_fswarm_dispatch", { goal: g, dry_run: true }); if (r?.structuredContent) { lastPlan = r.structuredContent; render(); toast("Dry-run complete"); } });
    on("btn-fs-chat", "click", () => { const g = document.getElementById("fs-goal")?.value.trim(); if (g) bridge.sendMessage(`/fswarm ${g}`).then(() => toast("Sent to chat")); });
    on("btn-fs-bg", "click", () => { const g = document.getElementById("fs-goal")?.value.trim(); if (g) bridge.sendMessage(`/fswarm ${g}`, { target: "new" }).then(() => toast("Background swarm started")); });
    on("btn-oidc", "click", async () => {
      const issuer_url = document.getElementById("oidc-issuer").value.trim();
      const client_id = document.getElementById("oidc-cid").value.trim();
      if (!issuer_url || !client_id) return toast("Issuer URL and Client ID required", true);
      await callTool("suite_update_config", { key: "services.oidc_issuer_url", value: issuer_url });
      await callTool("suite_update_config", { key: "services.oidc_client_id", value: client_id });
      const r = await callTool("suite_start_oidc_login", { issuer_url, client_id });
      const authUrl = r?.structuredContent?.oidc_flow?.auth_url;
      if (authUrl) {
        pendingAuthUrl = authUrl;
        bridge.openLink(authUrl).catch(() => {});
        render();
        toast("Opened Home Assistant login in browser");
        clearInterval(pollTimer);
        let ticks = 0;
        pollTimer = setInterval(async () => {
          ticks += 1;
          const st = await callTool("suite_get_config");
          if (st?.structuredContent?.auth?.oidc?.signed_in || ticks > 36) {
            clearInterval(pollTimer);
            if (st?.structuredContent?.auth?.oidc?.signed_in) { pendingAuthUrl = ""; render(); toast("HA OIDC signed in!"); }
          }
        }, 2500);
      }
    });
    on("btn-oidc-complete", "click", async () => {
      const cb = document.getElementById("oidc-cb")?.value.trim();
      if (!cb) return toast("Paste callback URL or code", true);
      const r = await callTool("suite_complete_oidc_login", { callback_input: cb });
      if (!r?.isError) { pendingAuthUrl = ""; clearInterval(pollTimer); render(); toast("HA OIDC signed in!"); }
    });
    on("btn-oidc-out", "click", () => { pendingAuthUrl = ""; clearInterval(pollTimer); callTool("suite_oidc_logout").then(() => toast("Signed out")); });
    c.querySelectorAll("[data-save-svc]").forEach((btn) => btn.addEventListener("click", () => {
      const s = btn.dataset.saveSvc;
      callTool("suite_set_service_cred", { service: s, url: document.getElementById(`url-${s}`).value.trim(), token: document.getElementById(`tok-${s}`).value.trim() }).then((r) => { if (!r?.isError) toast(`Saved ${s}`); });
    }));
    on("relay-sel", "change", (e) => callTool("suite_set_relay_mode", { mode: e.target.value }).then(() => toast("Fallback mode updated")));
    on("opt-en", "change", (e) => callTool("suite_update_config", { key: "modules.prompt_optimizer.enabled", value: e.target.checked }).then(() => toast("Optimizer updated")));
    on("opt-cave", "change", (e) => callTool("suite_update_config", { key: "modules.prompt_optimizer.caveman_mode", value: e.target.checked }).then(() => toast("Caveman updated")));
    on("btn-opt-test", "click", async () => { const p = document.getElementById("opt-input")?.value.trim(); if (!p) return; const r = await bridge.callServerTool("suite_omniroute_optimize", { prompt: p }); optPreview = r?.structuredContent || { text: r?.content?.[0]?.text || "" }; render(); });
    on("sk-filter", "input", (e) => { skillQuery = e.target.value; render(); document.getElementById("sk-filter")?.focus(); });
    on("btn-reset-sk", "click", () => callTool("suite_reset_skills").then(() => toast("Skills reset")));
    c.querySelectorAll("[data-skill]").forEach((cb) => cb.addEventListener("change", (e) => callTool("suite_toggle_skill", { name: cb.dataset.skill, enabled: e.target.checked }).then(() => toast(`${cb.dataset.skill}: ${e.target.checked ? "ON" : "OFF"}`))));
    on("tr-sel", "change", (e) => callTool("suite_update_config", { key: "modules.fleet.prefer_transport", value: e.target.value }).then(() => toast("Transport updated")));
    on("btn-sh-save", "click", () => {
      const alias = document.getElementById("sh-alias").value.trim();
      if (!alias) return toast("Alias required", true);
      callTool("suite_upsert_ssh_host", { alias, ssh_host: document.getElementById("sh-host").value.trim() || alias, role: document.getElementById("sh-role").value.trim() || "node", require_approval: document.getElementById("sh-appr").checked }).then(() => toast(`Saved SSH host ${alias}`));
    });
    c.querySelectorAll("[data-del-ssh]").forEach((b) => b.addEventListener("click", () => callTool("suite_delete_ssh_host", { alias: b.dataset.delSsh }).then(() => toast(`Removed ${b.dataset.delSsh}`))));
    c.querySelectorAll("[data-test-ssh]").forEach((b) => b.addEventListener("click", async () => { const r = await bridge.callServerTool("suite_ssh_exec", { host: b.dataset.testSsh, command: "uptime" }); const sc = r?.structuredContent || {}; toast(sc.ok ? `${b.dataset.testSsh}: ${sc.output || "OK"}` : `${b.dataset.testSsh}: ${sc.error || "ERR"}`, !sc.ok); }));
    c.querySelectorAll("[data-attach-ssh]").forEach((btn) => btn.addEventListener("click", () => { const alias = btn.dataset.attachSsh; bridge.updateModelContext([{ type: "text", text: `Use SSH host alias '${alias}' via suite_ssh_exec or suite_cli.py ssh.`, _meta: { "com.google.antigravity/ui": { label: `@ssh:${alias}`, description: `Attach SSH target ${alias}` } } }]).then(() => toast(`Attached @ssh:${alias}`)); }));
    on("th-en", "change", (e) => callTool("suite_update_config", { key: "modules.theme.enabled", value: e.target.checked }).then(() => toast("Theme updated")));
    on("th-var", "change", (e) => { const v = e.target.value; bridge.applyDocumentTheme(v.includes("light") ? "light" : "dark"); callTool("suite_update_config", { key: "modules.theme.variant", value: v }).then(() => toast("Variant saved")); });
    on("btn-scene", "click", () => callTool("suite_refresh_theme_scene").then(() => toast("Scene refreshed")));
  }

  function render() {
    if (!state) return;
    const cfg = state.config, mods = cfg.modules, auth = state.auth, skills = state.skills || {};
    const onCount = Object.values(skills).filter(Boolean).length;
    const optBadge = document.getElementById("opt-badge");
    if (optBadge) { optBadge.textContent = `Opt: ${mods.prompt_optimizer.enabled ? "ON" : "OFF"}`; optBadge.className = "pill " + (mods.prompt_optimizer.enabled ? "ok" : ""); }
    const flBadge = document.getElementById("fleet-badge");
    if (flBadge) { flBadge.textContent = `Fleet: ${(state.fleet_nodes || []).length}`; }
    const rlBadge = document.getElementById("relay-badge");
    if (rlBadge) {
      rlBadge.textContent = mods.relay.mode === "off" ? "Fallback: Standby" : `Fallback: ${mods.relay.mode}`;
      rlBadge.className = "pill " + (mods.relay.mode === "off" ? "ok" : "warn");
    }
    const c = document.getElementById("content");
    if (!c) return;
    const views = { overview: () => renderOverview(cfg, mods, auth, skills, onCount), swarm: () => renderSwarm(mods), auth: () => renderAuth(cfg, auth), relay: () => renderRelay(mods), skills: () => renderSkills(skills, onCount), ssh: () => renderSsh(mods), theme: () => renderTheme(mods) };
    c.innerHTML = (views[activeTab] || views.overview)();
    bindTabHandlers(c);
  }

  document.getElementById("tabs")?.addEventListener("click", (e) => { const btn = e.target.closest("button[data-tab]"); if (btn) switchTab(btn.dataset.tab); });
  document.getElementById("opt-badge")?.addEventListener("click", () => switchTab("relay"));
  document.getElementById("fleet-badge")?.addEventListener("click", () => switchTab("swarm"));
  document.getElementById("relay-badge")?.addEventListener("click", () => switchTab("relay"));

  bridge.onToolResult((res) => { if (res?.structuredContent?.config) { state = res.structuredContent; render(); } });
  bridge.connect().then(() => callTool("suite_get_config")).catch((err) => {
    const c = document.getElementById("content");
    if (c) c.innerHTML = `<div class="card muted">Failed to connect: ${esc(err?.message || err)}</div>`;
  });
}
