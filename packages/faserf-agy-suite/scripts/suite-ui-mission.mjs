/**
 * Live Swarm Mission Control sub-views (Board Feed, Members & Worktree Diffs,
 * Interactive SVG Graph + Timeline Replay, Guardrails & 3-Lens Review Settings).
 * Uses strictly @faserf/tokens v11 CSS variables — zero hardcoded hex colors or external URLs.
 */
export function createMissionHelpers(esc) {
  function renderSubNav(subTab, mission) {
    const mCnt = (mission?.members || []).length;
    const pCnt = (mission?.posts || []).length;
    const rCnt = (mission?.review_runs || []).length;
    const tabs = [
      ["control", "Control & Fleet"],
      ["board", `Live Board (${pCnt})`],
      ["members", `Members & Diffs (${mCnt})`],
      ["graph", `Graph & Replay (${rCnt} rev)`],
    ];
    return `<div class="card faserf-glass-refractive" style="padding:8px 10px"><div class="row" style="padding:0"><div class="actions-inline" style="flex-wrap:wrap">${tabs.map(([id, label]) => `<button type="button" class="pill ${subTab === id ? "active" : ""}" data-sw-sub="${id}">${esc(label)}</button>`).join("")}</div><button type="button" class="ghost" id="btn-mc-refresh">Refresh Live</button></div></div>`;
  }

  function renderGuardrailsCard(mods) {
    const gr = mods.guardrails || {};
    const rl = mods.review_lens || {};
    const up = mods.updates || {};
    const chain = (rl.fallback_chain || []).map((s) => `${s.backend}${s.model ? "/" + s.model : ""}`).join(" -> ");
    return `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Lifecycle Guardrails &amp; 3-Lens Audit</strong><span class="pill ok">v1.7</span></div>
      <div class="row"><span>Hooks</span><span class="actions-inline" style="flex-wrap:wrap">
        <label class="muted"><input type="checkbox" id="gr-cmd" ${gr.command_guard_enabled !== false ? "checked" : ""} /> Cmd Guard</label>
        <label class="muted"><input type="checkbox" id="gr-stop" ${gr.stop_gate_enabled !== false ? "checked" : ""} /> Stop Gate</label>
        <label class="muted"><input type="checkbox" id="gr-cmp" ${gr.compaction_watch_enabled !== false ? "checked" : ""} /> Compaction Watch</label>
        <label class="muted"><input type="checkbox" id="gr-acmp" ${gr.auto_compact_headless !== false ? "checked" : ""} /> Auto-Compact Headless</label>
        <label class="muted"><input type="checkbox" id="gr-aud" ${gr.post_tool_audit_enabled !== false ? "checked" : ""} /> PostTool Audit</label>
        <label class="muted"><input type="checkbox" id="gr-edit" ${gr.post_edit_guard_enabled !== false ? "checked" : ""} /> Post-Edit Guard</label>
        <label class="muted"><input type="checkbox" id="gr-pc" ${gr.pre_commit_gate_enabled !== false ? "checked" : ""} /> Pre-Commit Gate</label>
        <label class="muted"><input type="checkbox" id="gr-413" ${gr.protocol_413_guard_enabled !== false ? "checked" : ""} /> Protocol 413</label>
      </span></div>
      <div class="row"><span>Strict Reviewer / Model Gates</span><span class="actions-inline" style="flex-wrap:wrap">
        <label class="muted"><input type="checkbox" id="gr-rev" ${gr.reviewer_gate_enabled ? "checked" : ""} /> Phase 4 Gate</label>
        <label class="muted"><input type="checkbox" id="gr-mod" ${gr.require_explicit_swarm_model ? "checked" : ""} /> Explicit Swarm Model</label>
        <span class="muted">Compact KB:</span><input id="gr-kb" type="number" min="100" max="4096" value="${esc(gr.compaction_threshold_kb ?? 550)}" style="width:72px" />
      </span></div>
      <div class="row"><span>3-Lens Review Chain</span><span class="muted">${esc(chain || "omniroute -> agx -> hermes -> agy")}</span></div>
      <div class="row"><span>Opt-In 24h Update Alerts</span><span class="actions-inline"><label class="muted"><input type="checkbox" id="up-en" ${up.enabled ? "checked" : ""} /> Enable</label><button type="button" class="ghost" id="btn-up-chk">Check Now</button></span></div>
    </div>`;
  }

  function renderBoardView(mission, filter) {
    const posts = (mission?.posts || []).filter((p) => {
      if (filter.source && p.source !== filter.source) return false;
      if (filter.q && !`${p.from_label || ""} ${p.text || ""}`.toLowerCase().includes(filter.q.toLowerCase())) return false;
      return true;
    });
    const ws = mission?.workspace || {};
    const ap = mission?.autopilot || {};
    const apBanner = ap.active && ap.session
      ? `<div class="row"><span><strong>Autopilot:</strong> ${esc(ap.session.mode)} · wave ${esc((ap.session.waves_completed ?? 0) + 1)} · quota ${esc(ap.session.last_quota?.remaining_pct ?? "?")}% (${esc(ap.session.last_quota?.band || "")})</span><span class="pill ok">${esc(ap.remaining_minutes ?? 0)}m left</span></div>`
      : "";
    const wsBanner = ws.active && ws.manifest
      ? `<div class="row"><span><strong>Active Slice:</strong> ${esc(ws.manifest.slice_id)} (${esc(ws.manifest.status)} · ${esc(ws.manifest.mode)})</span><span class="pill info">${esc(ws.age_hours ?? 0)}h</span></div>`
      : '<div class="muted">No active .faserf-swarm/ plan staged.</div>';
    return `<div class="card faserf-glass-refractive">${apBanner}${wsBanner}</div>
      <div class="card faserf-glass-refractive">
        <div class="row"><strong>Unified Board Feed (${posts.length})</strong><span class="actions-inline">
          <select id="mc-src" aria-label="Filter feed source"><option value="" ${!filter.source ? "selected" : ""}>All</option><option value="native" ${filter.source === "native" ? "selected" : ""}>Native</option><option value="fswarm" ${filter.source === "fswarm" ? "selected" : ""}>Fleet</option><option value="reviewer" ${filter.source === "reviewer" ? "selected" : ""}>Reviewers</option><option value="scrum" ${filter.source === "scrum" ? "selected" : ""}>Scrum / HA</option></select>
          <input id="mc-q" aria-label="Search board feed" placeholder="Search posts..." value="${esc(filter.q || "")}" style="width:140px" />
        </span></div>
        ${posts.slice(-40).reverse().map((p) => `<div class="row" style="flex-direction:column;align-items:stretch;gap:3px"><div style="display:flex;justify-content:space-between;gap:8px"><span><span class="pill ${p.source === "native" ? "ok" : (p.source === "reviewer" ? "warn" : "info")}">${esc(p.source)}</span> <strong>${esc(p.from_label || p.from)}</strong></span><span class="muted">${esc(String(p.at || "").slice(11, 19))}</span></div><div class="muted" style="white-space:pre-wrap">${esc(String(p.text || "").slice(0, 320))}</div></div>`).join("") || '<div class="muted">No board messages observed yet.</div>'}
      </div>`;
  }

  function renderMembersView(mission, activeDiff) {
    const members = mission?.members || [];
    const wts = mission?.worktrees || [];
    const runs = mission?.review_runs || [];
    const diffBox = activeDiff ? `<div class="card faserf-glass-refractive"><div class="row"><strong>Worktree Diff: ${esc(activeDiff.worker_id)}</strong><span class="pill info">${(activeDiff.untracked || []).length} untracked</span></div><pre class="code-box">${esc(String(activeDiff.diff || "(clean)").slice(0, 4000))}</pre></div>` : "";
    return `<div class="card faserf-glass-refractive"><div class="row"><strong>Swarm &amp; Fleet Members (${members.length})</strong></div>
        ${members.map((m) => `<div class="row"><span><span class="pill ${m.source === "native" ? "ok" : "info"}">${esc(m.source)}</span> <strong>${esc(m.name)}</strong> <span class="muted">${esc(m.model || "")} · ${esc(m.workspace || "")}</span></span><span class="pill ${m.state === "failed" ? "warn" : "ok"}">${esc(m.state)}</span></div>`).join("") || '<div class="muted">No active members observed.</div>'}
      </div>
      <div class="card faserf-glass-refractive"><div class="row"><strong>Isolated Worktrees (${wts.length})</strong></div>
        ${wts.map((w) => `<div class="row"><span><strong>${esc(w.worker_id)}</strong> <span class="muted">${esc(w.dirty_count)} dirty</span></span><span class="actions-inline"><button type="button" class="ghost" data-wt-diff="${esc(w.worker_id)}">Diff</button><button type="button" class="ghost" data-wt-rm="${esc(w.worker_id)}">Remove</button></span></div>`).join("") || '<div class="muted">No managed worktrees under .faserf-swarm/worktrees/.</div>'}
      </div>${diffBox}
      <div class="card faserf-glass-refractive"><div class="row"><strong>3-Lens Review Runs (${runs.length})</strong><span class="actions-inline"><button type="button" class="ghost" id="btn-lr-blind">Dry Blind</button><button type="button" class="ghost" id="btn-lr-acc">Dry Accept</button></span></div>
        ${runs.slice(0, 10).map((r) => `<div class="row"><span><strong>${esc(r.lens)}</strong> <span class="muted">${esc(r.id)} · ${esc((r.attempts || []).length)} step(s)</span></span><span class="actions-inline"><span class="pill ${r.verdict === "PASS" ? "ok" : (r.verdict === "ISSUES" || r.verdict === "BLOCKED" ? "warn" : "info")}">${esc(r.verdict || r.status)}</span>${r.status === "running" ? `<button type="button" class="ghost" data-rev-cancel="${esc(r.id)}">Cancel</button>` : ""}</span></div>`).join("") || '<div class="muted">No 3-lens review runs recorded yet.</div>'}
      </div>`;
  }

  function renderGraphView(mission, replayIdx) {
    const nodes = mission?.graph?.nodes || [];
    const posts = mission?.posts || [];
    const total = posts.length;
    const step = total ? Math.max(0, Math.min(total, replayIdx ?? total)) : 0;
    const visiblePosts = posts.slice(0, step);
    const edgeCounts = {};
    visiblePosts.forEach((p) => (p.to || []).forEach((t) => { const k = `${p.from}=>${t}`; edgeCounts[k] = (edgeCounts[k] || 0) + 1; }));
    const w = 540, h = 240, cx = w / 2, cy = h / 2, rad = Math.min(w, h) * 0.36;
    const pos = {};
    nodes.forEach((n, i) => {
      const a = (Math.PI * 2 * i) / Math.max(1, nodes.length) - Math.PI / 2;
      pos[n.id] = { x: Math.round(cx + Math.cos(a) * rad), y: Math.round(cy + Math.sin(a) * rad) };
    });
    const lines = Object.entries(edgeCounts).map(([k, cnt]) => {
      const [a, b] = k.split("=>");
      if (!pos[a] || !pos[b]) return "";
      return `<line x1="${pos[a].x}" y1="${pos[a].y}" x2="${pos[b].x}" y2="${pos[b].y}" stroke="var(--faserf-accent)" stroke-width="${Math.min(4, 1 + cnt)}" stroke-opacity="0.72" />`;
    }).join("");
    const circles = nodes.map((n) => {
      const p = pos[n.id];
      const fill = n.source === "native" ? "var(--faserf-ok)" : (n.source === "reviewer" ? "var(--faserf-warn)" : "var(--faserf-info)");
      return `<g><circle cx="${p.x}" cy="${p.y}" r="14" fill="var(--faserf-surface-2)" stroke="${fill}" stroke-width="2.5" /><text x="${p.x}" y="${p.y + 26}" text-anchor="middle" fill="var(--faserf-text)" font-size="10">${esc(String(n.label || "").slice(0, 14))}</text></g>`;
    }).join("");
    const lastPost = step > 0 ? visiblePosts[step - 1] : null;
    const svg = nodes.length
      ? `<svg viewBox="0 0 ${w} ${h}" width="100%" style="max-height:240px;display:block;background:var(--faserf-surface-2);border:1px solid var(--faserf-border);border-radius:var(--faserf-radius-sm)">${lines}${circles}</svg>`
      : '<div class="muted" style="padding:16px 0">No graph nodes observed yet. Start a /swarm, /fswarm, or 3-lens review run.</div>';
    return `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Interaction Graph &amp; Timeline Replay (${step}/${total})</strong><span class="actions-inline"><button type="button" class="ghost" id="btn-rp-prev">Prev</button><button type="button" class="primary" id="btn-rp-play">Play/Pause</button><button type="button" class="ghost" id="btn-rp-next">Next</button></span></div>
      ${svg}
      ${lastPost ? `<div class="muted" style="margin-top:6px"><strong>Step ${step}:</strong> ${esc(lastPost.from_label || lastPost.from)} — ${esc(String(lastPost.text || "").slice(0, 160))}</div>` : ""}
    </div>`;
  }

  function bindMissionHandlers(c, { on, callTool, bridge, toast, withBusy, setSubTab, setFilter, refreshMission, setDiff, stepReplay, toggleReplay }) {
    const cfg = (id, key, msg, fn = (e) => e.target.checked) => on(id, "change", (e) => callTool("suite_update_config", { key, value: fn(e) }).then(() => toast(msg)));
    c.querySelectorAll("[data-sw-sub]").forEach((b) => b.addEventListener("click", () => setSubTab(b.dataset.swSub)));
    on("btn-mc-refresh", "click", (e) => withBusy(e.currentTarget, refreshMission));
    cfg("gr-cmd", "modules.guardrails.command_guard_enabled", "Command guard updated");
    cfg("gr-stop", "modules.guardrails.stop_gate_enabled", "Stop gate updated");
    cfg("gr-cmp", "modules.guardrails.compaction_watch_enabled", "Compaction watch updated");
    cfg("gr-acmp", "modules.guardrails.auto_compact_headless", "Headless auto-compact updated");
    cfg("gr-aud", "modules.guardrails.post_tool_audit_enabled", "PostTool audit updated");
    cfg("gr-edit", "modules.guardrails.post_edit_guard_enabled", "Post-edit guard updated");
    cfg("gr-pc", "modules.guardrails.pre_commit_gate_enabled", "Pre-commit gate updated");
    cfg("gr-413", "modules.guardrails.protocol_413_guard_enabled", "Protocol 413 guard updated");
    cfg("gr-rev", "modules.guardrails.reviewer_gate_enabled", "Reviewer gate updated");
    cfg("gr-mod", "modules.guardrails.require_explicit_swarm_model", "Explicit swarm model rule updated");
    cfg("gr-kb", "modules.guardrails.compaction_threshold_kb", "Compaction KB updated", (e) => Number(e.target.value));
    cfg("up-en", "modules.updates.enabled", "Update alerts updated");
    on("btn-up-chk", "click", (e) => withBusy(e.currentTarget, async () => { const r = await bridge.callServerTool("suite_update_check", { action: "check" }); const s = r?.structuredContent; toast(s?.update_available ? `Update v${s.latest} available!` : `Up to date (v${s?.current || "1.7.0"})`); }));
    on("mc-src", "change", (e) => setFilter("source", e.target.value));
    on("mc-q", "input", (e) => setFilter("q", e.target.value));
    c.querySelectorAll("[data-wt-diff]").forEach((b) => b.addEventListener("click", (e) => withBusy(e.currentTarget, async () => { const r = await bridge.callServerTool("suite_worktree_manage", { action: "diff", worker_id: b.dataset.wtDiff }); if (r?.structuredContent) setDiff(r.structuredContent); })));
    c.querySelectorAll("[data-wt-rm]").forEach((b) => b.addEventListener("click", (e) => withBusy(e.currentTarget, async () => { await bridge.callServerTool("suite_worktree_manage", { action: "remove", worker_id: b.dataset.wtRm, force: true }); toast(`Removed worktree ${b.dataset.wtRm}`); await refreshMission(); })));
    c.querySelectorAll("[data-rev-cancel]").forEach((b) => b.addEventListener("click", (e) => withBusy(e.currentTarget, async () => { await bridge.callServerTool("suite_review_run_cancel", { run_id: b.dataset.revCancel }); toast("Cancel requested"); await refreshMission(); })));
    on("btn-lr-blind", "click", (e) => withBusy(e.currentTarget, async () => { await bridge.callServerTool("suite_lens_review", { lens: "blind", dry_run: true }); toast("Blind lens dry-run OK"); await refreshMission(); }));
    on("btn-lr-acc", "click", (e) => withBusy(e.currentTarget, async () => { await bridge.callServerTool("suite_lens_review", { lens: "acceptance", dry_run: true }); toast("Acceptance lens dry-run OK"); await refreshMission(); }));
    on("btn-rp-prev", "click", () => stepReplay(-1));
    on("btn-rp-next", "click", () => stepReplay(1));
    on("btn-rp-play", "click", () => toggleReplay());
  }

  return { renderSubNav, renderGuardrailsCard, renderBoardView, renderMembersView, renderGraphView, bindMissionHandlers };
}
