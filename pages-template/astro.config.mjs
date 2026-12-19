import fs from 'node:fs';
import path from 'node:path';
import { defineConfig } from 'astro/config';
import starlight from '@astrojs/starlight';

const configPath = path.resolve(process.cwd(), 'generated-config.json');
const cfg = fs.existsSync(configPath)
  ? JSON.parse(fs.readFileSync(configPath, 'utf-8'))
  : {
      site: 'https://faserf.github.io',
      base: '/',
      title: 'Documentation',
      description: 'Project documentation',
      repoUrl: 'https://github.com/FaserF/repo-template',
      editLink: true,
      lastUpdated: true,
      search: true,
      sidebar: [],
      logo: null,
      favicon: null,
    };

const starlightConfig = {
  title: cfg.title,
  description: cfg.description,
  customCss: ['./src/styles/custom.css'],
  pagefind: cfg.search !== false,
  lastUpdated: cfg.lastUpdated !== false,
  editLink:
    cfg.editLink !== false && cfg.editBaseUrl
      ? { baseUrl: cfg.editBaseUrl }
      : undefined,
  social: cfg.repoUrl
    ? [{ icon: 'github', label: 'GitHub', href: cfg.repoUrl }]
    : undefined,
  logo: cfg.logo
    ? {
        src: cfg.logo,
        replacesTitle: false,
      }
    : undefined,
  favicon: cfg.favicon || undefined,
  sidebar: (cfg.sidebar && cfg.sidebar.length > 0
    ? cfg.sidebar
    : [{ label: 'Documentation', items: [{ autogenerate: { directory: '.' } }] }]
  ).map((entry) =>
    entry && entry.autogenerate && !entry.items
      ? { label: entry.label, items: [{ autogenerate: entry.autogenerate }] }
      : entry
  ),
  components: {
    Head: './src/components/Head.astro',
    SiteTitle: './src/components/SiteTitle.astro',
    Footer: './src/components/Footer.astro',
  },
  expressiveCode: {
    themes: ['github-dark', 'github-light'],
    styleOverrides: {
      borderRadius: '10px',
    },
  },
};

export default defineConfig({
  site: cfg.site,
  base: cfg.base,
  trailingSlash: 'ignore',
  integrations: [starlight(starlightConfig)],
});
