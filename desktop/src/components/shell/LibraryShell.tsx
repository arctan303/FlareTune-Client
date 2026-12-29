import { useEffect, useLayoutEffect, useRef } from 'react';
import { ListMusic, Star, X } from 'lucide-react';
import { usePresence, useRetainedValue } from '../../hooks/usePresence';
import { AlbumDetailView } from '../details/AlbumDetailView';
import { ArtistDetailView } from '../details/ArtistDetailView';
import { PlaylistDetailView } from '../details/PlaylistDetailView';
import { ArtistManageDialog } from '../dialogs/ArtistManageDialog';
import { LyricsWorkbenchDialog } from '../dialogs/LyricsWorkbenchDialog';
import { TrackInfoDialog } from '../dialogs/TrackInfoDialog';
import { useLibraryStore } from '../../stores/libraryStore';
import { getRouteKey, useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { UnifiedTrack } from '../../types/ipc';
import { DiscoverView } from '../views/DiscoverView';
import { HistoryView } from '../views/HistoryView';
import { HomeView } from '../views/HomeView';
import { LibraryView } from '../views/LibraryView';
import { SearchView } from '../views/SearchView';
import { SettingsView } from '../views/SettingsView';
import { MultiSelectBar } from './MultiSelectBar';
import { Sidebar } from './Sidebar';
import { TitleBar } from './TitleBar';

function AddToPlaylistModal() {
  const tracks = useNavStore((s) => s.addToPlaylistTracks);
  const closeAddToPlaylist = useNavStore((s) => s.closeAddToPlaylist);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);
  const playlists = usePlaylistStore((s) => s.playlists);
  const addTracksToPlaylist = usePlaylistStore((s) => s.addTracksToPlaylist);

  const open = tracks.length > 0;
  const { mounted, exiting } = usePresence(open, 145);
  const displayTracks = useRetainedValue(open ? tracks : null) ?? [];

  if (!mounted || displayTracks.length === 0) return null;

  const handleSelect = async (playlistId: string, revision: number) => {
    await addTracksToPlaylist(
      playlistId,
      displayTracks.map((t) => t.id),
      revision
    );
    closeAddToPlaylist();
    exitMultiSelect();
  };

  return (
    <div
      className={`fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm ${
        exiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
      }`}
      onClick={closeAddToPlaylist}
    >
      <div
        onClick={(e) => e.stopPropagation()}
        className={`w-full max-w-sm rounded-[20px] border border-ft-border-strong bg-ft-popover p-4 shadow-ft-popover backdrop-blur-xl ${
          exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
        }`}
      >
        <div className="mb-3 flex items-center justify-between px-1">
          <h3 className="text-ft-body font-semibold text-ft-primary">
            添加 {displayTracks.length} 首曲目到歌单
          </h3>
          <button
            type="button"
            onClick={closeAddToPlaylist}
            aria-label="关闭"
            className="rounded-lg p-1 text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="max-h-72 space-y-1 overflow-y-auto">
          {playlists.map((pl) => (
            <button
              key={pl.id}
              type="button"
              onClick={() => void handleSelect(pl.id, pl.revision)}
              className="flex w-full items-center gap-3 rounded-[13px] px-3 py-2 text-left transition-colors hover:bg-ft-hover"
            >
              {pl.kind === 'favorite' ? (
                <Star className="h-4 w-4 shrink-0 fill-rose-500 text-rose-500" />
              ) : (
                <ListMusic className="h-4 w-4 shrink-0 text-ft-secondary" />
              )}
              <div className="min-w-0 flex-1">
                <div className="truncate text-ft-nav font-medium text-ft-primary">{pl.name}</div>
                <div className="text-ft-meta tabular-nums text-ft-muted">{pl.songCount} 首</div>
              </div>
            </button>
          ))}
        </div>
      </div>
    </div>
  );
}

export function LibraryShell() {
  const route = useNavStore((s) => s.route);
  const navDirection = useNavStore((s) => s.navDirection);
  const returningToCached = useNavStore((s) => s.returningToCached);
  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const saveScrollPosition = useNavStore((s) => s.saveScrollPosition);
  const goBack = useNavStore((s) => s.goBack);
  const viewContainerRef = useRef<HTMLDivElement | null>(null);
  const trackInfoTrack = useNavStore((s) => s.trackInfoTrack);
  const closeTrackInfo = useNavStore((s) => s.closeTrackInfo);
  const lyricsWorkbenchTrack = useNavStore((s) => s.lyricsWorkbenchTrack);
  const closeLyricsWorkbench = useNavStore((s) => s.closeLyricsWorkbench);
  const artistManageOpen = useNavStore((s) => s.artistManageOpen);
  const artistManageGroupId = useNavStore((s) => s.artistManageGroupId);
  const artistManageInitialMember = useNavStore((s) => s.artistManageInitialMember);
  const closeArtistManage = useNavStore((s) => s.closeArtistManage);
  const openArtist = useNavStore((s) => s.openArtist);

  const syncLibraryTrack = useLibraryStore((s) => s.syncTrackMetadata);
  const syncPlayerTrack = usePlayerStore((s) => s.syncTrackMetadata);

  // Respond to TitleBar refresh trigger for Zustand-backed views & sidebar metadata
  useEffect(() => {
    if (refreshNonce === 0) return;
    const lib = useLibraryStore.getState();
    const pl = usePlaylistStore.getState();
    const nav = useNavStore.getState();

    void Promise.allSettled([pl.refreshPlaylists(), pl.refreshLibraryPins()]);

    switch (nav.route.kind) {
      case 'home':
        void Promise.allSettled([
          lib.fetchTracks(true),
          lib.fetchRandomTracks(false),
          lib.fetchHistory(),
        ]);
        break;
      case 'discover':
        void Promise.allSettled([
          lib.fetchArtists({ language: lib.discoverLanguage }),
          lib.fetchAlbums({ language: lib.discoverLanguage }),
        ]);
        break;
      case 'library':
        if (nav.librarySubTab === 'artists') void lib.fetchArtists();
        else if (nav.librarySubTab === 'albums') void lib.fetchAlbums();
        else void lib.fetchTracks(true);
        break;
      case 'history':
        void lib.fetchHistory();
        break;
      case 'search':
        if (lib.activeQuery) void lib.runSearch(lib.activeQuery);
        break;
      default:
        // Detail views (artist, album, playlist) subscribe to `refreshNonce` to reload in-place without unmounting
        break;
    }
  }, [refreshNonce]);

  const routeKey = getRouteKey(route);

  // Track and restore scrollTop per route without remounting on refresh
  useLayoutEffect(() => {
    const host = viewContainerRef.current;
    if (!host) return;

    const findScrollable = (): HTMLElement | null => {
      const candidates = host.querySelectorAll<HTMLElement>('[class*="overflow-y-auto"]');
      for (const el of candidates) {
        if (el.scrollHeight > el.clientHeight || el.scrollTop > 0) return el;
      }
      return candidates[0] ?? null;
    };

    const saved = useNavStore.getState().scrollPositions[routeKey];
    let restoreRaf = 0;
    if (typeof saved === 'number' && saved > 0) {
      restoreRaf = requestAnimationFrame(() => {
        const scroller = findScrollable();
        if (scroller) scroller.scrollTop = saved;
      });
    }

    const onScroll = (e: Event) => {
      const target = e.target as HTMLElement | null;
      if (target && target instanceof HTMLElement && host.contains(target)) {
        saveScrollPosition(routeKey, target.scrollTop);
      }
    };
    host.addEventListener('scroll', onScroll, true);

    return () => {
      if (restoreRaf) cancelAnimationFrame(restoreRaf);
      host.removeEventListener('scroll', onScroll, true);
      const scroller = findScrollable();
      if (scroller) saveScrollPosition(routeKey, scroller.scrollTop);
    };
  }, [routeKey, saveScrollPosition]);

  const viewMotionClass = returningToCached
    ? ''
    : navDirection === 'push'
      ? 'ft-view-push'
      : navDirection === 'pop'
        ? 'ft-view-pop'
        : 'ft-view-enter';

  return (
    <div className="flex flex-1 overflow-hidden">
      <Sidebar />

      <div className="flex min-w-0 flex-1 flex-col overflow-hidden">
        <TitleBar />

        <main className="relative flex flex-1 flex-col overflow-hidden bg-ft-base transition-colors duration-200">
          <div
            ref={viewContainerRef}
            key={routeKey}
            className={`${viewMotionClass} flex flex-1 flex-col overflow-hidden`}
          >
            {route.kind === 'home' && <HomeView />}
            {route.kind === 'discover' && <DiscoverView />}
            {route.kind === 'library' && <LibraryView />}
            {route.kind === 'history' && <HistoryView />}
            {route.kind === 'search' && <SearchView />}
            {route.kind === 'settings' && <SettingsView />}
            {route.kind === 'artist' && (
              <ArtistDetailView
                artistId={route.artistId}
                initialSource={route.source ?? null}
                onBack={goBack}
              />
            )}
            {route.kind === 'album' && (
              <AlbumDetailView albumId={route.albumId} onBack={goBack} />
            )}
            {route.kind === 'playlist' && (
              <PlaylistDetailView playlistId={route.playlistId} onBack={goBack} />
            )}
          </div>

          <MultiSelectBar />
        </main>
      </div>

      {/* Global Phase 1 Dialogs */}
      <TrackInfoDialog
        track={trackInfoTrack}
        onClose={closeTrackInfo}
        onTrackUpdated={(updated: UnifiedTrack) => {
          syncLibraryTrack(updated);
          syncPlayerTrack(updated);
        }}
      />
      <LyricsWorkbenchDialog
        track={lyricsWorkbenchTrack}
        onClose={closeLyricsWorkbench}
      />
      <ArtistManageDialog
        open={artistManageOpen}
        initialGroupId={artistManageGroupId}
        initialMember={artistManageInitialMember}
        onClose={closeArtistManage}
        onSaved={(groupId: string | null) => {
          closeArtistManage();
          if (groupId) openArtist(groupId, null);
        }}
      />
      <AddToPlaylistModal />
    </div>
  );
}
