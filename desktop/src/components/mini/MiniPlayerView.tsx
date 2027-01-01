import { useT } from '../../i18n';
import {
  useCallback,
  useEffect,
  useRef,
  useState,
  type MouseEvent as ReactMouseEvent,
  type PointerEvent as ReactPointerEvent,
  type WheelEvent as ReactWheelEvent,
} from 'react';
import {
  ChevronDown,
  ChevronUp,
  Maximize2,
  Subtitles,
  Volume2,
  VolumeX,
} from 'lucide-react';
import {
  audioGetState,
  audioSeek,
  audioSetVolume,
  emitMediaKeyAction,
  listenAudioState,
  listenLyricsSync,
  listenMiniWindowState,
  lyricsWindowToggle,
  miniWindowGetState,
  miniWindowSetExpanded,
  miniWindowToggle,
  requestLyricsSync,
  windowStartDragging,
} from '../../lib/ipc';
import { formatTime, resolveMediaUrl } from '../../lib/media';
import { SEEK_STEP_SECONDS } from '../../core/shortcuts';
import { CoverImage } from '../common/CoverImage';

function MiniPlayIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <path d="M8 5.85c0-1.2 1.3-1.95 2.35-1.33l9.1 6.15c1 .6 1 2.06 0 2.66l-9.1 6.15C9.3 20.1 8 19.35 8 18.15V5.85Z" />
    </svg>
  );
}

function MiniPauseIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <rect x="6" y="4.5" width="4.4" height="15" rx="1.6" />
      <rect x="13.6" y="4.5" width="4.4" height="15" rx="1.6" />
    </svg>
  );
}

function MiniPrevIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <rect x="5" y="5" width="2.8" height="14" rx="1.4" />
      <path d="M18.6 6.2c0-1.08-1.18-1.74-2.1-1.16l-7.2 4.6a1.37 1.37 0 0 0 0 2.32l7.2 4.6c.92.58 2.1-.08 2.1-1.16V6.2Z" />
    </svg>
  );
}

function MiniNextIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <rect x="16.2" y="5" width="2.8" height="14" rx="1.4" />
      <path d="M5.4 6.2c0-1.08 1.18-1.74 2.1-1.16l7.2 4.6a1.37 1.37 0 0 1 0 2.32l-7.2 4.6c-.92.58-2.1-.08-2.1-1.16V6.2Z" />
    </svg>
  );
}
import { applyThemeToDom, resolveTheme, type ThemeMode } from '../../stores/themeStore';
import { toastError } from '../../stores/toastStore';
import type { AudioStateEvent, LyricsSyncEvent } from '../../types/ipc';

const THEME_STORAGE_KEY = 'flaretune.desktop.themeMode';

function readStoredThemeMode(): ThemeMode {
  try {
    const raw = window.localStorage.getItem(THEME_STORAGE_KEY);
    if (raw === 'light' || raw === 'dark' || raw === 'system') return raw;
  } catch {
    // ignore storage errors
  }
  return 'system';
}

export function MiniPlayerView() {
  const translate = useT();
  const [audioState, setAudioState] = useState<AudioStateEvent | null>(null);
  const [expanded, setExpanded] = useState(false);
  const [visible, setVisible] = useState(false);
  const [lyricLine, setLyricLine] = useState<{ text: string; interlude: boolean }>({
    text: '',
    interlude: false,
  });
  const [syncedTrackMeta, setSyncedTrackMeta] = useState<{
    trackId: string | null;
    title: string;
    artist: string;
    coverUrl: string | null;
    durationSec: number;
    positionSec: number;
  } | null>(null);
  const [volume, setVolume] = useState(1);
  const [ariaNowSec, setAriaNowSec] = useState(0);
  const audioTrackRef = useRef<AudioStateEvent['track']>(null);

  const progressFillRef = useRef<HTMLDivElement | null>(null);
  const currentTimeTextRef = useRef<HTMLSpanElement | null>(null);
  const lastWholeSecRef = useRef(-1);
  const draggingRef = useRef(false);
  const lastNonZeroVolRef = useRef(1);

  const anchorRef = useRef<{ posSec: number; perfMs: number }>({
    posSec: 0,
    perfMs: typeof performance !== 'undefined' ? performance.now() : 0,
  });

  // Keep mini window theme synchronized with main window & system preference
  useEffect(() => {
    const syncTheme = () => {
      applyThemeToDom(resolveTheme(readStoredThemeMode()));
    };
    syncTheme();

    const handleStorage = (e: StorageEvent) => {
      if (e.key === THEME_STORAGE_KEY) {
        syncTheme();
      }
    };
    window.addEventListener('storage', handleStorage);

    const mql =
      typeof window.matchMedia === 'function'
        ? window.matchMedia('(prefers-color-scheme: dark)')
        : null;
    const handleMedia = () => {
      if (readStoredThemeMode() === 'system') {
        syncTheme();
      }
    };
    mql?.addEventListener('change', handleMedia);

    return () => {
      window.removeEventListener('storage', handleStorage);
      mql?.removeEventListener('change', handleMedia);
    };
  }, []);

  // Hydrate initial state and subscribe to live events
  useEffect(() => {
    let active = true;
    const unlisteners: Array<() => void> = [];

    void miniWindowGetState().then((st) => {
      if (active) {
        setVisible(st.visible);
        setExpanded(st.expanded);
      }
    });

    void audioGetState().then((st) => {
      if (active && st) {
        audioTrackRef.current = st.track ?? null;
        anchorRef.current = { posSec: st.positionSec, perfMs: performance.now() };
        setAudioState(st);
        setVolume(st.volume);
        if (st.volume > 0) lastNonZeroVolRef.current = st.volume;
      }
    });

    const register = async () => {
      const u1 = await listenAudioState((ev) => {
        if (!active) return;
        audioTrackRef.current = ev.track ?? null;
        anchorRef.current = { posSec: ev.positionSec, perfMs: performance.now() };
        setAudioState(ev);
        setVolume(ev.volume);
        if (ev.volume > 0) lastNonZeroVolRef.current = ev.volume;
      });
      if (!active) {
        u1();
        return;
      }
      unlisteners.push(u1);

      const u2 = await listenMiniWindowState((st) => {
        if (active) {
          setVisible(st.visible);
          setExpanded(st.expanded);
        }
      });
      if (!active) {
        u2();
        return;
      }
      unlisteners.push(u2);

      const u3 = await listenLyricsSync((ev: LyricsSyncEvent) => {
        if (!active) return;
        setLyricLine({ text: ev.isInterlude ? '' : ev.text || '', interlude: ev.isInterlude });
        if (!ev.trackId) {
          setSyncedTrackMeta(null);
          if (!audioTrackRef.current) {
            anchorRef.current = { posSec: 0, perfMs: performance.now() };
          }
          return;
        }
        setSyncedTrackMeta({
          trackId: ev.trackId,
          title: ev.title,
          artist: ev.artist,
          coverUrl: ev.coverUrl ?? null,
          durationSec: ev.durationSec ?? 0,
          positionSec: ev.positionSec ?? 0,
        });
        if (!audioTrackRef.current && ev.positionSec != null) {
          anchorRef.current = { posSec: ev.positionSec, perfMs: performance.now() };
        }
      });
      if (!active) {
        u3();
        return;
      }
      unlisteners.push(u3);

      void requestLyricsSync();
    };

    void register();

    return () => {
      active = false;
      for (const u of unlisteners) u();
    };
  }, []);

  // Request fresh lyrics sync whenever the mini window becomes visible
  useEffect(() => {
    if (!visible) return;
    void requestLyricsSync();
  }, [visible]);

  const track = audioState?.track ?? null;
  const fallbackMeta = !track || syncedTrackMeta?.trackId === track.id ? syncedTrackMeta : null;
  const status = audioState?.status ?? 'idle';
  const isPlaying = status === 'playing';
  const durationSec =
    audioState && audioState.durationSec > 0
      ? audioState.durationSec
      : (track?.duration ?? fallbackMeta?.durationSec ?? 0);

  const coverUrl = resolveMediaUrl(track ? track.coverUrl : fallbackMeta?.coverUrl);

  const applyProgressDom = useCallback(
    (pos: number) => {
      const ratio = durationSec > 0 ? Math.max(0, Math.min(1, pos / durationSec)) : 0;
      if (progressFillRef.current) {
        progressFillRef.current.style.transform = `scaleX(${ratio})`;
      }
      const whole = Math.floor(pos);
      if (whole !== lastWholeSecRef.current) {
        lastWholeSecRef.current = whole;
        // Coarse (1s) state update keeps aria-valuenow truthful without per-frame re-renders.
        setAriaNowSec(whole);
        if (currentTimeTextRef.current) {
          currentTimeTextRef.current.textContent = formatTime(whole);
        }
      }
    },
    [durationSec]
  );

  // Direct-DOM 60fps progress interpolation while visible & playing (zero root re-renders)
  useEffect(() => {
    lastWholeSecRef.current = -1;
    if (!draggingRef.current) {
      applyProgressDom(anchorRef.current.posSec);
    }

    if (!visible || !isPlaying) {
      return;
    }

    let rafId = 0;
    const tick = () => {
      if (!draggingRef.current) {
        const elapsed = Math.max(0, (performance.now() - anchorRef.current.perfMs) / 1000);
        const next = anchorRef.current.posSec + elapsed;
        applyProgressDom(durationSec > 0 ? Math.min(durationSec, next) : next);
      }
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);

    return () => cancelAnimationFrame(rafId);
  }, [
    visible,
    isPlaying,
    durationSec,
    track?.id,
    expanded,
    audioState,
    syncedTrackMeta?.positionSec,
    applyProgressDom,
  ]);

  const title = track?.displayTitle || track?.title || fallbackMeta?.title || 'FlareTune';
  const artist = track?.artist || fallbackMeta?.artist || translate("未在播放");
  const hasArtist = Boolean(track?.artist || fallbackMeta?.artist);
  const isMuted = volume <= 0.001;

  const handleDragMouseDown = (e: ReactMouseEvent<HTMLElement>) => {
    if (e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, [data-no-drag="true"]')) return;
    // Let native dblclick handle restore without starting a native window drag on the 2nd click.
    if (e.detail >= 2) return;
    void windowStartDragging();
  };

  const handleToggleExpanded = async () => {
    const next = !expanded;
    setExpanded(next);
    await miniWindowSetExpanded({ expanded: next });
  };

  const handleRestoreMain = async () => {
    await miniWindowToggle({ visible: false, hideMain: false });
  };

  const handleDoubleClickRestore = (e: ReactMouseEvent<HTMLElement>) => {
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, [data-no-drag="true"]')) return;
    void handleRestoreMain();
  };

  const applyVolumeChange = (next: number) => {
    const prev = volume;
    setVolume(next);
    void audioSetVolume({ volume: next }).catch((err: unknown) => {
      setVolume(prev);
      toastError(err, '设置音量失败');
    });
  };

  const handleToggleMute = () => {
    const next = isMuted ? lastNonZeroVolRef.current || 1 : 0;
    if (!isMuted) lastNonZeroVolRef.current = volume;
    applyVolumeChange(next);
  };

  const handleVolumeWheel = (e: ReactWheelEvent<HTMLButtonElement>) => {
    e.preventDefault();
    e.stopPropagation();
    const delta = e.deltaY < 0 ? 0.05 : -0.05;
    const next = Math.max(0, Math.min(1, Math.round((volume + delta) * 100) / 100));
    if (next > 0) lastNonZeroVolRef.current = next;
    applyVolumeChange(next);
  };

  const computeSeekRatio = (el: HTMLDivElement, clientX: number): number => {
    const rect = el.getBoundingClientRect();
    if (rect.width <= 0) return 0;
    return Math.max(0, Math.min(1, (clientX - rect.left) / rect.width));
  };

  const currentPosSec = durationSec > 0 ? Math.max(0, Math.min(durationSec, ariaNowSec)) : 0;

  const getLivePositionSec = (): number => {
    const anchor = anchorRef.current;
    const elapsed = isPlaying ? Math.max(0, (performance.now() - anchor.perfMs) / 1000) : 0;
    const raw = anchor.posSec + elapsed;
    return durationSec > 0 ? Math.max(0, Math.min(durationSec, raw)) : Math.max(0, raw);
  };

  const seekToPosition = (targetSec: number) => {
    if (durationSec <= 0) return;
    const prevPosSec = getLivePositionSec();
    const clamped = Math.max(0, Math.min(durationSec, targetSec));
    anchorRef.current = { posSec: clamped, perfMs: performance.now() };
    applyProgressDom(clamped);
    void audioSeek({ positionSec: clamped }).catch((err: unknown) => {
      anchorRef.current = { posSec: prevPosSec, perfMs: performance.now() };
      applyProgressDom(prevPosSec);
      toastError(err, '跳转播放进度失败');
    });
  };

  const handleProgressKeyDown = (e: React.KeyboardEvent<HTMLDivElement>) => {
    if (durationSec <= 0) return;
    let next: number | null = null;
    if (e.key === 'ArrowRight' || e.key === 'ArrowUp') {
      next = getLivePositionSec() + SEEK_STEP_SECONDS;
    } else if (e.key === 'ArrowLeft' || e.key === 'ArrowDown') {
      next = getLivePositionSec() - SEEK_STEP_SECONDS;
    } else if (e.key === 'Home') {
      next = 0;
    } else if (e.key === 'End') {
      next = durationSec;
    }
    if (next === null) return;
    e.preventDefault();
    e.stopPropagation();
    seekToPosition(next);
  };

  const progressSliderProps = {
    role: 'slider' as const,
    tabIndex: 0,
    'aria-label': translate("播放进度"),
    'aria-valuemin': 0,
    'aria-valuemax': Math.max(1, Math.round(durationSec)),
    'aria-valuenow': Math.round(currentPosSec),
    'aria-valuetext': `${formatTime(currentPosSec)} / ${formatTime(durationSec)}`,
    'aria-disabled': durationSec <= 0 ? true : undefined,
    onKeyDown: handleProgressKeyDown,
  };

  const handleSeekPointerDown = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (e.button !== 0 || durationSec <= 0) return;
    e.preventDefault();
    e.stopPropagation();
    draggingRef.current = true;
    e.currentTarget.setPointerCapture(e.pointerId);
    const ratio = computeSeekRatio(e.currentTarget, e.clientX);
    applyProgressDom(ratio * durationSec);
  };

  const handleSeekPointerMove = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!draggingRef.current || durationSec <= 0) return;
    const ratio = computeSeekRatio(e.currentTarget, e.clientX);
    applyProgressDom(ratio * durationSec);
  };

  const handleSeekPointerUp = (e: ReactPointerEvent<HTMLDivElement>) => {
    if (!draggingRef.current) return;
    draggingRef.current = false;
    if (e.currentTarget.hasPointerCapture(e.pointerId)) {
      e.currentTarget.releasePointerCapture(e.pointerId);
    }
    if (durationSec <= 0) return;
    const ratio = computeSeekRatio(e.currentTarget, e.clientX);
    seekToPosition(ratio * durationSec);
  };

  const displayedLyricLine = lyricLine.interlude ? translate("··· 间奏 ···") : lyricLine.text;
  const hasLyricLine = Boolean(
    displayedLyricLine &&
    displayedLyricLine !== `${title} — ${artist}` &&
    displayedLyricLine !== title
  );

  return (
    <main
      onMouseDown={handleDragMouseDown}
      onDoubleClick={handleDoubleClickRestore}
      className="group/mini relative flex h-full w-full select-none flex-col overflow-hidden rounded-2xl border border-ft-border-strong bg-ft-popover text-ft-primary shadow-ft-popover backdrop-blur-2xl"
    >
      {/* Subtle pure-CSS cover ambient glow */}
      {coverUrl && (
        <div aria-hidden="true" className="pointer-events-none absolute inset-0 overflow-hidden">
          <img
            src={coverUrl}
            alt=""
            className="h-full w-full scale-150 object-cover opacity-[0.12] blur-2xl saturate-150"
          />
        </div>
      )}

      {/* Floating restore button in expanded mode (top-right area is clear) */}
      {expanded && (
        <button
          type="button"
          onClick={() => void handleRestoreMain()}
          title={translate("还原主窗口")}
          aria-label={translate("还原主窗口")}
          className="absolute right-1.5 top-1.5 z-20 flex h-5 w-5 items-center justify-center rounded-md bg-ft-popover/85 text-ft-muted opacity-0 shadow-sm backdrop-blur-md transition-opacity duration-150 hover:bg-ft-hover hover:text-ft-primary group-hover/mini:opacity-100 focus-visible:opacity-100"
        >
          <Maximize2 className="h-3 w-3" />
        </button>
      )}

      {/* Shared Top Bar: anchored coordinates & dimensions (zero displacement/zoom on expand) */}
      <div className="relative z-10 flex h-[72px] shrink-0 items-center gap-2.5 px-3">
        {/* Interactive Cover (hover shows ∨/∧, click toggles expand/collapse) */}
        <button
          type="button"
          onClick={() => void handleToggleExpanded()}
          title={expanded ? translate("收起迷你播放器") : translate("展开迷你播放器")}
          aria-label={expanded ? translate("收起迷你播放器") : translate("展开迷你播放器")}
          aria-expanded={expanded}
          className="group/cover relative h-11 w-11 shrink-0 overflow-hidden rounded-lg border border-ft-border bg-ft-elevated outline-none focus-visible:ring-2 focus-visible:ring-ft-focus"
        >
          <CoverImage
            src={coverUrl}
            alt={title}
            draggable={false}
            iconClassName="h-4 w-4"
            className="h-full w-full object-cover"
          />
          <span
            aria-hidden="true"
            className="pointer-events-none absolute inset-0 flex items-center justify-center bg-black/45 text-white opacity-0 transition-opacity duration-150 group-hover/cover:opacity-100 group-focus-visible/cover:opacity-100"
          >
            {expanded ? (
              <ChevronUp className="h-4 w-4" strokeWidth={2.4} />
            ) : (
              <ChevronDown className="h-4 w-4" strokeWidth={2.4} />
            )}
          </span>
        </button>

        {/* Smart 2-line Text Area */}
        <div className="min-w-0 flex-1">
          {hasLyricLine ? (
            <>
              <div className="truncate text-xs leading-tight">
                <span className="font-semibold text-ft-primary">{title}</span>
                {hasArtist ? (
                  <span className="font-normal text-ft-secondary"> - {artist}</span>
                ) : null}
              </div>
              <div className="mt-0.5 truncate text-[13.5px] font-medium leading-snug text-ft-primary">
                {displayedLyricLine}
              </div>
            </>
          ) : (
            <>
              <div className="truncate text-[13px] font-semibold leading-snug text-ft-primary">
                {title}
              </div>
              <div className="mt-0.5 truncate text-xs leading-snug text-ft-secondary">
                {artist}
              </div>
            </>
          )}
        </div>

        {/* Right Controls: Compact keeps transport only; restore floats on hover */}
        {!expanded && (
          <div className="flex shrink-0 items-center gap-0.5">
            <button
              type="button"
              onClick={() => void emitMediaKeyAction('prev')}
              title={translate("上一首")}
              aria-label={translate("上一首")}
              className="flex h-7 w-7 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
            >
              <MiniPrevIcon className="h-4 w-4" />
            </button>

            <button
              type="button"
              onClick={() => void emitMediaKeyAction('play_pause')}
              title={isPlaying ? translate("暂停") : translate("播放")}
              aria-label={isPlaying ? translate("暂停") : translate("播放")}
              className="flex h-8 w-8 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg transition-transform hover:scale-105 active:scale-95"
            >
              {isPlaying ? (
                <MiniPauseIcon className="h-4 w-4" />
              ) : (
                <MiniPlayIcon className="h-4 w-4" />
              )}
            </button>

            <button
              type="button"
              onClick={() => void emitMediaKeyAction('next')}
              title={translate("下一首")}
              aria-label={translate("下一首")}
              className="flex h-7 w-7 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
            >
              <MiniNextIcon className="h-4 w-4" />
            </button>

            <button
              type="button"
              onClick={() => void handleRestoreMain()}
              title={translate("还原主窗口")}
              aria-label={translate("还原主窗口")}
              className="ml-0.5 flex h-6 w-6 items-center justify-center rounded-md text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
            >
              <Maximize2 className="h-3 w-3" />
            </button>
          </div>
        )}
      </div>

      {/* Bottom Area: Compact thin slider OR Expanded progress + transport/utility controls */}
      {!expanded ? (
        <div
          data-no-drag="true"
          {...progressSliderProps}
          onPointerDown={handleSeekPointerDown}
          onPointerMove={handleSeekPointerMove}
          onPointerUp={handleSeekPointerUp}
          onPointerCancel={handleSeekPointerUp}
          title={translate("拖动或点击跳转进度")}
          className="group absolute inset-x-0 bottom-0 z-10 h-3 w-full cursor-pointer touch-none px-3 pb-1 pt-[5px] outline-none focus-visible:ring-2 focus-visible:ring-ft-focus"
        >
          <div className="h-[3px] w-full overflow-hidden rounded-full bg-ft-track">
            <div
              ref={progressFillRef}
              className="h-full origin-left rounded-full bg-ft-track-fill will-change-transform"
              style={{ transform: 'scaleX(0)' }}
            />
          </div>
        </div>
      ) : (
        <div className="relative z-10 space-y-1 px-3 pb-1.5 pt-0">
          <div className="flex items-center gap-2">
            <span
              ref={currentTimeTextRef}
              className="w-8 shrink-0 tabular-nums text-[10px] text-ft-muted"
            >
              {formatTime(anchorRef.current.posSec)}
            </span>
            <div
              data-no-drag="true"
              {...progressSliderProps}
              onPointerDown={handleSeekPointerDown}
              onPointerMove={handleSeekPointerMove}
              onPointerUp={handleSeekPointerUp}
              onPointerCancel={handleSeekPointerUp}
              title={translate("拖动或点击跳转进度")}
              className="group relative flex h-3.5 flex-1 cursor-pointer touch-none items-center rounded-full outline-none focus-visible:ring-2 focus-visible:ring-ft-focus"
            >
              <div className="h-1 w-full overflow-hidden rounded-full bg-ft-track">
                <div
                  ref={progressFillRef}
                  className="h-full origin-left rounded-full bg-ft-track-fill will-change-transform"
                  style={{ transform: 'scaleX(0)' }}
                />
              </div>
            </div>
            <span className="w-8 shrink-0 text-right tabular-nums text-[10px] text-ft-muted">
              {formatTime(durationSec)}
            </span>
          </div>

          <div className="grid grid-cols-3 items-center">
            <div className="flex items-center justify-start">
              <button
                type="button"
                onClick={() => void lyricsWindowToggle({})}
                title={translate("显示 / 隐藏桌面歌词")}
                aria-label={translate("显示或隐藏桌面歌词")}
                className="flex h-7 w-7 items-center justify-center rounded-full text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <Subtitles className="h-3.5 w-3.5" />
              </button>
            </div>

            <div className="flex items-center justify-center gap-2.5">
              <button
                type="button"
                onClick={() => void emitMediaKeyAction('prev')}
                title={translate("上一首")}
                aria-label={translate("上一首")}
                className="flex h-7 w-7 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <MiniPrevIcon className="h-4 w-4" />
              </button>

              <button
                type="button"
                onClick={() => void emitMediaKeyAction('play_pause')}
                title={isPlaying ? translate("暂停") : translate("播放")}
                aria-label={isPlaying ? translate("暂停") : translate("播放")}
                className="flex h-8 w-8 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg transition-transform hover:scale-105 active:scale-95"
              >
                {isPlaying ? (
                  <MiniPauseIcon className="h-4 w-4" />
                ) : (
                  <MiniPlayIcon className="h-4 w-4" />
                )}
              </button>

              <button
                type="button"
                onClick={() => void emitMediaKeyAction('next')}
                title={translate("下一首")}
                aria-label={translate("下一首")}
                className="flex h-7 w-7 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <MiniNextIcon className="h-4 w-4" />
              </button>
            </div>

            <div className="flex items-center justify-end">
              <button
                type="button"
                onClick={handleToggleMute}
                onWheel={handleVolumeWheel}
                title={translate("音量 {p0}%（点击静音，滚轮调节）", { p0: (Math.round(volume * 100)) })}
                aria-label={isMuted ? translate("取消静音") : translate("静音")}
                className="flex h-7 w-7 items-center justify-center rounded-full text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                {isMuted ? (
                  <VolumeX className="h-3.5 w-3.5" />
                ) : (
                  <Volume2 className="h-3.5 w-3.5" />
                )}
              </button>
            </div>
          </div>
        </div>
      )}
    </main>
  );
}
