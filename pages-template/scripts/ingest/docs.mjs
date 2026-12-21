import fs from 'node:fs';
import path from 'node:path';
import yaml from 'js-yaml';
import picomatch from 'picomatch';
import {
  preprocessMkdocs,
  shortenSidebarLabel,
} from '../../src/plugins/mkdocs-preprocess.mjs';

export function splitFrontmatter(markdown) {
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

export function titleFromContent(filePath, fmData, body) {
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

export function hasMermaidFence(markdown) {
  return /(?:^|\n)[ \t]*(?:`{3,}|~{3,})[ \t]*mermaid\b/i.test(String(markdown || ''));
}

export function stripLeadingBadgeRows(markdown) {
  const lines = String(markdown || '').replace(/\r\n/g, '\n').split('\n');
  let i = 0;
  let skippedBadges = false;
  while (i < lines.length) {
    const t = lines[i].trim();
    if (!t) {
      i += 1;
      continue;
    }
    const isBadgeLine =
      /^(?:!\[[^\]]*\]\([^)]+\)|\[!\[[^\]]*\]\([^)]+\)\]\([^)]+\))(?:\s+(?:!\[[^\]]*\]\([^)]+\)|\[!\[[^\]]*\]\([^)]+\)\]\([^)]+\)))*$/.test(t) ||
      /^<\/?(?:p|div|center)\b[^>]*>$/i.test(t) ||
      (/^<a\b[^>]*>\s*<img\b[^>]*\/?>\s*<\/a>$/i.test(t) && /shields\.io|badge|hacs|license/i.test(t)) ||
      (/^<img\b[^>]*\/?>$/i.test(t) && /shields\.io|badge/i.test(t));
    if (isBadgeLine) {
      skippedBadges = true;
      i += 1;
      continue;
    }
    break;
  }
  return skippedBadges ? lines.slice(i).join('\n') : String(markdown || '');
}

export function normalizeMarkdownFile(srcPath, destPath, opts) {
  const raw = fs.readFileSync(srcPath, 'utf-8').replace(/^\uFEFF/, '');
  const { data, body: rawBody } = splitFrontmatter(raw);
  const resolvedTitle = opts.overrideTitle || titleFromContent(srcPath, data, rawBody);
  const cleanedRaw = opts.stripBadgeRows ? stripLeadingBadgeRows(rawBody) : rawBody;
  const hasMermaid = hasMermaidFence(cleanedRaw);

  const body = preprocessMkdocs(cleanedRaw, {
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
  return { navOrder: Number.isFinite(navOrder) ? navOrder : null, title: resolvedTitle, hasMermaid };
}

export function rewriteReadmeRelativeTargets(markdown, { sourceDir, repoUrl, branch, docsDir = 'docs', basePrefix = '', validSlugs = new Set() }) {
  const cleanRepo = String(repoUrl || '').replace(/\/+$/, '');
  const rawBase = cleanRepo.replace('https://github.com/', 'https://raw.githubusercontent.com/');
  const dPrefix = `${String(docsDir || 'docs').replace(/^\/+|\/+$/g, '')}/`;
  const isExternal = (u) => /^(?:https?:|\/\/|mailto:|tel:|data:|javascript:|#)/i.test(u.trim());
  const mapTarget = (raw, isImg) => {
    const trimmed = String(raw || '').trim();
    if (!trimmed || isExternal(trimmed)) return raw;
    const [pPart, hashPart] = trimmed.split('#');
    const [filePart] = pPart.split('?');
    const cleanRel = filePart.replace(/^\.\//, '').replace(/^\/+/, '');
    if (!cleanRel) return raw;
    if (isImg) return `${rawBase}/${branch}/${cleanRel}`;
    const anchor = hashPart ? `#${hashPart}` : '';
    const lower = cleanRel.toLowerCase();
    if (lower === 'security.md' && validSlugs.has('security')) return `${basePrefix}/security/${anchor}`.replace(/\/+/g, '/');
    if (lower === 'changelog.md' && validSlugs.has('changelog')) return `${basePrefix}/changelog/${anchor}`.replace(/\/+/g, '/');
    if (cleanRel.startsWith(dPrefix) && /\.mdx?$/i.test(cleanRel)) {
      const slug = cleanRel.slice(dPrefix.length).replace(/\.mdx?$/i, '').toLowerCase();
      if (validSlugs.has(slug)) return `${basePrefix}/${slug}/${anchor}`.replace(/\/+/g, '/');
    }
    const localAbs = path.join(sourceDir || '', cleanRel);
    const isDir = cleanRel.endsWith('/') || (sourceDir && fs.existsSync(localAbs) && fs.statSync(localAbs).isDirectory());
    return `${cleanRepo}/${isDir ? 'tree' : 'blob'}/${branch}/${cleanRel.replace(/\/+$/, '')}${anchor}`;
  };
  let inFence = false;
  return String(markdown || '').split('\n').map((line) => {
    if (/^\s*(?:`{3,}|~{3,})/.test(line)) { inFence = !inFence; return line; }
    if (inFence) return line;
    return line
      .replace(/(\[!\[[^\]]*\]\([^)]+\)\]\()([^)\s]+)([^)]*\))/g, (_, p, u, r) => `${p}${mapTarget(u, false)}${r}`)
      .replace(/!\[([^\]]*)\]\(([^)\s]+)([^)]*)\)/g, (_, a, u, r) => `![${a}](${mapTarget(u, true)}${r})`)
      .replace(/(?<!!)\[([^\[\]]*)\]\(([^)\s]+)([^)]*)\)/g, (_, a, u, r) => `[${a}](${mapTarget(u, false)}${r})`)
      .replace(/(<img\b[^>]*?\bsrc=["'])([^"']+)(["'])/gi, (_, p, u, q) => `${p}${mapTarget(u, true)}${q}`)
      .replace(/(<a\b[^>]*?\bhref=["'])([^"']+)(["'])/gi, (_, p, u, q) => `${p}${mapTarget(u, false)}${q}`);
  }).join('\n');
}

export function ingestReadmeAsOverview({
  sourceDir,
  docsDest,
  basePrefix,
  repoUrl,
  branch,
  docsDir = 'docs',
  enableAlerts,
  validSlugs,
  ingestedPages,
  navOrderMap,
}) {
  const readmePath = path.join(sourceDir, 'README.md');
  if (!fs.existsSync(readmePath) || validSlugs.has('overview')) return { ingested: false, hasMermaid: false };
  const raw = fs.readFileSync(readmePath, 'utf-8').replace(/^\uFEFF/, '');
  const { body: rawBody } = splitFrontmatter(raw);
  const rewritten = rewriteReadmeRelativeTargets(stripLeadingBadgeRows(rawBody), {
    sourceDir, repoUrl, branch, docsDir, basePrefix, validSlugs,
  });
  const tmpDest = path.join(docsDest, 'overview.md');
  const hasMermaid = hasMermaidFence(rewritten);
  const rawBodyProcessed = preprocessMkdocs(rewritten, {
    currentRelDir: '.', basePrefix, repoUrl, branch, docsDir: '.', enableAlerts,
    frontmatterTitle: 'Overview', stripDuplicateH1: true,
  });
  let inFence = false;
  const body = rawBodyProcessed.split('\n').map((line) => {
    if (/^\s*(?:```|~~~)/.test(line)) {
      inFence = !inFence;
      return line;
    }
    return !inFence && /^#\s+/.test(line) ? `#${line}` : line;
  }).join('\n');
  const fm = yaml.dump({ title: 'Overview', sidebar: { order: 0 } }, { lineWidth: 120 }).trim();
  fs.mkdirSync(path.dirname(tmpDest), { recursive: true });
  fs.writeFileSync(tmpDest, `---\n${fm}\n---\n\n${body.trimStart()}`, 'utf-8');
  validSlugs.add('overview');
  ingestedPages.unshift({ slug: 'overview', title: 'Overview' });
  navOrderMap.set('overview', 0);
  return { ingested: true, hasMermaid };
}

export function ingestDocsDirectory({
  sourceDir,
  docsSrc,
  docsDest,
  publicDest,
  excludePatterns,
  basePrefix,
  repoUrl,
  branch,
  docsDir,
  enableAlerts,
}) {
  const excludeMatchers = (excludePatterns || []).map((g) => picomatch(g));
  const navOrderMap = new Map();
  const validSlugs = new Set();
  const ingestedPages = [];
  let hasIndex = false;
  let hasMermaid = false;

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
          const { navOrder, title, hasMermaid: fileHasMermaid } = normalizeMarkdownFile(full, dest, {
            currentRelDir: path.posix.dirname(relFromDocs),
            basePrefix,
            repoUrl,
            branch,
            docsDir,
            enableAlerts,
          });
          if (fileHasMermaid) hasMermaid = true;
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

  return { navOrderMap, validSlugs, ingestedPages, hasIndex, hasMermaid };
}

export function escapeMdxAttr(str) {
  return String(str || '').replace(/"/g, '&quot;');
}

export function validateCtaLink(href, validSlugs, basePrefix, label) {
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

export function buildSplashIndex({ title, tagline, badges, actions, features, quickLinks, hasLogo, logoSrc }) {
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

export function buildDocsFallbackIndex({ title, description, pages, basePrefix, repoUrl }) {
  const fm = { title, description };
  const list = pages
    .map((p) => `- [${p.title}](${basePrefix}/${p.slug}/)`.replace(/\/+/g, '/'))
    .join('\n');
  const body = list
    ? `${description}\n\n## Documentation\n\n${list}\n`
    : `${description}\n\nSee the [GitHub repository](${repoUrl}) for source code and details.\n`;
  return `---\n${yaml.dump(fm, { lineWidth: 120 }).trim()}\n---\n\n${body}`;
}

function describePageCard(slug, title) {
  const s = slug.toLowerCase();
  if (s === 'overview') return { icon: 'open-book', body: 'Complete README overview, features, and quick-start instructions.' };
  if (s === 'preview') return { icon: 'laptop', body: 'Explore the interactive Web UI live in your browser with mock data.' };
  if (s.includes('install')) return { icon: 'rocket', body: 'Step-by-step setup and installation guide.' };
  if (s.includes('config')) return { icon: 'setting', body: 'Options, parameters, and recommended configuration.' };
  if (s === 'changelog') return { icon: 'list-format', body: 'Version history, release highlights, and upgrade notes.' };
  if (s === 'security') return { icon: 'warning', body: 'Supported versions and vulnerability reporting policy.' };
  return { icon: 'document', body: `Documentation for ${title}.` };
}

function buildAutoBadges(ctx, sourceDir) {
  const badges = [];
  if (ctx.version) badges.push({ label: 'Version', value: `v${String(ctx.version).replace(/^v/i, '')}` });
  const typeMap = {
    'ha-integration': ['HACS', 'HA Integration'],
    'ha-addon': ['Home Assistant', 'Add-on'],
    'jellyfin-plugin': ['Jellyfin', 'Plugin'],
    go: ['Stack', 'Go'],
    flutter: ['Stack', 'Flutter'],
    python: ['Stack', 'Python'],
  };
  if (typeMap[ctx.detectedType]) badges.push({ label: typeMap[ctx.detectedType][0], value: typeMap[ctx.detectedType][1] });
  if (fs.existsSync(path.join(sourceDir || '', 'LICENSE'))) badges.push({ label: 'License', value: 'Open Source' });
  return badges;
}

export function writeIndexMdx({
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
}) {
  const hasStructuredSplash = Boolean(yml.hero || splashFeatures.length > 0 || quickLinks.length > 0);
  const prefixBase = (raw) => {
    if (!raw || typeof raw !== 'string' || !raw.startsWith('/') || raw.startsWith('//') || !basePrefix) return raw;
    if (raw === basePrefix || raw.startsWith(`${basePrefix}/`)) return raw;
    return `${basePrefix}${raw}`.replace(/\/+/g, '/');
  };
  const pageHref = (slug) => `${basePrefix}/${slug}/`.replace(/\/+/g, '/');

  if (hasStructuredSplash) {
    const actions = (yml.hero?.actions || []).map((a) => ({ ...a, link: prefixBase(a.link) }));
    const normalizedFeatures = splashFeatures.map((f) => (f.link ? { ...f, link: prefixBase(f.link) } : { ...f }));
    const normalizedQuickLinks = quickLinks.map((q) => ({ ...q, href: prefixBase(q.href) }));
    if (previewResult.enabled && !actions.some((a) => a.link && a.link.includes('/preview'))) {
      actions.splice(Math.min(1, actions.length), 0, {
        text: 'Live UI Preview',
        link: pageHref('preview'),
        variant: 'secondary',
      });
    }
    if (actions.length === 0) {
      const firstSlug = ingestedPages[0]?.slug || '';
      if (firstSlug) actions.push({ text: 'Get Started', link: pageHref(firstSlug), variant: 'primary' });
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
    return;
  }

  // Modern auto-generated Starlight splash page (replaces bare fallback list)
  const prioritySlugs = ['getting_started', 'installation', 'overview', 'configuration'];
  const primarySlug = prioritySlugs.find((s) => validSlugs.has(s)) || ingestedPages[0]?.slug || '';
  const actions = [];
  if (primarySlug) actions.push({ text: 'Get Started', link: pageHref(primarySlug), variant: 'primary' });
  if (previewResult.enabled) actions.push({ text: 'Live UI Preview', link: pageHref('preview'), variant: 'secondary' });
  actions.push({ text: 'GitHub', link: ctx.repoUrl, variant: 'minimal', external: true });

  const orderedCards = [...ingestedPages]
    .sort((a, b) => {
      const rank = (s) => (s === 'overview' ? 0 : s === 'preview' ? 1 : s.includes('install') || s === 'getting_started' ? 2 : s.includes('config') ? 3 : s === 'changelog' ? 8 : s === 'security' ? 9 : 5);
      return rank(a.slug) - rank(b.slug);
    })
    .slice(0, 6)
    .map((p) => ({ title: p.title, ...describePageCard(p.slug, p.title), link: pageHref(p.slug) }));

  const autoSplash = buildSplashIndex({
    title: resolvedTitle,
    tagline: resolvedDescription,
    badges: buildAutoBadges(ctx, ''),
    actions,
    features: orderedCards,
    quickLinks: [],
    hasLogo: Boolean(logoRelFromContent),
    logoSrc: logoRelFromContent,
  });
  fs.writeFileSync(path.join(docsDest, 'index.mdx'), autoSplash, 'utf-8');
}

export function computeSidebar(docsDest, sidebarOrder, navOrderMap = new Map()) {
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
