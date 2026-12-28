/**
 * Shared statistics, savings, error-grouping & efficiency UI module for FaserF AGY Suite.
 * Integrated into Overview, Swarm & Fleet, and Logs & Issues tabs (no extra tab).
 * Strictly uses @faserf/tokens v11 CSS variables — zero hardcoded colors or external URLs.
 */
export function createStatsHelpers(esc) {
  const RANGES = [["1h", "1h"], ["24h", "24h"], ["7d", "7d"], ["30d", "30d"], ["all", "All"]];
  const fmtTok = (n) => {
    const v = Number(n || 0);
    if (v >= 1_000_000) return `${(v / 1_000_000).toFixed(2)}M`;
    if (v >= 1_000) return `${(v / 1_000).toFixed(1)}k`;
    return String(Math.round(v));
  };
  const fmtMs = (ms) => {
    const v = Number(ms || 0);
    return v >= 1000 ? `${(v / 1000).toFixed(1)}s` : `${Math.round(v)}ms`;
  };
  const fmtUsd = (u) => `$${Number(u || 0).toFixed(2)}`;
  const gradeClass = (score) => (score >= 80 ? "ok" : score >= 60 ? "info" : "warn");
  const healthClass = (h) => (h === "healthy" ? "ok" : h === "degraded" ? "info" : "warn");

  function renderStatsFilterBar(filters, stats, loading) {
    const avail = stats?.available_filters || {};
    const cats = avail.categories || ["fswarm", "swarm_review", "autopilot", "optimizer", "relay", "offload", "vector"];
    const backends = avail.backends || [];
    const statuses = avail.statuses || [];
    const rangePills = RANGES.map(([val, label]) =>
      `<button type="button" class="pill ${filters.range === val ? "active" : ""}" data-st-range="${val}" aria-pressed="${filters.range === val ? "true" : "false"}">${label}</button>`
    ).join("");
    const optHtml = (items, cur, placeholder) =>
      `<option value="">${esc(placeholder)}</option>` + items.map((x) => `<option value="${esc(x)}" ${cur === x ? "selected" : ""}>${esc(x)}</option>`).join("");
    return `<div class="card faserf-glass-refractive filter-bar" role="region" aria-label="Statistics filters">
      <div class="row" style="flex-wrap:wrap;padding:0">
        <div class="actions-inline" role="group" aria-label="Time range">${rangePills}</div>
        <div class="actions-inline" style="flex-wrap:wrap">
          <select data-st-filter="category" aria-label="Filter by source category">${optHtml(cats, filters.category, "All sources")}</select>
          <select data-st-filter="backend" aria-label="Filter by backend">${optHtml(backends, filters.backend, "All backends")}</select>
          <select data-st-filter="status" aria-label="Filter by status">${optHtml(statuses, filters.status, "All statuses")}</select>
          <input data-st-filter="repo" aria-label="Filter by repo" placeholder="repo..." value="${esc(filters.repo || "")}" style="width:96px" />
          <button type="button" class="ghost" data-st-refresh ${loading ? "disabled" : ""}>${loading ? "…" : "Refresh"}</button>
          <button type="button" class="ghost" data-st-sync title="Sync redacted metrics to PostgreSQL if configured">PG Sync</button>
        </div>
      </div>
    </div>`;
  }

  function renderSavingsBars(savings) {
    const src = savings?.by_source || {};
    const rows = [
      ["fswarm vs. swarm", Number(src.fswarm?.saved_tokens || 0), src.fswarm?.saved_usd || 0, `${src.fswarm?.events || 0} ext`],
      ["tokrim (CLI)", Number(src.tokrim?.est_tokens_saved || 0), src.tokrim?.est_usd_saved || 0, src.tokrim?.available ? `${src.tokrim.runs} runs · ${src.tokrim.saved_pct}%` : "n/a"],
      ["context-tui", Number(src.context_tui?.est_tokens_saved || 0), src.context_tui?.est_usd_saved || 0, src.context_tui?.available ? `${src.context_tui.sessions_count} sess` : "n/a"],
      ["Prompt Optimizer", Number(src.optimizer?.saved_tokens || 0), src.optimizer?.saved_usd || 0, `${src.optimizer?.optimized || 0} ok · ${src.optimizer?.rejected_no_gain || 0} rej · ${fmtMs(src.optimizer?.total_elapsed_ms)}`],
      ["Relay / Offload", Number(src.relay_offload?.saved_tokens || 0), src.relay_offload?.saved_usd || 0, `${src.relay_offload?.ok || 0} ok`],
      ["Autopilot", Number(src.autopilot?.saved_tokens || 0), src.autopilot?.saved_usd || 0, `${src.autopilot?.waves_ok || 0} waves · ${src.autopilot?.events || 0} ev`],
      ["Vector Memory", Number(src.vector_memory?.saved_tokens || 0), src.vector_memory?.saved_usd || 0, `${src.vector_memory?.hits || 0} hits`],
    ];
    const maxTok = Math.max(1, ...rows.map((r) => r[1]));
    return rows.map(([label, tok, usd, meta]) => {
      const pct = Math.round((tok / maxTok) * 100);
      return `<div class="bar-row"><div class="bar-head"><span><strong>${esc(label)}</strong> <span class="muted">${esc(meta)}</span></span><span class="faserf-num muted">~${fmtTok(tok)} (${fmtUsd(usd)})</span></div><div class="bar-track"><div class="bar-fill" style="width:${pct}%"></div></div></div>`;
    }).join("");
  }

  function renderOverviewStats(stats, filters, loading, errorMsg) {
    const bar = renderStatsFilterBar(filters, stats, loading);
    if (errorMsg) return `${bar}<div class="card faserf-glass-refractive muted" role="alert">Stats error: ${esc(errorMsg)}</div>`;
    if (!stats) return `${bar}<div class="card faserf-glass-refractive muted" role="status">Loading statistics&hellip;</div>`;
    const eff = stats.efficiency || {};
    const sav = stats.savings || {};
    const fs = sav.fswarm_vs_swarm || {};
    const tot = sav.totals || {};
    const err = stats.errors || {};
    const ins = (eff.insights || []).slice(0, 3);
    const quotaTxt = tot.est_quota_pct_saved != null ? ` · ~${tot.est_quota_pct_saved}% quota` : "";
    const pg = stats.pg_sync || {};
    const pgTxt = pg.status ? ` · PG: ${pg.status}${pg.unsynced_count ? ` (${pg.unsynced_count})` : ""}` : "";
    const ap = stats.autopilot || {};
    const apCard = ap.total_events ? `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Autopilot Efficiency &amp; Waves</strong><span class="pill ${gradeClass(ap.efficiency_score ?? 0)}">Score ${ap.efficiency_score ?? 0} (${esc(ap.grade || "N/A")})</span></div>
      <div class="muted">Waves: ${ap.waves?.completed ?? 0} ok / ${ap.waves?.failed ?? 0} fail / ${ap.waves?.skipped ?? 0} skip · Sanity: ${ap.sanity?.approved ?? 0} ok / ${ap.sanity?.rejected ?? 0} rej (avg ${Number(ap.sanity?.avg_score || 0).toFixed(2)}) · Deploy: ${ap.actions?.dev_deploy_ok ?? 0}/${ap.actions?.dev_deploy_fail ?? 0} · Merge: ${ap.actions?.automerged ?? 0} · Proposals: ${ap.actions?.proposals_created ?? 0} · RB: ${ap.actions?.rollbacks ?? 0} · Saved: ~${fmtTok(ap.tokens?.saved_tokens)} (${fmtUsd(ap.tokens?.saved_usd)}) · Quota burn: ${Number(ap.quota?.total_burn_pct || 0).toFixed(1)}%</div>
    </div>` : "";
    return `${bar}
    <div class="kpi-grid">
      <div class="kpi faserf-glass-refractive"><span class="muted">Efficiency Score</span><strong class="faserf-num">${eff.score ?? 0}/100 <span class="pill ${gradeClass(eff.score ?? 0)}">${esc(eff.grade || "C")}</span></strong></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">Total Saved (${esc(filters.range)})</span><strong class="faserf-num">~${fmtTok(tot.total_saved_tokens)}</strong><span class="muted">${fmtUsd(tot.total_saved_usd)}${esc(quotaTxt)}${esc(pgTxt)}</span></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">fswarm Offload</span><strong class="faserf-num">${fs.offload_pct ?? 0}%</strong><span class="muted">${fs.fswarm_external_ok ?? 0}/${fs.fswarm_total_tasks ?? 0} tasks</span></div>
      <div class="kpi faserf-glass-refractive"><span class="muted">Swarm Problems</span><strong class="faserf-num">${err.total_problems ?? 0}</strong><span class="muted">${fmtMs(err.total_wasted_ms)} wasted</span></div>
    </div>
    <div class="card faserf-glass-refractive"><div class="row"><strong>Savings Breakdown (Hybrid: exact + est.)</strong><span class="muted">${esc(fs.comparison_note || "")}</span></div>${renderSavingsBars(sav)}</div>
    ${ins.length ? `<div class="card faserf-glass-refractive"><div class="row"><strong>Efficiency Diagnosis</strong><span class="muted">1st-try ${eff.components?.first_attempt_success_pct ?? 0}% · TimeEff ${eff.components?.time_efficiency_pct ?? 0}%</span></div>${ins.map((i) => `<div class="insight-item"><span class="pill ${i.severity === "high" ? "warn" : i.severity === "medium" ? "info" : "ok"}">${esc(i.severity)}</span> <strong>${esc(i.title)}</strong> <span class="muted">${esc(i.detail)}</span></div>`).join("")}</div>` : ""}`;
  }

  function renderSwarmStats(stats, filters, loading) {
    const bar = renderStatsFilterBar(filters, stats, loading);
    if (!stats) return `${bar}<div class="card faserf-glass-refractive muted">Loading swarm efficiency metrics&hellip;</div>`;
    const fs = stats.savings?.fswarm_vs_swarm || {};
    const eff = stats.efficiency || {};
    const comp = eff.components || {};
    const backends = eff.backends || [];
    const sugs = eff.tuning_suggestions || [];
    const tableRows = backends.map((b) => `<tr>
      <td><strong>${esc(b.backend)}</strong></td>
      <td class="faserf-num">${b.ok}/${b.calls}</td>
      <td class="faserf-num">${b.first_try_pct}%</td>
      <td class="faserf-num">${fmtMs(b.avg_ms)} / ${fmtMs(b.p95_ms)}</td>
      <td class="faserf-num">${fmtMs(b.wasted_ms)}</td>
      <td><span class="pill ${healthClass(b.health)}">${esc(b.health)}</span></td>
    </tr>`).join("");
    const tuneHtml = sugs.map((s) => `<div class="row"><span><strong>${esc(s.title)}</strong><div class="muted">${esc(s.reason)}</div></span>${s.safe_auto ? `<button type="button" class="primary" data-apply-tune="${esc(s.id)}">Apply</button>` : '<span class="pill info">manual</span>'}</div>`).join("");
    const ap = stats.autopilot || {};
    const apCard = ap.total_events ? `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Autopilot Efficiency &amp; Waves</strong><span class="pill ${gradeClass(ap.efficiency_score ?? 0)}">Score ${ap.efficiency_score ?? 0} (${esc(ap.grade || "N/A")})</span></div>
      <div class="muted">Waves: ${ap.waves?.completed ?? 0} ok / ${ap.waves?.failed ?? 0} fail / ${ap.waves?.skipped ?? 0} skip · Sanity: ${ap.sanity?.approved ?? 0} ok / ${ap.sanity?.rejected ?? 0} rej (avg ${Number(ap.sanity?.avg_score || 0).toFixed(2)}) · Deploy: ${ap.actions?.dev_deploy_ok ?? 0}/${ap.actions?.dev_deploy_fail ?? 0} · Merge: ${ap.actions?.automerged ?? 0} · Proposals: ${ap.actions?.proposals_created ?? 0} · RB: ${ap.actions?.rollbacks ?? 0} · Saved: ~${fmtTok(ap.tokens?.saved_tokens)} (${fmtUsd(ap.tokens?.saved_usd)}) · Quota burn: ${Number(ap.quota?.total_burn_pct || 0).toFixed(1)}%</div>
    </div>` : "";
    return `${bar}
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>fswarm vs. Native AGY Swarm (${esc(filters.range)})</strong><span class="pill ${gradeClass(eff.score ?? 0)}">Score ${eff.score ?? 0} (${esc(eff.grade || "C")})</span></div>
      <div class="kpi-grid" style="margin-top:6px;margin-bottom:4px">
        <div class="kpi"><span class="muted">External Offloaded</span><strong class="faserf-num">${fs.fswarm_external_ok ?? 0}/${fs.fswarm_total_tasks ?? 0} (${fs.offload_pct ?? 0}%)</strong><span class="muted">~${fmtTok(fs.fswarm_saved_tokens)} saved (${fmtUsd(fs.fswarm_saved_usd)})</span></div>
        <div class="kpi"><span class="muted">Swarm / Subagents</span><strong class="faserf-num">${fs.native_swarm_only_calls ?? 0} / ${fs.subagent_calls ?? 0}</strong><span class="muted">${fs.native_swarm_workers ?? 0} workers · ${fmtTok(fs.native_swarm_tokens)} tok</span></div>
        <div class="kpi"><span class="muted">Wasted / Fallbacks</span><strong class="faserf-num">${eff.summary?.wasted_time_pct ?? 0}%</strong><span class="muted">${fmtMs(eff.summary?.total_wasted_ms)} · ${fs.fswarm_local_fallbacks ?? 0} leak(s)</span></div>
      </div>
      <div class="muted">1st-try: ${comp.first_attempt_success_pct ?? 0}% · Offload: ${comp.offload_pct ?? 0}% · TimeEff: ${comp.time_efficiency_pct ?? 0}% · LowLeak: ${comp.low_leak_pct ?? 0}% · ${esc(fs.comparison_note || "")}</div>
    </div>
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>Backend Efficiency Matrix</strong><span class="muted">${backends.length} backend(s)</span></div>
      ${backends.length ? `<div class="table-wrap"><table class="stats-table"><thead><tr><th>Backend</th><th>OK/Calls</th><th>1st-Try</th><th>Avg/p95</th><th>Wasted</th><th>Health</th></tr></thead><tbody>${tableRows}</tbody></table></div>` : '<div class="muted" style="padding-top:4px">No backend dispatches in selected filter window.</div>'}
    </div>
    ${apCard}
    ${tuneHtml ? `<div class="card faserf-glass-refractive"><div class="row"><strong>Auto-Tuning Suggestions</strong><span class="pill warn">${sugs.length}</span></div>${tuneHtml}</div>` : ""}`;
  }

  function renderLogsStats(stats, filters, loading) {
    const bar = renderStatsFilterBar(filters, stats, loading);
    const err = stats?.errors || {};
    const grouped = err.by_backend_and_type || [];
    const rowsHtml = grouped.slice(0, 12).map((r) => `<div class="row">
      <span><span class="pill warn">${esc(r.count)}x</span> <strong>${esc(r.backend)}</strong> · <span class="accent-txt">${esc(r.problem_type)}</span> <span class="muted">(${fmtMs(r.wasted_ms)})</span><div class="muted">${esc(String(r.sample_error || "").slice(0, 120))}</div></span>
      <button type="button" class="ghost" data-st-pick-be="${esc(r.backend)}">Filter</button>
    </div>`).join("");
    const ap = stats.autopilot || {};
    const apCard = ap.total_events ? `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Autopilot Efficiency &amp; Waves</strong><span class="pill ${gradeClass(ap.efficiency_score ?? 0)}">Score ${ap.efficiency_score ?? 0} (${esc(ap.grade || "N/A")})</span></div>
      <div class="muted">Waves: ${ap.waves?.completed ?? 0} ok / ${ap.waves?.failed ?? 0} fail / ${ap.waves?.skipped ?? 0} skip · Sanity: ${ap.sanity?.approved ?? 0} ok / ${ap.sanity?.rejected ?? 0} rej (avg ${Number(ap.sanity?.avg_score || 0).toFixed(2)}) · Deploy: ${ap.actions?.dev_deploy_ok ?? 0}/${ap.actions?.dev_deploy_fail ?? 0} · Merge: ${ap.actions?.automerged ?? 0} · Proposals: ${ap.actions?.proposals_created ?? 0} · RB: ${ap.actions?.rollbacks ?? 0} · Saved: ~${fmtTok(ap.tokens?.saved_tokens)} (${fmtUsd(ap.tokens?.saved_usd)}) · Quota burn: ${Number(ap.quota?.total_burn_pct || 0).toFixed(1)}%</div>
    </div>` : "";
    return `${bar}
    <div class="card faserf-glass-refractive">
      <div class="row"><strong>Swarm Errors &amp; Problems (${err.total_problems ?? 0})</strong><span class="muted">${fmtMs(err.total_wasted_ms)} wasted</span></div>
      ${rowsHtml || '<div class="muted" style="padding-top:4px">No swarm problems in selected window.</div>'}
    </div>`;
  }

  function bindStatsHandlers(root, ctx) {
    root.querySelectorAll("[data-st-range]").forEach((btn) => btn.addEventListener("click", () => {
      ctx.setFilter("range", btn.dataset.stRange);
    }));
    root.querySelectorAll("[data-st-filter]").forEach((el) => {
      const ev = el.tagName === "INPUT" ? "change" : "change";
      el.addEventListener(ev, () => ctx.setFilter(el.dataset.stFilter, el.value.trim()));
    });
    root.querySelectorAll("[data-st-pick-be]").forEach((btn) => btn.addEventListener("click", () => {
      ctx.setFilter("backend", btn.dataset.stPickBe);
    }));
    root.querySelector("[data-st-refresh]")?.addEventListener("click", () => ctx.refreshStats());
    root.querySelector("[data-st-sync]")?.addEventListener("click", (e) => ctx.syncStats(e.currentTarget));
    root.querySelectorAll("[data-apply-tune]").forEach((btn) => btn.addEventListener("click", (e) => ctx.applyTune(btn.dataset.applyTune, e.currentTarget)));
  }

  return { renderOverviewStats, renderSwarmStats, renderLogsStats, bindStatsHandlers };
}
