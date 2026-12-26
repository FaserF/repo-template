import { describe, expect, it } from 'vitest';
import {
  NotificationCategoryPreferenceStore,
  inferNotificationCategoryId,
  resolveSmartNotificationRoute,
} from './src/notification-intelligence';

describe('notification-intelligence', () => {
  const rules = [
    { keywords: ['music', 'album'], route: './#media', category: 'media' },
    { keywords: ['light', 'thermostat'], route: './#smarthome', category: 'smarthome' },
  ];

  it('infers categories and routes from keywords or explicit links', () => {
    expect(inferNotificationCategoryId({ title: 'New album released' }, rules)).toBe('media');
    expect(resolveSmartNotificationRoute({ message: 'Thermostat updated' }, rules)).toBe('./#smarthome');
    expect(resolveSmartNotificationRoute({ link: '/custom', title: 'New album' }, rules)).toBe('/custom');
  });

  it('persists per-category notification preferences', () => {
    const store = new NotificationCategoryPreferenceStore('test_notif_prefs_v1');
    expect(store.shouldSendPush('media')).toBe(true);
    store.set('media', { push: false, toast: true });
    expect(store.shouldSendPush('media')).toBe(false);
    expect(store.shouldShowToast('media')).toBe(true);
    store.set('media', { enabled: false });
    expect(store.shouldShowToast('media')).toBe(false);
  });
});
