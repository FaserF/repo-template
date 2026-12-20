/**
 * MkDocs / GitHub-flavored Markdown preprocessing helpers for FaserF Pages Engine.
 * All transforms respect fenced code blocks and are safe to run standalone or in tests.
 */

import path from 'node:path';

export const GITHUB_ALERT_MAP = {
  NOTE: 'note',
  TIP: 'tip',
  IMPORTANT: 'caution',
  WARNING: 'caution',
  CAUTION: 'danger',
};

export const MKDOCS_ADMONITION_MAP = {
  note: 'note',
  info: 'note',
  abstract: 'note',
  summary: 'note',
  tldr: 'note',
  quote: 'note',
  cite: 'note',
  tip: 'tip',
  hint: 'tip',
  success: 'tip',
  check: 'tip',
  done: 'tip',
  example: 'tip',
  help: 'tip',
  question: 'tip',
  faq: 'tip',
  important: 'caution',
  warning: 'caution',
  attention: 'caution',
  caution: 'caution',
  danger: 'danger',
  error: 'danger',
  failure: 'danger',
  fail: 'danger',
  missing: 'danger',
  bug: 'danger',
};

const ICON_SHORTCODE_RE = /:(?:fontawesome-(?:solid|regular|brands)|material|octicons)-[a-z0-9-]+:/gi;
const GITHUB_SPECIAL_PATH_RE = /^(?:security\/advisories(?:\/.*)?|issues(?:\/.*)?|pulls(?:\/.*)?|releases(?:\/.*)?|discussions(?:\/.*)?|actions(?:\/.*)?|wiki(?:\/.*)?|blob\/.*|tree\/.*)$/i;

export function normalizeTitle(value) {
  return String(value || '')
    .replace(ICON_SHORTCODE_RE, '')
    .replace(/`([^`]*)`/g, '$1')
    .replace(/\*\*([^*]+)\*\*/g, '$1')
    .replace(/\*([^*]+)\*/g, '$1')
    .replace(/_([^_]+)_/g, '$1')
    .replace(/\[([^\]]+)\]\([^)]+\)/g, '$1')
    .replace(/\{:?[^}\n]+\}/g, '')
    .replace(/<[^>]+>/g, '')
    .replace(/[\u{1F300}-\u{1FAFF}\u{2600}-\u{27BF}]/gu, '')
    .replace(/\s+/g, ' ')
    .trim()
    .toLowerCase();
}

export function resolveEco({ eco = '', repo = '', repoType = '' } = {}) {
  const explicit = String(eco || '').trim().toLowerCase();
  if (['ha', 'jellyfin', 'infra', 'app'].includes(explicit)) return explicit;

  const r = String(repo || '').trim().toLowerCase();
  const t = String(repoType || '').trim().toLowerCase();

  if (/^(?:ha|hass)-/.test(r) || t === 'ha-integration' || t === 'ha-addon') return 'ha';
  if (/jellyfin|^emby-/.test(r) || t === 'jellyfin-plugin') return 'jellyfin';
  if (/shielddns/.test(r) || t === 'go' || t === 'docker-stack') return 'infra';
  return 'app';
}

export function shortenSidebarLabel(label, maxLen = 40) {
  const clean = String(label || '')
    .replace(ICON_SHORTCODE_RE, '')
    .replace(/`([^`]*)`/g, '$1')
    .replace(/\s+/g, ' ')
    .trim();
  if (clean.length <= maxLen) return clean;
  const sliced = clean.slice(0, maxLen - 1);
  const lastSpace = sliced.lastIndexOf(' ');
  const cut = lastSpace >= Math.floor(maxLen * 0.5) ? sliced.slice(0, lastSpace) : sliced;
  return `${cut.replace(/[\s\-–—,;:]+$/, '')}…`;
}

function escapeHtmlAttr(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

function stripInlineCodeSegments(line, transformFn) {
  const parts = line.split(/(`[^`]*`)/g);
  return parts
    .map((part, idx) => (idx % 2 === 1 ? part : transformFn(part)))
    .join('');
}

function forEachOutsideCodeFences(markdown, transformBlock) {
  const lines = markdown.replace(/\r\n/g, '\n').split('\n');
  const out = [];
  let buffer = [];
  let fence = null;

  const flush = () => {
    if (buffer.length > 0) {
      out.push(transformBlock(buffer.join('\n')));
      buffer = [];
    }
  };

  for (const line of lines) {
    const mFence = line.match(/^\s*(`{3,}|~{3,})/);
    if (mFence) {
      const marker = mFence[1];
      if (!fence) {
        flush();
        fence = marker[0];
        out.push(line);
      } else if (marker[0] === fence && /^\s*(`{3,}|~{3,})\s*$/.test(line)) {
        fence = null;
        out.push(line);
      } else {
        out.push(line);
      }
      continue;
    }
    if (fence) {
      out.push(line);
    } else {
      buffer.push(line);
    }
  }
  flush();
  return out.join('\n');
}

function dedentLines(lines) {
  const nonEmpty = lines.filter((l) => l.trim().length > 0);
  if (nonEmpty.length === 0) return lines.map(() => '');
  let minIndent = Infinity;
  for (const l of nonEmpty) {
    const m = l.match(/^(?: {1,4}|\t)/);
    if (!m) {
      minIndent = 0;
      break;
    }
    const width = m[0] === '\t' ? 4 : m[0].length;
    if (width < minIndent) minIndent = width;
  }
  if (!Number.isFinite(minIndent) || minIndent === 0) return lines;
  return lines.map((l) => {
    if (l.startsWith('\t')) return l.slice(1);
    return l.slice(Math.min(minIndent, l.match(/^ */)[0].length));
  });
}

export function convertGithubAlerts(markdown) {
  return forEachOutsideCodeFences(markdown, (chunk) => {
    const lines = chunk.split('\n');
    const out = [];
    let i = 0;
    while (i < lines.length) {
      const line = lines[i];
      const m = line.match(/^\s*>\s*\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*(.*)$/i);
      const legacy = !m && line.match(/^\s*>\s*\*\*(NOTE|TIP|IMPORTANT|WARNING|CAUTION):?\*\*:?\s*(.*)$/i);
      const hit = m || legacy;
      if (hit) {
        const rawType = hit[1].toUpperCase();
        const kind = GITHUB_ALERT_MAP[rawType] || 'note';
        const titleSuffix = rawType === 'IMPORTANT' ? '[Important]' : '';
        const body = [];
        if (hit[2].trim()) body.push(hit[2].trim());
        i += 1;
        while (i < lines.length && /^\s*>/.test(lines[i])) {
          body.push(lines[i].replace(/^\s*>\s?/, ''));
          i += 1;
        }
        out.push(`:::${kind}${titleSuffix}`);
        out.push(...body);
        out.push(':::');
        continue;
      }
      out.push(line);
      i += 1;
    }
    return out.join('\n');
  });
}

export function convertMkdocsAdmonitions(markdown) {
  return forEachOutsideCodeFences(markdown, (chunk) => {
    const lines = chunk.split('\n');
    const out = [];
    let i = 0;
    while (i < lines.length) {
      const line = lines[i];
      const m = line.match(/^(!!!|\?\?\?\+?)\s+([a-zA-Z0-9_-]+)(?:\s+"([^"]*)")?\s*$/);
      if (m) {
        const marker = m[1];
        const rawType = m[2].toLowerCase();
        const customTitle = m[3] !== undefined ? m[3].trim() : '';
        const kind = MKDOCS_ADMONITION_MAP[rawType] || 'note';
        const defaultTitle = rawType.charAt(0).toUpperCase() + rawType.slice(1);
        const title = customTitle || defaultTitle;

        const bodyLines = [];
        i += 1;
        while (i < lines.length) {
          const next = lines[i];
          if (next.trim() === '') {
            // Keep blank lines only if followed by indented content
            let j = i + 1;
            while (j < lines.length && lines[j].trim() === '') j += 1;
            if (j < lines.length && /^(?: {2,}|\t)/.test(lines[j])) {
              bodyLines.push('');
              i += 1;
              continue;
            }
            break;
          }
          if (/^(?: {2,}|\t)/.test(next)) {
            bodyLines.push(next);
            i += 1;
            continue;
          }
          break;
        }

        const dedented = dedentLines(bodyLines);
        if (marker === '!!!') {
          const header = customTitle ? `:::${kind}[${customTitle}]` : `:::${kind}`;
          out.push(header);
          out.push(...dedented);
          out.push(':::');
        } else {
          const isOpen = marker === '???+';
          out.push(`<details class="faserf-collapsible faserf-collapsible--${kind}"${isOpen ? ' open' : ''}>`);
          out.push(`<summary>${escapeHtmlAttr(title)}</summary>`);
          out.push('');
          out.push(...dedented);
          out.push('');
          out.push('</details>');
        }
        continue;
      }
      out.push(line);
      i += 1;
    }
    return out.join('\n');
  });
}

export function convertAttrListsAndIcons(markdown) {
  return forEachOutsideCodeFences(markdown, (chunk) => {
    const lines = chunk.split('\n');
    const out = lines.map((line) => {
      // Strip standalone Kramdown attribute lines
      if (/^[ \t]*(?:>[ \t]*|-[ \t]*)?\{:[^}\n]+\}[ \t]*$/.test(line)) {
        return '';
      }
      return stripInlineCodeSegments(line, (seg) => {
        // Convert [Label](href){ .md-button .md-button--primary }
        let s = seg.replace(
          /\[([^\]]+)\]\(([^)\s]+)\)\s*\{:?\s*([^}\n]+)\s*\}/g,
          (full, label, href, attrs) => {
            if (!/\.md-button\b/.test(attrs)) {
              return `[${label}](${href})`;
            }
            const isPrimary = /\.md-button--primary\b/.test(attrs);
            const cls = isPrimary ? 'faserf-md-button faserf-md-button--primary' : 'faserf-md-button';
            const cleanLabel = label.replace(ICON_SHORTCODE_RE, '').replace(/\s+/g, ' ').trim();
            return `<a class="${cls}" href="${escapeHtmlAttr(href)}">${cleanLabel}</a>`;
          }
        );
        // Remove MkDocs Material / FontAwesome / Octicons icon shortcodes
        s = s.replace(new RegExp(`${ICON_SHORTCODE_RE.source}\\s*`, 'gi'), '');
        // Strip trailing attr lists on headings / paragraphs ({: #anchor } or { #anchor })
        s = s.replace(/[ \t]*\{(?::|\s*#|\s*\.)[^}\n]+\}[ \t]*$/g, '');
        return s;
      });
    });
    return out.join('\n');
  });
}

export function rewriteRepoRelativeLinks(
  markdown,
  { currentRelDir = '.', basePrefix = '', repoUrl = '', branch = 'main', docsDir = 'docs' } = {}
) {
  const cleanRepoUrl = String(repoUrl || '').replace(/\/+$/, '');
  const cleanDocsDir = String(docsDir || 'docs').replace(/^\/+|\/+$/g, '');

  return forEachOutsideCodeFences(markdown, (chunk) =>
    chunk.replace(/(?<!\!)\[([^\]]+)\]\(([^)]+)\)/g, (full, label, rawHref) => {
      const trimmed = rawHref.trim();
      if (/^(?:mailto:|tel:|#|javascript:|data:)/i.test(trimmed)) return full;

      // Normalize same-site GitHub Pages *.html links
      if (cleanRepoUrl && basePrefix) {
        const escapedBase = basePrefix.replace(/[.*+?^${}()|[\]\\]/g, '\\$&');
        const ghPagesRe = new RegExp(`^https?://[^/]+${escapedBase}/([^)#]+\\.html)(#.*)?$`, 'i');
        const mPages = trimmed.match(ghPagesRe);
        if (mPages) {
          const slug = mPages[1].replace(/\.html$/i, '').replace(/(^|\/)index$/i, '').toLowerCase();
          const anchor = mPages[2] || '';
          return `[${label}](${(slug ? `${basePrefix}/${slug}/` : `${basePrefix}/`).replace(/\/+/g, '/')}${anchor})`;
        }
      }

      if (/^https?:/i.test(trimmed)) return full;

      // Absolute path starting with basePrefix and ending in .html
      if (trimmed.startsWith('/')) {
        if (basePrefix && trimmed.startsWith(`${basePrefix}/`) && /\.html(#|$)/i.test(trimmed)) {
          const [rawPath, hashPart] = trimmed.slice(basePrefix.length).split('#');
          const slug = rawPath.replace(/\.html$/i, '').replace(/(^|\/)index$/i, '').replace(/^\/+|\/+$/g, '').toLowerCase();
          const anchor = hashPart ? `#${hashPart}` : '';
          return `[${label}](${(slug ? `${basePrefix}/${slug}/` : `${basePrefix}/`).replace(/\/+/g, '/')}${anchor})`;
        }
        return full;
      }

      const [rawPath, hashPart] = trimmed.split('#');
      const anchor = hashPart ? `#${hashPart}` : '';
      const normDir = currentRelDir && currentRelDir !== '.' ? currentRelDir : '';
      const fromDocs = path.posix.normalize(path.posix.join(normDir || '.', rawPath));

      // Escapes docs/ directory -> rewrite to GitHub repo URL
      if (fromDocs.startsWith('..') && cleanRepoUrl) {
        const fromRepo = path.posix.normalize(path.posix.join(cleanDocsDir || '.', normDir || '.', rawPath)).replace(/^\.\//, '');
        const strippedUp = fromRepo.replace(/^(?:\.\.\/)+/, '');
        if (!fromRepo.startsWith('..')) {
          if (GITHUB_SPECIAL_PATH_RE.test(fromRepo)) {
            return `[${label}](${cleanRepoUrl}/${fromRepo}${anchor})`;
          }
          return `[${label}](${cleanRepoUrl}/blob/${branch}/${fromRepo}${anchor})`;
        }
        if (GITHUB_SPECIAL_PATH_RE.test(strippedUp)) {
          return `[${label}](${cleanRepoUrl}/${strippedUp}${anchor})`;
        }
      }

      // Internal markdown / html links inside docs/
      if (/\.(mdx?|html)$/i.test(rawPath)) {
        let slug = fromDocs
          .replace(/^\.\//, '')
          .replace(/\.(mdx?|html)$/i, '')
          .replace(/(^|\/)index$/i, '')
          .toLowerCase();
        slug = slug.replace(/^\/+|\/+$/g, '');
        const target = slug ? `${basePrefix}/${slug}/${anchor}` : `${basePrefix}/${anchor}`;
        return `[${label}](${target.replace(/\/+/g, '/')})`;
      }

      return full;
    })
  );
}

export function rewriteRelativeImagePaths(markdown, currentRelDir = '.', basePrefix = '') {
  const normDir = currentRelDir && currentRelDir !== '.' ? currentRelDir : '';
  const resolveSrc = (src) => {
    const trimmed = src.trim();
    if (/^(?:https?:|data:|\/|#)/i.test(trimmed)) return trimmed;
    const resolved = path.posix.normalize(path.posix.join(normDir || '.', trimmed)).replace(/^\.\//, '');
    if (resolved.startsWith('..')) return trimmed;
    return `${basePrefix}/${resolved}`.replace(/\/+/g, '/');
  };

  return forEachOutsideCodeFences(markdown, (chunk) => {
    let s = chunk.replace(/!\[([^\]]*)\]\(([^)\s]+)(\s+"[^"]*")?\)/g, (full, alt, src, titlePart = '') => {
      const next = resolveSrc(src);
      return next === src ? full : `![${alt}](${next}${titlePart})`;
    });
    s = s.replace(/(<img\b[^>]*?\bsrc=["'])([^"']+)(["'])/gi, (full, pre, src, post) => {
      const next = resolveSrc(src);
      return next === src ? full : `${pre}${next}${post}`;
    });
    return s;
  });
}

export function stripLeadingDuplicateH1(markdown, frontmatterTitle) {
  const normFm = normalizeTitle(frontmatterTitle);
  const trimmed = markdown.replace(/^\s+/, '');
  const m = trimmed.match(/^#[ \t]+(.+?)(?:[ \t]+#+)?[ \t]*(?:\n|$)/);
  if (!m) return markdown;
  if (!normFm || normalizeTitle(m[1]) === normFm) {
    return trimmed.slice(m[0].length).replace(/^\n+/, '');
  }
  return markdown;
}

export function preprocessMkdocs(
  markdown,
  {
    currentRelDir = '.',
    basePrefix = '',
    repoUrl = '',
    branch = 'main',
    docsDir = 'docs',
    enableAlerts = true,
    frontmatterTitle = '',
    stripDuplicateH1 = true,
  } = {}
) {
  let body = markdown.replace(/^\uFEFF/, '').replace(/\r\n/g, '\n');
  // Strip repo-template / marketplace markers
  body = body.replace(/^[ \t]*<!--\s*(?:readme:[a-z0-9-]+|ha-marketplace:exclude-(?:start|end))\s*-->[ \t]*\n?/gim, '');
  // Strip Jekyll Liquid raw tags
  body = body.replace(/^[ \t]*\{%-?\s*(?:raw|endraw)\s*-?%\}[ \t]*\n?/gm, '');

  if (enableAlerts) body = convertGithubAlerts(body);
  body = convertMkdocsAdmonitions(body);
  body = rewriteRepoRelativeLinks(body, { currentRelDir, basePrefix, repoUrl, branch, docsDir });
  body = rewriteRelativeImagePaths(body, currentRelDir, basePrefix);
  body = convertAttrListsAndIcons(body);

  // Map non-standard code fence languages to Expressive Code supported aliases
  body = body.replace(/^([ \t]*```)(env|dotenv)\b/gim, '$1ini');
  body = body.replace(/^([ \t]*```)(path|tree|output)\b/gim, '$1txt');

  if (stripDuplicateH1 && frontmatterTitle) {
    body = stripLeadingDuplicateH1(body, frontmatterTitle);
  }
  return body;
}
