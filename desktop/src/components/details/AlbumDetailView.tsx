import React, { useCallback, useEffect, useMemo, useState } from 'react';
import { Disc3, Play, RefreshCw, Shuffle } from 'lucide-react';
import { apiGetAlbum, normalizeIpcError } from '../../lib/ipc';
import { formatTime, isTrackPlayable, resolveMediaUrl } from '../../lib/media';
import { buildAlbumMenuItems } from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { AlbumDetailResponse, IpcError } from '../../types/ipc';
import type { CascadeMenuItem } from '../common/CascadeMenu';
import { InfiniteScrollTrigger } from '../common/InfiniteScrollTrigger';
import { SplitCollectionLayout } from '../common/SplitCollectionLayout';
import { TrackListRow } from '../views/TrackListRow';

export interface AlbumDetailViewProps {
  albumId: string;
  onBack?: () => void;
}

type AlbumTrackSort = 'trackNumber' | 'title' | 'duration';

export const AlbumDetailView: React.FC<AlbumDetailViewProps> = ({ albumId }) => {
  const [detail, setDetail] = useState<AlbumDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<IpcError | null>(null);
  const [sortBy, setSortBy] = useState<AlbumTrackSort>('trackNumber');

  const openArtist = useNavStore((s) => s.openArtist);
  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);
  const pinnedItems = usePlaylistStore((s) => s.pinnedItems);

  const fetchAlbum = useCallback(
    async (opts?: { cursor?: string | null; append?: boolean }) => {
      if (opts?.append) {
        setLoadingMore(true);
      } else {
        setLoading(true);
        setError(null);
      }
      try {
        const res = await apiGetAlbum({
          id: albumId,
          cursor: opts?.cursor || undefined,
        });
        setDetail((prev) => {
          if (opts?.append && prev) {
            const seen = new Set(prev.tracks.map((t) => t.id));
            return {
              ...res,
              tracks: [...prev.tracks, ...res.tracks.filter((t) => !seen.has(t.id))],
            };
          }
          return res;
        });
        return true;
      } catch (err) {
        if (!opts?.append) {
          setError(normalizeIpcError(err));
        }
        return false;
      } finally {
        setLoading(false);
        setLoadingMore(false);
      }
    },
    [albumId]
  );

  useEffect(() => {
    void fetchAlbum();
  }, [fetchAlbum, refreshNonce]);

  const sortedTracks = useMemo(() => {
    const list = detail?.tracks ?? [];
    if (sortBy === 'trackNumber') return list;
    const copy = [...list];
    if (sortBy === 'title') {
      copy.sort((a, b) =>
        (a.displayTitle || a.title).localeCompare(b.displayTitle || b.title, 'zh-CN')
      );
    } else if (sortBy === 'duration') {
      copy.sort((a, b) => (b.duration ?? 0) - (a.duration ?? 0));
    }
    return copy;
  }, [detail?.tracks, sortBy]);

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
    const shuffled = [...playableTracks];
    for (let i = shuffled.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [shuffled[i], shuffled[j]] = [shuffled[j], shuffled[i]];
    }
    void playTrack(shuffled[0], shuffled, {
      mode: 'manual',
      origin: { kind: 'album', id: detail?.id || albumId },
    });
  }, [playableTracks, playTrack, detail?.id, albumId]);

  const sortLabel =
    sortBy === 'title' ? '按歌名' : sortBy === 'duration' ? '按时长' : '专辑曲序';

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
            { value: 'trackNumber', label: '专辑曲序' },
            { value: 'title', label: '按歌名 (A-Z)' },
            { value: 'duration', label: '按时长' },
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
    ]
  );

  const coverUrl = resolveMediaUrl(detail?.coverUrl);
  const totalDurationSec = useMemo(
    () => (detail?.tracks ?? []).reduce((acc, t) => acc + (t.duration ?? 0), 0),
    [detail?.tracks]
  );

  return (
    <div className="flex h-full min-h-0 flex-1 flex-col overflow-hidden bg-ft-base text-ft-primary transition-colors duration-200">
      {loading && !detail ? (
        <div className="mx-auto flex w-full max-w-6xl animate-pulse flex-col gap-8 p-8 lg:flex-row">
          <div className="mx-auto h-60 w-60 shrink-0 rounded-2xl bg-ft-elevated lg:mx-0" />
          <div className="flex-1 space-y-3">
            {Array.from({ length: 7 }).map((_, idx) => (
              <div key={idx} className="h-12 rounded-xl bg-ft-elevated" />
            ))}
          </div>
        </div>
      ) : error && !detail ? (
        <div className="flex h-full flex-col items-center justify-center gap-3 p-8 text-center">
          <p className="text-ft-body text-ft-secondary">
            {error.message || '加载专辑详情失败'}
          </p>
          <button
            type="button"
            onClick={() => void fetchAlbum()}
            className="flex h-9 items-center gap-2 rounded-full bg-ft-elevated px-4 text-ft-body text-ft-primary transition-colors hover:bg-ft-active"
          >
            <RefreshCw className="h-4 w-4" />
            <span>重试</span>
          </button>
        </div>
      ) : detail ? (
        <SplitCollectionLayout
          cover={
            coverUrl ? (
              <img src={coverUrl} alt={detail.title} className="h-full w-full object-cover" />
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
          meta={
            <>
              {detail.year ? `${detail.year} · ` : ''}
              {detail.tracks.length} 首歌曲
              {totalDurationSec > 0 ? ` · ${formatTime(totalDurationSec)}` : ''}
            </>
          }
          actions={
            <>
              <button
                type="button"
                disabled={playableTracks.length === 0}
                onClick={handlePlayAll}
                title="播放全部"
                aria-label="播放全部"
                className="flex h-[52px] w-[52px] items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-md transition-transform duration-150 hover:scale-105 hover:bg-ft-accent-hover active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
              >
                <Play className="ml-0.5 h-5 w-5 fill-current" />
              </button>
              <button
                type="button"
                disabled={playableTracks.length === 0}
                onClick={handleShufflePlay}
                title="随机播放"
                aria-label="随机播放"
                className="flex h-[42px] w-[42px] items-center justify-center rounded-full border border-ft-border bg-ft-elevated text-ft-primary transition-transform duration-150 hover:scale-105 hover:bg-ft-active active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
              >
                <Shuffle className="h-[18px] w-[18px]" />
              </button>
            </>
          }
          moreMenuItems={topbarMenuItems}
          moreMenuAriaLabel="专辑更多操作"
        >
          {sortedTracks.length === 0 ? (
            <div className="py-16 text-center text-ft-body text-ft-muted">专辑暂无歌曲</div>
          ) : (
            <div className="divide-y divide-ft-border" role="list">
              {sortedTracks.map((track, idx) => (
                <TrackListRow
                  key={track.id}
                  track={track}
                  index={(track.trackNumber ?? idx + 1) - 1}
                  showIndex
                  hideCover
                  hideAlbum
                  showFavoriteStar
                  contextQueue={playableTracks}
                  origin={{ kind: 'album', id: detail.id }}
                  multiSelectContext={{ source: 'album' }}
                />
              ))}
            </div>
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
