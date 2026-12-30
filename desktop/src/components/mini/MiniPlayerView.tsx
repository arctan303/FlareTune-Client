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
  Pause,
  Play,
  SkipBack,
  SkipForward,
  Star,
  Subtitles,
  Volume2,
  VolumeX,
} from 'lucide-react';
import {
  apiListFavorites,
  apiToggleFavorite,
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
import { applyThemeToDom, resolveTheme, type ThemeMode } from '../../stores/themeStore';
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
  const [favoriteIds, setFavoriteIds] = useState<Set<string>>(() => new Set());
  const [volume, setVolume] = useState(1);
  const [ariaNowSec, setAriaNowSec] = useState(0);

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
        anchorRef.current = { posSec: st.positionSec, perfMs: performance.now() };
        setAudioState(st);
        setVolume(st.volume);
        if (st.volume > 0) lastNonZeroVolRef.current = st.volume;
      }
    });

    const register = async () => {
      const u1 = await listenAudioState((ev) => {
        if (!active) return;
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
  }, [ translate ]);

  // Refresh favorites & request fresh lyrics sync whenever the mini window becomes visible
  useEffect(() => {
    if (!visible) return;
    void requestLyricsSync();
    let active = true;
    void apiListFavorites()
      .then((res) => {
        if (!active) return;
        const ids = new Set<string>((res.playlist?.tracks ?? []).map((t) => t.id));
        setFavoriteIds(ids);
      })
      .catch(() => {
        // ignore if unauthenticated
      });
    return () => {
      active = false;
    };
  }, [visible]);

  const track = audioState?.track ?? null;
  const status = audioState?.status ?? 'idle';
  const isPlaying = status === 'playing';
  const durationSec =
    audioState && audioState.durationSec > 0
      ? audioState.durationSec
      : track?.duration ?? 0;

  const coverUrl = resolveMediaUrl(track?.coverUrl);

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
  }, [visible, isPlaying, durationSec, track?.id, expanded, audioState, applyProgressDom]);

  const title = track?.displayTitle || track?.title || 'FlareTune';
  const artist = track?.artist || translate("未在播放");
  const isFavorite = Boolean(track && favoriteIds.has(track.id));
  const isMuted = volume <= 0.001;

  const handleDragMouseDown = (e: ReactMouseEvent<HTMLElement>) => {
    if (e.button !== 0) return;
    const target = e.target as HTMLElement | null;
    if (target?.closest('button, input, [data-no-drag="true"]')) return;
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

  const handleToggleFavorite = async () => {
    if (!track) return;
    const trackId = track.id;
    const nextFav = !isFavorite;
    setFavoriteIds((prev) => {
      const copy = new Set(prev);
      if (nextFav) copy.add(trackId);
      else copy.delete(trackId);
      return copy;
    });
    try {
      const res = await apiToggleFavorite({ trackId, favorite: nextFav });
      if (res.playlist?.tracks) {
        setFavoriteIds(new Set(res.playlist.tracks.map((t) => t.id)));
      }
    } catch {
      // rollback
      setFavoriteIds((prev) => {
        const copy = new Set(prev);
        if (nextFav) copy.delete(trackId);
        else copy.add(trackId);
        return copy;
      });
    }
  };

  const handleToggleMute = () => {
    const next = isMuted ? lastNonZeroVolRef.current || 1 : 0;
    if (!isMuted) lastNonZeroVolRef.current = volume;
    setVolume(next);
    void audioSetVolume({ volume: next });
  };

  const handleVolumeWheel = (e: ReactWheelEvent<HTMLButtonElement>) => {
    e.preventDefault();
    e.stopPropagation();
    const delta = e.deltaY < 0 ? 0.05 : -0.05;
    const next = Math.max(0, Math.min(1, Math.round((volume + delta) * 100) / 100));
    if (next > 0) lastNonZeroVolRef.current = next;
    setVolume(next);
    void audioSetVolume({ volume: next });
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
    const clamped = Math.max(0, Math.min(durationSec, targetSec));
    anchorRef.current = { posSec: clamped, perfMs: performance.now() };
    applyProgressDom(clamped);
    void audioSeek({ positionSec: clamped });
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
  const subtitleText =
    displayedLyricLine &&
    displayedLyricLine !== `${title} — ${artist}` &&
    displayedLyricLine !== title
      ? displayedLyricLine
      : artist;

  return (
    <main
      onMouseDown={handleDragMouseDown}
      className="relative flex h-full w-full select-none flex-col justify-between overflow-hidden rounded-2xl border border-ft-border-strong bg-ft-popover text-ft-primary shadow-ft-popover backdrop-blur-2xl"
    >
      {!expanded ? (
        /* Compact Mode: 360×78 */
        <>
          <div className="flex flex-1 items-center gap-2.5 px-3 pt-1">
            {/* Cover */}
            <div className="relative h-11 w-11 shrink-0 overflow-hidden rounded-lg border border-ft-border bg-ft-elevated">
              <CoverImage
                src={coverUrl}
                alt={title}
                draggable={false}
                iconClassName="h-4 w-4"
                className="h-full w-full object-cover"
              />
            </div>

            {/* Title + Live Lyric / Artist */}
            <div className="min-w-0 flex-1">
              <div className="truncate text-xs font-semibold leading-tight text-ft-primary">
                {title}
              </div>
              <div className="mt-0.5 truncate text-[11px] leading-tight text-ft-secondary">
                {subtitleText}
              </div>
            </div>

            {/* Transport + Favorite / Expand / Restore */}
            <div className="flex shrink-0 items-center gap-0.5">
              <button
                type="button"
                onClick={() => void emitMediaKeyAction('prev')}
                title={translate("上一首")}
                aria-label={translate("上一首")}
                className="flex h-7 w-7 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <SkipBack className="h-3.5 w-3.5 fill-current" />
              </button>

              <button
                type="button"
                onClick={() => void emitMediaKeyAction('play_pause')}
                title={isPlaying ? translate("暂停") : translate("播放")}
                aria-label={isPlaying ? translate("暂停") : translate("播放")}
                className="flex h-8 w-8 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg transition-transform hover:scale-105 active:scale-95"
              >
                {isPlaying ? (
                  <Pause className="h-3.5 w-3.5 fill-current" />
                ) : (
                  <Play className="h-3.5 w-3.5 translate-x-[0.5px] fill-current" />
                )}
              </button>

              <button
                type="button"
                onClick={() => void emitMediaKeyAction('next')}
                title={translate("下一首")}
                aria-label={translate("下一首")}
                className="flex h-7 w-7 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <SkipForward className="h-3.5 w-3.5 fill-current" />
              </button>

              <div className="mx-0.5 h-3.5 w-px bg-ft-border" />

              <button
                type="button"
                onClick={() => void handleToggleFavorite()}
                disabled={!track}
                title={isFavorite ? translate("取消收藏") : translate("收藏歌曲")}
                aria-label={isFavorite ? translate("取消收藏") : translate("收藏歌曲")}
                className={`flex h-6 w-6 items-center justify-center rounded-md transition-colors disabled:opacity-35 ${
                  isFavorite
                    ? 'text-rose-500 hover:bg-ft-hover'
                    : 'text-ft-muted hover:bg-ft-hover hover:text-ft-primary'
                }`}
              >
                <Star className={`h-3.5 w-3.5 ${isFavorite ? 'fill-current' : ''}`} />
              </button>

              <button
                type="button"
                onClick={() => void handleToggleExpanded()}
                title={translate("展开迷你播放器")}
                aria-label={translate("展开迷你播放器")}
                className="flex h-6 w-6 items-center justify-center rounded-md text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <ChevronDown className="h-3.5 w-3.5" />
              </button>

              <button
                type="button"
                onClick={() => void handleRestoreMain()}
                title={translate("还原主窗口")}
                aria-label={translate("还原主窗口")}
                className="flex h-6 w-6 items-center justify-center rounded-md text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <Maximize2 className="h-3 w-3" />
              </button>
            </div>
          </div>

          {/* Bottom Thin Draggable + Keyboard-Accessible Progress Slider */}
          <div
            data-no-drag="true"
            {...progressSliderProps}
            onPointerDown={handleSeekPointerDown}
            onPointerMove={handleSeekPointerMove}
            onPointerUp={handleSeekPointerUp}
            onPointerCancel={handleSeekPointerUp}
            title={translate("拖动或点击跳转进度")}
            className="group relative h-2.5 w-full cursor-pointer touch-none rounded-full px-0.5 pt-1.5 outline-none focus-visible:ring-2 focus-visible:ring-ft-focus"
          >
            <div className="h-[3px] w-full overflow-hidden bg-ft-track">
              <div
                ref={progressFillRef}
                className="h-full origin-left bg-ft-track-fill will-change-transform"
                style={{ transform: 'scaleX(0)' }}
              />
            </div>
          </div>
        </>
      ) : (
        /* Expanded Mode: 360×136 */
        <div className="flex h-full flex-col justify-between px-3.5 py-2.5">
          {/* Top Row: Larger Cover + Title/Artist/Lyric + Quick Actions */}
          <div className="flex items-start gap-3">
            <div className="relative h-14 w-14 shrink-0 overflow-hidden rounded-xl border border-ft-border bg-ft-elevated">
              <CoverImage
                src={coverUrl}
                alt={title}
                draggable={false}
                iconClassName="h-5 w-5"
                className="h-full w-full object-cover"
              />
            </div>

            <div className="min-w-0 flex-1 pt-0.5">
              <div className="truncate text-[13px] font-semibold leading-tight text-ft-primary">
                {title}
              </div>
              <div className="mt-0.5 truncate text-[11px] text-ft-secondary">{artist}</div>
              <div className="mt-1 truncate text-[11px] font-medium text-ft-primary/90">
                {displayedLyricLine && displayedLyricLine !== `${title} — ${artist}`
                  ? displayedLyricLine
                  : ' '}
              </div>
            </div>

            <div className="flex shrink-0 items-center gap-0.5">
              <button
                type="button"
                onClick={() => void handleToggleFavorite()}
                disabled={!track}
                title={isFavorite ? translate("取消收藏") : translate("收藏歌曲")}
                aria-label={isFavorite ? translate("取消收藏") : translate("收藏歌曲")}
                className={`flex h-6 w-6 items-center justify-center rounded-md transition-colors disabled:opacity-35 ${
                  isFavorite
                    ? 'text-rose-500 hover:bg-ft-hover'
                    : 'text-ft-muted hover:bg-ft-hover hover:text-ft-primary'
                }`}
              >
                <Star className={`h-3.5 w-3.5 ${isFavorite ? 'fill-current' : ''}`} />
              </button>

              <button
                type="button"
                onClick={() => void handleToggleExpanded()}
                title={translate("收起迷你播放器")}
                aria-label={translate("收起迷你播放器")}
                className="flex h-6 w-6 items-center justify-center rounded-md text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <ChevronUp className="h-3.5 w-3.5" />
              </button>

              <button
                type="button"
                onClick={() => void handleRestoreMain()}
                title={translate("还原主窗口")}
                aria-label={translate("还原主窗口")}
                className="flex h-6 w-6 items-center justify-center rounded-md text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
              >
                <Maximize2 className="h-3 w-3" />
              </button>
            </div>
          </div>

          {/* Bottom Row: Full Draggable Progress Bar + Transport & Utility Controls */}
          <div className="space-y-1.5">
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
                  <SkipBack className="h-3.5 w-3.5 fill-current" />
                </button>

                <button
                  type="button"
                  onClick={() => void emitMediaKeyAction('play_pause')}
                  title={isPlaying ? translate("暂停") : translate("播放")}
                  aria-label={isPlaying ? translate("暂停") : translate("播放")}
                  className="flex h-8 w-8 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg transition-transform hover:scale-105 active:scale-95"
                >
                  {isPlaying ? (
                    <Pause className="h-3.5 w-3.5 fill-current" />
                  ) : (
                    <Play className="h-3.5 w-3.5 translate-x-[0.5px] fill-current" />
                  )}
                </button>

                <button
                  type="button"
                  onClick={() => void emitMediaKeyAction('next')}
                  title={translate("下一首")}
                  aria-label={translate("下一首")}
                  className="flex h-7 w-7 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
                >
                  <SkipForward className="h-3.5 w-3.5 fill-current" />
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
        </div>
      )}
    </main>
  );
}
