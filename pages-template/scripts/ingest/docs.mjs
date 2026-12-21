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

export function normalizeMarkdownFile(srcPath, destPath, opts) {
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
            repoUrl,
            branch,
            docsDir,
            enableAlerts,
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

  return { navOrderMap, validSlugs, ingestedPages, hasIndex };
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
    return;
  }

  const docIndex = buildDocsFallbackIndex({
    title: resolvedTitle,
    description: resolvedDescription,
    pages: ingestedPages,
    basePrefix,
    repoUrl: ctx.repoUrl,
  });
  fs.writeFileSync(path.join(docsDest, 'index.mdx'), docIndex, 'utf-8');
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
