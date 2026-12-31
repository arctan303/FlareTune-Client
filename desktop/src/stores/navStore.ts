import { create } from 'zustand';
import type { UnifiedTrack } from '../types/ipc';

export type PrimaryNavTab =
  | 'home'
  | 'discover'
  | 'library'
  | 'history'
  | 'search'
  | 'settings';
export type LibrarySubTab = 'tracks' | 'artists' | 'albums' | 'favorites';
export type NavDirection = 'tab' | 'push' | 'pop';
export type ArtistSubView = 'overview' | 'songs' | 'albums';
export type DiscoverSubView = 'overview' | 'artists' | 'albums' | 'songs';
export type SearchSubView = 'overview' | 'artists' | 'songs' | 'albums';

export type NavRoute =
  | { kind: 'home' }
  | { kind: 'discover'; subView?: DiscoverSubView }
  | { kind: 'library'; subTab?: LibrarySubTab }
  | { kind: 'history' }
  | { kind: 'search'; subView?: SearchSubView }
  | { kind: 'settings' }
  | { kind: 'artist'; artistId: string; source?: string | null; subView?: ArtistSubView }
  | { kind: 'album'; albumId: string }
  | { kind: 'playlist'; playlistId: string };

export interface MultiSelectContext {
  source:
    | 'library'
    | 'playlist'
    | 'favorites'
    | 'queue'
    | 'artist'
    | 'album'
    | 'search'
    | 'history';
  playlistId?: string;
}

export interface ArtistManageInitialMember {
  id: string;
  name: string;
  source?: string;
  coverUrl?: string | null;
}

export interface RouteViewState {
  sortBy?: string;
  sourceFilter?: string | null;
  searchQuery?: string;
  searchOpen?: boolean;
  artistFilter?: string;
}

const MAX_HISTORY_ENTRIES = 50;

function normalizeLibrarySubTab(subTab?: LibrarySubTab): 'tracks' | 'artists' | 'albums' {
  if (subTab === 'artists' || subTab === 'albums') return subTab;
  return 'tracks';
}

function normalizeRoute(route: NavRoute): NavRoute {
  switch (route.kind) {
    case 'library':
      return { kind: 'library', subTab: normalizeLibrarySubTab(route.subTab) };
    case 'discover':
      return { kind: 'discover', subView: route.subView ?? 'overview' };
    case 'search':
      return { kind: 'search', subView: route.subView ?? 'overview' };
    case 'artist':
      return {
        kind: 'artist',
        artistId: route.artistId,
        source: route.source ?? null,
        subView: route.subView ?? 'overview',
      };
    default:
      return route;
  }
}

function routesEqual(a: NavRoute, b: NavRoute): boolean {
  if (a.kind !== b.kind) return false;
  switch (a.kind) {
    case 'library':
      return (
        normalizeLibrarySubTab(a.subTab) ===
        normalizeLibrarySubTab((b as Extract<NavRoute, { kind: 'library' }>).subTab)
      );
    case 'discover':
      return (
        (a.subView ?? 'overview') ===
        ((b as Extract<NavRoute, { kind: 'discover' }>).subView ?? 'overview')
      );
    case 'search':
      return (
        (a.subView ?? 'overview') ===
        ((b as Extract<NavRoute, { kind: 'search' }>).subView ?? 'overview')
      );
    case 'artist': {
      const other = b as Extract<NavRoute, { kind: 'artist' }>;
      return (
        a.artistId === other.artistId &&
        (a.source ?? null) === (other.source ?? null) &&
        (a.subView ?? 'overview') === (other.subView ?? 'overview')
      );
    }
    case 'album':
      return a.albumId === (b as Extract<NavRoute, { kind: 'album' }>).albumId;
    case 'playlist':
      return a.playlistId === (b as Extract<NavRoute, { kind: 'playlist' }>).playlistId;
    default:
      return true;
  }
}

function hasActiveSubView(route: NavRoute): boolean {
  if (route.kind === 'discover' || route.kind === 'search' || route.kind === 'artist') {
    return Boolean(route.subView && route.subView !== 'overview');
  }
  return false;
}

function isDetailRoute(route: NavRoute): boolean {
  return (
    route.kind === 'artist' ||
    route.kind === 'album' ||
    route.kind === 'playlist' ||
    hasActiveSubView(route)
  );
}

interface NavStoreState {
  route: NavRoute;
  navDirection: NavDirection;
  returningToCached: boolean;
  scrollPositions: Record<string, number>;
  viewStates: Record<string, RouteViewState>;
  historyStack: NavRoute[];
  historyIndex: number;
  canGoBack: boolean;
  canGoForward: boolean;
  refreshNonce: number;
  globalRefreshing: boolean;
  librarySubTab: LibrarySubTab;

  // Queue right-side slide-out drawer
  queueDrawerOpen: boolean;

  // Global dialogs
  trackInfoTrack: UnifiedTrack | null;
  trackInfoInitialEdit: boolean;
  lyricsWorkbenchTrack: UnifiedTrack | null;
  artistManageOpen: boolean;
  artistManageGroupId: string | null;
  artistManageInitialMember: ArtistManageInitialMember | null;

  // Add-to-playlist modal state (managed by LibraryShell)
  addToPlaylistTracks: UnifiedTrack[];

  // Multi-select mode
  multiSelectActive: boolean;
  selectedTrackIds: string[];
  selectedTracksMap: Record<string, UnifiedTrack>;
  multiSelectContext: MultiSelectContext | null;
  /** Current view's selectable list, registered by the active view for "select all". */
  selectableTracks: UnifiedTrack[];

  // Navigation actions
  navigate: (next: NavRoute) => void;
  goBack: () => void;
  goForward: () => void;
  triggerRefresh: () => void;
  setGlobalRefreshing: (refreshing: boolean) => void;
  saveScrollPosition: (routeKey: string, top: number) => void;
  saveViewState: (key: string, patch: Partial<RouteViewState>) => void;
  setPrimaryTab: (tab: PrimaryNavTab) => void;
  setLibrarySubTab: (subTab: LibrarySubTab) => void;
  setDiscoverSubView: (subView: DiscoverSubView) => void;
  setSearchSubView: (subView: SearchSubView) => void;
  setArtistSubView: (subView: ArtistSubView) => void;
  openArtist: (artistId: string, source?: string | null, subView?: ArtistSubView) => void;
  openAlbum: (albumId: string) => void;
  openPlaylist: (playlistId: string) => void;

  // Queue drawer actions
  toggleQueueDrawer: () => void;
  setQueueDrawerOpen: (open: boolean) => void;

  // Dialog actions
  openTrackInfo: (track: UnifiedTrack, initialEdit?: boolean) => void;
  closeTrackInfo: () => void;
  openLyricsWorkbench: (track: UnifiedTrack) => void;
  closeLyricsWorkbench: () => void;
  openArtistManage: (opts?: {
    groupId?: string | null;
    initialMember?: ArtistManageInitialMember | null;
  }) => void;
  closeArtistManage: () => void;
  openAddToPlaylist: (tracks: UnifiedTrack[]) => void;
  closeAddToPlaylist: () => void;

  // Multi-select actions
  enterMultiSelect: (ctx: MultiSelectContext, initialTrack?: UnifiedTrack) => void;
  toggleSelectTrack: (track: UnifiedTrack) => void;
  selectAllTracks: (tracks: UnifiedTrack[]) => void;
  setSelectableTracks: (tracks: UnifiedTrack[]) => void;
  exitMultiSelect: () => void;

  reset: () => void;
}

export function getRouteKey(route: NavRoute): string {
  if (route.kind === 'artist') {
    return `artist:${route.artistId}:${route.source ?? ''}:${route.subView ?? 'overview'}`;
  }
  if (route.kind === 'discover') {
    return `discover:${route.subView ?? 'overview'}`;
  }
  if (route.kind === 'search') {
    return `search:${route.subView ?? 'overview'}`;
  }
  if (route.kind === 'album') return `album:${route.albumId}`;
  if (route.kind === 'playlist') return `playlist:${route.playlistId}`;
  return route.kind;
}

/**
 * Stable React mount key that omits `subView` so switching `overview <-> songs <-> albums`
 * within the same entity does not unmount and refetch the parent view.
 */
export function getMountKey(route: NavRoute): string {
  if (route.kind === 'artist') {
    return `artist:${route.artistId}:${route.source ?? ''}`;
  }
  if (route.kind === 'discover') return 'discover';
  if (route.kind === 'search') return 'search';
  if (route.kind === 'album') return `album:${route.albumId}`;
  if (route.kind === 'playlist') return `playlist:${route.playlistId}`;
  return route.kind;
}

const INITIAL_ROUTE: NavRoute = { kind: 'home' };

export const useNavStore = create<NavStoreState>((set, get) => ({
  route: INITIAL_ROUTE,
  navDirection: 'tab',
  returningToCached: false,
  scrollPositions: {},
  viewStates: {},
  historyStack: [INITIAL_ROUTE],
  historyIndex: 0,
  canGoBack: false,
  canGoForward: false,
  refreshNonce: 0,
  globalRefreshing: false,
  librarySubTab: 'tracks',
  queueDrawerOpen: false,

  trackInfoTrack: null,
  trackInfoInitialEdit: false,
  lyricsWorkbenchTrack: null,
  artistManageOpen: false,
  artistManageGroupId: null,
  artistManageInitialMember: null,
  addToPlaylistTracks: [],

  multiSelectActive: false,
  selectedTrackIds: [],
  selectedTracksMap: {},
  multiSelectContext: null,
  selectableTracks: [],

  navigate: (rawNext) => {
    const next = normalizeRoute(rawNext);
    const { route: prev, historyStack, historyIndex } = get();

    if (routesEqual(prev, next)) {
      set({
        multiSelectActive: false,
        selectedTrackIds: [],
        selectedTracksMap: {},
        multiSelectContext: null,
        selectableTracks: [],
      });
      return;
    }

    const truncated = historyStack.slice(0, historyIndex + 1);
    const appended = [...truncated, next];
    const nextStack =
      appended.length > MAX_HISTORY_ENTRIES
        ? appended.slice(appended.length - MAX_HISTORY_ENTRIES)
        : appended;
    const nextIndex = nextStack.length - 1;

    let nextDirection: NavDirection = isDetailRoute(next) ? 'push' : 'tab';
    if (prev.kind === next.kind) {
      if (hasActiveSubView(prev) && !hasActiveSubView(next)) {
        nextDirection = 'pop';
      } else if (!hasActiveSubView(prev) && hasActiveSubView(next)) {
        nextDirection = 'push';
      }
    }

    set((s) => ({
      route: next,
      navDirection: nextDirection,
      returningToCached: false,
      historyStack: nextStack,
      historyIndex: nextIndex,
      canGoBack: nextIndex > 0,
      canGoForward: false,
      librarySubTab:
        next.kind === 'library'
          ? normalizeLibrarySubTab(next.subTab)
          : s.librarySubTab,
      multiSelectActive: false,
      selectedTrackIds: [],
      selectedTracksMap: {},
      multiSelectContext: null,
      selectableTracks: [],
    }));
  },

  goBack: () => {
    const { route: prev, historyStack, historyIndex, scrollPositions } = get();
    if (historyIndex <= 0) return;
    const nextIndex = historyIndex - 1;
    const target = historyStack[nextIndex] ?? INITIAL_ROUTE;
    const targetKey = getRouteKey(target);
    const hasSavedScroll = Object.prototype.hasOwnProperty.call(scrollPositions, targetKey);
    const nextDirection: NavDirection =
      isDetailRoute(prev) || isDetailRoute(target) ? 'pop' : 'tab';
    set((s) => ({
      route: target,
      navDirection: nextDirection,
      returningToCached: hasSavedScroll,
      historyIndex: nextIndex,
      canGoBack: nextIndex > 0,
      canGoForward: nextIndex < historyStack.length - 1,
      librarySubTab:
        target.kind === 'library'
          ? normalizeLibrarySubTab(target.subTab)
          : s.librarySubTab,
      multiSelectActive: false,
      selectedTrackIds: [],
      selectedTracksMap: {},
      multiSelectContext: null,
      selectableTracks: [],
    }));
  },

  goForward: () => {
    const { route: prev, historyStack, historyIndex } = get();
    if (historyIndex >= historyStack.length - 1) return;
    const nextIndex = historyIndex + 1;
    const target = historyStack[nextIndex];
    if (!target) return;
    const nextDirection: NavDirection =
      isDetailRoute(prev) || isDetailRoute(target) ? 'push' : 'tab';
    set((s) => ({
      route: target,
      navDirection: nextDirection,
      returningToCached: false,
      historyIndex: nextIndex,
      canGoBack: nextIndex > 0,
      canGoForward: nextIndex < historyStack.length - 1,
      librarySubTab:
        target.kind === 'library'
          ? normalizeLibrarySubTab(target.subTab)
          : s.librarySubTab,
      multiSelectActive: false,
      selectedTrackIds: [],
      selectedTracksMap: {},
      multiSelectContext: null,
      selectableTracks: [],
    }));
  },

  triggerRefresh: () => {
    set((s) => ({ refreshNonce: s.refreshNonce + 1 }));
  },

  setGlobalRefreshing: (globalRefreshing) => set({ globalRefreshing }),

  saveScrollPosition: (routeKey, top) => {
    if (get().scrollPositions[routeKey] === top) return;
    set((s) => ({
      scrollPositions: { ...s.scrollPositions, [routeKey]: top },
    }));
  },

  saveViewState: (key, patch) => {
    const prev = get().viewStates[key] ?? {};
    let changed = false;
    const next: RouteViewState = { ...prev };
    for (const field of Object.keys(patch) as Array<keyof RouteViewState>) {
      if (prev[field] !== patch[field]) {
        (next as Record<string, unknown>)[field] = patch[field];
        changed = true;
      }
    }
    if (!changed) return;
    set((s) => ({
      viewStates: { ...s.viewStates, [key]: next },
    }));
  },

  setPrimaryTab: (tab) => {
    if (tab === 'library') {
      get().navigate({
        kind: 'library',
        subTab: normalizeLibrarySubTab(get().librarySubTab),
      });
    } else {
      get().navigate({ kind: tab });
    }
  },

  setLibrarySubTab: (subTab) => {
    const normalized = normalizeLibrarySubTab(subTab);
    get().navigate({ kind: 'library', subTab: normalized });
  },

  setDiscoverSubView: (subView) => {
    get().navigate({ kind: 'discover', subView });
  },

  setSearchSubView: (subView) => {
    get().navigate({ kind: 'search', subView });
  },

  setArtistSubView: (subView) => {
    const current = get().route;
    if (current.kind !== 'artist') return;
    get().navigate({
      kind: 'artist',
      artistId: current.artistId,
      source: current.source ?? null,
      subView,
    });
  },

  openArtist: (artistId, source = null, subView = 'overview') => {
    get().navigate({ kind: 'artist', artistId, source, subView });
  },

  openAlbum: (albumId) => {
    get().navigate({ kind: 'album', albumId });
  },

  openPlaylist: (playlistId) => {
    get().navigate({ kind: 'playlist', playlistId });
  },

  toggleQueueDrawer: () => set((s) => ({ queueDrawerOpen: !s.queueDrawerOpen })),
  setQueueDrawerOpen: (open) => set({ queueDrawerOpen: open }),

  openTrackInfo: (track, initialEdit = false) =>
    set({ trackInfoTrack: track, trackInfoInitialEdit: Boolean(initialEdit) }),
  closeTrackInfo: () => set({ trackInfoTrack: null, trackInfoInitialEdit: false }),

  openLyricsWorkbench: (track) => set({ lyricsWorkbenchTrack: track }),
  closeLyricsWorkbench: () => set({ lyricsWorkbenchTrack: null }),

  openArtistManage: (opts) =>
    set({
      artistManageOpen: true,
      artistManageGroupId: opts?.groupId ?? null,
      artistManageInitialMember: opts?.initialMember ?? null,
    }),
  closeArtistManage: () =>
    set({
      artistManageOpen: false,
      artistManageGroupId: null,
      artistManageInitialMember: null,
    }),

  openAddToPlaylist: (tracks) => set({ addToPlaylistTracks: tracks }),
  closeAddToPlaylist: () => set({ addToPlaylistTracks: [] }),

  enterMultiSelect: (ctx, initialTrack) => {
    if (initialTrack) {
      set({
        multiSelectActive: true,
        multiSelectContext: ctx,
        selectedTrackIds: [initialTrack.id],
        selectedTracksMap: { [initialTrack.id]: initialTrack },
      });
    } else {
      set({
        multiSelectActive: true,
        multiSelectContext: ctx,
        selectedTrackIds: [],
        selectedTracksMap: {},
      });
    }
  },

  toggleSelectTrack: (track) => {
    set((s) => {
      const exists = s.selectedTrackIds.includes(track.id);
      if (exists) {
        const nextIds = s.selectedTrackIds.filter((id) => id !== track.id);
        const nextMap = { ...s.selectedTracksMap };
        delete nextMap[track.id];
        return { selectedTrackIds: nextIds, selectedTracksMap: nextMap };
      }
      return {
        selectedTrackIds: [...s.selectedTrackIds, track.id],
        selectedTracksMap: { ...s.selectedTracksMap, [track.id]: track },
      };
    });
  },

  selectAllTracks: (tracks) => {
    const map: Record<string, UnifiedTrack> = {};
    const ids: string[] = [];
    for (const t of tracks) {
      if (!map[t.id]) {
        map[t.id] = t;
        ids.push(t.id);
      }
    }
    set({ selectedTrackIds: ids, selectedTracksMap: map });
  },

  setSelectableTracks: (tracks) => set({ selectableTracks: tracks }),

  exitMultiSelect: () =>
    set({
      multiSelectActive: false,
      selectedTrackIds: [],
      selectedTracksMap: {},
      multiSelectContext: null,
      selectableTracks: [],
    }),

  reset: () =>
    set({
      route: INITIAL_ROUTE,
      navDirection: 'tab',
      returningToCached: false,
      scrollPositions: {},
      viewStates: {},
      historyStack: [INITIAL_ROUTE],
      historyIndex: 0,
      canGoBack: false,
      canGoForward: false,
      refreshNonce: 0,
      globalRefreshing: false,
      librarySubTab: 'tracks',
      queueDrawerOpen: false,
      trackInfoTrack: null,
      trackInfoInitialEdit: false,
      lyricsWorkbenchTrack: null,
      artistManageOpen: false,
      artistManageGroupId: null,
      artistManageInitialMember: null,
      addToPlaylistTracks: [],
      multiSelectActive: false,
      selectedTrackIds: [],
      selectedTracksMap: {},
      multiSelectContext: null,
      selectableTracks: [],
    }),
}));
