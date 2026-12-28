/* Centralized Multi-Device Demo Studio — 10-ft Compose TV Simulator */
(function (global) {
  'use strict';

  var TV_TABS = ['For You', 'Cinema', 'Home Assistant', 'Hermes AI', 'Apps & Plugins'];

  function el(tag, attrs, children) {
    var node = document.createElement(tag);
    Object.entries(attrs || {}).forEach(function (pair) {
      var k = pair[0];
      var v = pair[1];
      if (k === 'className') node.className = v;
      else if (k === 'html') node.innerHTML = v;
      else if (k === 'onClick') node.addEventListener('click', v);
      else if (v !== undefined && v !== null) node.setAttribute(k, String(v));
    });
    (children || []).forEach(function (c) {
      if (c === null || c === undefined) return;
      node.appendChild(typeof c === 'string' ? document.createTextNode(c) : c);
    });
    return node;
  }

  function iconForEntity(ent) {
    var d = String(ent.domain || ent.icon || '').toLowerCase();
    if (d.indexOf('light') >= 0) return 'light';
    if (d.indexOf('climate') >= 0) return 'climate';
    if (d.indexOf('media') >= 0 || d.indexOf('tv') >= 0) return 'tv';
    if (d.indexOf('sensor') >= 0 || d.indexOf('door') >= 0) return 'door';
    return 'scene';
  }

  function iconForSlot(slot) {
    var s = String((slot.name || '') + ' ' + (slot.primary || '')).toLowerCase();
    if (s.indexOf('setting') >= 0) return 'settings';
    if (s.indexOf('cinema') >= 0 || s.indexOf('jellyfin') >= 0 || s.indexOf('media') >= 0) return 'film';
    if (s.indexOf('music') >= 0 || s.indexOf('sound') >= 0) return 'music';
    if (s.indexOf('video') >= 0 || s.indexOf('youtube') >= 0) return 'video';
    if (s.indexOf('store') >= 0) return 'store';
    if (s.indexOf('hermes') >= 0) return 'bot';
    return 'tv';
  }

  function createTvSimulator(mount, store) {
    var roomFilter = 'All';
    var pluginFilter = 'virtual';
    var lastReply = null;
    var I = global.StudioIcons;

    function getWallpapers() {
      var list = store.data.wallpapers || [];
      return list.length ? list : [
        { name: 'Deep Current', file: '', ambilight: 'rgba(56, 189, 248, 0.30)', gradient: 'radial-gradient(circle at 70% 25%, #123e68 0%, #091322 52%, #05070d 100%)' },
      ];
    }

    function getCinemaItems() {
      var list = store.data.cinemaItems || [];
      return list.length ? list : [
        { title: 'Glass Horizon', subtitle: 'Sci-Fi · 2h 14m · Synthetic Demo', badges: ['4K HDR10+', 'AFR 23.976Hz', 'FSRCNNX GLSL', 'TrueHD Atmos'], progress: 42 },
      ];
    }

    function getPrompts() {
      var list = store.data.hermesPrompts || [];
      return list.length ? list : [
        { label: 'Movie night mode', reply: 'Activated Cinema Bias Light (75%) and dimmed Floor Lamp to 15%. ActionReceipt #R-104 logged.' },
        { label: 'Check fleet health', reply: 'All synthetic nodes healthy · Hub API 200 OK · Cast pairing AES-256-GCM ready.' },
      ];
    }

    function getActionItems() {
      var tabIdx = store.tvTabIdx;
      if (tabIdx === 0) return store.data.slots || [];
      if (tabIdx === 1) return getCinemaItems();
      if (tabIdx === 2) {
        return store.haEntities.filter(function (e) { return roomFilter === 'All' || e.room === roomFilter; });
      }
      if (tabIdx === 3) return getPrompts();
      if (pluginFilter === 'virtual') return store.data.virtualApps || store.data.coreSix || [];
      var all = store.data.plugins || [];
      if (pluginFilter === 'core_os') return all.filter(function (p) { return p.coreProtected || p.removable === false; });
      if (pluginFilter === 'opt_in') return all.filter(function (p) { return p.availability === 'opt_in'; });
      return all.filter(function (p) { return !p.coreProtected && p.availability !== 'opt_in'; });
    }

    function move(dir, sourceLabel) {
      var src = sourceLabel || 'D-Pad';
      var items = getActionItems();
      if (dir === 'left') {
        if (store.tvFocusZone === 'tabs') store.tvTabIdx = (store.tvTabIdx - 1 + TV_TABS.length) % TV_TABS.length;
        else store.tvTileIdx = (store.tvTileIdx - 1 + Math.max(1, items.length)) % Math.max(1, items.length);
      } else if (dir === 'right') {
        if (store.tvFocusZone === 'tabs') store.tvTabIdx = (store.tvTabIdx + 1) % TV_TABS.length;
        else store.tvTileIdx = (store.tvTileIdx + 1) % Math.max(1, items.length);
      } else if (dir === 'up') {
        store.tvFocusZone = 'tabs';
      } else if (dir === 'down') {
        store.tvFocusZone = 'tiles';
      } else if (dir === 'enter') {
        if (store.tvFocusZone === 'tabs') {
          store.tvFocusZone = 'tiles';
          store.tvTileIdx = 0;
        } else if (store.tvTabIdx === 2 && items[store.tvTileIdx]) {
          store.toggleEntity(items[store.tvTileIdx].id, src);
          return;
        } else if (store.tvTabIdx === 1) {
          store.cinemaPlaying = !store.cinemaPlaying;
          store.tvStatus = src + ': Cinema playback ' + (store.cinemaPlaying ? 'resumed' : 'paused') + '.';
        } else if (store.tvTabIdx === 3 && items[store.tvTileIdx]) {
          lastReply = items[store.tvTileIdx];
          store.tvStatus = src + ': Hermes ran "' + lastReply.label + '".';
        } else if (items[store.tvTileIdx]) {
          store.tvStatus = src + ': Selected ' + (items[store.tvTileIdx].name || items[store.tvTileIdx].title) + '.';
        }
      } else if (dir === 'esc') {
        store.tvFocusZone = 'tabs';
        store.tvStatus = src + ': Back — focus moved to TV navigation pills.';
      }
      if (src !== 'D-Pad' && src !== 'Keyboard') {
        store.log(src, 'TV ' + dir.toUpperCase() + ' → ' + TV_TABS[store.tvTabIdx]);
      }
      store.emit();
    }

    function renderHomeBody() {
      var slots = (store.data.slots || []).slice(0, 10);
      var onCount = store.haEntities.filter(function (e) { return e.on; }).length;
      var pSum = store.data.pluginSummary || { total: (store.data.plugins || []).length };
      var heroTitle = store.activeScenario === 'kids_mode'
        ? 'Kids Space · Safe & Simple'
        : (store.data.brand || 'Cevlon') + ' Living Room';
      var heroSub = onCount + ' of ' + store.haEntities.length + ' Home Assistant entities active · ' + pSum.total + ' modular plugins · Encrypted Cast ready.';

      return el('div', { className: 'tv-body' }, [
        el('div', { className: 'tv-hero' }, [
          el('div', { className: 'tv-hero__eyebrow', html: I.html('scene') + ' <span>' + (store.activeScenario === 'kids_mode' ? 'KIDS PROFILE' : 'FOR YOU · LIVE SYNC') + '</span>' }),
          el('h2', {}, [heroTitle]),
          el('p', {}, [heroSub]),
          el('div', { className: 'tv-hero__meta' }, [
            el('span', { className: 'tv-spec-chip' }, ['Preset: ' + store.activePreset]),
            el('span', { className: 'tv-spec-chip' }, [store.castPaired ? 'Cast: Paired (AES-256)' : 'Cast: Ready']),
            el('span', { className: 'tv-spec-chip' }, ['Vol: ' + store.tvVolume + '%']),
          ]),
        ]),
        el('div', { className: 'tv-dock', 'aria-label': 'TV quick launch dock' },
          slots.map(function (s, idx) {
            var focused = store.tvFocusZone === 'tiles' && store.tvTileIdx === idx;
            return el('button', {
              type: 'button',
              className: 'tv-dock-item' + (focused ? ' is-focused' : ''),
              onClick: function () {
                store.tvFocusZone = 'tiles';
                store.tvTileIdx = idx;
                store.tvStatus = 'Focused dock slot ' + s.slot + ': ' + s.name + (s.fallbacks && s.fallbacks.length ? ' (fallback: ' + s.fallbacks[0] + ')' : '');
                store.emit();
              },
            }, [
              el('span', { html: I.html(iconForSlot(s)) }),
              el('span', {}, [s.name]),
            ]);
          })
        ),
      ]);
    }

    function renderCinemaBody() {
      var list = getCinemaItems();
      var item = list[store.cinemaIdx % list.length];
      return el('div', { className: 'tv-body' }, [
        el('div', { className: 'tv-subbar' },
          list.map(function (c, i) {
            return el('button', {
              type: 'button',
              className: 'tv-chip' + (i === store.cinemaIdx % list.length ? ' is-active' : ''),
              onClick: function () { store.cinemaIdx = i; store.cinemaPlaying = true; store.tvStatus = 'Loaded libmpv stream: ' + c.title; store.emit(); },
            }, [c.title]);
          })
        ),
        el('div', { className: 'tv-cinema-hud' }, [
          el('div', { className: 'tv-hero__eyebrow', html: I.html('film') + ' <span>LIBMPV :PLAYER · ' + (store.cinemaPlaying ? 'PLAYING' : 'PAUSED') + '</span>' }),
          el('h2', { style: 'margin:0;font-size:1.4rem;' }, [item.title]),
          el('p', { style: 'margin:0;font-size:0.8rem;color:#cbd5e1;' }, [item.subtitle]),
          el('div', { className: 'tv-hero__meta' },
            (item.badges || []).map(function (b) { return el('span', { className: 'tv-spec-chip' }, [b]); })
          ),
          el('div', { className: 'tv-progress' }, [el('i', { style: 'width:' + (item.progress || 38) + '%' })]),
          el('div', { className: 'tv-hud-actions' }, [
            el('button', {
              type: 'button',
              className: 'studio-btn-primary',
              html: I.html(store.cinemaPlaying ? 'pause' : 'play') + ' <span>' + (store.cinemaPlaying ? 'Pause' : 'Resume') + '</span>',
              onClick: function () {
                store.cinemaPlaying = !store.cinemaPlaying;
                store.log('TV Cinema', (store.cinemaPlaying ? 'Resumed ' : 'Paused ') + item.title);
                store.emit();
              },
            }),
            el('button', {
              type: 'button',
              className: 'studio-btn-ghost',
              style: 'background:rgba(255,255,255,.12);border-color:rgba(255,255,255,.22);color:#fff;',
              onClick: function () { store.toggleEntity('cinema_bias', 'TV Cinema'); },
            }, ['Toggle Ambilight Bias']),
          ]),
        ]),
      ]);
    }

    function renderHaBody() {
      var rooms = ['All'];
      store.haEntities.forEach(function (e) { if (e.room && rooms.indexOf(e.room) < 0) rooms.push(e.room); });
      var filtered = store.haEntities.filter(function (e) { return roomFilter === 'All' || e.room === roomFilter; });
      return el('div', { className: 'tv-body' }, [
        el('div', { className: 'tv-subbar' },
          rooms.map(function (r) {
            return el('button', {
              type: 'button',
              className: 'tv-chip' + (roomFilter === r ? ' is-active' : ''),
              onClick: function () { roomFilter = r; store.tvTileIdx = 0; render(); },
            }, [r]);
          })
        ),
        el('div', { className: 'tv-tile-grid' },
          filtered.map(function (ent, idx) {
            var focused = store.tvFocusZone === 'tiles' && store.tvTileIdx === idx;
            return el('button', {
              type: 'button',
              className: 'tv-card' + (ent.on ? ' is-on' : '') + (focused ? ' is-focused' : ''),
              'aria-pressed': ent.on ? 'true' : 'false',
              onClick: function () { store.tvTileIdx = idx; store.toggleEntity(ent.id, 'TV Drawer'); },
            }, [
              el('div', { className: 'tv-card__head' }, [
                el('span', {}, [ent.room || 'Home']),
                el('span', { html: I.html(iconForEntity(ent)) }),
              ]),
              el('div', { className: 'tv-card__title' }, [ent.name]),
              el('div', { className: 'tv-card__meta' }, [(ent.on ? 'ON' : 'OFF') + ' · ' + ent.detail]),
            ]);
          })
        ),
      ]);
    }

    function renderHermesBody() {
      var prompts = getPrompts();
      var presets = (store.data.presets || []).length
        ? store.data.presets
        : [{ id: 'minimal_standalone', label: 'Minimal' }, { id: 'default', label: 'Default' }, { id: 'faserf_default', label: 'Full Fleet' }];
      return el('div', { className: 'tv-body' }, [
        el('div', { className: 'tv-subbar' },
          presets.map(function (pr) {
            return el('button', {
              type: 'button',
              className: 'tv-chip' + (store.activePreset === pr.id ? ' is-active' : ''),
              onClick: function () {
                store.activePreset = pr.id;
                store.log('TV Hermes', 'Switched preset → ' + pr.label);
                store.emit();
              },
            }, [pr.label]);
          })
        ),
        el('div', { className: 'tv-tile-grid' },
          prompts.map(function (p, idx) {
            return el('button', {
              type: 'button',
              className: 'tv-card' + (store.tvFocusZone === 'tiles' && store.tvTileIdx === idx ? ' is-focused' : ''),
              onClick: function () {
                lastReply = p;
                store.tvTileIdx = idx;
                store.log('Hermes AI', 'Executed "' + p.label + '"');
                store.tvStatus = 'Hermes AI: ' + p.reply;
                store.emit();
              },
            }, [
              el('div', { className: 'tv-card__head' }, [el('span', {}, ['Prompt Chip']), el('span', { html: I.html('bot') })]),
              el('div', { className: 'tv-card__title' }, [p.label]),
              el('div', { className: 'tv-card__meta' }, ['Tap to simulate assistant action']),
            ]);
          })
        ),
        lastReply ? el('div', { className: 'tv-hermes-reply' }, [
          el('span', {}, [lastReply.reply]),
          el('button', {
            type: 'button',
            className: 'tv-chip',
            html: I.html('undo') + ' Undo',
            style: 'display:inline-flex;align-items:center;gap:4px;',
            onClick: function () { lastReply = null; store.log('Hermes AI', 'ActionReceipt rolled back'); store.emit(); },
          }),
        ]) : null,
      ]);
    }

    function renderAppsBody() {
      var all = store.data.plugins || [];
      var vas = store.data.virtualApps || store.data.coreSix || [];
      var pSum = store.data.pluginSummary || {
        total: all.length,
        coreOs: all.filter(function (p) { return p.coreProtected || p.removable === false; }).length,
        defaultOn: all.filter(function (p) { return !p.coreProtected && p.availability !== 'opt_in'; }).length,
        optIn: all.filter(function (p) { return p.availability === 'opt_in'; }).length,
      };
      var filters = [
        { id: 'virtual', label: 'Virtual Apps (' + vas.length + ')' },
        { id: 'core_os', label: 'Core OS (' + pSum.coreOs + ')' },
        { id: 'default_on', label: 'Default-On (' + pSum.defaultOn + ')' },
        { id: 'opt_in', label: 'Opt-In (' + pSum.optIn + ')' },
      ];
      var items = getActionItems();
      return el('div', { className: 'tv-body' }, [
        el('div', { className: 'tv-subbar' },
          filters.map(function (f) {
            return el('button', {
              type: 'button',
              className: 'tv-chip' + (pluginFilter === f.id ? ' is-active' : ''),
              onClick: function () { pluginFilter = f.id; store.tvTileIdx = 0; render(); },
            }, [f.label]);
          })
        ),
        el('div', { className: 'tv-tile-grid' },
          items.map(function (item, idx) {
            var isPlugin = pluginFilter !== 'virtual';
            var on = isPlugin ? store.pluginEnabled(item) : true;
            return el('button', {
              type: 'button',
              className: 'tv-card' + (!on ? ' is-grayed' : '') + (store.tvFocusZone === 'tiles' && store.tvTileIdx === idx ? ' is-focused' : ''),
              onClick: function () {
                store.tvTileIdx = idx;
                store.tvStatus = (item.name || item.title) + (isPlugin ? ' v' + item.version + ' — ' + (on ? 'Active' : 'Grayed out in ' + store.activePreset) : ' — ' + (item.deepLink || ''));
                store.emit();
              },
            }, [
              el('div', { className: 'tv-card__head' }, [
                el('span', {}, [isPlugin ? (on ? 'ACTIVE' : 'OFF') : 'APP']),
                el('span', { html: I.html(isPlugin ? 'plugins' : 'tv') }),
              ]),
              el('div', { className: 'tv-card__title' }, [item.name || item.title]),
              el('div', { className: 'tv-card__meta' }, [isPlugin ? ('v' + item.version + ' · ' + (item.kind || 'plugin')) : (item.deepLink || item.summary || '')]),
            ]);
          })
        ),
      ]);
    }

    function render() {
      var wps = getWallpapers();
      var wp = wps[store.wallpaperIdx % wps.length];
      var biasEnt = store.haEntities.find(function (e) { return /bias|ambilight/i.test(e.name + ' ' + e.id); });
      var ambilightOn = !biasEnt || biasEnt.on;
      mount.replaceChildren();

      var screenStyle = wp.file
        ? 'background-image:url("./assets/wallpapers/' + wp.file + '")'
        : 'background:' + (wp.gradient || '#09111f');

      var topbar = el('div', { className: 'tv-topbar' }, [
        el('div', { className: 'tv-top-left' }, [
          el('div', { className: 'tv-avatar', title: store.activeScenario === 'kids_mode' ? 'Kids Profile' : 'Living Room Profile' }, [store.activeScenario === 'kids_mode' ? 'K' : 'L']),
          el('div', { className: 'tv-nav-pills', role: 'tablist', 'aria-label': 'TV screen tabs' },
            TV_TABS.map(function (label, idx) {
              var cls = 'tv-pill-tab' + (store.tvTabIdx === idx ? ' is-active' : '') + (store.tvFocusZone === 'tabs' && store.tvTabIdx === idx ? ' is-focused' : '');
              return el('button', {
                type: 'button',
                role: 'tab',
                'aria-selected': store.tvTabIdx === idx ? 'true' : 'false',
                className: cls,
                onClick: function () { store.tvTabIdx = idx; store.tvTileIdx = 0; store.tvFocusZone = 'tiles'; store.tvStatus = 'TV tab: ' + label; store.emit(); },
              }, [label]);
            })
          ),
        ]),
        el('div', { className: 'tv-top-right' }, [
          el('button', {
            type: 'button',
            className: 'tv-wp-btn',
            html: I.html('image') + ' <span>' + (wp.name || 'Wall') + '</span>',
            title: 'Cycle 4K wallpaper',
            onClick: function () {
              store.wallpaperIdx = (store.wallpaperIdx + 1) % wps.length;
              store.log('TV', 'Wallpaper → ' + wps[store.wallpaperIdx].name);
              store.emit();
            },
          }),
          el('div', { className: 'tv-clock' }, [el('strong', {}, ['19:41']), el('span', {}, ['Mon · 18°C'])]),
        ]),
      ]);

      var body = store.tvTabIdx === 1 ? renderCinemaBody()
        : store.tvTabIdx === 2 ? renderHaBody()
        : store.tvTabIdx === 3 ? renderHermesBody()
        : store.tvTabIdx === 4 ? renderAppsBody()
        : renderHomeBody();

      var bezel = el('div', {
        className: 'tv-bezel' + (ambilightOn ? '' : ' is-ambilight-off'),
        style: '--ambilight:' + (wp.ambilight || 'rgba(56,189,248,0.28)'),
      }, [
        el('div', { className: 'tv-screen', style: screenStyle }, [topbar, body]),
      ]);

      var remoteBar = el('div', { className: 'tv-remote-bar' }, [
        el('div', { className: 'tv-status-line' }, [store.tvStatus]),
        el('div', { className: 'dpad-strip' }, [
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('left'); } }, ['←']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('up'); } }, ['↑']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('down'); } }, ['↓']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('right'); } }, ['→']),
          el('button', { type: 'button', className: 'studio-btn-primary', onClick: function () { move('enter'); } }, ['OK']),
          el('button', { type: 'button', className: 'studio-btn-ghost', onClick: function () { move('esc'); } }, ['Back']),
        ]),
      ]);

      mount.appendChild(el('div', { className: 'tv-stage' }, [bezel, el('div', { className: 'tv-stand' }), remoteBar]));
    }

    store.subscribe(function () { if (store.activeTab === 'tv') render(); });
    render();
    return {
      refresh: render,
      handleKey: function (key, sourceLabel) {
        var map = { ArrowLeft: 'left', ArrowRight: 'right', ArrowUp: 'up', ArrowDown: 'down', Enter: 'enter', Escape: 'esc' };
        if (map[key]) move(map[key], sourceLabel);
      },
      sendRemote: function (dir) { move(dir, 'Phone Remote'); },
    };
  }

  global.createTvSimulator = createTvSimulator;
})(window);
