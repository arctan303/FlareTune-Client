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

interface LibraryStoreState {
  // Instance sources
  sources: SourceInfo[];
  sourcesLoaded: boolean;

  // Home data
  randomTracks: UnifiedTrack[];
  randomLoading: boolean;
  history: HistoryResponse | null;
  historyLoading: boolean;
  playStats: PlayStatsResponse | null;
  playStatsLoading: boolean;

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
  loadMoreTracks: () => Promise<void>;

  fetchArtists: (opts?: { language?: LanguageFilter; source?: SourceFilter }) => Promise<void>;
  loadMoreArtists: (opts?: { language?: LanguageFilter; source?: SourceFilter }) => Promise<void>;
  fetchAlbums: (opts?: { language?: LanguageFilter; source?: SourceFilter }) => Promise<void>;
  loadMoreAlbums: (opts?: { language?: LanguageFilter; source?: SourceFilter }) => Promise<void>;

  setQuery: (q: string) => void;
  setSearchSource: (src: SourceFilter) => void;
  runSearch: (q?: string, overrideSource?: SourceFilter) => Promise<void>;
  retrySearchSource: (src: string) => Promise<void>;
  loadMoreSearch: (type: 'tracks' | 'artists' | 'albums') => Promise<void>;
  clearSearch: () => void;

  syncTrackMetadata: (updated: UnifiedTrack) => void;
  reset: () => void;
}

export const useLibraryStore = create<LibraryStoreState>((set, get) => ({
  sources: [],
  sourcesLoaded: false,

  randomTracks: [],
  randomLoading: false,
  history: null,
  historyLoading: false,
  playStats: null,
  playStatsLoading: false,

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
  searchError: null,
  sourceWarnings: [],

  fetchSources: async () => {
    try {
      const res = await apiListSources();
      set({ sources: res.sources ?? [], sourcesLoaded: true });
    } catch {
      set({ sourcesLoaded: true });
    }
  },

  fetchRandomTracks: async (excludeCurrent = false) => {
    set({ randomLoading: true });
    try {
      const exclude = excludeCurrent
        ? get()
            .randomTracks.map((t) => t.id)
            .slice(0, 24)
            .join(',')
        : undefined;
      const res = await apiRandomTracks({ limit: 24, exclude: exclude || undefined });
      set({ randomTracks: res.tracks ?? [], randomLoading: false });
    } catch {
      set({ randomLoading: false });
    }
  },

  fetchHistory: async () => {
    set({ historyLoading: true });
    try {
      const res = await apiGetHistory();
      set({ history: res, historyLoading: false });
    } catch {
      set({ historyLoading: false });
    }
  },

  fetchPlayStats: async (limit = 50) => {
    set({ playStatsLoading: true });
    try {
      const res = await apiGetPlayStats({ limit });
      set({ playStats: res, playStatsLoading: false });
    } catch {
      set({ playStatsLoading: false });
    }
  },

  clearHistory: async (kind, ids) => {
    const rev = get().history?.revision ?? 0;
    try {
      const res = await apiClearHistory({ expectedRevision: rev, kind, ids });
      set({ history: res });
    } catch {
      // ignore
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
    set({
      loading: true,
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
      set({
        tracks: res.tracks ?? [],
        tracksLoaded: true,
        nextCursor: res.nextCursor ?? null,
        loading: false,
        error: null,
      });
    } catch (err) {
      set({
        tracksLoaded: true,
        loading: false,
        error: normalizeIpcError(err),
      });
    }
  },

  loadMoreTracks: async () => {
    const { nextCursor, loadingMore, language, source, sort, tracks } = get();
    if (!nextCursor || loadingMore) return;
    set({ loadingMore: true });
    try {
      const res = await apiFetchTracks({
        limit: 50,
        cursor: nextCursor,
        language: language || null,
        source: source === 'all' ? null : source,
        sort,
      });
      const existingIds = new Set(tracks.map((t) => t.id));
      const merged = [...tracks, ...(res.tracks ?? []).filter((t) => !existingIds.has(t.id))];
      set({
        tracks: merged,
        nextCursor: res.nextCursor ?? null,
        loadingMore: false,
      });
    } catch (err) {
      set({
        loadingMore: false,
        error: normalizeIpcError(err),
      });
    }
  },

  fetchArtists: async (opts) => {
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    set({ artistsLoading: true, artistsError: null });
    try {
      const res = await apiListArtists({
        limit: 40,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      set({
        artists: res.artists ?? [],
        artistsLoaded: true,
        artistsError: null,
        artistsNextCursor: res.nextCursor ?? null,
        artistsLoading: false,
      });
    } catch (err) {
      set({
        artistsLoaded: true,
        artistsError: normalizeIpcError(err),
        artistsLoading: false,
      });
    }
  },

  loadMoreArtists: async (opts) => {
    const { artistsNextCursor, artistsLoadingMore, artists } = get();
    if (!artistsNextCursor || artistsLoadingMore) return;
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    set({ artistsLoadingMore: true });
    try {
      const res = await apiListArtists({
        limit: 40,
        cursor: artistsNextCursor,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      const existing = new Set(artists.map((a) => a.id));
      set({
        artists: [...artists, ...(res.artists ?? []).filter((a) => !existing.has(a.id))],
        artistsNextCursor: res.nextCursor ?? null,
        artistsLoadingMore: false,
      });
    } catch {
      set({ artistsLoadingMore: false });
    }
  },

  fetchAlbums: async (opts) => {
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    set({ albumsLoading: true });
    try {
      const res = await apiListAlbums({
        limit: 40,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      set({
        albums: res.albums ?? [],
        albumsLoaded: true,
        albumsNextCursor: res.nextCursor ?? null,
        albumsLoading: false,
      });
    } catch {
      set({ albumsLoaded: true, albumsLoading: false });
    }
  },

  loadMoreAlbums: async (opts) => {
    const { albumsNextCursor, albumsLoadingMore, albums } = get();
    if (!albumsNextCursor || albumsLoadingMore) return;
    const lang = opts?.language !== undefined ? opts.language : get().language;
    const src = opts?.source !== undefined ? opts.source : get().source;
    set({ albumsLoadingMore: true });
    try {
      const res = await apiListAlbums({
        limit: 40,
        cursor: albumsNextCursor,
        language: lang || null,
        source: src === 'all' ? null : src,
      });
      const existing = new Set(albums.map((a) => a.id));
      set({
        albums: [...albums, ...(res.albums ?? []).filter((a) => !existing.has(a.id))],
        albumsNextCursor: res.nextCursor ?? null,
        albumsLoadingMore: false,
      });
    } catch {
      set({ albumsLoadingMore: false });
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
    set({
      query: raw,
      activeQuery: raw,
      searchSource: src,
      searchLoading: true,
      searchError: null,
      sourceWarnings: [],
    });
    try {
      const res = await apiSearch({
        q: raw,
        type: 'all',
        source: src === 'all' ? null : src,
        limit: 30,
      });
      set({
        searchTracks: res.tracks ?? [],
        searchTracksCursor: res.nextCursor ?? null,
        searchArtists: res.artists ?? [],
        searchArtistsCursor: null,
        searchAlbums: res.albums ?? [],
        searchAlbumsCursor: null,
        sourceWarnings: res.sourceWarnings ?? [],
        searchLoading: false,
        searchError: null,
      });
    } catch (err) {
      set({
        searchLoading: false,
        searchError: normalizeIpcError(err),
      });
    }
  },

  retrySearchSource: async (src) => {
    const { activeQuery, searchTracks, searchArtists, searchAlbums, sourceWarnings } = get();
    if (!activeQuery) return;
    try {
      const res = await apiSearch({
        q: activeQuery,
        type: 'all',
        source: src,
        limit: 30,
      });
      const existingTracks = new Set(searchTracks.map((t) => t.id));
      const existingArtists = new Set(searchArtists.map((a) => a.id));
      const existingAlbums = new Set(searchAlbums.map((a) => a.id));
      set({
        searchTracks: [...searchTracks, ...(res.tracks ?? []).filter((t) => !existingTracks.has(t.id))],
        searchArtists: [...searchArtists, ...(res.artists ?? []).filter((a) => !existingArtists.has(a.id))],
        searchAlbums: [...searchAlbums, ...(res.albums ?? []).filter((a) => !existingAlbums.has(a.id))],
        sourceWarnings: sourceWarnings.filter((w) => w.source !== src).concat(res.sourceWarnings ?? []),
      });
    } catch {
      // keep warning
    }
  },

  loadMoreSearch: async (type) => {
    const {
      activeQuery,
      searchSource,
      searchLoadingMore,
      searchTracks,
      searchTracksCursor,
      searchArtists,
      searchArtistsCursor,
      searchAlbums,
      searchAlbumsCursor,
    } = get();
    const cursor =
      type === 'tracks'
        ? searchTracksCursor
        : type === 'artists'
          ? searchArtistsCursor
          : searchAlbumsCursor;
    if (!activeQuery || !cursor || searchLoadingMore) return;
    set({ searchLoadingMore: true });
    try {
      const res = await apiSearch({
        q: activeQuery,
        type,
        source: searchSource === 'all' ? null : searchSource,
        limit: 30,
        cursor,
      });
      if (type === 'tracks') {
        const existing = new Set(searchTracks.map((t) => t.id));
        set({
          searchTracks: [...searchTracks, ...(res.tracks ?? []).filter((t) => !existing.has(t.id))],
          searchTracksCursor: res.nextCursor ?? null,
          searchLoadingMore: false,
        });
      } else if (type === 'artists') {
        const existing = new Set(searchArtists.map((a) => a.id));
        set({
          searchArtists: [...searchArtists, ...(res.artists ?? []).filter((a) => !existing.has(a.id))],
          searchArtistsCursor: res.nextCursor ?? null,
          searchLoadingMore: false,
        });
      } else {
        const existing = new Set(searchAlbums.map((a) => a.id));
        set({
          searchAlbums: [...searchAlbums, ...(res.albums ?? []).filter((a) => !existing.has(a.id))],
          searchAlbumsCursor: res.nextCursor ?? null,
          searchLoadingMore: false,
        });
      }
    } catch (err) {
      set({ searchLoadingMore: false, searchError: normalizeIpcError(err) });
    }
  },

  clearSearch: () => {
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

  reset: () => {
    set({
      sources: [],
      sourcesLoaded: false,
      randomTracks: [],
      randomLoading: false,
      history: null,
      historyLoading: false,
      playStats: null,
      playStatsLoading: false,
      tracks: [],
      tracksLoaded: false,
      nextCursor: null,
      loading: false,
      loadingMore: false,
      error: null,
      artists: [],
      artistsLoaded: false,
      artistsError: null,
      artistsNextCursor: null,
      albums: [],
      albumsLoaded: false,
      albumsNextCursor: null,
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
      searchError: null,
      sourceWarnings: [],
    });
  },
}));
