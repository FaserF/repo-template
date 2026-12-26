export interface StoreChangelogEntry {
  date: string;
  sha: string;
  short_sha: string;
  subject: string;
  type: string;
  commit_url?: string;
}

export interface StorePluginItem {
  slug: string;
  name: string;
  version: string;
  author?: string;
  description: string;
  kind: string;
  category?: string;
  engine?: string;
  availability: string;
  availability_id: string;
  quality_tier?: string;
  platform_modes: Record<string, string>;
  preset_defaults?: Record<string, boolean>;
  companion_requirements?: string[];
  facets?: string[];
  capabilities?: string[];
  permissions?: string[];
  allowed_domains?: string[];
  config_options?: Array<{ key: string; label: string; type: string; default_value: unknown; description: string }>;
  secrets?: Array<{ key: string; label: string; description: string }>;
  docs_markdown?: string;
  docs_html?: string;
  has_de?: boolean;
  updated_at?: string;
  created_at?: string;
  commit_count?: number;
  changelog?: StoreChangelogEntry[];
  store_url?: string;
  docs_url?: string;
  source_url?: string;
  edit_docs_url?: string;
  issues_url?: string;
  my_url?: string;
  app_link?: string;
  icon?: string | null;
  store_href: string;
  docs_href: string;
  my_href: string;
}

export interface StoreCatalogPayload {
  schema_version?: string;
  repo_url?: string;
  site_url?: string;
  app_scheme?: string;
  android_package?: string;
  pwa_protocol?: string;
  releases_url?: string;
  counts: { plugins: number; coreOs: number; defaultOn: number; optIn: number; audioExtensions: number; examples: number };
  plugins: StorePluginItem[];
  audio_extensions: Array<Record<string, any>>;
  examples: Array<Record<string, any>>;
}
