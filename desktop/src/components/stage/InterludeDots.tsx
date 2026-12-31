import { useT, type MessageKey } from '../../i18n';
import { useEffect, useMemo, useRef } from 'react';
import {
  computeInterludeDotFills,
  easeInterludeDotFill,
  getInterludeDotSeekTargets,
  type InterludeWindow,
} from '../../lib/lyricsEngine';

export interface InterludeDotsProps {
  /** Static 0..1 progress fallback when `interludeWindow` + `getCurrentTimeSec` are omitted. */
  progress?: number;
  /** Optional explicit per-dot fills `[0..1, 0..1, 0..1]`. */
  dotFills?: [number, number, number];
  /** Live canonical interlude window (drives 60fps direct-DOM updates with zero React re-renders). */
  interludeWindow?: InterludeWindow | null;
  /** Returns effective lyric time in seconds (playback position + offset). */
  getCurrentTimeSec?: () => number;
  /** Hold all 3 dots fully illuminated during a natural exit crossfade. */
  holdComplete?: boolean;
  /** Whether the parent stage/window is visible and active. */
  active?: boolean;
  size?: 'sm' | 'md' | 'lg';
  align?: 'left' | 'center' | 'right';
  playing?: boolean;
  interludeStartSec?: number | null;
  interludeEndSec?: number | null;
  onSeekDot?: (timeSec: number) => void;
  className?: string;
}

const DOT_LABELS: MessageKey[] = [
  "跳转到间奏第 1 阶段（1/3 进度）",
  "跳转到间奏第 2 阶段（2/3 进度）",
  "跳转到间奏冲线阶段（100% 达成）",
];

function fallbackFillsFromProgress(progress: number): [number, number, number] {
  const clamped = Math.max(0, Math.min(1, Number.isFinite(progress) ? progress : 0));
  return [
    Math.max(0, Math.min(1, clamped * 3)),
    Math.max(0, Math.min(1, (clamped - 1 / 3) * 3)),
    Math.max(0, Math.min(1, (clamped - 2 / 3) * 3)),
  ];
}

/**
 * FlareTune unified 3-dot interlude indicator (Web `InterludeDots.jsx` & Android `ClassicPlayerLyrics.kt` parity):
 * - 16px (`lg`) dots with 24px gap, 4s smooth breathing (`scale 1 -> 1.05`, paused when playback pauses)
 * - Direct-DOM `--ft-dot-fill` updates at 60fps using canonical 3-stage milestones + Android cubic-bezier easing
 * - Crisp continuous border (`0.30 -> 0.96`), full-circle luminance fill (`0.08 -> 1.0`), and radial halo glow
 * - Generous `::after` hit area with zero negative margins so the leftmost dot never clips.
 */
export function InterludeDots({
  progress = 0,
  dotFills,
  interludeWindow = null,
  getCurrentTimeSec,
  holdComplete = false,
  active = true,
  size = 'lg',
  align = 'left',
  playing = true,
  interludeStartSec = null,
  interludeEndSec = null,
  onSeekDot,
  className = '',
}: InterludeDotsProps) {
  const translate = useT();
  const dotRefs = useRef<Array<HTMLSpanElement | null>>([]);
  const getTimeRef = useRef(getCurrentTimeSec);
  getTimeRef.current = getCurrentTimeSec;

  const resolvedWindow = useMemo<InterludeWindow | null>(() => {
    if (interludeWindow) return interludeWindow;
    if (
      interludeStartSec != null &&
      interludeEndSec != null &&
      Number.isFinite(interludeStartSec) &&
      Number.isFinite(interludeEndSec) &&
      interludeEndSec > interludeStartSec
    ) {
      return {
        kind: 'between-lines',
        basis: 'source',
        startSec: interludeStartSec,
        endSec: interludeEndSec,
        durationSec: interludeEndSec - interludeStartSec,
      };
    }
    return null;
  }, [interludeWindow, interludeStartSec, interludeEndSec]);

  // Apply eased fill values directly to DOM CSS custom properties (zero React re-renders per frame)
  useEffect(() => {
    const applyFills = (rawFills: [number, number, number]) => {
      for (let i = 0; i < 3; i += 1) {
        const el = dotRefs.current[i];
        if (!el) continue;
        const eased = holdComplete ? 1 : easeInterludeDotFill(rawFills[i]);
        el.style.setProperty('--ft-dot-fill', eased.toFixed(4));
        el.dataset.fillState =
          eased >= 0.999 ? 'complete' : eased > 0.001 ? 'filling' : 'pending';
      }
    };

    if (holdComplete) {
      applyFills([1, 1, 1]);
      return;
    }

    if (resolvedWindow && getTimeRef.current) {
      const sample = () => {
        const t = getTimeRef.current ? getTimeRef.current() : resolvedWindow.startSec;
        applyFills(computeInterludeDotFills(t, resolvedWindow));
      };
      sample();
      if (!active || !playing) return;

      let rafId = 0;
      const tick = () => {
        sample();
        rafId = requestAnimationFrame(tick);
      };
      rafId = requestAnimationFrame(tick);
      return () => cancelAnimationFrame(rafId);
    }

    applyFills(dotFills ?? fallbackFillsFromProgress(progress));
  }, [active, playing, holdComplete, resolvedWindow, dotFills, progress]);

  const dotSizeClass =
    size === 'lg' ? 'h-4 w-4' : size === 'sm' ? 'h-2 w-2' : 'h-3 w-3';
  const gapClass =
    size === 'lg' ? 'gap-6' : size === 'sm' ? 'gap-2.5' : 'gap-4';

  const seekTargets = getInterludeDotSeekTargets(resolvedWindow);
  const canSeek = Boolean(typeof onSeekDot === 'function' && seekTargets && active && !holdComplete);

  const initialFills: [number, number, number] = holdComplete
    ? [1, 1, 1]
    : resolvedWindow && getCurrentTimeSec
      ? computeInterludeDotFills(getCurrentTimeSec(), resolvedWindow)
      : dotFills ?? fallbackFillsFromProgress(progress);

  const stopProp = (e: React.SyntheticEvent) => {
    e.stopPropagation();
  };

  return (
    <div
      data-playing={active && playing && !holdComplete ? 'true' : 'false'}
      data-align={align}
      className={`ft-interlude-dots py-1.5 ${gapClass} ${className}`}
      aria-label={translate("间奏中")}
      role="status"
      onClick={stopProp}
      onMouseDown={stopProp}
      onPointerDown={stopProp}
    >
      {[0, 1, 2].map((idx) => {
        const initEased = holdComplete ? 1 : easeInterludeDotFill(initialFills[idx]);
        const dotEl = (
          <span
            ref={(el) => {
              dotRefs.current[idx] = el;
            }}
            className="ft-interlude-dot"
            aria-hidden="true"
            data-fill-state={
              initEased >= 0.999 ? 'complete' : initEased > 0.001 ? 'filling' : 'pending'
            }
            style={{ ['--ft-dot-fill' as string]: initEased.toFixed(4) }}
          >
            <span className="ft-interlude-dot__fill" />
          </span>
        );

        if (!canSeek) {
          return (
            <span key={idx} className={`relative inline-flex items-center justify-center ${dotSizeClass}`}>
              {dotEl}
            </span>
          );
        }

        return (
          <button
            key={idx}
            type="button"
            aria-label={translate(DOT_LABELS[idx])}
            title={translate(DOT_LABELS[idx])}
            onClick={(e) => {
              e.stopPropagation();
              e.preventDefault();
              if (onSeekDot && seekTargets) {
                onSeekDot(seekTargets[idx]);
              }
            }}
            onMouseDown={stopProp}
            onPointerDown={stopProp}
            className={`ft-interlude-dot-btn focus:outline-none focus-visible:ring-2 focus-visible:ring-white/60 ${dotSizeClass}`}
          >
            {dotEl}
          </button>
        );
      })}
    </div>
  );
}
