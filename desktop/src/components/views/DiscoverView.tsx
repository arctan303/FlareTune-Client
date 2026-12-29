import { useEffect, useMemo, useState } from 'react';
import {
  CheckSquare,
  ChevronLeft,
  Disc,
  Loader2,
  MoreVertical,
  Play,
  User,
  X,
} from 'lucide-react';
import { isTrackPlayable, LANGUAGE_PILLS, resolveMediaUrl } from '../../lib/media';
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
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { InfiniteScrollTrigger } from '../common/InfiniteScrollTrigger';
import { SectionHeading } from '../common/SectionHeading';
import { SlidingTabs } from '../common/SlidingTabs';
import { SongColumnShelf } from '../common/SongColumnShelf';
import { SourceFilterButton } from '../common/SourceFilterButton';
import { TrackListRow } from './TrackListRow';

const DISCOVER_LANGUAGE_TABS: Array<{ id: LanguageFilter; label: string }> = LANGUAGE_PILLS.map(
  (p) => ({ id: p.value as LanguageFilter, label: p.label })
);

const SONG_SORT_OPTIONS: Array<{ value: SortOrder; label: string }> = [
  { value: 'recently_added', label: '最近添加' },
  { value: 'desc', label: '最新收录' },
  { value: 'asc', label: '最早收录' },
];

export function DiscoverView() {
  const [artistFilter, setArtistFilter] = useState('');
  const [songShelfOverflow, setSongShelfOverflow] = useState(false);

  const subView = useNavStore((s) =>
    s.route.kind === 'discover' ? s.route.subView ?? 'overview' : 'overview'
  );
  const setDiscoverSubView = useNavStore((s) => s.setDiscoverSubView);
  const canGoBack = useNavStore((s) => s.canGoBack);
  const goBack = useNavStore((s) => s.goBack);

  const sources = useLibraryStore((s) => s.sources);
  const discoverLanguage = useLibraryStore((s) => s.discoverLanguage);
  const setDiscoverLanguage = useLibraryStore((s) => s.setDiscoverLanguage);
  const source = useLibraryStore((s) => s.source);
  const setSource = useLibraryStore((s) => s.setSource);
  const sort = useLibraryStore((s) => s.sort);
  const setSort = useLibraryStore((s) => s.setSort);

  const artists = useLibraryStore((s) => s.artists);
  const artistsNextCursor = useLibraryStore((s) => s.artistsNextCursor);
  const artistsLoading = useLibraryStore((s) => s.artistsLoading);
  const artistsLoadingMore = useLibraryStore((s) => s.artistsLoadingMore);

  const albums = useLibraryStore((s) => s.albums);
  const albumsNextCursor = useLibraryStore((s) => s.albumsNextCursor);
  const albumsLoading = useLibraryStore((s) => s.albumsLoading);
  const albumsLoadingMore = useLibraryStore((s) => s.albumsLoadingMore);

  const tracks = useLibraryStore((s) => s.tracks);
  const nextCursor = useLibraryStore((s) => s.nextCursor);
  const tracksLoading = useLibraryStore((s) => s.loading);
  const tracksLoadingMore = useLibraryStore((s) => s.loadingMore);

  const fetchArtists = useLibraryStore((s) => s.fetchArtists);
  const loadMoreArtists = useLibraryStore((s) => s.loadMoreArtists);
  const fetchAlbums = useLibraryStore((s) => s.fetchAlbums);
  const loadMoreAlbums = useLibraryStore((s) => s.loadMoreAlbums);
  const fetchTracks = useLibraryStore((s) => s.fetchTracks);
  const loadMoreTracks = useLibraryStore((s) => s.loadMoreTracks);
  const setLanguage = useLibraryStore((s) => s.setLanguage);

  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const multiSelectActive = useNavStore((s) => s.multiSelectActive);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);

  const playTrack = usePlayerStore((s) => s.playTrack);
  usePlaylistStore((s) => s.pinnedItems);

  const sourceIds = useMemo(() => sources.map((s) => s.id), [sources]);
  const activeSource = source === 'all' ? null : source;
  const showSourceBadge = sources.length >= 2 && !activeSource;

  useEffect(() => {
    if (artists.length === 0 && !artistsLoading) {
      void fetchArtists({ language: discoverLanguage, source });
    }
    if (albums.length === 0 && !albumsLoading) {
      void fetchAlbums({ language: discoverLanguage, source });
    }
    if (tracks.length === 0 && !tracksLoading) {
      void fetchTracks(true);
    }
  }, [
    albums.length,
    albumsLoading,
    artists.length,
    artistsLoading,
    discoverLanguage,
    fetchAlbums,
    fetchArtists,
    fetchTracks,
    source,
    tracks.length,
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
        label: '播放全部',
        icon: <Play className="h-4 w-4" />,
        disabled: playableTracks.length === 0,
        onSelect: () => {
          if (playableTracks.length > 0) void playTrack(playableTracks[0], playableTracks);
        },
      },
      {
        id: 'multi-select',
        label: multiSelectActive ? '退出多选' : '多选',
        icon: <CheckSquare className="h-4 w-4" />,
        disabled: tracks.length === 0,
        onSelect: () =>
          multiSelectActive ? exitMultiSelect() : enterMultiSelect({ source: 'library' }),
      },
      {
        ...buildSortSubmenu(sort, SONG_SORT_OPTIONS, (v) => setSort(v as SortOrder)),
        dividerBefore: true,
      },
    ];
    if (sourceIds.length > 1) {
      items.push(buildSourceFilterSubmenu(sourceIds, activeSource, handleSourceChange));
    }
    return items;
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [playableTracks, tracks.length, multiSelectActive, sort, sourceIds, activeSource]);

  const renderLanguageBar = () => (
    <div className="flex flex-wrap items-center justify-between gap-3">
      <SlidingTabs<LanguageFilter>
        items={DISCOVER_LANGUAGE_TABS}
        value={discoverLanguage}
        onChange={handleLanguageChange}
        ariaLabel="语种筛选"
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
          ariaLabel="按音源筛选"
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
            <div>
              <button
                type="button"
                onClick={() => (canGoBack ? goBack() : setDiscoverSubView('overview'))}
                className="mb-1 inline-flex items-center gap-1 text-ft-meta text-ft-secondary transition-colors hover:text-ft-primary"
              >
                <ChevronLeft className="h-4 w-4" />
                <span>发现</span>
              </button>
              <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                全部歌曲
              </h1>
            </div>

            <div className="flex items-center gap-1.5">
              <SourceFilterButton
                sources={sourceIds}
                value={activeSource}
                onChange={handleSourceChange}
                sortValue={sort}
                sortDefaultValue="recently_added"
                sortOptions={SONG_SORT_OPTIONS}
                onSortChange={(v) => setSort(v as SortOrder)}
                ariaLabel="排序与来源筛选"
              />
              <CascadeMenu
                items={songsMoreMenuItems}
                ariaLabel="全部歌曲操作"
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
            <div className="py-16 text-center text-ft-body text-ft-muted">暂无匹配歌曲</div>
          ) : (
            <>
              <div className="divide-y divide-ft-border" role="list">
                {tracks.map((track, idx) => (
                  <TrackListRow
                    key={track.id}
                    track={track}
                    index={idx}
                    showIndex
                    contextQueue={tracks}
                    showSourceBadge={showSourceBadge}
                    multiSelectContext={{ source: 'library' }}
                  />
                ))}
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
      <div className="flex-1 overflow-y-auto px-6 py-5">
        <div className="mx-auto max-w-6xl space-y-5 pb-16">
          <div className="flex flex-wrap items-end justify-between gap-3">
            <div>
              <button
                type="button"
                onClick={() => (canGoBack ? goBack() : setDiscoverSubView('overview'))}
                className="mb-1 inline-flex items-center gap-1 text-ft-meta text-ft-secondary transition-colors hover:text-ft-primary"
              >
                <ChevronLeft className="h-4 w-4" />
                <span>发现</span>
              </button>
              <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
                全部歌手
              </h1>
            </div>

            <div className="flex h-9 w-64 items-center gap-2 rounded-full border border-ft-border bg-ft-surface px-3.5">
              <input
                type="text"
                value={artistFilter}
                onChange={(e) => setArtistFilter(e.target.value)}
                placeholder="筛选歌手…"
                aria-label="筛选歌手"
                className="min-w-0 flex-1 bg-transparent text-ft-nav text-ft-primary placeholder-ft-muted outline-none"
              />
              {artistFilter && (
                <button
                  type="button"
                  onClick={() => setArtistFilter('')}
                  aria-label="清空筛选"
                  className="text-ft-secondary hover:text-ft-primary"
                >
                  <X className="h-3.5 w-3.5" />
                </button>
              )}
            </div>
          </div>

          {renderLanguageBar()}

          {artistsLoading && artists.length === 0 ? (
            <div className="grid animate-pulse grid-cols-2 gap-4 sm:grid-cols-4 md:grid-cols-6">
              {Array.from({ length: 12 }).map((_, idx) => (
                <div key={idx} className="flex flex-col items-center gap-2 p-2">
                  <div className="aspect-square w-full max-w-[120px] rounded-full bg-ft-elevated" />
                  <div className="h-3 w-16 rounded bg-ft-elevated" />
                </div>
              ))}
            </div>
          ) : filteredArtists.length === 0 ? (
            <div className="py-16 text-center text-ft-body text-ft-muted">暂无匹配歌手</div>
          ) : (
            <>
              <div className="grid grid-cols-2 gap-4 sm:grid-cols-4 md:grid-cols-6">
                {filteredArtists.map((artist) => {
                  const cover = resolveMediaUrl(artist.coverUrl || artist.thumbnailUrl);
                  const isGroup = artist.id.startsWith('art_grp_') || artist.isGroup;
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
                          ariaLabel: `${artist.name} 歌手选项`,
                        });
                      }}
                      className="group relative flex cursor-pointer flex-col items-center gap-2 rounded-xl p-2 text-center transition-colors hover:bg-ft-hover"
                    >
                      <div
                        className="absolute right-1.5 top-1.5 z-10"
                        onClick={(e) => e.stopPropagation()}
                      >
                        <CascadeMenu
                          items={buildArtistMenuItems(artist)}
                          ariaLabel={`${artist.name} 更多操作`}
                          trigger={<MoreVertical className="h-3.5 w-3.5" />}
                          triggerClassName="flex h-6 w-6 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                        />
                      </div>
                      <div className="aspect-square w-full max-w-[120px] overflow-hidden rounded-full bg-ft-elevated">
                        {cover ? (
                          <img
                            src={cover}
                            alt={artist.name}
                            loading="lazy"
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
                    </div>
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
      <div className="flex-1 overflow-y-auto px-6 py-5">
        <div className="mx-auto max-w-6xl space-y-5 pb-16">
          <div>
            <button
              type="button"
              onClick={() => (canGoBack ? goBack() : setDiscoverSubView('overview'))}
              className="mb-1 inline-flex items-center gap-1 text-ft-meta text-ft-secondary transition-colors hover:text-ft-primary"
            >
              <ChevronLeft className="h-4 w-4" />
              <span>发现</span>
            </button>
            <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
              全部专辑
            </h1>
          </div>

          {renderLanguageBar()}

          {albumsLoading && albums.length === 0 ? (
            <div className="grid animate-pulse grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-5">
              {Array.from({ length: 10 }).map((_, idx) => (
                <div key={idx} className="space-y-2 p-2">
                  <div className="aspect-square rounded-lg bg-ft-elevated" />
                  <div className="h-3 w-24 rounded bg-ft-elevated" />
                </div>
              ))}
            </div>
          ) : albums.length === 0 ? (
            <div className="py-16 text-center text-ft-body text-ft-muted">暂无匹配专辑</div>
          ) : (
            <>
              <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-5">
                {albums.map((album) => {
                  const cover = resolveMediaUrl(album.coverUrl);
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
                      className="group relative flex cursor-pointer flex-col gap-2 rounded-xl p-2 text-left transition-colors hover:bg-ft-hover"
                    >
                      <div className="relative aspect-square w-full overflow-hidden rounded-lg bg-ft-elevated">
                        {cover ? (
                          <img
                            src={cover}
                            alt={album.title}
                            loading="lazy"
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
                            ariaLabel={`${album.title} 更多操作`}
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
                          {album.artist}
                          {album.year ? ` · ${album.year}` : ''}
                        </div>
                      </div>
                    </div>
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
  const overviewTracks = tracks.slice(0, 20);
  const overviewAlbums = albums.slice(0, 10);

  return (
    <div className="flex-1 overflow-y-auto px-6 py-6">
      <div className="ft-content-fade mx-auto max-w-6xl space-y-9 pb-12">
        <div className="space-y-4">
          <h1 className="font-display text-ft-page font-bold tracking-tight text-ft-primary">
            发现
          </h1>
          {renderLanguageBar()}
        </div>

        {/* 1. Artists Stream (single horizontal row + `歌手 >`) */}
        <section className="space-y-3.5">
          <SectionHeading
            title="歌手"
            onViewAll={artists.length > 0 ? () => setDiscoverSubView('artists') : null}
            right={
              artistsLoading ? (
                <Loader2 className="h-4 w-4 animate-spin text-ft-muted" />
              ) : undefined
            }
          />
          {artists.length === 0 && !artistsLoading ? (
            <p className="text-ft-nav text-ft-muted">暂无匹配歌手</p>
          ) : (
            <div className="no-scrollbar flex gap-4 overflow-x-auto pb-1">
              {artists.slice(0, 16).map((artist) => {
                const cover = resolveMediaUrl(artist.coverUrl || artist.thumbnailUrl);
                const isGroup = artist.id.startsWith('art_grp_') || artist.isGroup;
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
                        ariaLabel: `${artist.name} 歌手选项`,
                      });
                    }}
                    className="group relative flex w-28 shrink-0 cursor-pointer flex-col items-center gap-2 rounded-xl p-2 text-center transition-colors hover:bg-ft-hover"
                  >
                    <div
                      className="absolute right-1.5 top-1.5 z-10"
                      onClick={(e) => e.stopPropagation()}
                    >
                      <CascadeMenu
                        items={buildArtistMenuItems(artist)}
                        ariaLabel={`${artist.name} 更多操作`}
                        trigger={<MoreVertical className="h-3.5 w-3.5" />}
                        triggerClassName="flex h-6 w-6 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                      />
                    </div>
                    <div className="h-24 w-24 overflow-hidden rounded-full bg-ft-elevated">
                      {cover ? (
                        <img
                          src={cover}
                          alt={artist.name}
                          loading="lazy"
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
                  </div>
                );
              })}
            </div>
          )}
        </section>

        {/* 2. Albums Stream (max 2 rows = 10 items + `专辑 >`) */}
        <section className="space-y-3.5">
          <SectionHeading
            title="专辑"
            onViewAll={albums.length > 0 ? () => setDiscoverSubView('albums') : null}
            right={
              albumsLoading ? (
                <Loader2 className="h-4 w-4 animate-spin text-ft-muted" />
              ) : undefined
            }
          />
          {albums.length === 0 && !albumsLoading ? (
            <p className="text-ft-nav text-ft-muted">暂无匹配专辑</p>
          ) : (
            <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-5">
              {overviewAlbums.map((album) => {
                const cover = resolveMediaUrl(album.coverUrl);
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
                    className="group relative flex cursor-pointer flex-col gap-2 rounded-xl p-2 text-left transition-colors hover:bg-ft-hover"
                  >
                    <div className="relative aspect-square w-full overflow-hidden rounded-lg bg-ft-elevated">
                      {cover ? (
                        <img
                          src={cover}
                          alt={album.title}
                          loading="lazy"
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
                          ariaLabel={`${album.title} 更多操作`}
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
                        {album.artist}
                        {album.year ? ` · ${album.year}` : ''}
                      </div>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </section>

        {/* 3. Library Songs Stream: 4-row SongColumnShelf + `曲库歌曲 >` + pure-icon Play */}
        <section className="space-y-3.5">
          <SectionHeading
            title="曲库歌曲"
            onViewAll={
              tracks.length > 0 && (tracks.length > 20 || Boolean(nextCursor) || songShelfOverflow)
                ? () => setDiscoverSubView('songs')
                : tracks.length > 0
                  ? () => setDiscoverSubView('songs')
                  : null
            }
            right={
              overviewTracks.length > 0 ? (
                <button
                  type="button"
                  onClick={() => {
                    const playable = overviewTracks.filter(isTrackPlayable);
                    if (playable.length > 0) void playTrack(playable[0], playable);
                  }}
                  title="播放全部"
                  aria-label="播放全部"
                  className="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-primary transition-colors hover:bg-ft-hover"
                >
                  <Play className="h-3.5 w-3.5 translate-x-[1px] fill-current" />
                </button>
              ) : undefined
            }
          />
          {overviewTracks.length === 0 ? (
            <p className="text-ft-nav text-ft-muted">
              {tracksLoading ? '加载中…' : '暂无匹配歌曲'}
            </p>
          ) : (
            <SongColumnShelf
              tracks={overviewTracks}
              contextQueue={tracks}
              showSourceBadge={showSourceBadge}
              multiSelectContext={{ source: 'library' }}
              onOverflowChange={setSongShelfOverflow}
              ariaLabel="曲库歌曲"
            />
          )}
        </section>
      </div>
    </div>
  );
}
