/* FaserF Jellyfin Plugin Modular Config Form Helper (v8.0) */
/* Prevents partial-section saves from wiping unrelated configuration keys. */
(function (globalScope) {
  'use strict';

  var UNSAFE_TAGS = {
    SCRIPT: true,
    IFRAME: true,
    OBJECT: true,
    EMBED: true,
    STYLE: true,
    LINK: true,
    META: true,
    BASE: true
  };

  function sanitizeSectionNodes(rawHtml) {
    var html = String(rawHtml == null ? '' : rawHtml);
    if (typeof DOMParser === 'undefined') {
      return [];
    }
    var doc = new DOMParser().parseFromString(html, 'text/html');
    var all = doc.body.querySelectorAll('*');
    for (var i = 0; i < all.length; i++) {
      var el = all[i];
      if (UNSAFE_TAGS[el.tagName]) {
        el.remove();
        continue;
      }
      var attrs = Array.prototype.slice.call(el.attributes);
      for (var j = 0; j < attrs.length; j++) {
        var name = attrs[j].name.toLowerCase();
        var val = String(attrs[j].value || '').trim();
        if (name.indexOf('on') === 0 || name === 'srcdoc') {
          el.removeAttribute(attrs[j].name);
        } else if ((name === 'href' || name === 'src' || name === 'action') && /^(?:javascript|vbscript|data):/i.test(val)) {
          el.removeAttribute(attrs[j].name);
        }
      }
    }
    return Array.prototype.slice.call(doc.body.childNodes);
  }

  function loadSections(root, sections) {
    if (!root || !Array.isArray(sections) || sections.length === 0) {
      return Promise.resolve();
    }
    return Promise.all(
      sections.map(function (sec) {
        var target = typeof sec.target === 'string' ? root.querySelector(sec.target) : sec.target;
        if (!target || !sec.url) return Promise.resolve();
        return fetch(sec.url).then(function (resp) {
          if (!resp.ok) throw new Error('Failed to load section ' + sec.url + ' (HTTP ' + resp.status + ')');
          return resp.text();
        }).then(function (html) {
          var nodes = sanitizeSectionNodes(html);
          if (typeof target.replaceChildren === 'function') {
            target.replaceChildren.apply(target, nodes);
          } else {
            while (target.firstChild) target.removeChild(target.firstChild);
            nodes.forEach(function (n) { target.appendChild(n); });
          }
        });
      })
    );
  }

  function createMergeSafeController(options) {
    var opts = options || {};
    var pluginId = opts.pluginId;
    var form = opts.form;
    var apiClient = opts.apiClient || globalScope.ApiClient;
    var lastLoaded = {};
    var dirty = false;

    function markDirty() {
      dirty = true;
    }

    function isDirty() {
      return dirty;
    }

    if (form && typeof form.addEventListener === 'function') {
      form.addEventListener('input', markDirty);
      form.addEventListener('change', markDirty);
    }

    function load(applyFn) {
      if (!apiClient || typeof apiClient.getPluginConfiguration !== 'function') {
        return Promise.reject(new Error('Jellyfin ApiClient.getPluginConfiguration unavailable'));
      }
      return apiClient.getPluginConfiguration(pluginId).then(function (cfg) {
        lastLoaded = Object.assign({}, cfg || {});
        dirty = false;
        if (typeof applyFn === 'function') applyFn(lastLoaded);
        return lastLoaded;
      });
    }

    function save(collectPatchFn) {
      if (!apiClient || typeof apiClient.updatePluginConfiguration !== 'function') {
        return Promise.reject(new Error('Jellyfin ApiClient.updatePluginConfiguration unavailable'));
      }
      return apiClient.getPluginConfiguration(pluginId).then(function (latest) {
        var base = Object.assign({}, latest || lastLoaded || {});
        var patch = typeof collectPatchFn === 'function' ? (collectPatchFn(base) || {}) : {};
        var merged = Object.assign({}, base, patch);
        return apiClient.updatePluginConfiguration(pluginId, merged).then(function (res) {
          lastLoaded = merged;
          dirty = false;
          return res;
        });
      });
    }

    return {
      load: load,
      save: save,
      isDirty: isDirty,
      markDirty: markDirty,
      getSnapshot: function () { return Object.assign({}, lastLoaded); }
    };
  }

  var api = {
    loadSections: loadSections,
    sanitizeSectionNodes: sanitizeSectionNodes,
    createMergeSafeController: createMergeSafeController
  };

  if (globalScope.FaserFJellyfinUI) {
    Object.assign(globalScope.FaserFJellyfinUI, api);
  }
  globalScope.FaserFJellyfinConfigForm = api;
})(typeof window !== 'undefined' ? window : globalThis);
