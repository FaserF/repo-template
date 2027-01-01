/**
 * Compact live Cyber-Orb mascot controls card for the Settings -> Theme tab.
 * Follows BDR-001 sober copy and uses only @faserf/tokens CSS classes.
 */
export function createMascotHelpers(esc) {
  const HATS = [
    ["seasonal_auto", "Seasonal Auto"],
    ["none", "Minimal (None)"],
    ["propeller_cap", "Propeller Cap"],
    ["cyber_visor", "Cyber Visor"],
    ["dj_headphones", "DJ Headphones"],
    ["wizard_hat", "Wizard Hat"],
    ["pirate_bandana", "Pirate Bandana"],
    ["astronaut_helmet", "Astro Dome"],
    ["halo_crown", "Gold Halo"],
    ["pixel_shades", "Pixel Shades"],
    ["royal_crown", "Royal Crown"],
  ];
  const PERCHES = [
    ["auto", "Auto (lift while working)"],
    ["box", "Above composer"],
    ["above-queue", "Above queue"],
    ["top-right", "Top right"],
  ];
  const ACTS = [
    "idle", "thinking", "deepthink", "coding", "writing", "reading",
    "searching", "browsing", "running", "testing", "debugging", "git",
    "installing", "deploying", "waiting", "swarm", "compacting", "sleeping",
    "coffee", "juggling", "music", "gaming", "party", "error", "done",
  ];

  let mascotState = null;
  let previewAct = "coding";

  const renderCard = (mods) => {
    const th = mods.theme || {};
    const liveOn = th.live_mascot !== false;
    const hat = mascotState?.hat || th.mascot_hat || "seasonal_auto";
    const perch = mascotState?.perch || th.mascot_perch || "auto";
    const glint = mascotState?.glintEyes ?? th.mascot_glint_eyes ?? true;
    const curAct = mascotState?.act || "idle";
    const subs = mascotState?.subagentCount || 0;
    const targetBadge = mascotState
      ? `<span class="pill ${mascotState.live_root_active ? "ok" : "warn"}">${mascotState.live_root_active ? "live swap active" : "repo-safe standby"}</span>`
      : "";
    const optList = (items, cur) => items.map(([v, l]) => `<option value="${esc(v)}" ${cur === v ? "selected" : ""}>${esc(l)}</option>`).join("");
    const actOpts = ACTS.map((a) => `<option value="${esc(a)}" ${previewAct === a ? "selected" : ""}>${esc(a)}</option>`).join("");
    return `<div class="card faserf-glass-refractive">
      <div class="row"><strong>Live Activity Mascot</strong><span class="actions-inline">${targetBadge}<input type="checkbox" id="ms-live" aria-label="Enable live activity mascot" ${liveOn ? "checked" : ""} /></span></div>
      <div class="row"><span>Outfit / Hat</span><select id="ms-hat" aria-label="Mascot hat">${optList(HATS, hat)}</select></div>
      <div class="row"><span>Perch Position</span><select id="ms-perch" aria-label="Mascot perch position">${optList(PERCHES, perch)}</select></div>
      <div class="row"><span>Eye Glint</span><input type="checkbox" id="ms-glint" aria-label="Enable mascot eye glint" ${glint ? "checked" : ""} /></div>
      <div class="row" style="flex-wrap:wrap"><span>Preview Activity</span><span class="actions-inline"><select id="ms-act" aria-label="Preview mascot activity">${actOpts}</select><button type="button" class="ghost" id="btn-ms-trig">Trigger</button><button type="button" class="ghost" id="btn-ms-ref">Refresh</button></span></div>
      <div class="muted">State: <strong>${esc(curAct)}</strong>${subs > 0 ? ` · Subagents: ${esc(subs)}` : ""} · Uses runtime-only wallpaper swaps outside git checkouts.</div>
    </div>`;
  };

  const refreshState = async (bridge, render) => {
    try {
      const r = await bridge.callServerTool("suite_mascot_state", {});
      if (r?.structuredContent) { mascotState = r.structuredContent; render(); }
    } catch { /* non-fatal status read */ }
  };

  const bindHandlers = (c, { on, callTool, bridge, toast, withBusy, render }) => {
    const sync = (args, label) => callTool("suite_mascot_set", args).then((r) => {
      if (r?.structuredContent) mascotState = r.structuredContent;
      toast(label);
      render();
    });
    on("ms-live", "change", (e) => sync({ live_mascot: e.target.checked }, `Live mascot ${e.target.checked ? "ON" : "OFF"}`));
    on("ms-hat", "change", (e) => sync({ hat: e.target.value }, `Hat: ${e.target.value}`));
    on("ms-perch", "change", (e) => sync({ perch: e.target.value }, `Perch: ${e.target.value}`));
    on("ms-glint", "change", (e) => sync({ glintEyes: e.target.checked }, `Eye glint ${e.target.checked ? "ON" : "OFF"}`));
    on("ms-act", "change", (e) => { previewAct = e.target.value; });
    on("btn-ms-trig", "click", (e) => withBusy(e.currentTarget, async () => {
      const act = document.getElementById("ms-act")?.value || previewAct;
      const r = await bridge.callServerTool("suite_mascot_action", { act, detail: `preview: ${act}`, subagentCount: act === "swarm" ? 3 : 0 });
      if (r?.structuredContent) { mascotState = r.structuredContent; render(); toast(`Mascot: ${act}`); }
    }));
    on("btn-ms-ref", "click", (e) => withBusy(e.currentTarget, () => refreshState(bridge, render)));
  };

  return { renderCard, bindHandlers, refreshState };
}
