import { useLocale } from '../../i18n';
import React, { useEffect, useLayoutEffect, useRef, useState } from 'react';

export interface ResponsiveCardGridProps<T> {
  items: T[];
  renderItem: (item: T, index: number) => React.ReactNode;
  minCardWidth?: number;
  gap?: number;
  maxRows?: number;
  minColumns?: number;
  onVisibleCountChange?: (visibleCount: number) => void;
  className?: string;
}

/**
 * Width-adaptive card grid aligned with Web's `AlbumPreviewGrid` / `ArtistPreviewRow`.
 * - When `maxRows` is finite: measures container width via `ResizeObserver` and slices
 *   `items` to `columns * maxRows` so wide screens fill every row evenly without orphaned gaps.
 * - When `maxRows` is omitted or `Infinity`: renders all items with pure CSS `auto-fill`.
 */
export function ResponsiveCardGrid<T>({
  items,
  renderItem,
  minCardWidth = 180,
  gap = 16,
  maxRows,
  minColumns = 2,
  onVisibleCountChange,
  className = '',
}: ResponsiveCardGridProps<T>) {
  useLocale();
  const isBounded = typeof maxRows === 'number' && Number.isFinite(maxRows);
  const containerRef = useRef<HTMLDivElement | null>(null);
  const [columns, setColumns] = useState<number>(() => Math.max(minColumns, 5));

  useLayoutEffect(() => {
    if (!isBounded) return;
    const el = containerRef.current;
    if (!el) return;

    const measure = () => {
      const width = el.clientWidth;
      if (width <= 0) return;
      const next = Math.max(minColumns, Math.floor((width + gap) / (minCardWidth + gap)));
      setColumns((prev) => (prev === next ? prev : next));
    };

    measure();
    const ro = new ResizeObserver(measure);
    ro.observe(el);
    return () => ro.disconnect();
  }, [isBounded, minCardWidth, gap, minColumns]);

  const visibleCount = isBounded
    ? Math.min(items.length, columns * Math.max(1, maxRows))
    : items.length;

  useEffect(() => {
    onVisibleCountChange?.(visibleCount);
  }, [onVisibleCountChange, visibleCount]);

  if (!isBounded) {
    return (
      <div
        className={`grid w-full ${className}`}
        style={{
          gridTemplateColumns: `repeat(auto-fill, minmax(${minCardWidth}px, 1fr))`,
          gap: `${gap}px`,
        }}
      >
        {items.map((item, idx) => renderItem(item, idx))}
      </div>
    );
  }

  return (
    <div ref={containerRef} className="w-full">
      <div
        className={`grid w-full ${className}`}
        style={{
          gridTemplateColumns: `repeat(${columns}, minmax(0, 1fr))`,
          gap: `${gap}px`,
        }}
      >
        {items.slice(0, visibleCount).map((item, idx) => renderItem(item, idx))}
      </div>
    </div>
  );
}

export default ResponsiveCardGrid;
