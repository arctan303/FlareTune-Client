import { useLocale, t as translate } from '../../i18n';
import {
  useCallback,
  useEffect,
  useMemo,
  useRef,
  useState,
  type CSSProperties,
  type MouseEvent as ReactMouseEvent,
} from 'react';
import {
  Lock,
  Pause,
  Play,
  RefreshCw,
  Settings,
  SkipBack,
  SkipForward,
  Unlock,
  X,
} from 'lucide-react';
import { LogicalSize } from '@tauri-apps/api/dpi';
import { getCurrentWindow } from '@tauri-apps/api/window';
import {
  emitMediaKeyAction,
  isTauriRuntime,
  listenLyricsSync,
  listenLyricsTextHover,
  listenLyricsUnlockHover,
  listenLyricsWindowState,
  lyricsWindowGetState,
  lyricsWindowSetClickThrough,
  lyricsWindowSetHitRects,
  lyricsWindowToggle,
  openMainLyricsSettings,
  requestLyricsSync,
  retryLyricsSync,
  windowStartDragging,
  windowStartResizeDragging,
  type WindowResizeDirection,
} from '../../lib/ipc';
import {
  computeInterludeDotFills,
  easeInterludeDotFill,
  type InterludeWindow,
} from '../../lib/lyricsEngine';
import {
  LYRICS_COLOR_PRESETS,
  LYRICS_FONT_FAMILY,
  LYRICS_PRIMARY_STROKE_COLOR,
  LYRICS_SECONDARY_STROKE_COLOR,
  useLyricsSettingsStore,
  type LyricsColorPresetId,
} from '../../stores/lyricsSettingsStore';
import { toastError } from '../../stores/toastStore';
import type { LyricsSyncEvent, LyricWord } from '../../types/ipc';

const DEFAULT_SYNC: LyricsSyncEvent = {
  trackId: null,
  title: 'FlareTune',
  artist: '',
  isPlaying: false,
  syncMode: 'none',
  lineIndex: -1,
  text: '',
  translation: null,
  nextText: null,
  nextNextText: null,
  lineProgress: 0,
  activeWordIndex: -1,
  wordProgress: 0,
  isInterlude: false,
  interludeKind: null,
  interludeProgress: 0,
  positionSec: 0,
  timestampMs: 0,
  lineStartSec: null,
  lineEndSec: null,
  interludeStartSec: null,
  interludeEndSec: null,
};

function clamp01(v: number): number {
  if (!Number.isFinite(v)) return 0;
  return Math.max(0, Math.min(1, v));
}

const MIN_LYRICS_FONT_SIZE = 18;
const MAX_LYRICS_FONT_SIZE = 52;

function computeIdealWindowHeight(fontSize: number, twoRows: boolean): number {
  // Top 36px reserved for hover toolbar / dedicated interlude countdown row,
  // plus comfortable room for 1 or 2 equal-size lyric rows.
  const raw = twoRows ? 58 + fontSize * 2.52 : 50 + fontSize * 1.35;
  return Math.max(94, Math.round(raw));
}

function computeFontSizeFromHeight(height: number, twoRows: boolean): number {
  const raw = twoRows ? (height - 58) / 2.52 : (height - 50) / 1.35;
  return Math.max(MIN_LYRICS_FONT_SIZE, Math.min(MAX_LYRICS_FONT_SIZE, Math.round(raw)));
}

type HorizontalAlign = 'left' | 'center' | 'right';

const BASE_PRIMARY_STROKE_STYLE: CSSProperties = {
  WebkitTextStroke: `2.2px ${LYRICS_PRIMARY_STROKE_COLOR}`,
  paintOrder: 'stroke fill',
  textShadow: '0 1px 2px rgba(0, 0, 0, 0.22)',
};

const SECONDARY_STROKE_STYLE: CSSProperties = {
  WebkitTextStroke: `1.5px ${LYRICS_SECONDARY_STROKE_COLOR}`,
  paintOrder: 'stroke fill',
  textShadow: '0 1px 1.5px rgba(0, 0, 0, 0.16)',
};

function buildActiveFillStyle(
  colorPreset: LyricsColorPresetId,
  activeColor: string
): CSSProperties {
  if (colorPreset !== 'custom') {
    const preset = LYRICS_COLOR_PRESETS[colorPreset];
    if (preset?.activeGradient) {
      return {
        backgroundImage: preset.activeGradient,
        WebkitBackgroundClip: 'text',
        backgroundClip: 'text',
        color: 'transparent',
        WebkitTextFillColor: 'transparent',
      };
    }
  }
  return { color: activeColor };
}

function resolveDotAccentBackground(colorPreset: LyricsColorPresetId, activeColor: string): string {
  if (colorPreset !== 'custom') {
    const preset = LYRICS_COLOR_PRESETS[colorPreset];
    if (preset?.swatch) return preset.swatch;
  }
  return activeColor;
}

const SINGLE_PASS_LEAD_IN = 0.08;
const SINGLE_PASS_TAIL_HOLD = 0.92;

function computeSinglePassScrollOffsetPx(progress: number, maxScrollPx: number): number {
  if (maxScrollPx <= 0) return 0;
  const span = SINGLE_PASS_TAIL_HOLD - SINGLE_PASS_LEAD_IN;
  const t = clamp01((clamp01(progress) - SINGLE_PASS_LEAD_IN) / span);
  return t * maxScrollPx;
}

function buildEdgeFadeMaskStyle(
  scrollOffsetPx: number,
  overflowPx: number
): CSSProperties | undefined {
  if (overflowPx <= 0) return undefined;
  const leftFaded = scrollOffsetPx > 1;
  const rightFaded = scrollOffsetPx < overflowPx - 1;
  if (!leftFaded && !rightFaded) return undefined;
  const leftStop = leftFaded ? 'transparent 0%, black 4%' : 'black 0%';
  const rightStop = rightFaded ? 'black 96%, transparent 100%' : 'black 100%';
  const mask = `linear-gradient(90deg, ${leftStop}, ${rightStop})`;
  return {
    maskImage: mask,
    WebkitMaskImage: mask,
  };
}

function useHorizontalOverflow<T extends HTMLElement>(deps: ReadonlyArray<unknown>) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const contentRef = useRef<T | null>(null);
  const [overflowPx, setOverflowPx] = useState(0);

  const measureOverflow = useCallback(() => {
    const container = containerRef.current;
    const content = contentRef.current;
    if (!container || !content) return;
    const diff = Math.ceil(content.scrollWidth - container.clientWidth);
    setOverflowPx(diff > 2 ? diff : 0);
  }, []);

  useEffect(() => {
    measureOverflow();
    const container = containerRef.current;
    const content = contentRef.current;
    if (typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(() => measureOverflow());
    if (container) ro.observe(container);
    if (content) ro.observe(content);
    return () => ro.disconnect();
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [measureOverflow, ...deps]);

  return { containerRef, contentRef, overflowPx };
}

interface DesktopLyricRowProps {
  text: string;
  /** Stable key identifying the lyric line (e.g. `trackId:lineIndex`).
   *  When a waiting preview row becomes active, its `rowKey` stays unchanged so it
   *  illuminates/sweeps smoothly in place with zero remount flash or size jump. */
  rowKey: string;
  isActive: boolean;
  /** True ONLY when `syncMode === 'word'` and valid per-word timings are present.
   *  Line-synced lyrics (`syncMode === 'line'`) NEVER use fake character sweep. */
  isWordSynced: boolean;
  words?: LyricWord[];
  currentTimeSec: number;
  scrollProgress: number;
  fontSize: number;
  colorPreset: LyricsColorPresetId;
  activeColor: string;
  inactiveColor: string;
  align: HorizontalAlign;
}

/**
 * Unified desktop lyric line renderer (Kugou / QQ Music desktop lyrics style):
 * - True word-synced (`syncMode === 'word'` + valid `words`): 60fps per-word karaoke sweep
 *   with separated charcoal stroke (drawn once) + fill-only active overlay.
 * - Line-synced (`syncMode === 'line'`): whole active line illuminated uniformly in the
 *   active color/gradient (NEVER faking a linear left-to-right sweep!).
 * - Inactive / upcoming preview row: same fontSize in `inactiveColor`, seamlessly transitioning
 *   in place when its turn arrives with zero remount flicker.
 */
function DesktopLyricRow({
  text,
  rowKey,
  isActive,
  isWordSynced,
  words,
  currentTimeSec,
  scrollProgress,
  fontSize,
  colorPreset,
  activeColor,
  inactiveColor,
  align,
}: DesktopLyricRowProps) {
  useLocale();
  const { containerRef, contentRef, overflowPx } = useHorizontalOverflow<HTMLDivElement>([
    text,
    words,
    fontSize,
    rowKey,
  ]);

  const scrollOffsetPx = isActive ? computeSinglePassScrollOffsetPx(scrollProgress, overflowPx) : 0;

  const activeFillStyle = useMemo(
    () => buildActiveFillStyle(colorPreset, activeColor),
    [colorPreset, activeColor]
  );

  const justifyClass =
    overflowPx > 0
      ? 'justify-start'
      : align === 'left'
        ? 'justify-start'
        : align === 'right'
          ? 'justify-end'
          : 'justify-center';

  const renderWordSweep = isActive && isWordSynced && Boolean(words && words.length > 0);
  const displayContent = text || '\u00A0';

  return (
    <div
      ref={containerRef}
      data-lyric-active={isActive ? 'true' : 'false'}
      data-lyric-render-mode={renderWordSweep ? 'word' : isActive ? 'line-active' : 'line-inactive'}
      className={`relative flex w-full overflow-hidden px-1 py-0.5 ${justifyClass}`}
      style={buildEdgeFadeMaskStyle(scrollOffsetPx, overflowPx)}
    >
      <div key={rowKey} data-lyrics-hit={text.trim() ? 'true' : undefined} className="ft-lyric-line-enter shrink-0 px-3">
        <div
          ref={contentRef}
          className={`inline-flex shrink-0 whitespace-nowrap leading-[1.24] tracking-normal will-change-transform transition-opacity duration-200 ${
            isActive ? 'opacity-100' : 'opacity-[0.9]'
          }`}
          style={{
            fontFamily: LYRICS_FONT_FAMILY,
            fontSize: `${fontSize}px`,
            fontWeight: 700,
            transform: overflowPx > 0 ? `translate3d(${-scrollOffsetPx}px, 0, 0)` : undefined,
          }}
        >
          {renderWordSweep ? (
            words!.map((word, idx) => {
              const wordPct =
                currentTimeSec <= word.startTime
                  ? 0
                  : currentTimeSec >= word.endTime
                    ? 100
                    : clamp01(
                        (currentTimeSec - word.startTime) /
                          Math.max(0.016, word.endTime - word.startTime)
                      ) * 100;
              const roundedPct = Math.round(wordPct * 10) / 10;

              return (
                <span key={idx} className="relative inline-block whitespace-pre">
                  <span style={{ ...BASE_PRIMARY_STROKE_STYLE, color: inactiveColor }}>
                    {word.text}
                  </span>
                  {roundedPct > 0 && (
                    <span
                      aria-hidden="true"
                      className="pointer-events-none absolute inset-0 whitespace-pre"
                      style={{
                        ...activeFillStyle,
                        clipPath: `inset(-2px ${Math.max(0, 100 - roundedPct)}% -2px -2px)`,
                      }}
                    >
                      {word.text}
                    </span>
                  )}
                </span>
              );
            })
          ) : (
            <span className="relative inline-block whitespace-pre">
              <span style={{ ...BASE_PRIMARY_STROKE_STYLE, color: inactiveColor }}>
                {displayContent}
              </span>
              {text && (
                <span
                  aria-hidden="true"
                  className={`pointer-events-none absolute inset-0 whitespace-pre transition-opacity duration-200 ${
                    isActive ? 'opacity-100' : 'opacity-0'
                  }`}
                  style={activeFillStyle}
                >
                  {displayContent}
                </span>
              )}
            </span>
          )}
        </div>
      </div>
    </div>
  );
}

interface DesktopInterludeCountdownProps {
  visible: boolean;
  playing: boolean;
  fills: [number, number, number];
  align: HorizontalAlign;
  colorPreset: LyricsColorPresetId;
  activeColor: string;
}

/**
 * Dedicated independent-row Kugou-style 3-dot interlude countdown for desktop lyrics:
 * - Never replaces any lyric line (lives cleanly in its own top row above the lyrics).
 * - Counts down by smoothly extinguishing dots left-to-right (3 -> 2 -> 1 -> 0) before vocal entry.
 * - Matches the user's active lyric color with a crisp dark rim & shadow so it stays sharp on
 *   both light and dark desktop wallpapers.
 */
function DesktopInterludeCountdown({
  visible,
  playing,
  fills,
  align,
  colorPreset,
  activeColor,
}: DesktopInterludeCountdownProps) {
  useLocale();
  const accentBg = useMemo(
    () => resolveDotAccentBackground(colorPreset, activeColor),
    [colorPreset, activeColor]
  );

  const posClass =
    align === 'left' ? 'left-10' : align === 'right' ? 'right-10' : 'left-1/2 -translate-x-1/2';

  return (
    <div
      data-testid="desktop-interlude-countdown"
      aria-hidden={!visible}
      className={`pointer-events-none absolute top-2.5 z-20 transition-[opacity,transform] duration-300 ease-[cubic-bezier(0.22,1,0.36,1)] ${posClass} ${
        visible ? 'scale-100 opacity-100' : 'scale-95 opacity-0'
      }`}
    >
      <div
        data-playing={visible && playing ? 'true' : 'false'}
        data-lyrics-hit={visible ? 'true' : undefined}
        className={`ft-desktop-interlude-dots px-1.5 py-0.5 ${
          visible ? 'pointer-events-auto' : 'pointer-events-none'
        }`}
        aria-label={visible ? translate("间奏倒计时") : undefined}
        role={visible ? 'status' : undefined}
      >
        {[0, 1, 2].map((idx) => {
          const consumed = easeInterludeDotFill(fills[idx]);
          // Kugou countdown: starts lit (1.0) and smoothly extinguishes left-to-right (1 -> 0)
          const remaining = clamp01(1 - consumed);
          const dotOpacity = 0.1 + 0.9 * remaining;
          const dotScale = 0.55 + 0.45 * remaining;

          return (
            <span
              key={idx}
              aria-hidden="true"
              className="block h-[9px] w-[9px] rounded-full will-change-transform"
              style={{
                background: accentBg,
                opacity: dotOpacity,
                transform: `scale(${dotScale.toFixed(3)})`,
                boxShadow: `0 0 0 1.4px rgba(24, 24, 27, ${(0.25 + 0.55 * remaining).toFixed(2)}), 0 1px 3px rgba(0, 0, 0, ${(0.18 + 0.34 * remaining).toFixed(2)})`,
              }}
            />
          );
        })}
      </div>
    </div>
  );
}

interface ProgressSyncedLineProps {
  text: string;
  lineKey: string;
  progress: number;
  fontSize: number;
  color: string;
  strokeStyle: CSSProperties;
  align: HorizontalAlign;
}

/**
 * Single-line progress-synced horizontal scroll renderer for bilingual translations,
 * matching Android's `ProgressSyncedLyricText`.
 */
function ProgressSyncedLine({
  text,
  lineKey,
  progress,
  fontSize,
  color,
  strokeStyle,
  align,
}: ProgressSyncedLineProps) {
  useLocale();
  const { containerRef, contentRef, overflowPx } = useHorizontalOverflow<HTMLSpanElement>([
    text,
    fontSize,
    lineKey,
  ]);

  const scrollOffsetPx = computeSinglePassScrollOffsetPx(progress, overflowPx);

  const justifyClass =
    overflowPx > 0
      ? 'justify-start'
      : align === 'left'
        ? 'justify-start'
        : align === 'right'
          ? 'justify-end'
          : 'justify-center';

  return (
    <div
      ref={containerRef}
      className={`relative flex w-full overflow-hidden px-0.5 py-0.5 ${justifyClass}`}
      style={buildEdgeFadeMaskStyle(scrollOffsetPx, overflowPx)}
    >
      <div key={lineKey} data-lyrics-hit={text.trim() ? 'true' : undefined} className="ft-lyric-line-enter shrink-0 px-3">
        <span
          ref={contentRef}
          className="inline-block shrink-0 whitespace-nowrap font-semibold leading-snug tracking-normal will-change-transform"
          style={{
            fontFamily: LYRICS_FONT_FAMILY,
            fontSize: `${fontSize}px`,
            color,
            ...strokeStyle,
            transform: overflowPx > 0 ? `translate3d(${-scrollOffsetPx}px, 0, 0)` : undefined,
          }}
        >
          {text}
        </span>
      </div>
    </div>
  );
}

const RESIZE_HANDLES: Array<{ dir: WindowResizeDirection; className: string }> = [
  { dir: 'North', className: 'top-0 left-3.5 right-3.5 h-2 cursor-ns-resize' },
  { dir: 'South', className: 'bottom-0 left-3.5 right-3.5 h-2 cursor-ns-resize' },
  { dir: 'West', className: 'left-0 top-3.5 bottom-3.5 w-2 cursor-ew-resize' },
  { dir: 'East', className: 'right-0 top-3.5 bottom-3.5 w-2 cursor-ew-resize' },
  { dir: 'NorthWest', className: 'top-0 left-0 h-3.5 w-3.5 cursor-nwse-resize' },
  { dir: 'NorthEast', className: 'top-0 right-0 h-3.5 w-3.5 cursor-nesw-resize' },
  { dir: 'SouthWest', className: 'bottom-0 left-0 h-3.5 w-3.5 cursor-nesw-resize' },
  { dir: 'SouthEast', className: 'bottom-0 right-0 h-3.5 w-3.5 cursor-nwse-resize' },
];

export function DesktopLyricsView() {
  useLocale();
  const [sync, setSync] = useState<LyricsSyncEvent>(DEFAULT_SYNC);
  const [visible, setVisible] = useState(true);
  const [hovered, setHovered] = useState(false);
  const [locked, setLocked] = useState(false);
  const lockedRef = useRef(locked);
  lockedRef.current = locked;
  const [unlockHovered, setUnlockHovered] = useState(false);
  const [currentTimeSec, setCurrentTimeSec] = useState(0);
  const [retryingLyrics, setRetryingLyrics] = useState(false);

  const resizeIdleTimerRef = useRef<number | null>(null);
  const retryResetTimerRef = useRef<number | null>(null);
  const retryingRef = useRef(false);
  const retryReadyForResultRef = useRef(false);
  const syncAnchorRef = useRef<{ basePosSec: number; receivedPerfMs: number }>({
    basePosSec: 0,
    receivedPerfMs: typeof performance !== 'undefined' ? performance.now() : 0,
  });

  const finishLyricsRetry = useCallback(() => {
    retryingRef.current = false;
    retryReadyForResultRef.current = false;
    if (retryResetTimerRef.current !== null) {
      window.clearTimeout(retryResetTimerRef.current);
      retryResetTimerRef.current = null;
    }
    setRetryingLyrics(false);
  }, []);

  const fontSize = useLyricsSettingsStore((s) => s.fontSize);
  const align = useLyricsSettingsStore((s) => s.align);
  const layout = useLyricsSettingsStore((s) => s.layout);
  const showTranslation = useLyricsSettingsStore((s) => s.showTranslation);
  const colorPreset = useLyricsSettingsStore((s) => s.colorPreset);
  const activeColor = useLyricsSettingsStore((s) => s.activeColor);
  const inactiveColor = useLyricsSettingsStore((s) => s.inactiveColor);
  const opacity = useLyricsSettingsStore((s) => s.opacity);
  const setFontSize = useLyricsSettingsStore((s) => s.setFontSize);

  const hasTwoRows = layout === 'double' || showTranslation;
  const lastWindowHeightRef = useRef<number>(
    typeof window !== 'undefined' ? window.innerHeight : 160
  );
  const programmaticResizeUntilRef = useRef(0);
  const isUserResizingRef = useRef(false);
  const fontSizeRef = useRef(fontSize);
  fontSizeRef.current = fontSize;
  const hasTwoRowsRef = useRef(hasTwoRows);
  hasTwoRowsRef.current = hasTwoRows;

  const syncWindowHeightToIdeal = useCallback((targetFontSize: number, twoRows: boolean) => {
    if (!isTauriRuntime()) return;
    const idealH = computeIdealWindowHeight(targetFontSize, twoRows);
    const curW = Math.max(420, Math.round(window.innerWidth || 960));
    const curH = Math.round(window.innerHeight || 0);
    if (Math.abs(curH - idealH) < 3) return;
    programmaticResizeUntilRef.current = performance.now() + 350;
    lastWindowHeightRef.current = idealH;
    void getCurrentWindow()
      .setSize(new LogicalSize(curW, idealH))
      .catch(() => {});
  }, []);

  // Hydrate window lock state & subscribe to Rust/main events
  useEffect(() => {
    let active = true;
    const unlisteners: Array<() => void> = [];

    void lyricsWindowGetState().then((st) => {
      if (!active) return;
      setVisible(st.visible);
      setLocked(st.clickThrough);
    });

    const register = async () => {
      const u1 = await listenLyricsSync((payload) => {
        if (!active) return;
        const nowPerf = performance.now();
        const latencyComp =
          payload.isPlaying && payload.timestampMs
            ? Math.max(0, Math.min(0.25, (Date.now() - payload.timestampMs) / 1000))
            : 0;
        const basePosSec = (payload.positionSec ?? 0) + latencyComp;
        syncAnchorRef.current = { basePosSec, receivedPerfMs: nowPerf };
        setCurrentTimeSec(basePosSec);
        setSync(payload);
        if (
          retryingRef.current &&
          retryReadyForResultRef.current &&
          payload.lyricsStatus &&
          payload.lyricsStatus !== 'loading'
        ) {
          finishLyricsRetry();
        }
      });
      if (!active) {
        u1();
        return;
      }
      unlisteners.push(u1);

      const u2 = await listenLyricsWindowState((st) => {
        if (!active) return;
        setVisible(st.visible);
        setLocked(st.clickThrough);
        if (!st.visible || st.clickThrough) {
          setHovered(false);
        }
        if (!st.visible || !st.clickThrough) {
          setUnlockHovered(false);
        }
      });
      if (!active) {
        u2();
        return;
      }
      unlisteners.push(u2);

      const u3 = await listenLyricsUnlockHover((ev) => {
        if (active) setUnlockHovered(ev.hovered);
      });
      if (!active) {
        u3();
        return;
      }
      unlisteners.push(u3);

      const u4 = await listenLyricsTextHover((ev) => {
        if (active && !lockedRef.current) {
          setHovered(ev.hovered);
        }
      });
      if (!active) {
        u4();
        return;
      }
      unlisteners.push(u4);

      void requestLyricsSync();
    };

    void register();

    return () => {
      active = false;
      for (const u of unlisteners) u();
    };
  }, [finishLyricsRetry]);

  // Request fresh sync whenever the lyrics window transitions to visible
  useEffect(() => {
    if (visible) {
      void requestLyricsSync();
    }
  }, [visible]);

  // Local 60fps rAF interpolation loop (active ONLY while window is visible & playing)
  useEffect(() => {
    if (!visible || !sync.isPlaying) {
      setCurrentTimeSec(syncAnchorRef.current.basePosSec);
      return;
    }

    let rafId = 0;
    const tick = () => {
      const { basePosSec, receivedPerfMs } = syncAnchorRef.current;
      const elapsedSec = Math.max(0, (performance.now() - receivedPerfMs) / 1000);
      setCurrentTimeSec(basePosSec + elapsedSec);
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);

    return () => {
      cancelAnimationFrame(rafId);
    };
  }, [visible, sync.isPlaying, sync.trackId, sync.lineIndex]);

  const handleTogglePlay = async () => {
    await emitMediaKeyAction('play_pause');
  };

  const handlePrev = async () => {
    await emitMediaKeyAction('prev');
  };

  const handleNext = async () => {
    await emitMediaKeyAction('next');
  };

  // Ask the main window to force-reload lyrics; stay busy until a terminal sync
  // state arrives or the fallback timeout elapses.
  const handleRetryLyrics = async () => {
    if (retryingLyrics || retryingRef.current) return;
    retryingRef.current = true;
    retryReadyForResultRef.current = false;
    setRetryingLyrics(true);
    if (retryResetTimerRef.current !== null) {
      window.clearTimeout(retryResetTimerRef.current);
    }
    retryResetTimerRef.current = window.setTimeout(() => {
      retryResetTimerRef.current = null;
      retryingRef.current = false;
      retryReadyForResultRef.current = false;
      setRetryingLyrics(false);
    }, 9000);
    try {
      const sent = await retryLyricsSync();
      if (!sent) {
        finishLyricsRetry();
        return;
      }
      retryReadyForResultRef.current = true;
    } catch (err) {
      toastError(err, "重试加载歌词失败");
      finishLyricsRetry();
    }
  };

  useEffect(
    () => () => {
      retryingRef.current = false;
      if (retryResetTimerRef.current !== null) {
        window.clearTimeout(retryResetTimerRef.current);
        retryResetTimerRef.current = null;
      }
    },
    []
  );

  const handleSetLocked = async (enabled: boolean) => {
    setLocked(enabled);
    if (enabled) {
      setHovered(false);
    } else {
      setUnlockHovered(false);
    }
    try {
      await lyricsWindowSetClickThrough({ enabled });
    } catch (err) {
      // Roll the toggle back so the visible lock state never lies about click-through.
      setLocked(!enabled);
      if (enabled) {
        setUnlockHovered(false);
      } else {
        setHovered(false);
      }
      toastError(err, enabled ? '开启鼠标穿透失败' : '解除鼠标穿透失败');
    }
  };

  // Keep window height tightly hugging toolbar/countdown + lyrics when fontSize or row count changes
  useEffect(() => {
    if (visible && !isUserResizingRef.current) {
      syncWindowHeightToIdeal(fontSize, hasTwoRows);
    }
  }, [fontSize, hasTwoRows, visible, syncWindowHeightToIdeal]);

  const markResizing = useCallback(() => {
    if (resizeIdleTimerRef.current !== null) {
      window.clearTimeout(resizeIdleTimerRef.current);
    }
    resizeIdleTimerRef.current = window.setTimeout(() => {
      isUserResizingRef.current = false;
      resizeIdleTimerRef.current = null;
      const maxIdealH = computeIdealWindowHeight(MAX_LYRICS_FONT_SIZE, hasTwoRowsRef.current);
      if (window.innerHeight > maxIdealH + 8) {
        syncWindowHeightToIdeal(fontSizeRef.current, hasTwoRowsRef.current);
      }
    }, 260);
  }, [syncWindowHeightToIdeal]);

  const handleClose = async () => {
    setVisible(false);
    setHovered(false);
    setUnlockHovered(false);
    await lyricsWindowToggle({ visible: false });
  };

  const handleBackgroundMouseDown = (e: ReactMouseEvent<HTMLElement>) => {
    if (locked || e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, [data-no-drag="true"]')) return;
    markResizing();
    void windowStartDragging().finally(() => markResizing());
  };

  // Compute interpolated line progress (used ONLY for overflow horizontal scroll & bilingual sync,
  // NEVER for faking character sweep on line-synced lyrics)
  const interpolatedLineProgress = useMemo(() => {
    if (
      sync.lineStartSec != null &&
      sync.lineEndSec != null &&
      sync.lineEndSec > sync.lineStartSec
    ) {
      return clamp01((currentTimeSec - sync.lineStartSec) / (sync.lineEndSec - sync.lineStartSec));
    }
    return clamp01(sync.lineProgress);
  }, [sync.lineStartSec, sync.lineEndSec, sync.lineProgress, currentTimeSec]);

  const isTrueWordSynced = Boolean(sync.syncMode === 'word' && sync.words && sync.words.length > 0);

  // Shared vocal progress (0..1) driving synchronized horizontal scroll for long lines & translations
  const overallProgress = useMemo(() => {
    if (isTrueWordSynced && sync.words && sync.words.length > 0) {
      let totalChars = 0;
      let sungChars = 0;
      for (const w of sync.words) {
        const len = Math.max(1, w.text.length);
        totalChars += len;
        if (currentTimeSec >= w.endTime) {
          sungChars += len;
        } else if (currentTimeSec > w.startTime) {
          const wp = clamp01(
            (currentTimeSec - w.startTime) / Math.max(0.016, w.endTime - w.startTime)
          );
          sungChars += len * wp;
        }
      }
      return totalChars > 0 ? clamp01(sungChars / totalChars) : interpolatedLineProgress;
    }
    return interpolatedLineProgress;
  }, [isTrueWordSynced, sync.words, currentTimeSec, interpolatedLineProgress]);

  const interludeWindow = useMemo<InterludeWindow | null>(() => {
    if (
      !sync.isInterlude ||
      sync.interludeStartSec == null ||
      sync.interludeEndSec == null ||
      sync.interludeEndSec <= sync.interludeStartSec
    ) {
      return null;
    }
    return {
      kind: sync.interludeKind ?? 'between-lines',
      basis: 'source',
      startSec: sync.interludeStartSec,
      endSec: sync.interludeEndSec,
      durationSec: sync.interludeEndSec - sync.interludeStartSec,
    };
  }, [sync.isInterlude, sync.interludeKind, sync.interludeStartSec, sync.interludeEndSec]);

  const interludeDotFills = useMemo<[number, number, number]>(() => {
    if (interludeWindow) {
      return computeInterludeDotFills(currentTimeSec, interludeWindow);
    }
    if (sync.isInterlude) {
      const p = clamp01(sync.interludeProgress);
      return [clamp01(p * 3), clamp01((p - 1 / 3) * 3), clamp01((p - 2 / 3) * 3)];
    }
    return [0, 0, 0];
  }, [interludeWindow, currentTimeSec, sync.isInterlude, sync.interludeProgress]);

  // Keep the bounding backdrop visible during resize gestures and auto-scale
  // font size when the window height changes (width-only resize keeps fontSize).
  useEffect(() => {
    let active = true;
    const handleWindowResize = () => {
      markResizing();
      const h = window.innerHeight;
      if (performance.now() < programmaticResizeUntilRef.current) {
        if (h > 0) lastWindowHeightRef.current = h;
        return;
      }
      if (h <= 0 || Math.abs(h - lastWindowHeightRef.current) < 2) return;
      isUserResizingRef.current = true;
      lastWindowHeightRef.current = h;

      const next = computeFontSizeFromHeight(h, hasTwoRowsRef.current);
      if (next !== fontSizeRef.current) {
        fontSizeRef.current = next;
        setFontSize(next);
      }
    };
    window.addEventListener('resize', handleWindowResize);
    let unlistenResize: (() => void) | null = null;
    if (isTauriRuntime()) {
      void getCurrentWindow()
        .onResized(() => {
          if (active) markResizing();
        })
        .then((fn) => {
          if (active) unlistenResize = fn;
          else fn();
        })
        .catch(() => {});
    }
    return () => {
      active = false;
      window.removeEventListener('resize', handleWindowResize);
      unlistenResize?.();
      if (resizeIdleTimerRef.current !== null) {
        window.clearTimeout(resizeIdleTimerRef.current);
        resizeIdleTimerRef.current = null;
      }
    };
  }, [markResizing, setFontSize]);

  // Hover expansion/collapse is driven solely by Rust's Win32 cursor watcher
  // (lyrics://text-hover) so clicks, drags, resizes, and window blur never flicker it off.
  const isUnlockedActive = hovered;

  // Periodically report visible lyric hit rectangles (logical px + tight 4px pad)
  // for pure WS_EX_TRANSPARENT hit testing in collapsed unlocked mode.
  const lastHitRectsKeyRef = useRef('');
  useEffect(() => {
    if (!visible || locked) {
      if (lastHitRectsKeyRef.current !== '') {
        lastHitRectsKeyRef.current = '';
        void lyricsWindowSetHitRects([]);
      }
      return;
    }

    const pushClippedRect = (
      out: { x: number; y: number; width: number; height: number }[],
      r: DOMRectReadOnly,
      pad: number,
      maxW: number,
      maxH: number
    ) => {
      if (r.width <= 0 || r.height <= 0) return;
      const x = Math.max(0, Math.floor(r.left - pad));
      const y = Math.max(0, Math.floor(r.top - pad));
      const right = maxW > 0 ? Math.min(maxW, Math.ceil(r.right + pad)) : Math.ceil(r.right + pad);
      const bottom = maxH > 0 ? Math.min(maxH, Math.ceil(r.bottom + pad)) : Math.ceil(r.bottom + pad);
      const width = right - x;
      const height = bottom - y;
      if (width > 0 && height > 0) {
        out.push({ x, y, width, height });
      }
    };

    const collectTextRects = (el: HTMLElement): DOMRectReadOnly[] => {
      if (
        typeof document.createRange !== 'function' ||
        typeof document.createTreeWalker !== 'function'
      ) {
        return [];
      }
      const textRects: DOMRectReadOnly[] = [];
      const range = document.createRange();
      if (typeof range.getClientRects !== 'function') {
        range.detach?.();
        return [];
      }
      const walker = document.createTreeWalker(el, NodeFilter.SHOW_TEXT);
      let node: Node | null = walker.nextNode();
      while (node) {
        const value = node.textContent;
        if (value && value.trim().length > 0) {
          const parentEl = node.parentElement;
          // Skip aria-hidden duplicate karaoke overlay spans to avoid duplicate glyph rects.
          if (parentEl && parentEl.getAttribute('aria-hidden') === 'true') {
            node = walker.nextNode();
            continue;
          }
          try {
            range.selectNodeContents(node);
            const clientRects = range.getClientRects();
            for (let i = 0; i < clientRects.length; i++) {
              const cr = clientRects[i];
              if (cr.width > 0 && cr.height > 0) {
                textRects.push(cr);
              }
            }
          } catch {
            // Fall back to element bounding rect if range measurement fails.
          }
        }
        node = walker.nextNode();
      }
      range.detach?.();
      return textRects;
    };

    const collectAndSend = () => {
      const nodes = document.querySelectorAll<HTMLElement>('[data-lyrics-hit="true"]');
      const pad = 4;
      const maxW = window.innerWidth || 0;
      const maxH = window.innerHeight || 0;
      const rects: { x: number; y: number; width: number; height: number }[] = [];
      for (const el of nodes) {
        // Non-text interactive controls (retry button, interlude countdown dots)
        // always use their element box; lyric text elements prefer tight Range glyph boxes.
        const isNonTextControl =
          el.tagName === 'BUTTON' || el.getAttribute('role') === 'status';
        const textRects = isNonTextControl ? [] : collectTextRects(el);
        if (textRects.length > 0) {
          for (const tr of textRects) {
            pushClippedRect(rects, tr, pad, maxW, maxH);
          }
        } else {
          pushClippedRect(rects, el.getBoundingClientRect(), pad, maxW, maxH);
        }
      }
      const key = `${window.devicePixelRatio}|${rects
        .map((r) => `${r.x},${r.y},${r.width},${r.height}`)
        .join(';')}`;
      if (key === lastHitRectsKeyRef.current) return;
      lastHitRectsKeyRef.current = key;
      void lyricsWindowSetHitRects(rects);
    };

    collectAndSend();
    const timer = window.setInterval(collectAndSend, 150);
    return () => {
      window.clearInterval(timer);
    };
  }, [
    visible,
    locked,
    sync.trackId,
    sync.lineIndex,
    sync.text,
    sync.nextText,
    sync.translation,
    sync.isInterlude,
    sync.lyricsStatus,
    layout,
    fontSize,
    align,
    showTranslation,
  ]);
  const showUnlockedChrome = visible && !locked && isUnlockedActive;
  const showTopChrome = showUnlockedChrome || (locked && unlockHovered);
  const containerSurfaceClass = !visible
    ? 'opacity-0 pointer-events-none bg-transparent border-transparent'
    : !locked && isUnlockedActive
      ? 'bg-zinc-950/60 border-white/15 cursor-move'
      : 'bg-transparent border-transparent';

  const hasEmptyState =
    Boolean(sync.trackId) && sync.lineIndex < 0 && !sync.nextText && !sync.isInterlude;
  const emptyStatusLabel = !hasEmptyState
    ? null
    : sync.lyricsStatus === 'not_needed' || sync.lyricsReason === 'instrumental'
      ? translate("纯音乐，请欣赏")
      : sync.lyricsStatus === 'loading'
        ? translate("正在加载歌词…")
        : sync.lyricsStatus === 'error'
          ? translate("歌词加载失败")
          : sync.lyricsStatus === 'not_found'
            ? translate("暂无歌词")
            : null;
  const hasTranslation = Boolean(showTranslation && sync.translation && !emptyStatusLabel);

  const hasSyncedLyrics =
    sync.syncMode !== 'none' &&
    !emptyStatusLabel &&
    (sync.lineIndex >= 0 || Boolean(sync.nextText));

  // Double-line alternating mode stays active throughout intro, singing, AND interludes
  // (never collapsing or replacing a lyric row with interlude dots).
  // Disabled only when bilingual translation occupies the second row or when no synced lyrics exist.
  const isAlternatingDouble = layout === 'double' && !hasTranslation && hasSyncedLyrics;
  const isStaggered = isAlternatingDouble && align === 'staggered';
  const resolvedAlign: HorizontalAlign = align === 'staggered' ? 'center' : align;
  const topAlign: HorizontalAlign = isStaggered ? 'left' : resolvedAlign;
  const bottomAlign: HorizontalAlign = isStaggered ? 'right' : resolvedAlign;
  const alignClassOf = (a: HorizontalAlign) =>
    a === 'left' ? 'text-left' : a === 'right' ? 'text-right' : 'text-center';
  const translationAlignClass = alignClassOf(resolvedAlign);

  const displayText = emptyStatusLabel || sync.text || sync.title || translate("FlareTune 桌面歌词");
  const trackCaption =
    emptyStatusLabel && sync.trackId
      ? sync.artist
        ? `${sync.title} — ${sync.artist}`
        : sync.title
      : null;

  // Compute stable row slots for equal-size Kugou double-line mode:
  // - Intro (lineIndex < 0): Top previews line 0 (inactive), Bottom previews line 1 (inactive),
  //   so line 0 activates smoothly in place with zero row jump when singing begins.
  // - Active even line (0, 2, 4...): Top = active line, Bottom = next line preview.
  // - Active odd line (1, 3, 5...): Top = next line preview, Bottom = active line.
  const trackKey = sync.trackId ?? 'idle';
  const isIntroPreview = sync.lineIndex < 0;
  const isEvenLine = !isIntroPreview && sync.lineIndex % 2 === 0;

  const topRowText = isIntroPreview
    ? sync.nextText || displayText
    : isEvenLine
      ? displayText
      : sync.nextText || '';
  const topRowKey = isIntroPreview
    ? `${trackKey}:0`
    : isEvenLine
      ? `${trackKey}:${sync.lineIndex}`
      : `${trackKey}:${sync.lineIndex + 1}`;
  const topRowActive = !isIntroPreview && isEvenLine;

  const bottomRowText = isIntroPreview
    ? sync.nextNextText || ''
    : !isEvenLine
      ? displayText
      : sync.nextText || '';
  const bottomRowKey = isIntroPreview
    ? `${trackKey}:1`
    : !isEvenLine
      ? `${trackKey}:${sync.lineIndex}`
      : `${trackKey}:${sync.lineIndex + 1}`;
  const bottomRowActive = !isIntroPreview && !isEvenLine;

  const showDesktopCountdown = visible && sync.isInterlude && !showTopChrome && !emptyStatusLabel;

  return (
    <main
      onMouseDown={handleBackgroundMouseDown}
      className={`relative flex h-full w-full select-none flex-col items-center justify-center overflow-visible rounded-xl border px-6 pb-2.5 pt-9 ${
        visible ? 'transition-colors duration-200' : ''
      } ${containerSurfaceClass}`}
    >
      {/* Window Edge & Corner Resize Handles (Unlocked only) */}
      {!locked &&
        RESIZE_HANDLES.map(({ dir, className }) => (
          <div
            key={dir}
            data-no-drag="true"
            onMouseDown={(e) => {
              e.stopPropagation();
              markResizing();
              void windowStartResizeDragging(dir).finally(() => markResizing());
            }}
            className={`absolute z-30 ${className}`}
          />
        ))}

      {/* Subtle corner resize dots visible on hover when unlocked */}
      {showUnlockedChrome && (
        <>
          <span className="pointer-events-none absolute left-2 top-2 h-1.5 w-1.5 rounded-full bg-white/30" />
          <span className="pointer-events-none absolute right-2 top-2 h-1.5 w-1.5 rounded-full bg-white/30" />
          <span className="pointer-events-none absolute bottom-2 left-2 h-1.5 w-1.5 rounded-full bg-white/30" />
          <span className="pointer-events-none absolute bottom-2 right-2 h-1.5 w-1.5 rounded-full bg-white/30" />
        </>
      )}

      {/* Triple-Safety Click-Through Unlock Capsule (Locked + Rust hotzone hovered) */}
      {locked && (
        <div
          className={`absolute left-1/2 top-1 z-40 -translate-x-1/2 transition-all duration-150 ${
            unlockHovered ? 'scale-100 opacity-100' : 'pointer-events-none scale-95 opacity-0'
          }`}
        >
          <button
            type="button"
            data-no-drag="true"
            onClick={() => void handleSetLocked(false)}
            className="flex h-7 items-center gap-1.5 whitespace-nowrap rounded-full border border-white/20 bg-zinc-900/90 px-3 text-[11px] font-medium text-zinc-100 shadow-xl transition-colors hover:border-white/35 hover:bg-zinc-800/95"
          >
            <Unlock className="h-3 w-3 text-cyan-300" />
            <span>{translate("解锁歌词")}</span>
            <kbd className="rounded bg-white/10 px-1 py-0.5 font-sans text-[9px] text-zinc-300">
              Ctrl+Alt+L
            </kbd>
          </button>
        </div>
      )}

      {/* Unlocked Hover Frosted Control Bar (single-row compact toolbar) */}
      {!locked && (
        <div
          className={`absolute left-1/2 top-1 z-40 -translate-x-1/2 transition-opacity duration-150 ${
            showUnlockedChrome ? 'opacity-100' : 'pointer-events-none opacity-0'
          }`}
        >
          <div className="flex w-fit items-center gap-1 px-1 py-0.5">
            <button
              type="button"
              onClick={() => void handlePrev()}
              title={translate("上一首")}
              aria-label={translate("上一首")}
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            >
              <SkipBack className="h-3.5 w-3.5 fill-current" />
            </button>

            <button
              type="button"
              onClick={() => void handleTogglePlay()}
              title={sync.isPlaying ? translate("暂停") : translate("播放")}
              aria-label={sync.isPlaying ? translate("暂停") : translate("播放")}
              className="flex h-6 w-6 items-center justify-center rounded-full bg-white/15 text-white transition-colors hover:bg-white/25"
            >
              {sync.isPlaying ? (
                <Pause className="h-3.5 w-3.5 fill-current" />
              ) : (
                <Play className="h-3.5 w-3.5 translate-x-[0.5px] fill-current" />
              )}
            </button>

            <button
              type="button"
              onClick={() => void handleNext()}
              title={translate("下一首")}
              aria-label={translate("下一首")}
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            >
              <SkipForward className="h-3.5 w-3.5 fill-current" />
            </button>

            <div className="mx-0.5 h-3.5 w-px bg-white/15" />

            <button
              type="button"
              onClick={() => void openMainLyricsSettings()}
              title={translate("桌面歌词设置")}
              aria-label={translate("桌面歌词设置")}
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            >
              <Settings className="h-3.5 w-3.5" />
            </button>

            <button
              type="button"
              onClick={() => void handleSetLocked(true)}
              title={translate("锁定并开启鼠标穿透 (Ctrl+Alt+L)")}
              aria-label={translate("锁定鼠标穿透")}
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            >
              <Lock className="h-3 w-3" />
            </button>

            <button
              type="button"
              onClick={() => void handleClose()}
              title={translate("关闭桌面歌词 (Ctrl+Alt+D)")}
              aria-label={translate("关闭桌面歌词")}
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-red-500/80 hover:text-white"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      )}

      {/* Dedicated independent top row: Kugou-style interlude countdown dots (never replaces lyrics) */}
      <DesktopInterludeCountdown
        visible={showDesktopCountdown}
        playing={sync.isPlaying}
        fills={interludeDotFills}
        align={resolvedAlign}
        colorPreset={colorPreset}
        activeColor={activeColor}
      />

      {/* Main Lyric Content */}
      <div className="flex w-full flex-col justify-center gap-1" style={{ opacity }}>
        {isAlternatingDouble ? (
          <>
            <DesktopLyricRow
              text={topRowText}
              rowKey={topRowKey}
              isActive={topRowActive}
              isWordSynced={topRowActive && isTrueWordSynced}
              words={topRowActive ? sync.words : undefined}
              currentTimeSec={currentTimeSec}
              scrollProgress={overallProgress}
              fontSize={fontSize}
              colorPreset={colorPreset}
              activeColor={activeColor}
              inactiveColor={inactiveColor}
              align={topAlign}
            />
            <DesktopLyricRow
              text={bottomRowText}
              rowKey={bottomRowKey}
              isActive={bottomRowActive}
              isWordSynced={bottomRowActive && isTrueWordSynced}
              words={bottomRowActive ? sync.words : undefined}
              currentTimeSec={currentTimeSec}
              scrollProgress={overallProgress}
              fontSize={fontSize}
              colorPreset={colorPreset}
              activeColor={activeColor}
              inactiveColor={inactiveColor}
              align={bottomAlign}
            />
          </>
        ) : (
          <DesktopLyricRow
            text={displayText}
            rowKey={`${trackKey}:${sync.lineIndex}`}
            isActive={sync.lineIndex >= 0 && !emptyStatusLabel}
            isWordSynced={sync.lineIndex >= 0 && !emptyStatusLabel && isTrueWordSynced}
            words={sync.lineIndex >= 0 && !emptyStatusLabel ? sync.words : undefined}
            currentTimeSec={currentTimeSec}
            scrollProgress={overallProgress}
            fontSize={fontSize}
            colorPreset={colorPreset}
            activeColor={activeColor}
            inactiveColor={inactiveColor}
            align={resolvedAlign}
          />
        )}

        {/* Bilingual Translation */}
        {hasTranslation && (
          <div className="opacity-[0.96]">
            <ProgressSyncedLine
              text={sync.translation!}
              lineKey={`${trackKey}:${sync.lineIndex}:tr`}
              progress={overallProgress}
              fontSize={Math.max(13, Math.round(fontSize * 0.56))}
              color={inactiveColor}
              strokeStyle={SECONDARY_STROKE_STYLE}
              align={resolvedAlign}
            />
          </div>
        )}

        {/* Load-failure retry (minimal addition; asks main window to re-sync lyrics state) */}
        {hasEmptyState && sync.lyricsStatus === 'error' && (
          <div className="mt-1 flex w-full justify-center">
            <button
              type="button"
              data-no-drag="true"
              data-lyrics-hit="true"
              onClick={() => void handleRetryLyrics()}
              disabled={retryingLyrics}
              aria-busy={retryingLyrics || undefined}
              className="pointer-events-auto flex h-7 items-center gap-1.5 whitespace-nowrap rounded-full border border-white/20 bg-zinc-900/90 px-3 text-[11px] font-medium text-zinc-100 shadow-xl transition-colors hover:border-white/35 hover:bg-zinc-800/95 disabled:opacity-70"
            >
              <RefreshCw className={`h-3 w-3 ${retryingLyrics ? 'animate-spin' : ''}`} />
              <span>{retryingLyrics ? translate("正在重试…") : translate("重试加载歌词")}</span>
            </button>
          </div>
        )}

        {/* Secondary track caption when displaying explicit empty/status state */}
        {layout === 'double' && trackCaption && (
          <div className={`w-full overflow-hidden ${translationAlignClass}`}>
            <span
              data-lyrics-hit="true"
              className="inline-block max-w-full truncate px-3 font-semibold leading-snug tracking-normal opacity-[0.88]"
              style={{
                fontFamily: LYRICS_FONT_FAMILY,
                fontSize: `${Math.max(12, Math.round(fontSize * 0.52))}px`,
                color: inactiveColor,
                ...SECONDARY_STROKE_STYLE,
              }}
            >
              {trackCaption}
            </span>
          </div>
        )}
      </div>
    </main>
  );
}
