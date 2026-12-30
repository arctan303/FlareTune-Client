import { useLocale } from '../../i18n';
import React, { useCallback, useRef, useState } from 'react';
import { SEEK_STEP_SECONDS, VOLUME_STEP } from '../../core/shortcuts';
import { usePresence } from '../../hooks/usePresence';

export interface ScrubBarProps {
  value: number;
  max: number;
  disabled?: boolean;
  ariaLabel: string;
  /** Called continuously while dragging (or on click) */
  onChange?: (value: number) => void;
  /** Called when pointer drag completes or keyboard step commits */
  onCommit?: (value: number) => void;
  /** Called when dragging starts/ends */
  onDraggingChange?: (dragging: boolean) => void;
  /** Optional formatter for frosted glass hover/drag preview bubble */
  formatTooltip?: (value: number) => string;
  /** Show tooltip only while dragging instead of on hover too (useful for volume) */
  tooltipOnDragOnly?: boolean;
  /** Visual variant: 'edge' is a full-width top-boundary hairline that thickens on hover */
  variant?: 'progress' | 'volume' | 'edge';
  className?: string;
  trackBgClassName?: string;
  fillClassName?: string;
  thumbClassName?: string;
}

export const ScrubBar: React.FC<ScrubBarProps> = ({
  value,
  max,
  disabled = false,
  ariaLabel,
  onChange,
  onCommit,
  onDraggingChange,
  formatTooltip,
  tooltipOnDragOnly = false,
  variant = 'progress',
  className = '',
  trackBgClassName,
  fillClassName,
  thumbClassName,
}) => {
  useLocale();
  const railRef = useRef<HTMLDivElement | null>(null);
  const draggingRef = useRef(false);
  const lastDragValRef = useRef<number>(value);

  const [hovered, setHovered] = useState(false);
  const [dragging, setDragging] = useState(false);
  const [hoverRatio, setHoverRatio] = useState<number | null>(null);
  const [dragValue, setDragValue] = useState<number | null>(null);

  const safeMax = max > 0 ? max : 1;
  const effectiveValue = dragging && dragValue !== null ? dragValue : value;
  const pct = Math.max(0, Math.min(100, (effectiveValue / safeMax) * 100));

  const computeFromClientX = useCallback(
    (clientX: number): { ratio: number; nextVal: number } => {
      const el = railRef.current;
      if (!el) return { ratio: 0, nextVal: 0 };
      const rect = el.getBoundingClientRect();
      if (rect.width <= 0) return { ratio: 0, nextVal: 0 };
      const ratio = Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
      return { ratio, nextVal: ratio * safeMax };
    },
    [safeMax]
  );

  const handlePointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (disabled || e.button !== 0) return;
    e.preventDefault();
    e.stopPropagation();
    e.currentTarget.setPointerCapture(e.pointerId);
    const { ratio, nextVal } = computeFromClientX(e.clientX);
    draggingRef.current = true;
    lastDragValRef.current = nextVal;
    setDragging(true);
    setDragValue(nextVal);
    setHoverRatio(ratio);
    onDraggingChange?.(true);
    onChange?.(nextVal);
  };

  const handlePointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (disabled) return;
    const { ratio, nextVal } = computeFromClientX(e.clientX);
    setHoverRatio(ratio);
    if (draggingRef.current) {
      lastDragValRef.current = nextVal;
      setDragValue(nextVal);
      onChange?.(nextVal);
    }
  };

  const finishDrag = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingRef.current) return;
    draggingRef.current = false;
    const { nextVal } = computeFromClientX(e.clientX);
    const commitVal = Number.isFinite(nextVal) ? nextVal : lastDragValRef.current;
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    setDragging(false);
    setDragValue(null);
    onDraggingChange?.(false);
    onCommit?.(commitVal);
  };

  const handleKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    if (disabled) return;
    // Volume uses the shared 0..1 step; progress/edge bars step by the fixed seek
    // increment (seconds) instead of a percentage of the total duration.
    const step = variant === 'volume' ? VOLUME_STEP : SEEK_STEP_SECONDS;
    let next: number | null = null;
    if (e.key === 'ArrowRight' || e.key === 'ArrowUp') {
      next = Math.min(safeMax, value + step);
    } else if (e.key === 'ArrowLeft' || e.key === 'ArrowDown') {
      next = Math.max(0, value - step);
    } else if (e.key === 'Home') {
      next = 0;
    } else if (e.key === 'End') {
      next = safeMax;
    }
    if (next !== null) {
      e.preventDefault();
      onChange?.(next);
      onCommit?.(next);
    }
  };

  const isEdge = variant === 'edge';
  const active = !disabled && (hovered || dragging);
  const showTooltip =
    Boolean(formatTooltip) &&
    !disabled &&
    hoverRatio !== null &&
    (dragging || (!tooltipOnDragOnly && hovered));

  const tooltipPct = dragging ? pct : (hoverRatio ?? 0) * 100;
  const tooltipValue = dragging ? effectiveValue : (hoverRatio ?? 0) * safeMax;
  const clampedTooltipPct = isEdge
    ? Math.max(2.5, Math.min(97.5, tooltipPct))
    : Math.max(4, Math.min(96, tooltipPct));

  const resolvedTrackBg =
    trackBgClassName ?? (isEdge ? 'bg-ft-track' : 'bg-white/[0.16]');
  const resolvedFill =
    fillClassName ?? (isEdge ? 'bg-ft-track-fill' : 'bg-zinc-100');
  const resolvedThumb =
    thumbClassName ?? (isEdge ? 'bg-ft-accent' : 'bg-white');

  const tooltipActive = Boolean(showTooltip && formatTooltip);
  const { mounted: tooltipMounted, exiting: tooltipExiting } = usePresence(tooltipActive, 110);
  const lastTooltipRef = useRef({ value: tooltipValue, pct: clampedTooltipPct });
  if (tooltipActive) {
    lastTooltipRef.current = { value: tooltipValue, pct: clampedTooltipPct };
  }

  return (
    <div
      ref={railRef}
      role="slider"
      tabIndex={disabled ? -1 : 0}
      aria-label={ariaLabel}
      aria-valuemin={0}
      aria-valuemax={safeMax}
      aria-valuenow={Number(effectiveValue.toFixed(2))}
      aria-disabled={disabled}
      onPointerEnter={() => setHovered(true)}
      onPointerLeave={() => {
        setHovered(false);
        if (!draggingRef.current) setHoverRatio(null);
      }}
      onPointerDown={handlePointerDown}
      onPointerMove={handlePointerMove}
      onPointerUp={finishDrag}
      onPointerCancel={finishDrag}
      onKeyDown={handleKeyDown}
      className={`group/scrub relative flex select-none items-center touch-none outline-none ${
        isEdge
          ? 'h-4 focus-visible:ring-1 focus-visible:ring-ft-border-strong'
          : 'h-5 rounded-full focus-visible:ring-1 focus-visible:ring-white/40'
      } ${disabled ? 'cursor-default opacity-45' : 'cursor-pointer'} ${className}`}
    >
      {/* Frosted glass preview tooltip */}
      {tooltipMounted && formatTooltip && (
        <div
          className={`pointer-events-none absolute bottom-full z-40 rounded-lg border px-2.5 py-1 text-ft-meta font-medium tabular-nums shadow-ft-popover backdrop-blur-xl whitespace-nowrap ${
            tooltipExiting ? 'ft-tooltip-exit' : 'ft-tooltip-enter'
          } ${
            isEdge
              ? 'mb-1.5 border-ft-border-strong bg-ft-popover text-ft-primary'
              : 'mb-2 border-white/15 bg-zinc-900/90 text-zinc-100'
          }`}
          style={{ left: `${lastTooltipRef.current.pct}%` }}
        >
          {formatTooltip(lastTooltipRef.current.value)}
        </div>
      )}

      {/* Track bar */}
      <div
        className={`relative w-full overflow-hidden transition-transform duration-150 ease-[cubic-bezier(0.22,1,0.36,1)] ${
          isEdge ? 'h-[2px] rounded-none' : 'h-1 rounded-full'
        } ${resolvedTrackBg}`}
        style={{
          transform: isEdge
            ? active
              ? 'scaleY(2.5)'
              : 'scaleY(1)'
            : active
              ? 'scaleY(1.5)'
              : 'scaleY(1)',
        }}
      >
        <div
          className={`h-full w-full origin-left will-change-transform ${isEdge ? 'rounded-r-full' : 'rounded-full'} ${resolvedFill}`}
          style={{ transform: `scaleX(${Math.max(0, Math.min(1, pct / 100))})` }}
        />
      </div>

      {/* Custom thumb dot */}
      <div
        aria-hidden="true"
        className={`pointer-events-none absolute top-1/2 h-3 w-3 -translate-x-1/2 -translate-y-1/2 rounded-full shadow-[0_1px_5px_rgba(0,0,0,0.45)] transition-transform duration-150 ease-[cubic-bezier(0.22,1,0.36,1)] ${resolvedThumb}`}
        style={{
          left: `${pct}%`,
          transform: `translate(-50%, -50%) scale(${dragging ? 1.18 : active ? 1 : 0})`,
        }}
      />
    </div>
  );
};

export default ScrubBar;
