import React, { useCallback, useLayoutEffect, useRef, useState } from 'react';

export interface SlidingTabItem<T extends string> {
  id: T;
  label: string;
  icon?: React.ReactNode;
}

export interface SlidingTabsProps<T extends string> {
  items: ReadonlyArray<SlidingTabItem<T>>;
  value: T;
  onChange: (id: T) => void;
  ariaLabel?: string;
  className?: string;
  indicatorClassName?: string;
  tabClassName?: string;
  activeTabClassName?: string;
  inactiveTabClassName?: string;
}

/**
 * Segmented tabs / pill switcher with a single GPU-composited sliding highlight backdrop.
 * Measures the active button's offsetLeft & offsetWidth and animates via translate3d + width.
 */
export function SlidingTabs<T extends string>({
  items,
  value,
  onChange,
  ariaLabel,
  className = 'inline-flex items-center gap-1 rounded-xl border border-ft-border bg-ft-elevated p-1',
  indicatorClassName = 'rounded-lg bg-ft-accent',
  tabClassName = 'rounded-lg px-3.5 py-1.5 text-ft-meta font-medium',
  activeTabClassName = 'text-ft-accent-fg',
  inactiveTabClassName = 'text-ft-secondary hover:text-ft-primary',
}: SlidingTabsProps<T>) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const tabRefs = useRef<Record<string, HTMLButtonElement | null>>({});
  const hasMeasuredRef = useRef(false);
  const [indicator, setIndicator] = useState<{ left: number; width: number; top: number; height: number } | null>(null);
  const [animate, setAnimate] = useState(false);

  const measure = useCallback(() => {
    const activeEl = tabRefs.current[value];
    if (!activeEl) return;
    const next = {
      left: activeEl.offsetLeft,
      width: activeEl.offsetWidth,
      top: activeEl.offsetTop,
      height: activeEl.offsetHeight,
    };
    setIndicator(next);
    if (!hasMeasuredRef.current) {
      hasMeasuredRef.current = true;
      requestAnimationFrame(() => setAnimate(true));
    }
  }, [value]);

  useLayoutEffect(() => {
    measure();
    const container = containerRef.current;
    if (!container || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(measure);
    ro.observe(container);
    return () => ro.disconnect();
  }, [measure, items.length]);

  return (
    <div
      ref={containerRef}
      role="tablist"
      aria-label={ariaLabel}
      className={`relative ${className}`}
    >
      {indicator && (
        <span
          aria-hidden="true"
          className={`pointer-events-none absolute left-0 top-0 ${indicatorClassName} ${
            animate
              ? 'transition-[transform,width] duration-[180ms] ease-[cubic-bezier(0.22,1,0.36,1)]'
              : ''
          }`}
          style={{
            width: `${indicator.width}px`,
            height: `${indicator.height}px`,
            transform: `translate3d(${indicator.left}px, ${indicator.top}px, 0)`,
          }}
        />
      )}

      {items.map((item) => {
        const isActive = item.id === value;
        return (
          <button
            key={item.id}
            ref={(el) => {
              tabRefs.current[item.id] = el;
            }}
            type="button"
            role="tab"
            aria-selected={isActive}
            onClick={() => onChange(item.id)}
            className={`relative z-10 flex items-center justify-center gap-1.5 transition-colors duration-150 ${tabClassName} ${
              isActive ? activeTabClassName : inactiveTabClassName
            }`}
          >
            {item.icon}
            <span>{item.label}</span>
          </button>
        );
      })}
    </div>
  );
}

export default SlidingTabs;
