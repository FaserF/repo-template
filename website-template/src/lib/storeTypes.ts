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
  item_type?: "plugin" | "addon" | "integration";
  repo_name?: string;
  github_repo?: string;
  stars?: number;
  is_fork?: boolean;
  archived?: boolean;
  stage?: string;
  arch?: string[];
  ingress?: boolean;
  ingress_port?: number | null;
  startup?: string;
  domain?: string;
  integration_type?: string;
  iot_class?: string;
  quality_scale?: string;
  entities?: string[];
  actions?: Array<{ service: string; description: string }>;
  events?: string[];
  config_flow?: boolean;
  hacs?: boolean;
  min_ha_version?: string;
  requirements?: string[];
  dependencies?: string[];
  platforms?: string[];
  topics?: string[];
  homepage_url?: string;
  supervisor_addon_slug?: string;
  my_ha_url?: string;
  my_ha_addon_url?: string;
  my_ha_repo_url?: string;
  my_ha_edge_url?: string;
  my_ha_config_flow_url?: string;
  my_ha_integration_url?: string;
  ports?: Array<{ container: string; host: string | number | null; description: string }>;
  volumes?: string[];
  services?: Array<{
    service: string;
    name: string;
    description: string;
    my_ha_url: string;
    fields: Array<{ key: string; name: string; description: string; required: boolean; example: string }>;
  }>;
  demo_href?: string;
  releases_url?: string;
  platform_modes: Record<string, string>;
  preset_defaults?: Record<string, boolean>;
  companion_requirements?: string[];
  facets?: string[];
  capabilities?: string[];
  permissions?: string[];
  allowed_domains?: string[];
  config_options?: Array<{
    key: string;
    label: string;
    type: string;
    default_value: unknown;
    description: string;
    required?: boolean;
    step?: string;
    flow?: "setup" | "options";
    de_label?: string;
    de_description?: string;
  }>;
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

export interface StoreCatalogCounts {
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
}

export interface StoreCatalogPayload {
  schema_version?: string;
  mode?: "launcher-plugins" | "ha-ecosystem" | "custom";
  repo_url?: string;
  site_url?: string;
  github_owner?: string;
  addon_repo_url?: string;
  edge_repo_url?: string;
  live_github_refresh?: boolean;
  app_scheme?: string;
  android_package?: string;
  pwa_protocol?: string;
  releases_url?: string;
  counts: StoreCatalogCounts;
  plugins: StorePluginItem[];
  audio_extensions: Array<Record<string, any>>;
  examples: Array<Record<string, any>>;
}
