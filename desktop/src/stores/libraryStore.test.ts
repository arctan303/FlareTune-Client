import { beforeEach, describe, expect, it, vi } from 'vitest';

const ipc = vi.hoisted(() => ({
  apiClearHistory: vi.fn(),
  apiFetchTracks: vi.fn(),
  apiGetHistory: vi.fn(),
  apiGetPlayStats: vi.fn(),
  apiListAlbums: vi.fn(),
  apiListArtists: vi.fn(),
  apiListSources: vi.fn(),
  apiRandomTracks: vi.fn(),
  apiSearch: vi.fn(),
  normalizeIpcError: vi.fn((err: unknown) => {
    const e = err as { code?: string; message?: string } | null;
    return { code: e?.code ?? 'E_IPC', message: e?.message ?? 'failed' };
  }),
}));

vi.mock('../lib/ipc', () => ipc);

import { useLibraryStore } from './libraryStore';

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

const searchResponse = (overrides: Partial<Record<string, unknown>> = {}) => ({
  tracks: [],
  artists: [],
  albums: [],
  nextCursor: null,
  sourceWarnings: [],
  ...overrides,
});

beforeEach(() => {
  vi.clearAllMocks();
  useLibraryStore.getState().reset();
});

describe('libraryStore search pagination', () => {
  it('queries tracks/artists/albums independently and stores their own cursors', async () => {
    ipc.apiSearch.mockImplementation(async (params: { type: string }) => {
      if (params.type === 'tracks') return searchResponse({ tracks: [{ id: 't1' }], nextCursor: 't-cur' });
      if (params.type === 'artists') return searchResponse({ artists: [{ id: 'ar1' }], nextCursor: 'a-cur' });
      return searchResponse({ albums: [{ id: 'al1' }], nextCursor: 'b-cur' });
    });

    await useLibraryStore.getState().runSearch('jay');

    expect(ipc.apiSearch).toHaveBeenCalledTimes(3);
    const types = ipc.apiSearch.mock.calls.map((c) => c[0].type).sort();
    expect(types).toEqual(['albums', 'artists', 'tracks']);
    const s = useLibraryStore.getState();
    expect(s.searchTracksCursor).toBe('t-cur');
    expect(s.searchArtistsCursor).toBe('a-cur');
    expect(s.searchAlbumsCursor).toBe('b-cur');
    expect(s.searchLoading).toBe(false);
  });

  it('loads the next page of artists with the artist cursor and keeps it on failure', async () => {
    ipc.apiSearch.mockImplementation(async (params: { type: string }) => {
      if (params.type === 'artists') {
        return searchResponse({ artists: [{ id: 'a1' }], nextCursor: 'a2' });
      }
      return searchResponse();
    });
    await useLibraryStore.getState().runSearch('jay');

    ipc.apiSearch.mockRejectedValueOnce({ code: 'E_NET', message: 'network down' });
    await useLibraryStore.getState().loadMoreSearch('artists');

    const failed = useLibraryStore.getState();
    expect(failed.searchArtistsCursor).toBe('a2');
    expect(failed.searchMoreError.artists?.code).toBe('E_NET');
    expect(failed.searchMoreLoading.artists).toBe(false);

    ipc.apiSearch.mockResolvedValueOnce(
      searchResponse({ artists: [{ id: 'a2' }], nextCursor: null })
    );
    await useLibraryStore.getState().loadMoreSearch('artists');

    const loaded = useLibraryStore.getState();
    expect(loaded.searchArtists.map((a) => a.id)).toEqual(['a1', 'a2']);
    expect(loaded.searchArtistsCursor).toBeNull();
    expect(loaded.searchMoreError.artists).toBeNull();
    const lastCall = ipc.apiSearch.mock.calls[ipc.apiSearch.mock.calls.length - 1]?.[0];
    expect(lastCall).toMatchObject({ type: 'artists', cursor: 'a2' });
  });

  it('ignores a slow response that was superseded by a newer query', async () => {
    const slow = deferred<ReturnType<typeof searchResponse>>();
    const fast = deferred<ReturnType<typeof searchResponse>>();

    ipc.apiSearch.mockImplementation(async (params: { type: string; q: string }) => {
      if (params.q === 'old') return slow.promise;
      if (params.type === 'tracks') return searchResponse({ tracks: [{ id: 'new-track' }] });
      if (params.type === 'artists') return fast.promise;
      return searchResponse({ albums: [] });
    });

    const first = useLibraryStore.getState().runSearch('old');
    const second = useLibraryStore.getState().runSearch('new');
    fast.resolve(searchResponse({ artists: [{ id: 'new-artist' }] }));
    await second;

    slow.resolve(searchResponse({ tracks: [{ id: 'stale-track' }] }));
    await first;

    const s = useLibraryStore.getState();
    expect(s.activeQuery).toBe('new');
    expect(s.searchTracks.map((t) => t.id)).toEqual(['new-track']);
    expect(s.searchArtists.map((a) => a.id)).toEqual(['new-artist']);
  });
});

describe('libraryStore error surfacing', () => {
  it('records history and album errors instead of swallowing them', async () => {
    ipc.apiGetHistory.mockRejectedValueOnce({ code: 'E_HIST', message: 'history failed' });
    await useLibraryStore.getState().fetchHistory();
    expect(useLibraryStore.getState().historyError?.code).toBe('E_HIST');

    ipc.apiListAlbums.mockRejectedValueOnce({ code: 'E_ALB', message: 'albums failed' });
    await useLibraryStore.getState().fetchAlbums();
    expect(useLibraryStore.getState().albumsError?.code).toBe('E_ALB');
    expect(useLibraryStore.getState().albumsLoaded).toBe(true);
  });

  it('keeps the artists cursor when load-more fails so retry continues', async () => {
    ipc.apiListArtists.mockResolvedValueOnce({ artists: [{ id: 'ar1' }], nextCursor: 'next-1' });
    await useLibraryStore.getState().fetchArtists();

    ipc.apiListArtists.mockRejectedValueOnce({ code: 'E_MORE', message: 'more failed' });
    await useLibraryStore.getState().loadMoreArtists();

    const s = useLibraryStore.getState();
    expect(s.artistsNextCursor).toBe('next-1');
    expect(s.artistsError?.code).toBe('E_MORE');
    expect(s.artists).toHaveLength(1);
  });
});
