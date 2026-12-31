import { create } from 'zustand';
import type {
  AlbumDetailResponse,
  ArtistDetailResponse,
  PlaylistDetail,
  UnifiedTrack,
} from '../types/ipc';

export const ENTITY_CACHE_MAX_ENTRIES = 50;
export const ENTITY_CACHE_TTL_MS = 3 * 60 * 1000;

export interface CacheEntry<T> {
  data: T;
  fetchedAt: number;
  lastAccessAt: number;
}

export function artistCacheKey(artistId: string, source?: string | null): string {
  return `${artistId}::${source ?? ''}`;
}

export function isCacheFresh(
  entry: { fetchedAt: number } | null | undefined,
  ttlMs: number = ENTITY_CACHE_TTL_MS,
  now: number = Date.now()
): boolean {
  if (!entry) return false;
  return now - entry.fetchedAt < ttlMs;
}

type CacheKind = 'artist' | 'album' | 'playlist';

/**
 * LRU touch timestamps live outside the reactive store so read-side lookups
 * (`getArtist/getAlbum/getPlaylist`, called during render for initial state)
 * never write to the store while React is rendering.
 */
const accessTimes = new Map<string, number>();

function touchAccess(kind: CacheKind, key: string, now: number) {
  accessTimes.set(`${kind}:${key}`, now);
}

function clearAccess(kind: CacheKind, key?: string) {
  if (key === undefined) {
    for (const k of [...accessTimes.keys()]) {
      if (k.startsWith(`${kind}:`)) accessTimes.delete(k);
    }
    return;
  }
  accessTimes.delete(`${kind}:${key}`);
}

function clearAllAccess() {
  accessTimes.clear();
}

function pruneLru<T>(
  map: Record<string, CacheEntry<T>>,
  kind: CacheKind,
  maxEntries: number = ENTITY_CACHE_MAX_ENTRIES
): Record<string, CacheEntry<T>> {
  const keys = Object.keys(map);
  if (keys.length <= maxEntries) return map;
  const accessOf = (key: string) => accessTimes.get(`${kind}:${key}`) ?? map[key].lastAccessAt;
  keys.sort((a, b) => accessOf(a) - accessOf(b));
  const next = { ...map };
  const removeCount = keys.length - maxEntries;
  for (let i = 0; i < removeCount; i += 1) {
    delete next[keys[i]];
  }
  return next;
}

function patchTrackList(tracks: UnifiedTrack[], updated: UnifiedTrack): UnifiedTrack[] {
  // Never let explicit `undefined` fields on a partial metadata update wipe out existing values.
  const patch: Record<string, unknown> = {};
  for (const [key, value] of Object.entries(updated)) {
    if (value !== undefined) patch[key] = value;
  }
  let changed = false;
  const next = tracks.map((t) => {
    if (t.id !== updated.id) return t;
    changed = true;
    return { ...t, ...patch } as UnifiedTrack;
  });
  return changed ? next : tracks;
}

interface EntityCacheState {
  artists: Record<string, CacheEntry<ArtistDetailResponse>>;
  albums: Record<string, CacheEntry<AlbumDetailResponse>>;
  playlists: Record<string, CacheEntry<PlaylistDetail>>;

  getArtist: (key: string) => CacheEntry<ArtistDetailResponse> | null;
  setArtist: (key: string, data: ArtistDetailResponse) => void;
  invalidateArtist: (artistId?: string) => void;

  getAlbum: (albumId: string) => CacheEntry<AlbumDetailResponse> | null;
  setAlbum: (albumId: string, data: AlbumDetailResponse) => void;
  invalidateAlbum: (albumId?: string) => void;

  getPlaylist: (playlistId: string) => CacheEntry<PlaylistDetail> | null;
  setPlaylist: (playlistId: string, data: PlaylistDetail) => void;
  invalidatePlaylist: (playlistId?: string) => void;

  syncTrackMetadata: (updated: UnifiedTrack) => void;
  clearAll: () => void;
}

export const useEntityCacheStore = create<EntityCacheState>((set, get) => ({
  artists: {},
  albums: {},
  playlists: {},

  getArtist: (key) => {
    const entry = get().artists[key];
    if (!entry) return null;
    touchAccess('artist', key, Date.now());
    return entry;
  },

  setArtist: (key, data) => {
    const now = Date.now();
    touchAccess('artist', key, now);
    set((s) => ({
      artists: pruneLru(
        {
          ...s.artists,
          [key]: { data, fetchedAt: now, lastAccessAt: now },
        },
        'artist'
      ),
    }));
  },

  invalidateArtist: (artistId) => {
    if (!artistId) {
      clearAccess('artist');
      set({ artists: {} });
      return;
    }
    const prefix = `${artistId}::`;
    const artists = get().artists;
    const keysToRemove = Object.keys(artists).filter((k) => k.startsWith(prefix));
    if (keysToRemove.length === 0) return;
    for (const k of keysToRemove) clearAccess('artist', k);
    const next = { ...artists };
    for (const k of keysToRemove) delete next[k];
    set({ artists: next });
  },

  getAlbum: (albumId) => {
    const entry = get().albums[albumId];
    if (!entry) return null;
    touchAccess('album', albumId, Date.now());
    return entry;
  },

  setAlbum: (albumId, data) => {
    const now = Date.now();
    touchAccess('album', albumId, now);
    set((s) => ({
      albums: pruneLru(
        {
          ...s.albums,
          [albumId]: { data, fetchedAt: now, lastAccessAt: now },
        },
        'album'
      ),
    }));
  },

  invalidateAlbum: (albumId) => {
    if (!albumId) {
      clearAccess('album');
      set({ albums: {} });
      return;
    }
    const albums = get().albums;
    if (!Object.prototype.hasOwnProperty.call(albums, albumId)) return;
    clearAccess('album', albumId);
    const next = { ...albums };
    delete next[albumId];
    set({ albums: next });
  },

  getPlaylist: (playlistId) => {
    const entry = get().playlists[playlistId];
    if (!entry) return null;
    touchAccess('playlist', playlistId, Date.now());
    return entry;
  },

  setPlaylist: (playlistId, data) => {
    const now = Date.now();
    touchAccess('playlist', playlistId, now);
    set((s) => ({
      playlists: pruneLru(
        {
          ...s.playlists,
          [playlistId]: { data, fetchedAt: now, lastAccessAt: now },
        },
        'playlist'
      ),
    }));
  },

  invalidatePlaylist: (playlistId) => {
    if (!playlistId) {
      clearAccess('playlist');
      set({ playlists: {} });
      return;
    }
    const playlists = get().playlists;
    if (!Object.prototype.hasOwnProperty.call(playlists, playlistId)) return;
    clearAccess('playlist', playlistId);
    const next = { ...playlists };
    delete next[playlistId];
    set({ playlists: next });
  },

  syncTrackMetadata: (updated) => {
    const state = get();
    let artistsChanged = false;
    const nextArtists: Record<string, CacheEntry<ArtistDetailResponse>> = {};
    for (const [k, entry] of Object.entries(state.artists)) {
      const patched = patchTrackList(entry.data.tracks, updated);
      if (patched !== entry.data.tracks) {
        artistsChanged = true;
        nextArtists[k] = { ...entry, data: { ...entry.data, tracks: patched } };
      } else {
        nextArtists[k] = entry;
      }
    }

    let albumsChanged = false;
    const nextAlbums: Record<string, CacheEntry<AlbumDetailResponse>> = {};
    for (const [k, entry] of Object.entries(state.albums)) {
      const patched = patchTrackList(entry.data.tracks, updated);
      if (patched !== entry.data.tracks) {
        albumsChanged = true;
        nextAlbums[k] = { ...entry, data: { ...entry.data, tracks: patched } };
      } else {
        nextAlbums[k] = entry;
      }
    }

    let playlistsChanged = false;
    const nextPlaylists: Record<string, CacheEntry<PlaylistDetail>> = {};
    for (const [k, entry] of Object.entries(state.playlists)) {
      const patched = patchTrackList(entry.data.tracks, updated);
      if (patched !== entry.data.tracks) {
        playlistsChanged = true;
        nextPlaylists[k] = { ...entry, data: { ...entry.data, tracks: patched } };
      } else {
        nextPlaylists[k] = entry;
      }
    }

    if (!artistsChanged && !albumsChanged && !playlistsChanged) return;
    set({
      ...(artistsChanged ? { artists: nextArtists } : {}),
      ...(albumsChanged ? { albums: nextAlbums } : {}),
      ...(playlistsChanged ? { playlists: nextPlaylists } : {}),
    });
  },

  clearAll: () => {
    clearAllAccess();
    set({ artists: {}, albums: {}, playlists: {} });
  },
}));
