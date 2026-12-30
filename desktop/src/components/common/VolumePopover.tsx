import { useT } from '../../i18n';
import React, { useCallback, useEffect, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import { Volume1, Volume2, VolumeX } from 'lucide-react';
import { VOLUME_STEP } from '../../core/shortcuts';
import { usePresence } from '../../hooks/usePresence';

export interface VolumePopoverProps {
  volume: number;
  muted: boolean;
  onChangeVolume: (next: number) => void;
  onToggleMute: () => void;
}

/**
 * Minimalist icon-only volume trigger with a vertical frosted glass popover:
 * - Hover or click (touch-friendly) pops up vertical volume bar
 * - Supports mouse wheel (`onWheel`) on both trigger icon & popover panel
 * - Supports smooth pointer / touch dragging on the vertical track
 * - Click icon to mute / unmute
 * - Smooth enter/exit via `usePresence`
 */
export const VolumePopover: React.FC<VolumePopoverProps> = ({
  volume,
  muted,
  onChangeVolume,
  onToggleMute,
}) => {
  const translate = useT();
  const [open, setOpen] = useState(false);
  const [coords, setCoords] = useState({ left: 0, bottom: 0 });
  const [dragging, setDragging] = useState(false);

  const buttonRef = useRef<HTMLButtonElement | null>(null);
  const panelRef = useRef<HTMLDivElement | null>(null);
  const trackRef = useRef<HTMLDivElement | null>(null);
  const closeTimerRef = useRef<number | null>(null);
  const draggingRef = useRef(false);

  const { mounted, exiting } = usePresence(open, 140);

  const effectiveVol = muted ? 0 : Math.max(0, Math.min(1, volume));
  const pct = Math.round(effectiveVol * 100);

  const updateCoords = useCallback(() => {
    const el = buttonRef.current;
    if (!el) return;
    const rect = el.getBoundingClientRect();
    setCoords({
      left: rect.left + rect.width / 2,
      bottom: window.innerHeight - rect.top + 10,
    });
  }, []);

  const cancelClose = useCallback(() => {
    if (closeTimerRef.current !== null) {
      window.clearTimeout(closeTimerRef.current);
      closeTimerRef.current = null;
    }
  }, []);

  const openPanel = useCallback(() => {
    cancelClose();
    updateCoords();
    setOpen(true);
  }, [cancelClose, updateCoords]);

  const scheduleClose = useCallback(
    (delay = 220) => {
      cancelClose();
      closeTimerRef.current = window.setTimeout(() => {
        closeTimerRef.current = null;
        if (draggingRef.current) return;
        setOpen(false);
      }, delay);
    },
    [cancelClose]
  );

  useEffect(() => {
    return () => cancelClose();
  }, [cancelClose]);

  // Close on outside click or Escape
  useEffect(() => {
    if (!open) return;
    const handleOutside = (e: MouseEvent) => {
      const target = e.target as Node;
      if (buttonRef.current?.contains(target) || panelRef.current?.contains(target)) {
        return;
      }
      setOpen(false);
    };
    const handleKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false);
    };
    const handleResize = () => updateCoords();
    window.addEventListener('mousedown', handleOutside);
    window.addEventListener('keydown', handleKey);
    window.addEventListener('resize', handleResize);
    return () => {
      window.removeEventListener('mousedown', handleOutside);
      window.removeEventListener('keydown', handleKey);
      window.removeEventListener('resize', handleResize);
    };
  }, [open, updateCoords]);

  const handleWheel = (e: React.WheelEvent) => {
    e.preventDefault();
    e.stopPropagation();
    const delta = e.deltaY < 0 ? VOLUME_STEP : -VOLUME_STEP;
    const base = muted ? 0 : volume;
    const next = Math.max(0, Math.min(1, Math.round((base + delta) * 100) / 100));
    onChangeVolume(next);
    openPanel();
    scheduleClose(1600);
  };

  const handleButtonClick = (e: React.MouseEvent<HTMLButtonElement>) => {
    e.stopPropagation();
    // Clicking the icon always toggles mute right away (matching its aria-label);
    // also open the popover so touch users still get the slider on first tap.
    onToggleMute();
    openPanel();
    if (!open) {
      scheduleClose(2800);
    }
  };

  const computeVolFromClientY = useCallback((clientY: number): number => {
    const el = trackRef.current;
    if (!el) return effectiveVol;
    const rect = el.getBoundingClientRect();
    if (rect.height <= 0) return effectiveVol;
    const ratio = 1 - (clientY - rect.top) / rect.height;
    return Math.max(0, Math.min(1, Math.round(ratio * 100) / 100));
  }, [effectiveVol]);

  const handleTrackPointerDown = (e: React.PointerEvent<HTMLDivElement>) => {
    if (e.button !== 0) return;
    e.preventDefault();
    e.stopPropagation();
    cancelClose();
    draggingRef.current = true;
    setDragging(true);
    e.currentTarget.setPointerCapture(e.pointerId);
    onChangeVolume(computeVolFromClientY(e.clientY));
  };

  const handleTrackPointerMove = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingRef.current) return;
    onChangeVolume(computeVolFromClientY(e.clientY));
  };

  const handleTrackPointerUp = (e: React.PointerEvent<HTMLDivElement>) => {
    if (!draggingRef.current) return;
    draggingRef.current = false;
    setDragging(false);
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
  };

  const handleTrackKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    const base = muted ? 0 : volume;
    if (e.key === 'ArrowUp' || e.key === 'ArrowRight') {
      e.preventDefault();
      onChangeVolume(Math.min(1, Math.round((base + VOLUME_STEP) * 100) / 100));
    } else if (e.key === 'ArrowDown' || e.key === 'ArrowLeft') {
      e.preventDefault();
      onChangeVolume(Math.max(0, Math.round((base - VOLUME_STEP) * 100) / 100));
    }
  };

  const Icon = effectiveVol === 0 ? VolumeX : effectiveVol < 0.5 ? Volume1 : Volume2;

  return (
    <div
      className="relative flex items-center justify-center"
      onMouseEnter={openPanel}
      onMouseLeave={() => scheduleClose(240)}
      onWheel={handleWheel}
    >
      <button
        ref={buttonRef}
        type="button"
        onClick={handleButtonClick}
        aria-label={effectiveVol === 0 ? translate("取消静音") : translate("静音")}
        aria-expanded={open}
        title={
          open
            ? effectiveVol === 0
              ? translate("点击取消静音")
              : translate("点击静音")
            : translate("音量 {p0}%（悬停或滚轮调节）", { p0: (pct) })
        }
        className={`flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.94] ${
          open
            ? 'bg-ft-active text-ft-primary'
            : 'text-ft-primary/75 hover:bg-ft-hover hover:text-ft-primary'
        }`}
      >
        <span key={effectiveVol === 0 ? 'muted' : 'unmuted'} className="ft-icon-pop inline-flex">
          <Icon className="h-[19px] w-[19px]" strokeWidth={2.2} />
        </span>
      </button>

      {mounted &&
        typeof document !== 'undefined' &&
        createPortal(
          <div
            ref={panelRef}
            style={{
              position: 'fixed',
              left: `${coords.left}px`,
              bottom: `${coords.bottom}px`,
              transform: 'translateX(-50%)',
            }}
            onMouseEnter={cancelClose}
            onMouseLeave={() => scheduleClose(220)}
            onWheel={handleWheel}
            onClick={(e) => e.stopPropagation()}
            className="z-[90] select-none"
          >
            <div
              className={`flex w-10 flex-col items-center rounded-2xl border border-ft-border-strong bg-ft-popover py-3 shadow-ft-popover backdrop-blur-2xl ${
                exiting ? 'ft-popover-exit pointer-events-none' : 'ft-popover-enter'
              }`}
            >
              <span className="mb-2.5 text-ft-meta font-medium tabular-nums text-ft-primary">
                {pct}
              </span>

              {/* Vertical interactive scrub track */}
              <div
                ref={trackRef}
                role="slider"
                tabIndex={0}
                aria-label={translate("音量")}
                aria-orientation="vertical"
                aria-valuemin={0}
                aria-valuemax={100}
                aria-valuenow={pct}
                onPointerDown={handleTrackPointerDown}
                onPointerMove={handleTrackPointerMove}
                onPointerUp={handleTrackPointerUp}
                onPointerCancel={handleTrackPointerUp}
                onKeyDown={handleTrackKeyDown}
                className="relative flex h-24 w-6 cursor-pointer touch-none items-center justify-center outline-none"
              >
                {/* Rail (GPU scaleY, zero layout-height transition lag during drag) */}
                <div className="relative h-full w-1.5 overflow-hidden rounded-full bg-ft-track">
                  <div
                    className={`h-full w-full origin-bottom rounded-full bg-ft-track-fill will-change-transform ${
                      dragging ? '' : 'transition-transform duration-75 ease-out'
                    }`}
                    style={{ transform: `scaleY(${effectiveVol})` }}
                  />
                </div>

                {/* Thumb dot (pure GPU translate3d along the 96px rail, instant tracking while dragging) */}
                <div
                  aria-hidden="true"
                  className={`pointer-events-none absolute bottom-0 left-1/2 h-3 w-3 rounded-full bg-ft-accent shadow-[0_1px_5px_rgba(0,0,0,0.4)] will-change-transform ${
                    dragging ? '' : 'transition-transform duration-100 ease-out'
                  }`}
                  style={{
                    transform: `translate3d(-50%, ${-(effectiveVol * 96 - 6)}px, 0) scale(${dragging ? 1.2 : 1})`,
                  }}
                />
              </div>
            </div>
          </div>,
          document.body
        )}
    </div>
  );
};

export default VolumePopover;
