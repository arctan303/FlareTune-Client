import { useT } from '../../i18n';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { ChevronLeft, ChevronRight } from 'lucide-react';
import type { MultiSelectContext } from '../../stores/navStore';
import type { PlayContextOrigin } from '../../stores/playerStore';
import type { UnifiedTrack } from '../../types/ipc';
import { TrackListRow } from '../views/TrackListRow';

export interface SongColumnShelfProps {
  tracks: UnifiedTrack[];
  contextQueue?: UnifiedTrack[];
  origin?: PlayContextOrigin;
  playContext?: 'collection' | 'feed';
  showSourceBadge?: boolean;
  /** Bypass the global source-badge preference (used in full-source mixed search). */
  alwaysShowSourceBadge?: boolean;
  multiSelectContext?: MultiSelectContext;
  onPlayOverride?: (track: UnifiedTrack) => void;
  onOverflowChange?: (hasOverflow: boolean) => void;
  ariaLabel?: string;
}

/**
 * 1:1 Web SongColumnShelf alignment:
 * - 4-row horizontal column grid
 * - Column width 430px (clamped to viewport width), gap 40px (gap-x-10)
 * - Native scrollbar hidden via `.no-scrollbar`
 * - Hover-revealed circular left/right pagination arrows
 */
export const SongColumnShelf: React.FC<SongColumnShelfProps> = ({
  tracks,
  contextQueue,
  origin,
  playContext,
  showSourceBadge = false,
  alwaysShowSourceBadge = false,
  multiSelectContext,
  onPlayOverride,
  onOverflowChange,
  ariaLabel,
}) => {
  const translate = useT();
  const scrollRef = useRef<HTMLDivElement | null>(null);
  const [canScrollLeft, setCanScrollLeft] = useState(false);
  const [canScrollRight, setCanScrollRight] = useState(false);

  const updateScroll = useCallback(() => {
    const el = scrollRef.current;
    if (!el) return;
    const maxScroll = el.scrollWidth - el.clientWidth;
    const left = el.scrollLeft > 4;
    const right = maxScroll > 4 && el.scrollLeft < maxScroll - 4;
    setCanScrollLeft(left);
    setCanScrollRight(right);
    onOverflowChange?.(maxScroll > 4);
  }, [onOverflowChange]);

  useEffect(() => {
    updateScroll();
    const el = scrollRef.current;
    if (!el) return;
    const ro = new ResizeObserver(updateScroll);
    ro.observe(el);
    return () => ro.disconnect();
  }, [tracks.length, updateScroll]);

  const scrollByAmount = useCallback((delta: number) => {
    scrollRef.current?.scrollBy({ left: delta, behavior: 'smooth' });
  }, []);

  const edgeMask =
    canScrollLeft && canScrollRight
      ? 'linear-gradient(to right, transparent 0, black 28px, black calc(100% - 44px), transparent 100%)'
      : canScrollRight
        ? 'linear-gradient(to right, black 0, black calc(100% - 44px), transparent 100%)'
        : canScrollLeft
          ? 'linear-gradient(to right, transparent 0, black 28px, black 100%)'
          : undefined;

  return (
    <div className="group/shelf relative" role="region" aria-label={ariaLabel}>
      <div
        ref={scrollRef}
        onScroll={updateScroll}
        className="no-scrollbar overflow-x-auto scroll-smooth"
        style={edgeMask ? { maskImage: edgeMask, WebkitMaskImage: edgeMask } : undefined}
      >
        <div
          role="list"
          className="grid auto-cols-[min(430px,100%)] grid-flow-col grid-rows-4 gap-x-10 gap-y-1.5"
        >
          {tracks.map((track) => (
            <TrackListRow
              key={track.id}
              track={track}
              contextQueue={contextQueue ?? tracks}
              origin={origin}
              playContext={playContext}
              showSourceBadge={showSourceBadge}
              alwaysShowSourceBadge={alwaysShowSourceBadge}
              multiSelectContext={multiSelectContext}
              onPlayOverride={onPlayOverride}
            />
          ))}
        </div>
      </div>

      {canScrollLeft && (
        <button
          type="button"
          onClick={() => scrollByAmount(-470)}
          aria-label={translate("向左滚动")}
          className="absolute left-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/shelf:opacity-100 focus:opacity-100"
        >
          <ChevronLeft className="h-5 w-5" />
        </button>
      )}

      {canScrollRight && (
        <button
          type="button"
          onClick={() => scrollByAmount(470)}
          aria-label={translate("向右滚动")}
          className="absolute right-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/shelf:opacity-100 focus:opacity-100"
        >
          <ChevronRight className="h-5 w-5" />
        </button>
      )}
    </div>
  );
};

export default SongColumnShelf;
