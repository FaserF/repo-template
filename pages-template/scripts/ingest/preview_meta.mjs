import fs from 'node:fs';
import path from 'node:path';
import { execFileSync } from 'node:child_process';
import { fileURLToPath } from 'node:url';
import yaml from 'js-yaml';
import Ajv from 'ajv';
import { generateDocsPwaAssets } from '../generate-pwa.mjs';
import { ingestPreview } from '../ingest-preview.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));
export const SCHEMA_PATH = path.resolve(__dirname, '../../schema/pages.schema.json');
export const DEFAULT_META_PATH = path.resolve(__dirname, '../../../frontend-template/shared-tokens/faserf-meta.json');

export const DEFAULT_META = {
  profileUrl: 'https://github.com/FaserF',
  sponsorUrl: 'https://github.com/sponsors/FaserF',
  attributionUrl: 'https://github.com/FaserF/repo-template',
  attributionLabel: 'FaserF/repo-template',
  aiNotice:
    'AI Transparency: Artificial intelligence assists in developing, reviewing, and maintaining FaserF open-source repositories under human oversight.',
};

export function readJsonSafe(filePath) {
  try {
    return JSON.parse(fs.readFileSync(filePath, 'utf-8'));
  } catch {
    return null;
  }
}

export function readYamlSafe(filePath) {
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
      title = t.replace(/^#\s+/, '').replace(/<[^>]+>/g, '').replace(/`/g, '').trim();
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

export function detectRealImageExt(filePath) {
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

export function detectRepoContext(sourceDir, githubRepo) {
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
    'docs/assets/favicon.png',
    'docs/images/logo.png',
    'brand/icon.png',
    'brand/logo.png',
    'assets/icon.png',
    'assets/logo.png',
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

export function loadAndValidatePagesYml(sourceDir, configRelPath) {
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

export function copyLogoAndCname({
  sourceDir,
  assetsDest,
  publicDest,
  resolvedCustomDomain,
  resolvedLogoRel,
  basePrefix,
}) {
  if (resolvedCustomDomain) {
    fs.writeFileSync(path.join(publicDest, 'CNAME'), `${resolvedCustomDomain}\n`, 'utf-8');
  }

  let logoAstroPath = null;
  let logoRelFromContent = null;
  let faviconPath = null;
  let faviconUrl = null;
  if (resolvedLogoRel && !/^https?:/i.test(resolvedLogoRel)) {
    const srcLogo = path.join(sourceDir, resolvedLogoRel);
    const realExt = fs.existsSync(srcLogo) ? detectRealImageExt(srcLogo) : null;
    if (realExt) {
      fs.copyFileSync(srcLogo, path.join(assetsDest, `logo${realExt}`));
      fs.copyFileSync(srcLogo, path.join(publicDest, `favicon${realExt}`));
      logoAstroPath = `./src/assets/logo${realExt}`;
      logoRelFromContent = `../../assets/logo${realExt}`;
      // Starlight prepends `base` to `favicon`, so keep `faviconPath` root-relative.
      faviconPath = `/favicon${realExt}`;
      faviconUrl = `${basePrefix}/favicon${realExt}`.replace(/\/+/g, '/');
    }
  }
  return { logoAstroPath, logoRelFromContent, faviconPath, faviconUrl };
}

export function ingestPreviewSection({
  sourceDir,
  docsDest,
  publicDest,
  basePrefix,
  repoType,
  siteTitle,
  previewCfg,
  validSlugs,
  ingestedPages,
  navOrderMap,
}) {
  const previewResult = ingestPreview({
    sourceDir,
    docsDest,
    publicDest,
    basePrefix,
    repoType,
    siteTitle,
    previewCfg,
  });
  if (previewResult.enabled) {
    validSlugs.add('preview');
    ingestedPages.push({ slug: 'preview', title: previewResult.title || 'Live UI Preview' });
    navOrderMap.set('preview', 1);
  }
  return previewResult;
}

export function generatePwaAssetsAndMeta({
  publicDest,
  resolvedTitle,
  resolvedDescription,
  basePrefix,
  faviconPath,
  version,
  repoUrl,
  eco = 'app',
}) {
  generateDocsPwaAssets({
    publicDest,
    title: resolvedTitle,
    description: resolvedDescription,
    basePrefix,
    faviconPath: faviconPath || '',
    version: version || '7.0.0',
    repoUrl: repoUrl || 'https://github.com/FaserF/repo-template',
    eco,
  });
  const rawMeta = readJsonSafe(DEFAULT_META_PATH) || {};
  const nonEmptyMeta = Object.fromEntries(
    Object.entries(rawMeta).filter(([, v]) => v !== '' && v !== null && v !== undefined)
  );
  return { ...DEFAULT_META, ...nonEmptyMeta };
}
