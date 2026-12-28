/* Centralized Multi-Device Demo Studio — Pixel 10 Pro (M3 Expressive) Simulator */
(function (global) {
  'use strict';

  var NAV_ITEMS = [
    { id: 'home', label: 'Home', icon: 'home' },
    { id: 'smart', label: 'Smart', icon: 'light' },
    { id: 'music', label: 'Music', icon: 'music' },
    { id: 'remote', label: 'Remote', icon: 'remote' },
    { id: 'plugins', label: 'Plugins', icon: 'plugins' },
  ];

  function el(tag, attrs, children) {
    var node = document.createElement(tag);
    Object.entries(attrs || {}).forEach(function (pair) {
      var k = pair[0];
      var v = pair[1];
      if (k === 'className') node.className = v;
      else if (k === 'html') node.innerHTML = v;
      else if (k === 'onClick') node.addEventListener('click', v);
      else if (k === 'onInput') node.addEventListener('input', v);
      else if (v !== undefined && v !== null) node.setAttribute(k, String(v));
    });
    (children || []).forEach(function (c) {
      if (c === null || c === undefined) return;
      node.appendChild(typeof c === 'string' ? document.createTextNode(c) : c);
    });
    return node;
  }

  function createPhoneSimulator(mount, store, openCastDialog, tvSim) {
    var I = global.StudioIcons;
    var pluginQuery = '';
    var pluginFilter = 'all';
    var roomFilter = 'All';

    function getTracks() {
      var list = store.data.musicTracks || [];
      return list.length ? list : [
        { title: 'Midnight Skyline', artist: 'Synthetic Synthwave', provider: 'Spotify Demo', gradient: 'linear-gradient(135deg,#0ea5e9,#6366f1)', lyrics: ['Neon rain falls across the glass', 'Living room lights fade into blue', 'Midnight skyline calling home'] },
        { title: 'Glass Horizon', artist: 'Cinema Ambient Trio', provider: 'Jellyfin Demo', gradient: 'linear-gradient(135deg,#10b981,#0f766e)', lyrics: ['Echoes drift through open halls', 'Frames align at twenty-four', 'Quiet bass beneath the stars'] },
      ];
    }

    function getTiers() {
      var list = store.data.videoTiers || [];
      return list.length
        ? list.map(function (t) { return t.tier; })
        : ['Tier 1: SmartTube', 'Tier 2: Morphe YT', 'Tier 3: ReVanced YT', 'Tier 4: Official YT'];
    }

    function renderHome() {
      var wps = store.data.wallpapers || [];
      var wp = wps[store.wallpaperIdx % Math.max(1, wps.length)] || {};
      var pSum = store.data.pluginSummary || { total: (store.data.plugins || []).length };
      var style = wp.file ? 'background-image:url("./assets/wallpapers/' + wp.file + '")' : 'background:linear-gradient(160deg,#0f172a,#1e3a5f)';
      var apps = [
        { name: 'Smart Home', icon: 'light', bg: '#10b981', go: 'smart' },
        { name: 'Music Hub', icon: 'music', bg: '#0ea5e9', go: 'music' },
        { name: 'TV Remote', icon: 'remote', bg: '#6366f1', go: 'remote' },
        { name: 'Plugins', icon: 'plugins', bg: '#f59e0b', go: 'plugins' },
        { name: 'Cinema', icon: 'film', bg: '#ec4899', fn: function () { store.tvTabIdx = 1; store.activeTab = 'tv'; document.getElementById('tab-tv').click(); } },
        { name: 'Hermes AI', icon: 'bot', bg: '#8b5cf6', fn: function () { store.tvTabIdx = 3; store.activeTab = 'tv'; document.getElementById('tab-tv').click(); } },
        { name: 'Cast TV', icon: 'cast', bg: '#14b8a6', fn: openCastDialog },
        { name: 'Messages', icon: 'msg', bg: '#3b82f6', fn: function () { store.log('Phone', 'Unified inbox opened (synthetic demo)'); store.emit(); } },
      ];
      return el('div', { className: 'phone-body is-home', style: style }, [
        el('div', { className: 'm3-glance' }, [
          el('strong', {}, ['Mon, 28 Dec · 18°C']),
          el('span', {}, [store.activeScenario === 'cinema_night' ? 'Cinema Night active' : (store.activeScenario === 'kids_mode' ? 'Kids Mode safe profile' : 'Good evening · All systems OK')]),
        ]),
        el('button', {
          type: 'button',
          className: 'm3-connect-pill',
          onClick: function () { store.phoneTab = 'plugins'; store.emit(); },
        }, ['Connected · ' + pSum.total + ' Plugins →']),
        el('div', { className: 'm3-app-grid' },
          apps.map(function (a) {
            return el('button', {
              type: 'button',
              className: 'm3-app-btn',
              onClick: function () { if (a.go) { store.phoneTab = a.go; store.emit(); } else if (a.fn) a.fn(); },
            }, [
              el('span', { className: 'm3-app-icon', style: 'background:' + a.bg, html: I.html(a.icon) }),
              el('span', {}, [a.name]),
            ]);
          })
        ),
        el('div', { className: 'm3-search-pill', html: I.html('search') + '<span>Search apps, lights &amp; plugins…</span>' }),
      ]);
    }

    function renderSmart() {
      var rooms = ['All'];
      store.haEntities.forEach(function (e) { if (e.room && rooms.indexOf(e.room) < 0) rooms.push(e.room); });
      var list = store.haEntities.filter(function (e) { return roomFilter === 'All' || e.room === roomFilter; });
      return el('div', { className: 'phone-body' }, [
        el('div', { className: 'phone-card' }, [
          el('h3', {}, ['Home Assistant · Live Sync']),
          el('div', { className: 'chip-row' },
            rooms.map(function (r) {
              return el('button', {
                type: 'button',
                className: 'mini-chip' + (roomFilter === r ? ' is-active' : ''),
                onClick: function () { roomFilter = r; render(); },
              }, [r]);
            })
          ),
          el('div', { className: 'ha-grid' },
            list.map(function (ent) {
              var isLight = /light/i.test(String(ent.domain || ent.name));
              var tileChildren = [
                el('div', { className: 'ha-tile__top' }, [
                  el('span', { html: I.html(isLight ? 'light' : (/climate/i.test(ent.domain || '') ? 'climate' : (/media/i.test(ent.domain || '') ? 'tv' : 'scene'))) }),
                  el('span', {}, [ent.on ? 'ON' : 'OFF']),
                ]),
                el('strong', {}, [ent.name]),
                el('span', {}, [ent.detail]),
              ];
              return el('div', { className: 'ha-tile' + (ent.on ? ' is-on' : ''), role: 'group' }, [
                el('button', {
                  type: 'button',
                  style: 'border:0;background:transparent;text-align:left;padding:0;cursor:pointer;display:flex;flex-direction:column;gap:0.2rem;',
                  'aria-pressed': ent.on ? 'true' : 'false',
                  onClick: function () { store.toggleEntity(ent.id, 'Phone'); },
                }, tileChildren),
                isLight ? el('input', {
                  type: 'range',
                  className: 'ha-slider',
                  min: '0',
                  max: '100',
                  value: String(ent.on ? (ent.brightness != null ? ent.brightness : 60) : 0),
                  'aria-label': ent.name + ' brightness',
                  onInput: function (ev) { store.setBrightness(ent.id, ev.target.value, 'Phone'); },
                }) : null,
              ]);
            })
          ),
        ]),
      ]);
    }

    function renderMusic() {
      var tracks = getTracks();
      var track = tracks[store.musicIdx % tracks.length];
      var tiers = getTiers();
      var lyrics = track.lyrics || ['Instrumental ambient loop', 'Synced lyrics ready'];
      return el('div', { className: 'phone-body' }, [
        el('div', { className: 'phone-card' }, [
          el('div', { className: 'album-art', style: 'background:' + (track.gradient || 'linear-gradient(135deg,#0ea5e9,#6366f1)') }, [
            el('span', { style: 'font-size:0.68rem;font-weight:700;opacity:0.9;' }, [track.provider]),
            el('strong', { style: 'font-size:1.15rem;' }, [track.title]),
            el('span', { style: 'font-size:0.8rem;opacity:0.88;' }, [track.artist]),
          ]),
          el('div', { className: 'row-actions', style: 'justify-content:center;margin-top:0.25rem;' }, [
            el('button', { type: 'button', className: 'studio-btn-ghost', html: I.html('prev'), 'aria-label': 'Previous', onClick: function () { store.musicIdx = (store.musicIdx - 1 + tracks.length) % tracks.length; store.emit(); } }),
            el('button', { type: 'button', className: 'studio-btn-primary', html: I.html(store.musicPlaying ? 'pause' : 'play') + ' ' + (store.musicPlaying ? 'Pause' : 'Play'), onClick: function () { store.musicPlaying = !store.musicPlaying; store.log('Music', (store.musicPlaying ? 'Playing ' : 'Paused ') + track.title); store.emit(); } }),
            el('button', { type: 'button', className: 'studio-btn-ghost', html: I.html('next'), 'aria-label': 'Next', onClick: function () { store.musicIdx = (store.musicIdx + 1) % tracks.length; store.emit(); } }),
          ]),
          el('div', { className: 'lyric-box' },
            lyrics.map(function (line, i) { return el('span', { className: i === 1 ? 'is-live' : '' }, [line]); })
          ),
        ]),
        el('div', { className: 'phone-card' }, [
          el('h3', {}, ['4-Tier Video Bridge & Cast']),
          el('span', { className: 'studio-sub', style: 'white-space:normal;' }, ['Active: ' + tiers[store.videoTierIdx % tiers.length]]),
          el('span', { className: 'studio-sub', style: 'white-space:normal;' }, ['Cast TV: ' + (store.castPaired ? 'Paired (AES-256-GCM)' : 'Not paired yet')]),
          el('div', { className: 'row-actions' }, [
            el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { store.videoTierIdx = (store.videoTierIdx + 1) % tiers.length; store.log('Video Bridge', 'Priority → ' + tiers[store.videoTierIdx % tiers.length]); store.emit(); } }, ['Cycle Tier']),
            el('button', { type: 'button', className: 'studio-btn-primary', html: I.html('cast') + ' Pair Cast', onClick: openCastDialog }),
          ]),
        ]),
      ]);
    }

    function renderRemote() {
      var tabLabels = ['For You', 'Cinema', 'Home Assistant', 'Hermes AI', 'Apps & Plugins'];
      return el('div', { className: 'phone-body' }, [
        el('div', { className: 'phone-card' }, [
          el('h3', {}, ['TV Companion Remote · :8765 WS']),
          el('div', { className: 'remote-tv-preview' }, [
            el('strong', {}, ['TV Screen: ' + tabLabels[store.tvTabIdx % tabLabels.length]]),
            el('span', {}, [store.tvStatus]),
          ]),
          el('div', { className: 'remote-pad' }, [
            el('span'),
            el('button', { type: 'button', className: 'remote-key', 'aria-label': 'Up', onClick: function () { tvSim.sendRemote('up'); } }, ['▲']),
            el('span'),
            el('button', { type: 'button', className: 'remote-key', 'aria-label': 'Left', onClick: function () { tvSim.sendRemote('left'); } }, ['◀']),
            el('button', { type: 'button', className: 'remote-key is-ok', onClick: function () { tvSim.sendRemote('enter'); } }, ['OK']),
            el('button', { type: 'button', className: 'remote-key', 'aria-label': 'Right', onClick: function () { tvSim.sendRemote('right'); } }, ['▶']),
            el('button', { type: 'button', className: 'remote-key', onClick: function () { tvSim.sendRemote('esc'); } }, ['Back']),
            el('button', { type: 'button', className: 'remote-key', 'aria-label': 'Down', onClick: function () { tvSim.sendRemote('down'); } }, ['▼']),
            el('button', { type: 'button', className: 'remote-key', onClick: function () { store.tvTabIdx = 0; store.log('Phone Remote', 'TV Home'); store.emit(); } }, ['Home']),
          ]),
          el('div', { className: 'chip-row', style: 'justify-content:center;' },
            ['For You', 'Cinema', 'HA', 'Hermes'].map(function (lbl, idx) {
              return el('button', {
                type: 'button',
                className: 'mini-chip' + (store.tvTabIdx === idx ? ' is-active' : ''),
                onClick: function () { store.tvTabIdx = idx; store.log('Phone Remote', 'TV jumped → ' + lbl); store.emit(); },
              }, [lbl]);
            })
          ),
          el('label', { className: 'studio-sub', style: 'display:flex;align-items:center;gap:0.5rem;' }, [
            el('span', { html: I.html('volume') }),
            el('span', {}, ['Vol ' + store.tvVolume + '%']),
            el('input', {
              type: 'range',
              className: 'ha-slider',
              min: '0',
              max: '100',
              value: String(store.tvVolume),
              onInput: function (ev) { store.tvVolume = Number(ev.target.value); store.save(); render(); },
            }),
          ]),
        ]),
      ]);
    }

    function renderPlugins() {
      var all = store.data.plugins || [];
      var q = pluginQuery.trim().toLowerCase();
      var pSum = store.data.pluginSummary || {
        total: all.length,
        coreOs: all.filter(function (p) { return p.coreProtected || p.removable === false; }).length,
        defaultOn: all.filter(function (p) { return !p.coreProtected && p.availability !== 'opt_in'; }).length,
        optIn: all.filter(function (p) { return p.availability === 'opt_in'; }).length,
      };
      var filtered = all.filter(function (p) {
        if (pluginFilter === 'core_os' && !(p.coreProtected || p.removable === false)) return false;
        if (pluginFilter === 'opt_in' && p.availability !== 'opt_in') return false;
        if (pluginFilter === 'default_on' && (p.coreProtected || p.removable === false || p.availability === 'opt_in')) return false;
        if (q && (String(p.name || '') + ' ' + String(p.slug || '') + ' ' + String(p.description || '')).toLowerCase().indexOf(q) < 0) return false;
        return true;
      });
      var presets = (store.data.presets || []).length
        ? store.data.presets
        : [{ id: 'minimal_standalone', label: 'Minimal' }, { id: 'default', label: 'Default' }, { id: 'faserf_default', label: 'Full Fleet' }];

      return el('div', { className: 'phone-body' }, [
        el('div', { className: 'phone-card' }, [
          el('h3', {}, ['Plugin Store (' + pSum.total + ')']),
          el('input', {
            type: 'search',
            className: 'plugin-search',
            placeholder: 'Search ' + pSum.total + ' plugins…',
            value: pluginQuery,
            onInput: function (ev) { pluginQuery = ev.target.value; render(); },
          }),
          el('div', { className: 'chip-row' },
            presets.map(function (pr) {
              return el('button', {
                type: 'button',
                className: 'mini-chip' + (store.activePreset === pr.id ? ' is-active' : ''),
                onClick: function () { store.activePreset = pr.id; store.log('Plugins', 'Preset → ' + pr.label); store.emit(); },
              }, [pr.label]);
            })
          ),
          el('div', { className: 'chip-row' }, [
            el('button', { type: 'button', className: 'mini-chip' + (pluginFilter === 'all' ? ' is-active' : ''), onClick: function () { pluginFilter = 'all'; render(); } }, ['All ' + pSum.total]),
            el('button', { type: 'button', className: 'mini-chip' + (pluginFilter === 'core_os' ? ' is-active' : ''), onClick: function () { pluginFilter = 'core_os'; render(); } }, ['Core ' + pSum.coreOs]),
            el('button', { type: 'button', className: 'mini-chip' + (pluginFilter === 'default_on' ? ' is-active' : ''), onClick: function () { pluginFilter = 'default_on'; render(); } }, ['Default ' + pSum.defaultOn]),
            el('button', { type: 'button', className: 'mini-chip' + (pluginFilter === 'opt_in' ? ' is-active' : ''), onClick: function () { pluginFilter = 'opt_in'; render(); } }, ['Opt-In ' + pSum.optIn]),
          ]),
          el('div', { className: 'plugin-list' },
            filtered.slice(0, 40).map(function (p) {
              var on = store.pluginEnabled(p);
              var badge = (p.coreProtected || p.removable === false) ? 'CORE OS' : (p.availability === 'opt_in' ? 'OPT-IN' : 'DEFAULT');
              return el('div', { className: 'plugin-row' + (on ? '' : ' is-grayed') }, [
                el('div', { className: 'plugin-row__top' }, [
                  el('strong', {}, [p.name]),
                  el('span', { className: 'plugin-badge' }, [badge + ' · v' + p.version]),
                ]),
                el('p', {}, [p.description || p.slug]),
              ]);
            })
          ),
        ]),
      ]);
    }

    function renderSyncInspector() {
      var presets = (store.data.presets || []).length
        ? store.data.presets
        : [{ id: 'minimal_standalone', label: 'Minimal Standalone' }, { id: 'default', label: 'Default' }, { id: 'faserf_default', label: 'Full Fleet' }];
      var pSum = store.data.pluginSummary || { total: (store.data.plugins || []).length };
      return el('div', { className: 'sync-panel' }, [
        el('div', { className: 'sync-card' }, [
          el('h3', {}, ['Preset & Standalone Mode']),
          el('div', { className: 'chip-row', style: 'margin-bottom:0.5rem;' },
            presets.map(function (pr) {
              return el('button', {
                type: 'button',
                className: 'mini-chip' + (store.activePreset === pr.id ? ' is-active' : ''),
                onClick: function () { store.activePreset = pr.id; store.log('Inspector', 'Preset → ' + pr.label); store.emit(); },
              }, [pr.label]);
            })
          ),
          el('p', { className: 'studio-sub', style: 'white-space:normal;' }, [
            'Live catalog: ' + pSum.total + ' plugins (' + (pSum.coreOs || 0) + ' core OS · ' + (pSum.defaultOn || 0) + ' default-on · ' + (pSum.optIn || 0) + ' opt-in). Changes here update both Phone and TV immediately.',
          ]),
        ]),
        el('div', { className: 'sync-card' }, [
          el('h3', {}, ['Live Cross-Device Sync Log']),
          el('ul', { className: 'sync-log' },
            store.syncLog.slice(0, 8).map(function (entry) {
              return el('li', {}, [
                el('span', {}, [el('strong', {}, [entry.source + ': ']), entry.msg]),
                el('span', { style: 'font-variant-numeric:tabular-nums;opacity:.75;' }, [entry.at]),
              ]);
            })
          ),
        ]),
        el('div', { className: 'sync-card' }, [
          el('h3', {}, ['Try Cross-Device Interactions']),
          el('p', { className: 'studio-sub', style: 'white-space:normal;' }, [
            '1) Toggle lights or drag brightness in Smart → switch to Android TV to see live HA state & Ambilight glow update.  2) Open Remote → press arrows/OK to drive the TV simulator directly.',
          ]),
        ]),
      ]);
    }

    function render() {
      var activeEl = document.activeElement;
      var restoreSearch = activeEl && activeEl.classList && activeEl.classList.contains('plugin-search');
      var selStart = restoreSearch ? activeEl.selectionStart : null;
      mount.replaceChildren();

      var body = store.phoneTab === 'smart' ? renderSmart()
        : store.phoneTab === 'music' ? renderMusic()
        : store.phoneTab === 'remote' ? renderRemote()
        : store.phoneTab === 'plugins' ? renderPlugins()
        : renderHome();

      var shell = el('div', { className: 'phone-shell' }, [
        el('div', { className: 'phone-screen' }, [
          el('div', { className: 'phone-statusbar' }, [
            el('span', {}, ['19:41']),
            el('span', { className: 'phone-notch', 'aria-hidden': 'true' }),
            el('span', { className: 'phone-status-icons', html: I.html('wifi') + I.html('battery') }),
          ]),
          body,
          el('nav', { className: 'phone-nav', 'aria-label': 'Phone navigation' },
            NAV_ITEMS.map(function (n) {
              return el('button', {
                type: 'button',
                className: 'phone-nav-btn' + (store.phoneTab === n.id ? ' is-active' : ''),
                onClick: function () { store.phoneTab = n.id; store.emit(); },
              }, [el('span', { html: I.html(n.icon) }), el('span', {}, [n.label])]);
            })
          ),
          el('div', { className: 'phone-gesture-bar', 'aria-hidden': 'true' }),
        ]),
      ]);

      mount.appendChild(el('div', { className: 'phone-layout' }, [shell, renderSyncInspector()]));

      if (restoreSearch) {
        var inp = mount.querySelector('.plugin-search');
        if (inp) {
          inp.focus();
          if (selStart !== null) inp.setSelectionRange(selStart, selStart);
        }
      }
    }

    store.subscribe(function () { if (store.activeTab === 'phone') render(); });
    render();
    return { refresh: render };
  }

  global.createPhoneSimulator = createPhoneSimulator;
})(window);
