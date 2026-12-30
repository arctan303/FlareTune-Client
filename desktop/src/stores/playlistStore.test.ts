import { beforeEach, describe, expect, it, vi } from 'vitest';

const ipc = vi.hoisted(() => ({
  apiAddPlaylistTracks: vi.fn(),
  apiCreatePlaylist: vi.fn(),
  apiDeletePlaylist: vi.fn(),
  apiGetLibrary: vi.fn(),
  apiGetPlaylist: vi.fn(),
  apiListFavorites: vi.fn(),
  apiListPlaylists: vi.fn(),
  apiRemovePlaylistTracks: vi.fn(),
  apiToggleFavorite: vi.fn(),
  apiToggleLibraryPin: vi.fn(),
  apiUpdatePlaylist: vi.fn(),
  normalizeIpcError: vi.fn((err: unknown) => {
    const e = err as { code?: string; message?: string } | null;
    return { code: e?.code ?? 'E_IPC', message: e?.message ?? 'failed' };
  }),
}));

vi.mock('../lib/ipc', () => ipc);

import { usePlaylistStore } from './playlistStore';
import { useEntityCacheStore } from './entityCacheStore';
import { useToastStore } from './toastStore';

const favoriteResponse = (trackIds: string[]) => ({
  playlist: {
    id: 'fav',
    kind: 'favorite',
    name: '我的收藏',
    revision: 1,
    songCount: trackIds.length,
    tracks: trackIds.map((id) => ({ id, title: `Track ${id}` })),
  },
});

beforeEach(() => {
  vi.clearAllMocks();
  useToastStore.getState().clear();
  useEntityCacheStore.getState().clearAll();
  usePlaylistStore.getState().reset();
  ipc.apiGetLibrary.mockResolvedValue({ revision: 1, items: [] });
  ipc.apiListPlaylists.mockResolvedValue({ playlists: [] });
  ipc.apiListFavorites.mockResolvedValue(favoriteResponse([]));
});

describe('playlistStore refresh error handling', () => {
  it('surfaces a first-time favorites failure instead of treating it as an empty list', async () => {
    ipc.apiListFavorites.mockRejectedValueOnce({ code: 'E_FAV', message: '' });
    await usePlaylistStore.getState().refreshFavorites();

    const s = usePlaylistStore.getState();
    expect(s.favoritesError?.code).toBe('E_FAV');
    expect(s.playlistsError).toBeNull();
    expect(s.pinsError).toBeNull();
    expect(s.favoritePlaylist).toBeNull();
    expect(s.favoriteIds.size).toBe(0);
    const toasts = useToastStore.getState().toasts;
    expect(toasts).toHaveLength(1);
    expect(toasts[0].kind).toBe('error');
  });

  it('keeps previously loaded favorites when a refresh fails, and clears error on success', async () => {
    ipc.apiListFavorites.mockResolvedValueOnce(favoriteResponse(['t1']));
    await usePlaylistStore.getState().refreshFavorites();
    expect(usePlaylistStore.getState().favoriteIds.has('t1')).toBe(true);

    ipc.apiListFavorites.mockRejectedValueOnce({ code: 'E_FAV', message: '收藏服务不可用' });
    await usePlaylistStore.getState().refreshFavorites();
    let s = usePlaylistStore.getState();
    expect(s.favoritesError?.code).toBe('E_FAV');
    expect(s.favoritePlaylist?.tracks.map((t) => t.id)).toEqual(['t1']);
    expect(s.favoriteIds.has('t1')).toBe(true);

    ipc.apiListFavorites.mockResolvedValueOnce(favoriteResponse(['t1', 't2']));
    await usePlaylistStore.getState().refreshFavorites();
    s = usePlaylistStore.getState();
    expect(s.favoritesError).toBeNull();
    expect(s.favoriteIds.has('t2')).toBe(true);
  });

  it('toasts and stores error on standalone refreshPlaylists / refreshLibraryPins failures without cross-pollution', async () => {
    ipc.apiListPlaylists.mockRejectedValueOnce({ code: 'E_PL', message: '歌单拉取失败' });
    await usePlaylistStore.getState().refreshPlaylists();
    expect(usePlaylistStore.getState().playlistsError?.code).toBe('E_PL');
    expect(usePlaylistStore.getState().favoritesError).toBeNull();

    // Refreshing another source must neither clear nor be cleared by playlistsError.
    await usePlaylistStore.getState().refreshFavorites();
    expect(usePlaylistStore.getState().favoritesError).toBeNull();
    expect(usePlaylistStore.getState().playlistsError?.code).toBe('E_PL');

    ipc.apiGetLibrary.mockRejectedValueOnce({ code: 'E_LIB', message: '曲库拉取失败' });
    await usePlaylistStore.getState().refreshLibraryPins();
    expect(usePlaylistStore.getState().pinsError?.code).toBe('E_LIB');
    expect(usePlaylistStore.getState().playlistsError?.code).toBe('E_PL');

    ipc.apiListPlaylists.mockResolvedValueOnce({ playlists: [] });
    await usePlaylistStore.getState().refreshPlaylists();
    expect(usePlaylistStore.getState().playlistsError).toBeNull();
    expect(usePlaylistStore.getState().pinsError?.code).toBe('E_LIB');
  });

  it('loadAll aggregates failures into a single toast while keeping per-source errors', async () => {
    ipc.apiListPlaylists.mockRejectedValueOnce({ code: 'E_PL', message: '歌单拉取失败' });
    ipc.apiListFavorites.mockRejectedValueOnce({ code: 'E_FAV', message: '收藏拉取失败' });
    ipc.apiGetLibrary.mockRejectedValueOnce({ code: 'E_LIB', message: '曲库拉取失败' });

    await usePlaylistStore.getState().loadAll();

    const s = usePlaylistStore.getState();
    expect(s.loading).toBe(false);
    expect(s.playlistsError?.code).toBe('E_PL');
    expect(s.favoritesError?.code).toBe('E_FAV');
    expect(s.pinsError?.code).toBe('E_LIB');
    const toasts = useToastStore.getState().toasts;
    expect(toasts).toHaveLength(1);
    expect(toasts[0].kind).toBe('error');
  });

  it('loadAll recovers cleanly when all child refreshes succeed', async () => {
    await usePlaylistStore.getState().loadAll();
    const s = usePlaylistStore.getState();
    expect(s.loading).toBe(false);
    expect(s.playlistsError).toBeNull();
    expect(s.favoritesError).toBeNull();
    expect(s.pinsError).toBeNull();
    expect(useToastStore.getState().toasts).toHaveLength(0);
  });

  it('does not pollute refresh error fields when create/delete mutations fail', async () => {
    ipc.apiCreatePlaylist.mockRejectedValueOnce({ code: 'E_CREATE', message: '创建失败' });
    const created = await usePlaylistStore.getState().createPlaylist('新歌单');
    expect(created).toBeNull();

    ipc.apiDeletePlaylist.mockRejectedValueOnce({ code: 'E_DELETE', message: '删除失败' });
    const deleted = await usePlaylistStore.getState().deletePlaylist('pl-1', 1);
    expect(deleted).toBe(false);

    const s = usePlaylistStore.getState();
    expect(s.playlistsError).toBeNull();
    expect(s.favoritesError).toBeNull();
    expect(s.pinsError).toBeNull();
    const toasts = useToastStore.getState().toasts;
    expect(toasts.map((t) => t.message)).toEqual(['创建歌单失败', '删除歌单失败']);
  });
});
