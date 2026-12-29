import { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import {
  Languages,
  ListMusic,
  Loader2,
  Music,
  Pause,
  Play,
  Repeat,
  Repeat1,
  Shuffle,
  SkipBack,
  SkipForward,
  Star,
  Volume1,
  Volume2,
  VolumeX,
} from 'lucide-react';
import { computeLyricsFrame, getLineTranslation } from '../../lib/lyricsEngine';
import { formatTime, getQualityLabel, resolveMediaUrl } from '../../lib/media';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { CrossfadeCover } from '../common/CrossfadeCover';
import { ScrubBar } from '../common/ScrubBar';
import { InterludeDots } from './InterludeDots';

interface FluidLyricsStageProps {
  isActive: boolean;
  moreMenuItems: CascadeMenuItem[];
  moreMenuOpen: boolean;
  onMoreMenuOpenChange: (open: boolean) => void;
}

const CLASSIC_LYRIC_SCROLL_MS = 720;
const CLASSIC_LYRIC_LARGE_JUMP_MS = 420;

function classicLyricEase(progress: number): number {
  const t = Math.max(0, Math.min(1, progress));
  return 1 - (1 - t) ** 4;
}

function clampColorLuma(rgb: [number, number, number], maxLuma = 0.58): [number, number, number] {
  const luma = (0.2126 * rgb[0] + 0.7152 * rgb[1] + 0.0722 * rgb[2]) / 255;
  const factor = luma > maxLuma && luma > 0 ? maxLuma / luma : 1;
  return [
    Math.max(10, Math.min(255, Math.round(rgb[0] * factor))),
    Math.max(10, Math.min(255, Math.round(rgb[1] * factor))),
    Math.max(10, Math.min(255, Math.round(rgb[2] * factor))),
  ];
}

interface ActiveLineSnapshot {
  lineIndex: number;
  isInterlude: boolean;
  interludeProgress: number;
  interludeStartSec: number | null;
  interludeEndSec: number | null;
}

export function FluidLyricsStage({
  isActive,
  moreMenuItems,
  moreMenuOpen,
  onMoreMenuOpenChange,
}: FluidLyricsStageProps) {
  const track = usePlayerStore((s) => s.track);
  const status = usePlayerStore((s) => s.status);
  const durationSec = usePlayerStore((s) => s.durationSec);
  const lyrics = usePlayerStore((s) => s.lyrics);
  const lyricsLoading = usePlayerStore((s) => s.lyricsLoading);
  const showTranslation = usePlayerStore((s) => s.showTranslation);
  const showLyricInterludes = usePlayerStore((s) => s.preferences.showLyricInterludes !== false);
  const toggleShowTranslation = usePlayerStore((s) => s.toggleShowTranslation);
  const palette = usePlayerStore((s) => s.palette);
  const quality = usePlayerStore((s) => s.quality);
  const volume = usePlayerStore((s) => s.volume);
  const muted = usePlayerStore((s) => s.muted);
  const playMode = usePlayerStore((s) => s.playMode);
  const queueLength = usePlayerStore((s) => s.queue.length);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const playNext = usePlayerStore((s) => s.playNext);
  const playPrev = usePlayerStore((s) => s.playPrev);
  const seek = usePlayerStore((s) => s.seek);
  const setVolume = usePlayerStore((s) => s.setVolume);
  const toggleMute = usePlayerStore((s) => s.toggleMute);
  const cyclePlayMode = usePlayerStore((s) => s.cyclePlayMode);
  const setStageOpen = usePlayerStore((s) => s.setStageOpen);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const queueDrawerOpen = useNavStore((s) => s.queueDrawerOpen);
  const toggleQueueDrawer = useNavStore((s) => s.toggleQueueDrawer);
  const openArtist = useNavStore((s) => s.openArtist);

  const isFav = usePlaylistStore((s) => (track ? s.favoriteIds.has(track.id) : false));
  const toggleFavorite = usePlaylistStore((s) => s.toggleFavorite);

  // Dual-layer blurred cover background crossfade (A3: zero 60fps Canvas overhead)
  const coverUrl = resolveMediaUrl(track?.coverUrl) ?? null;
  const [bgActiveUrl, setBgActiveUrl] = useState<string | null>(coverUrl);
  const [bgPrevUrl, setBgPrevUrl] = useState<string | null>(null);
  const [bgIncomingReady, setBgIncomingReady] = useState(true);
  const bgClearTimerRef = useRef<number | null>(null);

  useEffect(() => {
    if (coverUrl === bgActiveUrl) return;
    if (bgClearTimerRef.current !== null) {
      window.clearTimeout(bgClearTimerRef.current);
      bgClearTimerRef.current = null;
    }
    setBgPrevUrl(bgActiveUrl);
    setBgActiveUrl(coverUrl);
    setBgIncomingReady(!coverUrl);
    if (!coverUrl) {
      bgClearTimerRef.current = window.setTimeout(() => {
        setBgPrevUrl(null);
        bgClearTimerRef.current = null;
      }, 640);
    }
    return () => {
      if (bgClearTimerRef.current !== null) {
        window.clearTimeout(bgClearTimerRef.current);
        bgClearTimerRef.current = null;
      }
    };
    // eslint-disable-next-line react-hooks/exhaustive-deps
  }, [coverUrl]);

  const handleBgLoad = useCallback(() => {
    setBgIncomingReady(true);
    if (bgClearTimerRef.current !== null) {
      window.clearTimeout(bgClearTimerRef.current);
    }
    bgClearTimerRef.current = window.setTimeout(() => {
      setBgPrevUrl(null);
      bgClearTimerRef.current = null;
    }, 640);
  }, []);

  // Luma-clamped ambient base color (Android PlayerArtworkBackdrop parity: luma <= 0.58)
  const ambientBaseColor = useMemo(() => {
    const [c0, , c2] = palette;
    const clamped = clampColorLuma(c2, 0.22);
    const tint = clampColorLuma(c0, 0.58);
    return {
      deep: `rgb(${clamped[0]}, ${clamped[1]}, ${clamped[2]})`,
      glow: `rgba(${tint[0]}, ${tint[1]}, ${tint[2]}, 0.28)`,
    };
  }, [palette]);

  // Playback progress & transport micro-interactions
  const [displayPos, setDisplayPos] = useState(0);
  const [draggingPos, setDraggingPos] = useState<number | null>(null);
  const [starPopNonce, setStarPopNonce] = useState(0);

  // Lyrics scroll & active line state (decoupled from 60fps word sweep to avoid full-tree re-renders)
  const scrollContainerRef = useRef<HTMLDivElement | null>(null);
  const lineRefs = useRef<Array<HTMLButtonElement | null>>([]);
  const wordSpanRefs = useRef<Array<HTMLSpanElement | null>>([]);
  const scrollAnimRef = useRef<number | null>(null);
  const hasPositionedOnEnterRef = useRef(false);
  const userScrollTimerRef = useRef<number | null>(null);
  const [isUserScrolling, setIsUserScrolling] = useState(false);

  const [snap, setSnap] = useState<ActiveLineSnapshot>(() => {
    const f = computeLyricsFrame(lyrics, getInterpolatedPositionSec());
    return {
      lineIndex: f.lineIndex,
      isInterlude: f.isInterlude,
      interludeProgress: f.interludeProgress,
      interludeStartSec: f.interludeStartSec,
      interludeEndSec: f.interludeEndSec,
    };
  });

  // Hover/wheel expandable volume control (right-column bottom tools bar)
  const [volumeOpen, setVolumeOpen] = useState(false);
  const volumeCloseTimerRef = useRef<number | null>(null);
  const volumeDraggingRef = useRef(false);

  const openVolumePanel = useCallback(() => {
    if (volumeCloseTimerRef.current !== null) {
      window.clearTimeout(volumeCloseTimerRef.current);
      volumeCloseTimerRef.current = null;
    }
    setVolumeOpen(true);
  }, []);

  const scheduleCloseVolumePanel = useCallback((delay = 1400) => {
    if (volumeCloseTimerRef.current !== null) {
      window.clearTimeout(volumeCloseTimerRef.current);
    }
    volumeCloseTimerRef.current = window.setTimeout(() => {
      volumeCloseTimerRef.current = null;
      if (!volumeDraggingRef.current) {
        setVolumeOpen(false);
      }
    }, delay);
  }, []);

  useEffect(() => {
    return () => {
      if (volumeCloseTimerRef.current !== null) window.clearTimeout(volumeCloseTimerRef.current);
      if (userScrollTimerRef.current !== null) window.clearTimeout(userScrollTimerRef.current);
      if (scrollAnimRef.current !== null) cancelAnimationFrame(scrollAnimRef.current);
    };
  }, []);

  // Reset initial positioning lock when track or lyrics change
  useEffect(() => {
    hasPositionedOnEnterRef.current = false;
    setIsUserScrolling(false);
    wordSpanRefs.current = [];
    const f = computeLyricsFrame(lyrics, getInterpolatedPositionSec());
    setSnap({
      lineIndex: f.lineIndex,
      isInterlude: f.isInterlude,
      interludeProgress: f.interludeProgress,
      interludeStartSec: f.interludeStartSec,
      interludeEndSec: f.interludeEndSec,
    });
  }, [track?.id, lyrics, getInterpolatedPositionSec]);

  // Unified 60fps loop: updates progress bar, active line transitions, and direct-DOM flat-baseline word sweep
  useEffect(() => {
    if (!isActive) return;

    let rafId: number | null = null;
    let lastSnapSig = '';
    let lastTimeUiMs = 0;

    const applyWordSweepToDom = (activeWordIndex: number, wordProgress: number, wordCount: number) => {
      for (let w = 0; w < wordCount; w++) {
        const el = wordSpanRefs.current[w];
        if (!el) continue;
        const pct =
          w < activeWordIndex
            ? 100
            : w === activeWordIndex
              ? Math.round(wordProgress * 100)
              : 0;
        const feather = Math.min(100, pct + 10);
        el.style.backgroundImage = `linear-gradient(90deg, rgba(255,255,255,0.98) ${pct}%, rgba(255,255,255,0.34) ${feather}%)`;
      }
    };

    const tick = (now: number) => {
      const state = usePlayerStore.getState();
      const posSec = state.getInterpolatedPositionSec();

      // Throttle progress readout React state to ~20fps when playing (keeps ScrubBar smooth with minimal renders)
      if (now - lastTimeUiMs >= 50 || state.status !== 'playing') {
        lastTimeUiMs = now;
        setDisplayPos(posSec);
      }

      const nextFrame = computeLyricsFrame(state.lyrics, posSec);

      // Direct DOM update for active line's word-by-word feathered sweep (zero full-list re-render, flat baseline)
      if (nextFrame.activeLine?.words && nextFrame.activeLine.words.length > 0) {
        applyWordSweepToDom(
          nextFrame.activeWordIndex,
          nextFrame.wordProgress,
          nextFrame.activeLine.words.length
        );
      }

      // Only commit React state when line index changes or interlude progress steps visibly
      const interludeBucket = nextFrame.isInterlude ? Math.round(nextFrame.interludeProgress * 60) : -1;
      const sig = `${nextFrame.lineIndex}|${interludeBucket}`;
      if (sig !== lastSnapSig) {
        lastSnapSig = sig;
        setSnap({
          lineIndex: nextFrame.lineIndex,
          isInterlude: nextFrame.isInterlude,
          interludeProgress: nextFrame.interludeProgress,
          interludeStartSec: nextFrame.interludeStartSec,
          interludeEndSec: nextFrame.interludeEndSec,
        });
      }

      rafId = requestAnimationFrame(tick);
    };

    rafId = requestAnimationFrame(tick);
    return () => {
      if (rafId !== null) cancelAnimationFrame(rafId);
    };
  }, [isActive]);

  // 720ms quartic deceleration scroll (reads offsetTop ONCE per line transition, zero per-frame layout thrash)
  useLayoutEffect(() => {
    if (scrollAnimRef.current !== null) {
      cancelAnimationFrame(scrollAnimRef.current);
      scrollAnimRef.current = null;
    }
    const container = scrollContainerRef.current;
    if (!container || isUserScrolling) return;

    if (!lyrics || lyrics.lines.length === 0) {
      container.scrollTop = 0;
      return;
    }

    if (snap.lineIndex < 0) {
      if (!hasPositionedOnEnterRef.current) {
        container.scrollTop = 0;
        hasPositionedOnEnterRef.current = true;
      }
      return;
    }

    const activeEl = lineRefs.current[snap.lineIndex];
    if (!activeEl) return;

    // Single layout read before animation starts
    const targetTop = Math.max(
      0,
      activeEl.offsetTop - container.clientHeight * 0.42 + activeEl.offsetHeight * 0.5
    );

    // First positioning on stage enter: jump immediately (no slow slide from top)
    if (!hasPositionedOnEnterRef.current) {
      hasPositionedOnEnterRef.current = true;
      container.scrollTop = targetTop;
      return;
    }

    const startTop = container.scrollTop;
    const distance = targetTop - startTop;
    if (Math.abs(distance) < 1) return;

    const largeJump = Math.abs(distance) > container.clientHeight * 0.85;
    const duration = largeJump ? CLASSIC_LYRIC_LARGE_JUMP_MS : CLASSIC_LYRIC_SCROLL_MS;
    let startTime: number | null = null;

    const step = (now: number) => {
      if (startTime === null) startTime = now;
      const elapsed = now - startTime;
      const progress = Math.min(1, elapsed / duration);
      container.scrollTop = startTop + distance * classicLyricEase(progress);
      if (progress < 1) {
        scrollAnimRef.current = requestAnimationFrame(step);
      } else {
        scrollAnimRef.current = null;
      }
    };

    scrollAnimRef.current = requestAnimationFrame(step);
    return () => {
      if (scrollAnimRef.current !== null) {
        cancelAnimationFrame(scrollAnimRef.current);
        scrollAnimRef.current = null;
      }
    };
  }, [snap.lineIndex, lyrics, showTranslation, isUserScrolling]);

  const handleUserScroll = useCallback(() => {
    if (scrollAnimRef.current !== null) {
      cancelAnimationFrame(scrollAnimRef.current);
      scrollAnimRef.current = null;
    }
    setIsUserScrolling(true);
    if (userScrollTimerRef.current !== null) {
      window.clearTimeout(userScrollTimerRef.current);
    }
    userScrollTimerRef.current = window.setTimeout(() => {
      userScrollTimerRef.current = null;
      setIsUserScrolling(false);
    }, 2400);
  }, []);

  const displayTitle = track ? track.displayTitle || track.title : '未在播放';
  const effectivePos = draggingPos ?? displayPos;
  const maxDuration = durationSec > 0 ? durationSec : track?.duration ?? 0;
  const effectiveVol = muted ? 0 : volume;
  const hasTranslation = Boolean(
    lyrics?.translation?.supported &&
      (lyrics.translation.lines?.some((l) => l.trim().length > 0) ||
        lyrics.lines.some((l) => Boolean(l.tlyric?.trim())))
  );

  return (
    <div
      className="relative flex h-full w-full overflow-hidden transition-colors duration-[600ms]"
      style={{ backgroundColor: ambientBaseColor.deep }}
    >
      {/* A3 Dual-Layer Blurred Cover Crossfade Background (zero 60fps Canvas overhead) */}
      <div className="pointer-events-none absolute inset-0 overflow-hidden" aria-hidden="true">
        {bgPrevUrl && (
          <img
            src={bgPrevUrl}
            alt=""
            className="absolute inset-0 h-full w-full scale-115 object-cover blur-[64px] saturate-[1.35] brightness-[0.5]"
          />
        )}
        {bgActiveUrl && (
          <img
            key={bgActiveUrl}
            src={bgActiveUrl}
            alt=""
            onLoad={handleBgLoad}
            onError={handleBgLoad}
            className={`absolute inset-0 h-full w-full scale-115 object-cover blur-[64px] saturate-[1.35] brightness-[0.5] transition-opacity duration-[600ms] ease-out ${
              bgIncomingReady ? 'opacity-100' : 'opacity-0'
            }`}
          />
        )}
        {/* Subtle luma-clamped ambient wash + legibility vignette */}
        <div
          className="absolute inset-0 transition-opacity duration-[600ms]"
          style={{
            background: `radial-gradient(circle at 26% 36%, ${ambientBaseColor.glow}, transparent 60%), linear-gradient(to bottom, rgba(0,0,0,0.34), rgba(0,0,0,0.22) 45%, rgba(0,0,0,0.52))`,
          }}
        />
      </div>

      {/* Web 40/60 Classic Integrated Two-Column Stage */}
      <div className="ft-classic-stage relative z-10 mx-auto grid h-full w-full max-w-[1440px] grid-cols-1 items-center gap-10 px-8 pb-10 pt-16 md:grid-cols-[var(--classic-cover-size)_minmax(0,1fr)] md:gap-12 md:px-12 lg:gap-16 lg:px-16 xl:gap-20">
        {/* Left Column: Integrated Cover + Metadata + Progress + Transport (aligned strictly to cover width) */}
        <div className="hidden w-full flex-col items-stretch justify-center md:flex">
          {/* Album Artwork */}
          <div
            className="relative aspect-square w-full overflow-hidden rounded-2xl bg-white/[0.06] shadow-[0_28px_72px_rgba(0,0,0,0.56)] ring-1 ring-white/15 transition-transform duration-[380ms] ease-[cubic-bezier(0.22,1,0.36,1)]"
            style={{
              transform: status === 'playing' ? 'scale(1)' : 'scale(0.95)',
            }}
          >
            <CrossfadeCover
              src={coverUrl}
              alt={displayTitle}
              fallback={
                <div className="flex h-full w-full items-center justify-center text-white/35">
                  <Music className="h-16 w-16" />
                </div>
              }
            />
          </div>

          {/* Metadata Row (Title + Quality Badge + Favorite + ⋮ Single-Outlet Menu) */}
          <div key={track?.id ?? 'classic-idle'} className="ft-text-enter mt-5 w-full min-w-0">
            <div className="flex items-center gap-2">
              <div className="flex min-w-0 flex-1 items-center gap-2">
                <h2 className="font-display truncate text-[21px] font-semibold leading-snug tracking-tight text-white/95">
                  {displayTitle}
                </h2>
                {track && (
                  <span className="shrink-0 rounded bg-white/12 px-1.5 py-0.5 text-[10px] font-medium text-white/75">
                    {getQualityLabel(quality)}
                  </span>
                )}
              </div>

              <div className="flex shrink-0 items-center gap-0.5">
                <button
                  type="button"
                  disabled={!track}
                  onClick={() => {
                    if (track) {
                      if (!isFav) setStarPopNonce((n) => n + 1);
                      void toggleFavorite(track.id);
                    }
                  }}
                  title={isFav ? '取消收藏' : '加入我的收藏'}
                  aria-label={isFav ? '取消收藏' : '加入我的收藏'}
                  className="flex h-8 w-8 items-center justify-center rounded-full text-white/70 transition-colors duration-150 hover:bg-white/[0.1] hover:text-white disabled:opacity-35"
                >
                  <Star
                    key={starPopNonce > 0 && isFav ? `classic-pop-${starPopNonce}` : 'classic-static'}
                    className={`h-4 w-4 transition-colors duration-150 ${
                      isFav
                        ? `fill-rose-500 text-rose-500 ${starPopNonce > 0 ? 'ft-star-pop' : ''}`
                        : ''
                    }`}
                  />
                </button>

                <CascadeMenu
                  items={moreMenuItems}
                  ariaLabel="更多播放器操作"
                  align="right"
                  open={moreMenuOpen}
                  onOpenChange={onMoreMenuOpenChange}
                  triggerClassName="flex h-8 w-8 items-center justify-center rounded-full text-white/70 transition-colors duration-150 hover:bg-white/[0.1] hover:text-white"
                />
              </div>
            </div>

            <p className="mt-0.5 truncate text-sm text-white/65">
              {track?.artistId ? (
                <button
                  type="button"
                  onClick={() => {
                    setStageOpen(false);
                    openArtist(track.artistId!, track.source);
                  }}
                  className="hover:text-white hover:underline"
                >
                  {track.artist || '未知歌手'}
                </button>
              ) : (
                <span>{track?.artist || '未知歌手'}</span>
              )}
              {track?.album ? ` · ${track.album}` : ''}
            </p>
          </div>

          {/* Slim Progress ScrubBar + Timecodes */}
          <div className="mt-4 flex w-full items-center gap-2.5">
            <span className="w-10 shrink-0 tabular-nums text-xs text-white/65">
              {formatTime(effectivePos)}
            </span>
            <ScrubBar
              value={effectivePos}
              max={maxDuration || 100}
              disabled={!track || maxDuration <= 0}
              ariaLabel="播放进度"
              formatTooltip={formatTime}
              onChange={(v) => setDraggingPos(v)}
              onCommit={(v) => {
                setDraggingPos(null);
                void seek(v);
              }}
              className="flex-1"
              trackBgClassName="bg-white/20"
              fillClassName="bg-white/90"
            />
            <span className="w-10 shrink-0 text-right tabular-nums text-xs text-white/65">
              {formatTime(maxDuration)}
            </span>
          </div>

          {/* Transport Controls (Mode / Prev / Play-Pause / Next / Queue) */}
          <div className="mt-3 flex w-full items-center justify-between">
            <button
              type="button"
              onClick={cyclePlayMode}
              title={
                playMode === 'loop'
                  ? '单曲循环'
                  : playMode === 'shuffle'
                    ? '随机播放'
                    : '顺序播放'
              }
              aria-label="切换播放模式"
              className={`flex h-9 w-9 items-center justify-center rounded-full transition-colors duration-150 hover:bg-white/[0.1] hover:text-white ${
                playMode !== 'sequence' ? 'text-white' : 'text-white/65'
              }`}
            >
              {playMode === 'loop' ? (
                <Repeat1 className="h-[18px] w-[18px]" />
              ) : playMode === 'shuffle' ? (
                <Shuffle className="h-[18px] w-[18px]" />
              ) : (
                <Repeat className="h-[18px] w-[18px]" />
              )}
            </button>

            <div className="flex items-center gap-6">
              <button
                type="button"
                onClick={() => void playPrev()}
                disabled={!track}
                aria-label="上一首"
                title="上一首"
                className="flex h-10 w-10 items-center justify-center rounded-full text-white/80 transition-all duration-150 hover:bg-white/[0.08] hover:text-white active:scale-95 disabled:opacity-35"
              >
                <SkipBack className="h-6 w-6 fill-current" />
              </button>

              <button
                type="button"
                onClick={() => void togglePlayPause()}
                disabled={!track}
                aria-label={
                  status === 'loading' ? '加载中' : status === 'playing' ? '暂停' : '播放'
                }
                title={status === 'playing' ? '暂停' : '播放'}
                className="flex h-12 w-12 items-center justify-center rounded-full text-white/95 transition-all duration-150 hover:scale-105 hover:bg-white/[0.1] hover:text-white active:scale-95 disabled:opacity-35 disabled:hover:scale-100"
              >
                {status === 'loading' ? (
                  <Loader2 className="h-7 w-7 animate-spin" />
                ) : status === 'playing' ? (
                  <Pause className="h-7 w-7 fill-current" />
                ) : (
                  <Play className="h-7 w-7 translate-x-[1.5px] fill-current" />
                )}
              </button>

              <button
                type="button"
                onClick={() => void playNext(true)}
                disabled={!track}
                aria-label="下一首"
                title="下一首"
                className="flex h-10 w-10 items-center justify-center rounded-full text-white/80 transition-all duration-150 hover:bg-white/[0.08] hover:text-white active:scale-95 disabled:opacity-35"
              >
                <SkipForward className="h-6 w-6 fill-current" />
              </button>
            </div>

            <button
              type="button"
              onClick={toggleQueueDrawer}
              title={`播放队列 (${queueLength})`}
              aria-label="打开播放队列"
              aria-expanded={queueDrawerOpen}
              className={`flex h-9 w-9 items-center justify-center rounded-full transition-all duration-150 active:scale-95 ${
                queueDrawerOpen
                  ? 'bg-white/[0.16] text-white'
                  : 'text-white/65 hover:bg-white/[0.1] hover:text-white'
              }`}
            >
              <ListMusic className="h-[18px] w-[18px]" />
            </button>
          </div>
        </div>

        {/* Right Column: Pure Lyrics Reading Area + Minimalist Bottom Tools Bar */}
        <div className="flex h-full min-h-0 w-full flex-col">
          <div
            ref={scrollContainerRef}
            onWheel={handleUserScroll}
            onTouchMove={handleUserScroll}
            className="no-scrollbar relative min-h-0 flex-1 overflow-y-auto pr-4"
            style={{
              maskImage:
                'linear-gradient(to bottom, transparent 0%, black 12%, black 84%, transparent 100%)',
              WebkitMaskImage:
                'linear-gradient(to bottom, transparent 0%, black 12%, black 84%, transparent 100%)',
            }}
          >
            {lyricsLoading ? (
              <div className="flex h-full items-center text-sm text-white/55">正在加载歌词...</div>
            ) : !lyrics || lyrics.status === 'not_needed' ? (
              <div className="flex h-full items-center text-xl font-medium text-white/55">
                {lyrics?.reason === 'instrumental' ? '纯音乐，请欣赏' : '暂无歌词'}
              </div>
            ) : lyrics.status === 'not_found' || lyrics.lines.length === 0 ? (
              <div className="flex h-full items-center text-xl font-medium text-white/55">
                暂无歌词
              </div>
            ) : (
              <div className="space-y-5 py-[38vh]">
                {/* Interlude indicator before first line */}
                {showLyricInterludes && snap.isInterlude && snap.lineIndex < 0 && (
                  <div className="py-2">
                    <InterludeDots
                      progress={snap.interludeProgress}
                      size="lg"
                      playing={status === 'playing'}
                      interludeStartSec={snap.interludeStartSec}
                      interludeEndSec={snap.interludeEndSec}
                      onSeekDot={(t) => {
                        setIsUserScrolling(false);
                        void seek(t);
                      }}
                    />
                  </div>
                )}

                {lyrics.lines.map((line, index) => {
                  const isLineActive = index === snap.lineIndex;
                  const distance = snap.lineIndex >= 0 ? Math.abs(index - snap.lineIndex) : 0;
                  const isPast = snap.lineIndex >= 0 && index < snap.lineIndex;
                  const translation = showTranslation ? getLineTranslation(lyrics, index) : null;
                  const canSeek = line.time != null && Number.isFinite(line.time);

                  // 4-tier depth opacity; active line stays at scale(1) baseline, inactive gently recedes to 0.95
                  const opacity = isUserScrolling
                    ? isLineActive
                      ? 1
                      : 0.5
                    : isLineActive
                      ? 1
                      : distance === 1
                        ? isPast
                          ? 0.34
                          : 0.48
                        : distance === 2
                          ? isPast
                            ? 0.24
                            : 0.32
                          : isPast
                            ? 0.16
                            : 0.22;

                  const scale = isLineActive || isUserScrolling ? 1 : 0.95;

                  return (
                    <div key={index} className="space-y-3">
                      <button
                        ref={(el) => {
                          lineRefs.current[index] = el;
                        }}
                        type="button"
                        disabled={!canSeek}
                        onClick={() => {
                          if (line.time != null) {
                            setIsUserScrolling(false);
                            void seek(line.time);
                          }
                        }}
                        className={`group block w-full text-left transition-[transform,opacity] duration-[420ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                          canSeek ? 'cursor-pointer' : 'cursor-default'
                        }`}
                        style={{
                          opacity,
                          transform: `scale(${scale})`,
                          transformOrigin: 'left center',
                        }}
                      >
                        <div
                          className={`font-display text-[26px] leading-[1.32] tracking-tight lg:text-[29px] ${
                            isLineActive
                              ? 'font-semibold text-white'
                              : 'font-medium text-white/90 group-hover:text-white'
                          }`}
                          style={
                            isLineActive
                              ? {
                                  textShadow:
                                    '0 0 24px rgba(255,255,255,0.28), 0 4px 16px rgba(0,0,0,0.5)',
                                }
                              : undefined
                          }
                        >
                          {isLineActive && line.words && line.words.length > 0 ? (
                            <span className="inline">
                              {line.words.map((word, wIdx) => (
                                <span
                                  key={wIdx}
                                  ref={(el) => {
                                    wordSpanRefs.current[wIdx] = el;
                                  }}
                                  className="lyric-word-fill inline-block whitespace-pre"
                                  style={{
                                    backgroundImage:
                                      'linear-gradient(90deg, rgba(255,255,255,0.98) 0%, rgba(255,255,255,0.34) 10%)',
                                  }}
                                >
                                  {word.text}
                                </span>
                              ))}
                            </span>
                          ) : (
                            <span>{line.text}</span>
                          )}
                        </div>

                        {translation && (
                          <p
                            className={`mt-1.5 text-[16px] leading-relaxed lg:text-[17px] ${
                              isLineActive ? 'text-white/82 font-medium' : 'text-white/60'
                            }`}
                          >
                            {translation}
                          </p>
                        )}
                      </button>

                      {/* Interlude indicator after active line */}
                      {showLyricInterludes && snap.isInterlude && isLineActive && (
                        <div className="pt-1">
                          <InterludeDots
                            progress={snap.interludeProgress}
                            size="lg"
                            playing={status === 'playing'}
                            interludeStartSec={snap.interludeStartSec}
                            interludeEndSec={snap.interludeEndSec}
                            onSeekDot={(t) => {
                              setIsUserScrolling(false);
                              void seek(t);
                            }}
                          />
                        </div>
                      )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          {/* Right-Column Bottom Minimalist Tools Bar: 14px Languages icon + Hover/Wheel Volume */}
          <div className="flex shrink-0 items-center justify-start gap-3 pt-3">
            {hasTranslation && (
              <button
                type="button"
                onClick={toggleShowTranslation}
                title={showTranslation ? '隐藏歌词译文' : '显示歌词译文'}
                aria-label={showTranslation ? '隐藏歌词译文' : '显示歌词译文'}
                aria-pressed={showTranslation}
                className={`flex h-7 w-7 items-center justify-center rounded-lg transition-all duration-150 active:scale-95 ${
                  showTranslation
                    ? 'bg-white/20 text-white shadow-[0_0_8px_rgba(255,255,255,0.18)]'
                    : 'bg-white/[0.08] text-white/65 hover:bg-white/[0.15] hover:text-white'
                }`}
              >
                <Languages className="h-[14px] w-[14px]" />
              </button>
            )}

            {/* Hover / Wheel Expandable Horizontal Volume Pill */}
            <div
              className="relative flex items-center"
              onMouseEnter={openVolumePanel}
              onMouseLeave={() => scheduleCloseVolumePanel(900)}
              onWheel={(e) => {
                e.preventDefault();
                e.stopPropagation();
                const delta = e.deltaY < 0 ? 0.05 : -0.05;
                const base = muted ? 0 : volume;
                const next = Math.max(0, Math.min(1, Math.round((base + delta) * 100) / 100));
                void setVolume(next);
                openVolumePanel();
                scheduleCloseVolumePanel(2000);
              }}
            >
              <button
                type="button"
                onClick={() => {
                  if (!volumeOpen) {
                    openVolumePanel();
                    scheduleCloseVolumePanel(2600);
                  } else {
                    void toggleMute();
                    openVolumePanel();
                  }
                }}
                title={effectiveVol === 0 ? '取消静音' : `音量 ${Math.round(effectiveVol * 100)}%`}
                aria-label={effectiveVol === 0 ? '取消静音' : '静音'}
                className="flex h-7 w-7 items-center justify-center rounded-lg text-white/65 transition-all duration-150 hover:bg-white/[0.1] hover:text-white active:scale-95"
              >
                <span
                  key={effectiveVol === 0 ? 'muted' : effectiveVol < 0.5 ? 'low' : 'high'}
                  className="ft-icon-pop inline-flex"
                >
                  {effectiveVol === 0 ? (
                    <VolumeX className="h-[18px] w-[18px]" />
                  ) : effectiveVol < 0.5 ? (
                    <Volume1 className="h-[18px] w-[18px]" />
                  ) : (
                    <Volume2 className="h-[18px] w-[18px]" />
                  )}
                </span>
              </button>

              <div
                aria-hidden={!volumeOpen}
                className={`ml-2 flex items-center transition-[opacity,transform] duration-200 ease-[cubic-bezier(0.22,1,0.36,1)] ${
                  volumeOpen
                    ? 'pointer-events-auto translate-x-0 opacity-100'
                    : 'pointer-events-none -translate-x-2 opacity-0'
                }`}
              >
                <div
                  className="flex h-7 items-center gap-2 rounded-full bg-black/55 px-2.5 backdrop-blur-xl ring-1 ring-white/12"
                  onPointerDown={() => {
                    volumeDraggingRef.current = true;
                    openVolumePanel();
                  }}
                  onPointerUp={() => {
                    volumeDraggingRef.current = false;
                    scheduleCloseVolumePanel(1400);
                  }}
                >
                  <ScrubBar
                    variant="volume"
                    value={effectiveVol}
                    max={1}
                    ariaLabel="音量"
                    formatTooltip={(v) => `${Math.round(v * 100)}%`}
                    tooltipOnDragOnly
                    onChange={(v) => void setVolume(v)}
                    className="w-20"
                    trackBgClassName="bg-white/20"
                    fillClassName="bg-white/95"
                  />
                  <span className="w-6 text-right font-mono text-[10px] tabular-nums text-white/75">
                    {Math.round(effectiveVol * 100)}
                  </span>
                </div>
              </div>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
