export interface FaserfJellyfinStatItem {
  label: string;
  value: string | number;
  sub?: string;
}

export interface FaserfJellyfinTabsHandle {
  activate: (id: string) => void;
}

export interface FaserfJellyfinApi {
  initTabs: (
    root: ParentNode | null | undefined,
    opts?: { defaultTab?: string; onChange?: (id: string) => void },
  ) => FaserfJellyfinTabsHandle | undefined;
  showToast: (message: string, variant?: "ok" | "error" | "info") => void;
  apiFetch: <T = unknown>(path: string, options?: RequestInit) => Promise<T>;
  renderStatsGrid: (container: HTMLElement | null | undefined, stats: FaserfJellyfinStatItem[]) => void;
  escHtml: (val: unknown) => string;
}

declare global {
  interface Window {
    FaserfJellyfinUI?: FaserfJellyfinApi;
  }
}

export {};
