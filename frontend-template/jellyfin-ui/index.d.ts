export interface FaserfJellyfinStatItem {
  label: string;
  value: string | number;
  sub?: string;
}

export interface FaserfJellyfinTabsHandle {
  activate: (id: string) => void;
}

export interface FaserfJellyfinConfirmOptions {
  title?: string;
  message?: string;
  confirmLabel?: string;
  cancelLabel?: string;
  danger?: boolean;
}

export interface FaserfJellyfinApi {
  initTabs: (
    root: ParentNode | null | undefined,
    opts?: { defaultTab?: string; onChange?: (id: string) => void },
  ) => FaserfJellyfinTabsHandle | undefined;
  showToast: (message: string, variant?: "ok" | "error" | "info") => HTMLElement;
  confirmModal: (opts?: FaserfJellyfinConfirmOptions) => Promise<boolean>;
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
