export interface WebPushSubscribeOptions {
  vapidPublicKey: string;
  serviceWorkerPath?: string;
  onSubscription?: (subscription: PushSubscriptionJSON) => Promise<void> | void;
}

export interface NativeNotificationOptions {
  title: string;
  body?: string;
  tag?: string;
  icon?: string;
  silent?: boolean;
  requireInteraction?: boolean;
  actions?: Array<{ action: string; title: string }>;
  data?: Record<string, unknown>;
}

function urlBase64ToUint8Array(base64String: string): Uint8Array {
  const padding = '='.repeat((4 - (base64String.length % 4)) % 4);
  const base64 = (base64String + padding).replace(/-/g, '+').replace(/_/g, '/');
  const raw = atob(base64);
  const output = new Uint8Array(raw.length);
  for (let i = 0; i < raw.length; i++) output[i] = raw.charCodeAt(i);
  return output;
}

export class WebPushManager {
  static isSupported(): boolean {
    return typeof window !== 'undefined' && 'Notification' in window && 'serviceWorker' in navigator && 'PushManager' in window;
  }

  static async requestPermission(): Promise<NotificationPermission> {
    if (typeof window === 'undefined' || !('Notification' in window)) return 'denied';
    if (Notification.permission === 'granted') return 'granted';
    return Notification.requestPermission();
  }

  static async subscribe(options: WebPushSubscribeOptions): Promise<PushSubscriptionJSON | null> {
    if (!this.isSupported()) return null;
    const perm = await this.requestPermission();
    if (perm !== 'granted') return null;
    const reg = await navigator.serviceWorker.register(options.serviceWorkerPath ?? './sw.js');
    await navigator.serviceWorker.ready;
    const existing = await reg.pushManager.getSubscription();
    const sub = existing ?? await reg.pushManager.subscribe({
      userVisibleOnly: true,
      applicationServerKey: urlBase64ToUint8Array(options.vapidPublicKey) as unknown as BufferSource,
    });
    const json = sub.toJSON();
    if (options.onSubscription) await options.onSubscription(json);
    return json;
  }

  static shouldSuppressInAppOverlay(permission: NotificationPermission): boolean {
    return permission === 'granted';
  }

  static async syncAppBadge(count: number): Promise<void> {
    if (typeof navigator === 'undefined') return;
    const nav = navigator as Navigator & {
      setAppBadge?: (count?: number) => Promise<void>;
      clearAppBadge?: () => Promise<void>;
    };
    try {
      if (count > 0 && typeof nav.setAppBadge === 'function') {
        await nav.setAppBadge(count);
      } else if (count <= 0 && typeof nav.clearAppBadge === 'function') {
        await nav.clearAppBadge();
      }
    } catch {
      // Badging API unsupported or blocked by browser policy
    }
  }

  static async showNativeNotification(options: NativeNotificationOptions): Promise<boolean> {
    if (typeof window === 'undefined' || !('Notification' in window) || Notification.permission !== 'granted') {
      return false;
    }
    const init: NotificationOptions & { actions?: Array<{ action: string; title: string }>; renotify?: boolean } = {
      body: options.body ?? '',
      tag: options.tag,
      renotify: Boolean(options.tag),
      icon: options.icon ?? './pwa-192.png',
      badge: './pwa-192.png',
      silent: options.silent ?? false,
      requireInteraction: options.requireInteraction ?? false,
      ...(options.actions && options.actions.length > 0 ? { actions: options.actions.slice(0, 3) } : {}),
      data: options.data ?? {},
    };
    try {
      if ('serviceWorker' in navigator) {
        const reg = await navigator.serviceWorker.ready;
        if (reg && typeof reg.showNotification === 'function') {
          await reg.showNotification(options.title, init);
          return true;
        }
      }
      new Notification(options.title, init);
      return true;
    } catch {
      return false;
    }
  }

  static listenServiceWorkerMessages(
    handler: (payload: { type: string; notificationId?: string; action?: string; replyText?: string }) => void,
  ): () => void {
    if (typeof navigator === 'undefined' || !('serviceWorker' in navigator)) return () => {};
    const listener = (event: MessageEvent) => {
      if (event.data && typeof event.data === 'object' && typeof event.data.type === 'string') {
        handler(event.data);
      }
    };
    navigator.serviceWorker.addEventListener('message', listener);
    return () => navigator.serviceWorker.removeEventListener('message', listener);
  }
}
