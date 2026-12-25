/**
 * Minimal SEP-1865 MCP Apps host bridge for FaserF AGY Suite.
 * Mirrors @modelcontextprotocol/ext-apps protocol cleanly in zero-external-dep ESM.
 */
export function createMcpAppBridge(appInfo = { name: "FaserF AGY Suite", version: "1.4.0" }) {
  let nextId = 1;
  const pending = new Map();
  let hostCapabilities = {};
  let hostContext = {};
  const handlers = { toolInput: null, toolResult: null, toolCancelled: null, hostContextChanged: null };

  const post = (msg) => window.parent.postMessage(msg, "*");
  const request = (method, params = {}) => new Promise((resolve, reject) => {
    const id = nextId++;
    pending.set(id, { resolve, reject });
    post({ jsonrpc: "2.0", id, method, params });
  });
  const notify = (method, params = {}) => post({ jsonrpc: "2.0", method, params });

  function applyDocumentTheme(theme) {
    const t = String(theme || "").toLowerCase();
    const isLight = t === "light" || t === "faserf-light";
    const isOled = t === "oled" || t === "faserf-oled";
    const mode = isLight ? "light" : (isOled ? "oled" : "dark");
    document.documentElement.dataset.faserfTheme = mode;
    document.documentElement.dataset.theme = mode;
    if (isOled) document.documentElement.dataset.faserfOled = "";
    else delete document.documentElement.dataset.faserfOled;
    document.documentElement.style.colorScheme = isLight ? "light" : "dark";
  }

  function applyHostStyleVariables(vars) {
    if (!vars || typeof vars !== "object") return;
    const root = document.documentElement.style;
    for (const [k, v] of Object.entries(vars)) {
      if (k.startsWith("--") && typeof v === "string") root.setProperty(k, v);
    }
    if (vars["--color-background-primary"]) root.setProperty("--faserf-bg", vars["--color-background-primary"]);
    if (vars["--color-background-secondary"]) root.setProperty("--faserf-surface", vars["--color-background-secondary"]);
    if (vars["--color-text-primary"]) root.setProperty("--faserf-text", vars["--color-text-primary"]);
    if (vars["--color-text-secondary"]) root.setProperty("--faserf-text-muted", vars["--color-text-secondary"]);
    if (vars["--color-border-primary"]) root.setProperty("--faserf-border", vars["--color-border-primary"]);
    if (vars["--font-sans"]) root.setProperty("--faserf-font-sans", vars["--font-sans"]);
  }

  function handleMessage(ev) {
    const d = ev.data;
    if (!d || d.jsonrpc !== "2.0") return;
    if (d.id !== undefined && pending.has(d.id)) {
      const { resolve, reject } = pending.get(d.id);
      pending.delete(d.id);
      if (d.error) reject(d.error);
      else resolve(d.result);
      return;
    }
    if (d.method === "ui/notifications/tool-input" && handlers.toolInput) {
      handlers.toolInput(d.params || {});
    } else if (d.method === "ui/notifications/tool-result" && handlers.toolResult) {
      handlers.toolResult(d.params || {});
    } else if (d.method === "ui/notifications/tool-cancelled" && handlers.toolCancelled) {
      handlers.toolCancelled(d.params || {});
    } else if (d.method === "ui/notifications/host-context-changed") {
      hostContext = { ...hostContext, ...(d.params || {}) };
      if (d.params?.theme) applyDocumentTheme(d.params.theme);
      if (d.params?.styles?.variables) applyHostStyleVariables(d.params.styles.variables);
      if (handlers.hostContextChanged) handlers.hostContextChanged(hostContext);
    }
  }

  function startAutoResize() {
    if (typeof ResizeObserver === "undefined") return;
    let lastH = 0;
    const ro = new ResizeObserver(() => {
      const h = Math.ceil(document.documentElement.scrollHeight);
      if (h && Math.abs(h - lastH) >= 4) {
        lastH = h;
        notify("ui/notifications/size-changed", { height: h });
      }
    });
    ro.observe(document.documentElement);
  }

  async function connect() {
    window.addEventListener("message", handleMessage);
    const res = await request("ui/initialize", {
      appInfo,
      appCapabilities: {},
      protocolVersion: "2026-01-26",
    });
    hostCapabilities = res?.hostCapabilities || {};
    hostContext = res?.hostContext || {};
    if (hostContext.theme) applyDocumentTheme(hostContext.theme);
    if (hostContext.styles?.variables) applyHostStyleVariables(hostContext.styles.variables);
    notify("ui/notifications/initialized", {});
    startAutoResize();
    return res;
  }

  return {
    connect,
    request,
    getHostCapabilities: () => hostCapabilities,
    getHostContext: () => hostContext,
    applyDocumentTheme,
    applyHostStyleVariables,
    onToolInput: (fn) => { handlers.toolInput = fn; },
    onToolResult: (fn) => { handlers.toolResult = fn; },
    onToolCancelled: (fn) => { handlers.toolCancelled = fn; },
    onHostContextChanged: (fn) => { handlers.hostContextChanged = fn; },
    callServerTool: (name, args = {}) => request("tools/call", { name, arguments: args }),
    sendMessage: (text, { target } = {}) => {
      const params = { role: "user", content: [{ type: "text", text }] };
      if (target === "new") params._meta = { "com.google.antigravity/message": { target: "new" } };
      return request("ui/message", params);
    },
    updateModelContext: (blocks = []) => request("ui/update-model-context", { content: blocks }),
    openLink: (url) => request("ui/open-link", { url }),
    async toggleAuxPane(tabType, uri) {
      try {
        const res = await request("com.google.antigravity/toggle-aux-pane", { tabType, uri });
        if (res?.isError && /^https?:\/\//i.test(uri)) return request("ui/open-link", { url: uri });
        return res;
      } catch (_err) {
        if (/^https?:\/\//i.test(uri)) return request("ui/open-link", { url: uri });
        return { isError: true };
      }
    },
  };
}
