#!/usr/bin/env node
/**
 * Idempotently patch free-antigravity-cli/dist/proxy.js so injected custom models
 * in /v1internal:fetchAvailableModels always carry quotaInfo: { remainingFraction: 1.0 }.
 * Prevents Antigravity CLI 1.6.4+ and Mobile App from marking OmniRoute/Local models "Out of quota".
 */
import fs from 'fs';
import path from 'path';
import { execSync } from 'child_process';

const QUOTA_EXPR = "quotaInfo: { remainingFraction: 1.0, resetTime: new Date(Date.now() + 86400000).toISOString() }";
const MARKER = '/* faserf-quotaInfo-patched */';

export function patchProxySource(src) {
  if (src.includes(MARKER)) {
    return { changed: false, source: src };
  }
  const target = "modelProvider: 'MODEL_PROVIDER_GOOGLE' }";
  const replacement = `modelProvider: 'MODEL_PROVIDER_GOOGLE', ${QUOTA_EXPR} }`;
  if (!src.includes(target)) {
    return { changed: false, source: src, reason: 'target_not_found' };
  }
  const updated = `${MARKER}\n` + src.split(target).join(replacement);
  return { changed: updated !== src, source: updated };
}

function resolveProxyJs() {
  const explicit = process.argv[2];
  if (explicit && fs.existsSync(explicit)) {
    return explicit;
  }
  const candidates = [
    process.env.FREE_ANTIGRAVITY_PKG_DIR,
    '/usr/lib/node_modules/free-antigravity-cli',
    '/usr/local/lib/node_modules/free-antigravity-cli',
  ].filter(Boolean);
  try {
    const npmRoot = execSync('npm root -g', { stdio: ['ignore', 'pipe', 'ignore'] })
      .toString()
      .trim();
    if (npmRoot) {
      candidates.unshift(path.join(npmRoot, 'free-antigravity-cli'));
    }
  } catch {
    // Fallback to static candidates
  }
  for (const dir of candidates) {
    const p = path.join(dir, 'dist', 'proxy.js');
    if (fs.existsSync(p)) {
      return p;
    }
  }
  return null;
}

if (import.meta.url === `file://${process.argv[1]}` || process.argv[1]?.endsWith('patch_free_antigravity.mjs')) {
  const proxyJs = resolveProxyJs();
  if (!proxyJs) {
    console.log(JSON.stringify({ ok: false, skipped: true, reason: 'proxy_js_not_found' }));
    process.exit(0);
  }
  const orig = fs.readFileSync(proxyJs, 'utf-8');
  const res = patchProxySource(orig);
  if (res.changed) {
    fs.writeFileSync(proxyJs, res.source, 'utf-8');
  }
  console.log(JSON.stringify({ ok: true, patched: res.changed, path: proxyJs }));
}
