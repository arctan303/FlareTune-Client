// @vitest-environment jsdom
import { beforeEach, describe, expect, it } from 'vitest';
import type { UnifiedTrack } from '../types/ipc';
import {
  clearBrowsingSnapshot,
  getBrowsingSnapshotKey,
  loadBrowsingSnapshot,
  saveBrowsingSnapshot,
  SNAPSHOT_VERSION,
  type BrowsingSnapshot,
} from './browsingSnapshot';

function makeTrack(id: string, title = `Track ${id}`): UnifiedTrack & { audioUrl?: string } {
  return {
    id,
    source: 'local',
    title,
    displayTitle: title,
    artist: 'Tester',
    album: 'Test Album',
    durationSec: 180,
    coverUrl: `/media/cover/${id}`,
    playable: true,
    audioUrl: `https://signed.example/audio/${id}`,
  } as unknown as UnifiedTrack & { audioUrl?: string };
}

function makeSnapshot(overrides?: Partial<BrowsingSnapshot>): BrowsingSnapshot {
  return {
    version: SNAPSHOT_VERSION,
    updatedAtMs: 123456,
    sources: [
      { id: 'local', displayName: 'Local', isExternal: false, status: 'ok', connected: true },
    ] as BrowsingSnapshot['sources'],
    history: {
      revision: 1,
      tracks: [],
      artists: [],
      collections: [],
    } as BrowsingSnapshot['history'],
    randomTracks: [makeTrack('r1')],
    tracks: [makeTrack('t1')],
    playlists: [],
    pinnedItems: [],
    favoritePlaylistId: 'fav-1',
    favoriteIds: ['t1'],
    ...overrides,
  };
}

describe('browsingSnapshot', () => {
  beforeEach(() => {
    window.localStorage.clear();
  });

  it('saves, loads, strips transient audioUrl, and isolates accounts', () => {
    const baseA = 'https://tune-a.example/';
    const baseB = 'https://tune-b.example';

    expect(saveBrowsingSnapshot(baseA, 'user-1', makeSnapshot())).toBe(true);

    const loaded = loadBrowsingSnapshot('https://tune-a.example', 'user-1');
    expect(loaded).not.toBeNull();
    expect(loaded?.tracks).toHaveLength(1);
    expect(loaded?.tracks[0].id).toBe('t1');
    expect((loaded?.tracks[0] as { audioUrl?: string }).audioUrl).toBeUndefined();
    expect(loaded?.favoritePlaylistId).toBe('fav-1');

    // Different account or instance origin must not see user-1 snapshot
    expect(loadBrowsingSnapshot(baseA, 'user-2')).toBeNull();
    expect(loadBrowsingSnapshot(baseB, 'user-1')).toBeNull();

    clearBrowsingSnapshot(baseA, 'user-1');
    expect(loadBrowsingSnapshot(baseA, 'user-1')).toBeNull();
  });

  it('discards corrupt or wrong-version snapshots safely', () => {
    const key = getBrowsingSnapshotKey('https://tune.example', 'u1')!;
    window.localStorage.setItem(key, '{not-json');
    expect(loadBrowsingSnapshot('https://tune.example', 'u1')).toBeNull();
    expect(window.localStorage.getItem(key)).toBeNull();

    window.localStorage.setItem(key, JSON.stringify({ version: 999, tracks: [makeTrack('x')] }));
    expect(loadBrowsingSnapshot('https://tune.example', 'u1')).toBeNull();
    expect(window.localStorage.getItem(key)).toBeNull();
  });
});
