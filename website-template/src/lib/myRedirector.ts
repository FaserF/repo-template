/**
 * Unified `/my/` redirector engine for BOTH `launcher-plugins` and `ha-ecosystem` modes.
 * Single SSoT imported by `src/pages/my/index.astro` and tested by `tests/my-redirector.test.mjs`.
 */

export interface MyRedirectContext {
  storeMode: "launcher-plugins" | "ha-ecosystem" | "custom" | string;
  redirect: string;
  params: Record<string, string>;
  basePrefix: string;
  siteUrl: string;
  siteTitle: string;
  appScheme: string;
  androidPkg: string;
  pwaProtocol: string;
  addonRepoUrl: string;
  edgeRepoUrl?: string;
  haOwner?: string;
  instanceUrl?: string;
  catalogItem?: {
    slug?: string;
    name?: string;
    repo_name?: string;
    domain?: string;
    supervisor_addon_slug?: string;
    stage?: string;
    my_ha_url?: string;
    my_ha_addon_url?: string;
    my_ha_config_flow_url?: string;
    my_ha_integration_url?: string;
    demo_href?: string;
  } | null;
}

export interface MyRedirectTargets {
  nativeUrl: string;
  intentUrl: string;
  pwaUrl: string;
  protoUrl: string;
  webStoreFallback: string;
  label: string;
  haRedirectType?: string;
}

export function cleanHttpUrl(raw: string | undefined | null): string {
  try {
    const u = new URL(String(raw || "").trim());
    if (u.protocol !== "http:" && u.protocol !== "https:") return "";
    return u.toString().replace(/\/+$/, "");
  } catch {
    return "";
  }
}

function buildHaRedirectUrl(base: string, redirectType: string, qs: Record<string, string>, trailingSlash = false): string {
  const sp = new URLSearchParams();
  for (const [k, v] of Object.entries(qs)) {
    if (v) sp.set(k, v);
  }
  const q = sp.toString();
  return `${base}/${redirectType}${trailingSlash ? "/" : ""}${q ? `?${q}` : ""}`;
}

function buildHaTargets(ctx: MyRedirectContext): MyRedirectTargets {
  const { redirect, params, basePrefix, instanceUrl = "", catalogItem } = ctx;
  const r = (redirect || "store").toLowerCase();
  const slug = params.slug || "";
  const cleanRepo = cleanHttpUrl(params.repo || params.repository_url || ctx.addonRepoUrl) || "https://github.com/FaserF/hassio-addons";
  const edgeRepo = cleanHttpUrl(ctx.edgeRepoUrl) || `${cleanRepo}#edge`;
  const owner = params.owner || ctx.haOwner || (() => {
    try { return new URL(cleanRepo).pathname.split("/").filter(Boolean)[0] || "FaserF"; } catch { return "FaserF"; }
  })();
  const storeFallback = `${basePrefix}/store/`.replace(/\/+/g, "/");
  const itemSlug = catalogItem?.slug || slug;
  const itemRepo = params.repository || catalogItem?.repo_name || slug;
  const domain = params.domain || catalogItem?.domain || slug.replace(/^(?:ha|hass)-/i, "").replace(/-/g, "_");
  const addonId = params.addon || catalogItem?.supervisor_addon_slug || slug;

  let haType = "supervisor_store";
  let qs: Record<string, string> = {};
  let webStoreFallback = storeFallback;
  let protoUrl = `${basePrefix}/demo/`.replace(/\/+/g, "/");
  let label = "Open HA Store";

  if ((r === "supervisor_addon" || r === "addon") && (addonId || slug)) {
    const repoForAddon = catalogItem?.stage === "experimental" && !params.repo ? edgeRepo : cleanRepo;
    haType = "supervisor_addon";
    qs = { addon: addonId, repository_url: repoForAddon };
    webStoreFallback = itemSlug ? `${basePrefix}/store/${encodeURIComponent(itemSlug)}/`.replace(/\/+/g, "/") : storeFallback;
    protoUrl = catalogItem?.demo_href || `${basePrefix}/demo/?addon=${encodeURIComponent(itemRepo || slug)}`.replace(/\/+/g, "/");
    label = `Install / Open ${catalogItem?.name || slug || addonId} in HA`;
  } else if (r === "supervisor_add_addon_repository" || r === "add_repo") {
    const repo = params.channel === "edge" ? edgeRepo : cleanRepo;
    haType = "supervisor_add_addon_repository";
    qs = { repository_url: repo };
    label = params.channel === "edge" ? "Add Edge Repository in HA" : "Add Repository in HA";
  } else if ((r === "hacs_repository" || r === "integration") && (itemRepo || slug)) {
    haType = "hacs_repository";
    qs = { owner, repository: itemRepo, category: params.category || "integration" };
    webStoreFallback = itemSlug ? `${basePrefix}/store/${encodeURIComponent(itemSlug)}/`.replace(/\/+/g, "/") : `${basePrefix}/store/?tab=integration`.replace(/\/+/g, "/");
    protoUrl = `https://my.home-assistant.io/redirect/config_flow_start/?domain=${encodeURIComponent(domain)}`;
    label = `Install ${catalogItem?.name || itemRepo} via HACS`;
  } else if (r === "config_flow_start" && domain) {
    haType = "config_flow_start";
    qs = { domain };
    webStoreFallback = itemSlug ? `${basePrefix}/store/${encodeURIComponent(itemSlug)}/`.replace(/\/+/g, "/") : `${basePrefix}/store/?tab=integration`.replace(/\/+/g, "/");
    label = `Configure ${catalogItem?.name || domain} in HA`;
  } else if ((r === "ha_integration" || r === "integration_info") && domain) {
    haType = "integration";
    qs = { domain };
    webStoreFallback = itemSlug ? `${basePrefix}/store/${encodeURIComponent(itemSlug)}/`.replace(/\/+/g, "/") : `${basePrefix}/store/?tab=integration`.replace(/\/+/g, "/");
    label = `Open ${catalogItem?.name || domain} Integration in HA`;
  } else if (r === "developer_services" && params.service) {
    haType = "developer_services";
    qs = { service: params.service };
    label = `Open Service ${params.service} in HA`;
  } else if (r === "yaml_configurator") {
    const dUrl = `${basePrefix}/demo/${slug ? `?addon=${encodeURIComponent(slug)}` : ""}`.replace(/\/+/g, "/");
    return {
      nativeUrl: dUrl,
      intentUrl: dUrl,
      pwaUrl: dUrl,
      protoUrl: dUrl,
      webStoreFallback: dUrl,
      label: slug ? `Configure ${slug} YAML` : "Open YAML Configurator",
      haRedirectType: "yaml_configurator",
    };
  } else if (r === "docs" && slug) {
    webStoreFallback = `${basePrefix}/store/${encodeURIComponent(slug)}/`.replace(/\/+/g, "/");
    label = `Open ${slug} Docs`;
    haType = "supervisor_store";
  }

  const myHaUrl = buildHaRedirectUrl("https://my.home-assistant.io/redirect", haType, qs, true);
  const inst = cleanHttpUrl(instanceUrl);
  const pwaUrl = inst ? buildHaRedirectUrl(`${inst}/_my_redirect`, haType, qs, false) : "";
  const sp = new URLSearchParams(qs);
  const companionUrl = `homeassistant://navigate/_my_redirect/${haType}${sp.toString() ? `?${sp.toString()}` : ""}`;

  return {
    nativeUrl: myHaUrl,
    intentUrl: companionUrl,
    pwaUrl,
    protoUrl: protoUrl.startsWith("http") || protoUrl.startsWith("/") ? protoUrl : companionUrl,
    webStoreFallback,
    label,
    haRedirectType: haType,
  };
}

export function buildMyRedirectTargets(ctx: MyRedirectContext): MyRedirectTargets {
  if (ctx.storeMode === "ha-ecosystem") return buildHaTargets(ctx);

  const { redirect, params, basePrefix, siteUrl, appScheme, androidPkg, pwaProtocol, instanceUrl = "" } = ctx;
  const r = (redirect || "store").toLowerCase();
  const slug = params.slug || "";
  const audioId = params.id || "";
  const tab = params.tab || "plugins";
  const target = params.target || "home";
  let nativePath = "store";
  let webStoreFallback = `${basePrefix}/store/`.replace(/\/+/g, "/");
  let pwaHash = "#plugins";
  let label = "Open Store";

  if (r === "plugin" && slug) {
    const e = encodeURIComponent(slug);
    nativePath = `store/plugin/${e}`;
    webStoreFallback = `${basePrefix}/store/${e}/`.replace(/\/+/g, "/");
    pwaHash = `#plugins?plugin=${e}`;
    label = `Open ${slug}`;
  } else if (r === "audio" && audioId) {
    const e = encodeURIComponent(audioId);
    nativePath = `store/audio/${e}`;
    webStoreFallback = `${basePrefix}/store/?tab=audio&q=${e}`.replace(/\/+/g, "/");
    pwaHash = `#plugins?tab=audio&id=${e}`;
    label = `Open ${audioId}`;
  } else if (r === "app" && target) {
    const e = encodeURIComponent(target);
    nativePath = e;
    webStoreFallback = `${basePrefix}/docs/`.replace(/\/+/g, "/");
    pwaHash = `#${e}`;
    label = `Open ${target}`;
  } else if (r === "install_repo") {
    const rawRepo = params.url || params.repo || "";
    const normRepo = /^[\w.-]+\/[\w.-]+$/.test(rawRepo.trim())
      ? `https://github.com/${rawRepo.trim()}`
      : cleanHttpUrl(rawRepo);
    if (normRepo) {
      const e = encodeURIComponent(normRepo);
      nativePath = `store/install-repo?url=${e}`;
      webStoreFallback = `${basePrefix}/store/?tab=custom&repo=${encodeURIComponent(rawRepo.trim())}`.replace(/\/+/g, "/");
      pwaHash = `#plugins?install_repo=${e}`;
      label = `Install ${rawRepo.replace(/^https?:\/\/github\.com\//i, "")}`;
    }
  } else if (r === "docs" && slug) {
    const e = encodeURIComponent(slug);
    nativePath = `store/plugin/${e}`;
    webStoreFallback = `${basePrefix}/docs/plugins/${e}/`.replace(/\/+/g, "/");
    pwaHash = `#plugins?plugin=${e}`;
    label = `Open ${slug} Docs`;
  } else if (tab && tab !== "plugins") {
    nativePath = `store?tab=${encodeURIComponent(tab)}`;
    webStoreFallback = `${basePrefix}/store/?tab=${encodeURIComponent(tab)}`.replace(/\/+/g, "/");
  }

  const nativeUrl = `${appScheme}://${nativePath}`;
  const cleanSite = siteUrl.replace(/\/+$/, "");
  const suffix = basePrefix && webStoreFallback.startsWith(basePrefix) ? webStoreFallback.slice(basePrefix.length) : webStoreFallback;
  const absFallback = `${cleanSite}${suffix}`;
  const intentUrl = `intent://${nativePath}#Intent;scheme=${appScheme};package=${androidPkg};S.browser_fallback_url=${encodeURIComponent(absFallback)};end`;
  const inst = cleanHttpUrl(instanceUrl);
  const pwaUrl = inst ? `${inst}/${pwaHash}` : "";
  const protoUrl = `${pwaProtocol}://${nativePath}`;
  return { nativeUrl, intentUrl, pwaUrl, protoUrl, webStoreFallback, label };
}

export function buildMyBadgeMarkdown(opts: { siteUrl: string; siteTitle: string; redirectType: string; value: string; isHaMode: boolean }): { url: string; badge: string } {
  const { siteUrl, siteTitle, redirectType, value, isHaMode } = opts;
  const v = value.trim();
  const key = redirectType === "audio" ? "id"
    : redirectType === "app" ? "target"
    : redirectType === "store" ? "tab"
    : redirectType === "install_repo" ? "repo"
    : redirectType === "config_flow_start" || redirectType === "ha_integration" ? "domain"
    : redirectType === "developer_services" ? "service"
    : "slug";
  const url = `${siteUrl.replace(/\/+$/, "")}/my/?redirect=${encodeURIComponent(redirectType)}${v ? `&${key}=${encodeURIComponent(v)}` : ""}`;
  const text = isHaMode ? "Open in Home Assistant" : `Open in ${siteTitle}`;
  const color = isHaMode ? "03a9f4" : "0284c7";
  const badge = `[![${text}](https://img.shields.io/badge/${encodeURIComponent(text).replace(/%20/g, "%20")}-${color}?style=for-the-badge)](${url})`;
  return { url, badge };
}
