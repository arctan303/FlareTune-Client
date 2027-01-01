import { compareByLocale, useLocale, useT } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  Disc3,
  Loader2,
  MoreVertical,
  Play,
  Shuffle,
  Users,
} from 'lucide-react';
import { apiGetArtist, normalizeIpcError } from '../../lib/ipc';
import { shuffleTracks } from '../../core/playbackModes';
import { getSourceBadge, isTrackPlayable, resolveMediaUrl } from '../../lib/media';
import { buildAlbumMenuItems, buildArtistMenuItems } from '../../lib/menuBuilders';
import {
  artistCacheKey,
  isCacheFresh,
  useEntityCacheStore,
} from '../../stores/entityCacheStore';
import { getMountKey, useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import { useSelectableTracks } from '../../hooks/useSelectableTracks';
import type { ArtistDetailResponse, IpcError } from '../../types/ipc';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { CoverImage } from '../common/CoverImage';
import { ErrorState } from '../common/ErrorState';
import { InfiniteScrollTrigger } from '../common/InfiniteScrollTrigger';
import { ResponsiveCardGrid } from '../common/ResponsiveCardGrid';
import { SectionHeading } from '../common/SectionHeading';
import { SongColumnShelf } from '../common/SongColumnShelf';
import { SourceFilterButton } from '../common/SourceFilterButton';
import { TrackListHeader, TrackListRow } from '../views/TrackListRow';

export interface ArtistDetailViewProps {
  artistId: string;
  initialSource?: string | null;
}

type ArtistTrackSort = 'default' | 'title' | 'duration';

export const ArtistDetailView: React.FC<ArtistDetailViewProps> = ({
  artistId,
  initialSource = null,
}) => {
  const translate = useT();
  const locale = useLocale();
  const mountKey = useMemo(
    () => getMountKey({ kind: 'artist', artistId, source: initialSource }),
    [artistId, initialSource]
  );
  const savedViewState = useNavStore.getState().viewStates[mountKey];
  const initialFilter =
    savedViewState?.sourceFilter !== undefined
      ? savedViewState.sourceFilter
      : (initialSource ?? null);
  const initialSort: ArtistTrackSort =
    savedViewState?.sortBy === 'title' || savedViewState?.sortBy === 'duration'
      ? savedViewState.sortBy
      : 'default';

  const initialCacheEntry = useEntityCacheStore
    .getState()
    .getArtist(artistCacheKey(artistId, initialFilter));

  const [detail, setDetail] = useState<ArtistDetailResponse | null>(
    () => initialCacheEntry?.data ?? null
  );
  const [loading, setLoading] = useState(() => !initialCacheEntry);
  const [loadingMore, setLoadingMore] = useState(false);
  const [error, setError] = useState<IpcError | null>(null);
  const [sourceFilter, setSourceFilter] = useState<string | null>(initialFilter);
  const [sortBy, setSortBy] = useState<ArtistTrackSort>(initialSort);
  const [songOverflow, setSongOverflow] = useState(false);
  const [albumVisibleCount, setAlbumVisibleCount] = useState(0);

  const subView = useNavStore((s) =>
    s.route.kind === 'artist' ? s.route.subView ?? 'overview' : 'overview'
  );
  const setArtistSubView = useNavStore((s) => s.setArtistSubView);
  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const saveViewState = useNavStore((s) => s.saveViewState);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openArtistManage = useNavStore((s) => s.openArtistManage);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);
  const pinnedItems = usePlaylistStore((s) => s.pinnedItems);

  const prevRefreshNonceRef = useRef(refreshNonce);

  useEffect(() => {
    saveViewState(mountKey, { sortBy, sourceFilter });
  }, [mountKey, sortBy, sourceFilter, saveViewState]);

  const fetchArtist = useCallback(
    async (opts?: {
      cursor?: string | null;
      append?: boolean;
      visit?: boolean;
      silent?: boolean;
    }) => {
      const key = artistCacheKey(artistId, sourceFilter);
      if (opts?.append) {
        setLoadingMore(true);
      } else if (!opts?.silent) {
        setLoading(true);
        setError(null);
      }
      try {
        const res = await apiGetArtist({
          id: artistId,
          source: sourceFilter || undefined,
          cursor: opts?.cursor || undefined,
          visit: opts?.visit ?? (!opts?.append && !opts?.silent && !sourceFilter),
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
          useEntityCacheStore.getState().setArtist(key, next);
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
    [artistId, sourceFilter]
  );

  useEffect(() => {
    const key = artistCacheKey(artistId, sourceFilter);
    const cached = useEntityCacheStore.getState().getArtist(key);
    if (cached) {
      setDetail(cached.data);
      setLoading(false);
      setError(null);
      if (!isCacheFresh(cached)) {
        void fetchArtist({ silent: true });
      }
      return;
    }
    void fetchArtist();
  }, [artistId, sourceFilter, fetchArtist]);

  useEffect(() => {
    if (refreshNonce === prevRefreshNonceRef.current) return;
    prevRefreshNonceRef.current = refreshNonce;
    void fetchArtist();
  }, [refreshNonce, fetchArtist]);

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

  const showSourceBadgesPref = useShowSourceBadges();
  const showSourceBadge =
    isGroup && !sourceFilter && availableSources.length > 1 && showSourceBadgesPref;

  const sortedTracks = useMemo(() => {
    const list = detail?.tracks ?? [];
    if (sortBy === 'default') return list;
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
    const shuffled = shuffleTracks(playableTracks);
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

  const sortLabel = sortBy === 'title' ? translate("按歌名") : sortBy === 'duration' ? translate("按时长") : translate("默认排序");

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
            { value: 'default', label: translate("默认排序") },
            { value: 'title', label: translate("按歌名 (A-Z)") },
            { value: 'duration', label: translate("按时长") },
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
      locale,
    ]
  );

  const bannerUrl = resolveMediaUrl(detail?.photo?.url || detail?.coverUrl);
  const overviewTracks = sortedTracks.slice(0, 24);
  const allAlbums = detail?.albums ?? [];
  const canOpenAllSongs =
    sortedTracks.length > 0 &&
    (sortedTracks.length > 20 || Boolean(detail?.nextCursor) || songOverflow);
  const canOpenAllAlbums = allAlbums.length > albumVisibleCount;

  // =========================================================================
  // Secondary Subview 1: All Songs (single-column full list + infinite scroll)
  // =========================================================================
  if (subView === 'songs' && detail) {
    return (
      <div className="relative flex h-full flex-col overflow-hidden bg-ft-base text-ft-primary">
        {loading && (
          <div
            role="status"
            aria-live="polite"
            className="pointer-events-none absolute right-5 top-4 z-20 inline-flex items-center gap-1.5 rounded-full border border-ft-border bg-ft-popover/90 px-3 py-1.5 text-ft-meta font-medium text-ft-primary shadow-sm backdrop-blur-md"
          >
            <Loader2 className="h-3.5 w-3.5 animate-spin text-ft-accent" />
            <span>{translate("刷新中…")}</span>
          </div>
        )}
        <div className="flex-1 overflow-y-auto px-6 py-5">
          <div className="mx-auto max-w-[960px] pb-16">
            {/* Proposal A: concise single-line merged header (reuses global TitleBar ← for back) */}
            <div className="mb-4 flex items-center justify-between gap-3">
              <div className="flex min-w-0 flex-wrap items-baseline gap-2.5">
                <h1 className="truncate font-display text-ft-page font-bold tracking-tight text-ft-primary">
                  {detail.name}
                  <span className="mx-1.5 font-normal text-ft-muted">·</span>
                  
                  {translate("全部歌曲")}
                </h1>
                <span className="shrink-0 text-ft-meta tabular-nums text-ft-muted">
                  {translate("{p0} 首", { p0: `${sortedTracks.length}${detail.nextCursor ? '+' : ''}`, count: sortedTracks.length })}
                </span>
              </div>

              <div className="flex shrink-0 items-center gap-1.5">
                <SourceFilterButton
                  sources={availableSources}
                  value={sourceFilter}
                  onChange={setSourceFilter}
                  ariaLabel={translate("按音源筛选")}
                />
                <CascadeMenu
                  items={topbarMenuItems}
                  ariaLabel={translate("歌手更多操作")}
                  align="right"
                  triggerClassName="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
                />
              </div>
            </div>

            {sortedTracks.length === 0 ? (
              <div className="py-16 text-center text-ft-body text-ft-muted">
                {sourceFilter ? translate("当前来源下暂无歌曲") : translate("暂无歌曲")}
              </div>
            ) : (
              <>
                <TrackListHeader
                  showIndex
                  activeSort={
                    sortBy === 'title' ? 'title' : sortBy === 'duration' ? 'duration' : null
                  }
                  onSortTitle={() => setSortBy((s) => (s === 'title' ? 'default' : 'title'))}
                  onSortDuration={() =>
                    setSortBy((s) => (s === 'duration' ? 'default' : 'duration'))
                  }
                />
                <div className="space-y-0.5" role="list">
                  {sortedTracks.map((track, idx) => (
                    <TrackListRow
                      key={track.id}
                      track={track}
                      layout="table"
                      index={idx}
                      showIndex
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
      <div className="relative flex h-full flex-col overflow-hidden bg-ft-base text-ft-primary">
        {loading && (
          <div
            role="status"
            aria-live="polite"
            className="pointer-events-none absolute right-5 top-4 z-20 inline-flex items-center gap-1.5 rounded-full border border-ft-border bg-ft-popover/90 px-3 py-1.5 text-ft-meta font-medium text-ft-primary shadow-sm backdrop-blur-md"
          >
            <Loader2 className="h-3.5 w-3.5 animate-spin text-ft-accent" />
            <span>{translate("刷新中…")}</span>
          </div>
        )}
        <div className="flex-1 overflow-y-auto px-7 py-5">
          <div className="w-full pb-16">
            <div className="mb-5 flex items-end justify-between gap-3">
              <div className="min-w-0">
                <p className="mb-0.5 truncate text-ft-meta text-ft-secondary">{detail.name}</p>
                <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                  
                  {translate("全部专辑")}
                </h1>
              </div>

              <div className="flex shrink-0 items-center gap-1.5">
                <SourceFilterButton
                  sources={availableSources}
                  value={sourceFilter}
                  onChange={setSourceFilter}
                  ariaLabel={translate("按音源筛选")}
                />
              </div>
            </div>

            <div className="grid grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-4">
              {detail.albums.map((album) => {
                const albumCover = resolveMediaUrl(album.coverUrl);
                const sourceBadge = showSourceBadge ? getSourceBadge(album.source) : null;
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
                        ariaLabelKey: "{p0} 专辑选项", ariaLabelParams: { p0: (album.title) },
                      });
                    }}
                    className="group relative cursor-pointer rounded-2xl p-2 text-left transition-colors hover:bg-ft-hover"
                  >
                    <div className="relative mb-2.5 aspect-square overflow-hidden rounded-xl bg-ft-elevated">
                      {albumCover ? (
                        <CoverImage
                          src={albumCover}
                          alt={album.title}
                          loading="lazy"
                          iconClassName="h-8 w-8"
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
                          ariaLabel={translate("{p0} 更多操作", { p0: (album.title) })}
                          trigger={<MoreVertical className="h-4 w-4" />}
                          triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                        />
                      </div>
                    </div>
                    <p className="truncate text-ft-body font-medium text-ft-primary">
                      {album.title}
                    </p>
                    <p className="mt-0.5 truncate text-ft-meta text-ft-secondary">
                      {[sourceBadge, album.year ? String(album.year) : album.artist]
                        .filter(Boolean)
                        .join(' · ')}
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
  // Main Overview View: Clean Full-bleed Hero (no sticky bar) + Symmetric `[⋮] [▶] [🔀]`
  // =========================================================================
  return (
    <div className="relative flex h-full flex-col overflow-hidden bg-ft-base text-ft-primary transition-colors duration-200">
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
      {/* Scrollable Body */}
      <div className="flex-1 overflow-y-auto">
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
          <div className="flex h-full w-full flex-col items-center justify-center p-8">
            <ErrorState
              title={translate("加载歌手详情失败")}
              description={describeError(error, "请稍后重试")}
              onRetry={() => void fetchArtist()}
              className="w-full max-w-md"
            />
          </div>
        ) : detail ? (
          <div className="ft-content-fade pb-16">
            {/* Full-bleed Immersive Hero Banner (top-flush, max 1680px subject + mirrored blurred edges) */}
            <section
              aria-label={translate("歌手视觉大图")}
              className="relative h-[420px] w-full select-none overflow-hidden bg-zinc-950 md:h-[500px]"
            >
              {bannerUrl ? (
                <div className="absolute inset-0 flex h-full w-full items-stretch justify-center overflow-hidden">
                  {/* Left mirrored blurred edge for ultrawide viewports */}
                  <div
                    aria-hidden="true"
                    className="relative hidden min-w-0 flex-1 overflow-hidden xl:block"
                  >
                    <CoverImage
                      src={bannerUrl}
                      alt=""
                      iconClassName="h-12 w-12"
                      className="h-full w-full -scale-x-100 scale-y-110 object-cover object-top blur-2xl brightness-75"
                    />
                  </div>
                  {/* Main crisp subject (max 1680px, object-top avoids cutting faces) */}
                  <CoverImage
                    src={bannerUrl}
                    alt={detail.name}
                    iconClassName="h-12 w-12"
                    className="h-full w-full max-w-[1680px] shrink-0 object-cover object-[50%_22%]"
                  />
                  {/* Right mirrored blurred edge */}
                  <div
                    aria-hidden="true"
                    className="relative hidden min-w-0 flex-1 overflow-hidden xl:block"
                  >
                    <CoverImage
                      src={bannerUrl}
                      alt=""
                      iconClassName="h-12 w-12"
                      className="h-full w-full -scale-x-100 scale-y-110 object-cover object-top blur-2xl brightness-75"
                    />
                  </div>
                </div>
              ) : (
                <div className="flex h-full w-full items-center justify-center bg-gradient-to-br from-zinc-800 to-zinc-950">
                  <Users className="h-20 w-20 text-zinc-500" />
                </div>
              )}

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

              {/* Centered Artist Title, Aliases & Symmetric Trio `[⋮] [▶ C-position] [🔀]` */}
              <div className="absolute inset-x-0 bottom-7 z-10 flex flex-col items-center justify-center px-6 text-center">
                <h1 className="max-w-full truncate font-display text-4xl font-black tracking-tight text-white [text-shadow:0_2px_18px_rgba(0,0,0,0.72)] md:text-5xl">
                  {detail.name}
                </h1>

                {detail.aliases && detail.aliases.length > 0 && (
                  <p className="mt-1.5 max-w-xl truncate text-ft-nav font-medium text-white/90 [text-shadow:0_1px_8px_rgba(0,0,0,0.8)]">
                    {detail.aliases.join(' / ')}
                  </p>
                )}

                {/* Symmetric Hero CTA Trio: `[⋮ 44px] [▶ 56px C-position] [🔀 44px]` */}
                <div className="mt-5 flex items-center gap-3.5">
                  <CascadeMenu
                    items={topbarMenuItems}
                    ariaLabel={translate("歌手更多操作")}
                    align="left"
                    triggerClassName="relative flex h-11 w-11 items-center justify-center rounded-full border border-white/20 bg-black/45 text-white backdrop-blur-md shadow-md transition-transform duration-150 hover:scale-105 hover:bg-black/65 active:scale-95"
                    trigger={
                      <span className="relative flex items-center justify-center">
                        <MoreVertical className="h-[18px] w-[18px]" />
                        {sourceFilter && (
                          <span
                            aria-hidden="true"
                            className="absolute -right-2.5 -top-2.5 h-1.5 w-1.5 rounded-full bg-ft-primary ring-2 ring-black/60"
                          />
                        )}
                      </span>
                    }
                  />
                  <button
                    type="button"
                    disabled={playableTracks.length === 0}
                    onClick={handlePlayAll}
                    title={translate("播放全部")}
                    aria-label={translate("播放全部")}
                    className="flex h-14 w-14 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-[0_8px_28px_rgba(0,0,0,0.3)] transition-transform duration-150 hover:scale-105 active:scale-95 disabled:cursor-not-allowed disabled:opacity-40"
                  >
                    <Play className="ml-0.5 h-6 w-6 fill-current" />
                  </button>
                  <button
                    type="button"
                    disabled={playableTracks.length === 0}
                    onClick={handleShufflePlay}
                    title={translate("随机播放")}
                    aria-label={translate("随机播放")}
                    className="flex h-11 w-11 items-center justify-center rounded-full border border-white/20 bg-black/45 text-white backdrop-blur-md shadow-md transition-transform duration-150 hover:scale-105 hover:bg-black/65 active:scale-95 disabled:cursor-not-allowed disabled:opacity-35"
                  >
                    <Shuffle className="h-[18px] w-[18px]" />
                  </button>
                </div>
              </div>
            </section>

            {/* Body Content */}
            <div className="w-full space-y-10 px-7 pt-6">
              {/* Songs Section: 4-row horizontal SongColumnShelf (max 24) + `歌曲 >` */}
              <section className="space-y-3.5">
                <SectionHeading
                  title={translate("歌曲")}
                  onViewAll={canOpenAllSongs ? () => setArtistSubView('songs') : null}
                  right={
                    loading ? (
                      <Loader2 className="h-4 w-4 animate-spin text-ft-secondary" />
                    ) : undefined
                  }
                />

                {overviewTracks.length === 0 ? (
                  <div className="py-12 text-center text-ft-body text-ft-muted">
                    {sourceFilter ? translate("当前来源下暂无歌曲") : translate("暂无歌曲")}
                  </div>
                ) : (
                  <SongColumnShelf
                    tracks={overviewTracks}
                    contextQueue={playableTracks}
                    origin={{ kind: 'artist', id: detail.id }}
                    showSourceBadge={showSourceBadge}
                    multiSelectContext={{ source: 'artist' }}
                    onOverflowChange={setSongOverflow}
                    ariaLabel={translate("歌手歌曲")}
                  />
                )}
              </section>

              {/* Albums Section: max 2 adaptive rows + `专辑 >` */}
              {allAlbums.length > 0 && (
                <section className="space-y-3.5">
                  <SectionHeading
                    title={translate("专辑")}
                    onViewAll={canOpenAllAlbums ? () => setArtistSubView('albums') : null}
                  />
                  <ResponsiveCardGrid
                    items={allAlbums}
                    minCardWidth={180}
                    gap={16}
                    maxRows={2}
                    onVisibleCountChange={setAlbumVisibleCount}
                    renderItem={(album) => {
                      const albumCover = resolveMediaUrl(album.coverUrl);
                      const sourceBadge = showSourceBadge ? getSourceBadge(album.source) : null;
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
                              ariaLabelKey: "{p0} 专辑选项", ariaLabelParams: { p0: (album.title) },
                            });
                          }}
                          className="group relative cursor-pointer rounded-2xl p-2 text-left transition-colors hover:bg-ft-hover"
                        >
                          <div className="relative mb-2.5 aspect-square overflow-hidden rounded-xl bg-ft-elevated">
                            {albumCover ? (
                              <CoverImage
                                src={albumCover}
                                alt={album.title}
                                loading="lazy"
                                iconClassName="h-8 w-8"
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
                                ariaLabel={translate("{p0} 更多操作", { p0: (album.title) })}
                                trigger={<MoreVertical className="h-4 w-4" />}
                                triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                              />
                            </div>
                          </div>
                          <p className="truncate text-ft-body font-medium text-ft-primary">
                            {album.title}
                          </p>
                          <p className="mt-0.5 truncate text-ft-meta text-ft-secondary">
                            {[sourceBadge, album.year ? String(album.year) : album.artist]
                              .filter(Boolean)
                              .join(' · ')}
                          </p>
                        </div>
                      );
                    }}
                  />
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
