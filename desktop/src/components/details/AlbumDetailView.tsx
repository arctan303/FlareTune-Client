import { compareByLocale, useLocale, useT } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { Disc3, Loader2 } from 'lucide-react';
import { apiGetAlbum, normalizeIpcError } from '../../lib/ipc';
import { shuffleTracks } from '../../core/playbackModes';
import {
  formatTime,
  getSourceFullName,
  isTrackPlayable,
  resolveMediaUrl,
} from '../../lib/media';
import { buildAlbumMenuItems } from '../../lib/menuBuilders';
import { isCacheFresh, useEntityCacheStore } from '../../stores/entityCacheStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { getMountKey, useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import { useSelectableTracks } from '../../hooks/useSelectableTracks';
import type { AlbumDetailResponse, IpcError } from '../../types/ipc';
import type { CascadeMenuItem } from '../common/CascadeMenu';
import { CoverImage } from '../common/CoverImage';
import { ErrorState } from '../common/ErrorState';
import { InfiniteScrollTrigger } from '../common/InfiniteScrollTrigger';
import { SplitCollectionLayout } from '../common/SplitCollectionLayout';
import { TrackListHeader, TrackListRow } from '../views/TrackListRow';

export interface AlbumDetailViewProps {
  albumId: string;
}

type AlbumTrackSort = 'trackNumber' | 'title' | 'duration';

export const AlbumDetailView: React.FC<AlbumDetailViewProps> = ({ albumId }) => {
  const translate = useT();
  const locale = useLocale();
  const mountKey = useMemo(() => getMountKey({ kind: 'album', albumId }), [albumId]);
  const savedViewState = useNavStore.getState().viewStates[mountKey];
  const initialSort: AlbumTrackSort =
    savedViewState?.sortBy === 'title' || savedViewState?.sortBy === 'duration'
      ? savedViewState.sortBy
      : 'trackNumber';

  const initialCacheEntry = useEntityCacheStore.getState().getAlbum(albumId);

  const [detail, setDetail] = useState<AlbumDetailResponse | null>(
    () => initialCacheEntry?.data ?? null
  );
  const [loading, setLoading] = useState(() => !initialCacheEntry);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<IpcError | null>(null);
  const [sortBy, setSortBy] = useState<AlbumTrackSort>(initialSort);

  const openArtist = useNavStore((s) => s.openArtist);
  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const saveViewState = useNavStore((s) => s.saveViewState);
  const sourcesCount = useLibraryStore((s) => s.sources.length);
  const showSourceBadgesPref = useShowSourceBadges();
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);
  const pinnedItems = usePlaylistStore((s) => s.pinnedItems);

  const prevRefreshNonceRef = useRef(refreshNonce);

  useEffect(() => {
    saveViewState(mountKey, { sortBy });
  }, [mountKey, sortBy, saveViewState]);

  const fetchAlbum = useCallback(
    async (opts?: { cursor?: string | null; append?: boolean; silent?: boolean }) => {
      if (opts?.append) {
        setLoadingMore(true);
      } else if (!opts?.silent) {
        setLoading(true);
        setError(null);
      }
      try {
        const res = await apiGetAlbum({
          id: albumId,
          cursor: opts?.cursor || undefined,
        });
        setDetail((prev) => {
          const next =
            opts?.append && prev
              ? {
                  ...res,
                  tracks: [
                    ...prev.tracks,
                    ...res.tracks.filter((t) => !prev.tracks.some((p) => p.id === t.id)),
                  ],
                }
              : res;
          useEntityCacheStore.getState().setAlbum(albumId, next);
          return next;
        });
        if (!opts?.append) {
          setError(null);
        }
        return true;
      } catch (err) {
        if (!opts?.append && !opts?.silent) {
          setError(normalizeIpcError(err));
        }
        return false;
      } finally {
        if (!opts?.silent) {
          setLoading(false);
        }
        setLoadingMore(false);
      }
    },
    [albumId]
  );

  useEffect(() => {
    const cached = useEntityCacheStore.getState().getAlbum(albumId);
    if (cached) {
      setDetail(cached.data);
      setLoading(false);
      setError(null);
      if (!isCacheFresh(cached)) {
        void fetchAlbum({ silent: true });
      }
      return;
    }
    void fetchAlbum();
  }, [albumId, fetchAlbum]);

  useEffect(() => {
    if (refreshNonce === prevRefreshNonceRef.current) return;
    prevRefreshNonceRef.current = refreshNonce;
    void fetchAlbum();
  }, [refreshNonce, fetchAlbum]);

  const sortedTracks = useMemo(() => {
    const list = detail?.tracks ?? [];
    if (sortBy === 'trackNumber') return list;
    const copy = [...list];
    if (sortBy === 'title') {
      copy.sort((a, b) =>
        compareByLocale(a.displayTitle || a.title, b.displayTitle || b.title)
      );
    } else if (sortBy === 'duration') {
      copy.sort((a, b) => (b.duration ?? 0) - (a.duration ?? 0));
    }
    return copy;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [detail?.tracks, sortBy, locale]);

  useSelectableTracks(sortedTracks);

  const playableTracks = useMemo(
    () => sortedTracks.filter((t) => isTrackPlayable(t)),
    [sortedTracks]
  );

  const handlePlayAll = useCallback(() => {
    if (playableTracks.length === 0) return;
    void playTrack(playableTracks[0], playableTracks, {
      mode: 'manual',
      origin: { kind: 'album', id: detail?.id || albumId },
    });
  }, [playableTracks, playTrack, detail?.id, albumId]);

  const handleShufflePlay = useCallback(() => {
    if (playableTracks.length === 0) return;
    const shuffled = shuffleTracks(playableTracks);
    void playTrack(shuffled[0], shuffled, {
      mode: 'manual',
      origin: { kind: 'album', id: detail?.id || albumId },
    });
  }, [playableTracks, playTrack, detail?.id, albumId]);

  const sortLabel =
    sortBy === 'title' ? translate("按歌名") : sortBy === 'duration' ? translate("按时长") : translate("专辑曲序");

  const topbarMenuItems = useMemo<CascadeMenuItem[]>(
    () =>
      buildAlbumMenuItems(
        {
          id: detail?.id || albumId,
          title: detail?.title || '',
          artist: detail?.artist,
          artistId: detail?.artistId,
          source: detail?.source,
        },
        {
          mode: 'detail',
          playableTracks,
          totalTracksCount: sortedTracks.length,
          onPlayAll: handlePlayAll,
          onShufflePlay: handleShufflePlay,
          sortBy,
          sortValueLabel: sortLabel,
          sortOptions: [
            { value: 'trackNumber', label: translate("专辑曲序") },
            { value: 'title', label: translate("按歌名 (A-Z)") },
            { value: 'duration', label: translate("按时长") },
          ],
          onSortChange: (v) => setSortBy(v as AlbumTrackSort),
          onEnterMultiSelect: () => enterMultiSelect({ source: 'album' }),
        }
      ),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [
      detail,
      albumId,
      playableTracks,
      sortedTracks.length,
      handlePlayAll,
      handleShufflePlay,
      sortBy,
      sortLabel,
      enterMultiSelect,
      pinnedItems,
      locale,
    ]
  );

  const coverUrl = resolveMediaUrl(detail?.coverUrl);
  const totalDurationSec = useMemo(
    () => (detail?.tracks ?? []).reduce((acc, t) => acc + (t.duration ?? 0), 0),
    [detail?.tracks]
  );

  return (
    <div className="relative flex h-full min-h-0 flex-1 flex-col overflow-hidden bg-ft-base text-ft-primary transition-colors duration-200">
      {loading && detail && (
        <div
          role="status"
          aria-live="polite"
          className="pointer-events-none absolute right-5 top-4 z-20 inline-flex items-center gap-1.5 rounded-full border border-ft-border bg-ft-popover/90 px-3 py-1.5 text-ft-meta font-medium text-ft-primary shadow-sm backdrop-blur-md"
        >
          <Loader2 className="h-3.5 w-3.5 animate-spin text-ft-accent" />
          <span>{translate("刷新中…")}</span>
        </div>
      )}
      {loading && !detail ? (
        <div className="flex w-full animate-pulse flex-col gap-8 p-8 lg:flex-row">
          <div className="mx-auto h-60 w-60 shrink-0 rounded-2xl bg-ft-elevated lg:mx-0" />
          <div className="flex-1 space-y-3">
            {Array.from({ length: 7 }).map((_, idx) => (
              <div key={idx} className="h-12 rounded-xl bg-ft-elevated" />
            ))}
          </div>
        </div>
      ) : error && !detail ? (
        <div className="flex h-full flex-col items-center justify-center p-8">
          <ErrorState
            title={translate("加载专辑详情失败")}
            description={describeError(error, "请稍后重试")}
            onRetry={() => void fetchAlbum()}
            className="w-full max-w-md"
          />
        </div>
      ) : detail ? (
        <SplitCollectionLayout
          cover={
            coverUrl ? (
              <CoverImage
                src={coverUrl}
                alt={detail.title}
                iconClassName="h-16 w-16"
                className="h-full w-full object-cover"
              />
            ) : (
              <div className="flex h-full w-full items-center justify-center text-ft-muted">
                <Disc3 className="h-16 w-16" />
              </div>
            )
          }
          title={detail.title}
          subtitle={
            detail.artistId ? (
              <button
                type="button"
                onClick={() => openArtist(detail.artistId!, detail.source ?? null)}
                className="text-ft-body text-ft-secondary transition-colors hover:text-ft-primary hover:underline"
              >
                {detail.artist}
              </button>
            ) : (
              <p className="text-ft-body text-ft-secondary">{detail.artist}</p>
            )
          }
          meta={[
            sourcesCount >= 2 && showSourceBadgesPref && detail.source
              ? getSourceFullName(detail.source)
              : null,
            detail.year ? String(detail.year) : null,
            translate("{p0} 首歌曲", {
              p0: detail.tracks.length,
              count: detail.tracks.length,
            }),
            totalDurationSec > 0 ? formatTime(totalDurationSec) : null,
          ]
            .filter(Boolean)
            .join(' · ')}
          onPlay={handlePlayAll}
          playDisabled={playableTracks.length === 0}
          onShuffle={handleShufflePlay}
          shuffleDisabled={playableTracks.length === 0}
          moreMenuItems={topbarMenuItems}
          moreMenuAriaLabel={translate("专辑更多操作")}
        >
          {sortedTracks.length === 0 ? (
            <div className="py-16 text-center text-ft-body text-ft-muted">{translate("专辑暂无歌曲")}</div>
          ) : (
            <>
              <TrackListHeader
                showIndex
                hideAlbum
                activeSort={
                  sortBy === 'title' ? 'title' : sortBy === 'duration' ? 'duration' : null
                }
                onSortTitle={() => setSortBy((s) => (s === 'title' ? 'trackNumber' : 'title'))}
                onSortDuration={() =>
                  setSortBy((s) => (s === 'duration' ? 'trackNumber' : 'duration'))
                }
              />
              <div className="space-y-0.5" role="list">
                {sortedTracks.map((track, idx) => (
                  <TrackListRow
                    key={track.id}
                    track={track}
                    layout="table"
                    index={(track.trackNumber ?? idx + 1) - 1}
                    showIndex
                    hideCover
                    hideAlbum
                    contextQueue={playableTracks}
                    origin={{ kind: 'album', id: detail.id }}
                    multiSelectContext={{ source: 'album' }}
                  />
                ))}
              </div>
            </>
          )}

          <InfiniteScrollTrigger
            enabled={!loading}
            hasMore={Boolean(detail.nextCursor)}
            loadingMore={loadingMore}
            resetKey={`${albumId}:tracks`}
            onLoadMore={() => fetchAlbum({ cursor: detail.nextCursor, append: true })}
          />
        </SplitCollectionLayout>
      ) : null}
    </div>
  );
};

export default AlbumDetailView;
