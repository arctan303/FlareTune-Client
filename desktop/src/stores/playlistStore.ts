import { create } from 'zustand';
import { FAVORITE_PLAYLIST_NAME } from '../i18n/keys';
import {
  apiAddPlaylistTracks,
  apiCreatePlaylist,
  apiDeletePlaylist,
  apiGetLibrary,
  apiGetPlaylist,
  apiListFavorites,
  apiListPlaylists,
  apiRemovePlaylistTracks,
  apiToggleFavorite,
  apiToggleLibraryPin,
  apiUpdatePlaylist,
  normalizeIpcError,
} from '../lib/ipc';
import type { BrowsingSnapshot } from '../lib/browsingSnapshot';
import type { IpcError, LibraryPinItem, PlaylistDetail, PlaylistSummary } from '../types/ipc';
import { toastError } from './toastStore';
import { useEntityCacheStore } from './entityCacheStore';

interface PlaylistStoreState {
  playlists: PlaylistSummary[];
  favoritePlaylistId: string | null;
  favoritePlaylist: PlaylistDetail | null;
  favoriteIds: Set<string>;
  pinnedItems: LibraryPinItem[];
  libraryRevision: number;
  loading: boolean;
  playlistsError: IpcError | null;
  favoritesError: IpcError | null;
  pinsError: IpcError | null;

  loadAll: () => Promise<void>;
  refreshPlaylists: () => Promise<void>;
  refreshFavorites: () => Promise<void>;
  refreshLibraryPins: () => Promise<void>;
  isFavorite: (trackId: string | null | undefined) => boolean;
  toggleFavorite: (trackId: string) => Promise<boolean>;
  isPinned: (kind: 'artist' | 'album', id: string, source?: string | null) => boolean;
  togglePin: (item: {
    kind: 'artist' | 'album';
    id: string;
    source?: string | null;
  }) => Promise<boolean>;
  createPlaylist: (
    name: string,
    description?: string,
    trackIds?: string[]
  ) => Promise<PlaylistDetail | null>;
  updatePlaylist: (
    id: string,
    expectedRevision: number,
    name?: string,
    description?: string
  ) => Promise<PlaylistDetail | null>;
  deletePlaylist: (id: string, expectedRevision: number) => Promise<boolean>;
  addTracksToPlaylist: (
    playlistId: string,
    trackIds: string[],
    expectedRevision?: number
  ) => Promise<PlaylistDetail | null>;
  removeTracksFromPlaylist: (
    playlistId: string,
    trackIds: string[],
    expectedRevision?: number
  ) => Promise<PlaylistDetail | null>;
  hydrateFromSnapshot: (snapshot: BrowsingSnapshot) => void;
  reset: () => void;
}

function normalizePlaylistSummary(playlist: PlaylistSummary): PlaylistSummary {
  if (playlist.kind === 'favorite') {
    return { ...playlist, name: FAVORITE_PLAYLIST_NAME };
  }
  return playlist;
}

function normalizePlaylistDetail(playlist: PlaylistDetail): PlaylistDetail {
  if (playlist.kind === 'favorite') {
    return { ...playlist, name: FAVORITE_PLAYLIST_NAME, description: '' };
  }
  return playlist;
}

type StoreSet = (
  partial: Partial<PlaylistStoreState> | ((s: PlaylistStoreState) => Partial<PlaylistStoreState>)
) => void;
type StoreGet = () => PlaylistStoreState;

async function refreshPlaylistsImpl(
  set: StoreSet,
  get: StoreGet,
  notify: boolean
): Promise<IpcError | null> {
  try {
    const res = await apiListPlaylists();
    const sorted = [...(res.playlists ?? [])].map(normalizePlaylistSummary).sort((a, b) => {
      if (a.kind === 'favorite' && b.kind !== 'favorite') return -1;
      if (b.kind === 'favorite' && a.kind !== 'favorite') return 1;
      return 0;
    });
    const fav = sorted.find((p) => p.kind === 'favorite');
    set({
      playlists: sorted,
      favoritePlaylistId: fav?.id ?? get().favoritePlaylistId,
      playlistsError: null,
    });
    return null;
  } catch (err) {
    const error = normalizeIpcError(err);
    set({ playlistsError: error });
    if (notify) toastError(error, '加载歌单失败，请重试');
    return error;
  }
}

async function refreshFavoritesImpl(
  set: StoreSet,
  _get: StoreGet,
  notify: boolean
): Promise<IpcError | null> {
  try {
    const res = await apiListFavorites();
    const playlist = normalizePlaylistDetail(res.playlist);
    const ids = new Set<string>((playlist.tracks ?? []).map((t) => t.id));
    set({
      favoritePlaylistId: playlist.id,
      favoritePlaylist: playlist,
      favoriteIds: ids,
      favoritesError: null,
    });
    return null;
  } catch (err) {
    // Distinguish a real failure from an empty favorites list: keep any previously
    // loaded data, record the error and let the view offer a retry.
    const error = normalizeIpcError(err);
    set({ favoritesError: error });
    if (notify) toastError(error, '加载收藏失败，请重试');
    return error;
  }
}

async function refreshLibraryPinsImpl(
  set: StoreSet,
  _get: StoreGet,
  notify: boolean
): Promise<IpcError | null> {
  try {
    const res = await apiGetLibrary();
    const pins = (res.items ?? []).filter((it) => it.kind === 'artist' || it.kind === 'album');
    set({
      pinnedItems: pins,
      libraryRevision: res.revision ?? 0,
      pinsError: null,
    });
    return null;
  } catch (err) {
    const error = normalizeIpcError(err);
    set({ pinsError: error });
    if (notify) toastError(error, '加载曲库固定项失败，请重试');
    return error;
  }
}

export const usePlaylistStore = create<PlaylistStoreState>((set, get) => ({
  playlists: [],
  favoritePlaylistId: null,
  favoritePlaylist: null,
  favoriteIds: new Set<string>(),
  pinnedItems: [],
  libraryRevision: 0,
  loading: false,
  playlistsError: null,
  favoritesError: null,
  pinsError: null,

  loadAll: async () => {
    set({
      loading: true,
      playlistsError: null,
      favoritesError: null,
      pinsError: null,
    });
    // Child refreshes run quietly; loadAll aggregates and reports a single toast.
    // Each source keeps its own error field so retries can target the failed request.
    const results = await Promise.all([
      refreshPlaylistsImpl(set, get, false),
      refreshFavoritesImpl(set, get, false),
      refreshLibraryPinsImpl(set, get, false),
    ]);
    const firstError = results.find((err): err is IpcError => err !== null) ?? null;
    if (firstError) {
      toastError(firstError, '加载歌单数据失败，请重试');
    }
    set({ loading: false });
  },

  refreshPlaylists: async () => {
    await refreshPlaylistsImpl(set, get, true);
  },

  refreshFavorites: async () => {
    await refreshFavoritesImpl(set, get, true);
  },

  refreshLibraryPins: async () => {
    await refreshLibraryPinsImpl(set, get, true);
  },

  isFavorite: (trackId) => {
    if (!trackId) return false;
    return get().favoriteIds.has(trackId);
  },

  toggleFavorite: async (trackId) => {
    const prevIds = new Set(get().favoriteIds);
    const wasFav = prevIds.has(trackId);
    const nextFav = !wasFav;

    // Optimistic update
    const optimistic = new Set(prevIds);
    if (nextFav) optimistic.add(trackId);
    else optimistic.delete(trackId);
    set({ favoriteIds: optimistic });

    try {
      const res = await apiToggleFavorite({ trackId, favorite: nextFav });
      const normalized = res.playlist ? normalizePlaylistDetail(res.playlist) : null;
      if (normalized) {
        useEntityCacheStore.getState().setPlaylist(normalized.id, normalized);
      }
      const confirmedIds = new Set<string>((normalized?.tracks ?? []).map((t) => t.id));
      set((s) => ({
        favoriteIds: confirmedIds,
        favoritePlaylist: normalized ?? s.favoritePlaylist,
        favoritePlaylistId: normalized?.id ?? s.favoritePlaylistId,
        playlists: s.playlists.map((p) =>
          p.id === normalized?.id
            ? {
                ...p,
                name: FAVORITE_PLAYLIST_NAME,
                songCount: normalized.songCount,
                revision: normalized.revision,
              }
            : p
        ),
      }));
      return res.favorite;
    } catch (err) {
      // Rollback on failure
      set({ favoriteIds: prevIds });
      toastError(err, '收藏操作失败');
      return wasFav;
    }
  },

  isPinned: (kind, id, source) => {
    const isGroup = kind === 'artist' && id.startsWith('art_grp_');
    return get().pinnedItems.some((item) => {
      if (item.kind !== kind || item.id !== id) return false;
      if (isGroup || !source) return true;
      return !item.source || item.source === source;
    });
  },

  togglePin: async (item) => {
    const isGroup = item.kind === 'artist' && item.id.startsWith('art_grp_');
    const currentlyPinned = get().isPinned(item.kind, item.id, isGroup ? null : item.source);
    const action = currentlyPinned ? 'remove' : 'add';
    const payloadItem = isGroup
      ? { kind: item.kind, id: item.id }
      : { kind: item.kind, id: item.id, ...(item.source ? { source: item.source } : {}) };

    try {
      const res = await apiToggleLibraryPin({ action, item: payloadItem });
      const pins = (res.items ?? []).filter((it) => it.kind === 'artist' || it.kind === 'album');
      set({ pinnedItems: pins, libraryRevision: res.revision ?? 0 });
      return action === 'add';
    } catch (err) {
      toastError(err, '更新曲库固定项失败');
      return currentlyPinned;
    }
  },

  createPlaylist: async (name, description, trackIds) => {
    const trimmed = name.trim();
    if (!trimmed) return null;
    try {
      const res = await apiCreatePlaylist({
        name: trimmed,
        description: description?.trim() || undefined,
        trackIds: trackIds && trackIds.length > 0 ? trackIds : undefined,
        idempotencyKey: `pl_${Date.now()}_${Math.random().toString(36).slice(2, 8)}`,
      });
      await get().refreshPlaylists();
      return res.playlist;
    } catch (err) {
      toastError(err, '创建歌单失败');
      return null;
    }
  },

  updatePlaylist: async (id, expectedRevision, name, description) => {
    try {
      const res = await apiUpdatePlaylist({ id, expectedRevision, name, description });
      useEntityCacheStore.getState().setPlaylist(id, res.playlist);
      await get().refreshPlaylists();
      return res.playlist;
    } catch (err) {
      toastError(err, '保存歌单失败');
      return null;
    }
  },

  deletePlaylist: async (id, expectedRevision) => {
    try {
      await apiDeletePlaylist({ id, expectedRevision });
      useEntityCacheStore.getState().invalidatePlaylist(id);
      set((s) => ({
        playlists: s.playlists.filter((p) => p.id !== id),
      }));
      return true;
    } catch (err) {
      toastError(err, '删除歌单失败');
      return false;
    }
  },

  addTracksToPlaylist: async (playlistId, trackIds, expectedRevision) => {
    if (trackIds.length === 0) return null;
    try {
      let rev = expectedRevision;
      if (rev === undefined) {
        const found = get().playlists.find((p) => p.id === playlistId);
        rev = found?.revision;
      }
      if (rev === undefined) {
        const detail = await apiGetPlaylist({ id: playlistId });
        rev = detail.playlist.revision;
      }
      const res = await apiAddPlaylistTracks({ id: playlistId, expectedRevision: rev, trackIds });
      useEntityCacheStore.getState().setPlaylist(playlistId, res.playlist);
      await get().refreshPlaylists();
      if (playlistId === get().favoritePlaylistId) {
        const ids = new Set<string>((res.playlist.tracks ?? []).map((t) => t.id));
        set({ favoritePlaylist: res.playlist, favoriteIds: ids });
      }
      return res.playlist;
    } catch (err) {
      toastError(err, '加入歌单失败');
      return null;
    }
  },

  removeTracksFromPlaylist: async (playlistId, trackIds, expectedRevision) => {
    if (trackIds.length === 0) return null;
    try {
      let rev = expectedRevision;
      if (rev === undefined) {
        const found = get().playlists.find((p) => p.id === playlistId);
        rev = found?.revision;
      }
      if (rev === undefined) {
        const detail = await apiGetPlaylist({ id: playlistId });
        rev = detail.playlist.revision;
      }
      const res = await apiRemovePlaylistTracks({
        id: playlistId,
        expectedRevision: rev,
        trackIds,
      });
      useEntityCacheStore.getState().setPlaylist(playlistId, res.playlist);
      await get().refreshPlaylists();
      if (playlistId === get().favoritePlaylistId) {
        const ids = new Set<string>((res.playlist.tracks ?? []).map((t) => t.id));
        set({ favoritePlaylist: res.playlist, favoriteIds: ids });
      }
      return res.playlist;
    } catch (err) {
      toastError(err, '移除歌曲失败');
      return null;
    }
  },

  hydrateFromSnapshot: (snapshot) => {
    set((s) => ({
      playlists:
        s.playlists.length === 0 && snapshot.playlists.length > 0
          ? snapshot.playlists
          : s.playlists,
      pinnedItems:
        s.pinnedItems.length === 0 && snapshot.pinnedItems.length > 0
          ? snapshot.pinnedItems
          : s.pinnedItems,
      favoritePlaylistId: s.favoritePlaylistId ?? snapshot.favoritePlaylistId ?? null,
      favoriteIds:
        s.favoriteIds.size === 0 && snapshot.favoriteIds.length > 0
          ? new Set(snapshot.favoriteIds)
          : s.favoriteIds,
    }));
  },

  reset: () => {
    useEntityCacheStore.getState().clearAll();
    set({
      playlists: [],
      favoritePlaylistId: null,
      favoritePlaylist: null,
      favoriteIds: new Set<string>(),
      pinnedItems: [],
      libraryRevision: 0,
      loading: false,
      playlistsError: null,
      favoritesError: null,
      pinsError: null,
    });
  },
}));
