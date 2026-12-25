/**
 * Stale-While-Revalidate (SWR) TTL cache supporting `localStorage` with in-memory fallback.
 */

export interface CacheStorageLike {
  getItem(key: string): string | null;
  setItem(key: string, value: string): void;
  removeItem(key: string): void;
}

export interface CacheEntry<T> {
  value: T;
  storedAt: number;
  expiresAt: number;
  staleUntil: number;
}

export interface CacheSnapshot<T> {
  value: T;
  isStale: boolean;
}

export interface SwrCacheOptions {
  namespace?: string;
  defaultTtlMs?: number;
  defaultStaleMs?: number;
  storage?: CacheStorageLike | null;
  now?: () => number;
}

function resolveDefaultStorage(): CacheStorageLike | null {
  try {
    if (typeof globalThis !== "undefined" && "localStorage" in globalThis && globalThis.localStorage) {
      return globalThis.localStorage;
    }
  } catch {
    return null;
  }
  return null;
}

export class SwrTtlCache {
  private readonly namespace: string;
  private readonly defaultTtlMs: number;
  private readonly defaultStaleMs: number;
  private readonly storage: CacheStorageLike | null;
  private readonly now: () => number;
  private readonly memory = new Map<string, CacheEntry<unknown>>();
  private readonly inFlight = new Map<string, Promise<unknown>>();

  constructor(options: SwrCacheOptions = {}) {
    this.namespace = options.namespace ?? "faserf:ai-core:";
    this.defaultTtlMs = options.defaultTtlMs ?? 5 * 60_000;
    this.defaultStaleMs = options.defaultStaleMs ?? 30 * 60_000;
    this.storage = options.storage === undefined ? resolveDefaultStorage() : options.storage;
    this.now = options.now ?? (() => Date.now());
  }

  private fullKey(key: string): string {
    return `${this.namespace}${key}`;
  }

  getSnapshot<T>(key: string): CacheSnapshot<T> | null {
    const fk = this.fullKey(key);
    let entry = this.memory.get(fk) as CacheEntry<T> | undefined;
    if (!entry && this.storage) {
      try {
        const raw = this.storage.getItem(fk);
        if (raw) {
          entry = JSON.parse(raw) as CacheEntry<T>;
          this.memory.set(fk, entry);
        }
      } catch {
        this.remove(key);
        return null;
      }
    }
    if (!entry) return null;
    const now = this.now();
    if (now >= entry.staleUntil) {
      this.remove(key);
      return null;
    }
    return { value: entry.value, isStale: now >= entry.expiresAt };
  }

  get<T>(key: string): T | null {
    const snap = this.getSnapshot<T>(key);
    return snap && !snap.isStale ? snap.value : null;
  }

  set<T>(key: string, value: T, ttlMs = this.defaultTtlMs, staleMs = this.defaultStaleMs): void {
    const fk = this.fullKey(key);
    const now = this.now();
    const entry: CacheEntry<T> = {
      value,
      storedAt: now,
      expiresAt: now + Math.max(0, ttlMs),
      staleUntil: now + Math.max(0, ttlMs) + Math.max(0, staleMs),
    };
    this.memory.set(fk, entry);
    if (this.storage) {
      try {
        this.storage.setItem(fk, JSON.stringify(entry));
      } catch {
        // Ignore quota errors; in-memory entry remains valid.
      }
    }
  }

  remove(key: string): void {
    const fk = this.fullKey(key);
    this.memory.delete(fk);
    if (this.storage) {
      try {
        this.storage.removeItem(fk);
      } catch {
        // Ignore storage errors.
      }
    }
  }

  /**
   * Return fresh cache hit immediately; if stale, return stale data while kicking off
   * background revalidation; if missing/expired, await coalesced fetch.
   */
  async getOrRevalidate<T>(
    key: string,
    fetcher: () => Promise<T>,
    options?: {
      ttlMs?: number;
      staleMs?: number;
      onRevalidate?: (fresh: T) => void;
    },
  ): Promise<T> {
    const snap = this.getSnapshot<T>(key);
    if (snap && !snap.isStale) return snap.value;

    const refresh = (): Promise<T> => {
      const existing = this.inFlight.get(key) as Promise<T> | undefined;
      if (existing) return existing;
      const promise = fetcher()
        .then((fresh) => {
          this.set(key, fresh, options?.ttlMs, options?.staleMs);
          options?.onRevalidate?.(fresh);
          return fresh;
        })
        .finally(() => {
          this.inFlight.delete(key);
        });
      this.inFlight.set(key, promise);
      return promise;
    };

    if (snap && snap.isStale) {
      void refresh().catch(() => undefined);
      return snap.value;
    }
    return refresh();
  }
}
