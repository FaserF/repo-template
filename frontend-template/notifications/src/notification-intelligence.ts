/**
 * CUSM-derived Notification Intelligence: smart deep-link routing & per-category
 * notification preferences persisted in localStorage.
 */

export interface NotificationRouteRule {
  keywords: string[];
  route: string;
  category?: string;
}

export interface SmartNotificationLike {
  title?: string;
  message?: string;
  body?: string;
  category?: string;
  topic?: string;
  link?: string;
  url?: string;
}

export interface CategoryPreference {
  enabled: boolean;
  push: boolean;
  toast: boolean;
  sound: boolean;
}

const DEFAULT_PREF: CategoryPreference = { enabled: true, push: true, toast: true, sound: true };
const STORAGE_KEY = 'faserf_notification_category_prefs';

export function inferNotificationCategoryId(
  notif: SmartNotificationLike | null | undefined,
  rules: NotificationRouteRule[],
  fallback = 'general',
): string {
  if (!notif) return fallback;
  if (notif.category) return notif.category;
  const haystack = `${notif.title ?? ''} ${notif.message ?? ''} ${notif.body ?? ''} ${notif.topic ?? ''}`.toLowerCase();
  for (const rule of rules) {
    if (rule.category && rule.keywords.some((kw) => haystack.includes(kw.toLowerCase()))) {
      return rule.category;
    }
  }
  return notif.topic || fallback;
}

export function resolveSmartNotificationRoute(
  notif: SmartNotificationLike | null | undefined,
  rules: NotificationRouteRule[],
  options: { mapLink?: (link: string) => string | null; fallbackRoute?: string } = {},
): string {
  const fallback = options.fallbackRoute ?? './#notifications';
  if (!notif) return fallback;
  const explicitLink = notif.link || notif.url;
  if (explicitLink) {
    const mapped = options.mapLink ? options.mapLink(explicitLink) : explicitLink;
    if (mapped) return mapped;
  }
  const haystack = `${notif.title ?? ''} ${notif.message ?? ''} ${notif.body ?? ''} ${notif.topic ?? ''}`.toLowerCase();
  for (const rule of rules) {
    if (rule.keywords.some((kw) => haystack.includes(kw.toLowerCase()))) {
      return rule.route;
    }
  }
  return fallback;
}

export class NotificationCategoryPreferenceStore {
  private readonly storageKey: string;
  private cache: Record<string, CategoryPreference>;

  constructor(storageKey = STORAGE_KEY) {
    this.storageKey = storageKey;
    this.cache = this.load();
  }

  private load(): Record<string, CategoryPreference> {
    if (typeof localStorage === 'undefined') return {};
    try {
      const raw = localStorage.getItem(this.storageKey);
      return raw ? (JSON.parse(raw) as Record<string, CategoryPreference>) : {};
    } catch {
      return {};
    }
  }

  private save(): void {
    if (typeof localStorage === 'undefined') return;
    try {
      localStorage.setItem(this.storageKey, JSON.stringify(this.cache));
    } catch {
      // Ignore storage quota errors.
    }
  }

  get(categoryId: string): CategoryPreference {
    return { ...DEFAULT_PREF, ...(this.cache[categoryId] ?? {}) };
  }

  set(categoryId: string, patch: Partial<CategoryPreference>): CategoryPreference {
    const next: CategoryPreference = { ...this.get(categoryId), ...patch };
    this.cache[categoryId] = next;
    this.save();
    return next;
  }

  listAll(): Record<string, CategoryPreference> {
    return { ...this.cache };
  }

  shouldShowToast(categoryId: string): boolean {
    const p = this.get(categoryId);
    return p.enabled && p.toast;
  }

  shouldSendPush(categoryId: string): boolean {
    const p = this.get(categoryId);
    return p.enabled && p.push;
  }
}
