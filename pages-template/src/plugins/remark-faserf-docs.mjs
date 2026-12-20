/**
 * Remark plugin for FaserF Pages Engine.
 * Runs at Astro/Starlight build time to guarantee clean mdast output:
 * - Strips leading H1 matching normalized frontmatter title
 * - Strips lingering MkDocs icon shortcodes outside code nodes
 * - Strips trailing {: ... } / { #id } attr lists on headings
 * - Rewrites repo-relative links pointing outside docs/ to GitHub blob URLs
 */

import path from 'node:path';
import { normalizeTitle } from './mkdocs-preprocess.mjs';

const ICON_SHORTCODE_RE = /:(?:fontawesome-(?:solid|regular|brands)|material|octicons)-[a-z0-9-]+:\s*/gi;
const GITHUB_SPECIAL_PATH_RE = /^(?:security\/advisories(?:\/.*)?|issues(?:\/.*)?|pulls(?:\/.*)?|releases(?:\/.*)?|discussions(?:\/.*)?|actions(?:\/.*)?|wiki(?:\/.*)?|blob\/.*|tree\/.*)$/i;

function extractPlainText(node) {
  if (!node) return '';
  if (typeof node.value === 'string') return node.value;
  if (Array.isArray(node.children)) return node.children.map(extractPlainText).join('');
  return '';
}

function walk(node, visitor, parent = null, index = -1) {
  if (!node || typeof node !== 'object') return;
  visitor(node, parent, index);
  if (Array.isArray(node.children)) {
    for (let i = 0; i < node.children.length; i += 1) {
      walk(node.children[i], visitor, node, i);
    }
  }
}

export function remarkFaserfDocs(options = {}) {
  const repoUrl = String(options.repoUrl || '').replace(/\/+$/, '');
  const branch = String(options.branch || 'main');
  const docsDir = String(options.docsDir || 'docs').replace(/^\/+|\/+$/g, '');

  return function transformer(tree, file) {
    const fmTitle = file?.data?.astro?.frontmatter?.title || '';
    const normFm = normalizeTitle(fmTitle);

    // 1. Strip leading H1 matching normalized frontmatter title
    if (normFm && Array.isArray(tree.children) && tree.children.length > 0) {
      const first = tree.children[0];
      if (first.type === 'heading' && first.depth === 1) {
        const h1Text = extractPlainText(first);
        if (normalizeTitle(h1Text) === normFm) {
          tree.children.shift();
        }
      }
    }

    // 2. Clean text nodes & rewrite escaping relative links
    walk(tree, (node, parent) => {
      if (node.type === 'text' && parent && parent.type !== 'code' && parent.type !== 'inlineCode') {
        if (typeof node.value === 'string') {
          node.value = node.value.replace(ICON_SHORTCODE_RE, '');
          if (parent.type === 'heading') {
            node.value = node.value.replace(/[ \t]*\{(?::|\s*#|\s*\.)[^}\n]+\}[ \t]*$/g, '');
          }
        }
      }

      if (node.type === 'link' && repoUrl && typeof node.url === 'string') {
        const href = node.url.trim();
        if (href.startsWith('../') || href === '..') {
          const [rawPath, hashPart] = href.split('#');
          const anchor = hashPart ? `#${hashPart}` : '';
          const fromRepo = path.posix.normalize(path.posix.join(docsDir || '.', rawPath)).replace(/^\.\//, '');
          const strippedUp = fromRepo.replace(/^(?:\.\.\/)+/, '');
          if (!fromRepo.startsWith('..')) {
            node.url = GITHUB_SPECIAL_PATH_RE.test(fromRepo)
              ? `${repoUrl}/${fromRepo}${anchor}`
              : `${repoUrl}/blob/${branch}/${fromRepo}${anchor}`;
          } else if (GITHUB_SPECIAL_PATH_RE.test(strippedUp)) {
            node.url = `${repoUrl}/${strippedUp}${anchor}`;
          }
        }
      }
    });
  };
}

export default remarkFaserfDocs;
