#!/usr/bin/env node
/**
 * FaserF Pages Ingestion Engine
 * Resolves 4-tier configuration cascade, validates .pages.yml, normalizes Markdown/alerts/links,
 * generates splash index.mdx if missing, and outputs generated-config.json for Astro Starlight.
 */

import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import yaml from 'js-yaml';
import Ajv from 'ajv';
import picomatch from 'picomatch';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
const SCHEMA_PATH = path.resolve(__dirname, '../schema/pages.schema.json');

const TYPE_ACCENTS = {
  'ha-integration': '#03a9f4',
  'ha-addon': '#41bdf5',
  python: '#3b82f6',
  go: '#00add8',
  flutter: '#02569b',
  android: '#3ddc84',
  'jellyfin-plugin': '#aa5cc3',
  'web-extension': '#f97316',
  astro: '#ff5d01',
  'docker-stack': '#2496ed',
  generic: '#03a9f4',
};

const ALERT_MAP = {
  NOTE: 'note',
  TIP: 'tip',
  IMPORTANT: 'note[Important]',
  WARNING: 'caution',
  CAUTION: 'danger',
};

function parseArgs(argv) {
  const args = {
    source: '.',
    out: path.resolve(__dirname, '..'),
    configPath: '.pages.yml',
    repoType: process.env.INPUT_REPO_TYPE || '',
    siteTitle: process.env.INPUT_SITE_TITLE || '',
    accentColor: process.env.INPUT_ACCENT_COLOR || '',
    docsDir: process.env.INPUT_DOCS_DIR || '',
    customDomain: process.env.INPUT_CUSTOM_DOMAIN || '',
    githubRepository: process.env.GITHUB_REPOSITORY || '',
  };
  for (let i = 0; i < argv.length; i += 1) {
    const k = argv[i];
    const v = argv[i + 1];
    if (k === '--source' && v) { args.source = v; i += 1; }
    else if (k === '--out' && v) { args.out = v; i += 1; }
    else if (k === '--config-path' && v) { args.configPath = v; i += 1; }
    else if (k === '--repo-type' && v) { args.repoType = v; i += 1; }
    else if (k === '--site-title' && v) { args.siteTitle = v; i += 1; }
    else if (k === '--accent-color' && v) { args.accentColor = v; i += 1; }
    else if (k === '--docs-dir' && v) { args.docsDir = v; i += 1; }
    else if (k === '--custom-domain' && v) { args.customDomain = v; i += 1; }
    else if (k === '--github-repository' && v) { args.githubRepository = v; i += 1; }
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
    const data = yaml.load(fs.readFileSync(filePath, 'utf-8'));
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
  return {
    name: getStr('name'),
    version: getStr('version'),
    description: getStr('description'),
  };
}

function parseReadmeMeta(readmePath) {
  if (!fs.existsSync(readmePath)) return { title: '', description: '', features: [] };
  const text = fs.readFileSync(readmePath, 'utf-8').replace(/\r\n/g, '\n');
  const lines = text.split('\n');
  let title = '';
  let description = '';
  const features = [];

  for (const line of lines) {
    const t = line.trim();
    if (!title && /^#\s+/.test(t)) {
      title = t.replace(/^#\s+/, '').replace(/<[^>]+>/g, '').trim();
      continue;
    }
    if (
      title &&
      !description &&
      t &&
      !t.startsWith('#') &&
      !t.startsWith('![') &&
      !t.startsWith('[![') &&
      !t.startsWith('<') &&
      !t.startsWith('>') &&
      !t.startsWith('|') &&
      !/^[-*_]{3,}$/.test(t) &&
      !t.startsWith('-') &&
      !t.startsWith('*')
    ) {
      const cleaned = t.replace(/\[([^\]]+)\]\([^)]+\)/g, '$1').replace(/[*_`]/g, '').trim();
      if (cleaned && !/^[|\s:-]+$/.test(cleaned)) {
        description = cleaned;
      }
    }
  }

  // Extract up to 4 H2 sections as feature cards
  let currentHeading = '';
  let currentBody = [];
  for (const line of lines) {
    const t = line.trim();
    if (/^##\s+/.test(t)) {
      if (currentHeading && currentBody.length > 0 && features.length < 4) {
        features.push({ title: currentHeading, body: currentBody.join(' ').slice(0, 180) });
      }
      currentHeading = t.replace(/^##\s+/, '').replace(/[^\w\s&/-]/g, '').trim();
      currentBody = [];
    } else if (currentHeading && t && !t.startsWith('#') && !t.startsWith('```') && !t.startsWith('<') && currentBody.length < 2) {
      const clean = t
        .replace(/^[-*]\s+/, '')
        .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
        .replace(/[*_`]/g, '')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/\{/g, '&#123;')
        .replace(/\}/g, '&#125;')
        .trim();
      if (clean.length > 10) currentBody.push(clean);
    }
  }
  if (currentHeading && currentBody.length > 0 && features.length < 4) {
    features.push({ title: currentHeading, body: currentBody.join(' ').slice(0, 180) });
  }
  return { title, description, features };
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
  const readmeMeta = parseReadmeMeta(path.join(sourceDir, 'README.md'));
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

  const logoCandidates = [
    'icon.png',
    'logo.png',
    'docs/assets/icon.png',
    'docs/assets/logo.png',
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

  let title = readmeMeta.title || ghName;
  let description = readmeMeta.description || `${title} documentation`;
  let version = versionFile;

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
  }

  // Prefer latest stable release tag over -dev / pre-release manifest versions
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
    manifest: manifest?.data || null,
    addonConfig,
    readmeMeta,
  };
}

function loadAndValidatePagesYml(sourceDir, configRelPath) {
  const fullPath = path.join(sourceDir, configRelPath);
  if (!fs.existsSync(fullPath)) return {};

  let parsed;
  try {
    parsed = yaml.load(fs.readFileSync(fullPath, 'utf-8'));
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
      const loc = err.instancePath || '/';
      console.error(`  - ${loc}: ${err.message}`);
    }
    process.exit(1);
  }
  return parsed;
}

function convertGithubAlerts(markdown) {
  const lines = markdown.replace(/\r\n/g, '\n').split('\n');
  const out = [];
  let inCodeFence = false;
  let i = 0;

  while (i < lines.length) {
    const line = lines[i];
    if (/^\s*```/.test(line)) {
      inCodeFence = !inCodeFence;
      out.push(line);
      i += 1;
      continue;
    }
    if (!inCodeFence) {
      const m = line.match(/^\s*>\s*\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*(.*)$/i);
      const legacy = !m && line.match(/^\s*>\s*\*\*(NOTE|TIP|IMPORTANT|WARNING|CAUTION):?\*\*:?\s*(.*)$/i);
      const hit = m || legacy;
      if (hit) {
        const kind = ALERT_MAP[hit[1].toUpperCase()] || 'note';
        const body = [];
        if (hit[2].trim()) body.push(hit[2].trim());
        i += 1;
        while (i < lines.length && /^\s*>/.test(lines[i])) {
          body.push(lines[i].replace(/^\s*>\s?/, ''));
          i += 1;
        }
        out.push(`:::${kind}`);
        out.push(...body);
        out.push(':::');
        continue;
      }
    }
    out.push(line);
    i += 1;
  }
  return out.join('\n');
}

function rewriteMdLinks(markdown, currentRelDir, basePrefix, repoUrl = '') {
  return markdown.replace(/\[([^\]]+)\]\(([^)]+)\)/g, (full, label, href) => {
    let trimmed = href.trim();
    if (repoUrl) {
      const ghPagesRe = new RegExp(`^https?://[^/]+${basePrefix.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}/([^)#]+\\.html)(#.*)?$`, 'i');
      const mPages = trimmed.match(ghPagesRe);
      if (mPages) {
        const slug = mPages[1].replace(/\.html$/i, '').replace(/(^|\/)index$/i, '').toLowerCase();
        const anchor = mPages[2] || '';
        return `[${label}](${(slug ? `${basePrefix}/${slug}/` : `${basePrefix}/`).replace(/\/+/g, '/')}${anchor})`;
      }
    }
    if (/^(https?:|mailto:|#)/i.test(trimmed)) return full;
    if (trimmed.startsWith('/') && basePrefix && trimmed.startsWith(`${basePrefix}/`) && /\.html(#|$)/i.test(trimmed)) {
      const [rawPath, hashPart] = trimmed.slice(basePrefix.length).split('#');
      const slug = rawPath.replace(/\.html$/i, '').replace(/(^|\/)index$/i, '').replace(/^\/+|\/+$/g, '').toLowerCase();
      const anchor = hashPart ? `#${hashPart}` : '';
      return `[${label}](${(slug ? `${basePrefix}/${slug}/` : `${basePrefix}/`).replace(/\/+/g, '/')}${anchor})`;
    }
    if (trimmed.startsWith('/')) return full;
    const [rawPath, hashPart] = trimmed.split('#');
    if (!/\.(mdx?|html)$/i.test(rawPath)) return full;

    const resolved = path.posix.normalize(path.posix.join(currentRelDir || '.', rawPath)).replace(/^\.\//, '');
    let slug = resolved.replace(/\.(mdx?|html)$/i, '').replace(/(^|\/)index$/i, '').toLowerCase();
    slug = slug.replace(/^\/+|\/+$/g, '');
    const anchor = hashPart ? `#${hashPart}` : '';
    const target = slug ? `${basePrefix}/${slug}/${anchor}` : `${basePrefix}/${anchor}`;
    return `[${label}](${target.replace(/\/+/g, '/')})`;
  });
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
  if (h1) return h1[1].replace(/[*_`]/g, '').trim();
  const base = path.basename(filePath, path.extname(filePath));
  if (base.toLowerCase() === 'index') return 'Home';
  return base.replace(/[-_]+/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());
}

function normalizeMarkdownFile(srcPath, destPath, currentRelDir, basePrefix, enableAlerts, overrideTitle = '', repoUrl = '') {
  const raw = fs.readFileSync(srcPath, 'utf-8').replace(/^\uFEFF/, '');
  const { data, body: rawBody } = splitFrontmatter(raw);
  let body = rawBody;
  // Strip repo-template README markers and HA Marketplace exclude markers so Starlight renders clean prose
  body = body.replace(/^[ \t]*<!--\s*(?:readme:[a-z0-9-]+|ha-marketplace:exclude-(?:start|end))\s*-->[ \t]*\n?/gim, '');
  if (enableAlerts) body = convertGithubAlerts(body);
  body = rewriteMdLinks(body, currentRelDir, basePrefix, repoUrl);
  // Strip Jekyll Liquid raw tags, MkDocs Material icon shortcodes, and Kramdown attribute lists
  body = body.replace(/^[ \t]*\{%-?\s*(?:raw|endraw)\s*-?%\}[ \t]*\n?/gm, '');
  body = body.replace(/:material-[a-z0-9-]+:\s*/gi, '');
  body = body.replace(/^[ \t]*(?:>[ \t]*|-[ \t]*)?\{:[^}\n]+\}[ \t]*$/gm, '');
  body = body.replace(/[ \t]*\{:[^}\n]+\}[ \t]*$/gm, '');
  // Map non-standard code fence languages to Expressive Code supported aliases
  body = body.replace(/^([ \t]*```)(env|dotenv)\b/gim, '$1ini');
  body = body.replace(/^([ \t]*```)(path|tree|output)\b/gim, '$1txt');

  const navOrder = typeof data.nav_order === 'number' ? data.nav_order : Number(data.nav_order);
  const cleanData = { ...data };
  for (const jekyllKey of ['layout', 'nav_order', 'permalink', 'mermaid', 'has_children', 'parent', 'grand_parent']) {
    delete cleanData[jekyllKey];
  }

  const fm = {
    ...cleanData,
    title: overrideTitle || titleFromContent(srcPath, cleanData, body),
  };
  // Avoid duplicate <h1>: Starlight renders frontmatter title as the page <h1>
  body = body.trimStart().replace(/^#\s+.+(?:\n|$)/, '');
  const yamlStr = yaml.dump(fm, { lineWidth: 120 }).trim();
  fs.mkdirSync(path.dirname(destPath), { recursive: true });
  fs.writeFileSync(destPath, `---\n${yamlStr}\n---\n\n${body.trimStart()}`, 'utf-8');
  return Number.isFinite(navOrder) ? navOrder : null;
}

function buildSplashIndex({ title, tagline, badges, actions, features, hasLogo, logoSrc }) {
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
        ...(a.external ? { attrs: { target: '_blank', rel: 'noopener noreferrer' } } : {}),
      })),
    },
  };

  const badgeHtml =
    badges.length > 0
      ? `<div class="faserf-badge-row">\n${badges
          .map((b) => {
            const inner = `<span class="faserf-badge-label">${b.label}</span><span>${b.value}</span>`;
            return b.href
              ? `  <a class="faserf-badge" href="${b.href}" target="_blank" rel="noopener noreferrer">${inner}</a>`
              : `  <span class="faserf-badge">${inner}</span>`;
          })
          .join('\n')}\n</div>\n\n`
      : '';

  const cards =
    features.length > 0
      ? `import { Card, CardGrid } from '@astrojs/starlight/components';\n\n${badgeHtml}<CardGrid stagger>\n${features
          .map((f) => `  <Card title="${f.title.replace(/"/g, '&quot;')}">\n    ${f.body}\n  </Card>`)
          .join('\n')}\n</CardGrid>\n`
      : badgeHtml;

  return `---\n${yaml.dump(fm, { lineWidth: 120 }).trim()}\n---\n\n${cards}`;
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
        label: entry.name.replace(/[-_]+/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase()),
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

function main() {
  const args = parseArgs(process.argv.slice(2));
  const sourceDir = path.resolve(args.source);
  const outDir = path.resolve(args.out);

  const ctx = detectRepoContext(sourceDir, args.githubRepository);
  const yml = loadAndValidatePagesYml(sourceDir, args.configPath);

  // 4-tier priority resolution
  const resolvedType = args.repoType || (yml.type && yml.type !== 'auto' ? yml.type : '') || ctx.detectedType;
  const resolvedTitle = args.siteTitle || yml.site?.title || ctx.title;
  const resolvedDescription = yml.site?.description || ctx.description;
  const resolvedCustomDomain = args.customDomain || yml.site?.custom_domain || '';
  const resolvedDocsDir = args.docsDir || yml.content?.docs_dir || 'docs';
  const resolvedAccent = args.accentColor || yml.theme?.accent_color || TYPE_ACCENTS[resolvedType] || '#03a9f4';
  const resolvedMode = yml.theme?.default_mode || 'dark';
  const resolvedLogoRel = yml.site?.logo || ctx.detectedLogo;

  const featuresCfg = {
    search: yml.features?.search ?? true,
    edit_link: yml.features?.edit_link ?? true,
    last_updated: yml.features?.last_updated ?? true,
    github_alerts: yml.features?.github_alerts ?? true,
    mermaid: yml.features?.mermaid ?? false,
  };

  const includeRoot = {
    changelog: yml.content?.include_root_files?.changelog ?? true,
    security: yml.content?.include_root_files?.security ?? true,
  };

  // Site & Base URL resolution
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

  // Clean output directories
  const docsDest = path.join(outDir, 'src', 'content', 'docs');
  const assetsDest = path.join(outDir, 'src', 'assets');
  const publicDest = path.join(outDir, 'public');
  fs.rmSync(docsDest, { recursive: true, force: true });
  fs.rmSync(path.join(publicDest, 'CNAME'), { force: true });
  for (const f of fs.existsSync(assetsDest) ? fs.readdirSync(assetsDest) : []) {
    if (f.startsWith('logo.')) fs.rmSync(path.join(assetsDest, f), { force: true });
  }
  fs.mkdirSync(docsDest, { recursive: true });
  fs.mkdirSync(assetsDest, { recursive: true });
  fs.mkdirSync(publicDest, { recursive: true });

  if (resolvedCustomDomain) {
    fs.writeFileSync(path.join(publicDest, 'CNAME'), `${resolvedCustomDomain}\n`, 'utf-8');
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

  let logoAstroPath = null;
  let logoRelFromContent = null;
  let faviconPath = null;
  if (resolvedLogoRel) {
    const srcLogo = path.join(sourceDir, resolvedLogoRel);
    const realExt = fs.existsSync(srcLogo) ? detectRealImageExt(srcLogo) : null;
    if (realExt) {
      fs.copyFileSync(srcLogo, path.join(assetsDest, `logo${realExt}`));
      fs.copyFileSync(srcLogo, path.join(publicDest, `favicon${realExt}`));
      logoAstroPath = `./src/assets/logo${realExt}`;
      logoRelFromContent = `../../assets/logo${realExt}`;
      faviconPath = `/favicon${realExt}`;
    } else if (fs.existsSync(srcLogo)) {
      console.warn(`[ingest] Skipping invalid/corrupted logo image: ${resolvedLogoRel}`);
    }
  }

  // Ingest docs_dir
  const docsSrc = path.join(sourceDir, resolvedDocsDir);
  const excludeMatchers = (yml.content?.exclude || []).map((g) => picomatch(g));
  const navOrderMap = new Map();
  let firstPageSlug = '';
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
        if (entry.name.toLowerCase() === '404.html') continue;
        const relFromDocs = path.relative(docsSrc, full).replace(/\\/g, '/');
        const dest = path.join(docsDest, relFromDocs);
        if (/\.mdx?$/i.test(entry.name)) {
          const slug = relFromDocs.replace(/\.mdx?$/i, '').toLowerCase();
          if (slug === 'index') hasIndex = true;
          else if (!firstPageSlug) firstPageSlug = slug;
          const navOrder = normalizeMarkdownFile(
            full,
            dest,
            path.posix.dirname(relFromDocs),
            basePrefix,
            featuresCfg.github_alerts,
            '',
            ctx.repoUrl,
          );
          if (navOrder != null) navOrderMap.set(slug, navOrder);
        } else {
          fs.mkdirSync(path.dirname(dest), { recursive: true });
          fs.copyFileSync(full, dest);
        }
      }
    };
    walk(docsSrc);
  }

  // Root files: CHANGELOG.md & SECURITY.md
  if (includeRoot.changelog && fs.existsSync(path.join(sourceDir, 'CHANGELOG.md'))) {
    normalizeMarkdownFile(
      path.join(sourceDir, 'CHANGELOG.md'),
      path.join(docsDest, 'changelog.md'),
      '.',
      basePrefix,
      featuresCfg.github_alerts,
      'Changelog',
    );
  }
  if (includeRoot.security && fs.existsSync(path.join(sourceDir, 'SECURITY.md'))) {
    normalizeMarkdownFile(
      path.join(sourceDir, 'SECURITY.md'),
      path.join(docsDest, 'security.md'),
      '.',
      basePrefix,
      featuresCfg.github_alerts,
      'Security Policy',
    );
  }

  // Generate splash index.mdx if missing
  if (!hasIndex) {
    const defaultStartLink = firstPageSlug ? `${basePrefix}/${firstPageSlug}/` : `${basePrefix}/changelog/`;
    const defaultActions = [];
    if (fs.existsSync(docsDest) && (firstPageSlug || includeRoot.changelog)) {
      defaultActions.push({ text: 'Get Started', link: defaultStartLink, variant: 'primary' });
    }
    if (resolvedType === 'ha-integration') {
      defaultActions.push({
        text: 'Open in HACS',
        link: `https://my.home-assistant.io/redirect/hacs_repository/?owner=${ctx.owner}&repository=${ctx.repo}&category=integration`,
        variant: 'secondary',
        external: true,
      });
    } else if (resolvedType === 'ha-addon') {
      defaultActions.push({
        text: 'Add-on Repository',
        link: `https://my.home-assistant.io/redirect/supervisor_add_addon_repository/?repository_url=${encodeURIComponent(ctx.repoUrl)}`,
        variant: 'secondary',
        external: true,
      });
    } else {
      defaultActions.push({
        text: 'View on GitHub',
        link: ctx.repoUrl,
        variant: 'secondary',
        external: true,
      });
    }

    const badges = yml.hero?.badges || [];
    if (badges.length === 0) {
      if (ctx.version) badges.push({ label: 'Version', value: `v${ctx.version.replace(/^v/i, '')}` });
      if (resolvedType === 'ha-integration') badges.push({ label: 'HACS', value: 'Integration' });
      if (resolvedType === 'ha-addon') badges.push({ label: 'Home Assistant', value: 'Add-on' });
    } else {
      for (const b of badges) {
        if (b.type === 'version') { b.label = b.label || 'Version'; b.value = b.value || `v${ctx.version || '0.0.0'}`; }
        if (b.type === 'hacs') { b.label = b.label || 'HACS'; b.value = b.value || 'Custom / Default'; }
        if (b.type === 'ha-addon') { b.label = b.label || 'Home Assistant'; b.value = b.value || 'Add-on'; }
        if (b.type === 'license') { b.label = b.label || 'License'; b.value = b.value || 'MIT'; }
      }
    }

    const actions = yml.hero?.actions || defaultActions;
    const splash = buildSplashIndex({
      title: resolvedTitle,
      tagline: yml.hero?.tagline || resolvedDescription,
      badges,
      actions,
      features: ctx.readmeMeta.features,
      hasLogo: Boolean(logoRelFromContent),
      logoSrc: logoRelFromContent,
    });
    fs.writeFileSync(path.join(docsDest, 'index.mdx'), splash, 'utf-8');
  }

  const sidebar = computeSidebar(docsDest, yml.content?.sidebar_order || [], navOrderMap);
  const generatedConfig = {
    site: siteUrl,
    base: basePath,
    title: resolvedTitle,
    description: resolvedDescription,
    version: ctx.version,
    repoType: resolvedType,
    repoUrl: ctx.repoUrl,
    editBaseUrl: `${ctx.repoUrl}/edit/main/${resolvedDocsDir}`,
    accentColor: resolvedAccent,
    defaultMode: resolvedMode,
    search: featuresCfg.search,
    editLink: featuresCfg.edit_link,
    lastUpdated: featuresCfg.last_updated,
    mermaid: featuresCfg.mermaid,
    logo: logoAstroPath,
    favicon: faviconPath,
    sidebar,
  };

  fs.writeFileSync(path.join(outDir, 'generated-config.json'), JSON.stringify(generatedConfig, null, 2), 'utf-8');
  console.log(`[ingest] Built config for ${ctx.owner}/${ctx.repo} (type=${resolvedType}, site=${siteUrl}, base=${basePath})`);
}

main();
