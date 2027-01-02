#!/usr/bin/env node
/**
 * FaserF Dynamic Web UI Preview Ingestion Engine.
 * Supports 4 adapters + custom build hook:
 *   1. ha-integration (Lit 3 <domain>-panel + createMockHass + auto-synthesized/shared fixture)
 *   2. ha-addon (React/Vite/static + multi-addon selector + demo-interceptor.js)
 *   3. jellyfin-plugin (HTML/JS config UI + mock-apiclient.js)
 *   4. web-app / custom (Vite/static or preview.build_command / tools/build_demo_pages.py)
 */

import fs from 'node:fs';
import path from 'node:path';
import { execSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import { parsePanelMeta, synthesizeHaDemoFixture } from './synthesize-ha-fixture.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const PREVIEW_ASSETS_DIR = path.resolve(__dirname, '../src/preview');
const JELLYFIN_UI_DIR = path.resolve(__dirname, '../../frontend-template/jellyfin-ui');

function readJsonSafe(filePath) {
  try {
    return JSON.parse(fs.readFileSync(filePath, 'utf-8'));
  } catch {
    return null;
  }
}

function copyDirRecursive(src, dest) {
  fs.mkdirSync(dest, { recursive: true });
  for (const entry of fs.readdirSync(src, { withFileTypes: true })) {
    if (entry.name === 'node_modules' || entry.name === '.git' || entry.name.endsWith('.map')) continue;
    const s = path.join(src, entry.name);
    const d = path.join(dest, entry.name);
    if (entry.isDirectory()) copyDirRecursive(s, d);
    else fs.copyFileSync(s, d);
  }
}

function findCanonicalFixture(sourceDir, explicitPath) {
  const candidates = [
    ...(explicitPath ? [explicitPath] : []),
    'tests/fixtures/demo-data.json',
    'frontend/fixtures/demo-data.json',
    'testdata/fixtures/demo-data.json',
  ];
  for (const rel of candidates) {
    const full = path.join(sourceDir, rel);
    if (fs.existsSync(full) && fs.statSync(full).isFile()) {
      return { path: full, rel: rel.replace(/\\/g, '/'), data: readJsonSafe(full) };
    }
  }
  return null;
}

function findHaComponentDir(sourceDir) {
  const cc = path.join(sourceDir, 'custom_components');
  if (!fs.existsSync(cc) || !fs.statSync(cc).isDirectory()) return null;
  for (const entry of fs.readdirSync(cc, { withFileTypes: true })) {
    if (entry.isDirectory() && fs.existsSync(path.join(cc, entry.name, 'manifest.json'))) {
      return { domain: entry.name, dir: path.join(cc, entry.name) };
    }
  }
  return null;
}

function findJellyfinConfigHtml(sourceDir) {
  for (const entry of fs.readdirSync(sourceDir, { withFileTypes: true })) {
    if (!entry.isDirectory() || entry.name.startsWith('.')) continue;
    const cfgDir = path.join(sourceDir, entry.name, 'Configuration');
    if (fs.existsSync(cfgDir) && fs.statSync(cfgDir).isDirectory()) {
      const htmlFile = fs.readdirSync(cfgDir).find((f) => f.toLowerCase().endsWith('.html'));
      if (htmlFile) return { configDir: cfgDir, htmlFile, pluginDir: path.join(sourceDir, entry.name) };
    }
  }
  return null;
}

function discoverAddonApps(sourceDir, configuredApps) {
  if (Array.isArray(configuredApps) && configuredApps.length > 0) {
    return configuredApps.map((a) => ({
      id: a.id,
      name: a.name,
      dir: path.join(sourceDir, a.dir),
      distDir: a.dist_dir ? path.join(sourceDir, a.dist_dir) : '',
      fixture: a.fixture || '',
    }));
  }
  const apps = [];
  for (const entry of fs.readdirSync(sourceDir, { withFileTypes: true })) {
    if (!entry.isDirectory() || entry.name.startsWith('.') || entry.name === 'node_modules' || entry.name === 'docs') continue;
    const sub = path.join(sourceDir, entry.name);
    for (const webSub of ['web', 'www', 'frontend']) {
      const candidate = path.join(sub, webSub);
      if (fs.existsSync(path.join(candidate, 'index.html')) || fs.existsSync(path.join(candidate, 'package.json'))) {
        apps.push({
          id: entry.name.toLowerCase().replace(/[^a-z0-9_-]+/g, '-'),
          name: entry.name,
          dir: candidate,
          distDir: fs.existsSync(path.join(candidate, 'dist', 'index.html')) ? path.join(candidate, 'dist') : '',
          fixture: '',
        });
        break;
      }
    }
  }
  return apps;
}

function bundleVendorFaserf(sourceDir, appOut) {
  const htmlPath = path.join(appOut, 'index.html');
  if (!fs.existsSync(htmlPath)) return;
  const vendorCandidates = [
    path.join(sourceDir, 'vendor', 'faserf'),
    path.join(sourceDir, 'frontend', 'src', 'vendor', 'faserf'),
    path.join(sourceDir, 'web', 'src', 'vendor', 'faserf'),
    path.join(sourceDir, 'admin', 'vendor', 'faserf'),
    path.join(sourceDir, 'admin', 'www', 'vendor', 'faserf'),
  ];
  const vendorOut = path.join(appOut, 'vendor', 'faserf');
  const foundVendor = vendorCandidates.find((p) => fs.existsSync(p) && fs.statSync(p).isDirectory());
  if (foundVendor) {
    copyDirRecursive(foundVendor, vendorOut);
  }
  const sharedTokensDir = path.resolve(__dirname, '../../frontend-template/shared-tokens');
  if (fs.existsSync(sharedTokensDir)) {
    fs.mkdirSync(vendorOut, { recursive: true });
    for (const cssFile of ['faserf-tokens.css', 'faserf-themes.css', 'faserf-base.css']) {
      const srcCss = path.join(sharedTokensDir, cssFile);
      const dstCss = path.join(vendorOut, cssFile);
      if (!fs.existsSync(dstCss) && fs.existsSync(srcCss)) {
        fs.copyFileSync(srcCss, dstCss);
      }
    }
    const srcFonts = path.join(sharedTokensDir, 'fonts');
    const dstFonts = path.join(vendorOut, 'fonts');
    if (fs.existsSync(srcFonts) && !fs.existsSync(dstFonts)) {
      copyDirRecursive(srcFonts, dstFonts);
    }
  }
  const html = fs.readFileSync(htmlPath, 'utf-8');
  if (html.includes('../vendor/')) {
    fs.writeFileSync(htmlPath, html.replaceAll('../vendor/', './vendor/'), 'utf-8');
  }
}

function injectInterceptorIntoHtml(htmlPath, interceptorRelSrc, fixtureRelUrl) {
  if (!fs.existsSync(htmlPath)) return;
  let html = fs.readFileSync(htmlPath, 'utf-8');
  if (html.includes('demo-interceptor.js')) return;
  const tag = `<script>window.__FASERF_DEMO_FIXTURE_URL__=${JSON.stringify(fixtureRelUrl)};</script><script src="${interceptorRelSrc}"></script>`;
  if (html.includes('<head>')) {
    html = html.replace('<head>', `<head>\n  ${tag}`);
  } else {
    html = `${tag}\n${html}`;
  }
  fs.writeFileSync(htmlPath, html, 'utf-8');
}

function tryViteBuild(appDir, outDir) {
  if (!fs.existsSync(path.join(appDir, 'package.json'))) return false;
  try {
    if (!fs.existsSync(path.join(appDir, 'node_modules'))) {
      execSync('npm ci --no-audit --no-fund', { cwd: appDir, stdio: 'pipe', timeout: 180000 });
    }
    execSync(`npx vite build --base ./ --outDir "${outDir}"`, {
      cwd: appDir,
      stdio: 'pipe',
      timeout: 180000,
      env: { ...process.env, VITE_DEMO_MODE: 'true' },
    });
    return fs.existsSync(path.join(outDir, 'index.html'));
  } catch {
    return false;
  }
}

export function detectPreviewAdapter(sourceDir, repoType, previewCfg = {}) {
  if (previewCfg.enabled === false) return 'none';
  if (previewCfg.adapter && previewCfg.adapter !== 'auto') return previewCfg.adapter;
  if (previewCfg.build_command) return 'custom';

  const haComp = findHaComponentDir(sourceDir);
  if (repoType === 'ha-integration' || haComp) {
    if (!haComp) return 'none';
    const meta = parsePanelMeta(haComp.dir, haComp.domain);
    const hasStatic = Boolean(meta.staticDir && fs.existsSync(path.join(meta.staticDir, meta.entry)));
    const hasFrontend = fs.existsSync(path.join(sourceDir, 'frontend', 'panel', 'src', 'index.ts'));
    return hasStatic || hasFrontend ? 'ha-integration' : 'none';
  }

  if (repoType === 'jellyfin-plugin' || findJellyfinConfigHtml(sourceDir)) {
    return findJellyfinConfigHtml(sourceDir) ? 'jellyfin-plugin' : 'none';
  }

  if (repoType === 'ha-addon') {
    const apps = discoverAddonApps(sourceDir, previewCfg.apps);
    return apps.length > 0 ? 'ha-addon' : 'none';
  }

  if (fs.existsSync(path.join(sourceDir, 'tools', 'build_demo_pages.py'))) {
    return 'custom';
  }
  for (const cand of ['frontend', 'web', 'admin/www']) {
    const full = path.join(sourceDir, cand);
    if (fs.existsSync(path.join(full, 'index.html')) || fs.existsSync(path.join(full, 'package.json'))) {
      return 'web-app';
    }
  }
  return 'none';
}

function buildPreviewMdx({ title, adapter, iframeSrc, fixtureSource, apps = [], scenarios = [] }) {
  const propsJson = {
    title,
    adapter,
    iframeSrc,
    fixtureSource,
    apps,
    scenarios,
  };
  return `---
title: Live UI Preview
description: Interactive Web UI preview for ${title} powered by shared test fixtures.
tableOfContents: false
---

import PreviewWorkbench from '../../components/PreviewWorkbench.astro';

Explore the live **${title}** Web UI directly in your browser using interactive mock data — the same canonical fixture schema shared by automated tests.

<PreviewWorkbench
  title={${JSON.stringify(propsJson.title)}}
  adapter={${JSON.stringify(propsJson.adapter)}}
  iframeSrc={${JSON.stringify(propsJson.iframeSrc)}}
  fixtureSource={${JSON.stringify(propsJson.fixtureSource)}}
  apps={${JSON.stringify(propsJson.apps)}}
  scenarios={${JSON.stringify(propsJson.scenarios)}}
/>
`;
}

/**
 * Ingest and prepare the interactive `/preview/` workbench for any supported FaserF repo.
 * Returns `{ enabled, adapter, slug, title }` or `{ enabled: false }` when skipped.
 */
export function ingestPreview({
  sourceDir,
  docsDest,
  publicDest,
  basePrefix,
  repoType,
  siteTitle,
  previewCfg = {},
}) {
  const adapter = detectPreviewAdapter(sourceDir, repoType, previewCfg);
  if (adapter === 'none') return { enabled: false, adapter: 'none' };

  const previewPub = path.join(publicDest, 'preview');
  fs.mkdirSync(previewPub, { recursive: true });
  const existingFix = findCanonicalFixture(sourceDir, previewCfg.fixture);
  const previewBaseUrl = `${basePrefix}/preview`.replace(/\/+/g, '/');

  if (adapter === 'ha-integration') {
    const haComp = findHaComponentDir(sourceDir);
    if (!haComp) return { enabled: false, adapter: 'none' };
    const panelMeta = parsePanelMeta(haComp.dir, haComp.domain);
    const fixture = synthesizeHaDemoFixture(sourceDir, existingFix?.data || null);
    const bundleDest = path.join(previewPub, 'bundle');
    fs.mkdirSync(bundleDest, { recursive: true });

    let bundleCopied = false;
    const shouldForceBuild = previewCfg.build === 'always';
    if (!shouldForceBuild && panelMeta.staticDir && fs.existsSync(path.join(panelMeta.staticDir, panelMeta.entry))) {
      copyDirRecursive(panelMeta.staticDir, bundleDest);
      bundleCopied = true;
    } else if (previewCfg.build !== 'never' && fs.existsSync(path.join(sourceDir, 'frontend', 'package.json'))) {
      try {
        const feDir = path.join(sourceDir, 'frontend');
        if (!fs.existsSync(path.join(feDir, 'node_modules'))) {
          execSync('npm ci --no-audit --no-fund', { cwd: feDir, stdio: 'pipe', timeout: 180000 });
        }
        execSync('npm run build', { cwd: feDir, stdio: 'pipe', timeout: 180000 });
        if (panelMeta.staticDir && fs.existsSync(path.join(panelMeta.staticDir, panelMeta.entry))) {
          copyDirRecursive(panelMeta.staticDir, bundleDest);
          bundleCopied = true;
        }
      } catch {
        bundleCopied = false;
      }
    }
    if (!bundleCopied) return { enabled: false, adapter: 'none' };

    const entryFile = previewCfg.entry || fixture.panel?.entry || panelMeta.entry;
    const elementTag = previewCfg.element || fixture.panel?.element || panelMeta.element;

    fs.copyFileSync(path.join(PREVIEW_ASSETS_DIR, 'ha-host.html'), path.join(previewPub, 'ha-host.html'));
    fs.copyFileSync(path.join(PREVIEW_ASSETS_DIR, 'ha-mock-runtime.js'), path.join(previewPub, 'ha-mock-runtime.js'));
    fs.writeFileSync(path.join(previewPub, 'demo-data.json'), JSON.stringify(fixture, null, 2), 'utf-8');
    fs.writeFileSync(
      path.join(previewPub, 'preview-meta.json'),
      JSON.stringify({ adapter, element: elementTag, entry: entryFile, bundleEntryUrl: `./bundle/${entryFile}` }, null, 2),
      'utf-8',
    );

    const scenarios = Object.entries(fixture.scenarios || {}).map(([id, s]) => ({
      id,
      label: s?.label || id,
    }));
    const mdx = buildPreviewMdx({
      title: previewCfg.title || siteTitle || fixture.integration_name,
      adapter,
      iframeSrc: `${previewBaseUrl}/ha-host.html`,
      fixtureSource: existingFix ? existingFix.rel : 'auto-synthesized',
      scenarios,
    });
    fs.writeFileSync(path.join(docsDest, 'preview.mdx'), mdx, 'utf-8');
    return { enabled: true, adapter, slug: 'preview', title: 'Live UI Preview' };
  }

  if (adapter === 'jellyfin-plugin') {
    const jf = findJellyfinConfigHtml(sourceDir);
    if (!jf) return { enabled: false, adapter: 'none' };
    const bundleDest = path.join(previewPub, 'bundle');
    copyDirRecursive(jf.configDir, bundleDest);
    fs.copyFileSync(path.join(PREVIEW_ASSETS_DIR, 'jellyfin-host.html'), path.join(previewPub, 'jellyfin-host.html'));
    if (fs.existsSync(path.join(JELLYFIN_UI_DIR, 'mock-apiclient.js'))) {
      fs.copyFileSync(path.join(JELLYFIN_UI_DIR, 'mock-apiclient.js'), path.join(previewPub, 'mock-apiclient.js'));
    }
    if (fs.existsSync(path.join(JELLYFIN_UI_DIR, 'jellyfin-ui.js'))) {
      fs.copyFileSync(path.join(JELLYFIN_UI_DIR, 'jellyfin-ui.js'), path.join(previewPub, 'jellyfin-ui.js'));
    }
    if (fs.existsSync(path.join(JELLYFIN_UI_DIR, 'faserf-jellyfin-ui.css'))) {
      fs.copyFileSync(path.join(JELLYFIN_UI_DIR, 'faserf-jellyfin-ui.css'), path.join(previewPub, 'faserf-jellyfin-ui.css'));
    }

    const fixture = existingFix?.data || {
      schema_version: 1,
      domain: path.basename(sourceDir).toLowerCase(),
      integration_name: siteTitle,
      plugin_config: { Enabled: true, EnableDebugLogging: false },
      http_routes: {},
    };
    fs.writeFileSync(path.join(previewPub, 'demo-data.json'), JSON.stringify(fixture, null, 2), 'utf-8');
    fs.writeFileSync(
      path.join(previewPub, 'preview-meta.json'),
      JSON.stringify({
        adapter,
        bundleEntryUrl: `./bundle/${jf.htmlFile}`,
        jellyfinCssUrl: './faserf-jellyfin-ui.css',
        jellyfinJsUrl: './jellyfin-ui.js',
      }, null, 2),
      'utf-8',
    );

    const mdx = buildPreviewMdx({
      title: previewCfg.title || siteTitle,
      adapter,
      iframeSrc: `${previewBaseUrl}/jellyfin-host.html`,
      fixtureSource: existingFix ? existingFix.rel : 'auto-synthesized',
    });
    fs.writeFileSync(path.join(docsDest, 'preview.mdx'), mdx, 'utf-8');
    return { enabled: true, adapter, slug: 'preview', title: 'Live UI Preview' };
  }

  if (adapter === 'ha-addon') {
    const rawApps = discoverAddonApps(sourceDir, previewCfg.apps);
    const readyApps = [];
    fs.copyFileSync(path.join(PREVIEW_ASSETS_DIR, 'demo-interceptor.js'), path.join(previewPub, 'demo-interceptor.js'));
    const defaultFixture = existingFix?.data || { schema_version: 1, domain: path.basename(sourceDir), http_routes: {} };
    fs.writeFileSync(path.join(previewPub, 'demo-data.json'), JSON.stringify(defaultFixture, null, 2), 'utf-8');

    for (const app of rawApps) {
      const appOut = path.join(previewPub, 'apps', app.id);
      let ok = false;
      if (app.distDir && fs.existsSync(path.join(app.distDir, 'index.html'))) {
        copyDirRecursive(app.distDir, appOut);
        ok = true;
      } else if (fs.existsSync(path.join(app.dir, 'index.html')) && !fs.existsSync(path.join(app.dir, 'vite.config.ts')) && !fs.existsSync(path.join(app.dir, 'vite.config.js'))) {
        copyDirRecursive(app.dir, appOut);
        ok = true;
      } else if (previewCfg.build !== 'never') {
        ok = tryViteBuild(app.dir, appOut);
      }
      if (ok && fs.existsSync(path.join(appOut, 'index.html'))) {
        injectInterceptorIntoHtml(path.join(appOut, 'index.html'), '../../demo-interceptor.js', '../../demo-data.json');
        readyApps.push({
          id: app.id,
          name: app.name,
          iframeSrc: `${previewBaseUrl}/apps/${app.id}/index.html`,
        });
      }
    }
    if (readyApps.length === 0) return { enabled: false, adapter: 'none' };

    const mdx = buildPreviewMdx({
      title: previewCfg.title || siteTitle,
      adapter,
      iframeSrc: readyApps[0].iframeSrc,
      fixtureSource: existingFix ? existingFix.rel : 'auto-synthesized',
      apps: readyApps,
    });
    fs.writeFileSync(path.join(docsDest, 'preview.mdx'), mdx, 'utf-8');
    return { enabled: true, adapter, slug: 'preview', title: 'Live UI Preview' };
  }

  // adapter === 'custom' || adapter === 'web-app'
  const appOut = path.join(previewPub, 'app');
  fs.mkdirSync(appOut, { recursive: true });
  fs.copyFileSync(path.join(PREVIEW_ASSETS_DIR, 'demo-interceptor.js'), path.join(previewPub, 'demo-interceptor.js'));
  const fixture = existingFix?.data || { schema_version: 1, domain: path.basename(sourceDir), http_routes: {} };
  fs.writeFileSync(path.join(previewPub, 'demo-data.json'), JSON.stringify(fixture, null, 2), 'utf-8');

  let built = false;
  if (previewCfg.build_command) {
    try {
      const cmd = previewCfg.build_command.replace(/\{out\}/g, appOut);
      execSync(cmd, { cwd: sourceDir, stdio: 'pipe', timeout: 240000 });
      if (previewCfg.dist_dir && fs.existsSync(path.join(sourceDir, previewCfg.dist_dir, 'index.html'))) {
        copyDirRecursive(path.join(sourceDir, previewCfg.dist_dir), appOut);
      }
      built = fs.existsSync(path.join(appOut, 'index.html'));
    } catch {
      built = false;
    }
  } else if (fs.existsSync(path.join(sourceDir, 'tools', 'build_demo_pages.py'))) {
    try {
      execSync(`python tools/build_demo_pages.py --out "${appOut}" --version demo`, {
        cwd: sourceDir,
        stdio: 'pipe',
        timeout: 180000,
      });
      built = fs.existsSync(path.join(appOut, 'index.html'));
    } catch {
      built = false;
    }
  } else {
    for (const cand of ['frontend', 'web', 'admin/www']) {
      const full = path.join(sourceDir, cand);
      if (!fs.existsSync(full)) continue;
      if (fs.existsSync(path.join(full, 'dist', 'index.html'))) {
        copyDirRecursive(path.join(full, 'dist'), appOut);
        built = true;
        break;
      }
      if (previewCfg.build !== 'never' && tryViteBuild(full, appOut)) {
        built = true;
        break;
      }
      if (fs.existsSync(path.join(full, 'index.html'))) {
        copyDirRecursive(full, appOut);
        built = true;
        break;
      }
    }
  }

  if (!built) return { enabled: false, adapter: 'none' };
  bundleVendorFaserf(sourceDir, appOut);
  injectInterceptorIntoHtml(path.join(appOut, 'index.html'), '../demo-interceptor.js', '../demo-data.json');

  const mdx = buildPreviewMdx({
    title: previewCfg.title || siteTitle,
    adapter,
    iframeSrc: `${previewBaseUrl}/app/index.html`,
    fixtureSource: existingFix ? existingFix.rel : (fs.existsSync(path.join(sourceDir, 'testdata', 'fixtures')) ? 'testdata/fixtures/' : 'auto-synthesized'),
  });
  fs.writeFileSync(path.join(docsDest, 'preview.mdx'), mdx, 'utf-8');
  return { enabled: true, adapter, slug: 'preview', title: 'Live UI Preview' };
}
