import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  BarChart3,
  ChevronLeft,
  ChevronRight,
  Clock,
  Disc,
  ListMusic,
  Music,
  Play,
  RefreshCw,
  Star,
  User,
} from 'lucide-react';
import { isTrackPlayable, resolveMediaUrl } from '../../lib/media';
import {
  buildAlbumMenuItems,
  buildArtistMenuItems,
  buildTrackMenuItems,
} from '../../lib/menuBuilders';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type {
  HistoryArtistItem,
  HistoryCollectionItem,
  HistoryTrackItem,
} from '../../types/ipc';
import { openContextMenu } from '../common/ContextMenuHost';
import { SectionHeading } from '../common/SectionHeading';
import { SongColumnShelf } from '../common/SongColumnShelf';

type ContinueListeningEntry =
  | { kind: 'track'; key: string; playedAt: number; track: HistoryTrackItem }
  | { kind: 'artist'; key: string; playedAt: number; artist: HistoryArtistItem }
  | { kind: 'album'; key: string; playedAt: number; collection: HistoryCollectionItem }
  | { kind: 'playlist'; key: string; playedAt: number; collection: HistoryCollectionItem };

function parsePlayedAt(value: number | string | null | undefined): number {
  if (typeof value === 'number') return Number.isFinite(value) ? value : 0;
  if (typeof value === 'string') {
    const asNum = Number(value);
    if (Number.isFinite(asNum)) return asNum;
    const parsed = Date.parse(value);
    return Number.isFinite(parsed) ? parsed : 0;
  }
  return 0;
}

function useHorizontalScroll(depKey: number) {
  const ref = useRef<HTMLDivElement | null>(null);
  const [state, setState] = useState({ canScrollLeft: false, canScrollRight: false });

  const update = useCallback(() => {
    const el = ref.current;
    if (!el) return;
    const maxScroll = el.scrollWidth - el.clientWidth;
    setState({
      canScrollLeft: el.scrollLeft > 4,
      canScrollRight: maxScroll > 4 && el.scrollLeft < maxScroll - 4,
    });
  }, []);

  useEffect(() => {
    update();
    const el = ref.current;
    if (!el) return;
    const ro = new ResizeObserver(update);
    ro.observe(el);
    return () => ro.disconnect();
  }, [depKey, update]);

  const scrollByAmount = useCallback((delta: number) => {
    ref.current?.scrollBy({ left: delta, behavior: 'smooth' });
  }, []);

  return { ref, state, update, scrollByAmount };
}

export function HomeView() {
  const tracks = useLibraryStore((s) => s.tracks);
  const randomTracks = useLibraryStore((s) => s.randomTracks);
  const randomLoading = useLibraryStore((s) => s.randomLoading);
  const history = useLibraryStore((s) => s.history);
  const sourcesCount = useLibraryStore((s) => s.sources.length);

  const fetchTracks = useLibraryStore((s) => s.fetchTracks);
  const fetchRandomTracks = useLibraryStore((s) => s.fetchRandomTracks);
  const fetchHistory = useLibraryStore((s) => s.fetchHistory);

  const currentTrackId = usePlayerStore((s) => s.track?.id);
  const queueLength = usePlayerStore((s) => s.queue.length);
  const handleTrackClick = usePlayerStore((s) => s.handleTrackClick);
  const playTrack = usePlayerStore((s) => s.playTrack);

  const favoriteCount = usePlaylistStore((s) => s.favoriteIds.size);
  const favoritePlaylistId = usePlaylistStore((s) => s.favoritePlaylistId);
  usePlaylistStore((s) => s.playlists);

  const setPrimaryTab = useNavStore((s) => s.setPrimaryTab);
  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openPlaylist = useNavStore((s) => s.openPlaylist);
  const setQueueDrawerOpen = useNavStore((s) => s.setQueueDrawerOpen);

  useEffect(() => {
    if (tracks.length === 0) void fetchTracks(true);
    if (randomTracks.length === 0 && !randomLoading) void fetchRandomTracks(false);
    if (!history) void fetchHistory();
  }, [
    fetchHistory,
    fetchRandomTracks,
    fetchTracks,
    history,
    randomLoading,
    randomTracks.length,
    tracks.length,
  ]);

  const recentTracks = history?.tracks ?? [];
  const continueItems = useMemo<ContinueListeningEntry[]>(() => {
    const entries: ContinueListeningEntry[] = [];
    for (const t of history?.tracks ?? []) {
      entries.push({
        kind: 'track',
        key: `track:${t.id}`,
        playedAt: parsePlayedAt(t.playedAt),
        track: t,
      });
    }
    for (const a of history?.artists ?? []) {
      entries.push({
        kind: 'artist',
        key: `artist:${a.id}:${a.source ?? ''}`,
        playedAt: parsePlayedAt(a.playedAt),
        artist: a,
      });
    }
    for (const c of history?.collections ?? []) {
      entries.push({
        kind: c.kind === 'album' ? 'album' : 'playlist',
        key: `${c.kind}:${c.id}`,
        playedAt: parsePlayedAt(c.playedAt),
        collection: c,
      });
    }
    entries.sort((a, b) => b.playedAt - a.playedAt);
    return entries.slice(0, 27);
  }, [history]);

  const randomSlice = randomTracks.slice(0, 16);
  const librarySlice = tracks.slice(0, 20);
  const showSourceBadge = sourcesCount >= 2;
  const statsSummary = useMemo(() => {
    const trackCount = history?.tracks.length ?? 0;
    const artistCount = history?.artists.length ?? 0;
    if (trackCount === 0 && artistCount === 0) return '暂无收听统计';
    return `${trackCount} 首 · ${artistCount} 位歌手`;
  }, [history]);

  const continueScroll = useHorizontalScroll(continueItems.length);

  return (
    <div className="flex-1 overflow-y-auto px-6 py-6">
      <div className="mx-auto max-w-6xl space-y-9 pb-10">
        {/* 4 Quick Access Cards (Favorites / Queue / History / Listening Stats) */}
        <section className="grid grid-cols-2 gap-3.5 lg:grid-cols-4">
          <button
            type="button"
            onClick={() => {
              if (favoritePlaylistId) openPlaylist(favoritePlaylistId);
              else setPrimaryTab('library');
            }}
            className="flex items-center gap-3.5 rounded-xl border border-ft-border bg-ft-surface p-4 text-left transition-all duration-150 hover:bg-ft-elevated active:scale-[0.98]"
          >
            <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-lg bg-rose-500/15">
              <Star className="h-5 w-5 fill-rose-500 text-rose-500" />
            </div>
            <div className="min-w-0">
              <div className="truncate text-ft-body font-medium text-ft-primary">我的收藏</div>
              <div className="truncate text-ft-meta tabular-nums text-ft-secondary">
                {favoriteCount} 首曲目
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => setQueueDrawerOpen(true)}
            className="flex items-center gap-3.5 rounded-xl border border-ft-border bg-ft-surface p-4 text-left transition-all duration-150 hover:bg-ft-elevated active:scale-[0.98]"
          >
            <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-lg bg-ft-elevated text-ft-primary">
              <ListMusic className="h-5 w-5" />
            </div>
            <div className="min-w-0">
              <div className="truncate text-ft-body font-medium text-ft-primary">播放队列</div>
              <div className="truncate text-ft-meta tabular-nums text-ft-secondary">
                {queueLength} 首待播
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => setPrimaryTab('history')}
            className="flex items-center gap-3.5 rounded-xl border border-ft-border bg-ft-surface p-4 text-left transition-all duration-150 hover:bg-ft-elevated active:scale-[0.98]"
          >
            <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-lg bg-ft-elevated text-ft-primary">
              <Clock className="h-5 w-5" />
            </div>
            <div className="min-w-0">
              <div className="truncate text-ft-body font-medium text-ft-primary">收听历史</div>
              <div className="truncate text-ft-meta tabular-nums text-ft-secondary">
                {history?.tracks.length ?? 0} 条记录
              </div>
            </div>
          </button>

          <button
            type="button"
            onClick={() => setPrimaryTab('history')}
            className="flex items-center gap-3.5 rounded-xl border border-ft-border bg-ft-surface p-4 text-left transition-all duration-150 hover:bg-ft-elevated active:scale-[0.98]"
          >
            <div className="flex h-11 w-11 shrink-0 items-center justify-center rounded-lg bg-ft-elevated text-ft-primary">
              <BarChart3 className="h-5 w-5" />
            </div>
            <div className="min-w-0">
              <div className="truncate text-ft-body font-medium text-ft-primary">收听统计</div>
              <div className="truncate text-ft-meta tabular-nums text-ft-secondary">
                {statsSummary}
              </div>
            </div>
          </button>
        </section>

        {/* Continue Listening: 2-row square cover tile grid (cap 27, clean title only + 6px white dot) */}
        {continueItems.length > 0 && (
          <section className="space-y-3.5">
            <SectionHeading title="继续收听" />
            <div className="group/continue relative">
              <div
                ref={continueScroll.ref}
                onScroll={continueScroll.update}
                className="no-scrollbar overflow-x-auto scroll-smooth"
              >
                <div className="grid auto-cols-[minmax(148px,164px)] grid-flow-col grid-rows-2 gap-3">
                  {continueItems.map((entry) => {
                    if (entry.kind === 'track') {
                      const t = entry.track;
                      const playable = isTrackPlayable(t);
                      const isCurrent = currentTrackId === t.id;
                      const cover = resolveMediaUrl(t.coverUrl);
                      const title = t.displayTitle || t.title;
                      return (
                        <div
                          key={entry.key}
                          role="button"
                          tabIndex={playable ? 0 : -1}
                          aria-disabled={!playable || undefined}
                          onClick={() => {
                            if (!playable) return;
                            void handleTrackClick(t, recentTracks);
                          }}
                          onKeyDown={(e) => {
                            if (!playable) return;
                            if (e.key === 'Enter' || e.key === ' ') {
                              e.preventDefault();
                              void handleTrackClick(t, recentTracks);
                            }
                          }}
                          onContextMenu={(e) => {
                            e.preventDefault();
                            e.stopPropagation();
                            openContextMenu(
                              e.clientX,
                              e.clientY,
                              buildTrackMenuItems(t, {
                                contextQueue: recentTracks,
                                includePlayNow: true,
                              }),
                              { ariaLabel: `${title} 歌曲选项` }
                            );
                          }}
                          className={`group/tile relative aspect-square w-full overflow-hidden rounded-xl border border-ft-border bg-ft-surface text-left transition-transform duration-150 ${
                            playable
                              ? 'cursor-pointer hover:scale-[1.015] active:scale-[0.98]'
                              : 'cursor-default opacity-55'
                          }`}
                        >
                          {cover ? (
                            <img
                              src={cover}
                              alt={title}
                              loading="lazy"
                              className="h-full w-full object-cover transition-transform duration-300 group-hover/tile:scale-105"
                            />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center bg-ft-elevated text-ft-muted">
                              <Music className="h-8 w-8" />
                            </div>
                          )}

                          <div
                            aria-hidden="true"
                            className="pointer-events-none absolute inset-0"
                            style={{
                              background:
                                'linear-gradient(180deg, rgba(0,0,0,0.02) 44%, rgba(0,0,0,0.82) 100%)',
                            }}
                          />

                          {playable && (
                            <div className="pointer-events-none absolute left-2.5 top-2.5 flex h-8 w-8 items-center justify-center rounded-full bg-black/60 text-white opacity-0 backdrop-blur-md transition-opacity duration-160 group-hover/tile:opacity-100">
                              <Play className="h-3.5 w-3.5 translate-x-[1px] fill-white" />
                            </div>
                          )}

                          {/* Bottom-left concise title + 6px white dot when currently playing */}
                          <div className="absolute inset-x-0 bottom-0 p-2.5">
                            <div className="flex items-center gap-1.5">
                              {isCurrent && (
                                <span
                                  aria-hidden="true"
                                  className="h-1.5 w-1.5 shrink-0 rounded-full bg-white shadow"
                                />
                              )}
                              <span className="line-clamp-2 text-ft-nav font-semibold leading-snug text-white drop-shadow-[0_1px_2px_rgba(0,0,0,0.65)]">
                                {title}
                              </span>
                            </div>
                          </div>
                        </div>
                      );
                    }

                    const isArtist = entry.kind === 'artist';
                    const isAlbum = entry.kind === 'album';
                    const title = isArtist
                      ? entry.artist.name
                      : entry.collection.title || entry.collection.name || entry.collection.id;
                    const cover = resolveMediaUrl(
                      isArtist ? entry.artist.coverUrl : entry.collection.coverUrl
                    );

                    const handleOpenDetail = () => {
                      if (isArtist) {
                        const isGroup = entry.artist.id.startsWith('art_grp_');
                        openArtist(entry.artist.id, isGroup ? null : entry.artist.source ?? null);
                      } else if (isAlbum) {
                        openAlbum(entry.collection.id);
                      } else {
                        openPlaylist(entry.collection.id);
                      }
                    };

                    return (
                      <div
                        key={entry.key}
                        role="button"
                        tabIndex={0}
                        onClick={handleOpenDetail}
                        onKeyDown={(e) => {
                          if (e.key === 'Enter' || e.key === ' ') {
                            e.preventDefault();
                            handleOpenDetail();
                          }
                        }}
                        onContextMenu={(e) => {
                          e.preventDefault();
                          e.stopPropagation();
                          if (isArtist) {
                            const isGroup = entry.artist.id.startsWith('art_grp_');
                            openContextMenu(
                              e.clientX,
                              e.clientY,
                              buildArtistMenuItems({
                                id: entry.artist.id,
                                name: entry.artist.name,
                                source: entry.artist.source,
                                coverUrl: entry.artist.coverUrl,
                                isGroup,
                              }),
                              { ariaLabel: `${title} 歌手选项` }
                            );
                          } else if (isAlbum) {
                            openContextMenu(
                              e.clientX,
                              e.clientY,
                              buildAlbumMenuItems({
                                id: entry.collection.id,
                                title,
                                artist: entry.collection.artist,
                              }),
                              { ariaLabel: `${title} 专辑选项` }
                            );
                          } else {
                            openContextMenu(
                              e.clientX,
                              e.clientY,
                              [
                                {
                                  id: 'open-playlist',
                                  label: '查看歌单',
                                  icon: <ListMusic className="h-4 w-4" />,
                                  onSelect: () => openPlaylist(entry.collection.id),
                                },
                              ],
                              { ariaLabel: `${title} 歌单选项` }
                            );
                          }
                        }}
                        className="group/tile relative aspect-square w-full cursor-pointer overflow-hidden rounded-xl border border-ft-border bg-ft-surface text-left transition-transform duration-150 hover:scale-[1.015] active:scale-[0.98]"
                      >
                        {cover ? (
                          <img
                            src={cover}
                            alt={title}
                            loading="lazy"
                            className="h-full w-full object-cover transition-transform duration-300 group-hover/tile:scale-105"
                          />
                        ) : (
                          <div className="flex h-full w-full items-center justify-center bg-ft-elevated text-ft-muted">
                            {isArtist ? (
                              <User className="h-8 w-8" />
                            ) : isAlbum ? (
                              <Disc className="h-8 w-8" />
                            ) : (
                              <ListMusic className="h-8 w-8" />
                            )}
                          </div>
                        )}

                        <div
                          aria-hidden="true"
                          className="pointer-events-none absolute inset-0"
                          style={{
                            background:
                              'linear-gradient(180deg, rgba(0,0,0,0.02) 44%, rgba(0,0,0,0.82) 100%)',
                          }}
                        />

                        <div className="absolute inset-x-0 bottom-0 p-2.5">
                          <div className="flex items-center gap-0.5">
                            <span className="line-clamp-2 text-ft-nav font-semibold leading-snug text-white drop-shadow-[0_1px_2px_rgba(0,0,0,0.65)]">
                              {title}
                            </span>
                            <ChevronRight className="h-4 w-4 shrink-0 text-white/85 transition-transform duration-150 group-hover/tile:translate-x-0.5" />
                          </div>
                        </div>
                      </div>
                    );
                  })}
                </div>
              </div>

              {continueScroll.state.canScrollLeft && (
                <button
                  type="button"
                  onClick={() => continueScroll.scrollByAmount(-352)}
                  aria-label="向左滚动继续收听"
                  className="absolute left-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/continue:opacity-100 focus:opacity-100"
                >
                  <ChevronLeft className="h-5 w-5" />
                </button>
              )}

              {continueScroll.state.canScrollRight && (
                <button
                  type="button"
                  onClick={() => continueScroll.scrollByAmount(352)}
                  aria-label="向右滚动继续收听"
                  className="absolute right-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/continue:opacity-100 focus:opacity-100"
                >
                  <ChevronRight className="h-5 w-5" />
                </button>
              )}
            </div>
          </section>
        )}

        {/* Random Recommendations: single pure-icon RefreshCw circle button + 4-row SongColumnShelf */}
        <section className="space-y-3.5">
          <SectionHeading
            title="随机推荐"
            right={
              <button
                type="button"
                disabled={randomLoading}
                onClick={() => void fetchRandomTracks(true)}
                title={randomLoading ? '正在更新推荐…' : '换一批'}
                aria-label={randomLoading ? '正在更新推荐…' : '换一批'}
                className="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-50"
              >
                <RefreshCw className={`h-4 w-4 ${randomLoading ? 'animate-spin' : ''}`} />
              </button>
            }
          />

          {randomSlice.length === 0 ? (
            <div className="rounded-xl border border-ft-border bg-ft-surface py-10 text-center text-ft-nav text-ft-muted">
              {randomLoading ? '正在获取推荐曲目…' : '暂无推荐曲目'}
            </div>
          ) : (
            <SongColumnShelf
              tracks={randomSlice}
              contextQueue={randomTracks}
              showSourceBadge={showSourceBadge}
              ariaLabel="随机推荐"
            />
          )}
        </section>

        {/* From Your Library: `来自你的曲库 >` + pure-icon Play circle + 4-row SongColumnShelf */}
        {librarySlice.length > 0 && (
          <section className="space-y-3.5">
            <SectionHeading
              title="来自你的曲库"
              onViewAll={() => setPrimaryTab('discover')}
              right={
                <button
                  type="button"
                  onClick={() => {
                    const playable = librarySlice.filter(isTrackPlayable);
                    if (playable.length > 0) void playTrack(playable[0], playable);
                  }}
                  title="播放全部"
                  aria-label="播放曲库全部"
                  className="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-primary transition-colors hover:bg-ft-hover"
                >
                  <Play className="h-3.5 w-3.5 translate-x-[1px] fill-current" />
                </button>
              }
            />

            <SongColumnShelf
              tracks={librarySlice}
              contextQueue={librarySlice}
              showSourceBadge={showSourceBadge}
              ariaLabel="来自你的曲库"
            />
          </section>
        )}
      </div>
    </div>
  );
}
