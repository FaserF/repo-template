#!/usr/bin/env node
/**
 * Build self-contained CSP-compliant ui/settings.html directly from @faserf/tokens v10 CSS.
 * Zero external URLs, zero hardcoded palette hex colors. Supports --check for CI drift gates.
 */
import fs from "node:fs";
import path from "node:path";
import { fileURLToPath } from "node:url";

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const pkgRoot = path.resolve(__dirname, "..");
const tokensDir = path.resolve(pkgRoot, "..", "..", "frontend-template", "shared-tokens");
const outPath = path.join(pkgRoot, "ui", "settings.html");
const checkOnly = process.argv.includes("--check");

function compactCss(raw) {
  return raw
    .replace(/@font-face\s*\{[^}]*\}/g, "")
    .replace(/\/\*[\s\S]*?\*\//g, "")
    .replace(/\r?\n\s*/g, " ")
    .replace(/\s{2,}/g, " ")
    .trim();
}

function stripExports(js) {
  return js.replace(/^\s*export\s+/gm, "").trim();
}

function buildHtml() {
  const tokenCss = ["faserf-tokens.css", "faserf-themes.css", "faserf-base.css"]
    .map((f) => compactCss(fs.readFileSync(path.join(tokensDir, f), "utf8")))
    .join(" ");

  const appCss = [
    "body{padding:14px;background:var(--faserf-bg);color:var(--faserf-text);font:var(--faserf-text-sm)/var(--faserf-leading-normal) var(--faserf-font-sans)}",
    "header{display:flex;align-items:center;justify-content:space-between;gap:10px;margin-bottom:12px}",
    "h1{font-size:var(--faserf-text-lg);margin:0;letter-spacing:-0.01em}",
    ".muted{color:var(--faserf-text-muted);font-size:var(--faserf-text-xs)}",
    ".accent-txt{color:var(--faserf-accent-text)}",
    ".pill{font-size:11px;padding:2px 8px;border-radius:var(--faserf-radius-full);border:1px solid var(--faserf-border);background:var(--faserf-surface-2);color:var(--faserf-text-muted)}",
    ".pill.ok{color:var(--faserf-ok);background:var(--faserf-ok-soft);border-color:var(--faserf-ok)}",
    ".pill.warn{color:var(--faserf-warn);background:var(--faserf-warn-soft);border-color:var(--faserf-warn)}",
    ".pill.info{color:var(--faserf-info);background:var(--faserf-info-soft);border-color:var(--faserf-info)}",
    "nav{display:flex;gap:6px;flex-wrap:wrap;margin-bottom:12px}",
    "nav button{padding:6px 10px;border-radius:var(--faserf-radius-sm);border:1px solid var(--faserf-glass-border);background:var(--faserf-glass-surface-1);color:var(--faserf-text);cursor:pointer;font-size:12px}",
    "nav button.active{background:var(--faserf-accent);border-color:var(--faserf-accent);color:var(--faserf-on-accent);font-weight:600}",
    ".kpi-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(130px,1fr));gap:8px;margin-bottom:10px}",
    ".kpi{border-radius:var(--faserf-radius-md);padding:10px;display:flex;flex-direction:column;gap:2px}",
    ".kpi strong{font-size:var(--faserf-text-base)}",
    ".card{border-radius:var(--faserf-radius-md);padding:12px;margin-bottom:10px}",
    ".row{display:flex;align-items:center;justify-content:space-between;gap:10px;padding:6px 0;border-bottom:1px solid var(--faserf-border)}",
    ".row:last-child{border-bottom:0}",
    "input,select,textarea{background:var(--faserf-surface-2);color:var(--faserf-text);border:1px solid var(--faserf-border);border-radius:var(--faserf-radius-xs);padding:5px 8px;font-size:12px}",
    "textarea{width:100%;resize:vertical}",
    ".actions{display:flex;gap:6px;flex-wrap:wrap;margin-top:8px}",
    ".actions-inline{display:flex;gap:6px;align-items:center}",
    "button.primary{background:var(--faserf-accent);color:var(--faserf-on-accent);border:0;padding:6px 12px;border-radius:var(--faserf-radius-xs);cursor:pointer;font-size:12px;font-weight:600}",
    "button.ghost{background:transparent;color:var(--faserf-text);border:1px solid var(--faserf-border-strong);padding:4px 9px;border-radius:var(--faserf-radius-xs);cursor:pointer;font-size:12px}",
    ".skills-grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(200px,1fr));gap:6px}",
    ".skill-item{display:flex;align-items:center;justify-content:space-between;padding:6px 8px;border-radius:var(--faserf-radius-xs);font-size:12px}",
    ".code-box{background:var(--faserf-surface-2);border:1px solid var(--faserf-border);border-radius:var(--faserf-radius-xs);padding:8px;overflow:auto;font:11px/1.4 var(--faserf-font-mono);margin:6px 0 0}",
    "#toast{position:fixed;bottom:12px;right:12px;background:var(--faserf-accent);color:var(--faserf-on-accent);padding:6px 12px;border-radius:var(--faserf-radius-sm);font-size:12px;opacity:0;pointer-events:none;transition:opacity var(--faserf-duration-fast) var(--faserf-ease-standard)}",
    "#toast.err{background:var(--faserf-err);color:var(--faserf-on-err)}",
    "#toast.show{opacity:1}",
    ".hdr-pills{display:flex;gap:6px;flex-wrap:wrap;justify-content:flex-end}",
    ".hdr-pills .pill{cursor:pointer}",
    ".loader-card{display:flex;flex-direction:column;align-items:center;justify-content:center;gap:10px;padding:28px 18px;text-align:center}",
    ".loader-ring{width:38px;height:38px;border-radius:50%;border:3px solid var(--faserf-border);border-top-color:var(--faserf-accent);border-right-color:var(--faserf-info);animation:fs-spin .85s linear infinite;display:grid;place-items:center}",
    ".loader-mark{width:18px;height:18px;color:var(--faserf-accent)}",
    ".skel-grid{display:grid;grid-template-columns:repeat(auto-fit,minmax(120px,1fr));gap:8px;width:100%;max-width:620px;margin-top:8px}",
    ".skel{height:48px;border-radius:var(--faserf-radius-md);background:var(--faserf-surface-2);border:1px solid var(--faserf-border);animation:fs-pulse 1.3s ease-in-out infinite}",
    ".skel:nth-child(2){animation-delay:.12s}.skel:nth-child(3){animation-delay:.24s}.skel:nth-child(4){animation-delay:.36s}",
    "@keyframes fs-spin{to{transform:rotate(360deg)}}",
    "@keyframes fs-pulse{0%,100%{opacity:.55}50%{opacity:.95}}",
  ].join("");

  const bridgeJs = stripExports(fs.readFileSync(path.join(__dirname, "mcp-app-bridge.mjs"), "utf8"));
  const appJs = stripExports(fs.readFileSync(path.join(__dirname, "suite-ui-app.mjs"), "utf8"));

  return [
    "<!DOCTYPE html>",
    '<html lang="en" data-faserf-theme="dark">',
    "<head>",
    '<meta charset="utf-8" />',
    '<meta name="viewport" content="width=device-width, initial-scale=1" />',
    "<title>FaserF AGY Suite Settings</title>",
    "<!-- Generated by scripts/build-suite-ui.mjs from @faserf/tokens v10 — DO NOT EDIT DIRECTLY -->",
    `<style>${tokenCss} ${appCss}</style>`,
    "</head>",
    "<body>",
    "<header>",
    '  <div><h1>FaserF AGY Suite</h1><div class="muted">Unified settings, /fswarm, auth, optimizer, skills, SSH &amp; @faserf/tokens v10</div></div>',
    '  <div class="hdr-pills"><span id="opt-badge" class="pill">Opt: OFF</span><span id="fleet-badge" class="pill">Fleet: 0</span><span id="relay-badge" class="pill ok">Fallback: Standby</span></div>',
    "</header>",
    '<nav id="tabs">',
    '  <button data-tab="overview" class="active">Overview</button>',
    '  <button data-tab="swarm">Swarm &amp; Fleet</button>',
    '  <button data-tab="auth">Services &amp; Auth</button>',
    '  <button data-tab="relay">Optimizer &amp; Fallback</button>',
    '  <button data-tab="logs">Logs &amp; Issues</button>',
    '  <button data-tab="skills">Skills</button>',
    '  <button data-tab="ssh">SSH &amp; Transport</button>',
    '  <button data-tab="theme">Theme</button>',
    "</nav>",
    '<main id="content"><div class="card faserf-glass-refractive loader-card" role="status" aria-live="polite"><div class="loader-ring"><svg class="loader-mark" viewBox="0 0 24 24" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round"><polygon points="12 2 21 7 21 17 12 22 3 17 3 7 12 2"/><path d="M12 8v8M8 12h8"/></svg></div><div><strong>Loading FaserF AGY Suite&hellip;</strong><div class="muted">Synchronizing modules, /fswarm fleet nodes, OIDC &amp; skills</div></div><div class="skel-grid" aria-hidden="true"><div class="skel"></div><div class="skel"></div><div class="skel"></div><div class="skel"></div></div></div></main>',
    '<div id="toast"></div>',
    "<script>",
    bridgeJs,
    appJs,
    "bootSuiteApp(createMcpAppBridge);",
    "</script>",
    "</body>",
    "</html>",
    "",
  ].join("\n");
}

const html = buildHtml();
if (checkOnly) {
  const existing = fs.existsSync(outPath) ? fs.readFileSync(outPath, "utf8") : "";
  if (existing !== html) {
    console.error("Drift detected in ui/settings.html — run: node packages/faserf-agy-suite/scripts/build-suite-ui.mjs");
    process.exit(1);
  }
  console.log("ui/settings.html is up to date.");
} else {
  fs.mkdirSync(path.dirname(outPath), { recursive: true });
  fs.writeFileSync(outPath, html, "utf8");
  console.log(`Generated ${outPath} (${Buffer.byteLength(html, "utf8")} bytes, ${html.split("\n").length} lines)`);
}
