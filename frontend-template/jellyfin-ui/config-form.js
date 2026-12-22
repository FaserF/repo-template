/* FaserF Jellyfin Plugin Modular Config Form Helper (v8.0) */
/* Prevents partial-section saves from wiping unrelated configuration keys. */
(function (globalScope) {
  'use strict';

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
          target.innerHTML = html;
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
    createMergeSafeController: createMergeSafeController
  };

  if (globalScope.FaserFJellyfinUI) {
    Object.assign(globalScope.FaserFJellyfinUI, api);
  }
  globalScope.FaserFJellyfinConfigForm = api;
})(typeof window !== 'undefined' ? window : globalThis);
