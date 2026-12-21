/**
 * Build-time validation for generated Astro Starlight dist/ output.
 * Fails the build when internal links point to missing routes or local images are missing.
 */

import fs from 'node:fs';
import path from 'node:path';
import { fileURLToPath } from 'node:url';

function collectHtmlFiles(dir, results = []) {
  if (!fs.existsSync(dir)) return results;
  for (const entry of fs.readdirSync(dir, { withFileTypes: true })) {
    const full = path.join(dir, entry.name);
    if (entry.isDirectory()) collectHtmlFiles(full, results);
    else if (entry.name.toLowerCase().endsWith('.html')) results.push(full);
  }
  return results;
}

function normalizeBase(base = '/') {
  const b = String(base || '/').trim();
  if (!b || b === '/') return '';
  return `/${b.replace(/^\/+|\/+$/g, '')}`;
}

function stripQueryAndHash(url) {
  return url.split('#')[0].split('?')[0];
}

function targetExists(distDir, basePrefix, htmlFile, rawUrl) {
  const clean = stripQueryAndHash(decodeURIComponentSafe(rawUrl));
  if (!clean || clean === '/') return fs.existsSync(path.join(distDir, 'index.html'));

  let candidateRel;
  if (clean.startsWith('/')) {
    if (basePrefix) {
      if (clean === basePrefix || clean === `${basePrefix}/`) {
        candidateRel = '';
      } else if (clean.startsWith(`${basePrefix}/`)) {
        candidateRel = clean.slice(basePrefix.length + 1);
      } else {
        // Points outside configured basePath on same origin
        return false;
      }
    } else {
      candidateRel = clean.slice(1);
    }
  } else {
    const currentDir = path.relative(distDir, path.dirname(htmlFile)).replace(/\\/g, '/');
    candidateRel = path.posix.normalize(path.posix.join(currentDir || '.', clean));
    if (candidateRel.startsWith('..')) return false;
  }

  candidateRel = candidateRel.replace(/^\/+|\/+$/g, '');
  if (!candidateRel) return fs.existsSync(path.join(distDir, 'index.html'));

  const direct = path.join(distDir, candidateRel);
  if (fs.existsSync(direct) && fs.statSync(direct).isFile()) return true;
  if (fs.existsSync(path.join(direct, 'index.html'))) return true;
  if (fs.existsSync(`${direct}.html`)) return true;
  return false;
}

function decodeURIComponentSafe(value) {
  try {
    return decodeURIComponent(value);
  } catch {
    return value;
  }
}

function isSkippableUrl(url) {
  if (!url) return true;
  const trimmed = url.trim();
  return (
    !trimmed ||
    trimmed.startsWith('#') ||
    trimmed.startsWith('http://') ||
    trimmed.startsWith('https://') ||
    trimmed.startsWith('//') ||
    trimmed.startsWith('mailto:') ||
    trimmed.startsWith('tel:') ||
    trimmed.startsWith('data:') ||
    trimmed.startsWith('javascript:') ||
    trimmed.startsWith('blob:')
  );
}

export function validateDist({ distDir, base = '/' } = {}) {
  const absDist = path.resolve(distDir);
  const basePrefix = normalizeBase(base);
  const htmlFiles = collectHtmlFiles(absDist);
  const errors = [];

  for (const htmlFile of htmlFiles) {
    const relPage = path.relative(absDist, htmlFile).replace(/\\/g, '/');
    const html = fs.readFileSync(htmlFile, 'utf-8');
    // Skip <script> and <style> contents to avoid false positives
    const sanitized = html
      .replace(/<script\b[^>]*>[\s\S]*?<\/script>/gi, '')
      .replace(/<style\b[^>]*>[\s\S]*?<\/style>/gi, '');

    const hrefRe = /<a\b[^>]*?\bhref=["']([^"']+)["']/gi;
    let m;
    while ((m = hrefRe.exec(sanitized)) !== null) {
      const href = m[1];
      if (isSkippableUrl(href)) continue;
      if (!targetExists(absDist, basePrefix, htmlFile, href)) {
        errors.push({ page: relPage, kind: 'broken-link', target: href });
      }
    }

    const imgRe = /<img\b[^>]*?\bsrc=["']([^"']+)["']/gi;
    while ((m = imgRe.exec(sanitized)) !== null) {
      const src = m[1];
      if (isSkippableUrl(src)) continue;
      if (!targetExists(absDist, basePrefix, htmlFile, src)) {
        errors.push({ page: relPage, kind: 'missing-image', target: src });
      }
    }

    const iconRe = /<link\b[^>]*?\brel=["'](?:icon|shortcut icon|apple-touch-icon|manifest)["'][^>]*?\bhref=["']([^"']+)["']/gi;
    while ((m = iconRe.exec(sanitized)) !== null) {
      const href = m[1];
      if (isSkippableUrl(href)) continue;
      if (!targetExists(absDist, basePrefix, htmlFile, href)) {
        errors.push({ page: relPage, kind: 'missing-head-asset', target: href });
      }
    }
  }

  return { ok: errors.length === 0, errors };
}

export function createValidateDistIntegration({ base = '/' } = {}) {
  return {
    name: 'faserf-validate-dist',
    hooks: {
      'astro:build:done': async ({ dir, logger }) => {
        const distDir = fileURLToPath(dir);
        const result = validateDist({ distDir, base });
        if (!result.ok) {
          for (const err of result.errors.slice(0, 30)) {
            logger.error(`[validate-dist] ${err.kind} in ${err.page}: ${err.target}`);
          }
          if (result.errors.length > 30) {
            logger.error(`[validate-dist] ... and ${result.errors.length - 30} more error(s)`);
          }
          throw new Error(`Build validation failed with ${result.errors.length} broken link(s)/missing image(s).`);
        }
        logger.info(`[validate-dist] OK (${distDir})`);
      },
    },
  };
}
