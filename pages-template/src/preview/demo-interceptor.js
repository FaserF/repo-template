/* Browser-side fetch/EventSource/WebSocket demo interceptor for Add-on & Web App Previews */
(function (globalScope) {
  'use strict';

  var originalFetch = typeof globalScope.fetch === 'function' ? globalScope.fetch.bind(globalScope) : null;
  var baseRoutes = {};
  var routes = {};

  function clone(v) {
    return JSON.parse(JSON.stringify(v == null ? null : v));
  }

  function postLog(kind, target, summary) {
    try {
      globalScope.parent && globalScope.parent.postMessage({
        source: 'faserf-preview',
        type: 'activity',
        entry: { kind: kind, target: target, summary: summary, timestamp: new Date().toISOString() },
      }, '*');
    } catch {}
  }

  function normalizePath(input) {
    var raw = typeof input === 'string' ? input : (input && input.url ? input.url : String(input || ''));
    try {
      var u = new URL(raw, globalScope.location ? globalScope.location.href : 'http://demo.local');
      return u.pathname.replace(/\/+$/, '') || '/';
    } catch {
      return raw.split('?')[0].replace(/\/+$/, '') || '/';
    }
  }

  function loadFixtureSync(url) {
    try {
      var xhr = new XMLHttpRequest();
      xhr.open('GET', url, false);
      xhr.send(null);
      if (xhr.status >= 200 && xhr.status < 300) {
        var data = JSON.parse(xhr.responseText);
        baseRoutes = clone(data.http_routes || {});
        routes = clone(baseRoutes);
      }
    } catch {}
  }

  var fixtureUrl = globalScope.__FASERF_DEMO_FIXTURE_URL__ || '../demo-data.json';
  loadFixtureSync(fixtureUrl);

  globalScope.fetch = function (input, init) {
    var pathname = normalizePath(input);
    var method = String((init && init.method) || (input && input.method) || 'GET').toUpperCase();
    var keyed = method + ' ' + pathname;
    var hasExact = Object.prototype.hasOwnProperty.call(routes, keyed);
    var hasPath = Object.prototype.hasOwnProperty.call(routes, pathname);

    if (hasExact || hasPath) {
      var targetKey = hasExact ? keyed : pathname;
      var entry = routes[targetKey];
      var status = (entry && typeof entry === 'object' && 'body' in entry && entry.status) ? entry.status : 200;
      var body = (entry && typeof entry === 'object' && 'body' in entry) ? entry.body : entry;
      postLog('api', method + ' ' + pathname, 'Mock ' + status);
      return Promise.resolve(new Response(typeof body === 'string' ? body : JSON.stringify(body), {
        status: status,
        headers: { 'Content-Type': 'application/json' },
      }));
    }

    if (pathname.indexOf('/api/') === 0 || pathname.indexOf('/v1/') === 0) {
      postLog('api', method + ' ' + pathname, 'Default demo 200');
      return Promise.resolve(new Response(JSON.stringify({ ok: true, demo: true, path: pathname }), {
        status: 200,
        headers: { 'Content-Type': 'application/json' },
      }));
    }

    if (originalFetch) return originalFetch(input, init);
    return Promise.resolve(new Response('{}', { status: 404 }));
  };

  globalScope.addEventListener('message', function (event) {
    var msg = event.data;
    if (!msg || msg.target !== 'faserf-preview-host') return;
    if (msg.type === 'reset') {
      routes = clone(baseRoutes);
      postLog('reset', 'demo-interceptor', 'Reset mock HTTP routes');
      globalScope.location && globalScope.location.reload();
    }
    if (msg.type === 'theme') {
      var t = msg.theme === 'light' || msg.theme === 'oled' ? msg.theme : 'dark';
      document.documentElement.setAttribute('data-theme', t);
      document.documentElement.setAttribute('data-faserf-theme', t === 'oled' ? 'dark' : t);
      if (t === 'oled') document.documentElement.setAttribute('data-faserf-oled', '');
      else document.documentElement.removeAttribute('data-faserf-oled');
      try {
        localStorage.setItem('faserf-theme', t === 'oled' ? 'dark' : t);
        localStorage.setItem('faserf-oled', t === 'oled' ? '1' : '0');
      } catch {}
    }
  });
})(window);
