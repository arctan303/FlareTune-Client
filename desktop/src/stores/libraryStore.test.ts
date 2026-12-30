import { beforeEach, describe, expect, it, vi } from 'vitest';
import { describeError } from '../i18n/errorMessages';
import { PLAY_STATS_ERROR_KEY, SOURCES_ERROR_KEY } from '../i18n/keys';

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
      if (params.type === 'tracks')
        return searchResponse({ tracks: [{ id: 't1' }], nextCursor: 't-cur' });
      if (params.type === 'artists')
        return searchResponse({ artists: [{ id: 'ar1' }], nextCursor: 'a-cur' });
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

describe('libraryStore error fields for play stats and sources', () => {
  it('records a readable play stats error and clears it after a successful retry', async () => {
    ipc.apiGetPlayStats.mockRejectedValueOnce({ code: 'E_STATS', message: '' });
    await useLibraryStore.getState().fetchPlayStats();

    let s = useLibraryStore.getState();
    expect(s.playStatsLoading).toBe(false);
    expect(s.playStatsError?.code).toBe('E_STATS');
    expect(describeError(s.playStatsError, PLAY_STATS_ERROR_KEY)).toBe('加载播放统计失败，请重试');

    ipc.apiGetPlayStats.mockResolvedValueOnce({ tracks: [], totalUniqueSongs: 0, totalPlays: 0 });
    await useLibraryStore.getState().fetchPlayStats();
    s = useLibraryStore.getState();
    expect(s.playStatsError).toBeNull();
    expect(s.playStats).not.toBeNull();
  });

  it('records a sources error, keeps cached sources, and clears after retry succeeds', async () => {
    ipc.apiListSources.mockRejectedValueOnce({ code: 'E_SRC', message: '音源服务不可用' });
    await useLibraryStore.getState().fetchSources();
    let s = useLibraryStore.getState();
    expect(s.sourcesError?.code).toBe('E_SRC');
    expect(describeError(s.sourcesError, SOURCES_ERROR_KEY)).toBe('加载音源列表失败，请重试');
    expect(s.sourcesLoaded).toBe(true);

    ipc.apiListSources.mockResolvedValueOnce({ sources: [{ id: 'local' }] });
    await useLibraryStore.getState().fetchSources();
    s = useLibraryStore.getState();
    expect(s.sourcesError).toBeNull();
    expect(s.sources).toHaveLength(1);

    ipc.apiListSources.mockRejectedValueOnce({ code: 'E_SRC', message: '音源服务不可用' });
    await useLibraryStore.getState().fetchSources();
    s = useLibraryStore.getState();
    expect(s.sourcesError?.code).toBe('E_SRC');
    expect(describeError(s.sourcesError, SOURCES_ERROR_KEY)).toBe('加载音源列表失败，请重试');
    expect(s.sources).toHaveLength(1);
  });
});

describe('libraryStore request sequencing', () => {
  it('discards a stale fetchTracks response that resolves after a newer fetch', async () => {
    const slow = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    const fast = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks
      .mockImplementationOnce(() => slow.promise)
      .mockImplementationOnce(() => fast.promise);

    const first = useLibraryStore.getState().fetchTracks(true);
    useLibraryStore.setState({ language: 'en' });
    const second = useLibraryStore.getState().fetchTracks(true);

    fast.resolve({ tracks: [{ id: 'new-track' }], nextCursor: 'new-cur' });
    await second;
    slow.resolve({ tracks: [{ id: 'old-track' }], nextCursor: 'old-cur' });
    await first;

    const s = useLibraryStore.getState();
    expect(s.tracks.map((t) => t.id)).toEqual(['new-track']);
    expect(s.nextCursor).toBe('new-cur');
    expect(s.loading).toBe(false);
    expect(s.error).toBeNull();
  });

  it('discards a stale fetchTracks rejection without overwriting the newer result', async () => {
    const slow = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks
      .mockImplementationOnce(() => slow.promise)
      .mockResolvedValueOnce({ tracks: [{ id: 'fresh' }], nextCursor: null });

    const first = useLibraryStore.getState().fetchTracks(true);
    const second = useLibraryStore.getState().fetchTracks(true);
    await second;
    slow.reject({ code: 'E_STALE', message: 'stale failure' });
    await first;

    const s = useLibraryStore.getState();
    expect(s.tracks.map((t) => t.id)).toEqual(['fresh']);
    expect(s.error).toBeNull();
  });

  it('loadMoreTracks merges into the latest list and drops stale pages after filter changes', async () => {
    ipc.apiFetchTracks.mockResolvedValueOnce({ tracks: [{ id: 't1' }], nextCursor: 'cur-1' });
    await useLibraryStore.getState().fetchTracks(true);

    const more = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks.mockImplementationOnce(() => more.promise);
    const loading = useLibraryStore.getState().loadMoreTracks();
    // A concurrent metadata refresh appended a row while the page was in flight.
    useLibraryStore.setState({
      tracks: [...useLibraryStore.getState().tracks, { id: 't-local' } as never],
    });
    more.resolve({ tracks: [{ id: 't2' }], nextCursor: 'cur-2' });
    await expect(loading).resolves.toBe(true);
    expect(useLibraryStore.getState().tracks.map((t) => t.id)).toEqual(['t1', 't-local', 't2']);
    expect(useLibraryStore.getState().nextCursor).toBe('cur-2');

    // Now a stale load-more whose filter changed mid-flight must be dropped.
    const stalePage = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks.mockImplementationOnce(() => stalePage.promise);
    const staleLoading = useLibraryStore.getState().loadMoreTracks();
    useLibraryStore.setState({ sort: 'asc' });
    stalePage.resolve({ tracks: [{ id: 't3' }], nextCursor: 'cur-3' });
    // Superseded pages resolve true (non-failure) so InfiniteScrollTrigger never shows failure UI.
    await expect(staleLoading).resolves.toBe(true);
    const s = useLibraryStore.getState();
    expect(s.tracks.map((t) => t.id)).toEqual(['t1', 't-local', 't2']);
    expect(s.nextCursor).toBe('cur-2');
    expect(s.loadingMore).toBe(false);
  });

  it('discards stale artist and album load-more responses after a newer first-page fetch', async () => {
    ipc.apiListArtists.mockResolvedValueOnce({ artists: [{ id: 'a1' }], nextCursor: 'a-cur' });
    await useLibraryStore.getState().fetchArtists();

    const staleArtists = deferred<{ artists: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiListArtists.mockImplementationOnce(() => staleArtists.promise);
    const moreArtists = useLibraryStore.getState().loadMoreArtists();
    ipc.apiListArtists.mockResolvedValueOnce({ artists: [{ id: 'a-new' }], nextCursor: null });
    await useLibraryStore.getState().fetchArtists();
    staleArtists.resolve({ artists: [{ id: 'a-stale' }], nextCursor: 'a-cur-2' });
    await expect(moreArtists).resolves.toBe(true);
    expect(useLibraryStore.getState().artists.map((a) => a.id)).toEqual(['a-new']);
    expect(useLibraryStore.getState().artistsNextCursor).toBeNull();

    ipc.apiListAlbums.mockResolvedValueOnce({ albums: [{ id: 'b1' }], nextCursor: 'b-cur' });
    await useLibraryStore.getState().fetchAlbums();
    const staleAlbums = deferred<{ albums: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiListAlbums.mockImplementationOnce(() => staleAlbums.promise);
    const moreAlbums = useLibraryStore.getState().loadMoreAlbums();
    ipc.apiListAlbums.mockResolvedValueOnce({ albums: [{ id: 'b-new' }], nextCursor: null });
    await useLibraryStore.getState().fetchAlbums();
    staleAlbums.resolve({ albums: [{ id: 'b-stale' }], nextCursor: 'b-cur-2' });
    await expect(moreAlbums).resolves.toBe(true);
    expect(useLibraryStore.getState().albums.map((b) => b.id)).toEqual(['b-new']);
    expect(useLibraryStore.getState().albumsNextCursor).toBeNull();
  });

  it('stale page A neither clears loadingMore of newer page B nor reports failure', async () => {
    // Tracks: A in flight -> first-page refresh -> page B in flight -> A settles.
    ipc.apiFetchTracks.mockResolvedValueOnce({ tracks: [{ id: 't1' }], nextCursor: 'cur-1' });
    await useLibraryStore.getState().fetchTracks(true);

    const staleA = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks.mockImplementationOnce(() => staleA.promise);
    const pageA = useLibraryStore.getState().loadMoreTracks();
    expect(useLibraryStore.getState().loadingMore).toBe(true);

    ipc.apiFetchTracks.mockResolvedValueOnce({ tracks: [{ id: 't-new' }], nextCursor: 'cur-new' });
    await useLibraryStore.getState().fetchTracks(true);
    expect(useLibraryStore.getState().loadingMore).toBe(false);

    const freshB = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks.mockImplementationOnce(() => freshB.promise);
    const pageB = useLibraryStore.getState().loadMoreTracks();
    expect(useLibraryStore.getState().loadingMore).toBe(true);

    staleA.resolve({ tracks: [{ id: 't-stale' }], nextCursor: 'cur-stale' });
    await expect(pageA).resolves.toBe(true);
    expect(useLibraryStore.getState().loadingMore).toBe(true);
    expect(useLibraryStore.getState().tracks.map((t) => t.id)).toEqual(['t-new']);

    freshB.resolve({ tracks: [{ id: 't2' }], nextCursor: null });
    await expect(pageB).resolves.toBe(true);
    expect(useLibraryStore.getState().loadingMore).toBe(false);
    expect(useLibraryStore.getState().tracks.map((t) => t.id)).toEqual(['t-new', 't2']);

    // Tracks: stale rejection from A must also leave B's loadingMore and error untouched.
    ipc.apiFetchTracks.mockResolvedValueOnce({ tracks: [{ id: 'x1' }], nextCursor: 'x-cur' });
    await useLibraryStore.getState().fetchTracks(true);
    const rejectA = deferred<{ tracks: Array<{ id: string }> }>();
    ipc.apiFetchTracks.mockImplementationOnce(() => rejectA.promise);
    const pageA2 = useLibraryStore.getState().loadMoreTracks();
    ipc.apiFetchTracks.mockResolvedValueOnce({
      tracks: [{ id: 'x-fresh' }],
      nextCursor: 'x-cur-2',
    });
    await useLibraryStore.getState().fetchTracks(true);
    const freshB2 = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks.mockImplementationOnce(() => freshB2.promise);
    const pageB2 = useLibraryStore.getState().loadMoreTracks();
    rejectA.reject({ code: 'E_STALE_PAGE', message: 'stale page failed' });
    await expect(pageA2).resolves.toBe(true);
    expect(useLibraryStore.getState().loadingMore).toBe(true);
    expect(useLibraryStore.getState().error).toBeNull();
    freshB2.resolve({ tracks: [{ id: 'x2' }], nextCursor: null });
    await expect(pageB2).resolves.toBe(true);

    // Artists & albums: same A -> first-page -> B isolation.
    ipc.apiListArtists.mockResolvedValueOnce({ artists: [{ id: 'a1' }], nextCursor: 'a-cur' });
    await useLibraryStore.getState().fetchArtists();
    const artA = deferred<{ artists: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiListArtists.mockImplementationOnce(() => artA.promise);
    const moreArtA = useLibraryStore.getState().loadMoreArtists();
    ipc.apiListArtists.mockResolvedValueOnce({
      artists: [{ id: 'a-new' }],
      nextCursor: 'a-new-cur',
    });
    await useLibraryStore.getState().fetchArtists();
    const artB = deferred<{ artists: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiListArtists.mockImplementationOnce(() => artB.promise);
    const moreArtB = useLibraryStore.getState().loadMoreArtists();
    artA.resolve({ artists: [{ id: 'a-stale' }], nextCursor: null });
    await expect(moreArtA).resolves.toBe(true);
    expect(useLibraryStore.getState().artistsLoadingMore).toBe(true);
    artB.resolve({ artists: [{ id: 'a2' }], nextCursor: null });
    await expect(moreArtB).resolves.toBe(true);
    expect(useLibraryStore.getState().artists.map((a) => a.id)).toEqual(['a-new', 'a2']);

    ipc.apiListAlbums.mockResolvedValueOnce({ albums: [{ id: 'b1' }], nextCursor: 'b-cur' });
    await useLibraryStore.getState().fetchAlbums();
    const albA = deferred<{ albums: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiListAlbums.mockImplementationOnce(() => albA.promise);
    const moreAlbA = useLibraryStore.getState().loadMoreAlbums();
    ipc.apiListAlbums.mockResolvedValueOnce({ albums: [{ id: 'b-new' }], nextCursor: 'b-new-cur' });
    await useLibraryStore.getState().fetchAlbums();
    const albB = deferred<{ albums: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiListAlbums.mockImplementationOnce(() => albB.promise);
    const moreAlbB = useLibraryStore.getState().loadMoreAlbums();
    albA.reject({ code: 'E_STALE_ALB', message: 'stale album page failed' });
    await expect(moreAlbA).resolves.toBe(true);
    expect(useLibraryStore.getState().albumsLoadingMore).toBe(true);
    expect(useLibraryStore.getState().albumsError).toBeNull();
    albB.resolve({ albums: [{ id: 'b2' }], nextCursor: null });
    await expect(moreAlbB).resolves.toBe(true);
    expect(useLibraryStore.getState().albums.map((b) => b.id)).toEqual(['b-new', 'b2']);
  });

  it('reset clears filters/loading/errors and invalidates in-flight requests', async () => {
    useLibraryStore.setState({
      discoverLanguage: 'ja',
      language: 'zh',
      source: 'kugou',
      sort: 'asc',
      searchSource: 'kugou',
      loading: true,
      loadingMore: true,
      artistsLoading: true,
      artistsLoadingMore: true,
      albumsLoading: true,
      albumsLoadingMore: true,
      playStatsError: { code: 'E_STATS', message: 'stats failed', messageKey: '操作失败，请重试' },
      sourcesError: { code: 'E_SRC', message: 'sources failed', messageKey: '操作失败，请重试' },
      artistsError: { code: 'E', message: 'x' },
      albumsError: { code: 'E', message: 'y' },
      error: { code: 'E', message: 'z' },
      playStats: { tracks: [], totalUniqueSongs: 0, totalPlays: 0 },
    });

    const inflightTracks = deferred<{ tracks: Array<{ id: string }>; nextCursor: string | null }>();
    ipc.apiFetchTracks.mockImplementationOnce(() => inflightTracks.promise);
    const pending = useLibraryStore.getState().fetchTracks(true);

    useLibraryStore.getState().reset();
    inflightTracks.resolve({ tracks: [{ id: 'late' }], nextCursor: 'late-cur' });
    await pending;

    const s = useLibraryStore.getState();
    expect(s.tracks).toEqual([]);
    expect(s.nextCursor).toBeNull();
    expect(s.loading).toBe(false);
    expect(s.error).toBeNull();
    expect(s.discoverLanguage).toBe('');
    expect(s.language).toBe('');
    expect(s.source).toBe('all');
    expect(s.sort).toBe('recently_added');
    expect(s.searchSource).toBe('all');
    expect(s.artistsError).toBeNull();
    expect(s.albumsError).toBeNull();
    expect(s.artistsLoading).toBe(false);
    expect(s.albumsLoading).toBe(false);
    expect(s.artistsLoadingMore).toBe(false);
    expect(s.albumsLoadingMore).toBe(false);
    expect(s.playStatsError).toBeNull();
    expect(s.sourcesError).toBeNull();
    expect(s.playStats).toBeNull();
  });
});
