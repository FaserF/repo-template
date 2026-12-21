import { describe, it } from 'node:test';
import assert from 'node:assert/strict';
import fs from 'node:fs';
import os from 'node:os';
import path from 'node:path';
import {
  preprocessMkdocs,
  convertMkdocsAdmonitions,
  convertAttrListsAndIcons,
  stripLeadingDuplicateH1,
  rewriteRepoRelativeLinks,
  resolveEco,
  shortenSidebarLabel,
} from '../mkdocs-preprocess.mjs';
import { remarkFaserfDocs } from '../remark-faserf-docs.mjs';
import { validateDist } from '../validate-dist.mjs';
import { buildChangelogMdx, escapeMdxText } from '../../../scripts/fetch-changelog.mjs';
import {
  hasMermaidFence,
  rewriteReadmeRelativeTargets,
  stripLeadingBadgeRows,
  writeIndexMdx,
} from '../../../scripts/ingest/docs.mjs';

describe('mkdocs-preprocess', () => {
  it('maps all MkDocs admonition types to Starlight asides', () => {
    const cases = [
      ['note', 'note'],
      ['info', 'note'],
      ['abstract', 'note'],
      ['quote', 'note'],
      ['tip', 'tip'],
      ['success', 'tip'],
      ['example', 'tip'],
      ['help', 'tip'],
      ['question', 'tip'],
      ['important', 'caution'],
      ['warning', 'caution'],
      ['danger', 'danger'],
      ['bug', 'danger'],
    ];
    for (const [mk, sl] of cases) {
      const input = `!!! ${mk} "My Title"\n    Body line 1\n    Body line 2`;
      const out = convertMkdocsAdmonitions(input);
      assert.match(out, new RegExp(`^:::${sl}\\[My Title\\]`), `Failed for ${mk}`);
      assert.match(out, /Body line 1\nBody line 2/);
      assert.match(out, /:::$/);
    }
  });

  it('converts collapsible ??? and ???+ admonitions to <details>', () => {
    const closed = convertMkdocsAdmonitions('??? info "Click me"\n    Hidden text');
    assert.match(closed, /^<details class="faserf-collapsible faserf-collapsible--note">/);
    assert.match(closed, /<summary>Click me<\/summary>/);
    assert.match(closed, /Hidden text/);
    assert.match(closed, /<\/details>$/);

    const opened = convertMkdocsAdmonitions('???+ tip "Expanded"\n    Visible text');
    assert.match(opened, /open>/);
    assert.match(opened, /<summary>Expanded<\/summary>/);
  });

  it('converts md-button attr-lists to styled link buttons', () => {
    const input = '[Entities](entities.md){ .md-button }\n[Start](start.md){ .md-button .md-button--primary }';
    const out = convertAttrListsAndIcons(input);
    assert.match(out, /<a class="faserf-md-button" href="entities\.md">Entities<\/a>/);
    assert.match(out, /<a class="faserf-md-button faserf-md-button--primary" href="start\.md">Start<\/a>/);
  });

  it('removes fontawesome, material, and octicons icon shortcodes outside code', () => {
    const input = '### :material-clock-outline: Options {: #general-options }\n- :fontawesome-solid-train: Commuter\n- :octicons-arrow-right-24: Next\n`:material-keep-in-code:`';
    const out = convertAttrListsAndIcons(input);
    assert.doesNotMatch(out, /:material-clock-outline:/);
    assert.doesNotMatch(out, /:fontawesome-solid-train:/);
    assert.doesNotMatch(out, /:octicons-arrow-right-24:/);
    assert.doesNotMatch(out, /\{: #general-options \}/);
    assert.match(out, /`:material-keep-in-code:`/);
  });

  it('strips leading H1 when normalized match to frontmatter title and keeps different H1', () => {
    const stripped = stripLeadingDuplicateH1('# DB Infoscreen for Home Assistant 🚆\n\nIntro', 'DB Infoscreen for Home Assistant');
    assert.equal(stripped, 'Intro');

    const kept = stripLeadingDuplicateH1('# Different Section\n\nBody', 'Overview');
    assert.equal(kept, '# Different Section\n\nBody');
  });

  it('rewrites repo-relative links outside docs/ to GitHub URLs', () => {
    const input = '[Report](../security/advisories/new) and [License](../LICENSE) and [Config](configuration.md)';
    const out = rewriteRepoRelativeLinks(input, {
      currentRelDir: '.',
      basePrefix: '/ha-db_infoscreen',
      repoUrl: 'https://github.com/FaserF/ha-db_infoscreen',
      branch: 'main',
      docsDir: 'docs',
    });
    assert.match(out, /\(https:\/\/github\.com\/FaserF\/ha-db_infoscreen\/security\/advisories\/new\)/);
    assert.match(out, /\(https:\/\/github\.com\/FaserF\/ha-db_infoscreen\/blob\/main\/LICENSE\)/);
    assert.match(out, /\(\/ha-db_infoscreen\/configuration\/\)/);

    const rootSec = rewriteRepoRelativeLinks('[Report](../../security/advisories/new)', {
      currentRelDir: '.',
      basePrefix: '/ha-db_infoscreen',
      repoUrl: 'https://github.com/FaserF/ha-db_infoscreen',
      branch: 'main',
      docsDir: '.',
    });
    assert.equal(rootSec, '[Report](https://github.com/FaserF/ha-db_infoscreen/security/advisories/new)');
  });

  it('leaves fenced code blocks untouched', () => {
    const input = '```markdown\n!!! tip "Literal"\n    :material-code:\n```';
    const out = preprocessMkdocs(input);
    assert.equal(out, input);
  });

  it('resolves eco accents from explicit value or repo name', () => {
    assert.equal(resolveEco({ eco: 'jellyfin', repo: 'ha-foo' }), 'jellyfin');
    assert.equal(resolveEco({ repo: 'ha-db_infoscreen' }), 'ha');
    assert.equal(resolveEco({ repo: 'hass-foo' }), 'ha');
    assert.equal(resolveEco({ repo: 'jellyfin-plugin-x' }), 'jellyfin');
    assert.equal(resolveEco({ repo: 'emby-sync' }), 'jellyfin');
    assert.equal(resolveEco({ repo: 'ShieldDNS' }), 'infra');
    assert.equal(resolveEco({ repo: 'NexScore' }), 'app');
  });

  it('shortens sidebar labels longer than 40 characters', () => {
    const long = 'Universal Frontend UI Kits (@faserf/tokens, @faserf/pwa-core, ha-ui, addon-ui, astro-ui)';
    const short = shortenSidebarLabel(long, 40);
    assert.ok(short.length <= 40, `Expected <= 40 chars, got ${short.length}: ${short}`);
    assert.ok(short.endsWith('…'));
  });
});

describe('remarkFaserfDocs', () => {
  it('strips matching leading H1 and shortcodes in AST', () => {
    const plugin = remarkFaserfDocs({
      repoUrl: 'https://github.com/FaserF/test',
      branch: 'main',
      docsDir: 'docs',
    });
    const tree = {
      type: 'root',
      children: [
        { type: 'heading', depth: 1, children: [{ type: 'text', value: 'My Page :material-star:' }] },
        { type: 'paragraph', children: [{ type: 'text', value: 'Hello :octicons-rocket-16:world' }] },
        { type: 'paragraph', children: [{ type: 'link', url: '../SECURITY.md', children: [{ type: 'text', value: 'Sec' }] }] },
      ],
    };
    plugin(tree, { data: { astro: { frontmatter: { title: 'My Page' } } } });
    assert.equal(tree.children.length, 2);
    assert.equal(tree.children[0].children[0].value, 'Hello world');
    assert.equal(tree.children[1].children[0].url, 'https://github.com/FaserF/test/blob/main/SECURITY.md');
  });
});

describe('validateDist', () => {
  it('passes valid links/images and fails broken internal link or missing image', () => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'faserf-val-'));
    try {
      fs.mkdirSync(path.join(tmp, 'guide'), { recursive: true });
      fs.mkdirSync(path.join(tmp, 'images'), { recursive: true });
      fs.writeFileSync(path.join(tmp, 'images', 'ok.png'), 'png');
      fs.writeFileSync(path.join(tmp, 'guide', 'index.html'), '<html><body>ok</body></html>');
      fs.writeFileSync(
        path.join(tmp, 'index.html'),
        '<a href="/repo/guide/">Guide</a><img src="/repo/images/ok.png"><a href="https://example.com">Ext</a>'
      );
      const okRes = validateDist({ distDir: tmp, base: '/repo' });
      assert.equal(okRes.ok, true);

      fs.writeFileSync(
        path.join(tmp, 'index.html'),
        '<a href="/repo/missing/">Broken</a><img src="/repo/images/nope.png">'
      );
      const failRes = validateDist({ distDir: tmp, base: '/repo' });
      assert.equal(failRes.ok, false);
      assert.equal(failRes.errors.length, 2);
      assert.equal(failRes.errors[0].kind, 'broken-link');
      assert.equal(failRes.errors[1].kind, 'missing-image');
    } finally {
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  });
});

describe('fetch-changelog', () => {
  it('escapes JSX-sensitive characters outside code blocks', () => {
    const input = 'Use {foo} <bar> and `raw {ok} <ok>`\n```\nconst x = { a: 1 };\n```';
    const out = escapeMdxText(input);
    assert.ok(out.includes('&#123;foo&#125; &lt;bar&gt;'));
    assert.ok(out.includes('`raw {ok} <ok>`'));
    assert.ok(out.includes('const x = { a: 1 };'));
  });

  it('builds modern release timeline with Latest and Pre-release badges', () => {
    const mdx = buildChangelogMdx({
      repoSlug: 'FaserF/repo-template',
      repoUrl: 'https://github.com/FaserF/repo-template',
      releases: [
        {
          tag_name: 'v5.0.2',
          published_at: '2026-12-20T12:00:00Z',
          prerelease: false,
          html_url: 'https://github.com/FaserF/repo-template/releases/tag/v5.0.2',
          assets: [{ name: 'pkg.whl' }],
          body: '### Added\n- Dynamic timeline with {tokens}',
        },
        {
          tag_name: 'v5.0.1-beta.1',
          published_at: '2026-12-19T12:00:00Z',
          prerelease: true,
          html_url: 'https://github.com/FaserF/repo-template/releases/tag/v5.0.1-beta.1',
          assets: [],
          body: 'Beta notes',
        },
      ],
    });
    assert.ok(mdx.includes('faserf-changelog-timeline'));
    assert.ok(mdx.includes('faserf-release-badge--latest'));
    assert.ok(mdx.includes('faserf-release-badge--pre'));
    assert.ok(mdx.includes('## v5.0.2'));
    assert.ok(mdx.includes('1 asset'));
    assert.ok(mdx.includes('&#123;tokens&#125;'));
  });

  it('falls back to CHANGELOG.md when no releases exist', () => {
    const mdx = buildChangelogMdx({
      repoSlug: 'FaserF/empty',
      repoUrl: 'https://github.com/FaserF/empty',
      releases: [],
      fallbackMarkdown: '## [1.0.0]\n- Initial release',
    });
    assert.ok(mdx.includes('## [1.0.0]'));
    assert.ok(!mdx.includes('faserf-changelog-timeline'));
  });
});

describe('v7 auto-splash, mermaid & head asset validation', () => {
  it('detects mermaid fenced code blocks', () => {
    assert.equal(hasMermaidFence('```mermaid\ngraph TD\n  A-->B\n```'), true);
    assert.equal(hasMermaidFence('```yaml\nkey: val\n```'), false);
  });

  it('strips leading shields badge rows without touching content', () => {
    const out = stripLeadingBadgeRows('[![CI](https://img.shields.io/badge/ci-pass-green)](https://x)\n\n# Title\nBody');
    assert.ok(!out.includes('shields.io'));
    assert.ok(out.includes('# Title'));
    assert.ok(out.includes('Body'));
  });

  it('generates a Starlight splash landing page with CardGrid when no .pages.yml hero exists', () => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'faserf-splash-'));
    try {
      writeIndexMdx({
        docsDest: tmp,
        yml: {},
        splashFeatures: [],
        quickLinks: [],
        basePrefix: '/ha-demo',
        previewResult: { enabled: true },
        ingestedPages: [
          { slug: 'overview', title: 'Overview' },
          { slug: 'preview', title: 'Live UI Preview' },
          { slug: 'changelog', title: 'Changelog' },
        ],
        validSlugs: new Set(['overview', 'preview', 'changelog']),
        ctx: { detectedType: 'ha-integration', version: '1.2.3', repoUrl: 'https://github.com/FaserF/ha-demo' },
        resolvedTitle: 'Demo Integration',
        resolvedDescription: 'Awesome demo integration',
        logoRelFromContent: null,
      });
      const mdx = fs.readFileSync(path.join(tmp, 'index.mdx'), 'utf-8');
      assert.ok(mdx.includes('template: splash'));
      assert.ok(mdx.includes('<CardGrid stagger>'));
      assert.ok(mdx.includes('/ha-demo/preview/'));
      assert.ok(mdx.includes('v1.2.3'));
    } finally {
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  });

  it('rewrites nested badge links like [![License](img)](LICENSE) cleanly', () => {
    const out = rewriteReadmeRelativeTargets('[![License](https://img.shields.io/badge/mit-blue)](LICENSE)', {
      sourceDir: '',
      repoUrl: 'https://github.com/FaserF/demo',
      branch: 'main',
      basePrefix: '/demo',
      validSlugs: new Set(),
    });
    assert.ok(out.includes('](https://github.com/FaserF/demo/blob/main/LICENSE)'));
  });

  it('catches doubled base-prefix favicon links in validateDist', () => {
    const tmp = fs.mkdtempSync(path.join(os.tmpdir(), 'faserf-fav-'));
    try {
      fs.writeFileSync(path.join(tmp, 'favicon.png'), 'png');
      fs.writeFileSync(path.join(tmp, 'index.html'), '<head><link rel="icon" href="/ha-demo/ha-demo/favicon.png"></head>');
      const res = validateDist({ distDir: tmp, base: '/ha-demo' });
      assert.equal(res.ok, false);
      assert.equal(res.errors[0].kind, 'missing-head-asset');
    } finally {
      fs.rmSync(tmp, { recursive: true, force: true });
    }
  });
});
