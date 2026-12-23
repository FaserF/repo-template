export type UpdateChannel = "stable" | "beta" | "dev";
export type UpdateSource = "api" | "atom" | "raw" | "cache";
export type UpdatePhase =
  | "idle"
  | "checking"
  | "available"
  | "downloading"
  | "verifying"
  | "installing"
  | "restart_required"
  | "done"
  | "failed"
  | "rolled_back";

export interface ReleaseAsset {
  name: string;
  size: number;
  digest?: string | null;
  browser_download_url: string;
}

export interface ReleaseInfo {
  tag_name: string;
  name?: string;
  prerelease?: boolean;
  draft?: boolean;
  published_at?: string;
  html_url?: string;
  body?: string;
  assets?: ReleaseAsset[];
}

export interface UpdateCheckResult {
  status: "available" | "up_to_date" | "failed";
  installed_version: string;
  source: UpdateSource;
  stale: boolean;
  checked_at: number;
  next_allowed_at: number;
  target?: ReleaseInfo | null;
  between: ReleaseInfo[];
  asset?: ReleaseAsset | null;
  sha256?: string | null;
  skipped_version?: string | null;
  reason?: string | null;
  retryable: boolean;
}

export interface UpdateSettings {
  channel: UpdateChannel;
  auto_mode: "check_only" | "off" | "supervisor" | "auto_install" | "download";
  skip_version?: string | null;
}

export interface UpdateStatusPayload {
  phase: UpdatePhase;
  pct: number;
  bytes_downloaded?: number;
  bytes_total?: number;
  bytes_per_second?: number;
  installed_version: string;
  owner_repo?: string;
  install_supported?: boolean;
  result?: UpdateCheckResult | null;
  settings: UpdateSettings;
  error?: string | null;
}
