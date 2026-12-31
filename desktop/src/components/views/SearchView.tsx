import { useLocale, useT } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { GENERIC_ERROR_KEY } from '../../i18n/keys';
import { displayArtistName } from '../../core/unknownValues';
import { useEffect, useMemo, useRef, useState } from 'react';
import {
  CheckSquare,
  Clock,
  Disc,
  ListEnd,
  ListMusic,
  Loader2,
  MoreVertical,
  Play,
  Search,
  Shuffle,
  Trash2,
  User,
  X,
} from 'lucide-react';
import {
  getSourceBadge,
  isMergedArtist,
  isTrackPlayable,
  resolveMediaUrl,
  resolvePlaylistCoverUrl,
} from '../../lib/media';
import {
  buildAlbumMenuItems,
  buildArtistMenuItems,
  buildPlaylistCardMenuItems,
  buildSourceFilterSubmenu,
} from '../../lib/menuBuilders';
import { shuffleTracks } from '../../core/playbackModes';
import { useSelectableTracks } from '../../hooks/useSelectableTracks';
import { useAuthStore } from '../../stores/authStore';
import { useLibraryStore, type SourceFilter } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { CoverImage } from '../common/CoverImage';
import { EntityCard } from '../common/EntityCard';
import { ErrorState } from '../common/ErrorState';
import { FavoriteCoverArt } from '../common/FavoriteCoverArt';
import { InfiniteScrollTrigger } from '../common/InfiniteScrollTrigger';
import { ResponsiveCardGrid } from '../common/ResponsiveCardGrid';
import { SectionHeading } from '../common/SectionHeading';
import { SongColumnShelf } from '../common/SongColumnShelf';
import { SourceFilterButton } from '../common/SourceFilterButton';
import { TrackListHeader, TrackListRow } from './TrackListRow';

const MAX_RECENT_SEARCHES = 16;

function recentSearchKey(accountId: string | null | undefined): string {
  return `flaretune:desktop:recent-searches:v1:${accountId || 'default'}`;
}

function loadRecentSearches(accountId: string | null | undefined): string[] {
  try {
    const raw = localStorage.getItem(recentSearchKey(accountId));
    const parsed = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed.filter((v): v is string => typeof v === 'string') : [];
  } catch {
    return [];
  }
}

function saveRecentSearches(accountId: string | null | undefined, list: string[]): void {
  try {
    localStorage.setItem(
      recentSearchKey(accountId),
      JSON.stringify(list.slice(0, MAX_RECENT_SEARCHES))
    );
  } catch {
    // ignore storage errors
  }
}

export function SearchView() {
  const locale = useLocale();
  const translate = useT();
  const [songOverflow, setSongOverflow] = useState(false);
  const [artistVisibleCount, setArtistVisibleCount] = useState(0);
  const [albumVisibleCount, setAlbumVisibleCount] = useState(0);

  const subView = useNavStore((s) =>
    s.route.kind === 'search' ? s.route.subView ?? 'overview' : 'overview'
  );
  const setSearchSubView = useNavStore((s) => s.setSearchSubView);

  const accountId = useAuthStore((s) => s.user?.accountId ?? s.user?.username ?? null);
  const [recentQueries, setRecentQueries] = useState<string[]>(() => loadRecentSearches(accountId));

  const sources = useLibraryStore((s) => s.sources);
  const activeQuery = useLibraryStore((s) => s.activeQuery);
  const searchSource = useLibraryStore((s) => s.searchSource);
  const searchTracks = useLibraryStore((s) => s.searchTracks);
  useSelectableTracks(searchTracks);
  const searchTracksCursor = useLibraryStore((s) => s.searchTracksCursor);
  const searchArtists = useLibraryStore((s) => s.searchArtists);
  const searchArtistsCursor = useLibraryStore((s) => s.searchArtistsCursor);
  const searchAlbums = useLibraryStore((s) => s.searchAlbums);
  const searchAlbumsCursor = useLibraryStore((s) => s.searchAlbumsCursor);
  const searchLoading = useLibraryStore((s) => s.searchLoading);
  const searchLoadingMore = useLibraryStore((s) => s.searchLoadingMore);
  const searchError = useLibraryStore((s) => s.searchError);
  const searchMoreError = useLibraryStore((s) => s.searchMoreError);
  const sourceWarnings = useLibraryStore((s) => s.sourceWarnings);

  const setQuery = useLibraryStore((s) => s.setQuery);
  const setSearchSource = useLibraryStore((s) => s.setSearchSource);
  const runSearch = useLibraryStore((s) => s.runSearch);
  const retrySearchSource = useLibraryStore((s) => s.retrySearchSource);
  const loadMoreSearch = useLibraryStore((s) => s.loadMoreSearch);

  const playlists = usePlaylistStore((s) => s.playlists);
  usePlaylistStore((s) => s.pinnedItems);

  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openPlaylist = useNavStore((s) => s.openPlaylist);
  const multiSelectActive = useNavStore((s) => s.multiSelectActive);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);

  useEffect(() => {
    setRecentQueries(loadRecentSearches(accountId));
  }, [accountId]);

  const prevQueryRef = useRef(activeQuery);

  // Record submitted query into recent searches & reset subView only when query actually changes
  useEffect(() => {
    const trimmed = activeQuery.trim();
    if (prevQueryRef.current !== activeQuery) {
      prevQueryRef.current = activeQuery;
      if (subView !== 'overview') {
        setSearchSubView('overview');
      }
    }
    if (!trimmed) return;
    setRecentQueries((prev) => {
      const next = [trimmed, ...prev.filter((q) => q !== trimmed)].slice(0, MAX_RECENT_SEARCHES);
      saveRecentSearches(accountId, next);
      return next;
    });
  }, [activeQuery, accountId, subView, setSearchSubView]);

  const sourceIds = useMemo(() => sources.map((s) => s.id), [sources]);
  const activeSource = searchSource === 'all' ? null : searchSource;
  const showSourceBadgesPref = useShowSourceBadges();
  const showSourceBadge = showSourceBadgesPref && sources.length >= 2 && !activeSource;

  const matchedPlaylists = useMemo(() => {
    const q = activeQuery.trim().toLowerCase();
    if (!q) return [];
    return playlists.filter((pl) => {
      const name = (pl.kind === 'favorite' ? translate("我的收藏") : pl.name).toLowerCase();
      return name.includes(q);
    });
  // locale intentionally retriggers translated menu items
  // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [playlists, activeQuery, translate, locale]);

  const playableSearchTracks = useMemo(
    () => searchTracks.filter(isTrackPlayable),
    [searchTracks]
  );

  const handleSelectRecent = (term: string) => {
    setQuery(term);
    void runSearch(term);
  };

  const handleRemoveRecent = (term: string) => {
    setRecentQueries((prev) => {
      const next = prev.filter((q) => q !== term);
      saveRecentSearches(accountId, next);
      return next;
    });
  };

  const handleClearRecents = () => {
    setRecentQueries([]);
    saveRecentSearches(accountId, []);
  };

  const handleSourceChange = (next: string | null) => {
    setSearchSource((next ?? 'all') as SourceFilter);
  };

  const songsMoreMenuItems = useMemo<CascadeMenuItem[]>(() => {
    const player = usePlayerStore.getState();
    const list: CascadeMenuItem[] = [
      {
        id: 'play-all',
        label: translate("播放全部"),
        icon: <Play className="h-4 w-4" />,
        disabled: playableSearchTracks.length === 0,
        onSelect: () => {
          if (playableSearchTracks.length > 0) {
            void playTrack(playableSearchTracks[0], playableSearchTracks);
          }
        },
      },
      {
        id: 'shuffle-all',
        label: translate("随机播放"),
        icon: <Shuffle className="h-4 w-4" />,
        disabled: playableSearchTracks.length === 0,
        onSelect: () => {
          if (playableSearchTracks.length === 0) return;
          const shuffled = shuffleTracks(playableSearchTracks);
          void playTrack(shuffled[0], shuffled);
        },
      },
      {
        id: 'add-queue',
        label: translate("加入播放队列"),
        icon: <ListEnd className="h-4 w-4" />,
        disabled: playableSearchTracks.length === 0,
        onSelect: () => player.addToQueue(playableSearchTracks),
      },
      {
        id: 'multi-select',
        label: multiSelectActive ? translate("退出多选") : translate("多选"),
        icon: <CheckSquare className="h-4 w-4" />,
        dividerBefore: true,
        onSelect: () =>
          multiSelectActive ? exitMultiSelect() : enterMultiSelect({ source: 'search' }),
      },
    ];
    if (sourceIds.length >= 2) {
      list.push({
        ...buildSourceFilterSubmenu(sourceIds, activeSource, handleSourceChange),
        dividerBefore: true,
      });
    }
    return list;
  }, [
    playableSearchTracks,
    multiSelectActive,
    sourceIds,
    activeSource,
    playTrack,
    enterMultiSelect,
    exitMultiSelect,
    translate,
    locale,
  ]);

  const hasAnyResults =
    searchTracks.length > 0 ||
    searchArtists.length > 0 ||
    searchAlbums.length > 0 ||
    matchedPlaylists.length > 0;

  // One search resource can fail while the other two succeed; surface that per type
  // instead of silently rendering it as an empty result group.
  const renderSearchTypeError = (type: 'tracks' | 'artists' | 'albums', label: string) => {
    const err = searchMoreError[type];
    if (!err || searchLoading) return null;
    return (
      <div
        role="alert"
        className="flex items-center justify-between gap-3 rounded-xl border border-ft-border bg-ft-surface px-4 py-2.5 text-ft-nav"
      >
        <span className="min-w-0 truncate text-ft-secondary">
          {label} · {translate("结果加载失败：")}{describeError(err, GENERIC_ERROR_KEY)}
        </span>
        <button
          type="button"
          onClick={() => void runSearch(activeQuery)}
          className="shrink-0 rounded-full border border-ft-border-strong px-3 py-1 text-ft-meta text-ft-primary transition-colors hover:bg-ft-hover"
        >
          
          {translate("重试")}
        </button>
      </div>
    );
  };

  // =========================================================================
  // Pre-search State: Recent Search Terms
  // =========================================================================
  if (!activeQuery) {
    return (
      <div className="flex-1 overflow-y-auto px-7 py-6">
        <div className="w-full space-y-6">
          {recentQueries.length > 0 ? (
            <section className="space-y-3.5">
              <SectionHeading
                title={translate("最近搜索")}
                right={
                  <button
                    type="button"
                    onClick={handleClearRecents}
                    title={translate("清空最近搜索")}
                    aria-label={translate("清空最近搜索")}
                    className="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
                  >
                    <Trash2 className="h-4 w-4" />
                  </button>
                }
              />
              <div className="flex flex-wrap gap-2">
                {recentQueries.map((term) => (
                  <div
                    key={term}
                    className="group flex items-center gap-1 rounded-full border border-ft-border bg-ft-surface pl-3.5 pr-1.5 py-1.5 transition-colors hover:border-ft-border-strong hover:bg-ft-elevated"
                  >
                    <button
                      type="button"
                      onClick={() => handleSelectRecent(term)}
                      className="flex items-center gap-1.5 text-ft-nav text-ft-primary"
                    >
                      <Clock className="h-3.5 w-3.5 text-ft-muted" />
                      <span className="max-w-[200px] truncate">{term}</span>
                    </button>
                    <button
                      type="button"
                      onClick={() => handleRemoveRecent(term)}
                      aria-label={translate("删除搜索记录 {p0}", { p0: (term) })}
                      className="flex h-5 w-5 items-center justify-center rounded-full text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
                    >
                      <X className="h-3 w-3" />
                    </button>
                  </div>
                ))}
              </div>
            </section>
          ) : (
            <div className="flex h-64 flex-col items-center justify-center gap-3 text-center select-none">
              <div className="flex h-12 w-12 items-center justify-center rounded-2xl border border-ft-border bg-ft-surface text-ft-muted">
                <Search className="h-5 w-5" />
              </div>
              <p className="text-ft-body text-ft-secondary">{translate("在顶栏输入关键词开始搜索")}</p>
            </div>
          )}
        </div>
      </div>
    );
  }

  // =========================================================================
  // Secondary Subview: Full Songs / Artists / Albums
  // =========================================================================
  if (subView === 'songs') {
    return (
      <div className="flex-1 overflow-y-auto px-6 py-5">
        <div className="mx-auto max-w-[960px] space-y-5 pb-16">
          <div className="flex items-center justify-between gap-3">
            <h1 className="min-w-0 truncate font-display text-ft-page font-bold tracking-tight text-ft-primary">
              
              {translate("搜索「{p0}」", { p0: activeQuery })}
              <span className="mx-1.5 font-normal text-ft-muted">·</span>
              
              {translate("单曲")}
            </h1>

            <div className="flex shrink-0 items-center gap-1.5">
              <SourceFilterButton
                sources={sourceIds}
                value={activeSource}
                onChange={handleSourceChange}
                warnings={sourceWarnings}
                onRetrySource={(src) => void retrySearchSource(src)}
                ariaLabel={translate("按音源筛选")}
              />
              <CascadeMenu
                items={songsMoreMenuItems}
                ariaLabel={translate("搜索单曲更多操作")}
                align="right"
                triggerClassName="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              />
            </div>
          </div>

          {renderSearchTypeError('tracks', translate("歌曲"))}
          <div>
            <TrackListHeader showIndex />
            <div className="space-y-0.5" role="list">
              {searchTracks.map((track, idx) => (
                <TrackListRow
                  key={track.id}
                  track={track}
                  layout="table"
                  index={idx}
                  showIndex
                  contextQueue={searchTracks}
                  showSourceBadge={showSourceBadge}
                  alwaysShowSourceBadge={showSourceBadge}
                  multiSelectContext={{ source: 'search' }}
                />
              ))}
            </div>
          </div>

          <InfiniteScrollTrigger
            enabled={!searchLoading}
            hasMore={Boolean(searchTracksCursor)}
            loadingMore={searchLoadingMore}
            resetKey={`${activeQuery}:${searchSource}:songs`}
            onLoadMore={() => loadMoreSearch('tracks')}
          />
        </div>
      </div>
    );
  }

  if (subView === 'artists') {
    return (
      <div className="flex-1 overflow-y-auto px-7 py-5">
        <div className="w-full space-y-5 pb-16">
          <div className="flex items-center justify-between gap-3">
            <div>
              <p className="mb-0.5 truncate text-ft-meta text-ft-secondary">
                
                {translate("搜索「{p0}」", { p0: activeQuery })}
              </p>
              <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                
                {translate("歌手")}
              </h1>
            </div>

            <SourceFilterButton
              sources={sourceIds}
              value={activeSource}
              onChange={handleSourceChange}
              warnings={sourceWarnings}
              onRetrySource={(src) => void retrySearchSource(src)}
              ariaLabel={translate("按音源筛选")}
            />
          </div>

          {renderSearchTypeError('artists', translate("歌手"))}
          <div className="grid grid-cols-[repeat(auto-fill,minmax(136px,1fr))] gap-4">
            {searchArtists.map((artist) => {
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
                  coverFallback={<User className="h-7 w-7" />}
                  onClick={() =>
                    openArtist(artist.id, isGroup ? (activeSource ?? null) : artist.source)
                  }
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
            enabled={!searchLoading}
            hasMore={Boolean(searchArtistsCursor)}
            loadingMore={searchLoadingMore}
            resetKey={`${activeQuery}:${searchSource}:artists`}
            onLoadMore={() => loadMoreSearch('artists')}
          />
        </div>
      </div>
    );
  }

  if (subView === 'albums') {
    return (
      <div className="flex-1 overflow-y-auto px-7 py-5">
        <div className="w-full space-y-5 pb-16">
          <div className="flex items-center justify-between gap-3">
            <div>
              <p className="mb-0.5 truncate text-ft-meta text-ft-secondary">
                
                {translate("搜索「{p0}」", { p0: activeQuery })}
              </p>
              <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                
                {translate("专辑")}
              </h1>
            </div>

            <SourceFilterButton
              sources={sourceIds}
              value={activeSource}
              onChange={handleSourceChange}
              warnings={sourceWarnings}
              onRetrySource={(src) => void retrySearchSource(src)}
              ariaLabel={translate("按音源筛选")}
            />
          </div>

          {renderSearchTypeError('albums', translate("专辑"))}
          <div className="grid grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-4">
            {searchAlbums.map((album) => {
              const cover = resolveMediaUrl(album.coverUrl);
              const sourceBadge = showSourceBadge ? getSourceBadge(album.source) : null;
              return (
                <EntityCard
                  key={album.id}
                  title={album.title}
                  subtitle={[sourceBadge, displayArtistName(album.artist, translate("未知歌手"))].filter(Boolean).join(' · ')}
                  coverSrc={cover}
                  coverAlt={album.title}
                  coverShape="square"
                  coverFallback={<Disc className="h-8 w-8" />}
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
            enabled={!searchLoading}
            hasMore={Boolean(searchAlbumsCursor)}
            loadingMore={searchLoadingMore}
            resetKey={`${activeQuery}:${searchSource}:albums`}
            onLoadMore={() => loadMoreSearch('albums')}
          />
        </div>
      </div>
    );
  }

  // =========================================================================
  // Search Overview
  // =========================================================================
  const overviewSongs = searchTracks.slice(0, 24);

  return (
    <div className="flex-1 overflow-y-auto px-7 py-6">
      <div className="w-full space-y-8 pb-14">
        {/* Top Context Row: Query title + SourceFilterButton (amber dot for partial source warnings) */}
        <div className="flex items-center justify-between gap-3">
          <div className="flex min-w-0 items-center gap-2.5">
            <h1 className="truncate font-display text-ft-page font-bold tracking-tight text-ft-primary">
              
              {translate("搜索「{p0}」", { p0: activeQuery })}
            </h1>
            {searchLoading && hasAnyResults && (
              <Loader2 className="h-4 w-4 shrink-0 animate-spin text-ft-secondary" />
            )}
          </div>
          <SourceFilterButton
            sources={sourceIds}
            value={activeSource}
            onChange={handleSourceChange}
            warnings={sourceWarnings}
            onRetrySource={(src) => void retrySearchSource(src)}
            ariaLabel={translate("按音源筛选")}
          />
        </div>

        {renderSearchTypeError('tracks', translate("歌曲"))}
        {renderSearchTypeError('artists', translate("歌手"))}
        {renderSearchTypeError('albums', translate("专辑"))}

        {searchLoading && !hasAnyResults ? (
          <div className="animate-pulse space-y-6">
            <div className="flex gap-3">
              {Array.from({ length: 5 }).map((_, idx) => (
                <div key={idx} className="flex w-28 flex-col items-center gap-2 p-2">
                  <div className="h-20 w-20 rounded-full bg-ft-elevated" />
                  <div className="h-3 w-16 rounded bg-ft-elevated" />
                </div>
              ))}
            </div>
            <div className="space-y-1.5">
              {Array.from({ length: 6 }).map((_, idx) => (
                <div key={idx} className="flex items-center gap-3 rounded-lg px-2.5 py-2">
                  <div className="h-12 w-12 shrink-0 rounded-lg bg-ft-elevated" />
                  <div className="flex-1 space-y-2">
                    <div className="h-3.5 w-44 rounded bg-ft-elevated" />
                    <div className="h-2.5 w-28 rounded bg-ft-elevated" />
                  </div>
                </div>
              ))}
            </div>
          </div>
        ) : searchError && !hasAnyResults ? (
          <ErrorState
            title={translate("搜索失败")}
            description={describeError(searchError, "请稍后重试")}
            onRetry={() => void runSearch(activeQuery)}
            className="my-4"
          />
        ) : !hasAnyResults ? (
          <div className="flex h-56 items-center justify-center text-ft-body text-ft-muted">
            
            {translate("未找到与「{p0}」相关的结果", { p0: activeQuery })}
          </div>
        ) : (
          <div
            className={`ft-content-fade space-y-9 transition-opacity duration-150 ${
              searchLoading ? 'opacity-60' : 'opacity-100'
            }`}
          >
            {/* 1. Artists */}
            {searchArtists.length > 0 && (
              <section className="space-y-3.5">
                <SectionHeading
                  title={translate("歌手")}
                  onViewAll={
                    searchArtists.length > artistVisibleCount || Boolean(searchArtistsCursor)
                      ? () => setSearchSubView('artists')
                      : null
                  }
                />
                <ResponsiveCardGrid
                  items={searchArtists}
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
                        onClick={() =>
                          openArtist(artist.id, isGroup ? (activeSource ?? null) : artist.source)
                        }
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' || e.key === ' ') {
                            e.preventDefault();
                            openArtist(artist.id, isGroup ? (activeSource ?? null) : artist.source);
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
                        <div className="aspect-square w-full max-w-[120px] overflow-hidden rounded-full bg-ft-elevated">
                          {cover ? (
                            <CoverImage
                              src={cover}
                              alt={artist.name}
                              iconClassName="h-7 w-7"
                              className="h-full w-full object-cover"
                            />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center text-ft-muted">
                              <User className="h-7 w-7" />
                            </div>
                          )}
                        </div>
                        <span className="w-full truncate text-ft-nav font-medium text-ft-primary">
                          {artist.name}
                        </span>
                        {sourceBadge && (
                          <span className="truncate text-ft-meta text-ft-muted">
                            {sourceBadge}
                          </span>
                        )}
                      </div>
                    );
                  }}
                />
              </section>
            )}

            {/* 2. Matched Personal Playlists */}
            {matchedPlaylists.length > 0 && (
              <section className="space-y-3.5">
                <SectionHeading title={translate("歌单")} />
                <ResponsiveCardGrid
                  items={matchedPlaylists}
                  minCardWidth={180}
                  gap={16}
                  maxRows={1}
                  renderItem={(pl) => {
                    const isFav = pl.kind === 'favorite';
                    const name = isFav ? translate("我的收藏") : pl.name;
                    const cover = resolvePlaylistCoverUrl(pl);
                    const menu = buildPlaylistCardMenuItems(pl);
                    return (
                      <div
                        key={pl.id}
                        role="button"
                        tabIndex={0}
                        onClick={() => openPlaylist(pl.id)}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' || e.key === ' ') {
                            e.preventDefault();
                            openPlaylist(pl.id);
                          }
                        }}
                        onContextMenu={(e) => {
                          e.preventDefault();
                          e.stopPropagation();
                          openContextMenu(e.clientX, e.clientY, menu, {
                            ariaLabelKey: "{p0} 歌单选项", ariaLabelParams: { p0: (name) },
                          });
                        }}
                        className="group relative flex cursor-pointer flex-col gap-2 rounded-xl p-2 text-left transition-colors hover:bg-ft-hover"
                      >
                        <div className="relative aspect-square w-full overflow-hidden rounded-lg border border-ft-border bg-ft-elevated">
                          {isFav ? (
                            <FavoriteCoverArt iconClassName="h-12 w-12" />
                          ) : cover ? (
                            <CoverImage
                              src={cover}
                              alt={name}
                              iconClassName="h-8 w-8"
                              className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
                            />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center text-ft-muted">
                              <ListMusic className="h-8 w-8" />
                            </div>
                          )}
                          <div
                            className="absolute right-2 top-2 opacity-0 transition-opacity group-hover:opacity-100 group-focus-within:opacity-100"
                            onClick={(e) => e.stopPropagation()}
                          >
                            <CascadeMenu
                              items={menu}
                              ariaLabel={translate("{p0} 更多操作", { p0: (name) })}
                              trigger={<MoreVertical className="h-4 w-4" />}
                              triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 backdrop-blur hover:bg-black/85 hover:text-white"
                            />
                          </div>
                        </div>
                        <div className="min-w-0">
                          <div className="truncate text-ft-nav font-medium text-ft-primary">
                            {name}
                          </div>
                          <div className="truncate text-ft-meta tabular-nums text-ft-secondary">
                            {translate("{p0} 首", { p0: pl.songCount, count: pl.songCount })}
                          </div>
                        </div>
                      </div>
                    );
                  }}
                />
              </section>
            )}

            {/* 3. Songs (4-row SongColumnShelf + `单曲 >` + pure-icon multi-select & play all) */}
            {overviewSongs.length > 0 && (
              <section className="space-y-3.5">
                <SectionHeading
                  title={translate("单曲")}
                  onViewAll={
                    searchTracks.length > 20 || Boolean(searchTracksCursor) || songOverflow
                      ? () => setSearchSubView('songs')
                      : () => setSearchSubView('songs')
                  }
                  right={
                    <>
                      <button
                        type="button"
                        onClick={() =>
                          multiSelectActive
                            ? exitMultiSelect()
                            : enterMultiSelect({ source: 'search' })
                        }
                        title={multiSelectActive ? translate("退出多选") : translate("多选")}
                        aria-label={multiSelectActive ? translate("退出多选") : translate("多选")}
                        className={`flex h-[34px] w-[34px] items-center justify-center rounded-full border transition-colors ${
                          multiSelectActive
                            ? 'border-ft-accent bg-ft-accent text-ft-accent-fg'
                            : 'border-ft-border bg-ft-surface text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                        }`}
                      >
                        <CheckSquare className="h-4 w-4" />
                      </button>
                      <button
                        type="button"
                        disabled={playableSearchTracks.length === 0}
                        onClick={() => {
                          if (playableSearchTracks.length > 0) {
                            void playTrack(playableSearchTracks[0], playableSearchTracks);
                          }
                        }}
                        title={translate("播放全部")}
                        aria-label={translate("播放全部")}
                        className="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-40"
                      >
                        <Play className="h-3.5 w-3.5 translate-x-[1px] fill-current" />
                      </button>
                    </>
                  }
                />
                <SongColumnShelf
                  tracks={overviewSongs}
                  contextQueue={searchTracks}
                  showSourceBadge={showSourceBadge}
                  alwaysShowSourceBadge={showSourceBadge}
                  multiSelectContext={{ source: 'search' }}
                  onOverflowChange={setSongOverflow}
                  ariaLabel={translate("搜索单曲")}
                />
              </section>
            )}

            {/* 4. Albums (max 2 adaptive rows + `专辑 >`) */}
            {searchAlbums.length > 0 && (
              <section className="space-y-3.5">
                <SectionHeading
                  title={translate("专辑")}
                  onViewAll={
                    searchAlbums.length > albumVisibleCount || Boolean(searchAlbumsCursor)
                      ? () => setSearchSubView('albums')
                      : null
                  }
                />
                <ResponsiveCardGrid
                  items={searchAlbums}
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
                              iconClassName="h-8 w-8"
                              className="h-full w-full object-cover"
                            />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center text-ft-muted">
                              <Disc className="h-8 w-8" />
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
                          <div className="truncate text-ft-meta text-ft-secondary">
                            {[sourceBadge, displayArtistName(album.artist, translate("未知歌手"))].filter(Boolean).join(' · ')}
                          </div>
                        </div>
                      </div>
                    );
                  }}
                />
              </section>
            )}
          </div>
        )}
      </div>
    </div>
  );
}
