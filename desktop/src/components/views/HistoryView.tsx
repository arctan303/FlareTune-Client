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
import { usePresence } from '../../hooks/usePresence';
import { isTrackPlayable, resolveMediaUrl } from '../../lib/media';
import { buildAlbumMenuItems, buildArtistMenuItems } from '../../lib/menuBuilders';
import { useAuthStore } from '../../stores/authStore';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { UnifiedTrack } from '../../types/ipc';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';
import { SlidingTabs } from '../common/SlidingTabs';
import { TrackListRow } from './TrackListRow';

type HistoryTab = 'songs' | 'artists' | 'collections' | 'queues';

interface LocalQueueSnapshot {
  id: string;
  savedAt: number;
  tracks: UnifiedTrack[];
  currentTrackId?: string | null;
}

const HISTORY_TABS: Array<{ id: HistoryTab; label: string }> = [
  { id: 'songs', label: '歌曲' },
  { id: 'artists', label: '歌手' },
  { id: 'collections', label: '专辑·歌单' },
  { id: 'queues', label: '历史队列' },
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
  const [activeTab, setActiveTab] = useState<HistoryTab>('songs');
  const [confirmClearOpen, setConfirmClearOpen] = useState(false);
  const [clearing, setClearing] = useState(false);
  const clearModalPresence = usePresence(confirmClearOpen, 145);

  const accountId = useAuthStore((s) => s.user?.accountId ?? s.user?.username ?? null);
  const [pastQueues, setPastQueues] = useState<LocalQueueSnapshot[]>(() =>
    loadPastQueues(accountId)
  );

  const history = useLibraryStore((s) => s.history);
  const historyLoading = useLibraryStore((s) => s.historyLoading);
  const sourcesCount = useLibraryStore((s) => s.sources.length);
  const fetchHistory = useLibraryStore((s) => s.fetchHistory);
  const clearHistory = useLibraryStore((s) => s.clearHistory);

  const currentQueue = usePlayerStore((s) => s.queue);
  const currentTrack = usePlayerStore((s) => s.track);
  const playTrack = usePlayerStore((s) => s.playTrack);
  usePlaylistStore((s) => s.pinnedItems);

  const openArtist = useNavStore((s) => s.openArtist);
  const openAlbum = useNavStore((s) => s.openAlbum);
  const openPlaylist = useNavStore((s) => s.openPlaylist);
  const multiSelectActive = useNavStore((s) => s.multiSelectActive);
  const enterMultiSelect = useNavStore((s) => s.enterMultiSelect);
  const exitMultiSelect = useNavStore((s) => s.exitMultiSelect);

  useEffect(() => {
    void fetchHistory();
  }, [fetchHistory]);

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
        },
        ...prev,
      ].slice(0, 12);
      savePastQueues(accountId, next);
      return next;
    });
  }, [currentQueue, currentTrack?.id, accountId]);

  const tracks = history?.tracks ?? [];
  const artists = history?.artists ?? [];
  const collections = history?.collections ?? [];
  const playableTracks = useMemo(() => tracks.filter(isTrackPlayable), [tracks]);
  const showSourceBadge = sourcesCount >= 2;

  const currentTabCount =
    activeTab === 'songs'
      ? tracks.length
      : activeTab === 'artists'
        ? artists.length
        : activeTab === 'collections'
          ? collections.length
          : pastQueues.length;

  const leadCover = resolveMediaUrl(
    activeTab === 'artists'
      ? artists[0]?.coverUrl
      : activeTab === 'collections'
        ? collections[0]?.coverUrl
        : activeTab === 'queues'
          ? pastQueues[0]?.tracks[0]?.coverUrl
          : tracks[0]?.coverUrl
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
    const playable = snap.tracks.filter(isTrackPlayable);
    if (playable.length === 0) return;
    const target = playable.find((t) => t.id === snap.currentTrackId) ?? playable[0];
    void playTrack(target, playable);
  };

  const topbarMenuItems = useMemo<CascadeMenuItem[]>(() => {
    const items: CascadeMenuItem[] = [];
    if (activeTab === 'songs') {
      items.push(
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
            multiSelectActive ? exitMultiSelect() : enterMultiSelect({ source: 'history' }),
        }
      );
    }
    items.push({
      id: 'clear-history',
      label:
        activeTab === 'queues'
          ? '清空历史队列'
          : activeTab === 'artists'
            ? '清空歌手历史'
            : activeTab === 'collections'
              ? '清空合集历史'
              : '清空歌曲历史',
      icon: <Trash2 className="h-4 w-4" />,
      danger: true,
      disabled: currentTabCount === 0,
      dividerBefore: items.length > 0,
      onSelect: () => setConfirmClearOpen(true),
    });
    return items;
  }, [
    activeTab,
    playableTracks,
    tracks.length,
    multiSelectActive,
    currentTabCount,
    playTrack,
    enterMultiSelect,
    exitMultiSelect,
  ]);

  return (
    <div className="flex flex-1 flex-col overflow-hidden bg-ft-base text-ft-primary">
      <div className="flex-1 overflow-y-auto">
        <div className="ft-content-fade mx-auto max-w-6xl px-6 pb-16 pt-4">
          {/* Top-right action bar: max 2 pure-icon buttons ([Multi-select] + [⋮]) */}
          <div className="mb-4 flex items-center justify-end gap-1.5">
            {activeTab === 'songs' && tracks.length > 0 && (
              <button
                type="button"
                onClick={() =>
                  multiSelectActive ? exitMultiSelect() : enterMultiSelect({ source: 'history' })
                }
                title={multiSelectActive ? '退出多选' : '多选'}
                aria-label={multiSelectActive ? '退出多选' : '多选'}
                aria-pressed={multiSelectActive}
                className={`flex h-[34px] w-[34px] items-center justify-center rounded-full border transition-colors ${
                  multiSelectActive
                    ? 'border-ft-accent bg-ft-accent text-ft-accent-fg'
                    : 'border-ft-border bg-ft-surface text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
                }`}
              >
                <CheckSquare className="h-4 w-4" />
              </button>
            )}
            <CascadeMenu
              items={topbarMenuItems}
              ariaLabel="收听历史更多操作"
              align="right"
              triggerClassName="flex h-[34px] w-[34px] items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
            />
          </div>

          {/* Wide-screen 2-column layout (Left sticky centered cover + CTA, Right 4-tab content) */}
          <div className="flex flex-col gap-8 lg:flex-row lg:items-start">
            <aside className="flex shrink-0 flex-col items-center text-center lg:sticky lg:top-6 lg:w-64 lg:self-start">
              <div className="h-52 w-52 overflow-hidden rounded-2xl border border-ft-border bg-ft-elevated shadow-[0_20px_50px_rgba(0,0,0,0.22)] lg:h-64 lg:w-64">
                {leadCover ? (
                  <img src={leadCover} alt="最近播放" className="h-full w-full object-cover" />
                ) : (
                  <div className="flex h-full w-full items-center justify-center text-ft-muted">
                    <Clock className="h-16 w-16" />
                  </div>
                )}
              </div>

              <h1 className="mt-5 font-display text-ft-page font-bold tracking-tight text-ft-primary">
                最近播放
              </h1>

              <p className="mt-1 text-ft-meta tabular-nums text-ft-muted">
                共 {currentTabCount} 项
              </p>

              {activeTab === 'songs' && playableTracks.length > 0 && (
                <div className="mt-5 flex w-full items-center justify-center gap-3">
                  <button
                    type="button"
                    onClick={() => void playTrack(playableTracks[0], playableTracks)}
                    title="播放全部"
                    aria-label="播放全部"
                    className="flex h-[52px] w-[52px] items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-md transition-transform duration-150 hover:scale-105 hover:bg-ft-accent-hover active:scale-95"
                  >
                    <Play className="ml-0.5 h-5 w-5 fill-current" />
                  </button>
                </div>
              )}
            </aside>

            <section className="min-w-0 flex-1 space-y-5">
              {/* 4-Tab Bar */}
              <SlidingTabs<HistoryTab>
                items={HISTORY_TABS}
                value={activeTab}
                onChange={setActiveTab}
                ariaLabel="播放历史分类"
                className="inline-flex flex-wrap items-center gap-1.5"
                indicatorClassName="rounded-full bg-ft-accent"
                tabClassName="rounded-full px-3.5 py-1 text-ft-meta font-medium"
                activeTabClassName="text-ft-accent-fg"
                inactiveTabClassName="bg-ft-input text-ft-secondary hover:bg-ft-hover hover:text-ft-primary"
              />

              {historyLoading && !history && activeTab !== 'queues' ? (
                <div className="flex h-56 items-center justify-center">
                  <Loader2 className="h-5 w-5 animate-spin text-ft-muted" />
                </div>
              ) : activeTab === 'songs' ? (
                tracks.length === 0 ? (
                  <div className="py-16 text-center text-ft-body text-ft-muted">
                    暂无歌曲播放历史
                  </div>
                ) : (
                  <div className="divide-y divide-ft-border" role="list">
                    {tracks.map((track, idx) => (
                      <TrackListRow
                        key={track.id}
                        track={track}
                        index={idx}
                        showIndex
                        contextQueue={tracks}
                        showSourceBadge={showSourceBadge}
                        multiSelectContext={{ source: 'history' }}
                        onRemove={(t) => void clearHistory('track', [t.id])}
                        removeLabel="从播放历史移除"
                      />
                    ))}
                  </div>
                )
              ) : activeTab === 'artists' ? (
                artists.length === 0 ? (
                  <div className="py-16 text-center text-ft-body text-ft-muted">
                    暂无歌手收听记录
                  </div>
                ) : (
                  <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4">
                    {artists.map((artist) => {
                      const cover = resolveMediaUrl(artist.coverUrl);
                      const isGroup = artist.id.startsWith('art_grp_');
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
                              ariaLabel: `${artist.name} 歌手选项`,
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
                )
              ) : activeTab === 'collections' ? (
                collections.length === 0 ? (
                  <div className="py-16 text-center text-ft-body text-ft-muted">
                    暂无专辑或歌单收听记录
                  </div>
                ) : (
                  <div className="grid grid-cols-2 gap-4 sm:grid-cols-3 md:grid-cols-4">
                    {collections.map((item) => {
                      const cover = resolveMediaUrl(item.coverUrl);
                      const label = item.title || item.name || item.id;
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
                                label: '查看歌单',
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
                              ariaLabel: `${label} 选项`,
                            });
                          }}
                          className="group relative flex cursor-pointer flex-col gap-2 rounded-xl p-2 text-left transition-colors hover:bg-ft-hover"
                        >
                          <div className="relative aspect-square w-full overflow-hidden rounded-lg bg-ft-elevated">
                            {cover ? (
                              <img
                                src={cover}
                                alt={label}
                                loading="lazy"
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
                                ariaLabel={`${label} 更多操作`}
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
                              {item.kind === 'album' ? item.artist || '专辑' : '歌单'}
                            </div>
                          </div>
                        </div>
                      );
                    })}
                  </div>
                )
              ) : pastQueues.length === 0 ? (
                <div className="py-16 text-center text-ft-body text-ft-muted">
                  暂无本机历史队列快照
                </div>
              ) : (
                <div className="divide-y divide-ft-border">
                  {pastQueues.map((snap) => {
                    const first = snap.tracks[0];
                    const cover = resolveMediaUrl(first?.coverUrl);
                    const previewNames = snap.tracks
                      .slice(0, 3)
                      .map((t) => t.displayTitle || t.title)
                      .join('、');
                    return (
                      <div
                        key={snap.id}
                        className="group flex items-center gap-3.5 rounded-xl px-2.5 py-3 transition-colors hover:bg-ft-hover"
                      >
                        <div className="h-12 w-12 shrink-0 overflow-hidden rounded-lg bg-ft-elevated">
                          {cover ? (
                            <img src={cover} alt="" className="h-full w-full object-cover" />
                          ) : (
                            <div className="flex h-full w-full items-center justify-center text-ft-muted">
                              <ListMusic className="h-5 w-5" />
                            </div>
                          )}
                        </div>
                        <div className="min-w-0 flex-1">
                          <div className="truncate text-ft-body font-medium text-ft-primary">
                            {previewNames || '历史队列'}
                          </div>
                          <div className="mt-0.5 text-ft-meta tabular-nums text-ft-secondary">
                            {snap.tracks.length} 首歌曲 ·{' '}
                            {new Date(snap.savedAt).toLocaleString('zh-CN', {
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
                            title="恢复并播放此队列"
                            aria-label="恢复并播放此队列"
                            className="flex h-8 w-8 items-center justify-center rounded-full border border-ft-border bg-ft-surface text-ft-primary transition-colors hover:bg-ft-active"
                          >
                            <RotateCcw className="h-3.5 w-3.5" />
                          </button>
                          <button
                            type="button"
                            onClick={() => handleRemovePastQueue(snap.id)}
                            title="移除此快照"
                            aria-label="移除此快照"
                            className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary opacity-0 transition-all hover:bg-rose-500/12 hover:text-rose-500 group-hover:opacity-100 focus:opacity-100"
                          >
                            <Trash2 className="h-3.5 w-3.5" />
                          </button>
                        </div>
                      </div>
                    );
                  })}
                </div>
              )}
            </section>
          </div>
        </div>
      </div>

      {/* Clear History Confirmation Modal (Cancel left, Danger Confirm right) */}
      {clearModalPresence.mounted && (
        <div
          className={`fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm ${
            clearModalPresence.exiting
              ? 'ft-backdrop-exit pointer-events-none'
              : 'ft-backdrop-enter'
          }`}
          onClick={() => !clearing && setConfirmClearOpen(false)}
        >
          <div
            onClick={(e) => e.stopPropagation()}
            className={`w-full max-w-sm rounded-2xl border border-ft-border-strong bg-ft-popover p-5 shadow-ft-popover backdrop-blur-xl ${
              clearModalPresence.exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
            }`}
          >
            <h3 className="text-ft-body font-semibold text-ft-primary">确认清空历史记录？</h3>
            <p className="mt-2 text-ft-nav leading-relaxed text-ft-secondary">
              {activeTab === 'queues'
                ? '这将清空本机保存的所有历史队列快照，且无法恢复。'
                : '这将清空当前分类下同账号云端保存的历史记录，且无法恢复。'}
            </p>
            <div className="mt-5 flex items-center justify-end gap-2">
              <button
                type="button"
                disabled={clearing}
                onClick={() => setConfirmClearOpen(false)}
                className="rounded-full border border-ft-border-strong px-4 py-1.5 text-ft-nav text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-50"
              >
                取消
              </button>
              <button
                type="button"
                disabled={clearing}
                onClick={() => void handleConfirmClear()}
                className="flex items-center gap-1.5 rounded-full bg-rose-600 px-4 py-1.5 text-ft-nav font-medium text-white transition-colors hover:bg-rose-500 disabled:opacity-50"
              >
                {clearing && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                <span>确认清空</span>
              </button>
            </div>
          </div>
        </div>
      )}
    </div>
  );
}
