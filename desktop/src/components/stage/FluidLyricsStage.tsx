import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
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

const CLASSIC_LYRIC_SCROLL_MS = 620;
const CLASSIC_LYRIC_LARGE_JUMP_MS = 420;

function classicLyricEase(progress: number): number {
  const t = Math.max(0, Math.min(1, progress));
  return 1 - (1 - t) ** 4;
}

/**
 * Decaying ripple stagger delay aligned with Android `ClassicLyricsMotion.kt`:
 * 0ms on/above active line, +32ms/1.05^k below (capped at 180ms).
 */
function computeStaggerDelayMs(lineIndex: number, activeIndex: number): number {
  if (activeIndex < 0 || lineIndex <= activeIndex) return 0;
  let step = 32;
  let total = 0;
  const diff = Math.min(lineIndex - activeIndex, 8);
  for (let i = 0; i < diff; i++) {
    total += step;
    step /= 1.05;
  }
  return Math.min(180, Math.round(total));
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

/**
 * Isolated playback progress bar + timecodes subcomponent.
 * Runs its own rAF interpolation so 20fps time updates NEVER re-render the lyrics list!
 */
const ClassicPlaybackTimeline = React.memo(function ClassicPlaybackTimeline({
  isActive,
}: {
  isActive: boolean;
}) {
  const track = usePlayerStore((s) => s.track);
  const status = usePlayerStore((s) => s.status);
  const durationSec = usePlayerStore((s) => s.durationSec);
  const seek = usePlayerStore((s) => s.seek);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const [displayPos, setDisplayPos] = useState(() => getInterpolatedPositionSec());
  const [draggingPos, setDraggingPos] = useState<number | null>(null);

  useEffect(() => {
    setDisplayPos(getInterpolatedPositionSec());
    if (!isActive || status !== 'playing') return;

    let rafId: number | null = null;
    let lastUiMs = 0;
    const tick = (now: number) => {
      if (now - lastUiMs >= 50) {
        lastUiMs = now;
        setDisplayPos(getInterpolatedPositionSec());
      }
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);
    return () => {
      if (rafId !== null) cancelAnimationFrame(rafId);
    };
  }, [isActive, status, track?.id, getInterpolatedPositionSec]);

  const effectivePos = draggingPos ?? displayPos;
  const maxDuration = durationSec > 0 ? durationSec : track?.duration ?? 0;

  return (
    <div
      className="flex w-full items-center"
      style={{
        marginTop: 'calc(14 * var(--classic-ctrl-unit))',
        gap: 'clamp(8px, calc(10 * var(--classic-ctrl-unit)), 14px)',
      }}
    >
      <span
        className="shrink-0 tabular-nums font-medium"
        style={{
          color: 'rgba(255, 255, 255, 0.68)',
          fontSize: 'clamp(11.5px, calc(12.5 * var(--classic-ctrl-unit)), 15px)',
          minWidth: '2.6em',
        }}
      >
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
      <span
        className="shrink-0 text-right tabular-nums font-medium"
        style={{
          color: 'rgba(255, 255, 255, 0.68)',
          fontSize: 'clamp(11.5px, calc(12.5 * var(--classic-ctrl-unit)), 15px)',
          minWidth: '2.6em',
        }}
      >
        {formatTime(maxDuration)}
      </span>
    </div>
  );
});

/**
 * Isolated live interlude dots component.
 * Animates its own progress during an active interlude so the parent lyrics list
 * experiences ZERO per-frame React re-renders.
 */
const LiveInterludeDots = React.memo(function LiveInterludeDots({
  isActive,
  playing,
  startSec,
  endSec,
  onSeekDot,
}: {
  isActive: boolean;
  playing: boolean;
  startSec: number;
  endSec: number;
  onSeekDot: (timeSec: number) => void;
}) {
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);
  const offsetMs = usePlayerStore((s) => s.lyrics?.offsetMs ?? 0);

  const computeProgress = useCallback(() => {
    const duration = endSec - startSec;
    if (duration <= 0) return 0;
    const t = getInterpolatedPositionSec() + offsetMs / 1000;
    return Math.max(0, Math.min(1, (t - startSec) / duration));
  }, [endSec, getInterpolatedPositionSec, offsetMs, startSec]);

  const [progress, setProgress] = useState(computeProgress);

  useEffect(() => {
    setProgress(computeProgress());
    if (!isActive || !playing) return;

    let rafId: number | null = null;
    const tick = () => {
      setProgress(computeProgress());
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);
    return () => {
      if (rafId !== null) cancelAnimationFrame(rafId);
    };
  }, [isActive, playing, computeProgress]);

  return (
    <InterludeDots
      progress={progress}
      size="lg"
      playing={playing}
      interludeStartSec={startSec}
      interludeEndSec={endSec}
      onSeekDot={onSeekDot}
    />
  );
});

interface ActiveLineSnapshot {
  lineIndex: number;
  isInterlude: boolean;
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

  // Measure left column bottom vs stage grid bottom so right-column [译文][音量] aligns pixel-exact with transport row
  const stageGridRef = useRef<HTMLDivElement | null>(null);
  const leftColRef = useRef<HTMLDivElement | null>(null);
  const [toolsBottomOffset, setToolsBottomOffset] = useState(0);

  useLayoutEffect(() => {
    const updateAlignment = () => {
      const gridEl = stageGridRef.current;
      const leftEl = leftColRef.current;
      if (!gridEl || !leftEl) return;
      const leftRect = leftEl.getBoundingClientRect();
      if (leftRect.height <= 0) {
        setToolsBottomOffset(0);
        return;
      }
      const gridRect = gridEl.getBoundingClientRect();
      const style = window.getComputedStyle(gridEl);
      const padBottom = parseFloat(style.paddingBottom) || 0;
      const contentBottom = gridRect.bottom - padBottom;
      const offset = Math.max(0, Math.round(contentBottom - leftRect.bottom));
      setToolsBottomOffset(offset);
    };

    updateAlignment();
    const raf = requestAnimationFrame(updateAlignment);
    let ro: ResizeObserver | null = null;
    if (typeof ResizeObserver !== 'undefined') {
      ro = new ResizeObserver(updateAlignment);
      if (stageGridRef.current) ro.observe(stageGridRef.current);
      if (leftColRef.current) ro.observe(leftColRef.current);
    }
    window.addEventListener('resize', updateAlignment, { passive: true });
    return () => {
      cancelAnimationFrame(raf);
      ro?.disconnect();
      window.removeEventListener('resize', updateAlignment);
    };
  }, [track?.id]);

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

  const [starPopNonce, setStarPopNonce] = useState(0);

  // Lyrics scroll & active line state (ONLY updates on discrete line/interlude boundary transitions!)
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
      interludeStartSec: f.interludeStartSec,
      interludeEndSec: f.interludeEndSec,
    });
  }, [track?.id, lyrics, getInterpolatedPositionSec]);

  // 60fps loop: direct-DOM flat-baseline word sweep + discrete line/interlude transition detection ONLY
  useEffect(() => {
    if (!isActive) return;

    let rafId: number | null = null;
    let lastSnapSig = '';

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

    const tick = () => {
      const state = usePlayerStore.getState();
      const posSec = state.getInterpolatedPositionSec();
      const nextFrame = computeLyricsFrame(state.lyrics, posSec);

      // Direct DOM update for active line's word-by-word feathered sweep (zero React re-render, flat baseline)
      if (nextFrame.activeLine?.words && nextFrame.activeLine.words.length > 0) {
        applyWordSweepToDom(
          nextFrame.activeWordIndex,
          nextFrame.wordProgress,
          nextFrame.activeLine.words.length
        );
      }

      // Only commit React state on discrete line index or interlude window change!
      const sig = `${nextFrame.lineIndex}|${nextFrame.isInterlude ? 1 : 0}|${nextFrame.interludeStartSec ?? -1}`;
      if (sig !== lastSnapSig) {
        lastSnapSig = sig;
        setSnap({
          lineIndex: nextFrame.lineIndex,
          isInterlude: nextFrame.isInterlude,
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

  // Smooth quartic deceleration scroll (reads offsetTop ONCE per line transition, zero layout thrash)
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

    // Single layout read before animation starts (aligns active line at 40% height, matching Android/Web sightline)
    const targetTop = Math.max(
      0,
      activeEl.offsetTop - container.clientHeight * 0.4 + activeEl.offsetHeight * 0.5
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

  // Keep active lyric centered on window resize / maximize / restore without jitter
  useEffect(() => {
    const onResize = () => {
      if (isUserScrolling || snap.lineIndex < 0) return;
      const container = scrollContainerRef.current;
      const activeEl = lineRefs.current[snap.lineIndex];
      if (!container || !activeEl) return;
      container.scrollTop = Math.max(
        0,
        activeEl.offsetTop - container.clientHeight * 0.4 + activeEl.offsetHeight * 0.5
      );
    };
    window.addEventListener('resize', onResize, { passive: true });
    return () => window.removeEventListener('resize', onResize);
  }, [isUserScrolling, snap.lineIndex]);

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
    }, 2200);
  }, []);

  const handleInterludeSeek = useCallback(
    (t: number) => {
      setIsUserScrolling(false);
      void seek(t);
    },
    [seek]
  );

  // Compute initial word highlight snapshot synchronously on line activation to prevent 1-frame dark flash
  const initialWordFrame = useMemo(() => {
    if (snap.lineIndex < 0 || !lyrics) return null;
    return computeLyricsFrame(lyrics, getInterpolatedPositionSec());
  }, [snap.lineIndex, lyrics, getInterpolatedPositionSec]);

  const displayTitle = track ? track.displayTitle || track.title : '未在播放';
  const effectiveVol = muted ? 0 : volume;
  const hasTranslation = Boolean(
    lyrics?.translation?.supported &&
      (lyrics.translation.lines?.some((l) => l.trim().length > 0) ||
        lyrics.lines.some((l) => Boolean(l.tlyric?.trim())))
  );

  return (
    <div
      className="relative flex h-full w-full overflow-hidden text-white transition-colors duration-[600ms]"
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

      {/* Web 40/60 Classic Integrated Two-Column Stage (Fluid & 2K/4K Proportional Scaling) */}
      <div
        ref={stageGridRef}
        className="ft-classic-stage relative z-10 grid h-full grid-cols-1 items-center"
      >
        {/* Left Column: Integrated Cover + Metadata + Progress + Transport (aligned strictly to cover width) */}
        <div
          ref={leftColRef}
          className="hidden w-full flex-col items-stretch justify-center md:flex"
        >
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
          <div
            key={track?.id ?? 'classic-idle'}
            className="ft-text-enter w-full min-w-0"
            style={{ marginTop: 'clamp(14px, calc(18 * var(--classic-ctrl-unit)), 26px)' }}
          >
            <div className="flex items-center gap-2">
              <div className="flex min-w-0 flex-1 items-center gap-2">
                <h2
                  className="font-display truncate font-semibold leading-snug tracking-tight text-white/95"
                  style={{ fontSize: 'calc(22 * var(--classic-ctrl-unit))' }}
                >
                  {displayTitle}
                </h2>
                {track && (
                  <span
                    className="shrink-0 rounded bg-white/[0.12] px-1.5 py-0.5 text-[10px] font-medium"
                    style={{ color: 'rgba(255, 255, 255, 0.75)' }}
                  >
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

            <p
              className="mt-0.5 truncate"
              style={{
                color: 'rgba(255, 255, 255, 0.65)',
                fontSize: 'calc(14 * var(--classic-ctrl-unit))',
              }}
            >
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

          {/* Isolated Slim Progress ScrubBar + Timecodes */}
          <ClassicPlaybackTimeline isActive={isActive} />

          {/* Transport Controls (scaled proportionally, aligned horizontally with right-column bottom tools bar) */}
          <div
            className="flex w-full items-center justify-between"
            style={{
              marginTop: 'calc(10 * var(--classic-ctrl-unit))',
              height: 'calc(48 * var(--classic-ctrl-unit))',
            }}
          >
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
              className={`flex items-center justify-center rounded-full transition-colors duration-150 hover:bg-white/[0.1] hover:text-white ${
                playMode !== 'sequence' ? 'text-white' : 'text-white/65'
              }`}
              style={{
                width: 'calc(38 * var(--classic-ctrl-unit))',
                height: 'calc(38 * var(--classic-ctrl-unit))',
              }}
            >
              {playMode === 'loop' ? (
                <Repeat1
                  style={{
                    width: 'calc(20 * var(--classic-ctrl-unit))',
                    height: 'calc(20 * var(--classic-ctrl-unit))',
                  }}
                />
              ) : playMode === 'shuffle' ? (
                <Shuffle
                  style={{
                    width: 'calc(20 * var(--classic-ctrl-unit))',
                    height: 'calc(20 * var(--classic-ctrl-unit))',
                  }}
                />
              ) : (
                <Repeat
                  style={{
                    width: 'calc(20 * var(--classic-ctrl-unit))',
                    height: 'calc(20 * var(--classic-ctrl-unit))',
                  }}
                />
              )}
            </button>

            <div
              className="flex items-center"
              style={{ gap: 'clamp(18px, calc(26 * var(--classic-ctrl-unit)), 40px)' }}
            >
              <button
                type="button"
                onClick={() => void playPrev()}
                disabled={!track}
                aria-label="上一首"
                title="上一首"
                className="flex items-center justify-center rounded-full text-white/80 transition-all duration-150 hover:bg-white/[0.08] hover:text-white active:scale-95 disabled:opacity-35"
                style={{
                  width: 'calc(42 * var(--classic-ctrl-unit))',
                  height: 'calc(42 * var(--classic-ctrl-unit))',
                }}
              >
                <SkipBack
                  className="fill-current"
                  style={{
                    width: 'calc(26 * var(--classic-ctrl-unit))',
                    height: 'calc(26 * var(--classic-ctrl-unit))',
                  }}
                />
              </button>

              <button
                type="button"
                onClick={() => void togglePlayPause()}
                disabled={!track}
                aria-label={
                  status === 'loading' ? '加载中' : status === 'playing' ? '暂停' : '播放'
                }
                title={status === 'playing' ? '暂停' : '播放'}
                className="flex items-center justify-center rounded-full text-white/95 transition-all duration-150 hover:scale-105 hover:bg-white/[0.1] hover:text-white active:scale-95 disabled:opacity-35 disabled:hover:scale-100"
                style={{
                  width: 'calc(50 * var(--classic-ctrl-unit))',
                  height: 'calc(50 * var(--classic-ctrl-unit))',
                }}
              >
                {status === 'loading' ? (
                  <Loader2
                    className="animate-spin"
                    style={{
                      width: 'calc(32 * var(--classic-ctrl-unit))',
                      height: 'calc(32 * var(--classic-ctrl-unit))',
                    }}
                  />
                ) : status === 'playing' ? (
                  <Pause
                    className="fill-current"
                    style={{
                      width: 'calc(32 * var(--classic-ctrl-unit))',
                      height: 'calc(32 * var(--classic-ctrl-unit))',
                    }}
                  />
                ) : (
                  <Play
                    className="translate-x-[1.5px] fill-current"
                    style={{
                      width: 'calc(32 * var(--classic-ctrl-unit))',
                      height: 'calc(32 * var(--classic-ctrl-unit))',
                    }}
                  />
                )}
              </button>

              <button
                type="button"
                onClick={() => void playNext(true)}
                disabled={!track}
                aria-label="下一首"
                title="下一首"
                className="flex items-center justify-center rounded-full text-white/80 transition-all duration-150 hover:bg-white/[0.08] hover:text-white active:scale-95 disabled:opacity-35"
                style={{
                  width: 'calc(42 * var(--classic-ctrl-unit))',
                  height: 'calc(42 * var(--classic-ctrl-unit))',
                }}
              >
                <SkipForward
                  className="fill-current"
                  style={{
                    width: 'calc(26 * var(--classic-ctrl-unit))',
                    height: 'calc(26 * var(--classic-ctrl-unit))',
                  }}
                />
              </button>
            </div>

            <button
              type="button"
              onClick={toggleQueueDrawer}
              title={`播放队列 (${queueLength})`}
              aria-label="打开播放队列"
              aria-expanded={queueDrawerOpen}
              className={`flex items-center justify-center rounded-full transition-all duration-150 active:scale-95 ${
                queueDrawerOpen
                  ? 'bg-white/[0.16] text-white'
                  : 'text-white/65 hover:bg-white/[0.1] hover:text-white'
              }`}
              style={{
                width: 'calc(38 * var(--classic-ctrl-unit))',
                height: 'calc(38 * var(--classic-ctrl-unit))',
              }}
            >
              <ListMusic
                style={{
                  width: 'calc(20 * var(--classic-ctrl-unit))',
                  height: 'calc(20 * var(--classic-ctrl-unit))',
                }}
              />
            </button>
          </div>
        </div>

        {/* Right Column: Pure Lyrics Reading Area + Bottom Tools Bar aligned pixel-exact with Left Transport */}
        <div className="flex h-full min-h-0 w-full flex-col">
          <div
            ref={scrollContainerRef}
            onWheel={handleUserScroll}
            onTouchMove={handleUserScroll}
            className="no-scrollbar relative min-h-0 flex-1 overflow-y-auto pr-4"
            style={{
              contain: 'layout style',
              maskImage:
                'linear-gradient(to bottom, transparent 0%, black 12%, black 84%, transparent 100%)',
              WebkitMaskImage:
                'linear-gradient(to bottom, transparent 0%, black 12%, black 84%, transparent 100%)',
            }}
          >
            {lyricsLoading ? (
              <div
                className="flex h-full items-center text-sm"
                style={{ color: 'rgba(255, 255, 255, 0.55)' }}
              >
                正在加载歌词...
              </div>
            ) : !lyrics || lyrics.status === 'not_needed' ? (
              <div
                className="flex h-full items-center text-xl font-medium"
                style={{ color: 'rgba(255, 255, 255, 0.55)' }}
              >
                {lyrics?.reason === 'instrumental' ? '纯音乐，请欣赏' : '暂无歌词'}
              </div>
            ) : lyrics.status === 'not_found' || lyrics.lines.length === 0 ? (
              <div
                className="flex h-full items-center text-xl font-medium"
                style={{ color: 'rgba(255, 255, 255, 0.55)' }}
              >
                暂无歌词
              </div>
            ) : (
              <div
                className="flex flex-col py-[38vh]"
                style={{ rowGap: 'calc(22 * var(--classic-unit))' }}
              >
                {/* Interlude indicator before first line */}
                {showLyricInterludes &&
                  snap.isInterlude &&
                  snap.lineIndex < 0 &&
                  snap.interludeStartSec != null &&
                  snap.interludeEndSec != null && (
                    <div className="py-2">
                      <LiveInterludeDots
                        isActive={isActive}
                        playing={status === 'playing'}
                        startSec={snap.interludeStartSec}
                        endSec={snap.interludeEndSec}
                        onSeekDot={handleInterludeSeek}
                      />
                    </div>
                  )}

                {lyrics.lines.map((line, index) => {
                  const isLineActive = index === snap.lineIndex;
                  const diff = snap.lineIndex >= 0 ? index - snap.lineIndex : 0;
                  const distance = Math.abs(diff);
                  const isPast = diff < 0;
                  const sign = diff < 0 ? -1 : 1;
                  const translation = showTranslation ? getLineTranslation(lyrics, index) : null;
                  const canSeek = line.time != null && Number.isFinite(line.time);

                  // Android ClassicLyricsMotion 4-tier depth presentation (opacity, scale, verticalOffset)
                  let opacity = 0.72;
                  let scale = 1;
                  let offsetY = 0;

                  if (snap.lineIndex >= 0) {
                    if (isUserScrolling) {
                      opacity = isLineActive ? 1 : 0.5;
                      scale = 1;
                      offsetY = 0;
                    } else if (distance === 0) {
                      opacity = 1;
                      scale = 1;
                      offsetY = 0;
                    } else if (distance === 1) {
                      opacity = isPast ? 0.34 : 0.44;
                      scale = 0.985;
                      offsetY = 2 * sign;
                    } else if (distance === 2) {
                      opacity = isPast ? 0.25 : 0.32;
                      scale = 0.965;
                      offsetY = 5 * sign;
                    } else {
                      opacity = isPast ? 0.18 : 0.22;
                      scale = 0.935;
                      offsetY = 12 * sign;
                    }
                  }

                  const staggerDelayMs = isUserScrolling
                    ? 0
                    : computeStaggerDelayMs(index, snap.lineIndex);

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
                        className={`group block w-full text-left transition-[transform,opacity] duration-[460ms] ease-[cubic-bezier(0.22,1,0.36,1)] will-change-[transform,opacity] ${
                          canSeek ? 'cursor-pointer' : 'cursor-default'
                        }`}
                        style={{
                          opacity,
                          transform: `translate3d(0, ${offsetY}px, 0) scale(${scale})`,
                          transformOrigin: 'left center',
                          transitionDelay: `${staggerDelayMs}ms`,
                        }}
                      >
                        <div
                          className="font-display font-semibold tracking-tight text-white"
                          style={{
                            fontSize: 'calc(29 * var(--classic-unit))',
                            lineHeight: 1.32,
                            textShadow: isLineActive
                              ? '0 0 24px rgba(255,255,255,0.28), 0 4px 16px rgba(0,0,0,0.5)'
                              : undefined,
                          }}
                        >
                          {isLineActive && line.words && line.words.length > 0 ? (
                            <span className="inline">
                              {line.words.map((word, wIdx) => {
                                const initPct =
                                  initialWordFrame && initialWordFrame.lineIndex === index
                                    ? wIdx < initialWordFrame.activeWordIndex
                                      ? 100
                                      : wIdx === initialWordFrame.activeWordIndex
                                        ? Math.round(initialWordFrame.wordProgress * 100)
                                        : 0
                                    : 0;
                                const initFeather = Math.min(100, initPct + 10);
                                return (
                                  <span
                                    key={wIdx}
                                    ref={(el) => {
                                      wordSpanRefs.current[wIdx] = el;
                                    }}
                                    className="lyric-word-fill inline-block whitespace-pre"
                                    style={{
                                      backgroundImage: `linear-gradient(90deg, rgba(255,255,255,0.98) ${initPct}%, rgba(255,255,255,0.34) ${initFeather}%)`,
                                    }}
                                  >
                                    {word.text}
                                  </span>
                                );
                              })}
                            </span>
                          ) : (
                            <span>{line.text}</span>
                          )}
                        </div>

                        {translation && (
                          <p
                            className="font-medium leading-relaxed"
                            style={{
                              marginTop: 'calc(5 * var(--classic-unit))',
                              fontSize: 'calc(17.5 * var(--classic-unit))',
                              color: isLineActive
                                ? 'rgba(255, 255, 255, 0.78)'
                                : 'rgba(255, 255, 255, 0.40)',
                              textShadow: isLineActive
                                ? '0 0 12px rgba(255,255,255,0.18), 0 2px 6px rgba(0,0,0,0.45)'
                                : 'none',
                            }}
                          >
                            {translation}
                          </p>
                        )}
                      </button>

                      {/* Interlude indicator after active line */}
                      {showLyricInterludes &&
                        snap.isInterlude &&
                        isLineActive &&
                        snap.interludeStartSec != null &&
                        snap.interludeEndSec != null && (
                          <div className="pt-1">
                            <LiveInterludeDots
                              isActive={isActive}
                              playing={status === 'playing'}
                              startSec={snap.interludeStartSec}
                              endSec={snap.interludeEndSec}
                              onSeekDot={handleInterludeSeek}
                            />
                          </div>
                        )}
                    </div>
                  );
                })}
              </div>
            )}
          </div>

          {/* Right-Column Bottom Minimalist Tools Bar: matches Left Transport Row height & bottom offset */}
          <div
            className="flex shrink-0 items-center justify-start gap-3"
            style={{
              height: 'calc(48 * var(--classic-ctrl-unit))',
              marginBottom: toolsBottomOffset > 0 ? `${toolsBottomOffset}px` : undefined,
            }}
          >
            {hasTranslation && (
              <button
                type="button"
                onClick={toggleShowTranslation}
                title={showTranslation ? '隐藏歌词译文' : '显示歌词译文'}
                aria-label={showTranslation ? '隐藏歌词译文' : '显示歌词译文'}
                aria-pressed={showTranslation}
                className={`flex h-8 w-8 items-center justify-center rounded-lg transition-all duration-150 active:scale-95 ${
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
                className="flex h-8 w-8 items-center justify-center rounded-lg text-white/65 transition-all duration-150 hover:bg-white/[0.1] hover:text-white active:scale-95"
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
                  className="flex h-7 items-center gap-2 rounded-full bg-black/55 px-2.5 backdrop-blur-xl ring-1 ring-white/[0.12]"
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
                  <span
                    className="w-6 text-right font-mono text-[10px] tabular-nums"
                    style={{ color: 'rgba(255, 255, 255, 0.75)' }}
                  >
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
