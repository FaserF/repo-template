/**
 * Generates base-path safe PWA files for Astro Starlight docs sites:
 * - manifest.webmanifest
 * - offline.html
 * - sw.js (minimal precache + network-first navigation + SWR assets)
 */

import fs from 'node:fs';
import path from 'node:path';
import zlib from 'node:zlib';

function crc32(buf) {
  let c = 0xffffffff;
  for (let i = 0; i < buf.length; i += 1) {
    c ^= buf[i];
    for (let k = 0; k < 8; k += 1) {
      c = (c >>> 1) ^ (0xedb88320 & -(c & 1));
    }
  }
  return (c ^ 0xffffffff) >>> 0;
}

function pngChunk(type, data) {
  const t = Buffer.from(type, 'ascii');
  const len = Buffer.alloc(4);
  len.writeUInt32BE(data.length, 0);
  const crc = Buffer.alloc(4);
  crc.writeUInt32BE(crc32(Buffer.concat([t, data])), 0);
  return Buffer.concat([len, t, data, crc]);
}

function hexToRgb(hex) {
  const clean = String(hex || '#0d1117').replace('#', '');
  if (clean.length !== 6) return [13, 17, 23];
  return [
    Number.parseInt(clean.slice(0, 2), 16) || 13,
    Number.parseInt(clean.slice(2, 4), 16) || 17,
    Number.parseInt(clean.slice(4, 6), 16) || 23,
  ];
}

function createSolidIconPng(size, bgHex, fgHex = '#38bdf8', maskable = false) {
  const [br, bg, bb] = hexToRgb(bgHex);
  const [fr, fg, fb] = hexToRgb(fgHex);
  const raw = Buffer.alloc(size * (size * 4 + 1));
  const half = size / 2;
  const rInner = size * (maskable ? 0.24 : 0.34);
  const rOuter = size * (maskable ? 0.34 : 0.44);
  for (let y = 0; y < size; y += 1) {
    const rowStart = y * (size * 4 + 1);
    raw[rowStart] = 0;
    const dy = y - half;
    for (let x = 0; x < size; x += 1) {
      const dx = x - half;
      const dist = Math.hypot(dx, dy);
      const isRing = dist >= rInner && dist <= rOuter;
      const idx = rowStart + 1 + x * 4;
      raw[idx] = isRing ? fr : br;
      raw[idx + 1] = isRing ? fg : bg;
      raw[idx + 2] = isRing ? fb : bb;
      raw[idx + 3] = 255;
    }
  }
  const ihdr = Buffer.alloc(13);
  ihdr.writeUInt32BE(size, 0);
  ihdr.writeUInt32BE(size, 4);
  ihdr[8] = 8; // bit depth
  ihdr[9] = 6; // RGBA
  const sig = Buffer.from([137, 80, 78, 71, 13, 10, 26, 10]);
  return Buffer.concat([
    sig,
    pngChunk('IHDR', ihdr),
    pngChunk('IDAT', zlib.deflateSync(raw, { level: 6 })),
    pngChunk('IEND', Buffer.alloc(0)),
  ]);
}

const ECO_ACCENT_HEX = {
  ha: '#03a9f4',
  jellyfin: '#aa5cc3',
  infra: '#14b8a6',
  app: '#6366f1',
};

function stripInlineMarkdown(str) {
  return String(str || '').replace(/[`*_~]/g, '').replace(/\s+/g, ' ').trim();
}

export function generateDocsPwaAssets({
  publicDest,
  title,
  shortName = '',
  description,
  basePrefix = '',
  faviconPath = '/favicon.png',
  themeColor = '#0b0e14',
  backgroundColor = '#0b0e14',
  version = '7.0.0',
  repoUrl = 'https://github.com/FaserF/repo-template',
  eco = 'app',
}) {
  const cleanTitle = stripInlineMarkdown(title) || 'Documentation';
  const cleanShortName = stripInlineMarkdown(shortName || cleanTitle).slice(0, 24);
  const cleanDesc = stripInlineMarkdown(description || `${cleanTitle} documentation`);
  const ecoAccent = ECO_ACCENT_HEX[eco] || ECO_ACCENT_HEX.app;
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

  const icon192Path = path.join(publicDest, 'icon-192.png');
  const icon512Path = path.join(publicDest, 'icon-512.png');
  const iconMaskPath = path.join(publicDest, 'icon-maskable-512.png');
  const faviconPngPath = path.join(publicDest, 'favicon.png');
  const faviconSvgPath = path.join(publicDest, 'favicon.svg');
  if (!fs.existsSync(icon192Path)) {
    fs.writeFileSync(icon192Path, createSolidIconPng(192, backgroundColor, ecoAccent, false));
  }
  if (!fs.existsSync(icon512Path)) {
    fs.writeFileSync(icon512Path, createSolidIconPng(512, backgroundColor, ecoAccent, false));
  }
  if (!fs.existsSync(iconMaskPath)) {
    fs.writeFileSync(iconMaskPath, createSolidIconPng(512, backgroundColor, ecoAccent, true));
  }
  if (!fs.existsSync(faviconPngPath)) {
    fs.writeFileSync(faviconPngPath, createSolidIconPng(32, backgroundColor, ecoAccent, false));
  }
  if (!fs.existsSync(faviconSvgPath)) {
    const svg = `<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 64 64"><rect width="64" height="64" rx="14" fill="${backgroundColor}"/><circle cx="32" cy="32" r="18" fill="none" stroke="${ecoAccent}" stroke-width="6"/></svg>\n`;
    fs.writeFileSync(faviconSvgPath, svg, 'utf-8');
  }

  const icons = [
    {
      src: `${scope}icon-192.png`,
      sizes: '192x192',
      type: 'image/png',
      purpose: 'any',
    },
    {
      src: `${scope}icon-512.png`,
      sizes: '512x512',
      type: 'image/png',
      purpose: 'any',
    },
    {
      src: `${scope}icon-maskable-512.png`,
      sizes: '512x512',
      type: 'image/png',
      purpose: 'maskable',
    },
  ];
  if (iconHref && iconExt === '.svg') {
    icons.unshift({
      src: iconHref,
      sizes: 'any',
      type: iconType,
      purpose: 'any',
    });
  }

  const manifest = {
    id: scope,
    name: cleanTitle,
    short_name: cleanShortName,
    description: cleanDesc,
    start_url: scope,
    scope,
    display: 'standalone',
    display_override: ['window-controls-overlay', 'standalone'],
    theme_color: themeColor,
    background_color: backgroundColor,
    icons,
    shortcuts: [
      {
        name: 'Home',
        short_name: 'Home',
        url: scope,
      },
    ],
    screenshots: [],
  };

  fs.writeFileSync(path.join(publicDest, 'manifest.webmanifest'), `${JSON.stringify(manifest, null, 2)}\n`, 'utf-8');

  const safeRepoUrl = escapeHtml(repoUrl || 'https://github.com/FaserF/repo-template');
  const offlineHtml = `<!doctype html>
<html lang="en" data-faserf-theme="auto">
<head>
  <meta charset="utf-8" />
  <meta name="viewport" content="width=device-width,initial-scale=1,viewport-fit=cover" />
  <title>Offline · ${escapeHtml(title)}</title>
  <meta name="color-scheme" content="dark light" />
  <link rel="manifest" href="${scope}manifest.webmanifest" />
  <style>
    :root { color-scheme: dark light; font-family: "IBM Plex Sans Variable", "IBM Plex Sans", system-ui, -apple-system, sans-serif; --faserf-tap-min: 44px; }
    body { margin: 0; min-height: 100dvh; display: flex; flex-direction: column; align-items: center; justify-content: center; gap: 1.5rem; padding: max(1.5rem, env(safe-area-inset-top, 0px)) max(1.5rem, env(safe-area-inset-right, 0px)) max(1.5rem, env(safe-area-inset-bottom, 0px)) max(1.5rem, env(safe-area-inset-left, 0px)); background: #0b0e14; color: #f3f6fb; }
    @media (prefers-color-scheme: light) { body { background: #f5f8fc; color: #0f172a; } }
    main { max-width: 32rem; padding: 2rem; border-radius: 18px; border: 1px solid rgba(148,163,184,0.28); text-align: center; }
    a.retry { display: inline-flex; align-items: center; justify-content: center; min-height: var(--faserf-tap-min, 44px); padding: 0 1.25rem; border-radius: 999px; background: ${ecoAccent}; color: #0b0e14; text-decoration: none; font-weight: 700; margin-top: 1rem; }
    a:focus-visible { outline: 2px solid currentColor; outline-offset: 2px; }
    footer { max-width: 36rem; text-align: center; font-size: 0.8rem; opacity: 0.8; line-height: 1.5; }
    footer a { color: inherit; }
    @media (prefers-reduced-motion: reduce) { *, *::before, *::after { animation-duration: 0.01ms !important; transition-duration: 0.01ms !important; } }
  </style>
</head>
<body>
  <main>
    <h1>You are offline</h1>
    <p>${escapeHtml(title)} documentation could not be reached. Check your connection and try again.</p>
    <a class="retry" href="${scope}">Retry</a>
  </main>
  <footer>
    <p>
      <a href="${safeRepoUrl}" data-faserf-footer-repo>Repository</a> ·
      <a href="https://github.com/FaserF" data-faserf-footer-profile>@FaserF</a> ·
      <a href="https://github.com/sponsors/FaserF" data-faserf-footer-sponsor>Sponsor</a> ·
      <a href="https://github.com/FaserF/repo-template" data-faserf-footer-attribution>FaserF/repo-template</a>
    </p>
    <p data-faserf-ai-notice>AI Transparency: Artificial intelligence assists in developing, reviewing, and maintaining FaserF open-source repositories under human oversight.</p>
  </footer>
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
