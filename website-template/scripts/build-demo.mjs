import { execSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const RUNTIME_SRC = path.resolve(__dirname, "../src/demo/faserf-demo-runtime.js");
const STUDIO_SRC = path.resolve(__dirname, "../src/demo/studio");
const HA_HOST_SRC = path.resolve(__dirname, "../../pages-template/src/preview/ha-host.html");
const HA_MOCK_SRC = path.resolve(__dirname, "../../pages-template/src/preview/ha-mock-runtime.js");

function copyDir(src, dest) {
  if (!fs.existsSync(src)) return;
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    const s = path.join(src, entry.name);
    const d = path.join(dest, entry.name);
    if (entry.isDirectory()) copyDir(s, d);
    else fs.copyFileSync(s, d);
  }
}

function injectRuntimeScript(htmlPath, basePrefix, fixtureJson, extraCfg = {}) {
  if (!fs.existsSync(htmlPath)) return;
  let html = fs.readFileSync(htmlPath, "utf-8");
  if (html.includes("faserf-demo-runtime.js")) return;
  const runtimeUrl = extraCfg.runtimeSrc || `${basePrefix}/demo/faserf-demo-runtime.js`.replace(/\/+/g, "/");
  const payload = {
    backUrl: extraCfg.backUrl || `${basePrefix}/`.replace(/\/+/g, "/"),
    fixtures: fixtureJson?.fixtures || {},
    initialState: fixtureJson?.initialState || {},
    scenarios: fixtureJson?.scenarios || ["demo_admin"],
    ...(extraCfg.defaultDevice ? { defaultDevice: extraCfg.defaultDevice } : {}),
  };
  const safeJson = JSON.stringify(payload).replace(/</g, "\\u003c");
  const embedStyle = extraCfg.embeddedAware
    ? `<style>html.is-embedded #faserf-demo-bar{display:none!important}html:not(.is-embedded) body{padding-bottom:calc(5.5rem + env(safe-area-inset-bottom,0px))}</style><script>if(location.search.includes("embed=1"))document.documentElement.classList.add("is-embedded");</script>`
    : "";
  const snippet = `${embedStyle}<script>window.__FASERF_DEMO_CONFIG__=${safeJson};</script><script src="${runtimeUrl}"></script>`;
  html = html.includes("</head>") ? html.replace("</head>", `${snippet}</head>`) : `${snippet}${html}`;
  fs.writeFileSync(htmlPath, html, "utf-8");
}

function optimizeAndCopyWallpapers({ sourceDir, demoOut, demoCfg, demoData }) {
  const wpDirRel = demoCfg.wallpapers_dir;
  if (!wpDirRel) return;
  const wpSrcDir = path.resolve(sourceDir, wpDirRel);
  if (!fs.existsSync(wpSrcDir) || !fs.statSync(wpSrcDir).isDirectory()) return;

  const wpOutDir = path.join(demoOut, "assets", "wallpapers");
  fs.mkdirSync(wpOutDir, { recursive: true });

  const requested = Array.isArray(demoData?.wallpapers)
    ? demoData.wallpapers.map((w) => path.basename(String(w.file || w.src || ""))).filter(Boolean)
    : [];
  const candidates = requested.length
    ? requested.slice(0, 6)
    : fs.readdirSync(wpSrcDir).filter((f) => /\.(?:jpe?g|png|webp)$/i.test(f)).sort().slice(0, 4);

  const validPairs = [];
  for (const name of candidates) {
    const src = path.join(wpSrcDir, name);
    if (!fs.existsSync(src) || !fs.statSync(src).isFile()) continue;
    validPairs.push([src, path.join(wpOutDir, name)]);
  }
  if (!validPairs.length) return;

  // Prefer resizing to <= 1280px via Pillow when available for fast mobile loads.
  try {
    const pyScript = `
import json, sys
from PIL import Image
pairs = json.loads(sys.argv[1])
for src, dst in pairs:
    with Image.open(src) as im:
        im = im.convert("RGB")
        if im.width > 1280:
            h = max(1, int(round(im.height * (1280 / im.width))))
            im = im.resize((1280, h), Image.Resampling.LANCZOS)
        if dst.lower().endswith(".png"):
            im.save(dst, optimize=True)
        elif dst.lower().endswith(".webp"):
            im.save(dst, quality=80, method=4)
        else:
            im.save(dst, quality=82, optimize=True, progressive=True)
`;
    execSync(`python3 -c ${JSON.stringify(pyScript)} ${JSON.stringify(JSON.stringify(validPairs))}`, { stdio: "pipe" });
    return;
  } catch {
    for (const [src, dst] of validPairs) fs.copyFileSync(src, dst);
  }
}

function mountWebHub({ sourceDir, demoOut, demoCfg, fixtureData, basePrefix }) {
  const webHubOut = path.join(demoOut, "web-hub");
  const webHubDir = demoCfg.web_hub_dir ? path.resolve(sourceDir, demoCfg.web_hub_dir) : null;
  const fallbackDist = demoCfg.source_dir ? path.resolve(sourceDir, demoCfg.source_dir, demoCfg.dist_subdir || "dist", "web-hub") : null;

  let copied = false;
  if (webHubDir && fs.existsSync(webHubDir) && fs.statSync(webHubDir).isDirectory()) {
    const distDir = path.join(webHubDir, "dist");
    if (demoCfg.web_hub_build_cmd) {
      execSync(demoCfg.web_hub_build_cmd, { cwd: webHubDir, stdio: "inherit" });
    } else if (!fs.existsSync(path.join(distDir, "index.html")) && fs.existsSync(path.join(webHubDir, "package.json"))) {
      try {
        if (!fs.existsSync(path.join(webHubDir, "node_modules"))) {
          execSync("npm ci --no-audit --no-fund", { cwd: webHubDir, stdio: "inherit" });
        }
        execSync("npm run build", { cwd: webHubDir, stdio: "inherit" });
      } catch (err) {
        console.warn("web_hub_dir build skipped:", err?.message || err);
      }
    }
    if (fs.existsSync(path.join(distDir, "index.html"))) {
      copyDir(distDir, webHubOut);
      copied = true;
    }
  }

  if (!copied && fallbackDist && fs.existsSync(path.join(fallbackDist, "index.html"))) {
    copyDir(fallbackDist, webHubOut);
    copied = true;
  }

  if (copied) {
    injectRuntimeScript(path.join(webHubOut, "index.html"), basePrefix, fixtureData, {
      backUrl: "../",
      runtimeSrc: "../faserf-demo-runtime.js",
      embeddedAware: true,
    });
  }
}

export function extractDemoSubRoute(rawRoute, basePrefix = "") {
  const normalizedBase = String(basePrefix || "").replace(/\/+$/, "");
  const cleanRoute = `/${String(rawRoute || "").split(/[?#]/)[0].trim().replace(/^\/+/, "")}`
    .replace(/\/+/g, "/")
    .replace(/\/$/, "");
  const candidates = normalizedBase ? [`${normalizedBase}/demo/`, "/demo/"] : ["/demo/"];
  for (const prefix of candidates) {
    const normPrefix = prefix.replace(/\/+/g, "/");
    if (cleanRoute.startsWith(normPrefix)) {
      return cleanRoute.slice(normPrefix.length).replace(/^\/+|\/+$/g, "");
    }
  }
  return "";
}

export function buildDemo({ sourceDir, publicDest, demoCfg, basePrefix }) {
  if (!demoCfg || demoCfg.enabled !== true) return null;
  const demoOut = path.join(publicDest, "demo");
  fs.mkdirSync(demoOut, { recursive: true });
  fs.copyFileSync(RUNTIME_SRC, path.join(demoOut, "faserf-demo-runtime.js"));

  if (demoCfg.fixture_script) {
    const cmd = demoCfg.fixture_script.endsWith(".py")
      ? `python3 "${path.join(sourceDir, demoCfg.fixture_script)}"`
      : `node "${path.join(sourceDir, demoCfg.fixture_script)}"`;
    execSync(cmd, { cwd: sourceDir, stdio: "inherit" });
  }

  let fixtureData = {};
  if (demoCfg.fixture_file) {
    const fPath = path.join(sourceDir, demoCfg.fixture_file);
    if (fs.existsSync(fPath)) fixtureData = JSON.parse(fs.readFileSync(fPath, "utf-8"));
  }

  const mode = demoCfg.mode || "custom-dir";
  const isStudioMode = mode === "multi-device-studio" || mode === "multi-device-launcher";

  if (isStudioMode && fs.existsSync(STUDIO_SRC)) {
    copyDir(STUDIO_SRC, demoOut);
    const dataCandidates = [
      demoCfg.data_file ? path.resolve(sourceDir, demoCfg.data_file) : null,
      demoCfg.source_dir ? path.resolve(sourceDir, demoCfg.source_dir, "demo-data.json") : null,
      path.resolve(sourceDir, "demo-site", "demo-data.json"),
    ].filter(Boolean);
    let demoData = {};
    for (const candidate of dataCandidates) {
      if (fs.existsSync(candidate)) {
        fs.copyFileSync(candidate, path.join(demoOut, "demo-data.json"));
        try { demoData = JSON.parse(fs.readFileSync(candidate, "utf-8")); } catch { demoData = {}; }
        break;
      }
    }

    const logoSrc = [
      demoCfg.logo ? path.resolve(sourceDir, demoCfg.logo) : null,
      path.resolve(sourceDir, "docs", "assets", "logo.png"),
    ].find((p) => p && fs.existsSync(p));
    if (logoSrc) {
      const logoDest = path.join(demoOut, "assets", "logo.png");
      fs.mkdirSync(path.dirname(logoDest), { recursive: true });
      fs.copyFileSync(logoSrc, logoDest);
    }

    optimizeAndCopyWallpapers({ sourceDir, demoOut, demoCfg, demoData });
    if (demoCfg.build_cmd && demoCfg.source_dir && !demoCfg.web_hub_dir) {
      const workDir = path.join(sourceDir, demoCfg.source_dir);
      if (fs.existsSync(workDir)) execSync(demoCfg.build_cmd, { cwd: workDir, stdio: "inherit" });
    }
    mountWebHub({ sourceDir, demoOut, demoCfg, fixtureData, basePrefix });
    injectRuntimeScript(path.join(demoOut, "index.html"), basePrefix, fixtureData, {
      defaultDevice: demoCfg.default_device || "tv",
    });
  } else {
    if (demoCfg.build_cmd && demoCfg.source_dir) {
      const workDir = path.join(sourceDir, demoCfg.source_dir);
      if (fs.existsSync(workDir)) execSync(demoCfg.build_cmd, { cwd: workDir, stdio: "inherit" });
    }
    if (mode === "ha-panel") {
      if (fs.existsSync(HA_MOCK_SRC)) fs.copyFileSync(HA_MOCK_SRC, path.join(demoOut, "ha-mock-runtime.js"));
      if (fs.existsSync(HA_HOST_SRC)) fs.copyFileSync(HA_HOST_SRC, path.join(demoOut, "index.html"));
      fs.writeFileSync(path.join(demoOut, "demo-data.json"), `${JSON.stringify(fixtureData, null, 2)}\n`, "utf-8");
      const entryTag = demoCfg.entry_tag || fixtureData?.panel?.tag || "";
      const entryFile = fixtureData?.panel?.entry || "panel.js";
      fs.writeFileSync(path.join(demoOut, "preview-meta.json"), `${JSON.stringify({
        adapter: "ha-integration",
        entry: entryFile,
        element: entryTag,
        bundleEntryUrl: `./bundle/${entryFile}`,
      }, null, 2)}\n`, "utf-8");
      const bundleDest = path.join(demoOut, "bundle");
      const ccDir = path.join(sourceDir, "custom_components");
      if (fs.existsSync(ccDir)) {
        for (const d of fs.readdirSync(ccDir, { withFileTypes: true })) {
          const panelDir = path.join(ccDir, d.name, "static", "panel");
          if (d.isDirectory() && fs.existsSync(panelDir)) copyDir(panelDir, bundleDest);
        }
      }
      if (demoCfg.source_dir && demoCfg.dist_subdir) {
        copyDir(path.join(sourceDir, demoCfg.source_dir, demoCfg.dist_subdir), bundleDest);
      }
    } else if (demoCfg.source_dir && demoCfg.dist_subdir) {
      const srcBuilt = path.join(sourceDir, demoCfg.source_dir, demoCfg.dist_subdir);
      if (fs.existsSync(srcBuilt)) copyDir(srcBuilt, demoOut);
    } else if (demoCfg.source_dir && mode === "custom-dir") {
      copyDir(path.join(sourceDir, demoCfg.source_dir), demoOut);
    }
    injectRuntimeScript(path.join(demoOut, "index.html"), basePrefix, fixtureData);
  }

  // Restore canonical demo runtime after copying custom build output so shim fallbacks never clobber #faserf-demo-bar.
  fs.copyFileSync(RUNTIME_SRC, path.join(demoOut, "faserf-demo-runtime.js"));

  const rawRoutes = demoCfg.routes?.length ? demoCfg.routes : ["/demo/"];
  const normalizedRoutes = [];
  const seenRoutes = new Set();
  const demoIndex = path.join(demoOut, "index.html");
  for (const rawRoute of rawRoutes) {
    const relSub = extractDemoSubRoute(rawRoute, basePrefix);
    const normRoute = relSub ? `/demo/${relSub}/` : "/demo/";
    if (!seenRoutes.has(normRoute)) {
      seenRoutes.add(normRoute);
      normalizedRoutes.push(normRoute);
    }
    if (fs.existsSync(demoIndex) && mode !== "ha-panel") {
      if (!relSub || relSub.includes("..") || relSub.endsWith(".html")) continue;
      const routeDir = path.join(demoOut, relSub);
      fs.mkdirSync(routeDir, { recursive: true });
      const targetIndex = path.join(routeDir, "index.html");
      if (!fs.existsSync(targetIndex)) {
        fs.copyFileSync(demoIndex, targetIndex);
      }
    }
  }
  const routes = normalizedRoutes.length ? normalizedRoutes : ["/demo/"];

  const manifest = {
    mode,
    discovered_routes: routes,
    expected_api_endpoints: demoCfg.expected_api_endpoints || [],
    interactive_selectors: demoCfg.interactive_selectors || ["#faserf-demo-reset-btn", "#faserf-demo-api-btn"],
  };
  fs.writeFileSync(path.join(demoOut, "demo-manifest.json"), `${JSON.stringify(manifest, null, 2)}\n`, "utf-8");
  return {
    enabled: true,
    mode,
    routes,
    href: `${basePrefix}/demo/`.replace(/\/+/g, "/"),
    label: demoCfg.label || "Live Demo",
  };
}
