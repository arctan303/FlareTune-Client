import { useLocale, useT } from '../../i18n';
import { useEffect, useLayoutEffect, useRef, useState } from 'react';
import { ListMusic, Loader2, Star } from 'lucide-react';
import { useRetainedValue } from '../../hooks/usePresence';
import { AlbumDetailView } from '../details/AlbumDetailView';
import { ArtistDetailView } from '../details/ArtistDetailView';
import { PlaylistDetailView } from '../details/PlaylistDetailView';
import { ArtistManageDialog } from '../dialogs/ArtistManageDialog';
import { TrackInfoDialog } from '../dialogs/TrackInfoDialog';
import { useEntityCacheStore } from '../../stores/entityCacheStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { getMountKey, getRouteKey, useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { UnifiedTrack } from '../../types/ipc';
import { DiscoverView } from '../views/DiscoverView';
import { HistoryView } from '../views/HistoryView';
import { HomeView } from '../views/HomeView';
import { LibraryView } from '../views/LibraryView';
import { SearchView } from '../views/SearchView';
import { SettingsView } from '../views/SettingsView';
import { Modal } from '../common/Modal';
import { ServerCompatNotice } from '../common/ServerCompatNotice';
import { MultiSelectBar } from './MultiSelectBar';
import { Sidebar } from './Sidebar';
import { TitleBar } from './TitleBar';

const MAX_PLAYLIST_TRACKS = 500;

function AddToPlaylistModal() {
  const translate = useT();
  const tracks = useNavStore((s) => s.addToPlaylistTracks);
  const closeAddToPlaylist = useNavStore((s) => s.closeAddToPlaylist);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);
  const playlists = usePlaylistStore((s) => s.playlists);
  const addTracksToPlaylist = usePlaylistStore((s) => s.addTracksToPlaylist);

  const [submittingId, setSubmittingId] = useState<string | null>(null);
  const open = tracks.length > 0;
  const displayTracks = useRetainedValue(open ? tracks : null) ?? [];

  const handleSelect = async (playlistId: string, revision: number) => {
    if (submittingId !== null) return;
    setSubmittingId(playlistId);
    try {
      const updated = await addTracksToPlaylist(
        playlistId,
        displayTracks.map((t) => t.id),
        revision
      );
      if (updated) {
        closeAddToPlaylist();
        exitMultiSelect();
      }
    } finally {
      setSubmittingId(null);
    }
  };

  return (
    <Modal
      open={open && displayTracks.length > 0}
      onClose={closeAddToPlaylist}
      title={translate("添加 {p0} 首曲目到歌单", { p0: (displayTracks.length) })}
      maxWidthClassName="max-w-sm"
      busy={submittingId !== null}
    >
      <div className="-mx-2 max-h-72 space-y-1 overflow-y-auto">
        {playlists.map((pl) => {
          const atCap = pl.songCount >= MAX_PLAYLIST_TRACKS;
          const wouldExceed = atCap || pl.songCount + displayTracks.length > MAX_PLAYLIST_TRACKS;
          const isSubmitting = submittingId === pl.id;
          const disabled = submittingId !== null || wouldExceed;
          return (
            <button
              key={pl.id}
              type="button"
              disabled={disabled}
              onClick={() => void handleSelect(pl.id, pl.revision)}
              className="flex w-full items-center gap-3 rounded-xl px-3 py-2 text-left transition-colors hover:bg-ft-hover disabled:cursor-not-allowed disabled:opacity-50"
            >
              {pl.kind === 'favorite' ? (
                <Star className="h-4 w-4 shrink-0 fill-rose-500 text-rose-500" />
              ) : (
                <ListMusic className="h-4 w-4 shrink-0 text-ft-secondary" />
              )}
              <div className="min-w-0 flex-1">
                <div className="truncate text-ft-nav font-medium text-ft-primary">
                  {pl.kind === 'favorite' ? translate('我的收藏') : pl.name}
                </div>
                <div className="flex items-center gap-2 text-ft-meta tabular-nums text-ft-muted">
                  <span>{translate("{p0} 首", { p0: pl.songCount, count: pl.songCount })}</span>
                  {wouldExceed && (
                    <span className="text-rose-500">
                      {atCap ? translate("已达 {p0} 首上限", { p0: (MAX_PLAYLIST_TRACKS) }) : translate("超出 {p0} 首上限", { p0: (MAX_PLAYLIST_TRACKS) })}
                    </span>
                  )}
                </div>
              </div>
              {isSubmitting && <Loader2 className="h-4 w-4 shrink-0 animate-spin text-ft-secondary" />}
            </button>
          );
        })}
      </div>
    </Modal>
  );
}

export function LibraryShell() {
  useLocale();
  const route = useNavStore((s) => s.route);
  const navDirection = useNavStore((s) => s.navDirection);
  const returningToCached = useNavStore((s) => s.returningToCached);
  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const saveScrollPosition = useNavStore((s) => s.saveScrollPosition);
  const goBack = useNavStore((s) => s.goBack);
  const viewContainerRef = useRef<HTMLDivElement | null>(null);
  const trackInfoTrack = useNavStore((s) => s.trackInfoTrack);
  const trackInfoInitialEdit = useNavStore((s) => s.trackInfoInitialEdit);
  const closeTrackInfo = useNavStore((s) => s.closeTrackInfo);
  const artistManageOpen = useNavStore((s) => s.artistManageOpen);
  const artistManageGroupId = useNavStore((s) => s.artistManageGroupId);
  const artistManageInitialMember = useNavStore((s) => s.artistManageInitialMember);
  const closeArtistManage = useNavStore((s) => s.closeArtistManage);
  const openArtist = useNavStore((s) => s.openArtist);

  const syncLibraryTrack = useLibraryStore((s) => s.syncTrackMetadata);
  const syncPlayerTrack = usePlayerStore((s) => s.syncTrackMetadata);

  // Respond to TitleBar page-refresh trigger strictly for the active route.
  // Sidebar playlists/pins are refreshed by Global Refresh in the account menu.
  useEffect(() => {
    if (refreshNonce === 0) return;
    const lib = useLibraryStore.getState();
    const pl = usePlaylistStore.getState();
    const nav = useNavStore.getState();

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
          lib.fetchArtists({ language: lib.discoverLanguage, source: lib.source }),
          lib.fetchAlbums({ language: lib.discoverLanguage, source: lib.source }),
          lib.fetchTracks(true),
        ]);
        break;
      case 'library':
        void pl.loadAll();
        break;
      case 'history':
        void Promise.allSettled([lib.fetchHistory(), lib.fetchPlayStats(50)]);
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
  const mountKey = getMountKey(route);

  // Track and restore scrollTop per route without remounting on refresh or subView change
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
    let userScrolled = false;
    const deadline = performance.now() + 300;

    const attemptRestore = () => {
      if (userScrolled || typeof saved !== 'number' || saved <= 0) return;
      const scroller = findScrollable();
      if (scroller && scroller.scrollHeight > scroller.clientHeight) {
        scroller.scrollTop = saved;
        if (Math.abs(scroller.scrollTop - saved) <= 2 || performance.now() >= deadline) {
          return;
        }
      }
      if (performance.now() < deadline) {
        restoreRaf = requestAnimationFrame(attemptRestore);
      }
    };

    if (typeof saved === 'number' && saved > 0) {
      restoreRaf = requestAnimationFrame(attemptRestore);
    }

    const onScroll = (e: Event) => {
      const target = e.target as HTMLElement | null;
      if (target && target instanceof HTMLElement && host.contains(target)) {
        saveScrollPosition(routeKey, target.scrollTop);
      }
    };
    const cancelRestoreOnUserInput = () => {
      userScrolled = true;
      if (restoreRaf) {
        cancelAnimationFrame(restoreRaf);
        restoreRaf = 0;
      }
    };

    host.addEventListener('scroll', onScroll, true);
    host.addEventListener('wheel', cancelRestoreOnUserInput, { passive: true, capture: true });
    host.addEventListener('pointerdown', cancelRestoreOnUserInput, { capture: true });

    return () => {
      if (restoreRaf) cancelAnimationFrame(restoreRaf);
      host.removeEventListener('scroll', onScroll, true);
      host.removeEventListener('wheel', cancelRestoreOnUserInput, true);
      host.removeEventListener('pointerdown', cancelRestoreOnUserInput, true);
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
        <ServerCompatNotice />

        <main className="relative flex flex-1 flex-col overflow-hidden bg-ft-base transition-colors duration-200">
          <div
            ref={viewContainerRef}
            key={mountKey}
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
              />
            )}
            {route.kind === 'album' && (
              <AlbumDetailView albumId={route.albumId} />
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
        initialEditing={trackInfoInitialEdit}
        onClose={closeTrackInfo}
        onTrackUpdated={(updated: UnifiedTrack) => {
          syncLibraryTrack(updated);
          syncPlayerTrack(updated);
          useEntityCacheStore.getState().syncTrackMetadata(updated);
        }}
      />
      <ArtistManageDialog
        open={artistManageOpen}
        initialGroupId={artistManageGroupId}
        initialMember={artistManageInitialMember}
        onClose={closeArtistManage}
        onSaved={(groupId: string | null) => {
          useEntityCacheStore.getState().invalidateArtist();
          closeArtistManage();
          if (groupId) openArtist(groupId, null);
        }}
      />
      <AddToPlaylistModal />
    </div>
  );
}
