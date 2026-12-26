(function () {
  "use strict";

  const state = {
    status: { repo: "", apps: 0, apks: 0, sources: 0, updated_at: "", can_write: false, mode: "static" },
    files: [],
    config: { patch_list: [], arches: [] },
    runs: [],
    filter: "",
    editingApp: null,
  };

  const $ = (id) => document.getElementById(id);

  function showToast(msg, ms = 3200) {
    const el = $("toast");
    el.textContent = msg;
    el.hidden = false;
    window.clearTimeout(el._timer);
    el._timer = window.setTimeout(() => { el.hidden = true; }, ms);
  }

  function formatDate(iso) {
    if (!iso) return "—";
    const d = new Date(iso);
    if (Number.isNaN(d.getTime())) return iso;
    return d.toISOString().slice(0, 16).replace("T", " ") + " UTC";
  }

  async function fetchJson(url, opts) {
    const res = await fetch(url, opts);
    if (!res.ok) throw new Error(`HTTP ${res.status}`);
    return res.json();
  }

  function withFeedToken(url) {
    const token = ($("feed-token-input").value || "").trim();
    if (!token) return url;
    const sep = url.includes("?") ? "&" : "?";
    return `${url}${sep}token=${encodeURIComponent(token)}`;
  }

  function updateFeedUrls() {
    const origin = window.location.origin;
    const base = window.location.pathname.replace(/\/[^/]*$/, "");
    const fdroid = withFeedToken(`${origin}${base}/repo/index-v2.json`);
    const obtainium = withFeedToken(`${origin}${base}/obtainium.json`);
    $("fdroid-url").value = fdroid;
    $("obtainium-url").value = obtainium;
    $("obtainium-download").href = withFeedToken("obtainium.json");
  }

  function renderStats() {
    $("stat-apps").textContent = String(state.status.apps || state.config.patch_list.length || 0);
    $("stat-apks").textContent = String(state.status.apks || state.files.length || 0);
    $("stat-sources").textContent = String(state.status.sources || 0);
    $("stat-updated").textContent = formatDate(state.status.updated_at);
    if (state.status.repo) $("footer-repo").textContent = state.status.repo;

    const badge = $("mode-badge");
    if (state.status.can_write) {
      badge.textContent = "Read/Write API";
      badge.className = "badge badge-success";
      $("btn-rebuild-all").hidden = false;
      $("btn-add-app").hidden = false;
    } else if (state.status.mode === "api-readonly") {
      badge.textContent = "Read-Only API";
      badge.className = "badge badge-info";
    } else {
      badge.textContent = "Static Mode";
      badge.className = "badge badge-warning";
    }
  }

  function renderApps() {
    const grid = $("apps-grid");
    grid.replaceChildren();
    const q = state.filter.toLowerCase();
    const fileByApp = new Map();
    for (const f of state.files) {
      fileByApp.set((f.app_name || "").toLowerCase(), f);
    }

    const apps = state.config.patch_list.length
      ? state.config.patch_list
      : state.files.map((f) => ({ app_name: f.app_name, source: f.source, arches: [f.arch] }));

    const filtered = apps.filter((a) => {
      if (!q) return true;
      return `${a.app_name} ${a.source}`.toLowerCase().includes(q);
    });

    if (!filtered.length) {
      const empty = document.createElement("p");
      empty.className = "muted";
      empty.textContent = "No matching apps found.";
      grid.appendChild(empty);
      return;
    }

    for (const app of filtered) {
      const file = fileByApp.get((app.app_name || "").toLowerCase());
      const card = document.createElement("article");
      card.className = "app-card";

      const head = document.createElement("div");
      head.className = "app-card-head";
      const h3 = document.createElement("h3");
      h3.className = "app-name";
      h3.textContent = app.app_name;
      const pill = document.createElement("span");
      pill.className = file && file.apk ? "badge badge-success" : "badge badge-warning";
      pill.textContent = file && file.version ? `v${file.version}` : "Pending";
      head.append(h3, pill);

      const meta = document.createElement("div");
      meta.className = "app-meta";
      const archList = Array.isArray(app.arches) ? app.arches.join(", ") : (file ? file.arch : "arm64-v8a");
      meta.textContent = `Source: ${app.source || "default"} · Arch: ${archList}`;

      const actions = document.createElement("div");
      actions.className = "app-actions";
      if (file && file.download_url) {
        const dl = document.createElement("a");
        dl.className = "btn btn-primary btn-sm";
        dl.href = withFeedToken(file.download_url);
        dl.textContent = "Download APK";
        actions.appendChild(dl);
      }
      if (state.status.can_write) {
        const rb = document.createElement("button");
        rb.className = "btn btn-secondary btn-sm";
        rb.type = "button";
        rb.textContent = "Rebuild";
        rb.addEventListener("click", () => triggerDispatch(app.app_name));
        actions.appendChild(rb);

        const rm = document.createElement("button");
        rm.className = "btn btn-ghost btn-sm btn-danger";
        rm.type = "button";
        rm.textContent = "Remove";
        rm.addEventListener("click", () => removeApp(app.app_name));
        actions.appendChild(rm);
      }

      card.append(head, meta, actions);
      grid.appendChild(card);
    }
  }

  function renderRuns() {
    const list = $("runs-list");
    list.replaceChildren();
    if (!state.runs.length) {
      const p = document.createElement("p");
      p.className = "muted";
      p.textContent = "No workflow runs loaded (requires live Pages Functions API).";
      list.appendChild(p);
      return;
    }

    for (const r of state.runs) {
      const card = document.createElement("article");
      card.className = "run-card";
      const left = document.createElement("div");
      const title = document.createElement("div");
      title.className = "run-title";
      title.textContent = r.name || "Morphe Build";
      const meta = document.createElement("div");
      meta.className = "muted small";
      meta.textContent = `#${r.run_number || r.id} · ${r.event || "dispatch"} · ${formatDate(r.created_at)}`;
      left.append(title, meta);

      const right = document.createElement("div");
      right.style.display = "flex";
      right.style.gap = "0.45rem";
      right.style.alignItems = "center";
      const badge = document.createElement("span");
      const ok = r.conclusion === "success";
      const fail = r.conclusion === "failure" || r.conclusion === "cancelled";
      badge.className = `badge ${ok ? "badge-success" : fail ? "badge-danger" : "badge-info"}`;
      badge.textContent = r.conclusion || r.status || "unknown";
      right.appendChild(badge);
      if (r.html_url) {
        const link = document.createElement("a");
        link.className = "btn btn-ghost btn-sm";
        link.href = r.html_url;
        link.target = "_blank";
        link.rel = "noopener";
        link.textContent = "Logs";
        right.appendChild(link);
      }

      card.append(left, right);
      list.appendChild(card);
    }
  }

  async function loadRuns() {
    try {
      const data = await fetchJson("/api/runs");
      state.runs = Array.isArray(data.runs) ? data.runs : [];
    } catch (_err) {
      state.runs = [];
    }
    renderRuns();
  }

  async function triggerDispatch(targetApp) {
    try {
      await fetchJson("/api/run", {
        method: "POST",
        headers: { "Content-Type": "application/json" },
        body: JSON.stringify({
          target_apps: targetApp || "",
          force_full_rebuild: !targetApp,
        }),
      });
      showToast(targetApp ? `Triggered rebuild for ${targetApp}` : "Triggered full rebuild");
      window.setTimeout(loadRuns, 1500);
    } catch (err) {
      showToast(`Dispatch failed: ${err.message}`);
    }
  }

  async function saveConfig(nextPatchList, nextArches) {
    await fetchJson("/api/config", {
      method: "PUT",
      headers: { "Content-Type": "application/json" },
      body: JSON.stringify({ patch_list: nextPatchList, arches: nextArches }),
    });
    state.config = { patch_list: nextPatchList, arches: nextArches };
    state.status.apps = nextPatchList.length;
    renderStats();
    renderApps();
  }

  async function removeApp(appName) {
    // @allow-native-dialog — lightweight zero-dependency portal confirmation
    if (!window.confirm(`Remove "${appName}" from patch-config.json?`)) return;
    try {
      const nextPatch = state.config.patch_list.filter((a) => a.app_name !== appName);
      const nextArches = state.config.arches.filter((a) => a.app_name !== appName);
      await saveConfig(nextPatch, nextArches);
      showToast(`Removed ${appName}`);
    } catch (err) {
      showToast(`Remove failed: ${err.message}`);
    }
  }

  function showQrModal(url) {
    const box = $("qr-container");
    box.replaceChildren();
    const img = document.createElement("img");
    img.width = 200;
    img.height = 200;
    img.alt = "QR Code";
    img.src = `https://api.qrserver.com/v1/create-qr-code/?size=200x200&data=${encodeURIComponent(url)}`;
    box.appendChild(img);
    $("qr-url-label").textContent = url;
    $("modal-qr").showModal();
  }

  function activateTab(btn) {
    const name = btn.dataset.tab;
    document.querySelectorAll(".tab").forEach((b) => {
      const active = b === btn;
      b.classList.toggle("active", active);
      b.setAttribute("aria-selected", String(active));
      b.setAttribute("tabindex", active ? "0" : "-1");
    });
    document.querySelectorAll(".tab-panel").forEach((p) => {
      const active = p.id === `panel-${name}`;
      p.classList.toggle("active", active);
      p.hidden = !active;
    });
    if (name === "runs") loadRuns();
  }

  function setupTabs() {
    const tabs = [...document.querySelectorAll(".tab")];
    tabs.forEach((btn, idx) => {
      btn.addEventListener("click", () => activateTab(btn));
      btn.addEventListener("keydown", (ev) => {
        if (ev.key === "ArrowRight" || ev.key === "ArrowLeft") {
          ev.preventDefault();
          const dir = ev.key === "ArrowRight" ? 1 : -1;
          const next = tabs[(idx + dir + tabs.length) % tabs.length];
          next.focus();
          activateTab(next);
        } else if (ev.key === "Home") {
          ev.preventDefault();
          tabs[0].focus();
          activateTab(tabs[0]);
        } else if (ev.key === "End") {
          ev.preventDefault();
          tabs[tabs.length - 1].focus();
          activateTab(tabs[tabs.length - 1]);
        }
      });
    });
  }

  function setupInspector() {
    const zone = $("inspector-dropzone");
    const input = $("inspector-file");
    const out = $("inspector-output");

    async function handleFile(file) {
      if (!file || !window.AutoMorphInspector) return;
      try {
        const info = await window.AutoMorphInspector.inspectApkFile(file);
        out.hidden = false;
        out.replaceChildren();
        const h3 = document.createElement("h3");
        h3.textContent = info.fileName;
        const tbl = document.createElement("table");
        tbl.className = "meta-table";
        const rows = [
          ["Size", info.fileSize],
          ["Archive Entries", String(info.entryCount)],
          ["AndroidManifest.xml", info.hasManifest ? "Present" : "Missing"],
          ["resources.arsc", info.hasResources ? "Present" : "Missing"],
          ["DEX Files", String(info.dexCount)],
          ["ABIs", info.abis.join(", ") || "Universal / none"],
          ["Signatures", info.signatures.join(", ") || "None detected"],
          ["Nested APKs", info.nestedApks.join(", ") || "None"],
        ];
        for (const [k, v] of rows) {
          const tr = document.createElement("tr");
          const th = document.createElement("th");
          th.textContent = k;
          const td = document.createElement("td");
          td.textContent = v;
          tr.append(th, td);
          tbl.appendChild(tr);
        }
        out.append(h3, tbl);
      } catch (err) {
        out.hidden = false;
        out.textContent = `Inspection error: ${err.message}`;
      }
    }

    zone.addEventListener("click", () => input.click());
    zone.addEventListener("keydown", (e) => { if (e.key === "Enter" || e.key === " ") input.click(); });
    zone.addEventListener("dragover", (e) => { e.preventDefault(); zone.classList.add("dragover"); });
    zone.addEventListener("dragleave", () => zone.classList.remove("dragover"));
    zone.addEventListener("drop", (e) => {
      e.preventDefault();
      zone.classList.remove("dragover");
      handleFile(e.dataTransfer.files[0]);
    });
    input.addEventListener("change", () => handleFile(input.files[0]));
  }

  function setupModals() {
    const appModal = $("modal-app");
    $("btn-add-app").addEventListener("click", () => {
      $("form-app-error").hidden = true;
      $("field-app-name").value = "";
      $("field-source").value = "";
      $("field-arches").value = "arm64-v8a";
      appModal.showModal();
    });
    $("modal-app-close").addEventListener("click", () => appModal.close());
    $("modal-app-cancel").addEventListener("click", () => appModal.close());
    $("modal-qr-close").addEventListener("click", () => $("modal-qr").close());

    $("form-app").addEventListener("submit", async (e) => {
      e.preventDefault();
      const errEl = $("form-app-error");
      const appName = $("field-app-name").value.trim().toLowerCase();
      const source = $("field-source").value.trim();
      const arches = $("field-arches").value.split(",").map((s) => s.trim()).filter(Boolean);
      try {
        const nextPatch = state.config.patch_list.filter((a) => a.app_name !== appName);
        nextPatch.push({ app_name: appName, source });
        const nextArches = state.config.arches.filter((a) => a.app_name !== appName);
        nextArches.push({ app_name: appName, source, arches });
        await saveConfig(nextPatch, nextArches);
        appModal.close();
        showToast(`Saved ${appName}`);
      } catch (err) {
        errEl.textContent = err.message;
        errEl.hidden = false;
      }
    });
  }

  async function init() {
    setupTabs();
    setupInspector();
    setupModals();

    const themeBtn = $("btn-theme");
    const oledBtn = $("btn-oled");
    const applyPortalTheme = (mode, oled) => {
      const root = document.documentElement;
      const eff = mode === "light" || mode === "dark"
        ? mode
        : (window.matchMedia && window.matchMedia("(prefers-color-scheme: light)").matches ? "light" : "dark");
      root.setAttribute("data-faserf-theme", mode);
      root.setAttribute("data-theme", eff);
      if (eff === "dark" && oled) root.setAttribute("data-faserf-oled", "");
      else root.removeAttribute("data-faserf-oled");
      if (themeBtn) themeBtn.textContent = mode.charAt(0).toUpperCase() + mode.slice(1);
      if (oledBtn) {
        oledBtn.disabled = eff !== "dark";
        oledBtn.setAttribute("aria-pressed", eff === "dark" && oled ? "true" : "false");
      }
      try {
        localStorage.setItem("faserf-theme", mode);
        localStorage.setItem("faserf-oled", oled ? "1" : "0");
      } catch (_e) {}
    };
    let curMode = document.documentElement.getAttribute("data-faserf-theme") || "auto";
    let curOled = document.documentElement.hasAttribute("data-faserf-oled");
    applyPortalTheme(curMode, curOled);
    themeBtn?.addEventListener("click", () => {
      const order = ["auto", "light", "dark"];
      curMode = order[(order.indexOf(curMode) + 1) % order.length];
      applyPortalTheme(curMode, curOled);
    });
    oledBtn?.addEventListener("click", () => {
      curOled = !curOled;
      applyPortalTheme(curMode, curOled);
    });
    $("app-search").addEventListener("input", (e) => { state.filter = e.target.value; renderApps(); });
    $("feed-token-input").addEventListener("input", () => { updateFeedUrls(); renderApps(); });
    $("btn-rebuild-all").addEventListener("click", () => triggerDispatch(""));
    $("btn-refresh-runs").addEventListener("click", loadRuns);

    document.querySelectorAll("[data-copy]").forEach((btn) => {
      btn.addEventListener("click", async () => {
        const val = $(btn.dataset.copy).value;
        await navigator.clipboard.writeText(val);
        showToast("Copied URL to clipboard");
      });
    });
    document.querySelectorAll("[data-qr]").forEach((btn) => {
      btn.addEventListener("click", () => showQrModal($(btn.dataset.qr).value));
    });

    try {
      const [statusData, filesData] = await Promise.all([
        fetchJson("data/status.json"),
        fetchJson("data/files.json"),
      ]);
      state.status = { ...state.status, ...statusData };
      state.files = Array.isArray(filesData.files) ? filesData.files : [];
      state.config.patch_list = Array.isArray(statusData.patch_list) ? statusData.patch_list : [];
      state.config.arches = Array.isArray(statusData.arch_config) ? statusData.arch_config : [];
    } catch (err) {
      showToast(`Static data warning: ${err.message}`);
    }

    try {
      const liveStatus = await fetchJson("/api/status");
      state.status = { ...state.status, ...liveStatus, mode: liveStatus.can_write ? "api-rw" : "api-readonly" };
    } catch (_err) {
      // Pure static mode (no Pages Functions)
    }

    updateFeedUrls();
    renderStats();
    renderApps();
  }

  document.addEventListener("DOMContentLoaded", init);
})();
