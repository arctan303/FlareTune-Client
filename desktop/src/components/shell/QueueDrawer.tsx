import { useEffect, useRef, useState } from 'react';
import { ListMusic, MoreVertical, Music, Play, Trash2, X } from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
import { EqualizerBars } from '../common/EqualizerBars';
import {
  formatTime,
  getSourceBadge,
  getTrackUnavailableReason,
  isTrackPlayable,
  resolveMediaUrl,
} from '../../lib/media';
import { buildQueueItemMenuItems } from '../../lib/menuBuilders';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { CascadeMenu } from '../common/CascadeMenu';
import { openContextMenu } from '../common/ContextMenuHost';

export function QueueDrawer() {
  const open = useNavStore((s) => s.queueDrawerOpen);
  const { mounted: drawerActive } = usePresence(open, 250);
  if (!drawerActive) return null;
  return <QueueDrawerContent open={open} />;
}

function QueueDrawerContent({ open }: { open: boolean }) {
  const setQueueDrawerOpen = useNavStore((s) => s.setQueueDrawerOpen);

  const queue = usePlayerStore((s) => s.queue);
  const queueIndex = usePlayerStore((s) => s.queueIndex);
  const currentTrackId = usePlayerStore((s) => s.track?.id);
  const status = usePlayerStore((s) => s.status);
  const playTrack = usePlayerStore((s) => s.playTrack);
  const removeFromQueue = usePlayerStore((s) => s.removeFromQueue);
  const clearQueue = usePlayerStore((s) => s.clearQueue);
  const sourcesCount = useLibraryStore((s) => s.sources.length);
  // Subscribe so queue item menus reflect latest favorites & playlists
  usePlaylistStore((s) => s.favoriteIds);
  usePlaylistStore((s) => s.playlists);

  const activeRowRef = useRef<HTMLDivElement | null>(null);
  const closeBtnRef = useRef<HTMLButtonElement | null>(null);
  const previousFocusRef = useRef<HTMLElement | null>(null);
  const showSourceBadge = sourcesCount >= 2;
  const drawerActive = true;
  const [entered, setEntered] = useState(false);

  // Defer slide-in by one painted frame so freshly mounted drawer animates smoothly
  useEffect(() => {
    if (!open) {
      setEntered(false);
      return;
    }
    let raf2 = 0;
    const raf1 = requestAnimationFrame(() => {
      raf2 = requestAnimationFrame(() => setEntered(true));
    });
    return () => {
      cancelAnimationFrame(raf1);
      if (raf2) cancelAnimationFrame(raf2);
    };
  }, [open]);

  const shown = open && entered;

  // Manage focus entry & restoration when drawer opens / closes
  useEffect(() => {
    if (open) {
      previousFocusRef.current =
        document.activeElement instanceof HTMLElement ? document.activeElement : null;
      const raf = requestAnimationFrame(() => {
        closeBtnRef.current?.focus({ preventScroll: true });
      });
      return () => cancelAnimationFrame(raf);
    }

    const prev = previousFocusRef.current;
    previousFocusRef.current = null;
    if (prev && prev.isConnected) {
      prev.focus({ preventScroll: true });
    }
    return undefined;
  }, [open]);

  // Close on Escape when drawer is open (capture phase so underlying views/stage do not also close)
  useEffect(() => {
    if (!open) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        setQueueDrawerOpen(false);
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [open, setQueueDrawerOpen]);

  // Instantly position currently playing track into view when drawer opens (no jarring scroll jump)
  useEffect(() => {
    if (!open) return;
    const raf = requestAnimationFrame(() => {
      activeRowRef.current?.scrollIntoView({ block: 'center', behavior: 'auto' });
    });
    return () => cancelAnimationFrame(raf);
  }, [open, queueIndex, currentTrackId]);

  return (
    <div
      aria-hidden={!open}
      className={`fixed inset-0 z-[70] ${
        open ? 'pointer-events-auto' : 'pointer-events-none'
      } ${drawerActive ? 'visible' : 'invisible'}`}
    >
      {/* Frosted backdrop */}
      <div
        onClick={() => setQueueDrawerOpen(false)}
        className={`absolute inset-0 bg-black/45 backdrop-blur-[2px] transition-opacity duration-[240ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          shown ? 'opacity-100' : 'opacity-0'
        }`}
      />

      {/* Right-side sliding frosted panel */}
      <aside
        role="dialog"
        aria-modal={open}
        aria-label="播放队列"
        className={`absolute bottom-0 right-0 top-0 flex w-[372px] max-w-[92vw] flex-col border-l border-ft-border-strong bg-ft-popover shadow-ft-popover backdrop-blur-2xl transition-transform duration-[240ms] ease-[cubic-bezier(0.22,1,0.36,1)] will-change-transform ${
          shown ? 'translate-x-0' : 'translate-x-full'
        }`}
      >
        {/* Header */}
        <header className="flex h-14 shrink-0 items-center justify-between border-b border-ft-border px-4">
          <div className="flex items-center gap-2 min-w-0">
            <ListMusic className="h-4 w-4 shrink-0 text-ft-secondary" />
            <h2 className="truncate text-ft-body font-semibold text-ft-primary">
              播放队列
              <span className="ml-1.5 font-normal tabular-nums text-ft-secondary">
                ({queue.length})
              </span>
            </h2>
          </div>

          <div className="flex items-center gap-1.5 shrink-0">
            {queue.length > 1 && (
              <button
                type="button"
                onClick={clearQueue}
                title="清空待播队列"
                aria-label="清空待播队列"
                className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.94]"
              >
                <Trash2 className="h-3.5 w-3.5" />
              </button>
            )}
            <button
              ref={closeBtnRef}
              type="button"
              onClick={() => setQueueDrawerOpen(false)}
              title="关闭播放队列"
              aria-label="关闭播放队列"
              className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.94]"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </header>

        {/* Queue list */}
        <div className="flex-1 overflow-y-auto px-2.5 py-2">
          {queue.length === 0 ? (
            <div className="flex h-full flex-col items-center justify-center gap-2 text-center text-ft-muted">
              <ListMusic className="h-8 w-8 opacity-40" />
              <p className="text-ft-nav">当前播放队列为空</p>
            </div>
          ) : (
            <div className="space-y-0.5" role="list">
              {queue.map((track, idx) => {
                const playable = isTrackPlayable(track);
                const isCurrent = idx === queueIndex || (queueIndex < 0 && track.id === currentTrackId);
                const isPlayingCurrent = isCurrent && status === 'playing';
                const coverUrl = resolveMediaUrl(track.coverUrl);
                const displayTitle = track.displayTitle || track.title;
                const badge = showSourceBadge ? getSourceBadge(track.source) : null;
                const unavailableReason = playable ? undefined : getTrackUnavailableReason(track);

                return (
                  <div
                    key={`${track.id}_${idx}`}
                    ref={isCurrent ? activeRowRef : undefined}
                    role="listitem"
                    title={unavailableReason}
                    onClick={() => {
                      if (!playable) return;
                      void playTrack(track, queue);
                    }}
                    onContextMenu={(e) => {
                      e.preventDefault();
                      e.stopPropagation();
                      openContextMenu(
                        e.clientX,
                        e.clientY,
                        buildQueueItemMenuItems(track, idx, { isCurrent, queue }),
                        { ariaLabel: `${displayTitle} 队列选项` }
                      );
                    }}
                    className={`group relative flex items-center gap-2.5 rounded-xl px-2.5 py-2 transition-all duration-150 ${
                      playable ? 'cursor-pointer active:scale-[0.99]' : 'cursor-default'
                    } ${
                      isCurrent
                        ? 'bg-ft-active'
                        : 'hover:bg-ft-hover'
                    }`}
                  >
                    {/* Active state 3px bar */}
                    <span
                      aria-hidden="true"
                      className={`pointer-events-none absolute bottom-2 left-0 top-2 w-[3px] rounded-full transition-opacity duration-150 ${
                        isCurrent
                          ? 'bg-ft-primary opacity-100'
                          : 'bg-ft-primary/40 opacity-0 group-hover:opacity-100'
                      }`}
                    />

                    {/* Cover */}
                    <div
                      className={`relative h-10 w-10 shrink-0 overflow-hidden rounded-lg bg-ft-elevated ${
                        !playable ? 'opacity-55' : ''
                      }`}
                    >
                      {coverUrl ? (
                        <img
                          src={coverUrl}
                          alt={displayTitle}
                          loading="lazy"
                          className={`h-full w-full object-cover ${
                            playable ? 'transition-transform duration-200 group-hover:scale-105' : ''
                          }`}
                        />
                      ) : (
                        <div className="flex h-full w-full items-center justify-center text-ft-muted">
                          <Music className="h-4 w-4" />
                        </div>
                      )}

                      {isCurrent ? (
                        <div className="absolute inset-0 bg-gradient-to-tr from-black/75 via-black/25 to-transparent">
                          <div className="absolute bottom-1 left-1">
                            <EqualizerBars playing={isPlayingCurrent} barHeightClassName="h-3" />
                          </div>
                        </div>
                      ) : (
                        playable && (
                          <div className="absolute inset-0 flex items-center justify-center bg-black/45 opacity-0 transition-opacity duration-150 group-hover:opacity-100">
                            <Play className="h-3.5 w-3.5 fill-white text-white" />
                          </div>
                        )
                      )}
                    </div>

                    {/* Title & Artist */}
                    <div className={`min-w-0 flex-1 ${!playable ? 'opacity-55' : ''}`}>
                      <div className="flex items-center gap-1.5">
                        <span
                          className={`truncate text-ft-body leading-snug ${
                            isCurrent ? 'font-semibold text-ft-primary' : 'font-medium text-ft-primary'
                          }`}
                        >
                          {displayTitle}
                        </span>
                        {badge && (
                          <span className="shrink-0 rounded-[3px] bg-ft-elevated px-1 py-0.5 text-[10px] font-medium tracking-wider text-ft-secondary">
                            {badge}
                          </span>
                        )}
                      </div>
                      <p className="mt-0.5 truncate text-ft-nav text-ft-secondary">
                        {track.artist || '未知歌手'}
                      </p>
                    </div>

                    {/* Duration, ⋮ menu & Remove button */}
                    <div
                      className="flex shrink-0 items-center gap-0.5"
                      onClick={(e) => e.stopPropagation()}
                    >
                      <span
                        className={`w-10 text-right tabular-nums text-ft-meta text-ft-muted ${
                          !playable ? 'opacity-55' : ''
                        }`}
                      >
                        {formatTime(track.duration)}
                      </span>
                      <CascadeMenu
                        items={buildQueueItemMenuItems(track, idx, { isCurrent, queue })}
                        ariaLabel={`${displayTitle} 更多操作`}
                        trigger={<MoreVertical className="h-3.5 w-3.5" />}
                        triggerClassName="flex h-7 w-7 items-center justify-center rounded-md text-ft-secondary opacity-0 transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary group-hover:opacity-100 group-focus-within:opacity-100 focus:opacity-100"
                      />
                      {!isCurrent ? (
                        <button
                          type="button"
                          onClick={() => removeFromQueue(idx)}
                          title="从队列移出"
                          aria-label={`从队列移出 ${displayTitle}`}
                          className="flex h-7 w-7 items-center justify-center rounded-md text-ft-secondary opacity-0 transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.92] group-hover:opacity-100 focus:opacity-100"
                        >
                          <X className="h-3.5 w-3.5" />
                        </button>
                      ) : (
                        <span className="w-7" aria-hidden="true" />
                      )}
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </aside>
    </div>
  );
}
