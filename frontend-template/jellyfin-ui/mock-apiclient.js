/* FaserF Mock Jellyfin ApiClient & Dashboard shim for Docs Preview & Tests */
(function (globalScope) {
  'use strict';

  function deepClone(obj) {
    return JSON.parse(JSON.stringify(obj || {}));
  }

  function installMockJellyfinApi(fixture) {
    var baseFixture = deepClone(fixture || {});
    var pluginConfig = deepClone(baseFixture.plugin_config || {});
    var httpRoutes = deepClone(baseFixture.http_routes || {});
    var activity = [];

    function logEvent(action, detail) {
      activity.unshift({
        timestamp: new Date().toISOString(),
        action: action,
        detail: detail || '',
      });
      if (activity.length > 60) activity.length = 60;
      if (typeof globalScope.__faserfPreviewOnEvent === 'function') {
        globalScope.__faserfPreviewOnEvent('jellyfin', action, detail || '');
      }
    }

    var mockApiClient = {
      _serverAddress: 'https://demo.jellyfin.local',
      serverAddress: function () {
        return this._serverAddress;
      },
      accessToken: function () {
        return 'demo-token-0000';
      },
      getCurrentUserId: function () {
        return 'demo-admin-user-id';
      },
      getUrl: function (path) {
        var clean = String(path || '').replace(/^\/+/, '');
        return '/' + clean;
      },
      getPluginConfiguration: function (pluginId) {
        logEvent('ApiClient.getPluginConfiguration', String(pluginId || 'demo'));
        return Promise.resolve(deepClone(pluginConfig));
      },
      updatePluginConfiguration: function (pluginId, config) {
        pluginConfig = deepClone(config || {});
        logEvent('ApiClient.updatePluginConfiguration', 'Saved ' + Object.keys(pluginConfig).length + ' fields');
        return Promise.resolve({ ok: true, pluginId: pluginId });
      },
      getUsers: function () {
        var users = (baseFixture.users && Array.isArray(baseFixture.users))
          ? deepClone(baseFixture.users)
          : [
              { Id: 'demo-admin-user-id', Name: 'Demo Admin', Policy: { IsAdministrator: true } },
              { Id: 'demo-guest-user-id', Name: 'Family Member', Policy: { IsAdministrator: false } },
            ];
        logEvent('ApiClient.getUsers', 'Returned ' + users.length + ' users');
        return Promise.resolve(users);
      },
      ajax: function (opts) {
        var url = String((opts && opts.url) || '/');
        var method = String((opts && opts.type) || 'GET').toUpperCase();
        var cleanPath = url.replace(/^https?:\/\/[^/]+/, '').split('?')[0];
        var key = method + ' ' + cleanPath;
        var payload = Object.prototype.hasOwnProperty.call(httpRoutes, key)
          ? httpRoutes[key]
          : Object.prototype.hasOwnProperty.call(httpRoutes, cleanPath)
            ? httpRoutes[cleanPath]
            : { ok: true, demo: true };
        logEvent('ApiClient.ajax', method + ' ' + cleanPath);
        if (opts && opts.dataType === 'json') {
          return Promise.resolve(deepClone(payload));
        }
        return Promise.resolve(typeof payload === 'string' ? payload : JSON.stringify(payload));
      },
      fetch: function (opts) {
        return this.ajax(opts);
      },
    };

    var mockDashboard = {
      showLoadingMsg: function () {
        logEvent('Dashboard.showLoadingMsg', '');
      },
      hideLoadingMsg: function () {
        logEvent('Dashboard.hideLoadingMsg', '');
      },
      processPluginConfigurationUpdateResult: function () {
        logEvent('Dashboard.processPluginConfigurationUpdateResult', 'Configuration saved');
        if (globalScope.FaserfJellyfinUI && typeof globalScope.FaserfJellyfinUI.showToast === 'function') {
          globalScope.FaserfJellyfinUI.showToast('Demo configuration saved!', 'ok');
        }
      },
      alert: function (msg) {
        var text = typeof msg === 'string' ? msg : (msg && msg.message) || 'Alert';
        logEvent('Dashboard.alert', text);
        if (globalScope.FaserfJellyfinUI && typeof globalScope.FaserfJellyfinUI.showToast === 'function') {
          globalScope.FaserfJellyfinUI.showToast(text, 'info');
        }
      },
    };

    globalScope.ApiClient = mockApiClient;
    globalScope.Dashboard = mockDashboard;

    return {
      apiClient: mockApiClient,
      dashboard: mockDashboard,
      reset: function () {
        pluginConfig = deepClone(baseFixture.plugin_config || {});
        httpRoutes = deepClone(baseFixture.http_routes || {});
        activity.length = 0;
        logEvent('reset', 'Restored initial plugin configuration');
      },
      getConfig: function () {
        return deepClone(pluginConfig);
      },
      getActivityLog: function () {
        return activity.slice();
      },
    };
  }

  globalScope.FaserfJellyfinMock = {
    installMockJellyfinApi: installMockJellyfinApi,
  };
  if (typeof module !== 'undefined' && module.exports) {
    module.exports = { installMockJellyfinApi: installMockJellyfinApi };
  }
})(typeof window !== 'undefined' ? window : globalThis);
