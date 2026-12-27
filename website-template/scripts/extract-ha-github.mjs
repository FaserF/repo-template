import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";
import yaml from "js-yaml";
import { readJson, readYaml, renderMarkdownToSimpleHtml } from "./extract-plugin-helpers.mjs";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const DEFAULT_FLEET_PATH = path.resolve(__dirname, "../../fleet.yml");

const CATEGORY_RULES = [
  ["ai", /\b(ai|llm|agent|gpt|gemini|claude|bot|hermes|omniroute|antigravity|paseo|mcphub|aegis|sentinel|automation)\b/i],
  ["media", /\b(media|tv|jellyfin|music|stream|crunchyroll|video|cast|dashboard|infopanel|infoscreen|db|transit|pdf|rss|launcher)\b/i],
  ["messaging", /\b(whatsapp|mail|email|notify|alert|telegram|sms|chat|sync|foodsharing|kadermanager|deal|mydealz|pepper|grocery|boulderwelt|chefkoch|dieliga|eversports|phoenixbad|zorneding)\b/i],
  ["network", /\b(dns|shield|cloudflare|headscale|tailscale|openwrt|speedport|router|vpn|ssl|network|netboot|firewall|oidc|infisical|auth)\b/i],
  ["web", /\b(web|apache|nginx|wordpress|wiki|html|http|php|publishing)\b/i],
  ["smarthome", /\b(tado|tasmota|valetudo|vacuum|googlehome|switch|light|climate|sensor|zigbee|mqtt)\b/i],
  ["devops", /\b(komodo|planka|oracle|backup|rclone|docker|pterodactyl|server|wurstserver|git|ci|drillisch|finance|traderepublic)\b/i],
];

export function inferHaCategory(text, fallback = "utilities") {
  const hay = String(text || "");
  for (const [cat, re] of CATEGORY_RULES) {
    if (re.test(hay)) return cat;
  }
  return fallback;
}

export function loadFleetHaIntegrations({ fleetPath = DEFAULT_FLEET_PATH, includeForks = true } = {}) {
  if (!fleetPath || !fs.existsSync(fleetPath)) return [];
  const fleet = readYaml(fleetPath);
  if (!fleet || !Array.isArray(fleet.repos)) return [];
  return fleet.repos
    .filter((r) => r && r.type === "ha-integration" && r.visibility !== "private")
    .filter((r) => includeForks || !r.fork)
    .map((r) => ({
      name: String(r.name),
      fork: Boolean(r.fork),
      language: r.language ? String(r.language) : "Python",
      replaces: Array.isArray(r.replaces) ? r.replaces.map(String) : [],
    }))
    .sort((a, b) => a.name.localeCompare(b.name, "en", { sensitivity: "base" }));
}

function makeHeaders(token) {
  const h = { Accept: "application/vnd.github+json", "User-Agent": "faserf-website-store/1.0" };
  if (token) h.Authorization = `Bearer ${token}`;
  return h;
}

async function fetchJsonSafe(url, headers, timeoutMs = 10000) {
  try {
    const res = await fetch(url, { headers, signal: AbortSignal.timeout(timeoutMs) });
    if (!res.ok) return null;
    return await res.json();
  } catch {
    return null;
  }
}

async function fetchTextSafe(url, timeoutMs = 10000) {
  try {
    const res = await fetch(url, { signal: AbortSignal.timeout(timeoutMs) });
    if (!res.ok) return "";
    return await res.text();
  } catch {
    return "";
  }
}

async function fetchOwnerReposMap(owner, headers) {
  const map = new Map();
  for (let page = 1; page <= 3; page += 1) {
    const url = `https://api.github.com/users/${encodeURIComponent(owner)}/repos?per_page=100&page=${page}`;
    const data = await fetchJsonSafe(url, headers);
    if (!Array.isArray(data) || !data.length) break;
    for (const r of data) {
      if (r && r.name) map.set(String(r.name).toLowerCase(), r);
    }
    if (data.length < 100) break;
  }
  return map;
}

function humanizeRepoName(repoName) {
  return repoName
    .replace(/^(?:ha|hass)-/i, "")
    .replace(/[_-]+/g, " ")
    .replace(/\b\w/g, (c) => c.toUpperCase());
}

function parseStringsOptions(strings) {
  const out = [];
  if (!strings || typeof strings !== "object") return out;
  for (const [flowKey, flowLabel] of [["config", "setup"], ["options", "options"]]) {
    const steps = strings[flowKey]?.step;
    if (!steps || typeof steps !== "object") continue;
    for (const [stepName, stepObj] of Object.entries(steps)) {
      if (!stepObj || typeof stepObj !== "object") continue;
      const data = stepObj.data && typeof stepObj.data === "object" ? stepObj.data : {};
      const desc = stepObj.data_description && typeof stepObj.data_description === "object" ? stepObj.data_description : {};
      for (const [key, label] of Object.entries(data)) {
        const lbl = typeof label === "string" ? label : (label && typeof label === "object" ? JSON.stringify(label) : String(label ?? key));
        const dVal = desc[key];
        const dStr = typeof dVal === "string" ? dVal : (dVal && typeof dVal === "object" ? JSON.stringify(dVal) : "");
        out.push({
          key: String(key),
          label: lbl,
          type: "",
          default_value: null,
          description: dStr,
          step: String(stepName),
          flow: flowLabel,
        });
      }
    }
  }
  return out;
}

function parseServicesYaml(rawText, domain) {
  if (!rawText || !domain) return [];
  let parsed = null;
  try { parsed = yaml.load(rawText.replace(/^\uFEFF/, "")); } catch { return []; }
  if (!parsed || typeof parsed !== "object") return [];
  return Object.entries(parsed).map(([svcKey, svc]) => {
    const info = svc && typeof svc === "object" ? svc : {};
    const fieldsObj = info.fields && typeof info.fields === "object" ? info.fields : {};
    const fields = Object.entries(fieldsObj).map(([fk, fv]) => {
      const f = fv && typeof fv === "object" ? fv : {};
      const exVal = f.example;
      const exStr = exVal === undefined ? "" : (typeof exVal === "string" ? exVal : JSON.stringify(exVal));
      return {
        key: String(fk),
        name: typeof f.name === "string" ? f.name : String(fk),
        description: typeof f.description === "string" ? f.description : (f.description ? JSON.stringify(f.description) : ""),
        required: Boolean(f.required),
        example: exStr,
      };
    });
    const fullService = `${domain}.${svcKey}`;
    return {
      service: fullService,
      name: String(info.name || svcKey),
      description: String(info.description || ""),
      my_ha_url: `https://my.home-assistant.io/redirect/developer_services/?service=${encodeURIComponent(fullService)}`,
      fields,
    };
  });
}

function readLocalIntegration(localDir) {
  if (!localDir || !fs.existsSync(localDir)) return null;
  const hacs = readJson(path.join(localDir, "hacs.json"));
  const ccDir = path.join(localDir, "custom_components");
  let manifest = null;
  let domain = "";
  let platforms = [];
  let strings = null;
  let servicesRaw = "";
  if (fs.existsSync(ccDir) && fs.statSync(ccDir).isDirectory()) {
    const dirs = fs.readdirSync(ccDir, { withFileTypes: true }).filter((e) => e.isDirectory());
    for (const d of dirs) {
      const compDir = path.join(ccDir, d.name);
      const m = readJson(path.join(compDir, "manifest.json"));
      if (m) {
        manifest = m;
        domain = String(m.domain || d.name);
        platforms = fs.readdirSync(compDir)
          .filter((f) => f.endsWith(".py") && !f.startsWith("_"))
          .map((f) => f.replace(/\.py$/, ""));
        strings = readJson(path.join(compDir, "strings.json")) || readJson(path.join(compDir, "translations", "en.json"));
        const svcPath = path.join(compDir, "services.yaml");
        if (fs.existsSync(svcPath)) servicesRaw = fs.readFileSync(svcPath, "utf-8");
        break;
      }
    }
  }
  const readmePath = ["DOCS.md", "README.md"].map((f) => path.join(localDir, f)).find((p) => fs.existsSync(p));
  const readme = readmePath ? fs.readFileSync(readmePath, "utf-8") : "";
  const iconFile = ["icon.png", "icon.svg", "logo.png"].find((f) => fs.existsSync(path.join(localDir, f)));
  return { hacs, manifest, domain, platforms, strings, servicesRaw, readme, iconPath: iconFile ? path.join(localDir, iconFile) : null };
}

async function fetchRemoteIntegration(owner, repoName, branch, headers, skipReleases = false) {
  const rawBase = `https://raw.githubusercontent.com/${encodeURIComponent(owner)}/${encodeURIComponent(repoName)}/${encodeURIComponent(branch)}`;
  const hacsText = await fetchTextSafe(`${rawBase}/hacs.json`);
  let hacs = null;
  if (hacsText) {
    try { hacs = JSON.parse(hacsText.replace(/^\uFEFF/, "")); } catch { hacs = null; }
  }

  const guessDomains = [
    repoName.replace(/^ha-/i, "").replace(/-/g, "_").toLowerCase(),
    repoName.replace(/^hass-/i, "").replace(/-/g, "_").toLowerCase(),
    repoName.replace(/^(?:ha|hass)-/i, "").replace(/[-_]/g, "").toLowerCase(),
  ];
  let manifest = null;
  let domain = "";
  for (const g of [...new Set(guessDomains)]) {
    if (!g) continue;
    const txt = await fetchTextSafe(`${rawBase}/custom_components/${g}/manifest.json`);
    if (txt) {
      try { manifest = JSON.parse(txt.replace(/^\uFEFF/, "")); domain = String(manifest.domain || g); break; } catch { /* next guess */ }
    }
  }
  if (!manifest) {
    const ccList = await fetchJsonSafe(`https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repoName)}/contents/custom_components`, headers);
    if (Array.isArray(ccList)) {
      const firstDir = ccList.find((item) => item && item.type === "dir" && item.name);
      if (firstDir) {
        const txt = await fetchTextSafe(`${rawBase}/custom_components/${firstDir.name}/manifest.json`);
        if (txt) {
          try { manifest = JSON.parse(txt.replace(/^\uFEFF/, "")); domain = String(manifest.domain || firstDir.name); } catch { /* ignore */ }
        }
      }
    }
  }

  let compSubDir = domain;
  const docsMd = (await fetchTextSafe(`${rawBase}/DOCS.md`)) || (await fetchTextSafe(`${rawBase}/README.md`));
  let strings = null;
  let servicesRaw = "";
  if (compSubDir) {
    const stTxt = (await fetchTextSafe(`${rawBase}/custom_components/${compSubDir}/strings.json`))
      || (await fetchTextSafe(`${rawBase}/custom_components/${compSubDir}/translations/en.json`));
    if (stTxt) { try { strings = JSON.parse(stTxt.replace(/^\uFEFF/, "")); } catch { strings = null; } }
    servicesRaw = await fetchTextSafe(`${rawBase}/custom_components/${compSubDir}/services.yaml`);
  }
  const releases = skipReleases
    ? []
    : (await fetchJsonSafe(`https://api.github.com/repos/${encodeURIComponent(owner)}/${encodeURIComponent(repoName)}/releases?per_page=8`, headers)) || [];
  const changelog = Array.isArray(releases)
    ? releases.slice(0, 8).map((rel) => ({
      date: String(rel.published_at || rel.created_at || "").slice(0, 10),
      sha: String(rel.tag_name || ""),
      short_sha: String(rel.tag_name || ""),
      subject: String(rel.name || rel.tag_name || "Release"),
      type: rel.prerelease ? "beta" : "release",
      commit_url: String(rel.html_url || ""),
    }))
    : [];

  return { hacs, manifest, domain, platforms: [], strings, servicesRaw, readme: docsMd, changelog, rawBase };
}

async function mapWithConcurrency(items, limit, fn) {
  const results = new Array(items.length);
  let idx = 0;
  const workers = Array.from({ length: Math.min(limit, items.length) }, async () => {
    while (idx < items.length) {
      const cur = idx;
      idx += 1;
      results[cur] = await fn(items[cur], cur);
    }
  });
  await Promise.all(workers);
  return results;
}

export async function fetchHaIntegrations({
  owner = "FaserF",
  fleetPath = DEFAULT_FLEET_PATH,
  includeForks = true,
  basePrefix = "",
  siteUrl = "",
  publicDest = null,
  localReposDir = process.env.STORE_LOCAL_REPOS_DIR || "",
  offline = process.env.STORE_OFFLINE === "1",
}) {
  const fleetEntries = loadFleetHaIntegrations({ fleetPath, includeForks });
  if (!fleetEntries.length) return [];
  const token = process.env.GITHUB_TOKEN || process.env.GH_TOKEN || "";
  const headers = makeHeaders(token);
  const reposMap = offline ? new Map() : await fetchOwnerReposMap(owner, headers);

  const items = await mapWithConcurrency(fleetEntries, 6, async (entry) => {
    const repoMeta = reposMap.get(entry.name.toLowerCase()) || {};
    const repoName = String(repoMeta.name || entry.name);
    const branch = String(repoMeta.default_branch || "main");
    const slug = repoName.toLowerCase().replace(/[^a-z0-9_-]/g, "");
    const localCandidate = localReposDir ? path.join(localReposDir, repoName) : "";
    const localData = readLocalIntegration(localCandidate);
    const remoteData = (!offline && !localData)
      ? await fetchRemoteIntegration(owner, repoName, branch, headers, !token && reposMap.size === 0)
      : null;
    const data = localData || remoteData || { hacs: null, manifest: null, domain: "", platforms: [], readme: "", changelog: [] };

    const manifest = data.manifest || {};
    const hacs = data.hacs || {};
    const domain = String(data.domain || manifest.domain || repoName.replace(/^(?:ha|hass)-/i, "").replace(/-/g, "_")).toLowerCase();
    const name = String(hacs.name || manifest.name || humanizeRepoName(repoName));
    const description = String(repoMeta.description || manifest.description || `${name} integration for Home Assistant.`);
    const archived = Boolean(repoMeta.archived);
    const isFork = Boolean(entry.fork || repoMeta.fork);
    const version = String(manifest.version || (data.changelog?.[0]?.short_sha || "").replace(/^v/, "") || "0.0.0");
    const updatedAt = String(repoMeta.pushed_at || repoMeta.updated_at || data.changelog?.[0]?.date || "").slice(0, 10);
    const createdAt = String(repoMeta.created_at || "").slice(0, 10);
    const topics = Array.isArray(repoMeta.topics) ? repoMeta.topics.map(String) : [];
    const category = inferHaCategory(`${repoName} ${name} ${description} ${topics.join(" ")}`, "smarthome");

    let icon = null;
    if (localData?.iconPath && publicDest) {
      const ext = path.extname(localData.iconPath).toLowerCase() || ".png";
      const iconDest = path.join(publicDest, "docs-assets", "store", `${slug}${ext}`);
      fs.mkdirSync(path.dirname(iconDest), { recursive: true });
      fs.copyFileSync(localData.iconPath, iconDest);
      icon = `${basePrefix}/docs-assets/store/${slug}${ext}`.replace(/\/+/g, "/");
    } else if (!offline && domain) {
      icon = `https://brands.home-assistant.io/_/${encodeURIComponent(domain)}/icon.png`;
    }

    const strippedDocs = String(data.readme || "").replace(/^\uFEFF/, "").replace(/^#\s+.+\r?\n+/, "").trim().slice(0, 14000);
    const enc = encodeURIComponent(slug);
    const storeHref = `${basePrefix}/store/${slug}/`.replace(/\/+/g, "/");
    const storeUrl = siteUrl ? `${siteUrl.replace(/\/+$/, "")}/store/${enc}/` : storeHref;
    const repoUrl = String(repoMeta.html_url || `https://github.com/${owner}/${repoName}`).replace(/\/+$/, "");
    const rawHomepage = String(repoMeta.homepage || "").trim();
    const homepageUrl = /^https?:\/\/[^/\s]+/i.test(rawHomepage) ? rawHomepage : "";
    const myHaUrl = `https://my.home-assistant.io/redirect/hacs_repository/?owner=${encodeURIComponent(owner)}&repository=${encodeURIComponent(repoName)}&category=integration`;
    const myHaConfigFlowUrl = manifest.config_flow
      ? `https://my.home-assistant.io/redirect/config_flow_start/?domain=${encodeURIComponent(domain)}`
      : "";
    const myHaIntegrationUrl = `https://my.home-assistant.io/redirect/integration/?domain=${encodeURIComponent(domain)}`;
    const configOptions = parseStringsOptions(data.strings);
    const services = parseServicesYaml(data.servicesRaw, domain);
    const myHref = `${basePrefix}/my/?redirect=integration&slug=${enc}`.replace(/\/+/g, "/");
    const myUrl = siteUrl ? `${siteUrl.replace(/\/+$/, "")}/my/?redirect=integration&slug=${enc}` : myHref;

    return {
      slug,
      name,
      version,
      author: owner,
      description,
      kind: "integration",
      category,
      engine: "hacs",
      availability: archived ? "Archived" : "HACS Integration",
      availability_id: archived ? "archived" : "hacs",
      quality_tier: isFork ? "community" : "official",
      item_type: "integration",
      repo_name: repoName,
      github_repo: `${owner}/${repoName}`,
      stars: Number(repoMeta.stargazers_count || 0),
      is_fork: isFork,
      archived,
      stage: archived ? "deprecated" : "stable",
      arch: [],
      ingress: false,
      domain,
      iot_class: manifest.iot_class ? String(manifest.iot_class) : "",
      config_flow: Boolean(manifest.config_flow),
      hacs: Boolean(hacs && Object.keys(hacs).length > 0),
      min_ha_version: hacs.homeassistant ? String(hacs.homeassistant) : "",
      requirements: Array.isArray(manifest.requirements) ? manifest.requirements.map(String) : [],
      dependencies: Array.isArray(manifest.dependencies) ? manifest.dependencies.map(String) : [],
      platforms: data.platforms || [],
      topics,
      homepage_url: homepageUrl,
      my_ha_url: myHaUrl,
      my_ha_config_flow_url: myHaConfigFlowUrl,
      my_ha_integration_url: myHaIntegrationUrl,
      config_options: configOptions,
      services,
      releases_url: `${repoUrl}/releases`,
      platform_modes: {},
      capabilities: Array.isArray(data.platforms) ? data.platforms : [],
      docs_markdown: strippedDocs,
      docs_html: renderMarkdownToSimpleHtml(strippedDocs),
      updated_at: updatedAt,
      created_at: createdAt,
      commit_count: (data.changelog || []).length,
      changelog: Array.isArray(data.changelog) ? data.changelog : [],
      store_url: storeUrl,
      docs_url: storeUrl,
      source_url: repoUrl,
      edit_docs_url: `${repoUrl}/edit/${branch}/README.md`,
      issues_url: `${repoUrl}/issues`,
      my_url: myUrl,
      app_link: myHaUrl,
      icon,
      store_href: storeHref,
      docs_href: storeHref,
      my_href: myHref,
      url: storeHref,
    };
  });

  return items;
}
