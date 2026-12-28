import fs from "node:fs";
import path from "node:path";

export interface WebsiteConfig {
  site: {
    title: string;
    description?: string;
    url: string;
    basePath: string;
    basePrefix: string;
    repo_url?: string;
    author?: string;
    sponsor_url?: string;
    default_lang?: "en" | "de";
    languages?: Array<{ code: string; label: string }>;
    logo?: string;
    nav?: Array<{ label: string; short_label?: string; href: string; i18n_key?: string }>;
    legal?: {
      name?: string;
      email?: string;
      hosting_provider?: "cloudflare-pages" | "github-pages" | "both";
      uses_turnstile?: boolean;
      contact_endpoint?: string;
      uses_github_api?: boolean;
    };
  };
  theme: {
    brand_hue?: number;
    brand_chroma?: number;
    accent_color?: string;
    default_mode?: "auto" | "light" | "dark";
    eco?: "ha" | "jellyfin" | "infra" | "app";
  };
  hero: any;
  notice?: any;
  installTabs?: any;
  showcaseTabs?: any;
  bento?: any;
  comparison?: any;
  editionsOrDownloads?: any;
  customSections?: Array<{ id: string; slot: string; heading?: string; lead?: string; html: string }>;
  contactModal?: any;
  demo?: { enabled: boolean; mode: string; href: string; label: string } | null;
  store?: {
    enabled: boolean;
    mode?: "launcher-plugins" | "ha-ecosystem" | "custom";
    title?: string;
    subtitle?: string;
    githubOwner?: string;
    includeForks?: boolean;
    addonRepoUrl?: string;
    edgeRepoUrl?: string;
    demoConfiguratorBase?: string;
    liveGithubRefresh?: boolean;
    appScheme?: string;
    altSchemes?: string[];
    androidPackage?: string;
    pwaProtocol?: string;
    releasesUrl?: string;
    myEnabled?: boolean;
    counts?: {
      plugins: number;
      coreOs: number;
      defaultOn: number;
      optIn: number;
      audioExtensions: number;
      examples: number;
      addons?: number;
      integrations?: number;
      stable?: number;
      experimental?: number;
      archived?: number;
      ingress?: number;
      hacs?: number;
    };
  } | null;
  docs: {
    enabled: boolean;
    title: string;
    pages: Array<{ slug: string; title: string; description?: string; group: string; url: string; order: number }>;
  };
  i18n: {
    en: Record<string, string>;
    de: Record<string, string>;
  };
}

export function loadWebsiteConfig(): WebsiteConfig {
  const cfgPath = path.resolve(process.cwd(), "generated-website.json");
  if (!fs.existsSync(cfgPath)) {
    return {
      site: { title: "Website", url: "https://faserf.github.io", basePath: "/", basePrefix: "" },
      theme: { default_mode: "auto", eco: "app" },
      hero: { title: "Welcome" },
      docs: { enabled: false, title: "Documentation", pages: [] },
      i18n: { en: {}, de: {} },
    };
  }
  return JSON.parse(fs.readFileSync(cfgPath, "utf-8"));
}

export function withBase(href: string | undefined, basePrefix: string): string {
  if (!href) return "#";
  if (/^(?:https?:|\/\/|mailto:|tel:|#)/i.test(href)) return href;
  if (!basePrefix) return href.startsWith("/") ? href : `/${href}`;
  if (href === basePrefix || href.startsWith(`${basePrefix}/`)) return href;
  return `${basePrefix}${href.startsWith("/") ? "" : "/"}${href}`.replace(/\/+/g, "/");
}
