import { describe, it, expect } from 'vitest';
import {
  createEmptyUsageState,
  recordSelection,
  searchGlobal,
  type GlobalSearchItem,
} from './search-engine';

const ITEMS: GlobalSearchItem[] = [
  { id: 'settings', label: 'System Settings', aliases: ['prefs', 'config'], category: 'setting' },
  { id: 'sync', label: 'Run Sync', keywords: 'refresh library', category: 'action', isCommand: true },
  { id: 'media', label: 'Media Library', keywords: 'movies anime series', category: 'media' },
];

describe('global-search engine (CUSM + vector learning)', () => {
  it('routes command prefix ">" exclusively to commands', () => {
    const res = searchGlobal('> sync', ITEMS);
    expect(res.map((r) => r.item.id)).toEqual(['sync']);
  });

  it('matches CUSM aliases and keywords', () => {
    const res = searchGlobal('prefs', ITEMS);
    expect(res[0]?.item.id).toBe('settings');
  });

  it('learns query->item vector associations from selections', () => {
    let usage = createEmptyUsageState();
    usage = recordSelection(usage, 'media', 'stream evening anime');
    usage = recordSelection(usage, 'media', 'watch anime night');
    const res = searchGlobal('evening anime', ITEMS, usage);
    expect(res[0]?.item.id).toBe('media');
    expect(usage.recents[0]).toBe('watch anime night');
  });
});
