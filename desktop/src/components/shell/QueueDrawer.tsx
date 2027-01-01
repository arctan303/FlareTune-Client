import { formatDate, useLocale, t as translate } from '../../i18n';
import { displayArtistName } from '../../core/unknownValues';
import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import { GripVertical, ListMusic, ListPlus, MoreVertical, Play, Trash2, X } from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
import { EqualizerBars } from '../common/EqualizerBars';
import { CoverImage } from '../common/CoverImage';
import {
  formatTime,
  getSourceBadge,
  getTrackUnavailableReason,
  isTrackPlayable,
  listHasMixedSources,
  resolveMediaUrl,
} from '../../lib/media';
import { buildQueueItemMenuItems } from '../../lib/menuBuilders';
import { useLibraryStore } from '../../stores/libraryStore';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { useShowSourceBadges } from '../../stores/sourceBadgePreference';
import { openContextMenu } from '../common/ContextMenuHost';
import { Modal, ConfirmDialog } from '../common/Modal';
import { usePlaylistStore } from '../../stores/playlistStore';
import { showToast } from '../../stores/toastStore';

const ROW_HEIGHT = 56;
const ROW_STRIDE = 58;
const OVERSCAN = 6;
const EDGE_SCROLL_THRESHOLD = 48;
const EDGE_SCROLL_MAX_SPEED = 16;
const FOCUSABLE_SELECTOR =
  'a[href], button:not([disabled]), textarea:not([disabled]), input:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])';

function getFocusable(container: HTMLElement): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    (el) => !el.hasAttribute('disabled') && el.getAttribute('aria-hidden') !== 'true'
  );
}

interface DragState {
  fromIndex: number;
  targetIndex: number;
  trackId: string;
  currentY: number;
}

export function QueueDrawer() {
  useLocale();
  const open = useNavStore((s) => s.queueDrawerOpen);
  const { mounted, exiting } = usePresence(open, 220);
  if (!mounted) return null;
  return <QueueDrawerContent open={open} exiting={exiting} />;
}

function QueueDrawerContent({ open, exiting }: { open: boolean; exiting: boolean }) {
  useLocale();
  const setQueueDrawerOpen = useNavStore((s) => s.setQueueDrawerOpen);

  const queue = usePlayerStore((s) => s.queue);
  const queueIndex = usePlayerStore((s) => s.queueIndex);
  const currentTrackId = usePlayerStore((s) => s.track?.id);
  const status = usePlayerStore((s) => s.status);
  const stageOpen = usePlayerStore((s) => s.stageOpen);
  const playTrack = usePlayerStore((s) => s.playTrack);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const removeFromQueue = usePlayerStore((s) => s.removeFromQueue);
  const moveQueueItem = usePlayerStore((s) => s.moveQueueItem);
  const clearQueue = usePlayerStore((s) => s.clearQueue);
  const createPlaylist = usePlaylistStore((s) => s.createPlaylist);
  const sourcesCount = useLibraryStore((s) => s.sources.length);
  const showSourceBadgesPref = useShowSourceBadges();

  const [confirmClearOpen, setConfirmClearOpen] = useState(false);
  const [saveOpen, setSaveOpen] = useState(false);
  const [saveName, setSaveName] = useState('');
  const [saving, setSaving] = useState(false);
  const [dragState, setDragState] = useState<DragState | null>(null);
  const dragStateRef = useRef<DragState | null>(null);
  const dragSessionRef = useRef<{
    startClientY: number;
    startScrollTop: number;
    lastClientY: number;
    pointerId: number;
    cleanup: () => void;
  } | null>(null);
  const autoScrollRafRef = useRef<number | null>(null);
  const queueLengthRef = useRef(queue.length);
  queueLengthRef.current = queue.length;
  const scrollContainerRef = useRef<HTMLDivElement | null>(null);
  const drawerRef = useRef<HTMLElement | null>(null);
  const closeBtnRef = useRef<HTMLButtonElement | null>(null);
  const previousFocusRef = useRef<HTMLElement | null>(null);
  const scrollRafRef = useRef<number | null>(null);
  const showSourceBadge = showSourceBadgesPref && sourcesCount >= 2 && listHasMixedSources(queue);

  const resolvedActiveIdx =
    queueIndex >= 0 ? queueIndex : queue.findIndex((t) => t.id === currentTrackId);

  const initialViewportHeight = Math.max(
    240,
    (typeof window !== 'undefined' ? window.innerHeight : 720) - 72
  );
  const initialScrollTop =
    resolvedActiveIdx >= 0
      ? Math.max(
          0,
          resolvedActiveIdx * ROW_STRIDE - (initialViewportHeight - ROW_HEIGHT) / 2
        )
      : 0;

  const [viewport, setViewport] = useState({
    scrollTop: initialScrollTop,
    height: initialViewportHeight,
  });
  const initialScrollTopRef = useRef(initialScrollTop);

  // Sync initial scroll position before first paint and observe height changes
  useLayoutEffect(() => {
    const el = scrollContainerRef.current;
    if (!el) return;
    el.scrollTop = initialScrollTopRef.current;

    const syncHeight = () => {
      const nextH = el.clientHeight;
      if (nextH > 0) {
        setViewport((prev) =>
          prev.height === nextH && prev.scrollTop === el.scrollTop
            ? prev
            : { scrollTop: el.scrollTop, height: nextH }
        );
      }
    };
    syncHeight();

    const observer = new ResizeObserver(syncHeight);
    observer.observe(el);
    return () => {
      observer.disconnect();
      if (scrollRafRef.current !== null) {
        cancelAnimationFrame(scrollRafRef.current);
        scrollRafRef.current = null;
      }
    };
  }, []);

  const handleScroll = useCallback((e: React.UIEvent<HTMLDivElement>) => {
    const nextTop = e.currentTarget.scrollTop;
    if (scrollRafRef.current !== null) return;
    scrollRafRef.current = requestAnimationFrame(() => {
      scrollRafRef.current = null;
      const el = scrollContainerRef.current;
      const currentTop = el ? el.scrollTop : nextTop;
      setViewport((prev) => (prev.scrollTop === currentTop ? prev : { ...prev, scrollTop: currentTop }));
    });
  }, []);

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

  const clearDrag = useCallback(() => {
    if (autoScrollRafRef.current !== null) {
      cancelAnimationFrame(autoScrollRafRef.current);
      autoScrollRafRef.current = null;
    }
    const session = dragSessionRef.current;
    dragSessionRef.current = null;
    if (session) {
      session.cleanup();
    }
    dragStateRef.current = null;
    setDragState(null);
  }, []);

  // Trap Tab focus inside the drawer and close on Escape when no nested modal is active
  useEffect(() => {
    if (!open) return;
    const handleKeyDown = (e: KeyboardEvent) => {
      if (confirmClearOpen || saveOpen) return;
      if (e.key === 'Escape') {
        e.preventDefault();
        e.stopPropagation();
        if (dragStateRef.current) {
          clearDrag();
          return;
        }
        setQueueDrawerOpen(false);
        return;
      }
      if (e.key !== 'Tab') return;
      const node = drawerRef.current;
      if (!node) return;
      const items = getFocusable(node);
      if (items.length === 0) {
        e.preventDefault();
        node.focus();
        return;
      }
      const first = items[0];
      const last = items[items.length - 1];
      const active = document.activeElement;
      if (e.shiftKey) {
        if (active === first || active === node || !node.contains(active)) {
          e.preventDefault();
          last.focus();
        }
      } else if (active === last || !node.contains(active)) {
        e.preventDefault();
        first.focus();
      }
    };
    window.addEventListener('keydown', handleKeyDown, true);
    return () => window.removeEventListener('keydown', handleKeyDown, true);
  }, [open, confirmClearOpen, saveOpen, setQueueDrawerOpen, clearDrag]);

  const updateDragPosition = useCallback((clientY: number) => {
    const active = dragStateRef.current;
    const session = dragSessionRef.current;
    const scroller = scrollContainerRef.current;
    if (!active || !session || !scroller) return;

    const totalCount = queueLengthRef.current;
    if (totalCount <= 1 || active.fromIndex >= totalCount) {
      clearDrag();
      return;
    }

    const deltaY = clientY - session.startClientY + (scroller.scrollTop - session.startScrollTop);
    const maxOffset = Math.max(0, (totalCount - 1) * ROW_STRIDE);
    const nextY = Math.max(0, Math.min(maxOffset, active.fromIndex * ROW_STRIDE + deltaY));
    const nextTarget = Math.max(0, Math.min(totalCount - 1, Math.round(nextY / ROW_STRIDE)));

    if (nextY === active.currentY && nextTarget === active.targetIndex) return;
    const nextState: DragState = {
      ...active,
      currentY: nextY,
      targetIndex: nextTarget,
    };
    dragStateRef.current = nextState;
    setDragState(nextState);
  }, [clearDrag]);

  const beginPointerDrag = useCallback(
    (trackId: string, fromIndex: number, e: React.PointerEvent<HTMLButtonElement>) => {
      if (e.button !== 0 || queueLengthRef.current <= 1) return;
      const scroller = scrollContainerRef.current;
      if (!scroller) return;

      e.preventDefault();
      e.stopPropagation();
      clearDrag();

      const startY = fromIndex * ROW_STRIDE;
      const initial: DragState = {
        fromIndex,
        targetIndex: fromIndex,
        trackId,
        currentY: startY,
      };
      dragStateRef.current = initial;
      setDragState(initial);

      const pointerId = e.pointerId;
      const onMove = (ev: PointerEvent) => {
        if (ev.pointerId !== pointerId || !dragSessionRef.current) return;
        dragSessionRef.current.lastClientY = ev.clientY;
        updateDragPosition(ev.clientY);
      };

      const finish = (commit: boolean) => {
        const latest = dragStateRef.current;
        clearDrag();
        if (commit && latest && latest.targetIndex !== latest.fromIndex) {
          moveQueueItem(latest.fromIndex, latest.targetIndex);
        }
      };

      const onUp = (ev: PointerEvent) => {
        if (ev.pointerId !== pointerId) return;
        finish(true);
      };

      const onCancel = (ev: PointerEvent) => {
        if (ev.pointerId !== pointerId) return;
        finish(false);
      };

      const onKeyDown = (ev: KeyboardEvent) => {
        if (ev.key === 'Escape') {
          ev.preventDefault();
          ev.stopPropagation();
          finish(false);
        }
      };

      window.addEventListener('pointermove', onMove, { passive: true });
      window.addEventListener('pointerup', onUp);
      window.addEventListener('pointercancel', onCancel);
      window.addEventListener('keydown', onKeyDown, true);

      dragSessionRef.current = {
        startClientY: e.clientY,
        startScrollTop: scroller.scrollTop,
        lastClientY: e.clientY,
        pointerId,
        cleanup: () => {
          window.removeEventListener('pointermove', onMove);
          window.removeEventListener('pointerup', onUp);
          window.removeEventListener('pointercancel', onCancel);
          window.removeEventListener('keydown', onKeyDown, true);
        },
      };

      const tickAutoScroll = () => {
        const session = dragSessionRef.current;
        const container = scrollContainerRef.current;
        if (!session || !container) {
          autoScrollRafRef.current = null;
          return;
        }
        const rect = container.getBoundingClientRect();
        const distTop = session.lastClientY - rect.top;
        const distBottom = rect.bottom - session.lastClientY;
        let speed = 0;

        if (distTop < EDGE_SCROLL_THRESHOLD) {
          const factor = Math.max(0, Math.min(1, (EDGE_SCROLL_THRESHOLD - distTop) / EDGE_SCROLL_THRESHOLD));
          speed = -EDGE_SCROLL_MAX_SPEED * factor;
        } else if (distBottom < EDGE_SCROLL_THRESHOLD) {
          const factor = Math.max(0, Math.min(1, (EDGE_SCROLL_THRESHOLD - distBottom) / EDGE_SCROLL_THRESHOLD));
          speed = EDGE_SCROLL_MAX_SPEED * factor;
        }

        if (speed !== 0) {
          const prevScroll = container.scrollTop;
          container.scrollTop = prevScroll + speed;
          if (container.scrollTop !== prevScroll) {
            updateDragPosition(session.lastClientY);
          }
        }
        autoScrollRafRef.current = requestAnimationFrame(tickAutoScroll);
      };
      autoScrollRafRef.current = requestAnimationFrame(tickAutoScroll);
    },
    [clearDrag, moveQueueItem, updateDragPosition]
  );

  // Clean up any active drag when drawer closes or unmounts
  useEffect(() => {
    if (!open) {
      clearDrag();
    }
  }, [open, clearDrag]);

  useEffect(() => {
    return () => clearDrag();
  }, [clearDrag]);

  useEffect(() => {
    if (dragState && (dragState.fromIndex >= queue.length || queue[dragState.fromIndex]?.id !== dragState.trackId)) {
      clearDrag();
    }
  }, [dragState, queue, clearDrag]);

  useLayoutEffect(() => {
    const maxScrollTop = Math.max(0, queue.length * ROW_STRIDE - viewport.height);
    if (viewport.scrollTop > maxScrollTop) {
      if (scrollContainerRef.current) {
        scrollContainerRef.current.scrollTop = maxScrollTop;
      }
      setViewport((prev) =>
        prev.scrollTop > maxScrollTop ? { ...prev, scrollTop: maxScrollTop } : prev
      );
    }
  }, [queue.length, viewport.height, viewport.scrollTop]);

  const totalHeight = queue.length * ROW_STRIDE;
  const maxScrollTop = Math.max(0, totalHeight - viewport.height);
  const effectiveScrollTop = Math.min(viewport.scrollTop, maxScrollTop);
  const startIdx = Math.max(0, Math.floor(effectiveScrollTop / ROW_STRIDE) - OVERSCAN);
  const endIdx = Math.min(
    queue.length - 1,
    Math.ceil((effectiveScrollTop + viewport.height) / ROW_STRIDE) + OVERSCAN
  );

  const visibleIndices = useMemo(() => {
    const indices: number[] = [];
    for (let i = startIdx; i <= endIdx; i += 1) {
      indices.push(i);
    }
    if (
      dragState &&
      dragState.fromIndex >= 0 &&
      dragState.fromIndex < queue.length &&
      (dragState.fromIndex < startIdx || dragState.fromIndex > endIdx)
    ) {
      indices.push(dragState.fromIndex);
    }
    return indices;
  }, [startIdx, endIdx, dragState, queue.length]);

  return (
    <div
      aria-hidden={!open}
      className={`fixed inset-0 z-[70] ${
        open && !exiting ? 'pointer-events-auto' : 'pointer-events-none'
      }`}
    >
      {/* Pure opacity scrim (no double full-screen blur pass) */}
      <div
        onClick={() => setQueueDrawerOpen(false)}
        className={`absolute inset-0 bg-black/25 will-change-[opacity] ${
          exiting ? 'ft-drawer-scrim-exit' : 'ft-drawer-scrim-enter'
        }`}
      />

      {/* Right-side sliding frosted panel (compositor-driven @keyframes) */}
      <aside
        ref={drawerRef}
        role="dialog"
        aria-modal={open}
        data-ft-modal={open ? 'true' : undefined}
        aria-label={translate("播放队列")}
        tabIndex={-1}
        data-theme={stageOpen ? 'dark' : undefined}
        className={`absolute bottom-0 right-0 top-0 flex w-[clamp(320px,30vw,420px)] max-w-[90vw] flex-col border-l outline-none backdrop-blur-xl will-change-transform ${
          stageOpen
            ? 'border-white/[0.12] bg-[rgba(18,18,22,0.62)] shadow-2xl'
            : 'border-ft-border-strong bg-[color-mix(in_srgb,var(--ft-bg-surface)_78%,transparent)] shadow-ft-popover'
        } ${exiting ? 'ft-drawer-exit' : 'ft-drawer-enter'}`}
      >
        {/* Header */}
        <header className="flex h-14 shrink-0 items-center justify-between border-b border-ft-border px-4">
          <div className="flex min-w-0 items-center gap-2">
            <ListMusic className="h-4 w-4 shrink-0 text-ft-secondary" />
            <h2 className="truncate text-ft-body font-semibold text-ft-primary">
              
              {translate("播放队列")}
              <span className="ml-1.5 font-normal tabular-nums text-ft-secondary">
                ({queue.length})
              </span>
            </h2>
          </div>

          <div className="flex shrink-0 items-center gap-1.5">
            {queue.length > 0 && (
              <button
                type="button"
                onClick={() => {
                  setSaveName(translate("播放队列 {p0}", { p0: formatDate(new Date()) }));
                  setSaveOpen(true);
                }}
                title={translate("保存为歌单")}
                aria-label={translate("保存为歌单")}
                className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.94]"
              >
                <ListPlus className="h-3.5 w-3.5" />
              </button>
            )}
            {queue.length > 1 && (
              <button
                type="button"
                onClick={() => setConfirmClearOpen(true)}
                title={translate("清空待播队列")}
                aria-label={translate("清空待播队列")}
                className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.94]"
              >
                <Trash2 className="h-3.5 w-3.5" />
              </button>
            )}
            <button
              ref={closeBtnRef}
              type="button"
              onClick={() => setQueueDrawerOpen(false)}
              title={translate("关闭播放队列")}
              aria-label={translate("关闭播放队列")}
              className="flex h-8 w-8 items-center justify-center rounded-full text-ft-secondary transition-all duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.94]"
            >
              <X className="h-4 w-4" />
            </button>
          </div>
        </header>

        {/* Virtualized queue list */}
        <div
          ref={scrollContainerRef}
          onScroll={handleScroll}
          className="flex-1 overflow-y-auto px-2.5 py-2"
        >
          {queue.length === 0 ? (
            <div className="flex h-full flex-col items-center justify-center gap-2 text-center text-ft-muted">
              <ListMusic className="h-8 w-8 opacity-40" />
              <p className="text-ft-nav">{translate("当前播放队列为空")}</p>
            </div>
          ) : (
            <div className="relative w-full" style={{ height: totalHeight }} role="list">
              {visibleIndices.map((idx) => {
                const track = queue[idx];
                if (!track) return null;
                const playable = isTrackPlayable(track);
                const isCurrent =
                  idx === queueIndex || (queueIndex < 0 && track.id === currentTrackId);
                const isPlayingCurrent = isCurrent && status === 'playing';
                const coverUrl = resolveMediaUrl(track.coverUrl);
                const displayTitle = track.displayTitle || track.title;
                const badge = showSourceBadge ? getSourceBadge(track.source) : null;
                const unavailableReason = playable ? undefined : getTrackUnavailableReason(track);

                const isDragging = dragState !== null;
                const isDraggedRow = dragState !== null && dragState.fromIndex === idx;
                let visualIndex = idx;
                if (dragState && !isDraggedRow) {
                  const { fromIndex, targetIndex } = dragState;
                  if (fromIndex < targetIndex && idx > fromIndex && idx <= targetIndex) {
                    visualIndex = idx - 1;
                  } else if (fromIndex > targetIndex && idx >= targetIndex && idx < fromIndex) {
                    visualIndex = idx + 1;
                  }
                }
                const translateY = isDraggedRow && dragState ? dragState.currentY : visualIndex * ROW_STRIDE;

                return (
                  <div
                    key={`${track.id}:${idx}`}
                    role="listitem"
                    title={unavailableReason}
                    style={{
                      height: ROW_HEIGHT,
                      transform: `translate3d(0, ${translateY}px, 0)`,
                    }}
                    onClick={() => {
                      if (dragStateRef.current || !playable) return;
                      if (idx === queueIndex && track.id === currentTrackId) {
                        void togglePlayPause();
                      } else {
                        void playTrack(track, queue, { mode: 'manual', startIndex: idx });
                      }
                    }}
                    onContextMenu={(e) => {
                      e.preventDefault();
                      e.stopPropagation();
                      openContextMenu(
                        e.clientX,
                        e.clientY,
                        buildQueueItemMenuItems(track, idx, { isCurrent, queue }),
                        { ariaLabelKey: "{p0} 队列选项", ariaLabelParams: { p0: (displayTitle) } }
                      );
                    }}
                    className={`group absolute left-0 right-0 top-0 ${
                      isDraggedRow
                        ? 'z-20 cursor-grabbing'
                        : isDragging
                          ? 'transition-transform duration-150 ease-out'
                          : ''
                    }`}
                  >
                    <div
                      className={`relative flex h-full w-full items-center gap-2 rounded-xl px-2.5 transition-[background-color,transform] duration-150 ${
                        isDraggedRow
                          ? 'border border-ft-border-strong bg-ft-surface shadow-ft-popover'
                          : playable
                            ? 'cursor-pointer active:scale-[0.99]'
                            : 'cursor-default'
                      } ${!isDraggedRow && isCurrent ? 'bg-ft-active' : !isDraggedRow ? 'hover:bg-ft-hover' : ''}`}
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
                      <CoverImage
                        src={coverUrl}
                        alt={displayTitle}
                        loading="lazy"
                        className={`h-full w-full object-cover ${
                          playable ? 'transition-transform duration-200 group-hover:scale-105' : ''
                        }`}
                      />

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
                    <div
                      className={`min-w-0 flex-1 ${!isDraggedRow ? 'ft-queue-text-fade' : ''} ${
                        !playable ? 'opacity-55' : ''
                      }`}
                    >
                      <div className="flex items-center gap-1.5">
                        <span
                          className={`truncate text-ft-body leading-snug ${
                            isCurrent
                              ? 'font-semibold text-ft-primary'
                              : 'font-medium text-ft-primary'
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
                        {displayArtistName(track.artist, translate("未知歌手"))}
                      </p>
                    </div>

                    {/* Duration at rest, hover-replaced by frosted [⋮][×] pill; drag handle stays at far right */}
                    <div
                      className="flex shrink-0 items-center gap-1"
                      onClick={(e) => e.stopPropagation()}
                    >
                      <div className="relative flex h-7 w-10 shrink-0 items-center justify-end">
                        <span
                          className={`text-right tabular-nums text-ft-meta text-ft-muted transition-opacity duration-150 ${
                            !playable ? 'opacity-55' : ''
                          } ${
                            !isDraggedRow
                              ? 'group-hover:pointer-events-none group-hover:opacity-0 group-focus-within:pointer-events-none group-focus-within:opacity-0'
                              : ''
                          }`}
                        >
                          {formatTime(track.duration)}
                        </span>
                        {!isDraggedRow && (
                          <div className="pointer-events-none absolute inset-y-0 right-0 flex items-center gap-0.5 opacity-0 transition-opacity duration-150 group-hover:pointer-events-auto group-hover:opacity-100 group-focus-within:pointer-events-auto group-focus-within:opacity-100">
                            <button
                              type="button"
                              aria-label={translate("{p0} 更多操作", { p0: (displayTitle) })}
                              title={translate("更多操作")}
                              onClick={(e) => {
                                e.stopPropagation();
                                const rect = e.currentTarget.getBoundingClientRect();
                                openContextMenu(
                                  rect.right,
                                  rect.bottom + 4,
                                  buildQueueItemMenuItems(track, idx, { isCurrent, queue }),
                                  { ariaLabelKey: "{p0} 更多操作", ariaLabelParams: { p0: (displayTitle) } }
                                );
                              }}
                              className="flex h-6 w-6 items-center justify-center rounded-full text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary"
                            >
                              <MoreVertical className="h-3.5 w-3.5" />
                            </button>
                            {!isCurrent && (
                              <button
                                type="button"
                                onClick={() => removeFromQueue(idx)}
                                title={translate("从队列移出")}
                                aria-label={translate("从队列移出 {p0}", { p0: (displayTitle) })}
                                className="flex h-6 w-6 items-center justify-center rounded-full text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary active:scale-[0.92]"
                              >
                                <X className="h-3.5 w-3.5" />
                              </button>
                            )}
                          </div>
                        )}
                      </div>
                      {queue.length > 1 && (
                        <button
                          type="button"
                          onPointerDown={(e) => beginPointerDrag(track.id, idx, e)}
                          onKeyDown={(e) => {
                            const destination =
                              e.key === 'ArrowUp'
                                ? idx - 1
                                : e.key === 'ArrowDown'
                                  ? idx + 1
                                  : null;
                            if (destination === null) return;
                            e.preventDefault();
                            e.stopPropagation();
                            if (destination >= 0 && destination < queue.length) {
                              moveQueueItem(idx, destination);
                            }
                          }}
                          title={translate("拖拽或用上下方向键调整排序")}
                          aria-label={translate("调整 {p0} 排序，使用上下方向键移动", { p0: (displayTitle) })}
                          className="flex h-7 w-6 shrink-0 cursor-grab touch-none select-none items-center justify-center rounded-md text-ft-muted/70 transition-colors hover:bg-ft-hover hover:text-ft-primary active:cursor-grabbing group-hover:text-ft-secondary focus-visible:text-ft-primary"
                        >
                          <GripVertical className="h-3.5 w-3.5" />
                        </button>
                      )}
                    </div>
                    </div>
                  </div>
                );
              })}
            </div>
          )}
        </div>
      </aside>

      <ConfirmDialog
        open={confirmClearOpen}
        onClose={() => setConfirmClearOpen(false)}
        onConfirm={() => {
          clearQueue();
          setConfirmClearOpen(false);
        }}
        title={translate("清空待播队列？")}
        description={translate("将移除队列中除当前播放曲目以外的所有歌曲，此操作无法撤销。")}
        confirmLabel={translate("清空队列")}
        danger
      />

      <Modal
        open={saveOpen}
        onClose={() => setSaveOpen(false)}
        title={translate("保存为歌单")}
        description={translate("将当前队列中的 {p0} 首歌曲保存为新歌单。", { p0: (queue.length) })}
        maxWidthClassName="max-w-sm"
        busy={saving}
        footer={
          <>
            <button
              type="button"
              disabled={saving}
              onClick={() => setSaveOpen(false)}
              className="rounded-xl bg-ft-elevated px-4 py-2 text-ft-nav font-medium text-ft-primary transition-colors hover:bg-ft-active disabled:opacity-50"
            >
              
              {translate("取消")}
            </button>
            <button
              type="button"
              disabled={saving || !saveName.trim() || queue.length === 0}
              onClick={() => {
                const name = saveName.trim();
                if (!name) return;
                setSaving(true);
                void createPlaylist(
                  name,
                  undefined,
                  queue.map((t) => t.id)
                )
                  .then((created) => {
                    if (created) {
                      showToast('success', "已保存为歌单「{p0}」", {
                        params: { p0: created.name },
                      });
                      setSaveOpen(false);
                    }
                  })
                  .finally(() => setSaving(false));
              }}
              className="rounded-xl bg-ft-accent px-4 py-2 text-ft-nav font-medium text-ft-accent-fg transition-colors hover:bg-ft-accent-hover disabled:opacity-50"
            >
              {saving ? translate("保存中…") : translate("保存")}
            </button>
          </>
        }
      >
        <input
          type="text"
          value={saveName}
          onChange={(e) => setSaveName(e.target.value)}
          maxLength={60}
          placeholder={translate("歌单名称")}
          aria-label={translate("歌单名称")}
          className="w-full rounded-xl border border-ft-border bg-ft-input px-3 py-2 text-ft-body text-ft-primary outline-none transition-colors focus:border-ft-border-strong focus:bg-ft-input-focus"
        />
      </Modal>
    </div>
  );
}
