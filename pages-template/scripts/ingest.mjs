#!/usr/bin/env node
/**
 * FaserF Pages Ingestion Engine (v7.0.0)
 * Resolves config cascade, validates .pages.yml, preprocesses MkDocs/GitHub Markdown,
 * auto-ingests README overview + detects Mermaid, builds modern Starlight splash landing pages,
 * generates eco-tinted PWA assets, and writes generated-config.json for Astro Starlight.
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';
import { resolveEco } from '../src/plugins/mkdocs-preprocess.mjs';
import { ingestRootFiles } from './ingest/changelog.mjs';
import {
  computeSidebar,
  ingestDocsDirectory,
  ingestReadmeAsOverview,
  writeIndexMdx,
} from './ingest/docs.mjs';
import {
  copyLogoAndCname,
  detectRepoContext,
  generatePwaAssetsAndMeta,
  ingestPreviewSection,
  loadAndValidatePagesYml,
} from './ingest/preview_meta.mjs';

const __dirname = path.dirname(fileURLToPath(import.meta.url));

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
  const splashFeatures = Array.isArray(yml.cards)
    ? yml.cards
    : Array.isArray(yml.features)
      ? yml.features
      : [];
  const quickLinks = Array.isArray(yml.quick_links) ? yml.quick_links : [];
  const featuresCfg = {
    search: featureFlagsObj.search ?? true,
    edit_link: featureFlagsObj.edit_link ?? true,
    last_updated: featureFlagsObj.last_updated ?? true,
    github_alerts: featureFlagsObj.github_alerts ?? true,
    mermaid: featureFlagsObj.mermaid,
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

  const { logoAstroPath, logoRelFromContent, faviconPath, faviconUrl } = copyLogoAndCname({
    sourceDir,
    assetsDest,
    publicDest,
    resolvedCustomDomain,
    resolvedLogoRel,
    basePrefix,
  });

  const { navOrderMap, validSlugs, ingestedPages, hasIndex, hasMermaid: docsHasMermaid } = ingestDocsDirectory({
    sourceDir,
    docsSrc: path.join(sourceDir, resolvedDocsDir),
    docsDest,
    publicDest,
    excludePatterns: yml.content?.exclude || [],
    basePrefix,
    repoUrl: ctx.repoUrl,
    branch: resolvedBranch,
    docsDir: resolvedDocsDir,
    enableAlerts: featuresCfg.github_alerts,
  });

  await ingestRootFiles({
    includeRoot,
    sourceDir,
    docsDest,
    githubRepository: args.githubRepository,
    ctx,
    basePrefix,
    resolvedBranch,
    enableAlerts: featuresCfg.github_alerts,
    validSlugs,
    ingestedPages,
  });

  let detectedMermaid = Boolean(docsHasMermaid);
  if (!hasIndex && !validSlugs.has('overview')) {
    const readmeRes = ingestReadmeAsOverview({
      sourceDir,
      docsDest,
      basePrefix,
      repoUrl: ctx.repoUrl,
      branch: resolvedBranch,
      docsDir: resolvedDocsDir,
      enableAlerts: featuresCfg.github_alerts,
      validSlugs,
      ingestedPages,
      navOrderMap,
    });
    if (readmeRes.hasMermaid) detectedMermaid = true;
  }

  const enableMermaid = featuresCfg.mermaid === true || (featuresCfg.mermaid !== false && detectedMermaid);

  const previewResult = ingestPreviewSection({
    sourceDir,
    docsDest,
    publicDest,
    basePrefix,
    repoType: resolvedType,
    siteTitle: resolvedTitle,
    previewCfg: yml.preview || {},
    validSlugs,
    ingestedPages,
    navOrderMap,
  });

  if (!hasIndex) {
    writeIndexMdx({
      docsDest,
      yml,
      splashFeatures,
      quickLinks,
      basePrefix,
      previewResult,
      ingestedPages,
      validSlugs,
      ctx,
      resolvedTitle,
      resolvedDescription,
      logoRelFromContent,
    });
  }

  const meta = generatePwaAssetsAndMeta({
    publicDest,
    resolvedTitle,
    resolvedDescription,
    basePrefix,
    faviconPath: faviconUrl,
    version: ctx.version,
    repoUrl: ctx.repoUrl,
    eco: resolvedEco,
  });

  const sidebar = computeSidebar(docsDest, yml.content?.sidebar_order || [], navOrderMap);
  const ogImageUrl = `${siteUrl}${`${basePrefix}/icon-512.png`.replace(/\/+/g, '/')}`;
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
    mermaid: enableMermaid,
    logo: logoAstroPath,
    favicon: faviconPath,
    faviconUrl,
    ogImageUrl,
    manifest: `${basePrefix}/manifest.webmanifest`.replace(/\/+/g, '/'),
    meta,
    sidebar,
  };

  fs.writeFileSync(path.join(outDir, 'generated-config.json'), JSON.stringify(generatedConfig, null, 2), 'utf-8');
  console.log(
    `[ingest] Built config for ${ctx.owner}/${ctx.repo} (type=${resolvedType}, eco=${resolvedEco}, mermaid=${enableMermaid}, site=${siteUrl}, base=${basePath})`
  );
}

main().catch((err) => {
  console.error('[ingest] Fatal:', err);
  process.exit(1);
});
