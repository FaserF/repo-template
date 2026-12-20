/**
 * Generates base-path safe PWA files for Astro Starlight docs sites:
 * - manifest.webmanifest
 * - offline.html
 * - sw.js (minimal precache + network-first navigation + SWR assets)
 */

import fs from 'node:fs';
import path from 'node:path';

export function generateDocsPwaAssets({
  publicDest,
  title,
  shortName = '',
  description,
  basePrefix = '',
  faviconPath = '/favicon.png',
  themeColor = '#070a0f',
  backgroundColor = '#070a0f',
  version = '5.0.0',
}) {
  fs.mkdirSync(publicDest, { recursive: true });
  const scope = basePrefix ? `${basePrefix}/` : '/';
  const iconHref = faviconPath
    ? faviconPath.startsWith('http') || (basePrefix && faviconPath.startsWith(`${basePrefix}/`))
      ? faviconPath
      : `${basePrefix}${faviconPath.startsWith('/') ? '' : '/'}${faviconPath}`.replace(/\/+/g, '/')
    : '';
  const iconExt = iconHref ? path.extname(iconHref).toLowerCase() : '.png';
  const iconType =
    iconExt === '.svg'
      ? 'image/svg+xml'
      : iconExt === '.jpg' || iconExt === '.jpeg'
        ? 'image/jpeg'
        : iconExt === '.webp'
          ? 'image/webp'
          : 'image/png';

  const manifest = {
    id: scope,
    name: title,
    short_name: (shortName || title).slice(0, 24),
    description: description || `${title} documentation`,
    start_url: scope,
    scope,
    display: 'standalone',
    theme_color: themeColor,
    background_color: backgroundColor,
    icons: iconHref
      ? [
          {
            src: iconHref,
            sizes: iconExt === '.svg' ? 'any' : '192x192 512x512',
            type: iconType,
            purpose: 'any',
          },
        ]
      : [],
  };

  fs.writeFileSync(path.join(publicDest, 'manifest.webmanifest'), `${JSON.stringify(manifest, null, 2)}\n`, 'utf-8');

  const offlineHtml = `<!doctype html>
<html lang="en">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1" />
  <title>Offline · ${escapeHtml(title)}</title>
  <meta name="color-scheme" content="dark light" />
  <style>
    :root { color-scheme: dark light; font-family: system-ui, -apple-system, sans-serif; }
    body { margin: 0; min-height: 100vh; display: grid; place-items: center; padding: 1.5rem; background: #070a0f; color: #f3f6fb; }
    @media (prefers-color-scheme: light) { body { background: #f5f8fc; color: #0f172a; } }
    main { max-width: 32rem; padding: 2rem; border-radius: 16px; border: 1px solid rgba(148,163,184,0.28); text-align: center; }
    a { display: inline-flex; align-items: center; justify-content: center; min-height: 44px; padding: 0 1.25rem; border-radius: 999px; background: #03a9f4; color: #fff; text-decoration: none; font-weight: 600; margin-top: 1rem; }
  </style>
</head>
<body>
  <main>
    <h1>You are offline</h1>
    <p>${escapeHtml(title)} documentation could not be reached. Check your connection and try again.</p>
    <a href="${scope}">Retry</a>
  </main>
</body>
</html>
`;
  fs.writeFileSync(path.join(publicDest, 'offline.html'), offlineHtml, 'utf-8');

  const cacheName = `faserf-docs-${String(version).replace(/[^a-zA-Z0-9._-]/g, '-')}`;
  const precacheUrls = [
    scope,
    `${scope}offline.html`,
    `${scope}manifest.webmanifest`,
  ];
  const swJs = `const CACHE_NAME = ${JSON.stringify(cacheName)};
const SHELL_URLS = ${JSON.stringify(precacheUrls)};
const OFFLINE_URL = ${JSON.stringify(`${scope}offline.html`)};

self.addEventListener('install', (event) => {
  event.waitUntil(
    caches.open(CACHE_NAME).then((cache) => cache.addAll(SHELL_URLS)).then(() => self.skipWaiting())
  );
});

self.addEventListener('activate', (event) => {
  event.waitUntil(
    caches.keys()
      .then((keys) => Promise.all(keys.filter((k) => k !== CACHE_NAME).map((k) => caches.delete(k))))
      .then(() => self.clients.claim())
  );
});

self.addEventListener('message', (event) => {
  if (event.data && event.data.type === 'SKIP_WAITING') {
    self.skipWaiting();
  }
});

self.addEventListener('fetch', (event) => {
  const req = event.request;
  if (req.method !== 'GET') return;
  const url = new URL(req.url);
  if (url.origin !== self.location.origin) return;

  if (req.mode === 'navigate') {
    event.respondWith(
      fetch(req)
        .then((res) => {
          const copy = res.clone();
          caches.open(CACHE_NAME).then((cache) => cache.put(req, copy));
          return res;
        })
        .catch(() => caches.match(req).then((hit) => hit || caches.match(OFFLINE_URL)))
    );
    return;
  }

  event.respondWith(
    caches.match(req).then((cached) => {
      const network = fetch(req)
        .then((res) => {
          if (res && res.ok) {
            const copy = res.clone();
            caches.open(CACHE_NAME).then((cache) => cache.put(req, copy));
          }
          return res;
        })
        .catch(() => cached);
      return cached || network;
    })
  );
});
`;
  fs.writeFileSync(path.join(publicDest, 'sw.js'), swJs, 'utf-8');
}

function escapeHtml(str) {
  return String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;');
}
