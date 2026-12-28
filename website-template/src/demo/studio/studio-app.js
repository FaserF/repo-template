/* Centralized Multi-Device Demo Studio — Cross-Device State Bus & Controller */
(function () {
  'use strict';

  var STATE_KEY = 'faserf_studio_state_v2';

  function loadData() {
    if (window.__FASERF_DEMO_CONFIG__ && window.__FASERF_DEMO_CONFIG__.launcherData) {
      return Promise.resolve(window.__FASERF_DEMO_CONFIG__.launcherData);
    }
    return fetch('./demo-data.json').then(function (r) {
      if (!r.ok) throw new Error('demo-data.json HTTP ' + r.status);
      return r.json();
    });
  }

  function clone(v) {
    return JSON.parse(JSON.stringify(v == null ? null : v));
  }

  function makeStore(data) {
    var saved = null;
    try {
      var raw = sessionStorage.getItem(STATE_KEY);
      if (raw) saved = JSON.parse(raw);
    } catch (_) { /* ignore storage errors */ }

    var listeners = [];
    var nowTime = function () {
      var d = new Date();
      return String(d.getHours()).padStart(2, '0') + ':' + String(d.getMinutes()).padStart(2, '0');
    };

    var store = {
      data: data,
      activeTab: (saved && saved.activeTab) || (window.__FASERF_DEMO_CONFIG__ && window.__FASERF_DEMO_CONFIG__.defaultDevice) || 'tv',
      activeScenario: (saved && saved.activeScenario) || 'living_room',
      activePreset: (saved && saved.activePreset) || 'default',
      wallpaperIdx: (saved && typeof saved.wallpaperIdx === 'number') ? saved.wallpaperIdx : 0,
      haEntities: (saved && Array.isArray(saved.haEntities)) ? saved.haEntities : clone(data.haEntities || []),
      tvTabIdx: (saved && typeof saved.tvTabIdx === 'number') ? saved.tvTabIdx : 0,
      tvTileIdx: (saved && typeof saved.tvTileIdx === 'number') ? saved.tvTileIdx : 0,
      tvFocusZone: (saved && saved.tvFocusZone) || 'tiles',
      tvStatus: (saved && saved.tvStatus) || 'Ready · Use Arrow keys, D-Pad, or Phone Remote',
      tvVolume: (saved && typeof saved.tvVolume === 'number') ? saved.tvVolume : 42,
      cinemaIdx: (saved && typeof saved.cinemaIdx === 'number') ? saved.cinemaIdx : 0,
      cinemaPlaying: (saved && typeof saved.cinemaPlaying === 'boolean') ? saved.cinemaPlaying : true,
      musicIdx: (saved && typeof saved.musicIdx === 'number') ? saved.musicIdx : 0,
      musicPlaying: (saved && typeof saved.musicPlaying === 'boolean') ? saved.musicPlaying : true,
      videoTierIdx: (saved && typeof saved.videoTierIdx === 'number') ? saved.videoTierIdx : 0,
      castPaired: Boolean(saved && saved.castPaired),
      phoneTab: (saved && saved.phoneTab) || 'home',
      syncLog: (saved && Array.isArray(saved.syncLog))
        ? saved.syncLog
        : [{ source: 'Studio', msg: 'Cross-device bus connected (synthetic state)', at: nowTime() }],
      subscribe: function (fn) { listeners.push(fn); },
      log: function (source, msg) {
        store.syncLog.unshift({ source: source, msg: msg, at: nowTime() });
        if (store.syncLog.length > 24) store.syncLog.pop();
      },
      save: function () {
        try {
          sessionStorage.setItem(STATE_KEY, JSON.stringify({
            activeTab: store.activeTab,
            activeScenario: store.activeScenario,
            activePreset: store.activePreset,
            wallpaperIdx: store.wallpaperIdx,
            haEntities: store.haEntities,
            tvTabIdx: store.tvTabIdx,
            tvTileIdx: store.tvTileIdx,
            tvFocusZone: store.tvFocusZone,
            tvStatus: store.tvStatus,
            tvVolume: store.tvVolume,
            cinemaIdx: store.cinemaIdx,
            cinemaPlaying: store.cinemaPlaying,
            musicIdx: store.musicIdx,
            musicPlaying: store.musicPlaying,
            videoTierIdx: store.videoTierIdx,
            castPaired: store.castPaired,
            phoneTab: store.phoneTab,
            syncLog: store.syncLog,
          }));
        } catch (_) { /* ignore */ }
      },
      emit: function () {
        store.save();
        listeners.forEach(function (fn) { try { fn(); } catch (_) { /* ignore */ } });
      },
      toggleEntity: function (id, sourceLabel) {
        var ent = store.haEntities.find(function (e) { return e.id === id; });
        if (!ent) return;
        ent.on = !ent.on;
        store.log(sourceLabel, ent.name + ' → ' + (ent.on ? 'ON' : 'OFF'));
        store.tvStatus = sourceLabel + ': ' + ent.name + ' turned ' + (ent.on ? 'ON' : 'OFF');
        store.emit();
      },
      setBrightness: function (id, val, sourceLabel) {
        var ent = store.haEntities.find(function (e) { return e.id === id; });
        if (!ent) return;
        ent.brightness = Math.max(0, Math.min(100, Number(val)));
        ent.on = ent.brightness > 0;
        ent.detail = ent.on ? ent.brightness + '% Warm' : 'Standby';
        store.log(sourceLabel, ent.name + ' brightness → ' + ent.brightness + '%');
        store.emit();
      },
      applyScenario: function (scenarioId) {
        store.activeScenario = scenarioId;
        var wps = data.wallpapers || [];
        if (scenarioId === 'cinema_night') {
          store.activePreset = 'faserf_default';
          store.wallpaperIdx = wps.length > 2 ? 2 : 0;
          store.tvTabIdx = 1; // Cinema
          store.haEntities.forEach(function (e) {
            if (/bias|ambilight/i.test(e.name + ' ' + e.id)) { e.on = true; e.brightness = 75; e.detail = '75% Cyan Glow'; }
            else if (/floor lamp/i.test(e.name)) { e.on = true; e.brightness = 15; e.detail = '15% Dim'; }
            else if (/scene/i.test(e.name)) { e.on = true; }
          });
          store.tvStatus = 'Scenario: Cinema Night — bias glow ON, floor lamp dimmed, libmpv HUD open.';
        } else if (scenarioId === 'kids_mode') {
          store.activePreset = 'minimal_standalone';
          store.wallpaperIdx = wps.length > 3 ? 3 : 0;
          store.tvTabIdx = 0;
          store.tvTileIdx = 0;
          store.haEntities.forEach(function (e) {
            if (/floor lamp/i.test(e.name)) { e.on = true; e.brightness = 80; e.detail = '80% Daylight'; }
            if (/bias|scene/i.test(e.name)) { e.on = false; }
          });
          store.tvStatus = 'Scenario: Kids Mode — safe preset active, opt-in plugins hidden, daylight lamp on.';
        } else {
          store.activePreset = 'default';
          store.wallpaperIdx = 0;
          store.tvTabIdx = 0;
          store.tvTileIdx = 0;
          store.haEntities.forEach(function (e) {
            if (/floor lamp/i.test(e.name)) { e.on = true; e.brightness = 45; e.detail = '45% Warm'; }
            if (/bias/i.test(e.name)) { e.on = false; e.detail = 'Standby'; }
            if (/scene/i.test(e.name)) { e.on = false; }
          });
          store.tvStatus = 'Scenario: Living Room — default preset, glass dock ready.';
        }
        store.log('Scenario', 'Applied "' + scenarioId.replace('_', ' ') + '" across TV & Phone');
        store.emit();
      },
      pluginEnabled: function (p) {
        if (p.coreProtected || p.removable === false) return true;
        if (p.presetDefaults && typeof p.presetDefaults[store.activePreset] === 'boolean') {
          return p.presetDefaults[store.activePreset];
        }
        return p.availability !== 'opt_in';
      },
    };
    return store;
  }

  function randomCode() {
    var a = String(100 + Math.floor(Math.random() * 900));
    var b = String(100 + Math.floor(Math.random() * 900));
    return a + ' ' + b;
  }

  function hydrateIcons() {
    var backIcon = document.getElementById('back-icon');
    if (backIcon) backIcon.innerHTML = window.StudioIcons.html('back');
    document.querySelectorAll('[data-icon]').forEach(function (node) {
      node.innerHTML = window.StudioIcons.html(node.getAttribute('data-icon'));
    });
  }

  function initThemeButton() {
    var btn = document.getElementById('theme-cycle-btn');
    if (!btn) return;
    var modes = ['dark', 'oled', 'light'];
    var getMode = function () {
      var m = document.documentElement.dataset.faserfTheme || 'dark';
      return modes.indexOf(m) >= 0 ? m : 'dark';
    };
    var render = function () {
      var m = getMode();
      var ico = m === 'light' ? 'sun' : (m === 'oled' ? 'oled' : 'moon');
      btn.innerHTML = window.StudioIcons.html(ico);
      btn.title = 'Theme: ' + m.toUpperCase() + ' (click to cycle)';
      btn.setAttribute('aria-label', btn.title);
    };
    btn.addEventListener('click', function () {
      var next = modes[(modes.indexOf(getMode()) + 1) % modes.length];
      document.documentElement.dataset.faserfTheme = next;
      if (next === 'oled') {
        document.documentElement.setAttribute('data-faserf-oled', '');
        try { localStorage.setItem('faserf-theme', 'dark'); localStorage.setItem('faserf-oled', '1'); } catch (_) {}
      } else {
        document.documentElement.removeAttribute('data-faserf-oled');
        try { localStorage.setItem('faserf-theme', next); localStorage.setItem('faserf-oled', '0'); } catch (_) {}
      }
      render();
    });
    render();
  }

  function hydrateBrand(data) {
    var brand = data.brand || 'Cevlon';
    var titleEl = document.getElementById('studio-title');
    if (titleEl) titleEl.textContent = brand;
    document.title = brand + ' — Multi-Device Live Demo Studio';

    var logo = document.getElementById('studio-logo');
    if (logo) {
      logo.addEventListener('error', function () { logo.hidden = true; });
      logo.addEventListener('load', function () { logo.hidden = false; });
      if (logo.complete && logo.naturalWidth > 0) logo.hidden = false;
    }

    var pSum = data.pluginSummary || {};
    var vaCount = (data.virtualApps || data.coreSix || []).length;
    var presetCount = (data.presets || []).length || 3;
    var sub = document.getElementById('studio-sub');
    if (sub && pSum.total) {
      sub.textContent = pSum.total + ' plugins (' + (pSum.coreOs || 0) + ' core · ' + (pSum.defaultOn || 0) + ' default · ' + (pSum.optIn || 0) + ' opt-in) · ' + vaCount + ' apps · ' + presetCount + ' presets';
    }
    var webTitle = document.getElementById('web-hub-title');
    if (webTitle) webTitle.textContent = brand + ' Web Hub (React 19 PWA)';
  }

  document.addEventListener('DOMContentLoaded', function () {
    hydrateIcons();
    initThemeButton();

    loadData().then(function (data) {
      hydrateBrand(data);
      var store = makeStore(data);
      var tvMount = document.getElementById('tv-mount');
      var phoneMount = document.getElementById('phone-mount');
      var dialog = document.getElementById('cast-dialog');
      var codeEl = document.getElementById('cast-code');
      var iframe = document.getElementById('web-hub-iframe');
      var frameWrap = document.getElementById('web-frame-wrap');

      var openCastDialog = function () {
        if (!dialog) return;
        codeEl.textContent = randomCode();
        if (typeof dialog.showModal === 'function') dialog.showModal();
        else dialog.setAttribute('open', 'open');
      };

      var tvSim = window.createTvSimulator(tvMount, store);
      var phoneSim = window.createPhoneSimulator(phoneMount, store, openCastDialog, tvSim);

      window.__FASERF_DEMO_RESET__ = function () {
        try { sessionStorage.removeItem(STATE_KEY); } catch (_) {}
        location.reload();
      };

      var syncScenarioBtns = function () {
        document.querySelectorAll('.scenario-btn').forEach(function (b) {
          b.classList.toggle('is-active', b.getAttribute('data-scenario') === store.activeScenario);
        });
      };
      document.querySelectorAll('.scenario-btn').forEach(function (btn) {
        btn.addEventListener('click', function () {
          store.applyScenario(btn.getAttribute('data-scenario'));
        });
      });
      store.subscribe(syncScenarioBtns);
      syncScenarioBtns();

      // Cast dialog wiring
      var regen = document.getElementById('cast-regen-btn');
      var confirm = document.getElementById('cast-confirm-btn');
      var close = document.getElementById('cast-close-btn');
      if (regen) regen.addEventListener('click', function () { codeEl.textContent = randomCode(); });
      if (confirm) confirm.addEventListener('click', function () {
        store.castPaired = true;
        store.log('Cast', 'Paired Phone ↔ Living Room TV (AES-256-GCM)');
        store.emit();
        if (typeof dialog.close === 'function') dialog.close();
      });
      if (close) close.addEventListener('click', function () {
        if (typeof dialog.close === 'function') dialog.close();
      });

      // Web Hub viewport switcher
      document.querySelectorAll('.vp-btn').forEach(function (b) {
        b.addEventListener('click', function () {
          var mode = b.getAttribute('data-vp');
          document.querySelectorAll('.vp-btn').forEach(function (x) { x.classList.toggle('is-active', x === b); });
          if (frameWrap) frameWrap.classList.toggle('is-mobile', mode === 'mobile');
        });
      });

      // Device tabs
      var tabMap = [
        { id: 'tv', btn: document.getElementById('tab-tv'), panel: document.getElementById('panel-tv') },
        { id: 'phone', btn: document.getElementById('tab-phone'), panel: document.getElementById('panel-phone') },
        { id: 'web', btn: document.getElementById('tab-web'), panel: document.getElementById('panel-web') },
      ];
      function selectTab(nextId, moveFocus) {
        store.activeTab = nextId;
        store.save();
        tabMap.forEach(function (t) {
          var on = t.id === nextId;
          t.btn.setAttribute('aria-selected', on ? 'true' : 'false');
          t.btn.setAttribute('tabindex', on ? '0' : '-1');
          t.panel.hidden = !on;
          if (on && moveFocus) t.btn.focus();
        });
        if (nextId === 'web' && iframe && !iframe.getAttribute('src')) {
          iframe.setAttribute('src', iframe.getAttribute('data-src'));
        }
        if (nextId === 'tv') tvSim.refresh();
        if (nextId === 'phone') phoneSim.refresh();
      }
      tabMap.forEach(function (t, idx) {
        t.btn.addEventListener('click', function () { selectTab(t.id, false); });
        t.btn.addEventListener('keydown', function (ev) {
          var nextIdx = -1;
          if (ev.key === 'ArrowRight') nextIdx = (idx + 1) % tabMap.length;
          else if (ev.key === 'ArrowLeft') nextIdx = (idx - 1 + tabMap.length) % tabMap.length;
          else if (ev.key === 'Home') nextIdx = 0;
          else if (ev.key === 'End') nextIdx = tabMap.length - 1;
          if (nextIdx >= 0) {
            ev.preventDefault();
            ev.stopPropagation();
            selectTab(tabMap[nextIdx].id, true);
          }
        });
      });
      selectTab(store.activeTab, false);

      // Keyboard D-Pad on TV tab
      document.addEventListener('keydown', function (ev) {
        if (store.activeTab !== 'tv') return;
        if (dialog && dialog.open) return;
        if (ev.target && typeof ev.target.closest === 'function' && ev.target.closest('[role="tablist"]')) return;
        if (['ArrowLeft', 'ArrowRight', 'ArrowUp', 'ArrowDown', 'Enter', 'Escape'].indexOf(ev.key) >= 0) {
          var tag = (ev.target && ev.target.tagName) || '';
          if (ev.key === 'Enter' && (tag === 'BUTTON' || tag === 'A')) return;
          if (ev.key.indexOf('Arrow') === 0) ev.preventDefault();
          tvSim.handleKey(ev.key, 'Keyboard');
        }
      });
    }).catch(function (err) {
      var mount = document.getElementById('tv-mount');
      if (mount) mount.textContent = 'Demo data unavailable: ' + err.message;
    });
  });
})();
