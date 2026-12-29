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
  showSourceBadge?: boolean;
  multiSelectContext?: MultiSelectContext;
  onPlayOverride?: (track: UnifiedTrack) => void;
  onOverflowChange?: (hasOverflow: boolean) => void;
  ariaLabel?: string;
}

/**
 * 1:1 Web SongColumnShelf alignment:
 * - 4-row horizontal column grid
 * - Column width 430px (clamped to viewport width), gap 28px (gap-x-7)
 * - Native scrollbar hidden via `.no-scrollbar`
 * - Hover-revealed circular left/right pagination arrows
 */
export const SongColumnShelf: React.FC<SongColumnShelfProps> = ({
  tracks,
  contextQueue,
  origin,
  showSourceBadge = false,
  multiSelectContext,
  onPlayOverride,
  onOverflowChange,
  ariaLabel,
}) => {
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

  return (
    <div className="group/shelf relative" role="region" aria-label={ariaLabel}>
      <div
        ref={scrollRef}
        onScroll={updateScroll}
        className="no-scrollbar overflow-x-auto scroll-smooth"
      >
        <div
          role="list"
          className="grid auto-cols-[min(430px,100%)] grid-flow-col grid-rows-4 gap-x-7 gap-y-0.5"
        >
          {tracks.map((track) => (
            <TrackListRow
              key={track.id}
              track={track}
              contextQueue={contextQueue ?? tracks}
              origin={origin}
              showSourceBadge={showSourceBadge}
              multiSelectContext={multiSelectContext}
              onPlayOverride={onPlayOverride}
              showDivider
            />
          ))}
        </div>
      </div>

      {canScrollLeft && (
        <button
          type="button"
          onClick={() => scrollByAmount(-458)}
          aria-label="向左滚动"
          className="absolute left-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/shelf:opacity-100 focus:opacity-100"
        >
          <ChevronLeft className="h-5 w-5" />
        </button>
      )}

      {canScrollRight && (
        <button
          type="button"
          onClick={() => scrollByAmount(458)}
          aria-label="向右滚动"
          className="absolute right-1 top-1/2 z-10 flex h-9 w-9 -translate-y-1/2 items-center justify-center rounded-full border border-ft-border-strong bg-ft-popover text-ft-primary opacity-0 shadow-ft-popover backdrop-blur-md transition-all duration-150 hover:scale-105 group-hover/shelf:opacity-100 focus:opacity-100"
        >
          <ChevronRight className="h-5 w-5" />
        </button>
      )}
    </div>
  );
};

export default SongColumnShelf;
