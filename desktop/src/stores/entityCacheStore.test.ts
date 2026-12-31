import { beforeEach, describe, expect, it, vi } from 'vitest';
import type {
  AlbumDetailResponse,
  ArtistDetailResponse,
  PlaylistDetail,
  UnifiedTrack,
} from '../types/ipc';
import {
  ENTITY_CACHE_MAX_ENTRIES,
  ENTITY_CACHE_TTL_MS,
  artistCacheKey,
  isCacheFresh,
  useEntityCacheStore,
} from './entityCacheStore';

function makeTrack(id: string, title = `Track ${id}`): UnifiedTrack {
  return {
    id,
    title,
    displayTitle: title,
    artist: 'Artist A',
    album: 'Album A',
    duration: 200,
    source: 'local',
    playable: true,
    cataloged: true,
  } as unknown as UnifiedTrack;
}

function makeArtist(id: string, tracks: UnifiedTrack[] = []): ArtistDetailResponse {
  return {
    id,
    name: `Artist ${id}`,
    source: 'local',
    tracks,
    albums: [],
    sources: ['local'],
    members: [],
  } as unknown as ArtistDetailResponse;
}

function makeAlbum(id: string, tracks: UnifiedTrack[] = []): AlbumDetailResponse {
  return {
    id,
    title: `Album ${id}`,
    artist: 'Artist A',
    source: 'local',
    tracks,
  } as unknown as AlbumDetailResponse;
}

function makePlaylist(id: string, tracks: UnifiedTrack[] = []): PlaylistDetail {
  return {
    id,
    name: `Playlist ${id}`,
    kind: 'custom',
    revision: 1,
    songCount: tracks.length,
    tracks,
  } as unknown as PlaylistDetail;
}

describe('entityCacheStore', () => {
  beforeEach(() => {
    useEntityCacheStore.getState().clearAll();
    vi.useRealTimers();
  });

  it('evicts least-recently-used entries when exceeding ENTITY_CACHE_MAX_ENTRIES', () => {
    vi.useFakeTimers();
    const store = useEntityCacheStore.getState();

    for (let i = 0; i < ENTITY_CACHE_MAX_ENTRIES; i += 1) {
      vi.setSystemTime(1000 + i * 10);
      store.setAlbum(`alb_${i}`, makeAlbum(`alb_${i}`));
    }

    // Touch alb_0 so alb_1 becomes the least recently used.
    vi.setSystemTime(10_000);
    expect(useEntityCacheStore.getState().getAlbum('alb_0')).not.toBeNull();

    vi.setSystemTime(10_100);
    useEntityCacheStore.getState().setAlbum('alb_new', makeAlbum('alb_new'));

    const albums = useEntityCacheStore.getState().albums;
    expect(Object.keys(albums)).toHaveLength(ENTITY_CACHE_MAX_ENTRIES);
    expect(albums.alb_0).toBeDefined();
    expect(albums.alb_1).toBeUndefined();
    expect(albums.alb_new).toBeDefined();
  });

  it('evaluates TTL freshness accurately', () => {
    expect(isCacheFresh(null, ENTITY_CACHE_TTL_MS, 1000)).toBe(false);
    expect(isCacheFresh({ fetchedAt: 1000 }, ENTITY_CACHE_TTL_MS, 1000 + ENTITY_CACHE_TTL_MS - 1)).toBe(
      true
    );
    expect(isCacheFresh({ fetchedAt: 1000 }, ENTITY_CACHE_TTL_MS, 1000 + ENTITY_CACHE_TTL_MS)).toBe(
      false
    );
  });

  it('invalidates all source variants for a specific artistId', () => {
    const store = useEntityCacheStore.getState();
    store.setArtist(artistCacheKey('a1', null), makeArtist('a1'));
    store.setArtist(artistCacheKey('a1', 'local'), makeArtist('a1'));
    store.setArtist(artistCacheKey('a2', null), makeArtist('a2'));

    store.invalidateArtist('a1');

    const artists = useEntityCacheStore.getState().artists;
    expect(artists[artistCacheKey('a1', null)]).toBeUndefined();
    expect(artists[artistCacheKey('a1', 'local')]).toBeUndefined();
    expect(artists[artistCacheKey('a2', null)]).toBeDefined();
  });

  it('patches updated track metadata across cached artists, albums, and playlists', () => {
    const store = useEntityCacheStore.getState();
    const t1 = makeTrack('t1', 'Old Title');
    const t2 = makeTrack('t2', 'Unchanged');

    store.setArtist(artistCacheKey('a1', null), makeArtist('a1', [t1, t2]));
    store.setAlbum('alb1', makeAlbum('alb1', [t1]));
    store.setPlaylist('pl1', makePlaylist('pl1', [t1, t2]));

    store.syncTrackMetadata({ ...t1, title: 'New Title', displayTitle: 'New Title' });

    const next = useEntityCacheStore.getState();
    expect(next.artists[artistCacheKey('a1', null)].data.tracks[0].title).toBe('New Title');
    expect(next.artists[artistCacheKey('a1', null)].data.tracks[1].title).toBe('Unchanged');
    expect(next.albums.alb1.data.tracks[0].title).toBe('New Title');
    expect(next.playlists.pl1.data.tracks[0].title).toBe('New Title');
  });

  it('does not overwrite existing fields with explicit undefined values', () => {
    const store = useEntityCacheStore.getState();
    const t1 = makeTrack('t1', 'Old Title');
    store.setArtist(artistCacheKey('a1', null), makeArtist('a1', [t1]));
    store.setAlbum('alb1', makeAlbum('alb1', [t1]));
    store.setPlaylist('pl1', makePlaylist('pl1', [t1]));

    store.syncTrackMetadata({
      ...t1,
      title: undefined,
      displayTitle: 'New Display',
      duration: undefined,
    } as unknown as UnifiedTrack);

    const next = useEntityCacheStore.getState();
    for (const updated of [
      next.artists[artistCacheKey('a1', null)].data.tracks[0],
      next.albums.alb1.data.tracks[0],
      next.playlists.pl1.data.tracks[0],
    ]) {
      expect(updated.title).toBe('Old Title');
      expect(updated.duration).toBe(200);
      expect(updated.displayTitle).toBe('New Display');
    }
  });
});
