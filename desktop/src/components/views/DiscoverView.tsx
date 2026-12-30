import { t as translate, useLocale, type MessageKey } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { displayArtistName } from '../../core/unknownValues';
import { useEffect, useMemo, useState } from 'react';
import { CheckSquare, Disc, Loader2, MoreVertical, Play, User, X } from 'lucide-react';
import {
  getSourceBadge,
  isMergedArtist,
  isTrackPlayable,
  LANGUAGE_PILLS,
  resolveMediaUrl,
} from '../../lib/media';
import {
  buildAlbumMenuItems,
  buildArtistMenuItems,
  buildSortSubmenu,
  buildSourceFilterSubmenu,
} from '../../lib/menuBuilders';
import {
  useLibraryStore,
  type LanguageFilter,
  type SortOrder,
  type SourceFilter,
} from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { useSelectableTracks } from '../../hooks/useSelectableTracks';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { CoverImage } from '../common/CoverImage';
import { EntityCard } from '../common/EntityCard';
import { ErrorState } from '../common/ErrorState';
import { InfiniteScrollTrigger } from '../common/InfiniteScrollTrigger';
import { ResponsiveCardGrid } from '../common/ResponsiveCardGrid';
import { SectionHeading } from '../common/SectionHeading';
import { SlidingTabs } from '../common/SlidingTabs';
import { SongColumnShelf } from '../common/SongColumnShelf';
import { SourceFilterButton } from '../common/SourceFilterButton';
import { TrackListHeader, TrackListRow } from './TrackListRow';

const DISCOVER_LANGUAGE_TABS: Array<{ id: LanguageFilter; label: string }> = LANGUAGE_PILLS.map(
  (p) => ({ id: p.value as LanguageFilter, label: p.label })
);

const SONG_SORT_OPTIONS: Array<{ value: SortOrder; label: MessageKey }> = [
  { value: 'recently_added', label: "最近添加" },
  { value: 'desc', label: "最新收录" },
  { value: 'asc', label: "最早收录" },
];

export function DiscoverView() {
  const locale = useLocale();
  // Recompute translated tab labels when the UI language changes.
  const languageTabs = useMemo(
    () => DISCOVER_LANGUAGE_TABS.map((tab) => ({ ...tab, label: translate(tab.label as MessageKey) })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [locale]
  );
  const sortOptions = useMemo(
    () => SONG_SORT_OPTIONS.map((opt) => ({ ...opt, label: translate(opt.label) })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [locale]
  );
  const savedArtistFilter = useNavStore.getState().viewStates.discover?.artistFilter ?? '';
  const saveViewState = useNavStore((s) => s.saveViewState);
  const [artistFilter, setArtistFilter] = useState(savedArtistFilter);
  const [songShelfOverflow, setSongShelfOverflow] = useState(false);
  const [artistVisibleCount, setArtistVisibleCount] = useState(0);
  const [albumVisibleCount, setAlbumVisibleCount] = useState(0);

  useEffect(() => {
    saveViewState('discover', { artistFilter });
  }, [artistFilter, saveViewState]);

  const subView = useNavStore((s) =>
    s.route.kind === 'discover' ? (s.route.subView ?? 'overview') : 'overview'
  );
  const setDiscoverSubView = useNavStore((s) => s.setDiscoverSubView);

  const sources = useLibraryStore((s) => s.sources);
  const discoverLanguage = useLibraryStore((s) => s.discoverLanguage);
  const setDiscoverLanguage = useLibraryStore((s) => s.setDiscoverLanguage);
  const source = useLibraryStore((s) => s.source);
  const setSource = useLibraryStore((s) => s.setSource);
  const sort = useLibraryStore((s) => s.sort);
  const setSort = useLibraryStore((s) => s.setSort);

  const artists = useLibraryStore((s) => s.artists);
  const artistsLoaded = useLibraryStore((s) => s.artistsLoaded);
  const artistsError = useLibraryStore((s) => s.artistsError);
  const artistsNextCursor = useLibraryStore((s) => s.artistsNextCursor);
  const artistsLoading = useLibraryStore((s) => s.artistsLoading);
  const artistsLoadingMore = useLibraryStore((s) => s.artistsLoadingMore);

  const albums = useLibraryStore((s) => s.albums);
  const albumsLoaded = useLibraryStore((s) => s.albumsLoaded);
  const albumsError = useLibraryStore((s) => s.albumsError);
  const albumsNextCursor = useLibraryStore((s) => s.albumsNextCursor);
  const albumsLoading = useLibraryStore((s) => s.albumsLoading);
  const albumsLoadingMore = useLibraryStore((s) => s.albumsLoadingMore);

  const tracks = useLibraryStore((s) => s.tracks);
  const tracksLoaded = useLibraryStore((s) => s.tracksLoaded);
  const nextCursor = useLibraryStore((s) => s.nextCursor);
  const tracksLoading = useLibraryStore((s) => s.loading);
  const tracksLoadingMore = useLibraryStore((s) => s.loadingMore);
  const tracksError = useLibraryStore((s) => s.error);

  const fetchArtists = useLibraryStore((s) => s.fetchArtists);
  const loadMoreArtists = useLibraryStore((s) => s.loadMoreArtists);
  const fetchAlbums = useLibraryStore((s) => s.fetchAlbums);
  const loadMoreAlbums = useLibraryStore((s) => s.loadMoreAlbums);
  const fetchTracks = useLibraryStore((s) => s.fetchTracks);
  const loadMoreTracks = useLibraryStore((s) => s.loadMoreTracks);
  const setLanguage = useLibraryStore((s) => s.setLanguage);
  useSelectableTracks(tracks);

  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const multiSelectActive = useNavStore((s) => s.multiSelectActive);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);
  usePlaylistStore((s) => s.pinnedItems);

  const sourceIds = useMemo(() => sources.map((s) => s.id), [sources]);
  const activeSource = source === 'all' ? null : source;
  const showSourceBadgesPref = useShowSourceBadges();
  const showSourceBadge = sources.length >= 2 && !activeSource && showSourceBadgesPref;

  useEffect(() => {
    if (!artistsLoaded && !artistsLoading) {
      void fetchArtists({ language: discoverLanguage, source });
    }
    if (!albumsLoaded && !albumsLoading) {
      void fetchAlbums({ language: discoverLanguage, source });
    }
    if (!tracksLoaded && !tracksLoading) {
      void fetchTracks(true);
    }
  }, [
    albumsLoaded,
    albumsLoading,
    artistsLoaded,
    artistsLoading,
    discoverLanguage,
    fetchAlbums,
    fetchArtists,
    fetchTracks,
    source,
    tracksLoaded,
    tracksLoading,
  ]);

  const handleLanguageChange = (nextLang: LanguageFilter) => {
    setDiscoverLanguage(nextLang);
    setLanguage(nextLang);
  };

  const handleSourceChange = (nextSource: string | null) => {
    const normalized: SourceFilter = nextSource ?? 'all';
    setSource(normalized);
    void Promise.all([
      fetchArtists({ language: discoverLanguage, source: normalized }),
      fetchAlbums({ language: discoverLanguage, source: normalized }),
    ]);
  };

  const filteredArtists = useMemo(() => {
    const q = artistFilter.trim().toLowerCase();
    if (!q) return artists;
    return artists.filter((a) => a.name.toLowerCase().includes(q));
  }, [artists, artistFilter]);

  const playableTracks = useMemo(() => tracks.filter(isTrackPlayable), [tracks]);

  const songsMoreMenuItems = useMemo<CascadeMenuItem[]>(() => {
    const items: CascadeMenuItem[] = [
      {
        id: 'play-all',
        label: translate("播放全部"),
        icon: <Play className="h-4 w-4" />,
        disabled: playableTracks.length === 0,
        onSelect: () => {
          if (playableTracks.length > 0) void playTrack(playableTracks[0], playableTracks);
        },
      },
      {
        id: 'multi-select',
        label: multiSelectActive ? translate("退出多选") : translate("多选"),
        icon: <CheckSquare className="h-4 w-4" />,
        disabled: tracks.length === 0,
        onSelect: () =>
          multiSelectActive ? exitMultiSelect() : enterMultiSelect({ source: 'library' }),
      },
      {
        ...buildSortSubmenu(sort, sortOptions, (v) => setSort(v as SortOrder)),
        dividerBefore: true,
      },
    ];
    if (sourceIds.length > 1) {
      items.push(buildSourceFilterSubmenu(sourceIds, activeSource, handleSourceChange));
    }
    return items;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [playableTracks, tracks.length, multiSelectActive, sort, sourceIds, activeSource, locale]);

  const renderLanguageBar = () => (
    <div className="flex flex-wrap items-center justify-between gap-3">
      <SlidingTabs<LanguageFilter>
        items={languageTabs}
        value={discoverLanguage}
        onChange={handleLanguageChange}
        ariaLabel={translate("语种筛选")}
        className="inline-flex flex-wrap items-center gap-1.5"
        indicatorClassName="rounded-full bg-ft-accent"
        tabClassName="rounded-full px-3.5 py-1 text-ft-meta font-medium"
        activeTabClassName="text-ft-accent-fg"
        inactiveTabClassName="bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
      />
      {subView !== 'songs' && (
        <SourceFilterButton
          sources={sourceIds}
          value={activeSource}
          onChange={handleSourceChange}
          ariaLabel={translate("按音源筛选")}
        />
      )}
    </div>
  );

  // =========================================================================
  // Subview 1: All Songs (single-column full list + infinite scroll)
  // =========================================================================
  if (subView === 'songs') {
    return (
      <div className="flex-1 overflow-y-auto px-6 py-5">
        <div className="mx-auto max-w-[960px] space-y-5 pb-16">
          <div className="flex items-center justify-between gap-3">
            <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
              
              {translate("发现")}
              <span className="mx-1.5 font-normal text-ft-muted">·</span>
              
              {translate("全部歌曲")}
            </h1>

            <div className="flex items-center gap-1.5">
              <SourceFilterButton
                sources={sourceIds}
                value={activeSource}
                onChange={handleSourceChange}
                sortValue={sort}
                sortDefaultValue="recently_added"
                sortOptions={sortOptions}
                onSortChange={(v) => setSort(v as SortOrder)}
                ariaLabel={translate("排序与来源筛选")}
              />
              <CascadeMenu
                items={songsMoreMenuItems}
                ariaLabel={translate("全部歌曲操作")}
                align="right"
                triggerClassName="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              />
            </div>
          </div>

          {renderLanguageBar()}

          {tracksLoading && tracks.length === 0 ? (
            <div className="animate-pulse space-y-2 py-2">
              {Array.from({ length: 10 }).map((_, idx) => (
                <div key={idx} className="h-14 rounded-xl bg-ft-elevated" />
              ))}
            </div>
          ) : tracks.length === 0 ? (
            tracksError ? (
              <ErrorState
                title={translate("歌曲加载失败")}
                description={describeError(tracksError, "请稍后重试")}
                onRetry={() => void fetchTracks(true)}
              />
            ) : (
              <div className="py-16 text-center text-ft-body text-ft-muted">{translate("暂无匹配歌曲")}</div>
            )
          ) : (
            <>
              {tracksError && !tracksLoading && (
                <ErrorState
                  inline
                  title={translate("歌曲加载失败")}
                  description={describeError(tracksError, "请稍后重试")}
                  onRetry={() => void fetchTracks(true)}
                  className="mb-3"
                />
              )}
              <div>
                <TrackListHeader showIndex />
                <div className="space-y-0.5" role="list">
                  {tracks.map((track, idx) => (
                    <TrackListRow
                      key={track.id}
                      track={track}
                      layout="table"
                      index={idx}
                      showIndex
                      contextQueue={tracks}
                      showSourceBadge={showSourceBadge}
                      multiSelectContext={{ source: 'library' }}
                    />
                  ))}
                </div>
              </div>
              <InfiniteScrollTrigger
                enabled={!tracksLoading}
                hasMore={Boolean(nextCursor)}
                loadingMore={tracksLoadingMore}
                resetKey={`${discoverLanguage}:${source}:${sort}:songs`}
                onLoadMore={() => loadMoreTracks()}
              />
            </>
          )}
        </div>
      </div>
    );
  }

  // =========================================================================
  // Subview 2: All Artists (with inline name search + infinite scroll)
  // =========================================================================
  if (subView === 'artists') {
    return (
      <div className="flex-1 overflow-y-auto px-7 py-5">
        <div className="w-full space-y-5 pb-16">
          <div className="flex flex-wrap items-end justify-between gap-3">
            <div>
              <p className="mb-0.5 text-ft-meta text-ft-secondary">{translate("发现")}</p>
              <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                
                {translate("全部歌手")}
              </h1>
            </div>

            <div className="flex h-9 w-64 items-center gap-2 rounded-full border border-ft-border bg-ft-surface px-3.5">
              <input
                type="text"
                value={artistFilter}
                onChange={(e) => setArtistFilter(e.target.value)}
                placeholder={translate("筛选歌手…")}
                aria-label={translate("筛选歌手")}
                className="min-w-0 flex-1 bg-transparent text-ft-nav text-ft-primary placeholder-ft-muted outline-none"
              />
              {artistFilter && (
                <button
                  type="button"
                  onClick={() => setArtistFilter('')}
                  aria-label={translate("清空筛选")}
                  className="text-ft-secondary hover:text-ft-primary"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              )}
            </div>
          </div>

          {renderLanguageBar()}

          {artistsLoading && artists.length === 0 ? (
            <div className="grid animate-pulse grid-cols-[repeat(auto-fill,minmax(136px,1fr))] gap-4">
              {Array.from({ length: 12 }).map((_, idx) => (
                <div key={idx} className="flex flex-col items-center gap-2 p-2">
                  <div className="aspect-square w-full max-w-[120px] rounded-full bg-ft-elevated" />
                  <div className="h-3 w-16 rounded bg-ft-elevated" />
                </div>
              ))}
            </div>
          ) : artistsError && !artistsLoading && filteredArtists.length === 0 ? (
            <ErrorState
              title={translate("歌手加载失败")}
              description={artistsError.message || translate("请稍后重试")}
              onRetry={() => void fetchArtists({ language: discoverLanguage, source })}
            />
          ) : filteredArtists.length === 0 ? (
            <div className="py-16 text-center text-ft-body text-ft-muted">{translate("暂无匹配歌手")}</div>
          ) : (
            <>
              {artistsError && !artistsLoading && (
                <ErrorState
                  inline
                  title={translate("歌手加载失败")}
                  description={describeError(artistsError, "请稍后重试")}
                  onRetry={() => void fetchArtists({ language: discoverLanguage, source })}
                  className="mb-3"
                />
              )}
              <div className="grid grid-cols-[repeat(auto-fill,minmax(136px,1fr))] gap-4">
                {filteredArtists.map((artist) => {
                  const cover = resolveMediaUrl(artist.coverUrl || artist.thumbnailUrl);
                  const isGroup = isMergedArtist(artist);
                  const sourceBadge =
                    !isGroup && showSourceBadge
                      ? getSourceBadge(artist.source || artist.sources?.[0])
                      : null;
                  return (
                    <EntityCard
                      key={artist.id}
                      title={artist.name}
                      subtitle={sourceBadge ?? undefined}
                      coverSrc={cover}
                      coverAlt={artist.name}
                      coverShape="circle"
                      centered
                      coverFallback={<User className="h-8 w-8" />}
                      onClick={() => openArtist(artist.id, isGroup ? null : artist.source)}
                      onContextMenu={(e) => {
                        e.preventDefault();
                        e.stopPropagation();
                        openContextMenu(e.clientX, e.clientY, buildArtistMenuItems(artist), {
                          ariaLabelKey: "{p0} 歌手选项", ariaLabelParams: { p0: (artist.name) },
                        });
                      }}
                      menu={
                        <CascadeMenu
                          items={buildArtistMenuItems(artist)}
                          ariaLabel={translate("{p0} 更多操作", { p0: (artist.name) })}
                          trigger={<MoreVertical className="h-3.5 w-3.5" />}
                          triggerClassName="flex h-6 w-6 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                        />
                      }
                    />
                  );
                })}
              </div>
              <InfiniteScrollTrigger
                enabled={!artistsLoading && !artistFilter.trim()}
                hasMore={Boolean(artistsNextCursor)}
                loadingMore={artistsLoadingMore}
                resetKey={`${discoverLanguage}:${source}:artists`}
                onLoadMore={() => loadMoreArtists({ language: discoverLanguage, source })}
              />
            </>
          )}
        </div>
      </div>
    );
  }

  // =========================================================================
  // Subview 3: All Albums (full grid + infinite scroll)
  // =========================================================================
  if (subView === 'albums') {
    return (
      <div className="flex-1 overflow-y-auto px-7 py-5">
        <div className="w-full space-y-5 pb-16">
          <div>
            <p className="mb-0.5 text-ft-meta text-ft-secondary">{translate("发现")}</p>
            <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
              
              {translate("全部专辑")}
            </h1>
          </div>

          {renderLanguageBar()}

          {albumsLoading && albums.length === 0 ? (
            <div className="grid animate-pulse grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-4">
              {Array.from({ length: 10 }).map((_, idx) => (
                <div key={idx} className="space-y-2 p-2">
                  <div className="aspect-square rounded-lg bg-ft-elevated" />
                  <div className="h-3 w-24 rounded bg-ft-elevated" />
                </div>
              ))}
            </div>
          ) : albumsError && !albumsLoading && albums.length === 0 ? (
            <ErrorState
              title={translate("专辑加载失败")}
              description={albumsError.message || translate("请稍后重试")}
              onRetry={() => void fetchAlbums({ language: discoverLanguage, source })}
            />
          ) : albums.length === 0 ? (
            <div className="py-16 text-center text-ft-body text-ft-muted">{translate("暂无匹配专辑")}</div>
          ) : (
            <>
              {albumsError && !albumsLoading && (
                <ErrorState
                  inline
                  title={translate("专辑加载失败")}
                  description={describeError(albumsError, "请稍后重试")}
                  onRetry={() => void fetchAlbums({ language: discoverLanguage, source })}
                  className="mb-3"
                />
              )}
              <div className="grid grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-4">
                {albums.map((album) => {
                  const cover = resolveMediaUrl(album.coverUrl);
                  const sourceBadge = showSourceBadge ? getSourceBadge(album.source) : null;
                  return (
                    <EntityCard
                      key={album.id}
                      title={album.title}
                      subtitle={[
                        sourceBadge,
                        displayArtistName(album.artist, translate("未知歌手")),
                        album.year ? String(album.year) : null,
                      ]
                        .filter(Boolean)
                        .join(' · ')}
                      coverSrc={cover}
                      coverAlt={album.title}
                      coverShape="square"
                      coverFallback={<Disc className="h-10 w-10" />}
                      onClick={() => openAlbum(album.id)}
                      onContextMenu={(e) => {
                        e.preventDefault();
                        e.stopPropagation();
                        openContextMenu(e.clientX, e.clientY, buildAlbumMenuItems(album), {
                          ariaLabelKey: "{p0} 专辑选项", ariaLabelParams: { p0: (album.title) },
                        });
                      }}
                      menuClassName="right-2 top-2"
                      menu={
                        <CascadeMenu
                          items={buildAlbumMenuItems(album)}
                          ariaLabel={translate("{p0} 更多操作", { p0: (album.title) })}
                          trigger={<MoreVertical className="h-4 w-4" />}
                          triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                        />
                      }
                    />
                  );
                })}
              </div>
              <InfiniteScrollTrigger
                enabled={!albumsLoading}
                hasMore={Boolean(albumsNextCursor)}
                loadingMore={albumsLoadingMore}
                resetKey={`${discoverLanguage}:${source}:albums`}
                onLoadMore={() => loadMoreAlbums({ language: discoverLanguage, source })}
              />
            </>
          )}
        </div>
      </div>
    );
  }

  // =========================================================================
  // Overview: Scrolls together (Heading + 7 Language Pills + Source Filter)
  // =========================================================================
  const overviewTracks = tracks.slice(0, 24);

  return (
    <div className="flex-1 overflow-y-auto px-10 pt-7 pb-6">
      <div className="ft-content-fade w-full space-y-12 pb-14">
        <div className="space-y-4">
          <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
            
            {translate("发现")}
          </h1>
          {renderLanguageBar()}
        </div>

        {/* 1. Artists Stream (single adaptive row + `歌手 >`) */}
        <section className="space-y-4">
          <SectionHeading
            title={translate("歌手")}
            onViewAll={
              artists.length > artistVisibleCount || Boolean(artistsNextCursor)
                ? () => setDiscoverSubView('artists')
                : null
            }
            right={
              artistsLoading ? (
                <Loader2 className="h-4 w-4 animate-spin text-ft-muted" />
              ) : undefined
            }
          />
          {artistsError && artists.length === 0 && !artistsLoading ? (
            <ErrorState
              inline
              title={translate("歌手加载失败")}
              description={artistsError.message || translate("请稍后重试")}
              onRetry={() => void fetchArtists({ language: discoverLanguage, source })}
            />
          ) : artists.length === 0 && !artistsLoading ? (
            <p className="text-ft-nav text-ft-muted">{translate("暂无匹配歌手")}</p>
          ) : (
            <>
              {artistsError && !artistsLoading && (
                <ErrorState
                  inline
                  title={translate("歌手加载失败")}
                  description={describeError(artistsError, "请稍后重试")}
                  onRetry={() => void fetchArtists({ language: discoverLanguage, source })}
                />
              )}
              <ResponsiveCardGrid
                items={artists}
                minCardWidth={136}
                gap={16}
                maxRows={1}
                onVisibleCountChange={setArtistVisibleCount}
                renderItem={(artist) => {
                  const cover = resolveMediaUrl(artist.coverUrl || artist.thumbnailUrl);
                  const isGroup = isMergedArtist(artist);
                  const sourceBadge =
                    !isGroup && showSourceBadge
                      ? getSourceBadge(artist.source || artist.sources?.[0])
                      : null;
                  return (
                    <div
                      key={artist.id}
                      role="button"
                      tabIndex={0}
                      onClick={() => openArtist(artist.id, isGroup ? null : artist.source)}
                      onKeyDown={(e) => {
                        if (e.key === 'Enter' || e.key === ' ') {
                          e.preventDefault();
                          openArtist(artist.id, isGroup ? null : artist.source);
                        }
                      }}
                      onContextMenu={(e) => {
                        e.preventDefault();
                        e.stopPropagation();
                        openContextMenu(e.clientX, e.clientY, buildArtistMenuItems(artist), {
                          ariaLabelKey: "{p0} 歌手选项", ariaLabelParams: { p0: (artist.name) },
                        });
                      }}
                      className="group relative flex w-full cursor-pointer flex-col items-center gap-2 rounded-xl p-2 text-center transition-colors hover:bg-ft-hover"
                    >
                      <div
                        className="absolute right-1.5 top-1.5 z-10"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <CascadeMenu
                          items={buildArtistMenuItems(artist)}
                          ariaLabel={translate("{p0} 更多操作", { p0: (artist.name) })}
                          trigger={<MoreVertical className="h-3.5 w-3.5" />}
                          triggerClassName="flex h-6 w-6 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                        />
                      </div>
                      <div className="aspect-square w-full max-w-[128px] overflow-hidden rounded-full bg-ft-elevated">
                        {cover ? (
                          <CoverImage
                            src={cover}
                            alt={artist.name}
                            loading="lazy"
                            iconClassName="h-8 w-8"
                            className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
                          />
                        ) : (
                          <div className="flex h-full w-full items-center justify-center text-ft-muted">
                            <User className="h-8 w-8" />
                          </div>
                        )}
                      </div>
                      <span className="w-full truncate text-ft-nav font-medium text-ft-primary">
                        {artist.name}
                      </span>
                      {sourceBadge && (
                        <span className="truncate text-ft-meta text-ft-muted">{sourceBadge}</span>
                      )}
                    </div>
                  );
                }}
              />
            </>
          )}
        </section>

        {/* 2. Albums Stream (max 2 adaptive rows + `专辑 >`) */}
        <section className="space-y-4">
          <SectionHeading
            title={translate("专辑")}
            onViewAll={
              albums.length > albumVisibleCount || Boolean(albumsNextCursor)
                ? () => setDiscoverSubView('albums')
                : null
            }
            right={
              albumsLoading ? <Loader2 className="h-4 w-4 animate-spin text-ft-muted" /> : undefined
            }
          />
          {albumsError && albums.length === 0 && !albumsLoading ? (
            <ErrorState
              inline
              title={translate("专辑加载失败")}
              description={albumsError.message || translate("请稍后重试")}
              onRetry={() => void fetchAlbums({ language: discoverLanguage, source })}
            />
          ) : albums.length === 0 && !albumsLoading ? (
            <p className="text-ft-nav text-ft-muted">{translate("暂无匹配专辑")}</p>
          ) : (
            <>
              {albumsError && !albumsLoading && (
                <ErrorState
                  inline
                  title={translate("专辑加载失败")}
                  description={describeError(albumsError, "请稍后重试")}
                  onRetry={() => void fetchAlbums({ language: discoverLanguage, source })}
                />
              )}
              <ResponsiveCardGrid
                items={albums}
                minCardWidth={180}
                gap={16}
                maxRows={2}
                onVisibleCountChange={setAlbumVisibleCount}
                renderItem={(album) => {
                  const cover = resolveMediaUrl(album.coverUrl);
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
                      className="group relative flex cursor-pointer flex-col gap-2 rounded-xl p-2 text-left transition-colors hover:bg-ft-hover"
                    >
                      <div className="relative aspect-square w-full overflow-hidden rounded-lg bg-ft-elevated">
                        {cover ? (
                          <CoverImage
                            src={cover}
                            alt={album.title}
                            loading="lazy"
                            iconClassName="h-10 w-10"
                            className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
                          />
                        ) : (
                          <div className="flex h-full w-full items-center justify-center text-ft-muted">
                            <Disc className="h-10 w-10" />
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
                      <div className="min-w-0">
                        <div className="truncate text-ft-nav font-medium text-ft-primary">
                          {album.title}
                        </div>
                        <div className="mt-0.5 truncate text-ft-meta text-ft-secondary">
                          {[
                            sourceBadge,
                            displayArtistName(album.artist, translate("未知歌手")),
                            album.year ? String(album.year) : null,
                          ]
                            .filter(Boolean)
                            .join(' · ')}
                        </div>
                      </div>
                    </div>
                  );
                }}
              />
            </>
          )}
        </section>

        {/* 3. Library Songs Stream: 4-row SongColumnShelf + `曲库歌曲 >` + pure-icon Play */}
        <section className="space-y-4">
          <SectionHeading
            title={translate("曲库歌曲")}
            onViewAll={
              tracks.length > 0 && (tracks.length > 20 || Boolean(nextCursor) || songShelfOverflow)
                ? () => setDiscoverSubView('songs')
                : tracks.length > 0
                  ? () => setDiscoverSubView('songs')
                  : null
            }
          />
          {overviewTracks.length === 0 ? (
            tracksError && !tracksLoading ? (
              <ErrorState
                inline
                title={translate("曲库歌曲加载失败")}
                description={describeError(tracksError, "请稍后重试")}
                onRetry={() => void fetchTracks(true)}
              />
            ) : (
              <p className="text-ft-nav text-ft-muted">
                {tracksLoading ? translate("加载中…") : translate("暂无匹配歌曲")}
              </p>
            )
          ) : (
            <>
              {tracksError && !tracksLoading && (
                <ErrorState
                  inline
                  title={translate("曲库歌曲加载失败")}
                  description={describeError(tracksError, "请稍后重试")}
                  onRetry={() => void fetchTracks(true)}
                />
              )}
              <SongColumnShelf
                tracks={overviewTracks}
                contextQueue={tracks}
                showSourceBadge={showSourceBadge}
                multiSelectContext={{ source: 'library' }}
                onOverflowChange={setSongShelfOverflow}
                ariaLabel={translate("曲库歌曲")}
              />
            </>
          )}
        </section>
      </div>
    </div>
  );
}
