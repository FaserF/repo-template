/**
 * Dynamically builds a modern, MDX-safe Changelog timeline page from GitHub Releases,
 * with graceful fallback to CHANGELOG.md when offline or when no releases exist.
 */

import fs from 'node:fs';
import path from 'node:path';
import { preprocessMkdocs } from '../src/plugins/mkdocs-preprocess.mjs';

export function escapeMdxText(md) {
  // Escape JSX-sensitive characters ({, }, <) outside fenced code blocks and inline code.
  const lines = String(md || '').replace(/\r\n/g, '\n').split('\n');
  const out = [];
  let inFence = false;
  for (const line of lines) {
    if (/^\s*(```|~~~)/.test(line)) {
      inFence = !inFence;
      out.push(line);
      continue;
    }
    if (inFence) {
      out.push(line);
      continue;
    }
    // Strip raw <details>/<summary> HTML tags from release notes so they render cleanly in MDX
    if (/^\s*<\/?(?:details|summary)(?:\s[^>]*)?>\s*$/i.test(line)) {
      continue;
    }
    // Split on inline backtick code spans
    const parts = line.split(/(`[^`]*`)/g);
    for (let i = 0; i < parts.length; i += 2) {
      parts[i] = parts[i]
        .replace(/&/g, '&amp;')
        .replace(/</g, '&lt;')
        .replace(/>/g, '&gt;')
        .replace(/\{/g, '&#123;')
        .replace(/\}/g, '&#125;');
    }
    out.push(parts.join(''));
  }
  return out.join('\n');
}

function escapeHtmlAttr(val) {
  return String(val || '')
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

export async function fetchGitHubReleases(repoSlug, token = '', { perPage = 30, timeoutMs = 8000 } = {}) {
  if (!repoSlug || !repoSlug.includes('/')) return [];
  const url = `https://api.github.com/repos/${repoSlug}/releases?per_page=${perPage}`;
  const headers = {
    Accept: 'application/vnd.github+json',
    'User-Agent': 'faserf-pages-template/5',
  };
  if (token) headers.Authorization = `Bearer ${token}`;

  const ctrl = new AbortController();
  const timer = setTimeout(() => ctrl.abort(), timeoutMs);
  try {
    const res = await fetch(url, { headers, signal: ctrl.signal });
    if (!res.ok) return [];
    const data = await res.json();
    if (!Array.isArray(data)) return [];
    return data
      .filter((r) => r && !r.draft && (r.tag_name || r.name))
      .sort((a, b) => {
        const da = Date.parse(a.published_at || a.created_at || 0) || 0;
        const db = Date.parse(b.published_at || b.created_at || 0) || 0;
        return db - da;
      });
  } catch {
    return [];
  } finally {
    clearTimeout(timer);
  }
}

export function renderReleaseBodyMarkdown(rawBody, opts = {}) {
  const preprocessed = preprocessMkdocs(String(rawBody || '').trim(), {
    currentRelDir: '.',
    basePrefix: opts.basePrefix || '',
    repoUrl: opts.repoUrl || '',
    branch: opts.branch || 'main',
    docsDir: '.',
    enableAlerts: false,
    title: '',
  });
  // Convert GitHub-style > [!NOTE] lines cleanly so escaped > doesn't show literally
  const cleanedPre = preprocessed.replace(/^\s*>\s*\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*$/gim, '**$1**').replace(/^\s*>\s?/gm, '');

  // Demote h1/h2 inside release notes to h3/h4 so each release card owns a single h2 heading
  const lines = cleanedPre.replace(/\r\n/g, '\n').split('\n');
  let inFence = false;
  const demoted = lines.map((line) => {
    if (/^\s*(```|~~~)/.test(line)) {
      inFence = !inFence;
      return line;
    }
    if (inFence) return line;
    const m = line.match(/^(#{1,3})\s+(.*)$/);
    if (m) {
      const level = Math.min(m[1].length + 2, 5);
      return `${'#'.repeat(level)} ${m[2]}`;
    }
    return line;
  });

  return escapeMdxText(demoted.join('\n').trim());
}

export function buildChangelogMdx({
  releases = [],
  repoSlug = '',
  repoUrl = '',
  basePrefix = '',
  branch = 'main',
  fallbackMarkdown = '',
}) {
  const fm = [
    '---',
    'title: Changelog',
    'description: Automatically synced release history and version notes.',
    'tableOfContents:',
    '  minHeadingLevel: 2',
    '  maxHeadingLevel: 2',
    '---',
    '',
  ].join('\n');

  if (!Array.isArray(releases) || releases.length === 0) {
    const clean = fallbackMarkdown
      ? escapeMdxText(fallbackMarkdown.trim())
      : 'No releases published yet.';
    return `${fm}${clean}\n`;
  }

  const latest = releases[0];
  const latestTag = latest.tag_name || latest.name || 'latest';
  const latestDate = (latest.published_at || latest.created_at || '').slice(0, 10) || '—';
  const releasesUrl = repoUrl
    ? `${repoUrl.replace(/\/$/, '')}/releases`
    : `https://github.com/${repoSlug}/releases`;

  const summary = [
    '<div class="faserf-changelog-summary" data-faserf-changelog-dynamic="true">',
    '  <div class="faserf-changelog-stat">',
    '    <span class="faserf-changelog-stat__label">Latest Release</span>',
    `    <span class="faserf-changelog-stat__value">${escapeHtmlAttr(latestTag)}</span>`,
    '  </div>',
    '  <div class="faserf-changelog-stat">',
    '    <span class="faserf-changelog-stat__label">Published</span>',
    `    <span class="faserf-changelog-stat__value">${escapeHtmlAttr(latestDate)}</span>`,
    '  </div>',
    '  <div class="faserf-changelog-stat">',
    '    <span class="faserf-changelog-stat__label">Releases Shown</span>',
    `    <span class="faserf-changelog-stat__value">${releases.length}</span>`,
    '  </div>',
    `  <a class="faserf-md-button faserf-md-button--primary" href="${escapeHtmlAttr(releasesUrl)}" target="_blank" rel="noopener noreferrer">All GitHub Releases ↗</a>`,
    '</div>',
    '',
  ].join('\n');

  const cards = releases.map((rel, idx) => {
    const tag = rel.tag_name || rel.name || `release-${idx + 1}`;
    const date = (rel.published_at || rel.created_at || '').slice(0, 10);
    const isLatest = idx === 0 && !rel.prerelease;
    const isPre = Boolean(rel.prerelease);
    const assetCount = Array.isArray(rel.assets) ? rel.assets.length : 0;
    const htmlUrl = rel.html_url || releasesUrl;

    const badges = [];
    if (isLatest) badges.push('<span class="faserf-release-badge faserf-release-badge--latest">Latest</span>');
    if (isPre) badges.push('<span class="faserf-release-badge faserf-release-badge--pre">Pre-release</span>');
    if (date) badges.push(`<span class="faserf-release-date">${escapeHtmlAttr(date)}</span>`);

    const bodyMd = renderReleaseBodyMarkdown(rel.body || '_Maintenance and updates._', {
      basePrefix,
      repoUrl,
      branch,
    });

    const assetPill =
      assetCount > 0
        ? `<span class="faserf-release-assets">${assetCount} asset${assetCount === 1 ? '' : 's'}</span>`
        : '';

    return [
      `<article class="faserf-release-card${isLatest ? ' is-latest' : ''}">`,
      '  <div class="faserf-release-card__dot" aria-hidden="true"></div>',
      '  <header class="faserf-release-card__head">',
      '',
      `## ${escapeMdxText(tag)}`,
      '',
      `    <div class="faserf-release-card__meta">${badges.join(' ')}</div>`,
      '  </header>',
      '  <div class="faserf-release-card__body">',
      '',
      bodyMd,
      '',
      '  </div>',
      '  <div class="faserf-release-card__foot">',
      `    <a href="${escapeHtmlAttr(htmlUrl)}" target="_blank" rel="noopener noreferrer">View release on GitHub ↗</a>`,
      `    ${assetPill}`,
      '  </div>',
      '</article>',
      '',
    ].join('\n');
  });

  const timeline = ['<div class="faserf-changelog-timeline">', '', ...cards, '</div>', ''].join('\n');

  return `${fm}${summary}\n${timeline}`;
}

export async function generateDynamicChangelogFile({
  sourceDir,
  docsDest,
  repoSlug,
  repoUrl,
  basePrefix,
  branch,
  token = process.env.GITHUB_TOKEN || '',
}) {
  const releases = await fetchGitHubReleases(repoSlug, token);
  const changelogSrc = path.join(sourceDir, 'CHANGELOG.md');
  let fallbackMarkdown = '';
  if (fs.existsSync(changelogSrc)) {
    const raw = fs.readFileSync(changelogSrc, 'utf-8');
    fallbackMarkdown = preprocessMkdocs(raw, {
      currentRelDir: '.',
      basePrefix,
      repoUrl,
      branch,
      docsDir: '.',
      enableAlerts: false,
      title: 'Changelog',
    });
  }

  if (releases.length === 0 && !fallbackMarkdown) {
    return false;
  }

  const mdx = buildChangelogMdx({
    releases,
    repoSlug,
    repoUrl,
    basePrefix,
    branch,
    fallbackMarkdown,
  });

  const outFile = path.join(docsDest, 'changelog.mdx');
  fs.writeFileSync(outFile, mdx, 'utf-8');
  return true;
}
