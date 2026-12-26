import { execSync } from "node:child_process";
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const RUNTIME_SRC = path.resolve(__dirname, "../src/demo/faserf-demo-runtime.js");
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

function injectRuntimeScript(htmlPath, basePrefix, fixtureJson) {
  if (!fs.existsSync(htmlPath)) return;
  let html = fs.readFileSync(htmlPath, "utf-8");
  if (html.includes("faserf-demo-runtime.js")) return;
  const runtimeUrl = `${basePrefix}/demo/faserf-demo-runtime.js`.replace(/\/+/g, "/");
  const snippet = `<script>window.__FASERF_DEMO_CONFIG__=${JSON.stringify({
    backUrl: `${basePrefix}/`.replace(/\/+/g, "/"),
    fixtures: fixtureJson?.fixtures || {},
    initialState: fixtureJson?.initialState || {},
    scenarios: fixtureJson?.scenarios || ["demo_admin"],
  })};</script><script src="${runtimeUrl}"></script>`;
  html = html.includes("</head>") ? html.replace("</head>", `${snippet}</head>`) : `${snippet}${html}`;
  fs.writeFileSync(htmlPath, html, "utf-8");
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

  if (demoCfg.build_cmd && demoCfg.source_dir) {
    const workDir = path.join(sourceDir, demoCfg.source_dir);
    if (fs.existsSync(workDir)) execSync(demoCfg.build_cmd, { cwd: workDir, stdio: "inherit" });
  }

  const mode = demoCfg.mode || "custom-dir";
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
