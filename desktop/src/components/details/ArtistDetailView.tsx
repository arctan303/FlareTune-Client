import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ChevronLeft,
  Disc3,
  Loader2,
  MoreVertical,
  Play,
  RefreshCw,
  Shuffle,
  Users,
} from 'lucide-react';
import { apiGetArtist, normalizeIpcError } from '../../lib/ipc';
import { isTrackPlayable, resolveMediaUrl } from '../../lib/media';
import { buildAlbumMenuItems, buildArtistMenuItems } from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { ArtistDetailResponse, IpcError } from '../../types/ipc';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { InfiniteScrollTrigger } from '../common/InfiniteScrollTrigger';
import { SectionHeading } from '../common/SectionHeading';
import { SongColumnShelf } from '../common/SongColumnShelf';
import { SourceFilterButton } from '../common/SourceFilterButton';
import { TrackListRow } from '../views/TrackListRow';

export interface ArtistDetailViewProps {
  artistId: string;
  initialSource?: string | null;
  onBack?: () => void;
}

type ArtistTrackSort = 'default' | 'title' | 'duration';

export const ArtistDetailView: React.FC<ArtistDetailViewProps> = ({
  artistId,
  initialSource = null,
}) => {
  const [detail, setDetail] = useState<ArtistDetailResponse | null>(null);
  const [loading, setLoading] = useState(true);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<IpcError | null>(null);
  const [sourceFilter, setSourceFilter] = useState<string | null>(initialSource ?? null);
  const [sortBy, setSortBy] = useState<ArtistTrackSort>('default');
  const [songOverflow, setSongOverflow] = useState(false);
  const [barSolid, setBarSolid] = useState(false);

  const scrollContainerRef = useRef<HTMLDivElement | null>(null);

  const subView = useNavStore((s) =>
    s.route.kind === 'artist' ? s.route.subView ?? 'overview' : 'overview'
  );
  const setArtistSubView = useNavStore((s) => s.setArtistSubView);
  const canGoBack = useNavStore((s) => s.canGoBack);
  const goBack = useNavStore((s) => s.goBack);
  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openArtistManage = useNavStore((s) => s.openArtistManage);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);
  const pinnedItems = usePlaylistStore((s) => s.pinnedItems);

  useEffect(() => {
    setSourceFilter(initialSource ?? null);
  }, [artistId, initialSource]);

  const fetchArtist = useCallback(
    async (opts?: { cursor?: string | null; append?: boolean; visit?: boolean }) => {
      if (opts?.append) {
        setLoadingMore(true);
      } else {
        setLoading(true);
        setError(null);
      }
      try {
        const res = await apiGetArtist({
          id: artistId,
          source: sourceFilter || undefined,
          cursor: opts?.cursor || undefined,
          visit: opts?.visit ?? (!opts?.append && !sourceFilter),
        });
        setDetail((prev) => {
          if (opts?.append && prev) {
            const seen = new Set(prev.tracks.map((t) => t.id));
            const mergedTracks = [...prev.tracks, ...res.tracks.filter((t) => !seen.has(t.id))];
            return { ...res, tracks: mergedTracks };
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
    [artistId, sourceFilter]
  );

  useEffect(() => {
    void fetchArtist();
  }, [fetchArtist]);

  useEffect(() => {
    if (refreshNonce > 0) {
      void fetchArtist();
    }
  }, [refreshNonce, fetchArtist]);

  // Scroll listener for subtle sticky bar transition past hero
  const handleScroll = useCallback(() => {
    const top = scrollContainerRef.current?.scrollTop ?? 0;
    setBarSolid((prev) => (prev ? top >= 320 : top > 380));
  }, []);

  const isGroup = useMemo(() => {
    if (!detail) return artistId.startsWith('art_grp_');
    return detail.id.startsWith('art_grp_') || (detail.members?.length ?? 0) > 1;
  }, [detail, artistId]);

  const availableSources = useMemo(() => {
    const set = new Set<string>();
    if (detail?.sources) {
      detail.sources.forEach((s) => s && set.add(s));
    }
    if (detail?.members) {
      detail.members.forEach((m) => m.source && set.add(m.source));
    }
    if (detail?.tracks) {
      detail.tracks.forEach((t) => t.source && set.add(t.source));
    }
    return Array.from(set);
  }, [detail]);

  const showSourceBadge = isGroup && !sourceFilter && availableSources.length > 1;

  const sortedTracks = useMemo(() => {
    const list = detail?.tracks ?? [];
    if (sortBy === 'default') return list;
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

  const pinSource = isGroup ? null : sourceFilter || detail?.source || null;

  const handlePlayAll = useCallback(() => {
    if (playableTracks.length === 0) return;
    void playTrack(playableTracks[0], playableTracks, {
      mode: 'manual',
      origin: { kind: 'artist', id: detail?.id || artistId },
    });
  }, [playableTracks, playTrack, detail?.id, artistId]);

  const handleShufflePlay = useCallback(() => {
    if (playableTracks.length === 0) return;
    const shuffled = [...playableTracks];
    for (let i = shuffled.length - 1; i > 0; i--) {
      const j = Math.floor(Math.random() * (i + 1));
      [shuffled[i], shuffled[j]] = [shuffled[j], shuffled[i]];
    }
    void playTrack(shuffled[0], shuffled, {
      mode: 'manual',
      origin: { kind: 'artist', id: detail?.id || artistId },
    });
  }, [playableTracks, playTrack, detail?.id, artistId]);

  const handleOpenManage = useCallback(() => {
    if (!detail) return;
    if (isGroup) {
      openArtistManage({ groupId: detail.id });
    } else {
      openArtistManage({
        groupId: detail.canonicalArtistId?.startsWith('art_grp_')
          ? detail.canonicalArtistId
          : null,
        initialMember: {
          id: detail.id,
          name: detail.name,
          source: detail.source,
          coverUrl: detail.photo?.url || detail.coverUrl,
        },
      });
    }
  }, [detail, isGroup, openArtistManage]);

  const sortLabel = sortBy === 'title' ? '按歌名' : sortBy === 'duration' ? '按时长' : '默认排序';

  const topbarMenuItems = useMemo<CascadeMenuItem[]>(
    () =>
      buildArtistMenuItems(
        {
          id: detail?.id || artistId,
          name: detail?.name || '',
          source: pinSource,
          coverUrl: detail?.photo?.url || detail?.coverUrl,
          isGroup,
          canonicalArtistId: detail?.canonicalArtistId,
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
            { value: 'default', label: '默认排序' },
            { value: 'title', label: '按歌名 (A-Z)' },
            { value: 'duration', label: '按时长' },
          ],
          onSortChange: (v) => setSortBy(v as ArtistTrackSort),
          availableSources,
          sourceFilter,
          onSourceFilterChange: setSourceFilter,
          onEnterMultiSelect: () => enterMultiSelect({ source: 'artist' }),
          onOpenManage: handleOpenManage,
        }
      ),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [
      detail,
      artistId,
      pinSource,
      isGroup,
      playableTracks,
      sortedTracks.length,
      handlePlayAll,
      handleShufflePlay,
      sortBy,
      sortLabel,
      availableSources,
      sourceFilter,
      enterMultiSelect,
      handleOpenManage,
      pinnedItems,
    ]
  );

  const bannerUrl = resolveMediaUrl(detail?.photo?.url || detail?.coverUrl);
  const overviewTracks = sortedTracks.slice(0, 20);
  const overviewAlbums = (detail?.albums ?? []).slice(0, 10);
  const canOpenAllSongs =
    sortedTracks.length > 0 &&
    (sortedTracks.length > 20 || Boolean(detail?.nextCursor) || songOverflow);
  const canOpenAllAlbums = (detail?.albums?.length ?? 0) > 10;

  // =========================================================================
  // Secondary Subview 1: All Songs (single-column full list + infinite scroll)
  // =========================================================================
  if (subView === 'songs' && detail) {
    return (
      <div className="flex h-full flex-col overflow-hidden bg-ft-base text-ft-primary">
        <div className="flex-1 overflow-y-auto px-6 py-5">
          <div className="mx-auto max-w-[960px] pb-16">
            {/* Top row: lightweight breadcrumb back to overview + max 2 actions */}
            <div className="mb-5 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <button
                  type="button"
                  onClick={() => (canGoBack ? goBack() : setArtistSubView('overview'))}
                  className="mb-1 inline-flex items-center gap-1 text-ft-meta text-ft-secondary transition-colors hover:text-ft-primary"
                >
                  <ChevronLeft className="h-4 w-4" />
                  <span className="truncate">{detail.name}</span>
                </button>
                <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                  全部歌曲
                </h1>
              </div>

              <div className="flex shrink-0 items-center gap-1.5">
                <SourceFilterButton
                  sources={availableSources}
                  value={sourceFilter}
                  onChange={setSourceFilter}
                  ariaLabel="按音源筛选"
                />
                <CascadeMenu
                  items={topbarMenuItems}
                  ariaLabel="歌手更多操作"
                  align="right"
                  triggerClassName="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
                />
              </div>
            </div>

            {sortedTracks.length === 0 ? (
              <div className="py-16 text-center text-ft-body text-ft-muted">
                {sourceFilter ? '当前来源下暂无歌曲' : '暂无歌曲'}
              </div>
            ) : (
              <>
                <div className="divide-y divide-ft-border" role="list">
                  {sortedTracks.map((track, idx) => (
                    <TrackListRow
                      key={track.id}
                      track={track}
                      index={idx}
                      showIndex
                      showFavoriteStar
                      contextQueue={playableTracks}
                      origin={{ kind: 'artist', id: detail.id }}
                      showSourceBadge={showSourceBadge}
                      multiSelectContext={{ source: 'artist' }}
                    />
                  ))}
                </div>
                <InfiniteScrollTrigger
                  enabled={!loading}
                  hasMore={Boolean(detail.nextCursor)}
                  loadingMore={loadingMore}
                  resetKey={`${artistId}:${sourceFilter ?? 'all'}:songs`}
                  onLoadMore={() => fetchArtist({ cursor: detail.nextCursor, append: true })}
                />
              </>
            )}
          </div>
        </div>
      </div>
    );
  }

  // =========================================================================
  // Secondary Subview 2: All Albums Grid
  // =========================================================================
  if (subView === 'albums' && detail) {
    return (
      <div className="flex h-full flex-col overflow-hidden bg-ft-base text-ft-primary">
        <div className="flex-1 overflow-y-auto px-6 py-5">
          <div className="mx-auto max-w-6xl pb-16">
            <div className="mb-5 flex items-center justify-between gap-3">
              <div className="min-w-0">
                <button
                  type="button"
                  onClick={() => (canGoBack ? goBack() : setArtistSubView('overview'))}
                  className="mb-1 inline-flex items-center gap-1 text-ft-meta text-ft-secondary transition-colors hover:text-ft-primary"
                >
                  <ChevronLeft className="h-4 w-4" />
                  <span className="truncate">{detail.name}</span>
                </button>
                <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                  全部专辑
                </h1>
              </div>

              <div className="flex shrink-0 items-center gap-1.5">
                <SourceFilterButton
                  sources={availableSources}
                  value={sourceFilter}
                  onChange={setSourceFilter}
                  ariaLabel="按音源筛选"
                />
              </div>
            </div>

            <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
              {detail.albums.map((album) => {
                const albumCover = resolveMediaUrl(album.coverUrl);
                return (
                  <div
                    key={album.id}
                    role="button"
                    tabIndex={0}
                    onClick={() => openAlbum(album.id)}
                    onKeyDown={(e) => {
                      if (e.key === 'Enter' || e.key === ' ') {
                        e.preventDefault();
                        openAlbum(album.id);
                      }
                    }}
                    onContextMenu={(e) => {
                      e.preventDefault();
                      e.stopPropagation();
                      openContextMenu(e.clientX, e.clientY, buildAlbumMenuItems(album), {
                        ariaLabel: `${album.title} 专辑选项`,
                      });
                    }}
                    className="group relative cursor-pointer rounded-2xl p-2 text-left transition-colors hover:bg-ft-hover"
                  >
                    <div className="relative mb-2.5 aspect-square overflow-hidden rounded-xl bg-ft-elevated">
                      {albumCover ? (
                        <img
                          src={albumCover}
                          alt={album.title}
                          loading="lazy"
                          className="h-full w-full object-cover transition-transform duration-200 group-hover:scale-[1.03]"
                        />
                      ) : (
                        <div className="flex h-full w-full items-center justify-center text-ft-muted">
                          <Disc3 className="h-8 w-8" />
                        </div>
                      )}
                      <div
                        className="absolute right-2 top-2 z-10"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <CascadeMenu
                          items={buildAlbumMenuItems(album)}
                          ariaLabel={`${album.title} 更多操作`}
                          trigger={<MoreVertical className="h-4 w-4" />}
                          triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                        />
                      </div>
                    </div>
                    <p className="truncate text-ft-body font-medium text-ft-primary">
                      {album.title}
                    </p>
                    <p className="mt-0.5 truncate text-ft-meta text-ft-secondary">
                      {album.year ? `${album.year}` : album.artist}
                    </p>
                  </div>
                );
              })}
            </div>
          </div>
        </div>
      </div>
    );
  }

  // =========================================================================
  // Main Overview View: Full-bleed Immersive Hero + 4-row Shelf + 2-row Albums
  // =========================================================================
  return (
    <div className="relative flex h-full flex-col overflow-hidden bg-ft-base text-ft-primary transition-colors duration-200">
      {/* Transparent floating top-right action overlay (no duplicate back button, no white bar) */}
      <div
        className={`pointer-events-none absolute inset-x-0 top-0 z-20 flex h-14 items-center justify-between px-6 transition-all duration-200 ${
          barSolid
            ? 'border-b border-ft-border bg-ft-base/85 backdrop-blur-xl'
            : 'bg-transparent'
        }`}
      >
        <div className="min-w-0">
          {barSolid && detail && (
            <p className="truncate text-ft-body font-semibold text-ft-primary">{detail.name}</p>
          )}
        </div>
        <div className="pointer-events-auto flex items-center gap-2">
          <SourceFilterButton
            sources={availableSources}
            value={sourceFilter}
            onChange={setSourceFilter}
            onHero={!barSolid}
            ariaLabel="按音源筛选"
          />
          <CascadeMenu
            items={topbarMenuItems}
            ariaLabel="歌手更多操作"
            align="right"
            triggerClassName={
              !barSolid
                ? 'flex h-[34px] w-[34px] items-center justify-center rounded-full bg-black/35 text-white backdrop-blur-md transition-colors hover:bg-black/55'
                : 'flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary'
            }
          />
        </div>
      </div>

      {/* Scrollable Body */}
      <div
        ref={scrollContainerRef}
        onScroll={handleScroll}
        className="flex-1 overflow-y-auto"
      >
        {loading && !detail ? (
          <div className="animate-pulse space-y-6 p-6">
            <div className="h-[380px] rounded-2xl bg-ft-elevated" />
            <div className="space-y-3">
              {Array.from({ length: 6 }).map((_, idx) => (
                <div key={idx} className="h-14 rounded-xl bg-ft-elevated" />
              ))}
            </div>
          </div>
        ) : error && !detail ? (
          <div className="flex h-full flex-col items-center justify-center gap-3 p-8 text-center">
            <p className="text-ft-body text-ft-secondary">
              {error.message || '加载歌手详情失败'}
            </p>
            <button
              type="button"
              onClick={() => void fetchArtist()}
              className="flex h-9 items-center gap-2 rounded-full bg-ft-elevated px-4 text-ft-body text-ft-primary transition-colors hover:bg-ft-active"
            >
              <RefreshCw className="h-4 w-4" />
              <span>重试</span>
            </button>
          </div>
        ) : detail ? (
          <div className="ft-content-fade pb-16">
            {/* Full-bleed Immersive Hero Banner (top-flush, max 1680px subject + mirrored blurred edges) */}
            <section
              aria-label="歌手视觉大图"
              className="relative h-[420px] w-full select-none overflow-hidden bg-zinc-950 md:h-[500px]"
            >
              {bannerUrl ? (
                <div className="absolute inset-0 flex h-full w-full items-stretch justify-center overflow-hidden">
                  {/* Left mirrored blurred edge for ultrawide viewports */}
                  <div
                    aria-hidden="true"
                    className="relative hidden min-w-0 flex-1 overflow-hidden xl:block"
                  >
                    <img
                      src={bannerUrl}
                      alt=""
                      className="h-full w-full -scale-x-100 scale-y-110 object-cover object-top blur-2xl brightness-75"
                    />
                  </div>
                  {/* Main crisp subject (max 1680px, object-top avoids cutting faces) */}
                  <img
                    src={bannerUrl}
                    alt={detail.name}
                    className="h-full w-full max-w-[1680px] shrink-0 object-cover object-[50%_22%]"
                  />
                  {/* Right mirrored blurred edge */}
                  <div
                    aria-hidden="true"
                    className="relative hidden min-w-0 flex-1 overflow-hidden xl:block"
                  >
                    <img
                      src={bannerUrl}
                      alt=""
                      className="h-full w-full -scale-x-100 scale-y-110 object-cover object-top blur-2xl brightness-75"
                    />
                  </div>
                </div>
              ) : (
                <div className="flex h-full w-full items-center justify-center bg-gradient-to-br from-zinc-800 to-zinc-950">
                  <Users className="h-20 w-20 text-zinc-500" />
                </div>
              )}

              {/* Top dark vignette so floating buttons stay legible */}
              <div
                aria-hidden="true"
                className="pointer-events-none absolute inset-x-0 top-0 h-28 bg-gradient-to-b from-black/60 via-black/25 to-transparent"
              />

              {/* Bottom soft scrim + natural theme dissolve into --ft-bg-base */}
              <div
                aria-hidden="true"
                className="pointer-events-none absolute inset-x-0 bottom-0 h-64 bg-gradient-to-t from-black/65 via-black/30 to-transparent"
              />
              <div
                aria-hidden="true"
                className="pointer-events-none absolute inset-x-0 bottom-0 h-32"
                style={{
                  background:
                    'linear-gradient(to top, var(--ft-bg-base) 0%, transparent 100%)',
                }}
              />

              {/* Centered Artist Title, Aliases & Pure-Icon Play / Shuffle Circles */}
              <div className="absolute inset-x-0 bottom-7 z-10 flex flex-col items-center justify-center px-6 text-center">
                <h1 className="max-w-full truncate font-display text-4xl font-black tracking-tight text-white [text-shadow:0_2px_18px_rgba(0,0,0,0.72)] md:text-5xl">
                  {detail.name}
                </h1>

                {detail.aliases && detail.aliases.length > 0 && (
                  <p className="mt-1.5 max-w-xl truncate text-ft-nav font-medium text-white/90 [text-shadow:0_1px_8px_rgba(0,0,0,0.8)]">
                    {detail.aliases.join(' / ')}
                  </p>
                )}

                {/* Cover CTA: ONLY pure-icon Big Play + Small Shuffle */}
                <div className="mt-5 flex items-center gap-3.5">
                  <button
                    type="button"
                    disabled={playableTracks.length === 0}
                    onClick={handlePlayAll}
                    title="播放全部"
                    aria-label="播放全部"
                    className="flex h-14 w-14 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-[0_8px_28px_rgba(0,0,0,0.3)] transition-transform duration-150 hover:scale-105 active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
                  >
                    <Play className="ml-0.5 h-6 w-6 fill-current" />
                  </button>
                  <button
                    type="button"
                    disabled={playableTracks.length === 0}
                    onClick={handleShufflePlay}
                    title="随机播放"
                    aria-label="随机播放"
                    className="flex h-11 w-11 items-center justify-center rounded-full border border-white/20 bg-black/45 text-white backdrop-blur-md shadow-md transition-transform duration-150 hover:scale-105 hover:bg-black/65 active:scale-95 disabled:cursor-not-allowed disabled:opacity-35"
                  >
                    <Shuffle className="h-[18px] w-[18px]" />
                  </button>
                </div>
              </div>
            </section>

            {/* Body Content */}
            <div className="mx-auto max-w-6xl space-y-10 px-6 pt-6">
              {/* Songs Section: 4-row horizontal SongColumnShelf (max 20) + `歌曲 >` */}
              <section className="space-y-3.5">
                <SectionHeading
                  title="歌曲"
                  onViewAll={canOpenAllSongs ? () => setArtistSubView('songs') : null}
                  right={
                    loading ? (
                      <Loader2 className="h-4 w-4 animate-spin text-ft-secondary" />
                    ) : undefined
                  }
                />

                {overviewTracks.length === 0 ? (
                  <div className="py-12 text-center text-ft-body text-ft-muted">
                    {sourceFilter ? '当前来源下暂无歌曲' : '暂无歌曲'}
                  </div>
                ) : (
                  <SongColumnShelf
                    tracks={overviewTracks}
                    contextQueue={playableTracks}
                    origin={{ kind: 'artist', id: detail.id }}
                    showSourceBadge={showSourceBadge}
                    multiSelectContext={{ source: 'artist' }}
                    onOverflowChange={setSongOverflow}
                    ariaLabel="歌手歌曲"
                  />
                )}
              </section>

              {/* Albums Section: max 2 rows (10 items) + `专辑 >` */}
              {overviewAlbums.length > 0 && (
                <section className="space-y-3.5">
                  <SectionHeading
                    title="专辑"
                    onViewAll={canOpenAllAlbums ? () => setArtistSubView('albums') : null}
                  />
                  <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4 lg:grid-cols-5">
                    {overviewAlbums.map((album) => {
                      const albumCover = resolveMediaUrl(album.coverUrl);
                      return (
                        <div
                          key={album.id}
                          role="button"
                          tabIndex={0}
                          onClick={() => openAlbum(album.id)}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter' || e.key === ' ') {
                              e.preventDefault();
                              openAlbum(album.id);
                            }
                          }}
                          onContextMenu={(e) => {
                            e.preventDefault();
                            e.stopPropagation();
                            openContextMenu(e.clientX, e.clientY, buildAlbumMenuItems(album), {
                              ariaLabel: `${album.title} 专辑选项`,
                            });
                          }}
                          className="group relative cursor-pointer rounded-2xl p-2 text-left transition-colors hover:bg-ft-hover"
                        >
                          <div className="relative mb-2.5 aspect-square overflow-hidden rounded-xl bg-ft-elevated">
                            {albumCover ? (
                              <img
                                src={albumCover}
                                alt={album.title}
                                loading="lazy"
                                className="h-full w-full object-cover transition-transform duration-200 group-hover:scale-[1.03]"
                              />
                            ) : (
                              <div className="flex h-full w-full items-center justify-center text-ft-muted">
                                <Disc3 className="h-8 w-8" />
                              </div>
                            )}
                            <div
                              className="absolute right-2 top-2 z-10"
                              onClick={(e) => e.stopPropagation()}
                            >
                              <CascadeMenu
                                items={buildAlbumMenuItems(album)}
                                ariaLabel={`${album.title} 更多操作`}
                                trigger={<MoreVertical className="h-4 w-4" />}
                                triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                              />
                            </div>
                          </div>
                          <p className="truncate text-ft-body font-medium text-ft-primary">
                            {album.title}
                          </p>
                          <p className="mt-0.5 truncate text-ft-meta text-ft-secondary">
                            {album.year ? `${album.year}` : album.artist}
                          </p>
                        </div>
                      );
                    })}
                  </div>
                </section>
              )}
            </div>
          </div>
        ) : null}
      </div>
    </div>
  );
};

export default ArtistDetailView;
