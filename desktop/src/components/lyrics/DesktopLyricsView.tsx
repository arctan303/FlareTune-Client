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
  AlignCenter,
  AlignLeft,
  AlignRight,
  GripHorizontal,
  Languages,
  Lock,
  Minus,
  Pause,
  Play,
  Plus,
  RotateCcw,
  SkipBack,
  SkipForward,
  SlidersHorizontal,
  Unlock,
  X,
} from 'lucide-react';
import {
  emitMediaKeyAction,
  listenLyricsSync,
  listenLyricsUnlockHover,
  listenLyricsWindowState,
  lyricsWindowGetState,
  lyricsWindowSetClickThrough,
  lyricsWindowToggle,
  windowStartDragging,
  windowStartResizeDragging,
  type WindowResizeDirection,
} from '../../lib/ipc';
import { usePresence } from '../../hooks/usePresence';
import {
  LYRICS_COLOR_PRESETS,
  useLyricsSettingsStore,
  type LyricsAlign,
  type LyricsColorPreset,
  type LyricsColorPresetId,
  type LyricsFontWeight,
  type LyricsLayout,
} from '../../stores/lyricsSettingsStore';
import type { LyricsSyncEvent, LyricWord } from '../../types/ipc';
import { InterludeDots } from '../stage/InterludeDots';

const DEFAULT_SYNC: LyricsSyncEvent = {
  trackId: null,
  title: 'FlareTune',
  artist: '',
  isPlaying: false,
  syncMode: 'none',
  lineIndex: -1,
  text: 'FlareTune 桌面歌词',
  translation: null,
  nextText: null,
  lineProgress: 0,
  activeWordIndex: -1,
  wordProgress: 0,
  isInterlude: false,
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

function buildStrokeStyle(
  strokeWidth: number,
  strokeColor: string,
  extraGlow?: string
): CSSProperties {
  const sw = Math.max(1, Math.min(3, strokeWidth));
  const shadows = [
    `0 1px ${sw + 1}px ${strokeColor}`,
    `0 2px ${sw * 4 + 4}px rgba(0, 0, 0, 0.72)`,
  ];
  if (extraGlow) {
    shadows.push(`0 0 12px ${extraGlow}`);
  }
  return {
    WebkitTextStroke: `${sw * 1.65}px ${strokeColor}`,
    paintOrder: 'stroke fill',
    textShadow: shadows.join(', '),
  } as CSSProperties;
}

interface KaraokeLineProps {
  text: string;
  words?: LyricWord[];
  currentTimeSec: number;
  lineProgress: number;
  fontSize: number;
  fontWeight: LyricsFontWeight;
  strokeWidth: number;
  preset: LyricsColorPreset;
  align: LyricsAlign;
  lineKey: string;
}

/**
 * Dual-layer clip-path 60fps karaoke renderer:
 * - Bottom layer: full text with crisp outer stroke + soft shadow + inactive color.
 * - Top layer: pixel-aligned identical text with active color clipped by `clip-path: inset(0 X% 0 0)`.
 * - Long lines never truncate; they smoothly pan horizontally following vocal progress.
 */
function KaraokeLine({
  text,
  words,
  currentTimeSec,
  lineProgress,
  fontSize,
  fontWeight,
  strokeWidth,
  preset,
  align,
  lineKey,
}: KaraokeLineProps) {
  const containerRef = useRef<HTMLDivElement | null>(null);
  const contentRef = useRef<HTMLDivElement | null>(null);
  const [overflowPx, setOverflowPx] = useState(0);

  const measureOverflow = useCallback(() => {
    const container = containerRef.current;
    const content = contentRef.current;
    if (!container || !content) return;
    const diff = content.scrollWidth - container.clientWidth;
    setOverflowPx(diff > 4 ? diff : 0);
  }, []);

  useEffect(() => {
    measureOverflow();
    const container = containerRef.current;
    if (!container || typeof ResizeObserver === 'undefined') return;
    const ro = new ResizeObserver(() => measureOverflow());
    ro.observe(container);
    return () => ro.disconnect();
  }, [measureOverflow, text, words, fontSize, fontWeight, strokeWidth]);

  // Compute overall progress (0..1) for smooth horizontal panning on long lines
  const overallProgress = useMemo(() => {
    if (words && words.length > 0) {
      let totalChars = 0;
      let sungChars = 0;
      for (const w of words) {
        const len = Math.max(1, w.text.length);
        totalChars += len;
        if (currentTimeSec >= w.endTime) {
          sungChars += len;
        } else if (currentTimeSec > w.startTime) {
          const wp = clamp01((currentTimeSec - w.startTime) / Math.max(0.016, w.endTime - w.startTime));
          sungChars += len * wp;
        }
      }
      return totalChars > 0 ? clamp01(sungChars / totalChars) : lineProgress;
    }
    return clamp01(lineProgress);
  }, [words, currentTimeSec, lineProgress]);

  const scrollOffsetPx = useMemo(() => {
    if (overflowPx <= 0) return 0;
    // Start scrolling once vocal passes 28% and reach end smoothly around 88%
    const t = clamp01((overallProgress - 0.28) / 0.6);
    return t * overflowPx;
  }, [overflowPx, overallProgress]);

  const baseStroke = useMemo(
    () => buildStrokeStyle(strokeWidth, preset.strokeColor),
    [strokeWidth, preset.strokeColor]
  );

  const activeStroke = useMemo(
    () => buildStrokeStyle(strokeWidth, preset.strokeColor, preset.glowColor),
    [strokeWidth, preset.strokeColor, preset.glowColor]
  );

  const justifyClass =
    overflowPx > 0
      ? 'justify-start'
      : align === 'left'
        ? 'justify-start'
        : align === 'right'
          ? 'justify-end'
          : 'justify-center';

  const hasWords = Boolean(words && words.length > 0);
  const linePct = Math.round(clamp01(lineProgress) * 1000) / 10;

  return (
    <div
      ref={containerRef}
      className={`relative flex w-full overflow-hidden py-0.5 ${justifyClass}`}
      style={
        overflowPx > 0
          ? {
              maskImage:
                'linear-gradient(90deg, transparent 0%, black 4%, black 96%, transparent 100%)',
              WebkitMaskImage:
                'linear-gradient(90deg, transparent 0%, black 4%, black 96%, transparent 100%)',
            }
          : undefined
      }
    >
      <div
        key={lineKey}
        ref={contentRef}
        className="ft-lyric-line-enter font-display inline-flex whitespace-nowrap leading-[1.24] tracking-tight will-change-transform"
        style={{
          fontSize: `${fontSize}px`,
          fontWeight,
          transform: overflowPx > 0 ? `translate3d(${-scrollOffsetPx}px, 0, 0)` : undefined,
        }}
      >
        {hasWords ? (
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
                <span style={{ ...baseStroke, color: preset.inactiveColor }}>{word.text}</span>
                {roundedPct > 0 && (
                  <span
                    aria-hidden="true"
                    className="pointer-events-none absolute inset-0 whitespace-pre"
                    style={{
                      ...activeStroke,
                      color: preset.activeColor,
                      clipPath: `inset(0 ${Math.max(0, 100 - roundedPct)}% 0 0)`,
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
            <span style={{ ...baseStroke, color: preset.inactiveColor }}>{text}</span>
            {linePct > 0 && (
              <span
                aria-hidden="true"
                className="pointer-events-none absolute inset-0 whitespace-pre"
                style={{
                  ...activeStroke,
                  color: preset.activeColor,
                  clipPath: `inset(0 ${Math.max(0, 100 - linePct)}% 0 0)`,
                }}
              >
                {text}
              </span>
            )}
          </span>
        )}
      </div>
    </div>
  );
}

const RESIZE_HANDLES: Array<{ dir: WindowResizeDirection; className: string }> = [
  { dir: 'North', className: 'top-0 left-3 right-3 h-1.5 cursor-ns-resize' },
  { dir: 'South', className: 'bottom-0 left-3 right-3 h-1.5 cursor-ns-resize' },
  { dir: 'West', className: 'left-0 top-3 bottom-3 w-1.5 cursor-ew-resize' },
  { dir: 'East', className: 'right-0 top-3 bottom-3 w-1.5 cursor-ew-resize' },
  { dir: 'NorthWest', className: 'top-0 left-0 h-3 w-3 cursor-nwse-resize' },
  { dir: 'NorthEast', className: 'top-0 right-0 h-3 w-3 cursor-nesw-resize' },
  { dir: 'SouthWest', className: 'bottom-0 left-0 h-3 w-3 cursor-nesw-resize' },
  { dir: 'SouthEast', className: 'bottom-0 right-0 h-3 w-3 cursor-nwse-resize' },
];

const COLOR_PRESET_IDS: LyricsColorPresetId[] = ['platinum', 'cyan', 'amber', 'pure'];

export function DesktopLyricsView() {
  const [sync, setSync] = useState<LyricsSyncEvent>(DEFAULT_SYNC);
  const [visible, setVisible] = useState(true);
  const [hovered, setHovered] = useState(false);
  const [focused, setFocused] = useState(false);
  const [locked, setLocked] = useState(false);
  const [unlockHovered, setUnlockHovered] = useState(false);
  const [settingsOpen, setSettingsOpen] = useState(false);
  const [currentTimeSec, setCurrentTimeSec] = useState(0);

  const syncAnchorRef = useRef<{ basePosSec: number; receivedPerfMs: number }>({
    basePosSec: 0,
    receivedPerfMs: typeof performance !== 'undefined' ? performance.now() : 0,
  });
  const settingsRef = useRef<HTMLDivElement | null>(null);

  const fontSize = useLyricsSettingsStore((s) => s.fontSize);
  const fontWeight = useLyricsSettingsStore((s) => s.fontWeight);
  const align = useLyricsSettingsStore((s) => s.align);
  const layout = useLyricsSettingsStore((s) => s.layout);
  const showTranslation = useLyricsSettingsStore((s) => s.showTranslation);
  const colorPreset = useLyricsSettingsStore((s) => s.colorPreset);
  const strokeWidth = useLyricsSettingsStore((s) => s.strokeWidth);
  const opacity = useLyricsSettingsStore((s) => s.opacity);

  const setFontSize = useLyricsSettingsStore((s) => s.setFontSize);
  const setFontWeight = useLyricsSettingsStore((s) => s.setFontWeight);
  const setAlign = useLyricsSettingsStore((s) => s.setAlign);
  const setLayout = useLyricsSettingsStore((s) => s.setLayout);
  const setShowTranslation = useLyricsSettingsStore((s) => s.setShowTranslation);
  const setColorPreset = useLyricsSettingsStore((s) => s.setColorPreset);
  const setStrokeWidth = useLyricsSettingsStore((s) => s.setStrokeWidth);
  const setOpacity = useLyricsSettingsStore((s) => s.setOpacity);
  const resetDefaults = useLyricsSettingsStore((s) => s.resetDefaults);

  const preset = LYRICS_COLOR_PRESETS[colorPreset] ?? LYRICS_COLOR_PRESETS.platinum;
  const { mounted: settingsMounted, exiting: settingsExiting } = usePresence(settingsOpen, 130);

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
          setSettingsOpen(false);
          setHovered(false);
          setFocused(false);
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
    };

    void register();

    return () => {
      active = false;
      for (const u of unlisteners) u();
    };
  }, []);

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

  // Close settings popover on outside click or Escape
  useEffect(() => {
    if (!settingsOpen) return;
    const onDown = (e: MouseEvent) => {
      if (settingsRef.current && !settingsRef.current.contains(e.target as Node)) {
        setSettingsOpen(false);
      }
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setSettingsOpen(false);
    };
    window.addEventListener('mousedown', onDown);
    window.addEventListener('keydown', onKey);
    return () => {
      window.removeEventListener('mousedown', onDown);
      window.removeEventListener('keydown', onKey);
    };
  }, [settingsOpen]);

  const handleTogglePlay = async () => {
    await emitMediaKeyAction('play_pause');
  };

  const handlePrev = async () => {
    await emitMediaKeyAction('prev');
  };

  const handleNext = async () => {
    await emitMediaKeyAction('next');
  };

  const handleSetLocked = async (enabled: boolean) => {
    setLocked(enabled);
    if (enabled) {
      setSettingsOpen(false);
      setHovered(false);
    } else {
      setUnlockHovered(false);
    }
    await lyricsWindowSetClickThrough({ enabled });
  };

  const handleClose = async () => {
    setVisible(false);
    setHovered(false);
    setFocused(false);
    setSettingsOpen(false);
    setUnlockHovered(false);
    await lyricsWindowToggle({ visible: false });
  };

  const handleBackgroundMouseDown = (e: ReactMouseEvent<HTMLElement>) => {
    if (locked || e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, [data-no-drag="true"]')) return;
    void windowStartDragging();
  };

  // Compute interpolated line & interlude progress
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

  const interpolatedInterludeProgress = useMemo(() => {
    if (
      sync.interludeStartSec != null &&
      sync.interludeEndSec != null &&
      sync.interludeEndSec > sync.interludeStartSec
    ) {
      return clamp01(
        (currentTimeSec - sync.interludeStartSec) /
          (sync.interludeEndSec - sync.interludeStartSec)
      );
    }
    return clamp01(sync.interludeProgress);
  }, [sync.interludeStartSec, sync.interludeEndSec, sync.interludeProgress, currentTimeSec]);

  const showUnlockedChrome = visible && !locked && (hovered || settingsOpen);
  const isUnlockedActive = hovered || settingsOpen || focused;
  const containerSurfaceClass = !visible
    ? 'opacity-0 pointer-events-none bg-transparent border-transparent'
    : locked
      ? 'bg-transparent border-transparent'
      : isUnlockedActive
        ? 'bg-zinc-950/75 backdrop-blur-md border-white/25'
        : 'bg-zinc-950/55 backdrop-blur-md border-white/15';

  const secondaryStroke = useMemo(
    () => buildStrokeStyle(Math.max(1, strokeWidth - 0.5), preset.strokeColor),
    [strokeWidth, preset.strokeColor]
  );

  // Alignment helpers (KTV staggered when layout === 'double' and align === 'center')
  const isStaggeredDouble = layout === 'double' && align === 'center' && Boolean(sync.nextText);
  const primaryAlign: LyricsAlign = isStaggeredDouble ? 'left' : align;
  const nextAlignClass = isStaggeredDouble
    ? 'text-right'
    : align === 'left'
      ? 'text-left'
      : align === 'right'
        ? 'text-right'
        : 'text-center';
  const translationAlignClass =
    primaryAlign === 'left'
      ? 'text-left'
      : primaryAlign === 'right'
        ? 'text-right'
        : 'text-center';

  const displayText = sync.text || sync.title || 'FlareTune 桌面歌词';

  return (
    <main
      onMouseEnter={() => {
        if (!locked && visible) setHovered(true);
      }}
      onMouseLeave={() => {
        if (!settingsOpen) setHovered(false);
      }}
      onFocusCapture={() => {
        if (!locked && visible) setFocused(true);
      }}
      onBlurCapture={(e) => {
        if (!e.currentTarget.contains(e.relatedTarget as Node | null)) {
          setFocused(false);
        }
      }}
      onMouseDown={handleBackgroundMouseDown}
      className={`relative flex h-full w-full select-none flex-col items-center justify-center overflow-visible rounded-2xl border px-7 py-3 ${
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
              void windowStartResizeDragging(dir);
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
            unlockHovered
              ? 'scale-100 opacity-100'
              : 'pointer-events-none scale-95 opacity-0'
          }`}
        >
          <button
            type="button"
            data-no-drag="true"
            onClick={() => void handleSetLocked(false)}
            className="flex h-7 items-center gap-1.5 whitespace-nowrap rounded-full border border-white/20 bg-zinc-900/92 px-3 text-[11px] font-medium text-zinc-100 shadow-xl backdrop-blur-xl transition-colors hover:border-white/35 hover:bg-zinc-800/95"
          >
            <Unlock className="h-3 w-3 text-cyan-300" />
            <span>解锁歌词</span>
            <kbd className="rounded bg-white/10 px-1 py-0.5 font-sans text-[9px] text-zinc-300">
              Ctrl+Alt+L
            </kbd>
          </button>
        </div>
      )}

      {/* Unlocked Hover Frosted Control Bar */}
      {!locked && (
        <div
          ref={settingsRef}
          className={`absolute left-1/2 top-1.5 z-40 -translate-x-1/2 transition-opacity duration-150 ${
            showUnlockedChrome ? 'opacity-100' : 'pointer-events-none opacity-0'
          }`}
        >
          <div className="flex items-center gap-1 rounded-full border border-white/12 bg-zinc-900/88 px-2 py-1 shadow-xl backdrop-blur-xl">
            <div
              onMouseDown={(e) => {
                e.stopPropagation();
                void windowStartDragging();
              }}
              title="拖动歌词窗口"
              className="flex h-6 cursor-move items-center px-1 text-zinc-400 hover:text-zinc-200"
            >
              <GripHorizontal className="h-3.5 w-3.5" />
            </div>

            <button
              type="button"
              onClick={() => void handlePrev()}
              title="上一首"
              aria-label="上一首"
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            >
              <SkipBack className="h-3.5 w-3.5 fill-current" />
            </button>

            <button
              type="button"
              onClick={() => void handleTogglePlay()}
              title={sync.isPlaying ? '暂停' : '播放'}
              aria-label={sync.isPlaying ? '暂停' : '播放'}
              className="flex h-6 w-6 items-center justify-center rounded-full bg-white/12 text-white transition-colors hover:bg-white/20"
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
              title="下一首"
              aria-label="下一首"
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            >
              <SkipForward className="h-3.5 w-3.5 fill-current" />
            </button>

            <div className="mx-0.5 h-3.5 w-px bg-white/12" />

            <button
              type="button"
              onClick={() => setSettingsOpen((v) => !v)}
              title="歌词样式设置"
              aria-label="歌词样式设置"
              aria-expanded={settingsOpen}
              className={`flex h-6 w-6 items-center justify-center rounded-full transition-colors ${
                settingsOpen
                  ? 'bg-white/20 text-white'
                  : 'text-zinc-300 hover:bg-white/10 hover:text-white'
              }`}
            >
              <SlidersHorizontal className="h-3.5 w-3.5" />
            </button>

            <button
              type="button"
              onClick={() => void handleSetLocked(true)}
              title="锁定并开启鼠标穿透 (Ctrl+Alt+L)"
              aria-label="锁定鼠标穿透"
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
            >
              <Lock className="h-3 w-3" />
            </button>

            <button
              type="button"
              onClick={() => void handleClose()}
              title="关闭桌面歌词 (Ctrl+Alt+D)"
              aria-label="关闭桌面歌词"
              className="flex h-6 w-6 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-red-500/80 hover:text-white"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>

          {/* Style Settings Popover */}
          {settingsMounted && (
            <div
              data-no-drag="true"
              className={`mt-1.5 w-[336px] max-h-[calc(100vh-52px)] overflow-y-auto rounded-2xl border border-white/14 bg-zinc-950/94 p-3 text-xs text-zinc-200 shadow-2xl backdrop-blur-2xl ${
                settingsExiting ? 'ft-popover-exit' : 'ft-popover-enter'
              }`}
            >
              <div className="mb-2.5 flex items-center justify-between">
                <span className="font-medium text-zinc-100">桌面歌词样式</span>
                <button
                  type="button"
                  onClick={resetDefaults}
                  title="恢复默认样式"
                  className="inline-flex items-center gap-1 rounded-md px-1.5 py-0.5 text-[11px] text-zinc-400 transition-colors hover:bg-white/10 hover:text-zinc-100"
                >
                  <RotateCcw className="h-3 w-3" />
                  <span>重置</span>
                </button>
              </div>

              <div className="space-y-2.5">
                {/* Font Size */}
                <div className="flex items-center justify-between gap-2">
                  <span className="w-12 shrink-0 text-zinc-400">字号</span>
                  <div className="flex flex-1 items-center gap-1.5">
                    <button
                      type="button"
                      onClick={() => setFontSize(fontSize - 2)}
                      className="flex h-5 w-5 items-center justify-center rounded bg-white/8 hover:bg-white/15"
                      aria-label="减小字号"
                    >
                      <Minus className="h-3 w-3" />
                    </button>
                    <input
                      type="range"
                      min={18}
                      max={48}
                      step={1}
                      value={fontSize}
                      onChange={(e) => setFontSize(Number(e.target.value))}
                      aria-label="歌词字号"
                      className="ft-slider flex-1"
                    />
                    <button
                      type="button"
                      onClick={() => setFontSize(fontSize + 2)}
                      className="flex h-5 w-5 items-center justify-center rounded bg-white/8 hover:bg-white/15"
                      aria-label="增大字号"
                    >
                      <Plus className="h-3 w-3" />
                    </button>
                    <span className="w-8 text-right tabular-nums text-[11px] text-zinc-300">
                      {fontSize}
                    </span>
                  </div>
                </div>

                {/* Layout + Translation + Weight */}
                <div className="flex items-center justify-between gap-2">
                  <span className="w-12 shrink-0 text-zinc-400">排版</span>
                  <div className="flex flex-1 items-center gap-1">
                    {(['single', 'double'] as LyricsLayout[]).map((mode) => (
                      <button
                        key={mode}
                        type="button"
                        onClick={() => setLayout(mode)}
                        className={`flex-1 rounded-md py-1 text-[11px] font-medium transition-colors ${
                          layout === mode
                            ? 'bg-zinc-100 text-zinc-950'
                            : 'bg-white/[0.06] text-zinc-300 hover:bg-white/[0.12]'
                        }`}
                      >
                        {mode === 'single' ? '单行' : '双行错行'}
                      </button>
                    ))}
                    <button
                      type="button"
                      onClick={() => setShowTranslation(!showTranslation)}
                      title="显示双语翻译"
                      className={`inline-flex items-center justify-center gap-1 rounded-md px-2 py-1 text-[11px] font-medium transition-colors ${
                        showTranslation
                          ? 'bg-zinc-100 text-zinc-950'
                          : 'bg-white/[0.06] text-zinc-300 hover:bg-white/[0.12]'
                      }`}
                    >
                      <Languages className="h-3 w-3" />
                      <span>双语</span>
                    </button>
                  </div>
                </div>

                {/* Alignment + Font Weight */}
                <div className="flex items-center justify-between gap-2">
                  <span className="w-12 shrink-0 text-zinc-400">对齐</span>
                  <div className="flex flex-1 items-center gap-1.5">
                    <div className="flex flex-1 rounded-md bg-white/[0.06] p-0.5">
                      {(
                        [
                          { id: 'left', icon: AlignLeft, label: '左对齐' },
                          { id: 'center', icon: AlignCenter, label: '居中' },
                          { id: 'right', icon: AlignRight, label: '右对齐' },
                        ] as const
                      ).map(({ id, icon: Icon, label }) => (
                        <button
                          key={id}
                          type="button"
                          onClick={() => setAlign(id)}
                          title={label}
                          aria-label={label}
                          className={`flex flex-1 items-center justify-center rounded py-1 transition-colors ${
                            align === id
                              ? 'bg-zinc-100 text-zinc-950'
                              : 'text-zinc-400 hover:text-zinc-100'
                          }`}
                        >
                          <Icon className="h-3.5 w-3.5" />
                        </button>
                      ))}
                    </div>

                    <div className="flex rounded-md bg-white/[0.06] p-0.5">
                      {([600, 700] as LyricsFontWeight[]).map((w) => (
                        <button
                          key={w}
                          type="button"
                          onClick={() => setFontWeight(w)}
                          className={`rounded px-2 py-1 text-[11px] transition-colors ${
                            fontWeight === w
                              ? 'bg-zinc-100 font-semibold text-zinc-950'
                              : 'text-zinc-400 hover:text-zinc-100'
                          }`}
                        >
                          {w === 600 ? '中粗' : '加粗'}
                        </button>
                      ))}
                    </div>
                  </div>
                </div>

                {/* Color Presets */}
                <div className="flex items-center justify-between gap-2">
                  <span className="w-12 shrink-0 text-zinc-400">配色</span>
                  <div className="grid flex-1 grid-cols-4 gap-1">
                    {COLOR_PRESET_IDS.map((id) => {
                      const p = LYRICS_COLOR_PRESETS[id];
                      const active = colorPreset === id;
                      return (
                        <button
                          key={id}
                          type="button"
                          onClick={() => setColorPreset(id)}
                          className={`flex flex-col items-center gap-1 rounded-lg border px-1 py-1 text-[10px] transition-colors ${
                            active
                              ? 'border-white/50 bg-white/14 text-white'
                              : 'border-white/8 bg-white/[0.04] text-zinc-400 hover:border-white/20 hover:text-zinc-200'
                          }`}
                        >
                          <span
                            className="h-3 w-3 rounded-full ring-1 ring-white/25"
                            style={{ background: p.swatch }}
                          />
                          <span className="truncate">{p.label.slice(0, 4)}</span>
                        </button>
                      );
                    })}
                  </div>
                </div>

                {/* Stroke Width + Opacity */}
                <div className="flex items-center justify-between gap-2">
                  <span className="w-12 shrink-0 text-zinc-400">描边</span>
                  <div className="flex flex-1 items-center gap-1">
                    {[1, 2, 3].map((sw) => (
                      <button
                        key={sw}
                        type="button"
                        onClick={() => setStrokeWidth(sw)}
                        className={`flex-1 rounded-md py-1 text-[11px] transition-colors ${
                          strokeWidth === sw
                            ? 'bg-zinc-100 font-medium text-zinc-950'
                            : 'bg-white/[0.06] text-zinc-300 hover:bg-white/[0.12]'
                        }`}
                      >
                        {sw}px
                      </button>
                    ))}
                  </div>
                </div>

                <div className="flex items-center justify-between gap-2">
                  <span className="w-12 shrink-0 text-zinc-400">透明度</span>
                  <div className="flex flex-1 items-center gap-2">
                    <input
                      type="range"
                      min={0.6}
                      max={1}
                      step={0.02}
                      value={opacity}
                      onChange={(e) => setOpacity(Number(e.target.value))}
                      aria-label="歌词透明度"
                      className="ft-slider flex-1"
                    />
                    <span className="w-9 text-right tabular-nums text-[11px] text-zinc-300">
                      {Math.round(opacity * 100)}%
                    </span>
                  </div>
                </div>
              </div>
            </div>
          )}
        </div>
      )}

      {/* Main Lyric Content */}
      <div
        className="flex w-full flex-col justify-center gap-1"
        style={{ opacity }}
      >
        {sync.isInterlude ? (
          <div className="flex w-full items-center justify-center py-2 drop-shadow-[0_2px_10px_rgba(0,0,0,0.85)]">
            <InterludeDots
              progress={interpolatedInterludeProgress}
              size="lg"
              playing={sync.isPlaying}
            />
          </div>
        ) : (
          <KaraokeLine
            text={displayText}
            words={sync.words}
            currentTimeSec={currentTimeSec}
            lineProgress={interpolatedLineProgress}
            fontSize={fontSize}
            fontWeight={fontWeight}
            strokeWidth={strokeWidth}
            preset={preset}
            align={primaryAlign}
            lineKey={`${sync.trackId ?? 'idle'}:${sync.lineIndex}`}
          />
        )}

        {/* Bilingual Translation */}
        {showTranslation && sync.translation && (
          <p
            className={`w-full truncate font-medium leading-snug ${translationAlignClass}`}
            style={{
              fontSize: `${Math.max(13, Math.round(fontSize * 0.56))}px`,
              color: preset.translationColor,
              ...secondaryStroke,
            }}
          >
            {sync.translation}
          </p>
        )}

        {/* Double-Line Staggered KTV Next Line */}
        {layout === 'double' && sync.nextText && (
          <p
            className={`w-full truncate font-medium leading-snug ${nextAlignClass}`}
            style={{
              fontSize: `${Math.max(13, Math.round(fontSize * 0.62))}px`,
              color: preset.nextLineColor,
              ...secondaryStroke,
            }}
          >
            {sync.nextText}
          </p>
        )}
      </div>
    </main>
  );
}
