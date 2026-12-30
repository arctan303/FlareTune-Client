import { create } from 'zustand';
import {
  apiClearHistory,
  apiFetchTracks,
  apiGetHistory,
  apiGetPlayStats,
  apiListAlbums,
  apiListArtists,
  apiListSources,
  apiRandomTracks,
  apiSearch,
  normalizeIpcError,
} from '../lib/ipc';
import type { BrowsingSnapshot } from '../lib/browsingSnapshot';
import type {
  HistoryClearKind,
  HistoryResponse,
  IpcError,
  PlayStatsResponse,
  SourceInfo,
  SourceWarning,
  UnifiedAlbum,
  UnifiedArtist,
  UnifiedTrack,
} from '../types/ipc';

export type LanguageFilter = '' | 'zh' | 'en' | 'ja' | 'ko' | 'instrumental' | 'other';
export type SourceFilter = 'all' | string;
export type SortOrder = 'recently_added' | 'desc' | 'asc';
export type SearchType = 'tracks' | 'artists' | 'albums';

export type SearchTypeFlags = Record<SearchType, boolean>;
export type SearchTypeErrors = Record<SearchType, IpcError | null>;

const emptySearchFlags = (): SearchTypeFlags => ({
  tracks: false,
  artists: false,
  albums: false,
});

const emptySearchErrors = (): SearchTypeErrors => ({
  tracks: null,
  artists: null,
  albums: null,
});

function mergeWarnings(...lists: Array<SourceWarning[] | undefined>): SourceWarning[] {
  const seen = new Set<string>();
  const merged: SourceWarning[] = [];
  for (const list of lists) {
    for (const warning of list ?? []) {
      const key = `${warning.source}:${warning.code ?? warning.message ?? ''}`;
      if (seen.has(key)) continue;
      seen.add(key);
      merged.push(warning);
    }
  }
  return merged;
}

interface LibraryStoreState {
  // Instance sources
  sources: SourceInfo[];
  sourcesLoaded: boolean;
  sourcesError: string | null;

  // Home data
  randomTracks: UnifiedTrack[];
  randomLoaded: boolean;
  randomLoading: boolean;
  randomError: IpcError | null;
  history: HistoryResponse | null;
  historyLoading: boolean;
  historyError: IpcError | null;
  playStats: PlayStatsResponse | null;
  playStatsLoading: boolean;
  playStatsError: string | null;

  // Library Tracks
  tracks: UnifiedTrack[];
  tracksLoaded: boolean;
  nextCursor: string | null;
  loading: boolean;
  loadingMore: boolean;
  error: IpcError | null;
  language: LanguageFilter;
  source: SourceFilter;
  sort: SortOrder;

  // Artists & Albums (Discover / Library)
  artists: UnifiedArtist[];
  artistsLoaded: boolean;
  artistsError: IpcError | null;
  artistsNextCursor: string | null;
  artistsLoading: boolean;
  artistsLoadingMore: boolean;
  albums: UnifiedAlbum[];
  albumsLoaded: boolean;
  albumsError: IpcError | null;
  albumsNextCursor: string | null;
  albumsLoading: boolean;
  albumsLoadingMore: boolean;
  discoverLanguage: LanguageFilter;

  // Search state (tracks / artists / albums independent pagination)
  query: string;
  activeQuery: string;
  searchSource: SourceFilter;
  searchTracks: UnifiedTrack[];
  searchTracksCursor: string | null;
  searchArtists: UnifiedArtist[];
  searchArtistsCursor: string | null;
  searchAlbums: UnifiedAlbum[];
  searchAlbumsCursor: string | null;
  searchLoading: boolean;
  searchLoadingMore: boolean;
  searchMoreLoading: SearchTypeFlags;
  searchMoreError: SearchTypeErrors;
  searchError: IpcError | null;
  sourceWarnings: SourceWarning[];

  // Actions
  fetchSources: () => Promise<void>;
  fetchRandomTracks: (excludeCurrent?: boolean) => Promise<void>;
  fetchHistory: () => Promise<void>;
  fetchPlayStats: (limit?: number) => Promise<void>;
  clearHistory: (kind: HistoryClearKind, ids?: string[]) => Promise<void>;

  setLanguage: (lang: LanguageFilter) => void;
  setDiscoverLanguage: (lang: LanguageFilter) => void;
  setSource: (src: SourceFilter) => void;
  setSort: (sort: SortOrder) => void;
  fetchTracks: (reset?: boolean) => Promise<void>;
  loadMoreTracks: () => Promise<boolean>;

  fetchArtists: (opts?: { language?: LanguageFilter; source?: SourceFilter }) => Promise<void>;
  loadMoreArtists: (opts?: {
    language?: LanguageFilter;
    source?: SourceFilter;
  }) => Promise<boolean>;
  fetchAlbums: (opts?: { language?: LanguageFilter; source?: SourceFilter }) => Promise<void>;
  loadMoreAlbums: (opts?: { language?: LanguageFilter; source?: SourceFilter }) => Promise<boolean>;

  setQuery: (q: string) => void;
  setSearchSource: (src: SourceFilter) => void;
  runSearch: (q?: string, overrideSource?: SourceFilter) => Promise<void>;
  retrySearchSource: (src: string) => Promise<void>;
  loadMoreSearch: (type: SearchType) => Promise<boolean>;
  clearSearch: () => void;

  syncTrackMetadata: (updated: UnifiedTrack) => void;
  hydrateFromSnapshot: (snapshot: BrowsingSnapshot) => void;
  reset: () => void;
}

let searchRequestSeq = 0;
let tracksRequestSeq = 0;
let artistsRequestSeq = 0;
let albumsRequestSeq = 0;
let tracksLoadMoreSeq = 0;
let artistsLoadMoreSeq = 0;
let albumsLoadMoreSeq = 0;

function errorMessage(err: unknown, fallback: string): string {
  const normalized = normalizeIpcError(err);
  const message = normalized?.message?.trim();
  return message || fallback;
}

export const useLibraryStore = create<LibraryStoreState>((set, get) => ({
  sources: [],
  sourcesLoaded: false,
  sourcesError: null,

  randomTracks: [],
  randomLoaded: false,
  randomLoading: false,
  randomError: null,
  history: null,
  historyLoading: false,
  historyError: null,
  playStats: null,
  playStatsLoading: false,
  playStatsError: null,

  tracks: [],
  tracksLoaded: false,
  nextCursor: null,
  loading: false,
  loadingMore: false,
  error: null,
  language: '',
  source: 'all',
  sort: 'recently_added',

  artists: [],
  artistsLoaded: false,
  artistsError: null,
  artistsNextCursor: null,
  artistsLoading: false,
  artistsLoadingMore: false,
  albums: [],
  albumsLoaded: false,
  albumsError: null,
  albumsNextCursor: null,
  albumsLoading: false,
  albumsLoadingMore: false,
  discoverLanguage: '',

  query: '',
  activeQuery: '',
  searchSource: 'all',
  searchTracks: [],
  searchTracksCursor: null,
  searchArtists: [],
  searchArtistsCursor: null,
  searchAlbums: [],
  searchAlbumsCursor: null,
  searchLoading: false,
  searchLoadingMore: false,
  searchMoreLoading: emptySearchFlags(),
  searchMoreError: emptySearchErrors(),
  searchError: null,
  sourceWarnings: [],

  fetchSources: async () => {
    try {
      const res = await apiListSources();
      set({ sources: res.sources ?? [], sourcesLoaded: true, sourcesError: null });
    } catch (err) {
      // Keep any previously loaded sources; surface a readable error for retry UI.
      set({
        sourcesLoaded: true,
        sourcesError: errorMessage(err, '加载音源列表失败，请重试'),
      });
    }
  },

  fetchRandomTracks: async (excludeCurrent = false) => {
    set({ randomLoading: true, randomError: null });
    try {
      const exclude = excludeCurrent
        ? get()
            .randomTracks.map((t) => t.id)
            .slice(0, 24)
            .join(',')
        : undefined;
      const res = await apiRandomTracks({ limit: 24, exclude: exclude || undefined });
      set({ randomTracks: res.tracks ?? [], randomLoaded: true, randomLoading: false, randomError: null });
    } catch (err) {
      set({ randomLoading: false, randomError: normalizeIpcError(err) });
    }
  },

  fetchHistory: async () => {
    set({ historyLoading: true, historyError: null });
    try {
      const res = await apiGetHistory();
      set({ history: res, historyLoading: false, historyError: null });
    } catch (err) {
      set({ historyLoading: false, historyError: normalizeIpcError(err) });
    }
  },

  fetchPlayStats: async (limit = 50) => {
    set({ playStatsLoading: true, playStatsError: null });
    try {
      const res = await apiGetPlayStats({ limit });
      set({ playStats: res, playStatsLoading: false, playStatsError: null });
    } catch (err) {
      set({
        playStatsLoading: false,
        playStatsError: errorMessage(err, '加载播放统计失败，请重试'),
      });
    }
  },

  clearHistory: async (kind, ids) => {
    try {
      let revision = get().history?.revision;
      if (revision === undefined) {
        // History may not have been loaded yet (e.g. clearing directly from Settings);
        // fetch the current revision first so the server-side concurrency check succeeds.
        const current = await apiGetHistory();
        set({ history: current });
        revision = current.revision;
      }
      const res = await apiClearHistory({ expectedRevision: revision, kind, ids });
      set({ history: res, historyError: null });
    } catch (err) {
      const error = normalizeIpcError(err);
      set({ historyError: error });
      throw error;
    }
  },

  setLanguage: (language) => {
    set({ language });
    void get().fetchTracks(true);
  },

  setDiscoverLanguage: (discoverLanguage) => {
    set({ discoverLanguage });
    void Promise.all([
      get().fetchArtists({ language: discoverLanguage }),
      get().fetchAlbums({ language: discoverLanguage }),
    ]);
  },

  setSource: (source) => {
    set({ source });
    void get().fetchTracks(true);
  },

  setSort: (sort) => {
    set({ sort });
    void get().fetchTracks(true);
  },

  fetchTracks: async (reset = true) => {
    const { language, source, sort } = get();
    tracksRequestSeq += 1;
    tracksLoadMoreSeq += 1;
    const requestSeq = tracksRequestSeq;
    set({
      loading: true,
      loadingMore: false,
      error: null,
      ...(reset ? { nextCursor: null } : {}),
    });
    try {
      const res = await apiFetchTracks({
        limit: 50,
        language: language || null,
        source: source === 'all' ? null : source,
        sort,
      });
      if (requestSeq !== tracksRequestSeq) return;
      set({
        tracks: res.tracks ?? [],
        tracksLoaded: true,
        nextCursor: res.nextCursor ?? null,
        loading: false,
        error: null,
      });
    } catch (err) {
      if (requestSeq !== tracksRequestSeq) return;
      set({
        tracksLoaded: true,
        loading: false,
        error: normalizeIpcError(err),
      });
    }
  },

  loadMoreTracks: async () => {
    const { nextCursor, loadingMore, language, source, sort } = get();
    if (!nextCursor || loadingMore) return true;
    const generation = tracksRequestSeq;
    const pageSeq = ++tracksLoadMoreSeq;
    set({ loadingMore: true });
    const isStale = () => {
      const latest = get();
      return (
        generation !== tracksRequestSeq ||
        pageSeq !== tracksLoadMoreSeq ||
        latest.language !== language ||
        latest.source !== source ||
        latest.sort !== sort
      );
    };
    try {
      const res = await apiFetchTracks({
        limit: 50,
        cursor: nextCursor,
        language: language || null,
        source: source === 'all' ? null : source,
        sort,
      });
      if (isStale()) {
        // Only clear the flag if no newer page request owns it; superseded pages
        // are not failures.
        if (pageSeq === tracksLoadMoreSeq) set({ loadingMore: false });
        return true;
      }
      const latest = get();
      const existingIds = new Set(latest.tracks.map((t) => t.id));
      const merged = [
        ...latest.tracks,
        ...(res.tracks ?? []).filter((t) => !existingIds.has(t.id)),
      ];
      set({
        tracks: merged,
        nextCursor: res.nextCursor ?? null,
        loadingMore: false,
        error: null,
      });
      return true;
    } catch (err) {
      if (isStale()) {
        if (pageSeq === tracksLoadMoreSeq) set({ loadingMore: false });
        return true;
      }
      set({
        loadingMore: false,
        error: normalizeIpcError(err),
      });
      return false;
    }
  },

  fetchArtists: async (opts) => {
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    artistsRequestSeq += 1;
    artistsLoadMoreSeq += 1;
    const requestSeq = artistsRequestSeq;
    set({ artistsLoading: true, artistsLoadingMore: false, artistsError: null });
    try {
      const res = await apiListArtists({
        limit: 40,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      if (requestSeq !== artistsRequestSeq) return;
      set({
        artists: res.artists ?? [],
        artistsLoaded: true,
        artistsError: null,
        artistsNextCursor: res.nextCursor ?? null,
        artistsLoading: false,
      });
    } catch (err) {
      if (requestSeq !== artistsRequestSeq) return;
      set({
        artistsLoaded: true,
        artistsError: normalizeIpcError(err),
        artistsLoading: false,
      });
    }
  },

  loadMoreArtists: async (opts) => {
    const { artistsNextCursor, artistsLoadingMore } = get();
    if (!artistsNextCursor || artistsLoadingMore) return true;
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    const generation = artistsRequestSeq;
    const pageSeq = ++artistsLoadMoreSeq;
    set({ artistsLoadingMore: true, artistsError: null });
    try {
      const res = await apiListArtists({
        limit: 40,
        cursor: artistsNextCursor,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      if (generation !== artistsRequestSeq || pageSeq !== artistsLoadMoreSeq) {
        if (pageSeq === artistsLoadMoreSeq) set({ artistsLoadingMore: false });
        return true;
      }
      const latest = get();
      const existing = new Set(latest.artists.map((a) => a.id));
      set({
        artists: [...latest.artists, ...(res.artists ?? []).filter((a) => !existing.has(a.id))],
        artistsNextCursor: res.nextCursor ?? null,
        artistsLoadingMore: false,
        artistsError: null,
      });
      return true;
    } catch (err) {
      if (generation !== artistsRequestSeq || pageSeq !== artistsLoadMoreSeq) {
        if (pageSeq === artistsLoadMoreSeq) set({ artistsLoadingMore: false });
        return true;
      }
      // Keep the cursor so the user can retry from the same position.
      set({ artistsLoadingMore: false, artistsError: normalizeIpcError(err) });
      return false;
    }
  },

  fetchAlbums: async (opts) => {
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    albumsRequestSeq += 1;
    albumsLoadMoreSeq += 1;
    const requestSeq = albumsRequestSeq;
    set({ albumsLoading: true, albumsLoadingMore: false, albumsError: null });
    try {
      const res = await apiListAlbums({
        limit: 40,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      if (requestSeq !== albumsRequestSeq) return;
      set({
        albums: res.albums ?? [],
        albumsLoaded: true,
        albumsNextCursor: res.nextCursor ?? null,
        albumsLoading: false,
        albumsError: null,
      });
    } catch (err) {
      if (requestSeq !== albumsRequestSeq) return;
      set({
        albumsLoaded: true,
        albumsLoading: false,
        albumsError: normalizeIpcError(err),
      });
    }
  },

  loadMoreAlbums: async (opts) => {
    const { albumsNextCursor, albumsLoadingMore } = get();
    if (!albumsNextCursor || albumsLoadingMore) return true;
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    const generation = albumsRequestSeq;
    const pageSeq = ++albumsLoadMoreSeq;
    set({ albumsLoadingMore: true, albumsError: null });
    try {
      const res = await apiListAlbums({
        limit: 40,
        cursor: albumsNextCursor,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      if (generation !== albumsRequestSeq || pageSeq !== albumsLoadMoreSeq) {
        if (pageSeq === albumsLoadMoreSeq) set({ albumsLoadingMore: false });
        return true;
      }
      const latest = get();
      const existing = new Set(latest.albums.map((a) => a.id));
      set({
        albums: [...latest.albums, ...(res.albums ?? []).filter((a) => !existing.has(a.id))],
        albumsNextCursor: res.nextCursor ?? null,
        albumsLoadingMore: false,
        albumsError: null,
      });
      return true;
    } catch (err) {
      if (generation !== albumsRequestSeq || pageSeq !== albumsLoadMoreSeq) {
        if (pageSeq === albumsLoadMoreSeq) set({ albumsLoadingMore: false });
        return true;
      }
      set({ albumsLoadingMore: false, albumsError: normalizeIpcError(err) });
      return false;
    }
  },

  setQuery: (query) => set({ query }),

  setSearchSource: (searchSource) => {
    set({ searchSource });
    if (get().activeQuery) {
      void get().runSearch(get().activeQuery, searchSource);
    }
  },

  runSearch: async (overrideQuery, overrideSource) => {
    const raw = (overrideQuery ?? get().query).trim();
    if (!raw) {
      get().clearSearch();
      return;
    }
    const src = overrideSource ?? get().searchSource;
    const source = src === 'all' ? null : src;
    searchRequestSeq += 1;
    const requestSeq = searchRequestSeq;
    set({
      query: raw,
      activeQuery: raw,
      searchSource: src,
      searchLoading: true,
      searchLoadingMore: false,
      searchMoreLoading: emptySearchFlags(),
      searchMoreError: emptySearchErrors(),
      searchError: null,
      sourceWarnings: [],
      searchTracks: [],
      searchArtists: [],
      searchAlbums: [],
      searchTracksCursor: null,
      searchArtistsCursor: null,
      searchAlbumsCursor: null,
    });
    // Each resource has its own cursor on the server; querying them separately keeps
    // artists/albums pagination alive instead of relying on a single mixed `type=all` cursor.
    const [tracksRes, artistsRes, albumsRes] = await Promise.allSettled([
      apiSearch({ q: raw, type: 'tracks', source, limit: 30 }),
      apiSearch({ q: raw, type: 'artists', source, limit: 30 }),
      apiSearch({ q: raw, type: 'albums', source, limit: 30 }),
    ]);
    if (requestSeq !== searchRequestSeq) return;

    const failures = [tracksRes, artistsRes, albumsRes].filter(
      (r): r is PromiseRejectedResult => r.status === 'rejected'
    );
    const allFailed = failures.length === 3;
    const toError = (r: PromiseSettledResult<unknown>) =>
      r.status === 'rejected' ? normalizeIpcError(r.reason) : null;

    set({
      searchTracks: tracksRes.status === 'fulfilled' ? (tracksRes.value.tracks ?? []) : [],
      searchTracksCursor:
        tracksRes.status === 'fulfilled' ? (tracksRes.value.nextCursor ?? null) : null,
      searchArtists: artistsRes.status === 'fulfilled' ? (artistsRes.value.artists ?? []) : [],
      searchArtistsCursor:
        artistsRes.status === 'fulfilled' ? (artistsRes.value.nextCursor ?? null) : null,
      searchAlbums: albumsRes.status === 'fulfilled' ? (albumsRes.value.albums ?? []) : [],
      searchAlbumsCursor:
        albumsRes.status === 'fulfilled' ? (albumsRes.value.nextCursor ?? null) : null,
      sourceWarnings: mergeWarnings(
        tracksRes.status === 'fulfilled' ? tracksRes.value.sourceWarnings : [],
        artistsRes.status === 'fulfilled' ? artistsRes.value.sourceWarnings : [],
        albumsRes.status === 'fulfilled' ? albumsRes.value.sourceWarnings : []
      ),
      searchLoading: false,
      searchError: allFailed && failures[0] ? normalizeIpcError(failures[0].reason) : null,
      searchMoreError: {
        tracks: allFailed ? null : toError(tracksRes),
        artists: allFailed ? null : toError(artistsRes),
        albums: allFailed ? null : toError(albumsRes),
      },
    });
  },

  retrySearchSource: async (src) => {
    const { activeQuery } = get();
    if (!activeQuery) return;
    const requestSeq = searchRequestSeq;
    try {
      const res = await apiSearch({
        q: activeQuery,
        type: 'all',
        source: src,
        limit: 30,
      });
      if (requestSeq !== searchRequestSeq) return;
      const current = get();
      const existingTracks = new Set(current.searchTracks.map((t) => t.id));
      const existingArtists = new Set(current.searchArtists.map((a) => a.id));
      const existingAlbums = new Set(current.searchAlbums.map((a) => a.id));
      const prevErrors = current.searchMoreError;
      set({
        searchTracks: [
          ...current.searchTracks,
          ...(res.tracks ?? []).filter((t) => !existingTracks.has(t.id)),
        ],
        searchArtists: [
          ...current.searchArtists,
          ...(res.artists ?? []).filter((a) => !existingArtists.has(a.id)),
        ],
        searchAlbums: [
          ...current.searchAlbums,
          ...(res.albums ?? []).filter((a) => !existingAlbums.has(a.id)),
        ],
        sourceWarnings: mergeWarnings(
          current.sourceWarnings.filter((w) => w.source !== src),
          res.sourceWarnings ?? []
        ),
        searchError: null,
        searchMoreError: {
          tracks:
            prevErrors.tracks && !(res.tracks && res.tracks.length > 0) ? prevErrors.tracks : null,
          artists:
            prevErrors.artists && !(res.artists && res.artists.length > 0)
              ? prevErrors.artists
              : null,
          albums:
            prevErrors.albums && !(res.albums && res.albums.length > 0) ? prevErrors.albums : null,
        },
      });
    } catch (err) {
      if (requestSeq !== searchRequestSeq) return;
      set({ searchError: normalizeIpcError(err) });
    }
  },

  loadMoreSearch: async (type) => {
    const st = get();
    const cursor =
      type === 'tracks'
        ? st.searchTracksCursor
        : type === 'artists'
          ? st.searchArtistsCursor
          : st.searchAlbumsCursor;
    if (!st.activeQuery || !cursor || st.searchMoreLoading[type]) return true;

    const requestSeq = searchRequestSeq;
    set((s) => {
      const searchMoreLoading = { ...s.searchMoreLoading, [type]: true };
      return {
        searchMoreLoading,
        searchLoadingMore: true,
        searchMoreError: { ...s.searchMoreError, [type]: null },
      };
    });

    try {
      const res = await apiSearch({
        q: st.activeQuery,
        type,
        source: st.searchSource === 'all' ? null : st.searchSource,
        limit: 30,
        cursor,
      });
      if (requestSeq !== searchRequestSeq) return true;

      const current = get();
      if (type === 'tracks') {
        const existing = new Set(current.searchTracks.map((t) => t.id));
        set({
          searchTracks: [
            ...current.searchTracks,
            ...(res.tracks ?? []).filter((t) => !existing.has(t.id)),
          ],
          searchTracksCursor: res.nextCursor ?? null,
        });
      } else if (type === 'artists') {
        const existing = new Set(current.searchArtists.map((a) => a.id));
        set({
          searchArtists: [
            ...current.searchArtists,
            ...(res.artists ?? []).filter((a) => !existing.has(a.id)),
          ],
          searchArtistsCursor: res.nextCursor ?? null,
        });
      } else {
        const existing = new Set(current.searchAlbums.map((a) => a.id));
        set({
          searchAlbums: [
            ...current.searchAlbums,
            ...(res.albums ?? []).filter((a) => !existing.has(a.id)),
          ],
          searchAlbumsCursor: res.nextCursor ?? null,
        });
      }
      set((s) => {
        const searchMoreLoading = { ...s.searchMoreLoading, [type]: false };
        return {
          searchMoreLoading,
          searchLoadingMore: Object.values(searchMoreLoading).some(Boolean),
        };
      });
      return true;
    } catch (err) {
      if (requestSeq !== searchRequestSeq) return true;
      const error = normalizeIpcError(err);
      set((s) => {
        const searchMoreLoading = { ...s.searchMoreLoading, [type]: false };
        return {
          searchMoreLoading,
          searchLoadingMore: Object.values(searchMoreLoading).some(Boolean),
          searchMoreError: { ...s.searchMoreError, [type]: error },
        };
      });
      return false;
    }
  },

  clearSearch: () => {
    searchRequestSeq += 1;
    set({
      query: '',
      activeQuery: '',
      searchTracks: [],
      searchTracksCursor: null,
      searchArtists: [],
      searchArtistsCursor: null,
      searchAlbums: [],
      searchAlbumsCursor: null,
      searchLoading: false,
      searchLoadingMore: false,
      searchMoreLoading: emptySearchFlags(),
      searchMoreError: emptySearchErrors(),
      searchError: null,
      sourceWarnings: [],
    });
  },

  syncTrackMetadata: (updated) => {
    const patch = (list: UnifiedTrack[]) =>
      list.map((t) => (t.id === updated.id ? { ...t, ...updated } : t));
    set((s) => ({
      tracks: patch(s.tracks),
      randomTracks: patch(s.randomTracks),
      searchTracks: patch(s.searchTracks),
    }));
  },

  hydrateFromSnapshot: (snapshot) => {
    set((s) => ({
      sources: s.sources.length === 0 && snapshot.sources.length > 0 ? snapshot.sources : s.sources,
      sourcesLoaded: s.sourcesLoaded || snapshot.sources.length > 0,
      history: !s.history && snapshot.history ? snapshot.history : s.history,
      randomTracks:
        s.randomTracks.length === 0 && snapshot.randomTracks.length > 0
          ? snapshot.randomTracks
          : s.randomTracks,
      randomLoaded: s.randomLoaded || snapshot.randomTracks.length > 0,
      tracks: s.tracks.length === 0 && snapshot.tracks.length > 0 ? snapshot.tracks : s.tracks,
      tracksLoaded: s.tracksLoaded || snapshot.tracks.length > 0,
    }));
  },

  reset: () => {
    searchRequestSeq += 1;
    tracksRequestSeq += 1;
    artistsRequestSeq += 1;
    albumsRequestSeq += 1;
    tracksLoadMoreSeq += 1;
    artistsLoadMoreSeq += 1;
    albumsLoadMoreSeq += 1;
    set({
      sources: [],
      sourcesLoaded: false,
      sourcesError: null,
      randomTracks: [],
      randomLoaded: false,
      randomLoading: false,
      randomError: null,
      history: null,
      historyLoading: false,
      historyError: null,
      playStats: null,
      playStatsLoading: false,
      playStatsError: null,
      tracks: [],
      tracksLoaded: false,
      nextCursor: null,
      loading: false,
      loadingMore: false,
      error: null,
      language: '',
      source: 'all',
      sort: 'recently_added',
      artists: [],
      artistsLoaded: false,
      artistsError: null,
      artistsNextCursor: null,
      artistsLoading: false,
      artistsLoadingMore: false,
      albums: [],
      albumsLoaded: false,
      albumsError: null,
      albumsNextCursor: null,
      albumsLoading: false,
      albumsLoadingMore: false,
      discoverLanguage: '',
      query: '',
      activeQuery: '',
      searchSource: 'all',
      searchTracks: [],
      searchTracksCursor: null,
      searchArtists: [],
      searchArtistsCursor: null,
      searchAlbums: [],
      searchAlbumsCursor: null,
      searchLoading: false,
      searchLoadingMore: false,
      searchMoreLoading: emptySearchFlags(),
      searchMoreError: emptySearchErrors(),
      searchError: null,
      sourceWarnings: [],
    });
  },
}));
