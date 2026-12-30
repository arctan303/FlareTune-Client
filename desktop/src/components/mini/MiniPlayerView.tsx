import {
  useEffect,
  useRef,
  useState,
  type MouseEvent as ReactMouseEvent,
} from 'react';
import {
  ChevronDown,
  ChevronUp,
  Maximize2,
  Music,
  Pause,
  Play,
  SkipBack,
  SkipForward,
  Star,
} from 'lucide-react';
import {
  apiListFavorites,
  apiToggleFavorite,
  audioGetState,
  audioSeek,
  emitMediaKeyAction,
  listenAudioState,
  listenLyricsSync,
  listenMiniWindowState,
  miniWindowGetState,
  miniWindowSetExpanded,
  miniWindowToggle,
  windowStartDragging,
} from '../../lib/ipc';
import { formatTime, resolveMediaUrl } from '../../lib/media';
import type { AudioStateEvent, LyricsSyncEvent } from '../../types/ipc';

export function MiniPlayerView() {
  const [audioState, setAudioState] = useState<AudioStateEvent | null>(null);
  const [expanded, setExpanded] = useState(false);
  const [visible, setVisible] = useState(false);
  const [lyricLine, setLyricLine] = useState<string>('');
  const [favoriteIds, setFavoriteIds] = useState<Set<string>>(() => new Set());
  const [coverFailed, setCoverFailed] = useState(false);

  const progressFillRef = useRef<HTMLDivElement | null>(null);
  const currentTimeTextRef = useRef<HTMLSpanElement | null>(null);
  const lastWholeSecRef = useRef(-1);

  const anchorRef = useRef<{ posSec: number; perfMs: number }>({
    posSec: 0,
    perfMs: typeof performance !== 'undefined' ? performance.now() : 0,
  });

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
      }
    });

    const register = async () => {
      const u1 = await listenAudioState((ev) => {
        if (!active) return;
        anchorRef.current = { posSec: ev.positionSec, perfMs: performance.now() };
        setAudioState(ev);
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
        setLyricLine(ev.isInterlude ? '··· 间奏 ···' : ev.text || '');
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

  // Refresh favorites whenever the mini player window becomes visible
  useEffect(() => {
    if (!visible) return;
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

  useEffect(() => {
    setCoverFailed(false);
  }, [coverUrl]);

  // Direct-DOM 60fps progress interpolation while visible & playing (zero root re-renders)
  useEffect(() => {
    const applyProgress = (pos: number) => {
      const ratio = durationSec > 0 ? Math.max(0, Math.min(1, pos / durationSec)) : 0;
      if (progressFillRef.current) {
        progressFillRef.current.style.transform = `scaleX(${ratio})`;
      }
      const whole = Math.floor(pos);
      if (whole !== lastWholeSecRef.current) {
        lastWholeSecRef.current = whole;
        if (currentTimeTextRef.current) {
          currentTimeTextRef.current.textContent = formatTime(whole);
        }
      }
    };

    lastWholeSecRef.current = -1;
    applyProgress(anchorRef.current.posSec);

    if (!visible || !isPlaying) {
      return;
    }

    let rafId = 0;
    const tick = () => {
      const elapsed = Math.max(0, (performance.now() - anchorRef.current.perfMs) / 1000);
      const next = anchorRef.current.posSec + elapsed;
      applyProgress(durationSec > 0 ? Math.min(durationSec, next) : next);
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);

    return () => cancelAnimationFrame(rafId);
  }, [visible, isPlaying, durationSec, track?.id, expanded, audioState]);

  const title = track?.displayTitle || track?.title || 'FlareTune';
  const artist = track?.artist || '未在播放';
  const isFavorite = Boolean(track && favoriteIds.has(track.id));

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

  const handleSeekClick = (e: ReactMouseEvent<HTMLDivElement>) => {
    if (durationSec <= 0) return;
    const rect = e.currentTarget.getBoundingClientRect();
    if (rect.width <= 0) return;
    const ratio = Math.max(0, Math.min(1, (e.clientX - rect.left) / rect.width));
    const targetSec = ratio * durationSec;
    anchorRef.current = { posSec: targetSec, perfMs: performance.now() };
    if (progressFillRef.current) {
      progressFillRef.current.style.transform = `scaleX(${ratio})`;
    }
    const whole = Math.floor(targetSec);
    lastWholeSecRef.current = whole;
    if (currentTimeTextRef.current) {
      currentTimeTextRef.current.textContent = formatTime(whole);
    }
    void audioSeek({ positionSec: targetSec });
  };

  const subtitleText =
    lyricLine && lyricLine !== `${title} — ${artist}` && lyricLine !== title
      ? lyricLine
      : artist;

  return (
    <main
      onMouseDown={handleDragMouseDown}
      className="relative flex h-full w-full select-none flex-col justify-between overflow-hidden rounded-2xl border border-white/[0.12] bg-zinc-950/90 text-zinc-100 shadow-2xl backdrop-blur-2xl"
    >
      {!expanded ? (
        /* Compact Mode: 360×78 */
        <>
          <div className="flex flex-1 items-center gap-2.5 px-3 pt-1">
            {/* Cover */}
            <div className="relative h-11 w-11 shrink-0 overflow-hidden rounded-lg bg-white/[0.06] ring-1 ring-white/10">
              {coverUrl && !coverFailed ? (
                <img
                  src={coverUrl}
                  alt={title}
                  onError={() => setCoverFailed(true)}
                  className="h-full w-full object-cover"
                />
              ) : (
                <div className="flex h-full w-full items-center justify-center text-zinc-500">
                  <Music className="h-4 w-4" />
                </div>
              )}
            </div>

            {/* Title + Live Lyric / Artist */}
            <div className="min-w-0 flex-1">
              <div className="truncate text-xs font-semibold leading-tight text-zinc-100">
                {title}
              </div>
              <div className="mt-0.5 truncate text-[11px] leading-tight text-zinc-400">
                {subtitleText}
              </div>
            </div>

            {/* Transport + Expand / Restore */}
            <div className="flex shrink-0 items-center gap-0.5">
              <button
                type="button"
                onClick={() => void emitMediaKeyAction('prev')}
                title="上一首"
                aria-label="上一首"
                className="flex h-7 w-7 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
              >
                <SkipBack className="h-3.5 w-3.5 fill-current" />
              </button>

              <button
                type="button"
                onClick={() => void emitMediaKeyAction('play_pause')}
                title={isPlaying ? '暂停' : '播放'}
                aria-label={isPlaying ? '暂停' : '播放'}
                className="flex h-8 w-8 items-center justify-center rounded-full bg-zinc-100 text-zinc-950 transition-transform hover:scale-105 active:scale-95"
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
                title="下一首"
                aria-label="下一首"
                className="flex h-7 w-7 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
              >
                <SkipForward className="h-3.5 w-3.5 fill-current" />
              </button>

              <div className="mx-0.5 h-3.5 w-px bg-white/10" />

              <button
                type="button"
                onClick={() => void handleToggleExpanded()}
                title="展开迷你播放器"
                aria-label="展开迷你播放器"
                className="flex h-6 w-6 items-center justify-center rounded-md text-zinc-400 transition-colors hover:bg-white/10 hover:text-zinc-100"
              >
                <ChevronDown className="h-3.5 w-3.5" />
              </button>

              <button
                type="button"
                onClick={() => void handleRestoreMain()}
                title="还原主窗口"
                aria-label="还原主窗口"
                className="flex h-6 w-6 items-center justify-center rounded-md text-zinc-400 transition-colors hover:bg-white/10 hover:text-zinc-100"
              >
                <Maximize2 className="h-3 w-3" />
              </button>
            </div>
          </div>

          {/* Bottom Thin Interactive Progress Bar */}
          <div
            data-no-drag="true"
            onClick={handleSeekClick}
            title="点击跳转进度"
            className="group relative h-2 w-full cursor-pointer px-0.5 pt-1"
          >
            <div className="h-[3px] w-full overflow-hidden bg-white/[0.08]">
              <div
                ref={progressFillRef}
                className="h-full origin-left bg-zinc-100 will-change-transform"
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
            <div className="relative h-14 w-14 shrink-0 overflow-hidden rounded-xl bg-white/[0.06] ring-1 ring-white/12">
              {coverUrl && !coverFailed ? (
                <img
                  src={coverUrl}
                  alt={title}
                  onError={() => setCoverFailed(true)}
                  className="h-full w-full object-cover"
                />
              ) : (
                <div className="flex h-full w-full items-center justify-center text-zinc-500">
                  <Music className="h-5 w-5" />
                </div>
              )}
            </div>

            <div className="min-w-0 flex-1 pt-0.5">
              <div className="truncate text-[13px] font-semibold leading-tight text-zinc-100">
                {title}
              </div>
              <div className="mt-0.5 truncate text-[11px] text-zinc-400">{artist}</div>
              <div className="mt-1 truncate text-[11px] font-medium text-zinc-200/90">
                {lyricLine && lyricLine !== `${title} — ${artist}` ? lyricLine : ' '}
              </div>
            </div>

            <div className="flex shrink-0 items-center gap-0.5">
              <button
                type="button"
                onClick={() => void handleToggleFavorite()}
                disabled={!track}
                title={isFavorite ? '取消收藏' : '收藏歌曲'}
                aria-label={isFavorite ? '取消收藏' : '收藏歌曲'}
                className={`flex h-6 w-6 items-center justify-center rounded-md transition-colors disabled:opacity-35 ${
                  isFavorite
                    ? 'text-amber-400 hover:bg-white/10'
                    : 'text-zinc-400 hover:bg-white/10 hover:text-zinc-100'
                }`}
              >
                <Star className={`h-3.5 w-3.5 ${isFavorite ? 'fill-current' : ''}`} />
              </button>

              <button
                type="button"
                onClick={() => void handleToggleExpanded()}
                title="收起迷你播放器"
                aria-label="收起迷你播放器"
                className="flex h-6 w-6 items-center justify-center rounded-md text-zinc-400 transition-colors hover:bg-white/10 hover:text-zinc-100"
              >
                <ChevronUp className="h-3.5 w-3.5" />
              </button>

              <button
                type="button"
                onClick={() => void handleRestoreMain()}
                title="还原主窗口"
                aria-label="还原主窗口"
                className="flex h-6 w-6 items-center justify-center rounded-md text-zinc-400 transition-colors hover:bg-white/10 hover:text-zinc-100"
              >
                <Maximize2 className="h-3 w-3" />
              </button>
            </div>
          </div>

          {/* Bottom Row: Full Progress Bar + Transport Controls */}
          <div className="space-y-1.5">
            <div className="flex items-center gap-2">
              <span
                ref={currentTimeTextRef}
                className="w-8 shrink-0 tabular-nums text-[10px] text-zinc-400"
              >
                {formatTime(anchorRef.current.posSec)}
              </span>
              <div
                data-no-drag="true"
                onClick={handleSeekClick}
                className="group relative flex h-3 flex-1 cursor-pointer items-center"
              >
                <div className="h-1 w-full overflow-hidden rounded-full bg-white/[0.12]">
                  <div
                    ref={progressFillRef}
                    className="h-full origin-left rounded-full bg-zinc-100 will-change-transform"
                    style={{ transform: 'scaleX(0)' }}
                  />
                </div>
              </div>
              <span className="w-8 shrink-0 text-right tabular-nums text-[10px] text-zinc-400">
                {formatTime(durationSec)}
              </span>
            </div>

            <div className="flex items-center justify-center gap-3">
              <button
                type="button"
                onClick={() => void emitMediaKeyAction('prev')}
                title="上一首"
                aria-label="上一首"
                className="flex h-7 w-7 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
              >
                <SkipBack className="h-3.5 w-3.5 fill-current" />
              </button>

              <button
                type="button"
                onClick={() => void emitMediaKeyAction('play_pause')}
                title={isPlaying ? '暂停' : '播放'}
                aria-label={isPlaying ? '暂停' : '播放'}
                className="flex h-8 w-8 items-center justify-center rounded-full bg-zinc-100 text-zinc-950 transition-transform hover:scale-105 active:scale-95"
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
                title="下一首"
                aria-label="下一首"
                className="flex h-7 w-7 items-center justify-center rounded-full text-zinc-300 transition-colors hover:bg-white/10 hover:text-white"
              >
                <SkipForward className="h-3.5 w-3.5 fill-current" />
              </button>
            </div>
          </div>
        </div>
      )}
    </main>
  );
}
