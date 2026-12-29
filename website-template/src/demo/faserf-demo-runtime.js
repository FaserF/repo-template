/* Universal Serverless Live Demo Sandbox Runtime (fetch, XHR, EventSource, WebSocket + Collapsible Sandbox Bar) */
(function (global) {
  'use strict';
  if (global.__faserfDemoInstalled) return;
  global.__faserfDemoInstalled = true;

  var STORE_KEY = 'faserf_demo_state_v1';
  var SCENARIO_KEY = 'faserf_demo_scenario';
  var config = global.__FASERF_DEMO_CONFIG__ || {};
  var fixtures = config.fixtures || {};
  var apiLog = [];
  var listeners = [];

  (function syncDemoTheme() {
    var root = document.documentElement;
    if (!root) return;
    var apply = function () {
      var pref = 'auto';
      try { pref = localStorage.getItem('faserf-theme') || 'auto'; } catch (_) { /* ignore */ }
      var osDark = global.matchMedia && global.matchMedia('(prefers-color-scheme: dark)').matches;
      var eff = pref === 'light' ? 'light' : (pref === 'dark' ? 'dark' : (osDark ? 'dark' : 'light'));
      if (!root.hasAttribute('data-faserf-theme') || root.getAttribute('data-faserf-theme') === 'auto') {
        root.setAttribute('data-faserf-theme', eff);
      }
      if (!root.hasAttribute('data-theme')) root.setAttribute('data-theme', eff);
      root.style.colorScheme = eff;
    };
    apply();
    if (global.matchMedia) {
      global.matchMedia('(prefers-color-scheme: dark)').addEventListener('change', apply);
    }
  })();

  var barPos = config.demoBarPosition || (function () {
    var s = document.currentScript || document.querySelector('script[data-demo-bar]');
    if (s && s.getAttribute('data-demo-bar')) return s.getAttribute('data-demo-bar');
    if (document.documentElement && document.documentElement.getAttribute('data-demo-bar')) {
      return document.documentElement.getAttribute('data-demo-bar');
    }
    return 'bottom';
  })();

  function clone(v) {
    return JSON.parse(JSON.stringify(v == null ? null : v));
  }

  function loadState() {
    try {
      var raw = sessionStorage.getItem(STORE_KEY);
      if (raw) return JSON.parse(raw);
    } catch (_) { /* ignore storage errors */ }
    return clone(config.initialState || {});
  }

  function saveState(next) {
    try { sessionStorage.setItem(STORE_KEY, JSON.stringify(next)); } catch (_) { /* ignore */ }
  }

  var state = loadState();
  var scenario = (function () {
    try { return sessionStorage.getItem(SCENARIO_KEY) || (config.scenarios && config.scenarios[0]) || 'demo_admin'; }
    catch (_) { return 'demo_admin'; }
  })();

  function record(method, url, status) {
    apiLog.unshift({ method: method, url: url, status: status, at: new Date().toISOString() });
    if (apiLog.length > 40) apiLog.pop();
    listeners.forEach(function (fn) { try { fn(apiLog, state); } catch (_) { /* ignore */ } });
  }

  function matchFixture(method, rawUrl) {
    var cleanUrl = String(rawUrl || '').replace(/^https?:\/\/[^/]+/i, '');
    var path = cleanUrl.split('?')[0].replace(/\/+$/, '') || '/';
    var verb = String(method || 'GET').toUpperCase();
    var keys = Object.keys(fixtures);
    for (var i = 0; i < keys.length; i += 1) {
      var k = keys[i];
      var spaceIdx = k.indexOf(' ');
      var fVerb = spaceIdx > 0 ? k.slice(0, spaceIdx).toUpperCase() : '*';
      var fRaw = spaceIdx > 0 ? k.slice(spaceIdx + 1) : k;
      var fPath = fRaw.split('?')[0];
      var isWild = fPath.endsWith('*');
      var normF = (isWild ? fPath.slice(0, -1) : fPath).replace(/\/+$/, '') || '/';
      if (fVerb !== '*' && fVerb !== verb) continue;
      if (isWild ? path.indexOf(normF) !== -1 : (path === normF || path.endsWith(normF))) {
        return { key: k, data: fixtures[k] };
      }
    }
    return null;
  }

  function resolvePayload(method, url, body) {
    var hit = matchFixture(method, url);
    if (typeof global.__FASERF_DEMO_HANDLER__ === 'function') {
      var custom = global.__FASERF_DEMO_HANDLER__({ method: method, url: url, body: body, state: state, scenario: scenario, saveState: saveState });
      if (custom !== undefined) return custom;
    }
    if (hit) {
      if (method === 'POST' || method === 'PUT' || method === 'PATCH') {
        try {
          var parsed = typeof body === 'string' ? JSON.parse(body) : body;
          if (parsed && typeof parsed === 'object') {
            state._lastMutation = { method: method, url: url, body: parsed };
            saveState(state);
          }
        } catch (_) { /* non-json body */ }
      }
      return clone(hit.data);
    }
    if (/\/api\//.test(url)) return { ok: true, demo: true, scenario: scenario, items: [] };
    return undefined;
  }

  var origFetch = global.fetch ? global.fetch.bind(global) : null;
  if (origFetch) {
    global.fetch = function (input, init) {
      var url = typeof input === 'string' ? input : (input && input.url) || '';
      var method = (init && init.method) || (input && input.method) || 'GET';
      var isLocalApi = /\/api\//.test(url) || Boolean(matchFixture(method, url));
      if (!isLocalApi) return origFetch(input, init);
      var payload = resolvePayload(method.toUpperCase(), url, init && init.body);
      if (payload === undefined) return origFetch(input, init);
      record(method.toUpperCase(), url, 200);
      return Promise.resolve(new Response(JSON.stringify(payload), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }));
    };
  }

  if (global.XMLHttpRequest) {
    var OrigXHR = global.XMLHttpRequest;
    var origOpen = OrigXHR.prototype.open;
    var origSend = OrigXHR.prototype.send;
    OrigXHR.prototype.open = function (method, url) {
      this.__demoMethod = String(method || 'GET').toUpperCase();
      this.__demoUrl = String(url || '');
      return origOpen.apply(this, arguments);
    };
    OrigXHR.prototype.send = function (body) {
      var url = this.__demoUrl || '';
      var method = this.__demoMethod || 'GET';
      if (/\/api\//.test(url) || matchFixture(method, url)) {
        var payload = resolvePayload(method, url, body);
        if (payload !== undefined) {
          var text = JSON.stringify(payload);
          var xhr = this;
          record(method, url, 200);
          setTimeout(function () {
            try {
              Object.defineProperty(xhr, 'readyState', { value: 4, configurable: true });
              Object.defineProperty(xhr, 'status', { value: 200, configurable: true });
              Object.defineProperty(xhr, 'statusText', { value: 'OK', configurable: true });
              Object.defineProperty(xhr, 'responseText', { value: text, configurable: true });
              Object.defineProperty(xhr, 'response', { value: xhr.responseType === 'json' ? payload : text, configurable: true });
            } catch (_) { /* ignore readonly props */ }
            if (typeof xhr.onreadystatechange === 'function') xhr.onreadystatechange();
            if (typeof xhr.onload === 'function') xhr.onload();
            xhr.dispatchEvent(new Event('load'));
          }, 15);
          return;
        }
      }
      return origSend.apply(this, arguments);
    };
  }

  global.EventSource = function MockEventSource(url) {
    this.url = url;
    this.readyState = 1;
    this.close = function () { this.readyState = 2; };
    this.addEventListener = function () {};
    this.removeEventListener = function () {};
    record('SSE', String(url), 200);
  };
  var OrigWS = global.WebSocket;
  global.WebSocket = function MockWebSocket(url) {
    var sUrl = String(url || '');
    if (OrigWS && /127\.0\.0\.1|localhost/.test(sUrl) && !/demo|mock|\/ws/.test(sUrl)) {
      return new OrigWS(url);
    }
    this.url = sUrl;
    this.readyState = 1;
    this.send = function () { record('WS_TX', sUrl, 101); };
    this.close = function () { this.readyState = 3; };
    this.addEventListener = function () {};
    this.removeEventListener = function () {};
    record('WS', sUrl, 101);
  };
  global.WebSocket.CONNECTING = 0;
  global.WebSocket.OPEN = 1;
  global.WebSocket.CLOSING = 2;
  global.WebSocket.CLOSED = 3;

  function injectBarStyles() {
    if (document.getElementById('faserf-demo-bar-style')) return;
    var st = document.createElement('style');
    st.id = 'faserf-demo-bar-style';
    st.textContent =
      '#faserf-demo-bar{position:fixed;right:max(12px,env(safe-area-inset-right));z-index:99999;font:500 12px/1.35 system-ui,-apple-system,sans-serif;background:rgba(14,16,22,.95);color:#fafafa;border:1px solid rgba(255,255,255,.16);border-radius:999px;padding:5px 8px;display:flex;align-items:center;gap:6px;box-shadow:0 8px 28px rgba(0,0,0,.52);backdrop-filter:blur(20px) saturate(180%);-webkit-backdrop-filter:blur(20px) saturate(180%);max-width:calc(100vw - 24px);box-sizing:border-box;}' +
      '#faserf-demo-bar[data-pos="bottom"]{bottom:max(12px,env(safe-area-inset-bottom));}' +
      '#faserf-demo-bar[data-pos="top"]{top:max(12px,env(safe-area-inset-top));}' +
      'body.has-faserf-demo-bottom{padding-bottom:calc(5.5rem + env(safe-area-inset-bottom,0px)) !important;}' +
      '.fdemo-chip{appearance:none;border:0;border-radius:999px;padding:5px 10px;font:inherit;min-height:32px;display:inline-flex;align-items:center;cursor:pointer;text-decoration:none;white-space:nowrap;}' +
      '.fdemo-toggle{background:rgba(56,189,248,.16);color:#7dd3fc;font-weight:700;letter-spacing:.04em;}' +
      '.fdemo-api{background:rgba(255,255,255,.08);color:#fafafa;}' +
      '.fdemo-reset{background:rgba(244,63,94,.20);color:#fecdd3;border:1px solid rgba(244,63,94,.38);}' +
      '.fdemo-back{background:rgba(255,255,255,.08);color:#e4e4e7;}' +
      '@media(max-width:640px){#faserf-demo-bar[data-collapsed="true"] .fdemo-extra{display:none !important;}#faserf-demo-bar[data-collapsed="false"]{flex-wrap:wrap;border-radius:14px;padding:8px;}}';
    document.head.appendChild(st);
  }

  function mountBar() {
    if (!document.body || document.getElementById('faserf-demo-bar')) return;
    if (barPos === 'hidden' || barPos === 'none') return;
    injectBarStyles();

    var isMobile = global.matchMedia && global.matchMedia('(max-width: 640px)').matches;
    var bar = document.createElement('aside');
    bar.id = 'faserf-demo-bar';
    bar.setAttribute('aria-label', 'Live Demo Sandbox Controls');
    bar.setAttribute('data-pos', barPos === 'top' ? 'top' : 'bottom');
    bar.setAttribute('data-collapsed', isMobile ? 'true' : 'false');
    if (barPos !== 'top') document.body.classList.add('has-faserf-demo-bottom');

    var toggleBtn = document.createElement('button');
    toggleBtn.type = 'button';
    toggleBtn.id = 'faserf-demo-toggle-btn';
    toggleBtn.className = 'fdemo-chip fdemo-toggle';
    toggleBtn.textContent = isMobile ? 'DEMO ▸' : 'DEMO';
    toggleBtn.setAttribute('aria-expanded', String(!isMobile));
    toggleBtn.onclick = function () {
      var next = bar.getAttribute('data-collapsed') === 'true' ? 'false' : 'true';
      bar.setAttribute('data-collapsed', next);
      toggleBtn.setAttribute('aria-expanded', String(next === 'false'));
      toggleBtn.textContent = next === 'true' ? 'DEMO ▸' : 'DEMO ▾';
    };

    var countBtn = document.createElement('button');
    countBtn.type = 'button';
    countBtn.id = 'faserf-demo-api-btn';
    countBtn.className = 'fdemo-chip fdemo-api fdemo-extra';
    countBtn.textContent = 'API: 0';

    var resetBtn = document.createElement('button');
    resetBtn.type = 'button';
    resetBtn.id = 'faserf-demo-reset-btn';
    resetBtn.className = 'fdemo-chip fdemo-reset fdemo-extra';
    resetBtn.textContent = 'Reset Demo';
    resetBtn.onclick = function () {
      try { sessionStorage.removeItem(STORE_KEY); sessionStorage.removeItem(SCENARIO_KEY); } catch (_) { /* ignore */ }
      if (typeof global.__FASERF_DEMO_RESET__ === 'function') global.__FASERF_DEMO_RESET__();
      else location.reload();
    };

    var backLink = document.createElement('a');
    backLink.href = config.backUrl || '../';
    backLink.className = 'fdemo-chip fdemo-back fdemo-extra';
    backLink.textContent = '← Overview';

    bar.append(toggleBtn, countBtn, resetBtn, backLink);
    document.body.appendChild(bar);
    listeners.push(function (logs) { countBtn.textContent = 'API: ' + logs.length; });
  }

  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', mountBar);
  else mountBar();

  global.__FASERF_DEMO_BACK_URL__ = config.backUrl || '../';
  global.__FASERF_DEMO_API_LOG__ = function () { return clone(apiLog); };
  global.FaserfDemo = {
    getState: function () { return clone(state); },
    setState: function (next) { state = next; saveState(state); },
    getScenario: function () { return scenario; },
    setScenario: function (s) {
      scenario = s;
      try { sessionStorage.setItem(SCENARIO_KEY, s); } catch (_) { /* ignore */ }
    },
    getLog: function () { return clone(apiLog); },
    backUrl: config.backUrl || '../',
    reset: function () {
      try { sessionStorage.removeItem(STORE_KEY); sessionStorage.removeItem(SCENARIO_KEY); } catch (_) { /* ignore */ }
      state = clone(config.initialState || {});
      if (typeof global.__FASERF_DEMO_RESET__ === 'function') global.__FASERF_DEMO_RESET__();
      else location.reload();
    },
  };
})(window);
