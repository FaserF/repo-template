/**
 * Shared zero-dependency Markdown & docs preprocessing helpers for @faserf/astro-ui,
 * pages-template, and website-template. All transforms respect fenced code blocks.
 */

export const ICON_SHORTCODE_RE =
  /:(?:fontawesome-(?:solid|regular|brands)|material|octicons)-[a-z0-9-]+:/gi;

export const GITHUB_ALERT_MAP = {
  NOTE: 'note',
  TIP: 'tip',
  IMPORTANT: 'caution',
  WARNING: 'caution',
  CAUTION: 'danger',
};

export function escapeHtmlAttr(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/"/g, '&quot;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;');
}

export function forEachOutsideCodeFences(markdown, transformBlock) {
  const lines = String(markdown || '').replace(/\r\n/g, '\n').split('\n');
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

function parseSimpleYamlFrontmatter(raw) {
  const data = {};
  for (const line of raw.split('\n')) {
    const m = line.match(/^([A-Za-z0-9_-]+)\s*:\s*(.*)$/);
    if (!m) continue;
    const key = m[1];
    let val = m[2].trim();
    if (
      (val.startsWith('"') && val.endsWith('"')) ||
      (val.startsWith("'") && val.endsWith("'"))
    ) {
      val = val.slice(1, -1);
    } else if (/^-?\d+(?:\.\d+)?$/.test(val)) {
      val = Number(val);
    } else if (val === 'true' || val === 'false') {
      val = val === 'true';
    }
    data[key] = val;
  }
  return data;
}

export function splitFrontmatter(markdown, parseYaml) {
  const norm = String(markdown || '').replace(/^\uFEFF/, '').replace(/\r\n/g, '\n');
  if (!norm.startsWith('---\n')) return { data: {}, body: norm };
  const end = norm.indexOf('\n---\n', 4);
  if (end === -1) return { data: {}, body: norm };
  const rawYaml = norm.slice(4, end);
  const body = norm.slice(end + 5);
  try {
    const parsed =
      typeof parseYaml === 'function' ? parseYaml(rawYaml) : parseSimpleYamlFrontmatter(rawYaml);
    return { data: parsed && typeof parsed === 'object' ? parsed : {}, body };
  } catch {
    return { data: {}, body };
  }
}

export function normalizeHeadingTitle(value) {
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

export function deriveDocTitle(filePath, fmData = {}, body = '', fallbackIndexTitle = 'Home') {
  if (fmData && fmData.title) return String(fmData.title).trim();
  const h1 = String(body || '').match(/^#\s+(.+)$/m);
  if (h1) {
    return h1[1]
      .replace(new RegExp(`${ICON_SHORTCODE_RE.source}\\s*`, 'gi'), '')
      .replace(/[*_`]/g, '')
      .replace(/\{:?[^}\n]+\}/g, '')
      .trim();
  }
  const baseName = String(filePath || '')
    .split(/[\\/]/)
    .pop()
    ?.replace(/\.[^.]+$/, '') || '';
  if (baseName.toLowerCase() === 'index') return fallbackIndexTitle;
  return baseName.replace(/[-_]+/g, ' ').replace(/\b\w/g, (c) => c.toUpperCase());
}

export function stripLeadingDuplicateH1(markdown, frontmatterTitle, { stripAny = false } = {}) {
  const normFm = normalizeHeadingTitle(frontmatterTitle);
  const src = String(markdown || '');
  const trimmed = src.replace(/^\s+/, '');
  const m = trimmed.match(/^#[ \t]+(.+?)(?:[ \t]+#+)?[ \t]*(?:\n|$)/);
  if (!m) return src;
  const h1Norm = normalizeHeadingTitle(m[1]);
  if (stripAny || !normFm || h1Norm === normFm) {
    return trimmed.slice(m[0].length).replace(/^\n+/, '');
  }
  return src;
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

export function convertGithubAlerts(
  markdown,
  { format = 'starlight', alertMap = GITHUB_ALERT_MAP, classPrefix = 'wt-alert', allowLegacyBold = true } = {},
) {
  return forEachOutsideCodeFences(markdown, (chunk) => {
    const lines = chunk.split('\n');
    const out = [];
    let i = 0;
    while (i < lines.length) {
      const line = lines[i];
      const m = line.match(/^\s*>\s*\[!(NOTE|TIP|IMPORTANT|WARNING|CAUTION)\]\s*(.*)$/i);
      const legacy =
        !m &&
        allowLegacyBold &&
        line.match(/^\s*>\s*\*\*(NOTE|TIP|IMPORTANT|WARNING|CAUTION):?\*\*:?\s*(.*)$/i);
      const hit = m || legacy;
      if (hit) {
        const rawType = hit[1].toUpperCase();
        const bodyLines = [];
        if (hit[2].trim()) bodyLines.push(hit[2].trim());
        i += 1;
        while (i < lines.length && /^\s*>/.test(lines[i])) {
          bodyLines.push(lines[i].replace(/^\s*>\s?/, ''));
          i += 1;
        }
        if (format === 'html') {
          const kind = rawType.toLowerCase();
          out.push(`<aside class="${classPrefix} ${classPrefix}--${kind}" role="note">`);
          out.push(`<span class="${classPrefix}__title">${rawType}</span>`);
          out.push('');
          out.push(...bodyLines);
          out.push('');
          out.push('</aside>');
        } else {
          const kind = alertMap[rawType] || 'note';
          const titleSuffix = rawType === 'IMPORTANT' ? '[Important]' : '';
          out.push(`:::${kind}${titleSuffix}`);
          out.push(...bodyLines);
          out.push(':::');
        }
        continue;
      }
      out.push(line);
      i += 1;
    }
    return out.join('\n');
  });
}

export function convertMermaidFencesToHtml(markdown, { wrapperClass = 'wt-mermaid' } = {}) {
  const lines = String(markdown || '').replace(/\r\n/g, '\n').split('\n');
  const out = [];
  let fenceChar = '';
  let fenceLen = 0;
  let inMermaid = false;
  let mermaidLines = [];
  let mermaidOpenLine = '';

  for (let i = 0; i < lines.length; i += 1) {
    const line = lines[i];
    if (!fenceChar) {
      const openMatch = line.match(/^\s*(`{3,}|~{3,})(.*)$/);
      if (openMatch) {
        const marker = openMatch[1];
        const info = openMatch[2].trim().toLowerCase();
        fenceChar = marker[0];
        fenceLen = marker.length;
        if (/^mermaid(?:\s|$)/.test(info)) {
          inMermaid = true;
          mermaidLines = [];
          mermaidOpenLine = line;
        } else {
          out.push(line);
        }
        continue;
      }
      out.push(line);
      continue;
    }

    const closeRe = new RegExp(`^\\s*${fenceChar}{${fenceLen},}\\s*$`);
    if (closeRe.test(line)) {
      if (inMermaid) {
        const b64 = Buffer.from(mermaidLines.join('\n'), 'utf-8').toString('base64');
        out.push(
          `<div class="${wrapperClass}" data-wt-mermaid data-mermaid-b64="${b64}"><pre class="mermaid"></pre></div>`,
        );
        inMermaid = false;
        mermaidLines = [];
        mermaidOpenLine = "";
      } else {
        out.push(line);
      }
      fenceChar = '';
      fenceLen = 0;
      continue;
    }

    if (inMermaid) mermaidLines.push(line);
    else out.push(line);
  }

  if (inMermaid) {
    out.push(mermaidOpenLine, ...mermaidLines);
  }
  return out.join('\n');
}
