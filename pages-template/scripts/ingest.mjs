#!/usr/bin/env node
/**
 * FaserF Pages Ingestion Engine (v5.0.0)
 * Resolves config cascade, validates .pages.yml, preprocesses MkDocs/GitHub Markdown,
 * builds structured splash or docs fallback index.mdx, generates PWA assets,
 * and writes generated-config.json for Astro Starlight.
 */

import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import yaml from 'js-yaml';
import Ajv from 'ajv';
import picomatch from 'picomatch';
import {
  preprocessMkdocs,
  resolveEco,
  shortenSidebarLabel,
} from '../src/plugins/mkdocs-preprocess.mjs';
import { generateDocsPwaAssets } from './generate-pwa.mjs';
import { generateDynamicChangelogFile } from './fetch-changelog.mjs';
import { ingestPreview } from './ingest-preview.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCHEMA_PATH = path.resolve(__dirname, '../schema/pages.schema.json');
const DEFAULT_META_PATH = path.resolve(__dirname, '../../frontend-template/shared-tokens/faserf-meta.json');

const DEFAULT_META = {
  profileUrl: 'https://github.com/FaserF',
  sponsorUrl: 'https://fabiseitz.de/sponsor.html',
  attributionUrl: 'https://github.com/FaserF/repo-template',
  attributionLabel: 'FaserF/repo-template',
  aiNotice:
    'AI Transparency: Artificial intelligence assists in developing, reviewing, and maintaining FaserF open-source repositories under human oversight.',
};

function parseArgs(argv) {
  const args = {
    source: '.',
    out: path.resolve(__dirname, '..'),
    configPath: '.pages.yml',
    repoType: process.env.INPUT_REPO_TYPE || '',
    eco: process.env.INPUT_ECO || '',
    siteTitle: process.env.INPUT_SITE_TITLE || '',
    accentColor: process.env.INPUT_ACCENT_COLOR || '',
    docsDir: process.env.INPUT_DOCS_DIR || '',
    customDomain: process.env.INPUT_CUSTOM_DOMAIN || '',
    githubRepository: process.env.GITHUB_REPOSITORY || '',
    branch: process.env.INPUT_BRANCH || '',
  };
  for (let i = 0; i < argv.length; i += 1) {
    const k = argv[i];
    const v = argv[i + 1];
    if (k === '--source' && v) { args.source = v; i += 1; }
    else if (k === '--out' && v) { args.out = v; i += 1; }
    else if (k === '--config-path' && v) { args.configPath = v; i += 1; }
    else if (k === '--repo-type' && v) { args.repoType = v; i += 1; }
    else if (k === '--eco' && v) { args.eco = v; i += 1; }
    else if (k === '--site-title' && v) { args.siteTitle = v; i += 1; }
    else if (k === '--accent-color' && v) { args.accentColor = v; i += 1; }
    else if (k === '--docs-dir' && v) { args.docsDir = v; i += 1; }
    else if (k === '--custom-domain' && v) { args.customDomain = v; i += 1; }
    else if (k === '--github-repository' && v) { args.githubRepository = v; i += 1; }
    else if (k === '--branch' && v) { args.branch = v; i += 1; }
  }
  return args;
}

function readJsonSafe(filePath) {
  try {
    return JSON.parse(fs.readFileSync(filePath, 'utf-8'));
  } catch {
    return null;
  }
}

function readYamlSafe(filePath) {
  try {
    const data = yaml.load(fs.readFileSync(filePath, 'utf-8').replace(/\uFEFF/g, ''));
    return data && typeof data === 'object' ? data : null;
  } catch {
    return null;
  }
}

function parsePyproject(filePath) {
  if (!fs.existsSync(filePath)) return null;
  const text = fs.readFileSync(filePath, 'utf-8');
  const secMatch = text.match(/\[project\]([\s\S]*?)(?:\n\[|$)/);
  if (!secMatch) return {};
  const sec = secMatch[1];
  const getStr = (key) => {
    const m = sec.match(new RegExp(`^\\s*${key}\\s*=\\s*["']([^"']+)["']`, 'm'));
    return m ? m[1].trim() : '';
  };
  return { name: getStr('name'), version: getStr('version'), description: getStr('description') };
}

function parsePubspec(filePath) {
  const data = readYamlSafe(filePath);
  if (!data) return null;
  return {
    name: data.name ? String(data.name) : '',
    description: data.description ? String(data.description) : '',
    version: data.version ? String(data.version).split('+')[0] : '',
  };
}

function parseReadmeIntro(readmePath) {
  if (!fs.existsSync(readmePath)) return { title: '', description: '' };
  const lines = fs.readFileSync(readmePath, 'utf-8').replace(/\r\n/g, '\n').split('\n');
  let title = '';
  let description = '';
  for (const line of lines) {
    const t = line.trim();
    if (!title && /^#\s+/.test(t)) {
      title = t.replace(/^#\s+/, '').replace(/<[^>]+>/g, '').trim();
      continue;
    }
    if (
      title && !description && t &&
      !t.startsWith('#') && !t.startsWith('![') && !t.startsWith('[![') &&
      !t.startsWith('<') && !t.startsWith('>') && !t.startsWith('|') &&
      !/^[-*_]{3,}$/.test(t) && !t.startsWith('-') && !t.startsWith('*')
    ) {
      const cleaned = t.replace(/\[([^\]]+)\]\([^)]+\)/g, '$1').replace(/[*_`]/g, '').trim();
      if (cleaned && !/^[|\s:-]+$/.test(cleaned)) description = cleaned;
    }
  }
  return { title, description };
}

function findManifest(sourceDir) {
  const cc = path.join(sourceDir, 'custom_components');
  if (!fs.existsSync(cc) || !fs.statSync(cc).isDirectory()) return null;
  for (const entry of fs.readdirSync(cc, { withFileTypes: true })) {
    if (entry.isDirectory()) {
      const mf = path.join(cc, entry.name, 'manifest.json');
      if (fs.existsSync(mf)) return { domain: entry.name, data: readJsonSafe(mf) || {} };
    }
  }
  return null;
}

function detectRealImageExt(filePath) {
  try {
    const buf = fs.readFileSync(filePath);
    if (buf.length >= 8 && buf[0] === 0x89 && buf[1] === 0x50 && buf[2] === 0x4e && buf[3] === 0x47) return '.png';
    if (buf.length >= 3 && buf[0] === 0xff && buf[1] === 0xd8 && buf[2] === 0xff) return '.jpg';
    if (buf.length >= 12 && buf.subarray(0, 4).toString('ascii') === 'RIFF' && buf.subarray(8, 12).toString('ascii') === 'WEBP') return '.webp';
    const head = buf.subarray(0, 256).toString('utf-8').trimStart();
    if (head.startsWith('<svg') || head.startsWith('<?xml')) return '.svg';
    return null;
  } catch {
    return null;
  }
}

function detectRepoContext(sourceDir, githubRepo) {
  const [ghOwner = 'FaserF', ghName = path.basename(path.resolve(sourceDir))] =
    githubRepo ? githubRepo.split('/') : ['FaserF', path.basename(path.resolve(sourceDir))];

  const manifest = findManifest(sourceDir);
  const hacsJson = fs.existsSync(path.join(sourceDir, 'hacs.json')) ? readJsonSafe(path.join(sourceDir, 'hacs.json')) : null;
  const addonConfig =
    readYamlSafe(path.join(sourceDir, 'config.yaml')) ||
    readJsonSafe(path.join(sourceDir, 'config.json')) ||
    readYamlSafe(path.join(sourceDir, 'repository.yaml')) ||
    readJsonSafe(path.join(sourceDir, 'repository.json'));
  const pyproject = parsePyproject(path.join(sourceDir, 'pyproject.toml'));
  const pkgJson = fs.existsSync(path.join(sourceDir, 'package.json')) ? readJsonSafe(path.join(sourceDir, 'package.json')) : null;
  const pubspec = fs.existsSync(path.join(sourceDir, 'pubspec.yaml')) ? parsePubspec(path.join(sourceDir, 'pubspec.yaml')) : null;
  const readmeIntro = parseReadmeIntro(path.join(sourceDir, 'README.md'));
  const versionFile = fs.existsSync(path.join(sourceDir, 'VERSION'))
    ? fs.readFileSync(path.join(sourceDir, 'VERSION'), 'utf-8').trim()
    : '';

  let latestStableTag = '';
  try {
    const out = execFileSync('git', ['-C', sourceDir, 'tag', '--sort=-v:refname'], {
      encoding: 'utf-8',
      stdio: ['ignore', 'pipe', 'ignore'],
    });
    const tags = out.split(/\r?\n/).map((t) => t.trim()).filter(Boolean);
    latestStableTag = tags.find((t) => /^v?\d+\.\d+\.\d+$/.test(t)) || '';
  } catch {
    /* ignore if not a git repo */
  }

  let detectedType = 'generic';
  if (manifest || hacsJson) detectedType = 'ha-integration';
  else if (addonConfig) detectedType = 'ha-addon';
  else if (pyproject) detectedType = 'python';
  else if (pubspec) detectedType = 'flutter';

  const logoCandidates = [
    'icon.png',
    'logo.png',
    'docs/assets/icon.png',
    'docs/assets/logo.png',
    'docs/images/logo.png',
    ...(manifest?.domain
      ? [
          `custom_components/${manifest.domain}/brand/icon.png`,
          `custom_components/${manifest.domain}/brand/logo.png`,
          `custom_components/${manifest.domain}/icon.png`,
          `custom_components/${manifest.domain}/logo.png`,
        ]
      : []),
    'images/icon.png',
    'docs/favicon.svg',
  ];
  let detectedLogo = '';
  for (const cand of logoCandidates) {
    if (fs.existsSync(path.join(sourceDir, cand))) {
      detectedLogo = cand;
      break;
    }
  }

  let title = readmeIntro.title || ghName;
  let description = readmeIntro.description || `${title} documentation`;
  let version = versionFile || pkgJson?.version || pubspec?.version || '';

  if (detectedType === 'ha-integration') {
    const m = manifest?.data || {};
    title = m.name || hacsJson?.name || title;
    version = m.version || version;
  } else if (detectedType === 'ha-addon') {
    title = addonConfig?.name || title;
    description = addonConfig?.description || description;
    version = addonConfig?.version ? String(addonConfig.version) : version;
  } else if (detectedType === 'python') {
    title = pyproject?.name || title;
    description = pyproject?.description || description;
    version = pyproject?.version || version;
  } else if (detectedType === 'flutter' && pubspec) {
    description = pubspec.description || description;
  }

  if (latestStableTag && (!version || /(dev|alpha|beta|rc|nightly)/i.test(version))) {
    version = latestStableTag.replace(/^v/i, '');
  }

  return {
    owner: ghOwner,
    repo: ghName,
    repoUrl: `https://github.com/${ghOwner}/${ghName}`,
    detectedType,
    title,
    description,
    version,
    detectedLogo,
  };
}

function loadAndValidatePagesYml(sourceDir, configRelPath) {
  const fullPath = path.join(sourceDir, configRelPath);
  if (!fs.existsSync(fullPath)) return {};

  let parsed;
  try {
    const rawYml = fs.readFileSync(fullPath, 'utf-8').replace(/\uFEFF/g, '');
    parsed = yaml.load(rawYml);
  } catch (err) {
    console.error(`[ingest] Invalid YAML syntax in ${configRelPath}: ${err.message}`);
    process.exit(1);
  }
  if (parsed == null) return {};
  if (typeof parsed !== 'object' || Array.isArray(parsed)) {
    console.error(`[ingest] ${configRelPath} must be a YAML mapping/object.`);
    process.exit(1);
  }

  const schema = JSON.parse(fs.readFileSync(SCHEMA_PATH, 'utf-8'));
  const ajv = new Ajv({ allErrors: true, useDefaults: false });
  const validate = ajv.compile(schema);
  if (!validate(parsed)) {
    console.error(`[ingest] Validation failed for ${configRelPath}:`);
    for (const err of validate.errors || []) {
      const detail = err.params ? ` (${JSON.stringify(err.params)})` : '';
      console.error(`  - ${err.instancePath || '/'}: ${err.message}${detail}`);
    }
    process.exit(1);
  }
  return parsed;
}

function splitFrontmatter(markdown) {
  const norm = markdown.replace(/\r\n/g, '\n');
  if (!norm.startsWith('---\n')) return { data: {}, body: norm };
  const end = norm.indexOf('\n---\n', 4);
  if (end === -1) return { data: {}, body: norm };
  try {
    const data = yaml.load(norm.slice(4, end)) || {};
    return { data: typeof data === 'object' ? data : {}, body: norm.slice(end + 5) };
  } catch {
    return { data: {}, body: norm };
  }
}

function titleFromContent(filePath, fmData, body) {
  if (fmData.title) return String(fmData.title);
  const h1 = body.match(/^#\s+(.+)$/m);
  if (h1) {
    return h1[1]
      .replace(/:(?:fontawesome-(?:solid|regular|brands)|material|octicons)-[a-z0-9-]+:\s*/gi, '')
      .replace(/[*_`]/g, '')
      .replace(/\{:?[^}\n]+\}/g, '')
      .trim();
  }
  const base = path.basename(filePath, path.extname(filePath));
  if (base.toLowerCase() === 'index') return 'Home';
  return base.replace(/[-_]+/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());
}

function normalizeMarkdownFile(srcPath, destPath, opts) {
  const raw = fs.readFileSync(srcPath, 'utf-8').replace(/^\uFEFF/, '');
  const { data, body: rawBody } = splitFrontmatter(raw);
  const resolvedTitle = opts.overrideTitle || titleFromContent(srcPath, data, rawBody);

  const body = preprocessMkdocs(rawBody, {
    currentRelDir: opts.currentRelDir,
    basePrefix: opts.basePrefix,
    repoUrl: opts.repoUrl,
    branch: opts.branch,
    docsDir: opts.docsDir,
    enableAlerts: opts.enableAlerts,
    frontmatterTitle: resolvedTitle,
    stripDuplicateH1: true,
  });

  const navOrder = typeof data.nav_order === 'number' ? data.nav_order : Number(data.nav_order);
  const cleanData = { ...data };
  for (const jekyllKey of ['layout', 'nav_order', 'permalink', 'mermaid', 'has_children', 'parent', 'grand_parent']) {
    delete cleanData[jekyllKey];
  }

  const sidebar = cleanData.sidebar && typeof cleanData.sidebar === 'object' ? { ...cleanData.sidebar } : {};
  if (!sidebar.label && resolvedTitle.length > 40) {
    sidebar.label = shortenSidebarLabel(resolvedTitle, 40);
  }

  const fm = {
    ...cleanData,
    title: resolvedTitle,
    ...(Object.keys(sidebar).length > 0 ? { sidebar } : {}),
  };
  const yamlStr = yaml.dump(fm, { lineWidth: 120 }).trim();
  fs.mkdirSync(path.dirname(destPath), { recursive: true });
  fs.writeFileSync(destPath, `---\n${yamlStr}\n---\n\n${body.trimStart()}`, 'utf-8');
  return { navOrder: Number.isFinite(navOrder) ? navOrder : null, title: resolvedTitle };
}

function escapeMdxAttr(str) {
  return String(str || '').replace(/"/g, '&quot;');
}

function validateCtaLink(href, validSlugs, basePrefix, label) {
  const trimmed = String(href || '').trim();
  if (!trimmed || /^(?:https?:|mailto:|#)/i.test(trimmed)) return;
  let rel = trimmed.split('#')[0].split('?')[0];
  if (basePrefix && rel.startsWith(`${basePrefix}/`)) rel = rel.slice(basePrefix.length + 1);
  else if (rel.startsWith('/')) rel = rel.slice(1);
  const slug = rel.replace(/^\/+|\/+$/g, '').replace(/\.(mdx?|html)$/i, '').toLowerCase();
  if (slug && slug !== 'index' && !validSlugs.has(slug)) {
    throw new Error(`[ingest] Broken CTA target "${href}" (${label}). Valid slugs: ${[...validSlugs].join(', ') || '(none)'}`);
  }
}

function buildSplashIndex({ title, tagline, badges, actions, features, quickLinks, hasLogo, logoSrc }) {
  const fm = {
    title,
    description: tagline,
    template: 'splash',
    hero: {
      title,
      tagline,
      ...(hasLogo ? { image: { file: logoSrc } } : {}),
      actions: actions.map((a) => ({
        text: a.text,
        link: a.link,
        variant: a.variant || 'secondary',
        ...(a.icon ? { icon: a.icon } : {}),
        ...(a.external ? { attrs: { target: '_blank', rel: 'noopener noreferrer' } } : {}),
      })),
    },
  };

  const parts = [];
  if (badges.length > 0) {
    parts.push(
      `<div class="faserf-badge-row">\n${badges
        .map((b) => {
          const inner = `<span class="faserf-badge-label">${b.label}</span><span>${b.value}</span>`;
          return b.href
            ? `  <a class="faserf-badge" href="${escapeMdxAttr(b.href)}" target="_blank" rel="noopener noreferrer">${inner}</a>`
            : `  <span class="faserf-badge">${inner}</span>`;
        })
        .join('\n')}\n</div>`
    );
  }

  if (features.length > 0) {
    parts.push(
      `<CardGrid stagger>\n${features
        .map((f) => {
          const bodyHtml = f.link
            ? `${f.body}\n\n    <a class="faserf-md-button" href="${escapeMdxAttr(f.link)}">Learn more</a>`
            : f.body;
          const iconAttr = f.icon ? ` icon="${escapeMdxAttr(f.icon)}"` : '';
          return `  <Card title="${escapeMdxAttr(f.title)}"${iconAttr}>\n    ${bodyHtml}\n  </Card>`;
        })
        .join('\n')}\n</CardGrid>`
    );
  }

  if (quickLinks.length > 0) {
    parts.push(
      `<div class="faserf-quick-links">\n${quickLinks
        .map((q) => `  <a class="faserf-md-button" href="${escapeMdxAttr(q.href)}">${q.label}</a>`)
        .join('\n')}\n</div>`
    );
  }

  const imports = features.length > 0 ? "import { Card, CardGrid } from '@astrojs/starlight/components';\n\n" : '';
  return `---\n${yaml.dump(fm, { lineWidth: 120 }).trim()}\n---\n\n${imports}${parts.join('\n\n')}\n`;
}

function buildDocsFallbackIndex({ title, description, pages, basePrefix, repoUrl }) {
  const fm = { title, description };
  const list = pages
    .map((p) => `- [${p.title}](${basePrefix}/${p.slug}/)`.replace(/\/+/g, '/'))
    .join('\n');
  const body = list
    ? `${description}\n\n## Documentation\n\n${list}\n`
    : `${description}\n\nSee the [GitHub repository](${repoUrl}) for source code and details.\n`;
  return `---\n${yaml.dump(fm, { lineWidth: 120 }).trim()}\n---\n\n${body}`;
}

function computeSidebar(docsDest, sidebarOrder, navOrderMap = new Map()) {
  const entries = fs.readdirSync(docsDest, { withFileTypes: true });
  const topMap = new Map();

  for (const entry of entries) {
    if (entry.name.startsWith('.') || entry.name.startsWith('_')) continue;
    if (entry.isDirectory()) {
      const slug = entry.name.toLowerCase();
      if (slug === 'assets') continue;
      topMap.set(slug, {
        label: shortenSidebarLabel(entry.name.replace(/[-_]+/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase()), 40),
        items: [{ autogenerate: { directory: entry.name } }],
      });
    } else if (/\.mdx?$/i.test(entry.name)) {
      const slug = entry.name.replace(/\.mdx?$/i, '').toLowerCase();
      if (slug === 'index') continue;
      topMap.set(slug, { slug });
    }
  }

  const ordered = [];
  const used = new Set();
  for (const key of sidebarOrder || []) {
    const norm = String(key).toLowerCase().replace(/^\/+|\/+$/g, '');
    if (topMap.has(norm) && !used.has(norm)) {
      ordered.push(topMap.get(norm));
      used.add(norm);
    }
  }

  const tailKeys = ['changelog', 'security'];
  const rest = [...topMap.keys()]
    .filter((k) => !used.has(k) && !tailKeys.includes(k))
    .sort((a, b) => {
      const na = navOrderMap.get(a);
      const nb = navOrderMap.get(b);
      if (na != null && nb != null && na !== nb) return na - nb;
      if (na != null && nb == null) return -1;
      if (na == null && nb != null) return 1;
      return a.localeCompare(b);
    });
  for (const k of rest) ordered.push(topMap.get(k));
  for (const tk of tailKeys) {
    if (topMap.has(tk) && !used.has(tk)) ordered.push(topMap.get(tk));
  }
  return ordered;
}

async function main() {
  const args = parseArgs(process.argv.slice(2));
  const sourceDir = path.resolve(args.source);
  const outDir = path.resolve(args.out);

  const ctx = detectRepoContext(sourceDir, args.githubRepository);
  const yml = loadAndValidatePagesYml(sourceDir, args.configPath);

  const resolvedType = args.repoType || (yml.type && yml.type !== 'auto' ? yml.type : '') || ctx.detectedType;
  const resolvedEco = resolveEco({ eco: args.eco || yml.eco, repo: ctx.repo, repoType: resolvedType });
  const resolvedBranch = args.branch || yml.branch || 'main';
  const resolvedTitle = args.siteTitle || yml.site?.title || ctx.title;
  const resolvedDescription = yml.site?.description || ctx.description;
  const resolvedCustomDomain = args.customDomain || yml.site?.custom_domain || '';
  const resolvedDocsDir = args.docsDir || yml.content?.docs_dir || 'docs';
  const resolvedMode = yml.theme?.default_mode || 'auto';
  const resolvedLogoRel = yml.hero?.image || yml.site?.logo || ctx.detectedLogo;

  const featureFlagsObj = yml.features && !Array.isArray(yml.features) ? yml.features : {};
  const splashFeatures = Array.isArray(yml.features) ? yml.features : [];
  const quickLinks = Array.isArray(yml.quick_links) ? yml.quick_links : [];
  const featuresCfg = {
    search: featureFlagsObj.search ?? true,
    edit_link: featureFlagsObj.edit_link ?? true,
    last_updated: featureFlagsObj.last_updated ?? true,
    github_alerts: featureFlagsObj.github_alerts ?? true,
    mermaid: featureFlagsObj.mermaid ?? false,
  };
  const includeRoot = {
    changelog: yml.content?.include_root_files?.changelog ?? true,
    security: yml.content?.include_root_files?.security ?? true,
  };

  let siteUrl;
  let basePath;
  const isUserSite = ctx.repo.toLowerCase() === `${ctx.owner.toLowerCase()}.github.io`;
  if (resolvedCustomDomain) {
    siteUrl = `https://${resolvedCustomDomain}`;
    basePath = '/';
  } else if (isUserSite) {
    siteUrl = `https://${ctx.owner.toLowerCase()}.github.io`;
    basePath = '/';
  } else {
    siteUrl = `https://${ctx.owner.toLowerCase()}.github.io`;
    basePath = `/${ctx.repo}`;
  }
  const basePrefix = basePath === '/' ? '' : basePath;

  const docsDest = path.join(outDir, 'src', 'content', 'docs');
  const assetsDest = path.join(outDir, 'src', 'assets');
  const publicDest = path.join(outDir, 'public');
  fs.rmSync(docsDest, { recursive: true, force: true });
  fs.rmSync(publicDest, { recursive: true, force: true });
  for (const f of fs.existsSync(assetsDest) ? fs.readdirSync(assetsDest) : []) {
    if (f.startsWith('logo.')) fs.rmSync(path.join(assetsDest, f), { force: true });
  }
  fs.mkdirSync(docsDest, { recursive: true });
  fs.mkdirSync(assetsDest, { recursive: true });
  fs.mkdirSync(publicDest, { recursive: true });

  if (resolvedCustomDomain) {
    fs.writeFileSync(path.join(publicDest, 'CNAME'), `${resolvedCustomDomain}\n`, 'utf-8');
  }

  let logoAstroPath = null;
  let logoRelFromContent = null;
  let faviconPath = null;
  if (resolvedLogoRel && !/^https?:/i.test(resolvedLogoRel)) {
    const srcLogo = path.join(sourceDir, resolvedLogoRel);
    const realExt = fs.existsSync(srcLogo) ? detectRealImageExt(srcLogo) : null;
    if (realExt) {
      fs.copyFileSync(srcLogo, path.join(assetsDest, `logo${realExt}`));
      fs.copyFileSync(srcLogo, path.join(publicDest, `favicon${realExt}`));
      logoAstroPath = `./src/assets/logo${realExt}`;
      logoRelFromContent = `../../assets/logo${realExt}`;
      faviconPath = `${basePrefix}/favicon${realExt}`.replace(/\/+/g, '/');
    }
  }

  const docsSrc = path.join(sourceDir, resolvedDocsDir);
  const excludeMatchers = (yml.content?.exclude || []).map((g) => picomatch(g));
  const navOrderMap = new Map();
  const validSlugs = new Set();
  const ingestedPages = [];
  let hasIndex = false;

  if (fs.existsSync(docsSrc) && fs.statSync(docsSrc).isDirectory()) {
    const walk = (dir) => {
      for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
        if (entry.name.startsWith('_') || entry.name === '.jekyll-cache') continue;
        const full = path.join(dir, entry.name);
        const relFromRepo = path.relative(sourceDir, full).replace(/\\/g, '/');
        if (excludeMatchers.some((m) => m(relFromRepo))) continue;
        if (entry.isDirectory()) {
          if (entry.name === 'css' && path.basename(dir) === 'assets') continue;
          walk(full);
          continue;
        }
        if (entry.name.toLowerCase() === '404.html' || entry.name === '.nojekyll') continue;
        const relFromDocs = path.relative(docsSrc, full).replace(/\\/g, '/');
        if (/\.mdx?$/i.test(entry.name)) {
          const dest = path.join(docsDest, relFromDocs);
          const slug = relFromDocs.replace(/\.mdx?$/i, '').toLowerCase();
          const { navOrder, title } = normalizeMarkdownFile(full, dest, {
            currentRelDir: path.posix.dirname(relFromDocs),
            basePrefix,
            repoUrl: ctx.repoUrl,
            branch: resolvedBranch,
            docsDir: resolvedDocsDir,
            enableAlerts: featuresCfg.github_alerts,
          });
          if (slug === 'index') hasIndex = true;
          else {
            validSlugs.add(slug);
            ingestedPages.push({ slug, title });
          }
          if (navOrder != null) navOrderMap.set(slug, navOrder);
        } else {
          // Serve static doc assets (e.g. docs/images/logo.png) from public/
          const pubDest = path.join(publicDest, relFromDocs);
          fs.mkdirSync(path.dirname(pubDest), { recursive: true });
          fs.copyFileSync(full, pubDest);
        }
      }
    };
    walk(docsSrc);
  }

  if (includeRoot.changelog) {
    const wroteChangelog = await generateDynamicChangelogFile({
      sourceDir,
      docsDest,
      repoSlug: args.githubRepository || (ctx.owner && ctx.repo ? `${ctx.owner}/${ctx.repo}` : ''),
      repoUrl: ctx.repoUrl,
      basePrefix,
      branch: resolvedBranch,
      token: process.env.GITHUB_TOKEN || '',
    });
    if (wroteChangelog) {
      validSlugs.add('changelog');
      ingestedPages.push({ slug: 'changelog', title: 'Changelog' });
    }
  }
  if (includeRoot.security && fs.existsSync(path.join(sourceDir, 'SECURITY.md'))) {
    normalizeMarkdownFile(path.join(sourceDir, 'SECURITY.md'), path.join(docsDest, 'security.md'), {
      currentRelDir: '.',
      basePrefix,
      repoUrl: ctx.repoUrl,
      branch: resolvedBranch,
      docsDir: '.',
      enableAlerts: featuresCfg.github_alerts,
      overrideTitle: 'Security Policy',
    });
    validSlugs.add('security');
    ingestedPages.push({ slug: 'security', title: 'Security Policy' });
  }

  const previewResult = ingestPreview({
    sourceDir,
    docsDest,
    publicDest,
    basePrefix,
    repoType: resolvedType,
    siteTitle: resolvedTitle,
    previewCfg: yml.preview || {},
  });
  if (previewResult.enabled) {
    validSlugs.add('preview');
    ingestedPages.push({ slug: 'preview', title: previewResult.title || 'Live UI Preview' });
    navOrderMap.set('preview', 1);
  }

  // Generate index.mdx if missing: splash ONLY from structured .pages.yml fields, else clean docs layout
  if (!hasIndex) {
    const hasStructuredSplash = Boolean(yml.hero || splashFeatures.length > 0 || quickLinks.length > 0);
    if (hasStructuredSplash) {
      const prefixBase = (raw) => {
        if (!raw || typeof raw !== 'string' || !raw.startsWith('/') || raw.startsWith('//') || !basePrefix) return raw;
        if (raw === basePrefix || raw.startsWith(`${basePrefix}/`)) return raw;
        return `${basePrefix}${raw}`.replace(/\/+/g, '/');
      };
      const actions = (yml.hero?.actions || []).map((a) => ({ ...a, link: prefixBase(a.link) }));
      const normalizedFeatures = splashFeatures.map((f) => (f.link ? { ...f, link: prefixBase(f.link) } : { ...f }));
      const normalizedQuickLinks = quickLinks.map((q) => ({ ...q, href: prefixBase(q.href) }));
      if (previewResult.enabled && !actions.some((a) => a.link && a.link.includes('/preview'))) {
        const previewHref = `${basePrefix}/preview/`.replace(/\/+/g, '/');
        actions.splice(Math.min(1, actions.length), 0, {
          text: 'Live UI Preview',
          link: previewHref,
          variant: 'secondary',
        });
      }
      if (actions.length === 0) {
        const firstSlug = ingestedPages[0]?.slug || '';
        if (firstSlug) actions.push({ text: 'Get Started', link: `${basePrefix}/${firstSlug}/`.replace(/\/+/g, '/'), variant: 'primary' });
        actions.push({ text: 'View on GitHub', link: ctx.repoUrl, variant: 'secondary', external: true });
      }
      for (const a of actions) validateCtaLink(a.link, validSlugs, basePrefix, `hero.actions "${a.text}"`);
      for (const f of normalizedFeatures) if (f.link) validateCtaLink(f.link, validSlugs, basePrefix, `features "${f.title}"`);
      for (const q of normalizedQuickLinks) validateCtaLink(q.href, validSlugs, basePrefix, `quick_links "${q.label}"`);

      const badges = (yml.hero?.badges || []).map((b) => ({ ...b }));
      for (const b of badges) {
        if (b.type === 'version') { b.label = b.label || 'Version'; b.value = b.value || `v${ctx.version || '0.0.0'}`; }
        if (b.type === 'hacs') { b.label = b.label || 'HACS'; b.value = b.value || 'Integration'; }
        if (b.type === 'ha-addon') { b.label = b.label || 'Home Assistant'; b.value = b.value || 'Add-on'; }
        if (b.type === 'license') { b.label = b.label || 'License'; b.value = b.value || 'MIT'; }
      }

      const splash = buildSplashIndex({
        title: yml.hero?.title || resolvedTitle,
        tagline: yml.hero?.tagline || resolvedDescription,
        badges,
        actions,
        features: normalizedFeatures,
        quickLinks: normalizedQuickLinks,
        hasLogo: Boolean(logoRelFromContent),
        logoSrc: logoRelFromContent,
      });
      fs.writeFileSync(path.join(docsDest, 'index.mdx'), splash, 'utf-8');
    } else {
      const docIndex = buildDocsFallbackIndex({
        title: resolvedTitle,
        description: resolvedDescription,
        pages: ingestedPages,
        basePrefix,
        repoUrl: ctx.repoUrl,
      });
      fs.writeFileSync(path.join(docsDest, 'index.mdx'), docIndex, 'utf-8');
    }
  }

  generateDocsPwaAssets({
    publicDest,
    title: resolvedTitle,
    description: resolvedDescription,
    basePrefix,
    faviconPath: faviconPath || '',
    version: ctx.version || '6.0.0',
    repoUrl: ctx.repoUrl || 'https://github.com/FaserF/repo-template',
  });

  const meta = { ...DEFAULT_META, ...(readJsonSafe(DEFAULT_META_PATH) || {}) };
  const sidebar = computeSidebar(docsDest, yml.content?.sidebar_order || [], navOrderMap);
  const generatedConfig = {
    site: siteUrl,
    base: basePath,
    title: resolvedTitle,
    description: resolvedDescription,
    version: ctx.version,
    eco: resolvedEco,
    branch: resolvedBranch,
    docsDir: resolvedDocsDir,
    repoType: resolvedType,
    repoUrl: ctx.repoUrl,
    editBaseUrl: `${ctx.repoUrl}/edit/${resolvedBranch}/${resolvedDocsDir}`,
    defaultMode: resolvedMode,
    search: featuresCfg.search,
    editLink: featuresCfg.edit_link,
    lastUpdated: featuresCfg.last_updated,
    mermaid: featuresCfg.mermaid,
    logo: logoAstroPath,
    favicon: faviconPath,
    manifest: `${basePrefix}/manifest.webmanifest`.replace(/\/+/g, '/'),
    meta,
    sidebar,
  };

  fs.writeFileSync(path.join(outDir, 'generated-config.json'), JSON.stringify(generatedConfig, null, 2), 'utf-8');
  console.log(
    `[ingest] Built config for ${ctx.owner}/${ctx.repo} (type=${resolvedType}, eco=${resolvedEco}, site=${siteUrl}, base=${basePath})`
  );
}

main().catch((err) => {
  console.error('[ingest] Fatal:', err);
  process.exit(1);
});
