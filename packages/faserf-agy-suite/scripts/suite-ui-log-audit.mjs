/**
 * Cross-host log audit settings card & runner for the Logs & Issues tab.
 */
export function createLogAuditHelpers(esc) {
  let lastAudit = null;
  let auditArea = "";

  const renderCard = (mods) => {
    const la = mods.log_audit || {
      enabled: true,
      default_mode: "autofix",
      window_hours: 24,
      max_lines_per_source: 500,
      allow_live_restart: true,
      areas: { ha: { enabled: true }, jellyfin: { enabled: true }, shielddns: { enabled: true }, aegisbot: { enabled: true } },
    };
    const areas = la.areas || {};
    const areaKeys = Object.keys(areas);
    const crit = lastAudit?.criteria || {};
    const pill = (ok, lbl) => `<span class="pill ${ok ? "ok" : "warn"}">${esc(lbl)}:${ok ? "PASS" : "FAIL"}</span>`;
    const resultHtml = lastAudit
      ? `<div class="row" style="flex-wrap:wrap"><span class="actions-inline">${pill(crit.logged_correctly !== false, "logged")}${pill(crit.uniform_central !== false, "central")}${pill(crit.no_errors !== false, "err")}${pill(crit.no_warnings !== false, "warn")}</span><span class="muted">hosts:${esc((lastAudit.hosts_checked || []).join(","))} · errs:${esc(lastAudit.error_count || 0)} · warns:${esc(lastAudit.warning_count || 0)}</span></div>${(lastAudit.findings || []).slice(0, 6).map((f) => `<div class="insight-item"><strong>[${esc(f.severity)}]</strong> ${esc(f.host)}/${esc(f.source_id)}: ${esc(String(f.message || "").slice(0, 120))}</div>`).join("") || '<div class="muted">All 4 criteria passed with zero findings.</div>'}`
      : "";
    return `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Cross-Host Log Audit</strong><input type="checkbox" id="la-en" aria-label="Enable cross-host log audit" ${la.enabled !== false ? "checked" : ""} /></div>
      <div class="row" style="flex-wrap:wrap">
        <select id="la-mode" aria-label="Log audit default mode"><option value="autofix" ${la.default_mode !== "audit-only" ? "selected" : ""}>Autofix (autopilot)</option><option value="audit-only" ${la.default_mode === "audit-only" ? "selected" : ""}>Audit only</option></select>
        <label class="muted">Hours <input id="la-win" type="number" min="1" max="720" value="${esc(la.window_hours ?? 24)}" style="width:60px" /></label>
        <label class="muted">Max lines <input id="la-max" type="number" min="10" max="10000" value="${esc(la.max_lines_per_source ?? 500)}" style="width:70px" /></label>
        <label class="muted"><input type="checkbox" id="la-rst" ${la.allow_live_restart !== false ? "checked" : ""} /> Allow restart</label>
      </div>
      <div class="row" style="flex-wrap:wrap"><span class="actions-inline">${areaKeys.map((k) => `<label class="muted"><input type="checkbox" data-la-area="${esc(k)}" ${areas[k]?.enabled !== false ? "checked" : ""} /> ${esc(k)}</label>`).join("")}</span></div>
      <div class="actions"><select id="la-run-area" aria-label="Area to audit"><option value="" ${!auditArea ? "selected" : ""}>All enabled areas</option>${areaKeys.map((k) => `<option value="${esc(k)}" ${auditArea === k ? "selected" : ""}>${esc(k)}</option>`).join("")}</select><button type="button" class="primary" id="btn-la-run">Run Log Audit</button><button type="button" class="ghost" id="btn-la-dry">Dry Run</button></div>${resultHtml}
    </div>`;
  };

  const bindHandlers = (c, { on, callTool, bridge, toast, withBusy, render }) => {
    on("la-en", "change", (e) => callTool("suite_update_config", { key: "modules.log_audit.enabled", value: e.target.checked }).then(() => toast("Log audit toggled")));
    on("la-mode", "change", (e) => callTool("suite_update_config", { key: "modules.log_audit.default_mode", value: e.target.value }).then(() => toast("Log audit mode saved")));
    on("la-win", "change", (e) => callTool("suite_update_config", { key: "modules.log_audit.window_hours", value: Number(e.target.value) }).then(() => toast("Window saved")));
    on("la-max", "change", (e) => callTool("suite_update_config", { key: "modules.log_audit.max_lines_per_source", value: Number(e.target.value) }).then(() => toast("Max lines saved")));
    on("la-rst", "change", (e) => callTool("suite_update_config", { key: "modules.log_audit.allow_live_restart", value: e.target.checked }).then(() => toast("Restart policy saved")));
    on("la-run-area", "change", (e) => { auditArea = e.target.value; });
    c.querySelectorAll("[data-la-area]").forEach((cb) => cb.addEventListener("change", (e) => callTool("suite_update_config", { key: `modules.log_audit.areas.${cb.dataset.laArea}.enabled`, value: e.target.checked }).then(() => toast(`${cb.dataset.laArea}: ${e.target.checked ? "ON" : "OFF"}`))));
    const runProbe = (dry) => (e) => withBusy(e.currentTarget, async () => {
      toast(dry ? "Planning log audit..." : "Running cross-host log audit...");
      const r = await bridge.callServerTool("suite_logs_audit", { area: auditArea || "", dry_run: dry });
      if (r?.structuredContent) { lastAudit = r.structuredContent; render(); toast(lastAudit.ok ? "Log audit passed" : `Findings: ${(lastAudit.findings || []).length}`, !lastAudit.ok); }
    });
    on("btn-la-run", "click", runProbe(false));
    on("btn-la-dry", "click", runProbe(true));
  };

  return { renderCard, bindHandlers };
}
