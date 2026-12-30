import { useT } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ChevronLeft,
  ChevronRight,
  Disc,
  ListMusic,
  Music,
  RefreshCw,
  User,
} from 'lucide-react';
import {
  isTrackPlayable,
  listHasMixedSources,
  resolveMediaUrl,
  resolvePlaylistCoverUrl,
} from '../../lib/media';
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
  UnifiedTrack,
} from '../../types/ipc';
import { openContextMenu } from '../common/ContextMenuHost';
import { CoverImage } from '../common/CoverImage';
import { ErrorState } from '../common/ErrorState';
import { FavoriteCoverArt } from '../common/FavoriteCoverArt';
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

function ContinueListeningSkeleton() {
  const translate = useT();
  return (
    <div
      role="status"
      aria-label={translate("正在加载继续收听…")}
      className="no-scrollbar overflow-hidden"
    >
      <div
        aria-hidden="true"
        className="grid auto-cols-[minmax(138px,148px)] grid-flow-col grid-rows-2 gap-4"
      >
        {Array.from({ length: 12 }, (_, idx) => (
          <div
            key={idx}
            className="aspect-square w-full animate-pulse rounded-xl border border-ft-border bg-ft-elevated"
          />
        ))}
      </div>
    </div>
  );
}

function SongShelfSkeleton({ label }: { label: string }) {
  const translate = useT();
  return (
    <div role="status" aria-label={translate("正在加载{p0}…", { p0: label })} className="overflow-hidden">
      <div
        aria-hidden="true"
        className="grid auto-cols-[minmax(280px,340px)] grid-flow-col grid-rows-4 gap-x-5 gap-y-2"
      >
        {Array.from({ length: 12 }, (_, idx) => (
          <div key={idx} className="flex h-[60px] items-center gap-3 px-2 py-1.5">
            <div className="h-12 w-12 shrink-0 animate-pulse rounded-lg bg-ft-elevated" />
            <div className="min-w-0 flex-1 space-y-2">
              <div className="h-3.5 w-3/4 animate-pulse rounded bg-ft-elevated" />
              <div className="h-3 w-1/2 animate-pulse rounded bg-ft-elevated/70" />
            </div>
          </div>
        ))}
      </div>
    </div>
  );
}

export function HomeView() {
  const translate = useT();
  const tracks = useLibraryStore((s) => s.tracks);
  const tracksLoaded = useLibraryStore((s) => s.tracksLoaded);
  const randomTracks = useLibraryStore((s) => s.randomTracks);
  const randomLoaded = useLibraryStore((s) => s.randomLoaded);
  const randomLoading = useLibraryStore((s) => s.randomLoading);
  const randomError = useLibraryStore((s) => s.randomError);
  const history = useLibraryStore((s) => s.history);
  const historyLoading = useLibraryStore((s) => s.historyLoading);
  const historyError = useLibraryStore((s) => s.historyError);
  const libraryError = useLibraryStore((s) => s.error);
  const tracksLoading = useLibraryStore((s) => s.loading);
  const sourcesCount = useLibraryStore((s) => s.sources.length);

  const fetchTracks = useLibraryStore((s) => s.fetchTracks);
  const fetchRandomTracks = useLibraryStore((s) => s.fetchRandomTracks);
  const fetchHistory = useLibraryStore((s) => s.fetchHistory);

  const currentTrackId = usePlayerStore((s) => s.track?.id);
  const handleTrackClick = usePlayerStore((s) => s.handleTrackClick);

  const favoritePlaylistId = usePlaylistStore((s) => s.favoritePlaylistId);
  const playlists = usePlaylistStore((s) => s.playlists);

  const setPrimaryTab = useNavStore((s) => s.setPrimaryTab);
  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openPlaylist = useNavStore((s) => s.openPlaylist);

  useEffect(() => {
    if (!tracksLoaded && !tracksLoading && !libraryError) void fetchTracks(true);
    if (!randomLoaded && !randomLoading && !randomError) void fetchRandomTracks(false);
    if (!history && !historyLoading && !historyError) void fetchHistory();
  }, [
    fetchHistory,
    fetchRandomTracks,
    fetchTracks,
    history,
    historyError,
    historyLoading,
    libraryError,
    randomError,
    randomLoaded,
    randomLoading,
    tracksLoaded,
    tracksLoading,
  ]);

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

  const continueTracks = useMemo(
    () =>
      continueItems
        .filter(
          (entry): entry is Extract<ContinueListeningEntry, { kind: 'track' }> =>
            entry.kind === 'track'
        )
        .map((entry) => entry.track),
    [continueItems]
  );

  // "Continue listening" single-track tiles restore their recent context (A1) with the
  // exact occurrence in the playable list. Shared by tile click and menu "播放".
  const handleContinueTrackPlay = useCallback(
    (target: UnifiedTrack) => {
      if (!isTrackPlayable(target)) return;
      void handleTrackClick(target, continueTracks, undefined, { collection: true });
    },
    [continueTracks, handleTrackClick]
  );

  const randomSlice = randomTracks.slice(0, 24);
  const librarySlice = tracks.slice(0, 24);
  const showRandomSourceBadge = sourcesCount >= 2 && listHasMixedSources(randomSlice);
  const showLibrarySourceBadge = sourcesCount >= 2 && listHasMixedSources(librarySlice);

  const continueScroll = useHorizontalScroll(continueItems.length);
  const continueEdgeMask =
    continueScroll.state.canScrollLeft && continueScroll.state.canScrollRight
      ? 'linear-gradient(to right, transparent 0, black 28px, black calc(100% - 44px), transparent 100%)'
      : continueScroll.state.canScrollRight
        ? 'linear-gradient(to right, black 0, black calc(100% - 44px), transparent 100%)'
        : continueScroll.state.canScrollLeft
          ? 'linear-gradient(to right, transparent 0, black 28px, black 100%)'
          : undefined;

  return (
    <div className="flex-1 overflow-y-auto px-10 pt-7 pb-6">
      <div className="w-full space-y-12 pb-14">
        {historyError && continueItems.length === 0 && (
          <ErrorState
            inline
            title={translate("收听记录加载失败")}
            description={describeError(historyError, "请稍后重试")}
            onRetry={() => void fetchHistory()}
          />
        )}
        {/* Continue Listening: 2-row square cover tile grid (cap 27, clean title only + 6px white dot) */}
        {continueItems.length === 0 && (historyLoading || (!history && !historyError)) ? (
          <section className="space-y-4">
            <SectionHeading title={translate("继续收听")} />
            <ContinueListeningSkeleton />
          </section>
        ) : continueItems.length > 0 && (
          <section className="space-y-4">
            <SectionHeading title={translate("继续收听")} />
            <div className="group/continue relative">
              <div
                ref={continueScroll.ref}
                onScroll={continueScroll.update}
                className="no-scrollbar overflow-x-auto scroll-smooth"
                style={
                  continueEdgeMask
                    ? { maskImage: continueEdgeMask, WebkitMaskImage: continueEdgeMask }
                    : undefined
                }
              >
                <div className="grid auto-cols-[minmax(138px,148px)] grid-flow-col grid-rows-2 gap-4">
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
                            handleContinueTrackPlay(t);
                          }}
                          onKeyDown={(e) => {
                            if (!playable) return;
                            if (e.key === 'Enter' || e.key === ' ') {
                              e.preventDefault();
                              handleContinueTrackPlay(t);
                            }
                          }}
                          onContextMenu={(e) => {
                            e.preventDefault();
                            e.stopPropagation();
                            openContextMenu(
                              e.clientX,
                              e.clientY,
                              buildTrackMenuItems(t, {
                                contextQueue: continueTracks,
                                includePlayNow: true,
                                onPlayNow: (track) => handleContinueTrackPlay(track),
                              }),
                              { ariaLabelKey: "{p0} 歌曲选项", ariaLabelParams: { p0: (title) } }
                            );
                          }}
                          className={`group/tile relative aspect-square w-full overflow-hidden rounded-xl border border-ft-border bg-ft-surface text-left transition-transform duration-150 ${
                            playable
                              ? 'cursor-pointer hover:scale-[1.015] active:scale-[0.98]'
                              : 'cursor-default opacity-55'
                          }`}
                        >
                          {cover ? (
                            <CoverImage
                              src={cover}
                              alt={title}
                              loading="lazy"
                              iconClassName="h-8 w-8"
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
                    const matchedPlaylist =
                      !isArtist && !isAlbum
                        ? playlists.find((p) => p.id === entry.collection.id)
                        : undefined;
                    const isFavPlaylist =
                      !isArtist &&
                      !isAlbum &&
                      (entry.collection.id === favoritePlaylistId ||
                        matchedPlaylist?.kind === 'favorite');
                    const title = isArtist
                      ? entry.artist.name
                      : isFavPlaylist
                        ? translate("我的收藏")
                        : entry.collection.title || entry.collection.name || entry.collection.id;
                    const cover = isFavPlaylist
                      ? null
                      : isArtist
                        ? resolveMediaUrl(entry.artist.coverUrl)
                        : resolveMediaUrl(entry.collection.coverUrl) ||
                          (matchedPlaylist ? resolvePlaylistCoverUrl(matchedPlaylist) : null);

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
                              { ariaLabelKey: "{p0} 歌手选项", ariaLabelParams: { p0: (title) } }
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
                              { ariaLabelKey: "{p0} 专辑选项", ariaLabelParams: { p0: (title) } }
                            );
                          } else {
                            openContextMenu(
                              e.clientX,
                              e.clientY,
                              [
                                {
                                  id: 'open-playlist',
                                  label: translate("查看歌单"),
                                  icon: <ListMusic className="h-4 w-4" />,
                                  onSelect: () => openPlaylist(entry.collection.id),
                                },
                              ],
                              { ariaLabelKey: "{p0} 歌单选项", ariaLabelParams: { p0: (title) } }
                            );
                          }
                        }}
                        className="group/tile relative aspect-square w-full cursor-pointer overflow-hidden rounded-xl border border-ft-border bg-ft-surface text-left transition-transform duration-150 hover:scale-[1.015] active:scale-[0.98]"
                      >
                        {isFavPlaylist ? (
                          <FavoriteCoverArt iconClassName="h-12 w-12" />
                        ) : cover ? (
                          <CoverImage
                            src={cover}
                            alt={title}
                            loading="lazy"
                            iconClassName="h-8 w-8"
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
                  aria-label={translate("向左滚动继续收听")}
                  className="absolute left-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/continue:opacity-100 focus:opacity-100"
                >
                  <ChevronLeft className="h-5 w-5" />
                </button>
              )}

              {continueScroll.state.canScrollRight && (
                <button
                  type="button"
                  onClick={() => continueScroll.scrollByAmount(352)}
                  aria-label={translate("向右滚动继续收听")}
                  className="absolute right-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/continue:opacity-100 focus:opacity-100"
                >
                  <ChevronRight className="h-5 w-5" />
                </button>
              )}
            </div>
          </section>
        )}

        {/* Random Recommendations: single pure-icon RefreshCw circle button + 4-row SongColumnShelf */}
        <section className="space-y-4">
          <SectionHeading
            title={translate("随机推荐")}
            right={
              <button
                type="button"
                disabled={randomLoading}
                onClick={() => void fetchRandomTracks(true)}
                title={randomLoading ? translate("正在更新推荐…") : translate("换一批")}
                aria-label={randomLoading ? translate("正在更新推荐…") : translate("换一批")}
                className="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-50"
              >
                <RefreshCw className={`h-4 w-4 ${randomLoading ? 'animate-spin' : ''}`} />
              </button>
            }
          />

          {randomSlice.length === 0 ? (
            randomError && !randomLoading ? (
              <ErrorState
                title={translate("推荐加载失败")}
                description={describeError(randomError, "请稍后重试")}
                onRetry={() => void fetchRandomTracks(true)}
              />
            ) : randomLoading || (!randomLoaded && !randomError) ? (
              <SongShelfSkeleton label={translate("随机推荐")} />
            ) : (
              <div className="rounded-xl border border-ft-border bg-ft-surface py-10 text-center text-ft-nav text-ft-muted">
                {translate("暂无推荐曲目")}
              </div>
            )
          ) : (
            <SongColumnShelf
              tracks={randomSlice}
              contextQueue={randomTracks}
              playContext="collection"
              showSourceBadge={showRandomSourceBadge}
              ariaLabel={translate("随机推荐")}
            />
          )}
        </section>

        {/* From Your Library: `来自你的曲库 >` + 4-row SongColumnShelf */}
        {librarySlice.length === 0 && (tracksLoading || (!tracksLoaded && !libraryError)) ? (
          <section className="space-y-4">
            <SectionHeading
              title={translate("来自你的曲库")}
              onViewAll={() => setPrimaryTab('discover')}
            />
            <SongShelfSkeleton label={translate("来自你的曲库")} />
          </section>
        ) : librarySlice.length === 0 && libraryError && !tracksLoading ? (
          <section className="space-y-4">
            <SectionHeading title={translate("来自你的曲库")} />
            <ErrorState
              title={translate("曲库加载失败")}
              description={describeError(libraryError, "请稍后重试")}
              onRetry={() => void fetchTracks(true)}
            />
          </section>
        ) : librarySlice.length > 0 && (
          <section className="space-y-4">
            <SectionHeading
              title={translate("来自你的曲库")}
              onViewAll={() => setPrimaryTab('discover')}
            />

            <SongColumnShelf
              tracks={librarySlice}
              contextQueue={librarySlice}
              showSourceBadge={showLibrarySourceBadge}
              ariaLabel={translate("来自你的曲库")}
            />
          </section>
        )}
      </div>
    </div>
  );
}
