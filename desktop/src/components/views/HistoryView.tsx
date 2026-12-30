import { formatList } from '../../i18n';
import { formatDateTime, t as translate, useLocale, type MessageKey } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { PLAY_STATS_ERROR_KEY } from '../../i18n/keys';
import { useEffect, useMemo, useState } from 'react';
import {
  CheckSquare,
  Clock,
  Disc,
  ListMusic,
  Loader2,
  MoreVertical,
  Play,
  RotateCcw,
  Trash2,
  User,
} from 'lucide-react';
import {
  getSourceBadge,
  isMergedArtist,
  isTrackPlayable,
  listHasMixedSources,
  resolveMediaUrl,
  resolvePlaylistCoverUrl,
} from '../../lib/media';
import { buildAlbumMenuItems, buildArtistMenuItems } from '../../lib/menuBuilders';
import {
  resolveQueueSnapshotRestore,
  type LocalQueueSnapshot,
} from '../../lib/queueSnapshot';
import { useAuthStore } from '../../stores/authStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { useSelectableTracks } from '../../hooks/useSelectableTracks';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import type { HistoryCollectionItem } from '../../types/ipc';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { CoverImage } from '../common/CoverImage';
import { ErrorState } from '../common/ErrorState';
import { FavoriteCoverArt } from '../common/FavoriteCoverArt';
import { ConfirmDialog } from '../common/Modal';
import { SlidingTabs } from '../common/SlidingTabs';
import { SplitCollectionLayout } from '../common/SplitCollectionLayout';
import { TrackListHeader, TrackListRow } from './TrackListRow';

type HistoryTab = 'songs' | 'artists' | 'collections' | 'queues';
type HistorySortMode = 'recent' | 'frequent';

interface FrequentArtistItem {
  key: string;
  id?: string | null;
  name: string;
  source?: string | null;
  coverUrl?: string | null;
  playCount: number;
}

const HISTORY_TABS: Array<{ id: HistoryTab; label: MessageKey }> = [
  { id: 'songs', label: "歌曲" },
  { id: 'artists', label: "歌手" },
  { id: 'collections', label: "专辑·歌单" },
  { id: 'queues', label: "历史队列" },
];

const FREQUENT_TABS = HISTORY_TABS.slice(0, 2);

const SORT_MODE_TABS: Array<{ id: HistorySortMode; label: MessageKey }> = [
  { id: 'recent', label: "最近" },
  { id: 'frequent', label: "常听" },
];

function pastQueuesKey(accountId: string | null | undefined): string {
  return `flaretune:desktop:past-queues:v1:${accountId || 'default'}`;
}

function loadPastQueues(accountId: string | null | undefined): LocalQueueSnapshot[] {
  try {
    const raw = localStorage.getItem(pastQueuesKey(accountId));
    const parsed = raw ? JSON.parse(raw) : [];
    return Array.isArray(parsed) ? parsed : [];
  } catch {
    return [];
  }
}

function savePastQueues(accountId: string | null | undefined, items: LocalQueueSnapshot[]): void {
  try {
    localStorage.setItem(pastQueuesKey(accountId), JSON.stringify(items.slice(0, 12)));
  } catch {
    // ignore
  }
}

export function HistoryView() {
  const locale = useLocale();
  const [activeTab, setActiveTab] = useState<HistoryTab>('songs');
  const [sortMode, setSortMode] = useState<HistorySortMode>('recent');
  const [confirmClearOpen, setConfirmClearOpen] = useState(false);
  const [clearing, setClearing] = useState(false);

  const accountId = useAuthStore((s) => s.user?.accountId ?? s.user?.username ?? null);
  const [pastQueues, setPastQueues] = useState<LocalQueueSnapshot[]>(() =>
    loadPastQueues(accountId)
  );

  const history = useLibraryStore((s) => s.history);
  const historyLoading = useLibraryStore((s) => s.historyLoading);
  const historyError = useLibraryStore((s) => s.historyError);
  const playStats = useLibraryStore((s) => s.playStats);
  const playStatsLoading = useLibraryStore((s) => s.playStatsLoading);
  const playStatsError = useLibraryStore((s) => s.playStatsError);
  const sourcesCount = useLibraryStore((s) => s.sources.length);
  const fetchHistory = useLibraryStore((s) => s.fetchHistory);
  const fetchPlayStats = useLibraryStore((s) => s.fetchPlayStats);
  const clearHistory = useLibraryStore((s) => s.clearHistory);

  const currentQueue = usePlayerStore((s) => s.queue);
  const currentQueueIndex = usePlayerStore((s) => s.queueIndex);
  const currentTrack = usePlayerStore((s) => s.track);
  const playTrack = usePlayerStore((s) => s.playTrack);
  const favoritePlaylistId = usePlaylistStore((s) => s.favoritePlaylistId);
  const playlists = usePlaylistStore((s) => s.playlists);
  usePlaylistStore((s) => s.pinnedItems);

  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openPlaylist = useNavStore((s) => s.openPlaylist);
  const refreshNonce = useNavStore((s) => s.refreshNonce);
  const multiSelectActive = useNavStore((s) => s.multiSelectActive);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);

  useEffect(() => {
    void fetchHistory();
    void fetchPlayStats(50);
  }, [fetchHistory, fetchPlayStats, refreshNonce]);

  useEffect(() => {
    setPastQueues(loadPastQueues(accountId));
  }, [accountId]);

  useEffect(() => {
    if (activeTab !== 'songs' && multiSelectActive) {
      exitMultiSelect();
    }
  }, [activeTab, multiSelectActive, exitMultiSelect]);

  // Snapshot current non-empty queue into local history if distinct from latest snapshot
  useEffect(() => {
    if (currentQueue.length === 0) return;
    const signature = currentQueue.slice(0, 8).map((t) => t.id).join(',');
    setPastQueues((prev) => {
      const latestSig = prev[0]?.tracks.slice(0, 8).map((t) => t.id).join(',');
      if (signature === latestSig) return prev;
      const next: LocalQueueSnapshot[] = [
        {
          id: `q_${Date.now()}`,
          savedAt: Date.now(),
          tracks: currentQueue.slice(0, 100),
          currentTrackId: currentTrack?.id ?? null,
          currentQueueIndex,
        },
        ...prev,
      ].slice(0, 12);
      savePastQueues(accountId, next);
      return next;
    });
  }, [currentQueue, currentQueueIndex, currentTrack?.id, accountId]);

  const tracks = history?.tracks ?? [];
  const artists = history?.artists ?? [];
  const collections = history?.collections ?? [];
  const frequentTracks = playStats?.tracks ?? [];
  const frequentArtists = useMemo<FrequentArtistItem[]>(() => {
    const map = new Map<string, FrequentArtistItem>();
    for (const track of frequentTracks) {
      const count = Number(track.playCount) || 0;
      if (count <= 0) continue;
      const refs =
        Array.isArray(track.artists) && track.artists.length > 0
          ? track.artists.map((ref) => ({
              id: ref.id || null,
              name: (ref.name || '').trim(),
              source: ref.id?.startsWith('art_grp_') ? null : ref.source || track.source || null,
            }))
          : (track.artist || '').trim()
            ? [
                {
                  id: track.artistId || null,
                  name: (track.artist || '').trim(),
                  source: track.artistId?.startsWith('art_grp_') ? null : track.source || null,
                },
              ]
            : [];
      const seenInTrack = new Set<string>();
      for (const ref of refs) {
        if (!ref.name) continue;
        const key = ref.id ? `id:${ref.id}` : `name:${ref.source ?? ''}:${ref.name}`;
        if (seenInTrack.has(key)) continue;
        seenInTrack.add(key);
        const existing = map.get(key);
        if (existing) {
          existing.playCount += count;
          if (!existing.coverUrl && track.coverUrl) {
            existing.coverUrl = track.coverUrl;
          }
        } else {
          map.set(key, {
            key,
            id: ref.id,
            name: ref.name,
            source: ref.source,
            coverUrl: track.coverUrl,
            playCount: count,
          });
        }
      }
    }
    return Array.from(map.values())
      .sort((a, b) => b.playCount - a.playCount)
      .slice(0, 30);
  }, [frequentTracks]);

  const isFrequent = sortMode === 'frequent';
  // Recompute translated tab labels when the UI language changes.
  const visibleTabs = useMemo(
    () =>
      (isFrequent ? FREQUENT_TABS : HISTORY_TABS).map((tab) => ({
        ...tab,
        label: translate(tab.label),
      })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [isFrequent, locale]
  );
  const sortModeTabs = useMemo(
    () => SORT_MODE_TABS.map((tab) => ({ ...tab, label: translate(tab.label) })),
    // eslint-disable-next-line react-hooks/exhaustive-deps
    [locale]
  );

  const handleSortModeChange = (next: HistorySortMode) => {
    setSortMode(next);
    if (next === 'frequent' && activeTab !== 'songs' && activeTab !== 'artists') {
      setActiveTab('songs');
    }
  };

  const activeSongList = isFrequent ? frequentTracks : tracks;
  const playableTracks = useMemo(
    () => activeSongList.filter(isTrackPlayable),
    [activeSongList]
  );
  useSelectableTracks(activeTab === 'songs' ? activeSongList : []);
  const showSourceBadgesPref = useShowSourceBadges();
  const showSourceBadge =
    showSourceBadgesPref && sourcesCount >= 2 && listHasMixedSources(activeSongList);

  const currentTabCount =
    activeTab === 'songs'
      ? activeSongList.length
      : activeTab === 'artists'
        ? (isFrequent ? frequentArtists.length : artists.length)
        : activeTab === 'collections'
          ? collections.length
          : pastQueues.length;

  const resolveCollectionDisplay = (item: HistoryCollectionItem) => {
    const matchedPlaylist =
      item.kind === 'playlist' ? playlists.find((p) => p.id === item.id) : undefined;
    const isFavPlaylist =
      item.kind === 'playlist' &&
      (item.id === favoritePlaylistId || matchedPlaylist?.kind === 'favorite');
    const label = isFavPlaylist ? translate("我的收藏") : item.title || item.name || item.id;
    const cover = isFavPlaylist
      ? null
      : resolveMediaUrl(item.coverUrl) ||
        (matchedPlaylist ? resolvePlaylistCoverUrl(matchedPlaylist) : null);
    return { isFavPlaylist, label, cover };
  };

  const leadCollection =
    activeTab === 'collections' && collections[0]
      ? resolveCollectionDisplay(collections[0])
      : null;

  const leadCover =
    activeTab === 'collections'
      ? leadCollection?.cover ?? null
      : resolveMediaUrl(
          activeTab === 'artists'
            ? (isFrequent ? frequentArtists[0]?.coverUrl : artists[0]?.coverUrl)
            : activeTab === 'queues'
              ? pastQueues[0]?.tracks[0]?.coverUrl
              : activeSongList[0]?.coverUrl
        );

  const handleConfirmClear = async () => {
    if (clearing) return;
    setClearing(true);
    try {
      if (activeTab === 'queues') {
        setPastQueues([]);
        savePastQueues(accountId, []);
      } else if (activeTab === 'songs') {
        await clearHistory('track');
      } else if (activeTab === 'artists') {
        await clearHistory('artist');
      } else {
        await clearHistory('collection');
      }
      setConfirmClearOpen(false);
    } finally {
      setClearing(false);
    }
  };

  const handleRemovePastQueue = (id: string) => {
    setPastQueues((prev) => {
      const next = prev.filter((q) => q.id !== id);
      savePastQueues(accountId, next);
      return next;
    });
  };

  const handleRestoreQueue = (snap: LocalQueueSnapshot) => {
    const plan = resolveQueueSnapshotRestore(snap);
    if (!plan) return;
    void playTrack(plan.target, plan.playable, { startIndex: plan.startIndex });
  };

  const topbarMenuItems = useMemo<CascadeMenuItem[]>(() => {
    const items: CascadeMenuItem[] = [];
    if (activeTab === 'songs') {
      items.push(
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
          disabled: activeSongList.length === 0,
          onSelect: () =>
            multiSelectActive ? exitMultiSelect() : enterMultiSelect({ source: 'history' }),
        }
      );
    }
    if (!isFrequent) {
      items.push({
        id: 'clear-history',
        label:
          activeTab === 'queues'
            ? translate("清空历史队列")
            : activeTab === 'artists'
              ? translate("清空歌手历史")
              : activeTab === 'collections'
                ? translate("清空合集历史")
                : translate("清空歌曲历史"),
        icon: <Trash2 className="h-4 w-4" />,
        danger: true,
        disabled: currentTabCount === 0,
        dividerBefore: items.length > 0,
        onSelect: () => setConfirmClearOpen(true),
      });
    }
    return items;
    // locale intentionally retriggers translated menu items
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [
    activeTab,
    isFrequent,
    playableTracks,
    activeSongList.length,
    multiSelectActive,
    currentTabCount,
    playTrack,
    enterMultiSelect,
    exitMultiSelect,
    locale,
  ]);

  return (
    <div className="flex h-full min-h-0 flex-1 flex-col overflow-hidden bg-ft-base text-ft-primary">
      <SplitCollectionLayout
        cover={
          leadCollection?.isFavPlaylist ? (
            <FavoriteCoverArt iconClassName="h-16 w-16" />
          ) : leadCover ? (
            <CoverImage
              src={leadCover}
              alt={translate("最近播放")}
              iconClassName="h-16 w-16"
              className="h-full w-full object-cover"
            />
          ) : (
            <div className="flex h-full w-full items-center justify-center text-ft-muted">
              <Clock className="h-16 w-16" />
            </div>
          )
        }
        title={translate("最近播放")}
        meta={
          isFrequent && playStats?.totalPlays
            ? translate("共 {p0} 项 · 累计 {p1} 次播放", { p0: (currentTabCount), p1: (playStats.totalPlays) })
            : translate("共 {p0} 项", { p0: (currentTabCount) })
        }
        onPlay={
          activeTab === 'songs' && playableTracks.length > 0
            ? () => void playTrack(playableTracks[0], playableTracks)
            : undefined
        }
        moreMenuItems={topbarMenuItems}
        moreMenuAriaLabel={translate("收听历史更多操作")}
      >
        <div className="space-y-5">
          {/* Tab Bar + persistent Recent / Frequent toggle */}
          <div className="flex flex-wrap items-center justify-between gap-3">
            <SlidingTabs<HistoryTab>
              items={visibleTabs}
              value={activeTab}
              onChange={setActiveTab}
              ariaLabel={translate("播放历史分类")}
              className="inline-flex flex-wrap items-center gap-1.5"
              indicatorClassName="rounded-full bg-ft-accent"
              tabClassName="rounded-full px-3.5 py-1 text-ft-meta font-medium"
              activeTabClassName="text-ft-accent-fg"
              inactiveTabClassName="bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
            />
            <SlidingTabs<HistorySortMode>
              items={sortModeTabs}
              value={sortMode}
              onChange={handleSortModeChange}
              ariaLabel={translate("收听排序方式")}
              className="inline-flex items-center rounded-full border border-ft-border bg-ft-input p-0.5"
              indicatorClassName="rounded-full bg-ft-surface shadow-sm"
              tabClassName="rounded-full px-3 py-0.5 text-ft-meta font-medium"
              activeTabClassName="text-ft-primary"
              inactiveTabClassName="text-ft-secondary hover:text-ft-primary"
            />
          </div>

          {historyError && activeTab !== 'queues' && (
            <ErrorState
              inline
              title={translate("历史记录加载失败")}
              description={describeError(historyError, "请稍后重试")}
              onRetry={() => void fetchHistory()}
            />
          )}

              {((isFrequent ? playStatsLoading && !playStats : historyLoading && !history) &&
                activeTab !== 'queues') ? (
                <div className="flex h-56 items-center justify-center">
                  <Loader2 className="h-5 w-5 animate-spin text-ft-muted" />
                </div>
              ) : activeTab === 'songs' ? (
                isFrequent ? (
                  frequentTracks.length === 0 ? (
                    playStatsError ? (
                      <ErrorState
                        title={translate("常听榜加载失败")}
                        description={describeError(playStatsError, PLAY_STATS_ERROR_KEY)}
                        onRetry={() => void fetchPlayStats(50)}
                      />
                    ) : (
                      <div className="py-16 text-center text-ft-body text-ft-muted">
                        
                        {translate("暂无常听歌曲记录")}
                      </div>
                    )
                  ) : (
                    <>
                      <TrackListHeader showIndex extraColumnLabel={translate("播放次数")} />
                      <div className="space-y-0.5" role="list">
                        {frequentTracks.map((track, idx) => (
                          <TrackListRow
                            key={track.id}
                            track={track}
                            layout="table"
                            index={idx}
                            showIndex
                            showExtraColumn
                            contextQueue={frequentTracks}
                            showSourceBadge={showSourceBadge}
                            multiSelectContext={{ source: 'history' }}
                            rightExtra={
                              <span className="shrink-0 tabular-nums text-ft-meta text-ft-muted">
                                {translate("{p0} 次", { p0: track.playCount, count: track.playCount })}
                              </span>
                            }
                          />
                        ))}
                      </div>
                    </>
                  )
                ) : tracks.length === 0 ? (
                  <div className="py-16 text-center text-ft-body text-ft-muted">
                    
                    {translate("暂无歌曲播放历史")}
                  </div>
                ) : (
                  <>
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
                          multiSelectContext={{ source: 'history' }}
                          onRemove={(t) => void clearHistory('track', [t.id])}
                          removeLabel={translate("从播放历史移除")}
                        />
                      ))}
                    </div>
                  </>
                )
              ) : activeTab === 'artists' ? (
                isFrequent ? (
                  frequentArtists.length === 0 ? (
                    playStatsError ? (
                      <ErrorState
                        title={translate("常听歌手加载失败")}
                        description={describeError(playStatsError, PLAY_STATS_ERROR_KEY)}
                        onRetry={() => void fetchPlayStats(50)}
                      />
                    ) : (
                      <div className="py-16 text-center text-ft-body text-ft-muted">
                        
                        {translate("暂无常听歌手记录")}
                      </div>
                    )
                  ) : (
                    <div className="grid grid-cols-[repeat(auto-fill,minmax(136px,1fr))] gap-4">
                      {frequentArtists.map((artist) => {
                        const cover = resolveMediaUrl(artist.coverUrl);
                        const isGroup = Boolean(artist.id?.startsWith('art_grp_'));
                        const canOpen = Boolean(artist.id);
                        const menu = artist.id
                          ? buildArtistMenuItems({
                              id: artist.id,
                              name: artist.name,
                              source: artist.source ?? undefined,
                              coverUrl: artist.coverUrl,
                              isGroup,
                            })
                          : [];
                        return (
                          <div
                            key={artist.key}
                            role={canOpen ? 'button' : undefined}
                            tabIndex={canOpen ? 0 : undefined}
                            onClick={() => {
                              if (artist.id) {
                                openArtist(artist.id, isGroup ? null : artist.source ?? null);
                              }
                            }}
                            onKeyDown={(e) => {
                              if (artist.id && (e.key === 'Enter' || e.key === ' ')) {
                                e.preventDefault();
                                openArtist(artist.id, isGroup ? null : artist.source ?? null);
                              }
                            }}
                            onContextMenu={(e) => {
                              if (menu.length === 0) return;
                              e.preventDefault();
                              e.stopPropagation();
                              openContextMenu(e.clientX, e.clientY, menu, {
                                ariaLabelKey: "{p0} 歌手选项", ariaLabelParams: { p0: (artist.name) },
                              });
                            }}
                            className={`group relative flex flex-col items-center gap-2 rounded-xl p-2 text-center transition-colors hover:bg-ft-hover ${
                              canOpen ? 'cursor-pointer' : ''
                            }`}
                          >
                            {menu.length > 0 && (
                              <div
                                className="absolute right-2 top-2 z-10"
                                onClick={(e) => e.stopPropagation()}
                              >
                                <CascadeMenu
                                  items={menu}
                                  ariaLabel={translate("{p0} 更多操作", { p0: (artist.name) })}
                                  trigger={<MoreVertical className="h-3.5 w-3.5" />}
                                  triggerClassName="flex h-6 w-6 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                                />
                              </div>
                            )}
                            <div className="h-24 w-24 overflow-hidden rounded-full bg-ft-elevated">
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
                            <span className="w-full truncate text-ft-meta tabular-nums text-ft-muted">
                              {[
                                showSourceBadgesPref &&
                                sourcesCount >= 2 &&
                                !isMergedArtist(artist)
                                  ? getSourceBadge(artist.source)
                                  : null,
                                translate("{p0} 次播放", { p0: (artist.playCount) }),
                              ]
                                .filter(Boolean)
                                .join(' · ')}
                            </span>
                          </div>
                        );
                      })}
                    </div>
                  )
                ) : artists.length === 0 ? (
                  <div className="py-16 text-center text-ft-body text-ft-muted">
                    
                    {translate("暂无歌手收听记录")}
                  </div>
                ) : (
                  <div className="grid grid-cols-[repeat(auto-fill,minmax(136px,1fr))] gap-4">
                    {artists.map((artist) => {
                      const cover = resolveMediaUrl(artist.coverUrl);
                      const isGroup = isMergedArtist(artist);
                      const sourceBadge =
                        showSourceBadgesPref && sourcesCount >= 2 && !isGroup
                          ? getSourceBadge(artist.source)
                          : null;
                      const menu = buildArtistMenuItems({
                        id: artist.id,
                        name: artist.name,
                        source: artist.source,
                        coverUrl: artist.coverUrl,
                        isGroup,
                      });
                      return (
                        <div
                          key={`${artist.id}_${artist.source ?? ''}`}
                          role="button"
                          tabIndex={0}
                          onClick={() => openArtist(artist.id, isGroup ? null : artist.source ?? null)}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter' || e.key === ' ') {
                              e.preventDefault();
                              openArtist(artist.id, isGroup ? null : artist.source ?? null);
                            }
                          }}
                          onContextMenu={(e) => {
                            e.preventDefault();
                            e.stopPropagation();
                            openContextMenu(e.clientX, e.clientY, menu, {
                              ariaLabelKey: "{p0} 歌手选项", ariaLabelParams: { p0: (artist.name) },
                            });
                          }}
                          className="group relative flex cursor-pointer flex-col items-center gap-2 rounded-xl p-2 text-center transition-colors hover:bg-ft-hover"
                        >
                          <div
                            className="absolute right-2 top-2 z-10"
                            onClick={(e) => e.stopPropagation()}
                          >
                            <CascadeMenu
                              items={menu}
                              ariaLabel={translate("{p0} 更多操作", { p0: (artist.name) })}
                              trigger={<MoreVertical className="h-3.5 w-3.5" />}
                              triggerClassName="flex h-6 w-6 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                            />
                          </div>
                          <div className="h-24 w-24 overflow-hidden rounded-full bg-ft-elevated">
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
                            <span className="w-full truncate text-ft-meta text-ft-muted">
                              {sourceBadge}
                            </span>
                          )}
                        </div>
                      );
                    })}
                  </div>
                )
              ) : activeTab === 'collections' ? (
                collections.length === 0 ? (
                  <div className="py-16 text-center text-ft-body text-ft-muted">
                    
                    {translate("暂无专辑或歌单收听记录")}
                  </div>
                ) : (
                  <div className="grid grid-cols-[repeat(auto-fill,minmax(180px,1fr))] gap-4">
                    {collections.map((item) => {
                      const { isFavPlaylist, label, cover } = resolveCollectionDisplay(item);
                      const menu =
                        item.kind === 'album'
                          ? buildAlbumMenuItems({
                              id: item.id,
                              title: label,
                              artist: item.artist,
                            })
                          : [
                              {
                                id: 'open-pl',
                                label: translate("查看歌单"),
                                icon: <ListMusic className="h-4 w-4" />,
                                onSelect: () => openPlaylist(item.id),
                              },
                            ];
                      return (
                        <div
                          key={`${item.kind}_${item.id}`}
                          role="button"
                          tabIndex={0}
                          onClick={() => {
                            if (item.kind === 'album') openAlbum(item.id);
                            else openPlaylist(item.id);
                          }}
                          onKeyDown={(e) => {
                            if (e.key === 'Enter' || e.key === ' ') {
                              e.preventDefault();
                              if (item.kind === 'album') openAlbum(item.id);
                              else openPlaylist(item.id);
                            }
                          }}
                          onContextMenu={(e) => {
                            e.preventDefault();
                            e.stopPropagation();
                            openContextMenu(e.clientX, e.clientY, menu, {
                              ariaLabelKey: "{p0} 选项", ariaLabelParams: { p0: (label) },
                            });
                          }}
                          className="group relative flex cursor-pointer flex-col gap-2 rounded-xl p-2 text-left transition-colors hover:bg-ft-hover"
                        >
                          <div className="relative aspect-square w-full overflow-hidden rounded-lg bg-ft-elevated">
                            {isFavPlaylist ? (
                              <FavoriteCoverArt iconClassName="h-14 w-14" />
                            ) : cover ? (
                              <CoverImage
                                src={cover}
                                alt={label}
                                loading="lazy"
                                iconClassName="h-8 w-8"
                                className="h-full w-full object-cover transition-transform duration-300 group-hover:scale-105"
                              />
                            ) : (
                              <div className="flex h-full w-full items-center justify-center text-ft-muted">
                                {item.kind === 'album' ? (
                                  <Disc className="h-8 w-8" />
                                ) : (
                                  <ListMusic className="h-8 w-8" />
                                )}
                              </div>
                            )}
                            <div
                              className="absolute right-2 top-2 z-10"
                              onClick={(e) => e.stopPropagation()}
                            >
                              <CascadeMenu
                                items={menu}
                                ariaLabel={translate("{p0} 更多操作", { p0: (label) })}
                                trigger={<MoreVertical className="h-4 w-4" />}
                                triggerClassName="flex h-7 w-7 items-center justify-center rounded-full bg-black/65 text-zinc-200 opacity-0 backdrop-blur-md transition-all duration-150 hover:bg-black/85 hover:text-white group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                              />
                            </div>
                          </div>
                          <div className="min-w-0">
                            <div className="truncate text-ft-nav font-medium text-ft-primary">
                              {label}
                            </div>
                            <div className="truncate text-ft-meta text-ft-secondary">
                              {item.kind === 'album' ? item.artist || translate("专辑") : translate("歌单")}
                            </div>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )
              ) : pastQueues.length === 0 ? (
                <div className="py-16 text-center text-ft-body text-ft-muted">
                  
                  {translate("暂无本机历史队列快照")}
                </div>
              ) : (
                <div className="divide-y divide-ft-border">
                  {pastQueues.map((snap) => {
                    const first = snap.tracks[0];
                    const cover = resolveMediaUrl(first?.coverUrl);
                    const previewNames = formatList(
                      snap.tracks.slice(0, 3).map((t) => t.displayTitle || t.title)
                    );
                    return (
                      <div
                        key={snap.id}
                        className="group flex items-center gap-3.5 rounded-xl px-2.5 py-3 transition-colors hover:bg-ft-hover"
                      >
                        <div className="h-12 w-12 shrink-0 overflow-hidden rounded-lg bg-ft-elevated">
                          {cover ? (
                            <CoverImage
                              src={cover}
                              alt=""
                              iconClassName="h-5 w-5"
                              className="h-full w-full object-cover"
                            />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center text-ft-muted">
                              <ListMusic className="h-5 w-5" />
                            </div>
                          )}
                        </div>
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-ft-body font-medium text-ft-primary">
                            {previewNames || translate("历史队列")}
                          </div>
                          <div className="mt-0.5 text-ft-meta tabular-nums text-ft-secondary">
                            {translate("{p0} 首歌曲 ·", {
                              p0: snap.tracks.length,
                              count: snap.tracks.length,
                            })}{' '}
                            {formatDateTime(snap.savedAt, undefined, {
                              month: '2-digit',
                              day: '2-digit',
                              hour: '2-digit',
                              minute: '2-digit',
                            })}
                          </div>
                        </div>
                        <div className="flex shrink-0 items-center gap-1.5">
                          <button
                            type="button"
                            onClick={() => handleRestoreQueue(snap)}
                            title={translate("恢复并播放此队列")}
                            aria-label={translate("恢复并播放此队列")}
                            className="flex h-8 w-8 items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-primary transition-colors hover:bg-ft-active"
                          >
                            <RotateCcw className="h-3.5 w-3.5" />
                          </button>
                          <button
                            type="button"
                            onClick={() => handleRemovePastQueue(snap.id)}
                            title={translate("移除此快照")}
                            aria-label={translate("移除此快照")}
                            className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary opacity-0 transition-all hover:bg-ft-danger-bg hover:text-ft-danger group-hover:opacity-100 focus:opacity-100"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
        </div>
      </SplitCollectionLayout>

      {/* Clear History Confirmation Modal (Cancel left, Danger Confirm right) */}
      <ConfirmDialog
        open={confirmClearOpen}
        onClose={() => setConfirmClearOpen(false)}
        onConfirm={() => void handleConfirmClear()}
        title={translate("确认清空历史记录？")}
        description={
          activeTab === 'queues'
            ? translate("这将清空本机保存的所有历史队列快照，且无法恢复。")
            : translate("这将清空当前分类下同账号云端保存的历史记录，且无法恢复。")
        }
        confirmLabel={translate("确认清空")}
        danger
        busy={clearing}
      />
    </div>
  );
}
