import { useLocale, t as translate } from '../../i18n';
import { describeError } from '../../i18n/errorMessages';
import { displayArtistName } from '../../core/unknownValues';
import React, { useCallback, useEffect, useLayoutEffect, useMemo, useRef, useState } from 'react';
import {
  ListMusic,
  Loader2,
  MoreVertical,
  Music,
  Pause,
  Play,
  SkipBack,
  SkipForward,
} from 'lucide-react';
import { PLAY_MODE_LABELS } from '../../core/playbackModes';
import { PlayModeIcon } from '../common/PlayModeIcon';
import {
  buildWordSweepGradient,
  computeLyricsFrame,
  getLineTranslation,
  hasReliableWordSync,
  type InterludeWindow,
} from '../../lib/lyricsEngine';
import { formatTime, resolveMediaUrl } from '../../lib/media';
import { useNavStore } from '../../stores/navStore';
import { selectStageLyrics, subscribePlaybackClock, usePlayerStore } from '../../stores/playerStore';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { CrossfadeCover } from '../common/CrossfadeCover';
import { ScrubBar } from '../common/ScrubBar';
import { AppleFluidCanvas } from './AppleFluidCanvas';
import { InterludeDots } from './InterludeDots';

interface FluidLyricsStageProps {
  isActive: boolean;
  exiting?: boolean;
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
  useLocale();
  const track = usePlayerStore((s) => s.track);
  const status = usePlayerStore((s) => s.status);
  const durationSec = usePlayerStore((s) => s.durationSec);
  const seek = usePlayerStore((s) => s.seek);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const [displayPos, setDisplayPos] = useState(() => getInterpolatedPositionSec());
  const [draggingPos, setDraggingPos] = useState<number | null>(null);
  const pendingSeekRef = useRef<{ value: number; expiresAt: number } | null>(null);

  useEffect(() => {
    const syncOnce = () => {
      const pending = pendingSeekRef.current;
      if (pending && performance.now() < pending.expiresAt) {
        setDisplayPos(pending.value);
        return;
      }
      pendingSeekRef.current = null;
      setDisplayPos(getInterpolatedPositionSec());
    };
    syncOnce();
    const unsubClock = subscribePlaybackClock(syncOnce);
    if (!isActive || status !== 'playing') {
      return () => {
        unsubClock();
      };
    }

    let rafId: number | null = null;
    let lastUiMs = 0;
    const tick = (now: number) => {
      if (now - lastUiMs >= 50) {
        lastUiMs = now;
        syncOnce();
      }
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);
    return () => {
      if (rafId !== null) cancelAnimationFrame(rafId);
      unsubClock();
    };
  }, [isActive, status, track?.id, getInterpolatedPositionSec]);

  useEffect(() => {
    pendingSeekRef.current = null;
  }, [track?.id]);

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
        ariaLabel={translate("播放进度")}
        formatTooltip={formatTime}
        onChange={(v) => setDraggingPos(v)}
        onCommit={(v) => {
          const clamped = Math.max(0, Math.min(maxDuration || 0, v));
          pendingSeekRef.current = { value: clamped, expiresAt: performance.now() + 260 };
          setDisplayPos(clamped);
          setDraggingPos(null);
          void seek(clamped);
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
 * In-place smooth crossfade interlude host aligned with Web `InterludeHost.jsx`
 * and Android `ClassicPlayerLyrics.kt`:
 * - Crossfades the lyric line and 3-dot indicator in place (zero vertical layout shift)
 * - Natural exit keeps all 3 dots bright while softly dissolving back into lyrics
 * - Interrupted exit (user scrolling / seeking) fades swiftly so lyrics appear immediately
 * - No `overflow-hidden` wrapper so the leftmost dot halo and breathing scale never clip.
 */
const StageInterludeHost = React.memo(function StageInterludeHost({
  active,
  stageActive,
  playing,
  interludeWindow,
  isUserScrolling,
  onSeekDot,
  children,
}: {
  active: boolean;
  stageActive: boolean;
  playing: boolean;
  interludeWindow: InterludeWindow | null;
  isUserScrolling: boolean;
  onSeekDot: (timeSec: number) => void;
  children: React.ReactNode;
}) {
  useLocale();
  const [retainedWindow, setRetainedWindow] = useState<InterludeWindow | null>(
    active ? interludeWindow : null
  );
  const clearTimerRef = useRef<number | null>(null);
  const prevActiveRef = useRef(active);
  const lastWindowRef = useRef<InterludeWindow | null>(interludeWindow);
  const exitModeRef = useRef<'none' | 'natural' | 'interrupted'>('none');

  if (active && interludeWindow) {
    lastWindowRef.current = interludeWindow;
    exitModeRef.current = 'none';
  } else if (!active && prevActiveRef.current && lastWindowRef.current) {
    const state = usePlayerStore.getState();
    const stageLyrics = selectStageLyrics(state);
    const effectivePos = state.getInterpolatedPositionSec() + (stageLyrics?.offsetMs ?? 0) / 1000;
    const win = lastWindowRef.current;
    const isNatural =
      !isUserScrolling &&
      playing &&
      effectivePos >= win.endSec - 0.15 &&
      effectivePos <= win.endSec + 1.5;
    exitModeRef.current = isNatural ? 'natural' : 'interrupted';
  }

  useEffect(() => {
    if (clearTimerRef.current !== null) {
      window.clearTimeout(clearTimerRef.current);
      clearTimerRef.current = null;
    }

    if (active && interludeWindow) {
      setRetainedWindow(interludeWindow);
      prevActiveRef.current = true;
      return;
    }

    if (!active && prevActiveRef.current && lastWindowRef.current) {
      prevActiveRef.current = false;
      setRetainedWindow(lastWindowRef.current);
      const durationMs = exitModeRef.current === 'natural' ? 1050 : 220;
      clearTimerRef.current = window.setTimeout(() => {
        setRetainedWindow(null);
        lastWindowRef.current = null;
        exitModeRef.current = 'none';
        clearTimerRef.current = null;
      }, durationMs);
    }

    return () => {
      if (clearTimerRef.current !== null) {
        window.clearTimeout(clearTimerRef.current);
        clearTimerRef.current = null;
      }
    };
  }, [active, interludeWindow]);

  const getCurrentTimeSec = useCallback(() => {
    const state = usePlayerStore.getState();
    const stageLyrics = selectStageLyrics(state);
    return state.getInterpolatedPositionSec() + (stageLyrics?.offsetMs ?? 0) / 1000;
  }, []);

  const displayWindow = active
    ? interludeWindow
    : retainedWindow ?? (prevActiveRef.current ? lastWindowRef.current : null);
  const isNaturalExit = !active && !isUserScrolling && exitModeRef.current === 'natural';
  const animMs = active ? 500 : isNaturalExit ? 1000 : 200;
  const transition = `opacity ${animMs}ms cubic-bezier(0.22, 1, 0.36, 1), transform ${animMs}ms cubic-bezier(0.22, 1, 0.36, 1), filter ${animMs}ms cubic-bezier(0.22, 1, 0.36, 1)`;

  return (
    <div className="relative w-full">
      <div
        className="origin-left"
        style={{
          transition,
          opacity: active ? 0 : 1,
          transform: active ? 'scale(0.97)' : 'scale(1)',
          filter: active ? 'blur(6px)' : 'blur(0px)',
          pointerEvents: active ? 'none' : 'auto',
        }}
      >
        {children}
      </div>

      <div
        aria-hidden={!active}
        className={`absolute inset-0 z-10 flex items-center justify-start origin-left ${
          active ? 'pointer-events-auto' : 'pointer-events-none'
        }`}
        style={{
          transition,
          opacity: active ? 1 : 0,
          transform: active ? 'scale(1)' : 'scale(0.97)',
          filter: active ? 'blur(0px)' : 'blur(6px)',
        }}
      >
        {displayWindow && (
          <InterludeDots
            interludeWindow={displayWindow}
            getCurrentTimeSec={getCurrentTimeSec}
            holdComplete={isNaturalExit}
            active={stageActive && active}
            playing={playing}
            size="lg"
            align="left"
            onSeekDot={active ? onSeekDot : undefined}
          />
        )}
      </div>
    </div>
  );
});

interface ActiveLineSnapshot {
  lineIndex: number;
  isInterlude: boolean;
  interludeWindow: InterludeWindow | null;
}

const BLUR_CACHE_MAX = 32;
const blurBackdropCache = new Map<string, string>();

function getOrCreateBlurredBackdrop(src: string): Promise<string | null> {
  const cached = blurBackdropCache.get(src);
  if (cached) return Promise.resolve(cached);
  return new Promise((resolve) => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    img.onload = () => {
      try {
        const size = 96;
        const canvas = document.createElement('canvas');
        canvas.width = size;
        canvas.height = size;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          resolve(null);
          return;
        }
        ctx.filter = 'blur(10px) saturate(1.35) brightness(0.52)';
        // Overscan draw slightly so blur edges never fade to transparent
        const pad = 16;
        ctx.drawImage(img, -pad, -pad, size + pad * 2, size + pad * 2);
        const dataUrl = canvas.toDataURL('image/webp', 0.72);
        if (blurBackdropCache.size >= BLUR_CACHE_MAX) {
          const oldestKey = blurBackdropCache.keys().next().value;
          if (oldestKey) blurBackdropCache.delete(oldestKey);
        }
        blurBackdropCache.set(src, dataUrl);
        resolve(dataUrl);
      } catch {
        resolve(null);
      }
    };
    img.onerror = () => resolve(null);
    img.src = src;
  });
}

export const FluidLyricsStage = React.memo(function FluidLyricsStage({
  isActive,
  exiting = false,
  moreMenuItems,
  moreMenuOpen,
  onMoreMenuOpenChange,
}: FluidLyricsStageProps) {
  useLocale();
  const track = usePlayerStore((s) => s.track);
  const status = usePlayerStore((s) => s.status);
  const lyrics = usePlayerStore(selectStageLyrics);
  const lyricsLoading = usePlayerStore((s) => s.lyricsLoading);
  const lyricsError = usePlayerStore((s) => s.lyricsError);
  const lyricsTrackId = usePlayerStore((s) =>
    s.lyricsPreview && s.lyricsPreview.trackId === s.track?.id
      ? s.lyricsPreview.trackId
      : s.lyricsTrackId
  );
  const loadLyricsForTrack = usePlayerStore((s) => s.loadLyricsForTrack);
  const showTranslation = usePlayerStore((s) => s.showTranslation);
  const showLyricInterludes = usePlayerStore((s) => s.preferences.showLyricInterludes !== false);
  const palette = usePlayerStore((s) => s.palette);
  const playMode = usePlayerStore((s) => s.playMode);
  const queueLength = usePlayerStore((s) => s.queue.length);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const playNext = usePlayerStore((s) => s.playNext);
  const playPrev = usePlayerStore((s) => s.playPrev);
  const seek = usePlayerStore((s) => s.seek);
  const cyclePlayMode = usePlayerStore((s) => s.cyclePlayMode);
  const setStageOpen = usePlayerStore((s) => s.setStageOpen);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const queueDrawerOpen = useNavStore((s) => s.queueDrawerOpen);
  const toggleQueueDrawer = useNavStore((s) => s.toggleQueueDrawer);
  const openArtist = useNavStore((s) => s.openArtist);

  const [webglFallback, setWebglFallback] = useState(false);

  // Dual-layer pre-blurred cover background fallback (only active if WebGL is unavailable)
  const coverUrl = resolveMediaUrl(track?.coverUrl) ?? null;
  const [bgActive, setBgActive] = useState<{ url: string; preBlurred: boolean } | null>(() => {
    if (!coverUrl) return null;
    const cached = blurBackdropCache.get(coverUrl);
    return cached ? { url: cached, preBlurred: true } : { url: coverUrl, preBlurred: false };
  });
  const bgActiveRef = useRef(bgActive);
  bgActiveRef.current = bgActive;
  const [bgPrev, setBgPrev] = useState<{ url: string; preBlurred: boolean } | null>(null);
  const [bgIncomingReady, setBgIncomingReady] = useState(true);
  const bgClearTimerRef = useRef<number | null>(null);
  const bgLastCoverRef = useRef<string | null>(null);

  useEffect(() => {
    if (!webglFallback) return;
    if (coverUrl === bgLastCoverRef.current) return;
    bgLastCoverRef.current = coverUrl;

    if (bgClearTimerRef.current !== null) {
      window.clearTimeout(bgClearTimerRef.current);
      bgClearTimerRef.current = null;
    }

    if (!coverUrl) {
      setBgPrev(bgActiveRef.current);
      setBgActive(null);
      setBgIncomingReady(true);
      bgClearTimerRef.current = window.setTimeout(() => {
        setBgPrev(null);
        bgClearTimerRef.current = null;
      }, 640);
      return;
    }

    let cancelled = false;
    const cached = blurBackdropCache.get(coverUrl);
    if (cached) {
      setBgPrev(bgActiveRef.current);
      setBgActive({ url: cached, preBlurred: true });
      setBgIncomingReady(false);
      return;
    }

    void getOrCreateBlurredBackdrop(coverUrl).then((dataUrl) => {
      if (cancelled) return;
      setBgPrev(bgActiveRef.current);
      setBgActive(dataUrl ? { url: dataUrl, preBlurred: true } : { url: coverUrl, preBlurred: false });
      setBgIncomingReady(false);
    });

    return () => {
      cancelled = true;
      if (bgClearTimerRef.current !== null) {
        window.clearTimeout(bgClearTimerRef.current);
        bgClearTimerRef.current = null;
      }
    };
  }, [coverUrl, webglFallback]);

  const handleBgLoad = useCallback(() => {
    setBgIncomingReady(true);
    if (bgClearTimerRef.current !== null) {
      window.clearTimeout(bgClearTimerRef.current);
    }
    bgClearTimerRef.current = window.setTimeout(() => {
      setBgPrev(null);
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

  // Lyrics scroll & active line state (ONLY updates on discrete line/interlude boundary transitions!)
  const scrollContainerRef = useRef<HTMLDivElement | null>(null);
  const lineRefs = useRef<Array<HTMLDivElement | null>>([]);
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
      interludeWindow: f.interludeWindow,
    };
  });

  useEffect(() => {
    return () => {
      if (userScrollTimerRef.current !== null) window.clearTimeout(userScrollTimerRef.current);
      if (scrollAnimRef.current !== null) cancelAnimationFrame(scrollAnimRef.current);
    };
  }, []);

  const lastWordPctsRef = useRef<number[]>([]);

  // Reset initial positioning lock when track or lyrics change
  useEffect(() => {
    hasPositionedOnEnterRef.current = false;
    setIsUserScrolling(false);
    wordSpanRefs.current = [];
    lastWordPctsRef.current = [];
    const f = computeLyricsFrame(lyrics, getInterpolatedPositionSec());
    setSnap({
      lineIndex: f.lineIndex,
      isInterlude: f.isInterlude,
      interludeWindow: f.interludeWindow,
    });
  }, [track?.id, lyrics, getInterpolatedPositionSec]);

  // Reset word sweep diff cache whenever active line changes
  useEffect(() => {
    lastWordPctsRef.current = [];
  }, [snap.lineIndex]);

  // 60fps loop: direct-DOM flat-baseline word sweep + discrete line/interlude transition detection ONLY
  useEffect(() => {
    if (!isActive) return;

    let rafId: number | null = null;
    let lastSnapSig = '';

    const applyWordSweepToDom = (activeWordIndex: number, wordProgress: number, wordCount: number) => {
      const cache = lastWordPctsRef.current;
      for (let w = 0; w < wordCount; w++) {
        const el = wordSpanRefs.current[w];
        if (!el) continue;
        const pct =
          w < activeWordIndex
            ? 100
            : w === activeWordIndex
              ? Math.round(wordProgress * 100)
              : 0;
        if (cache[w] === pct) continue;
        cache[w] = pct;
        el.style.backgroundImage = buildWordSweepGradient(pct, 0.34, 10);
      }
    };

    const tick = () => {
      const state = usePlayerStore.getState();
      const stageLyrics = selectStageLyrics(state);
      const posSec = state.getInterpolatedPositionSec();
      const nextFrame = computeLyricsFrame(stageLyrics, posSec);

      // Direct DOM update for active line's word-by-word feathered sweep (zero React re-render, flat baseline)
      if (nextFrame.words && nextFrame.words.length > 0) {
        applyWordSweepToDom(
          nextFrame.activeWordIndex,
          nextFrame.wordProgress,
          nextFrame.words.length
        );
      }

      // Only commit React state on discrete line index or interlude window change!
      const sig = `${nextFrame.lineIndex}|${nextFrame.isInterlude ? 1 : 0}|${nextFrame.interludeStartSec ?? -1}|${nextFrame.interludeEndSec ?? -1}`;
      if (sig !== lastSnapSig) {
        lastSnapSig = sig;
        setSnap({
          lineIndex: nextFrame.lineIndex,
          isInterlude: nextFrame.isInterlude,
          interludeWindow: nextFrame.interludeWindow,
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

    const scrollTargetIndex =
      snap.lineIndex >= 0
        ? snap.lineIndex
        : snap.isInterlude && lyrics.lines.length > 0
          ? 0
          : -1;

    if (scrollTargetIndex < 0) {
      if (!hasPositionedOnEnterRef.current) {
        container.scrollTop = 0;
        hasPositionedOnEnterRef.current = true;
      }
      return;
    }

    const activeEl = lineRefs.current[scrollTargetIndex];
    if (!activeEl) return;

    // Single layout read before animation starts (aligns active line at 43% height, balanced with left cover).
    // Compute relative to `container` via bounding rects so intermediate `position: relative` wrappers
    // (such as `StageInterludeHost`) can never reset `offsetTop` to 0.
    const containerRect = container.getBoundingClientRect();
    const activeRect = activeEl.getBoundingClientRect();
    const activeTopInScroll = activeRect.top - containerRect.top + container.scrollTop;
    const targetTop = Math.max(
      0,
      activeTopInScroll - container.clientHeight * 0.43 + activeRect.height * 0.5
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
  }, [snap.lineIndex, snap.isInterlude, lyrics, showTranslation, isUserScrolling]);

  // Keep active lyric centered on window resize / maximize / restore without jitter
  useEffect(() => {
    const onResize = () => {
      const targetIdx = snap.lineIndex >= 0 ? snap.lineIndex : snap.isInterlude ? 0 : -1;
      if (isUserScrolling || targetIdx < 0) return;
      const container = scrollContainerRef.current;
      const activeEl = lineRefs.current[targetIdx];
      if (!container || !activeEl) return;
      const containerRect = container.getBoundingClientRect();
      const activeRect = activeEl.getBoundingClientRect();
      const activeTopInScroll = activeRect.top - containerRect.top + container.scrollTop;
      container.scrollTop = Math.max(
        0,
        activeTopInScroll - container.clientHeight * 0.43 + activeRect.height * 0.5
      );
    };
    window.addEventListener('resize', onResize, { passive: true });
    return () => window.removeEventListener('resize', onResize);
  }, [isUserScrolling, snap.lineIndex, snap.isInterlude]);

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

  const displayTitle = track ? track.displayTitle || track.title : translate("未在播放");

  return (
    <div
      className="relative flex h-full w-full overflow-hidden text-white transition-colors duration-[600ms]"
      style={{ backgroundColor: ambientBaseColor.deep }}
    >
      {/* WebGL Apple Music fluid background (with static pre-blurred fallback) */}
      {!webglFallback ? (
        <AppleFluidCanvas
          coverUrl={coverUrl}
          palette={palette}
          isPlaying={status === 'playing'}
          isBuffering={status === 'loading'}
          suspended={!isActive || exiting}
          onWebGLUnavailable={() => setWebglFallback(true)}
        />
      ) : (
        <div className="pointer-events-none absolute inset-0 overflow-hidden" aria-hidden="true">
          {bgPrev && (
            <img
              src={bgPrev.url}
              alt=""
              className={`absolute inset-0 h-full w-full scale-115 object-cover ${
                bgPrev.preBlurred ? '' : 'blur-[36px] saturate-[1.35] brightness-[0.5]'
              }`}
            />
          )}
          {bgActive && (
            <img
              key={bgActive.url}
              src={bgActive.url}
              alt=""
              onLoad={handleBgLoad}
              onError={handleBgLoad}
              className={`absolute inset-0 h-full w-full scale-115 object-cover transition-opacity duration-[600ms] ease-out ${
                bgActive.preBlurred ? '' : 'blur-[36px] saturate-[1.35] brightness-[0.5]'
              } ${bgIncomingReady ? 'opacity-100' : 'opacity-0'}`}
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
      )}

      {/* Web 40/60 Classic Integrated Two-Column Stage (Fluid & 2K/4K Proportional Scaling) */}
      <div className="ft-classic-stage relative z-10 grid h-full grid-cols-1 items-center">
        {/* Left Column: Integrated Cover + Metadata + Progress + Transport */}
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

          {/* Metadata Row (Title + ⋮ Single-Outlet Menu) */}
          <div
            key={track?.id ?? 'classic-idle'}
            className="ft-text-enter w-full min-w-0"
            style={{ marginTop: 'clamp(14px, calc(18 * var(--classic-ctrl-unit)), 26px)' }}
          >
            <div className="flex items-center justify-between gap-2">
              <h2
                className="font-display min-w-0 flex-1 truncate font-semibold leading-snug tracking-tight text-white/95"
                style={{ fontSize: 'calc(22 * var(--classic-ctrl-unit))' }}
              >
                {displayTitle}
              </h2>

              <div className="flex shrink-0 items-center">
                <CascadeMenu
                  items={moreMenuItems}
                  ariaLabel={translate("更多播放器操作")}
                  align="right"
                  open={moreMenuOpen}
                  onOpenChange={onMoreMenuOpenChange}
                  trigger={
                    <MoreVertical
                      className="ft-classic-stroke-icon"
                      style={{
                        width: 'calc(22 * var(--classic-ctrl-unit))',
                        height: 'calc(22 * var(--classic-ctrl-unit))',
                      }}
                    />
                  }
                  triggerClassName="flex h-9 w-9 items-center justify-center rounded-full text-white/80 transition-colors duration-150 hover:bg-white/[0.1] hover:text-white"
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
                  {displayArtistName(track.artist, translate("未知歌手"))}
                </button>
              ) : (
                <span>{displayArtistName(track?.artist, translate("未知歌手"))}</span>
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
              title={translate(PLAY_MODE_LABELS[playMode])}
              aria-label={translate("切换播放模式")}
              className={`flex items-center justify-center rounded-full transition-colors duration-150 hover:bg-white/[0.1] hover:text-white ${
                playMode !== 'sequence' ? 'text-white' : 'text-white/75'
              }`}
              style={{
                width: 'calc(40 * var(--classic-ctrl-unit))',
                height: 'calc(40 * var(--classic-ctrl-unit))',
              }}
            >
              <PlayModeIcon
                mode={playMode}
                className="ft-classic-stroke-icon"
                style={{
                  width: 'calc(23 * var(--classic-ctrl-unit))',
                  height: 'calc(23 * var(--classic-ctrl-unit))',
                }}
              />
            </button>

            <div
              className="flex items-center"
              style={{ gap: 'clamp(18px, calc(26 * var(--classic-ctrl-unit)), 40px)' }}
            >
              <button
                type="button"
                onClick={() => void playPrev()}
                disabled={!track}
                aria-label={translate("上一首")}
                title={translate("上一首")}
                className="flex items-center justify-center rounded-full text-white/90 transition-all duration-150 hover:bg-white/[0.08] hover:text-white active:scale-95 disabled:opacity-35"
                style={{
                  width: 'calc(44 * var(--classic-ctrl-unit))',
                  height: 'calc(44 * var(--classic-ctrl-unit))',
                }}
              >
                <SkipBack
                  className="fill-current"
                  style={{
                    width: 'calc(28 * var(--classic-ctrl-unit))',
                    height: 'calc(28 * var(--classic-ctrl-unit))',
                  }}
                />
              </button>

              <button
                type="button"
                onClick={() => void togglePlayPause()}
                disabled={!track}
                aria-label={
                  status === 'loading' ? translate("加载中") : status === 'playing' ? translate("暂停") : translate("播放")
                }
                title={status === 'playing' ? translate("暂停") : translate("播放")}
                className="flex items-center justify-center rounded-full text-white/95 transition-all duration-150 hover:scale-105 hover:bg-white/[0.1] hover:text-white active:scale-95 disabled:opacity-35 disabled:hover:scale-100"
                style={{
                  width: 'calc(54 * var(--classic-ctrl-unit))',
                  height: 'calc(54 * var(--classic-ctrl-unit))',
                }}
              >
                {status === 'loading' ? (
                  <Loader2
                    className="animate-spin"
                    style={{
                      width: 'calc(36 * var(--classic-ctrl-unit))',
                      height: 'calc(36 * var(--classic-ctrl-unit))',
                    }}
                  />
                ) : status === 'playing' ? (
                  <Pause
                    className="fill-current"
                    style={{
                      width: 'calc(36 * var(--classic-ctrl-unit))',
                      height: 'calc(36 * var(--classic-ctrl-unit))',
                    }}
                  />
                ) : (
                  <Play
                    className="translate-x-[1.5px] fill-current"
                    style={{
                      width: 'calc(36 * var(--classic-ctrl-unit))',
                      height: 'calc(36 * var(--classic-ctrl-unit))',
                    }}
                  />
                )}
              </button>

              <button
                type="button"
                onClick={() => void playNext(true)}
                disabled={!track}
                aria-label={translate("下一首")}
                title={translate("下一首")}
                className="flex items-center justify-center rounded-full text-white/90 transition-all duration-150 hover:bg-white/[0.08] hover:text-white active:scale-95 disabled:opacity-35"
                style={{
                  width: 'calc(44 * var(--classic-ctrl-unit))',
                  height: 'calc(44 * var(--classic-ctrl-unit))',
                }}
              >
                <SkipForward
                  className="fill-current"
                  style={{
                    width: 'calc(28 * var(--classic-ctrl-unit))',
                    height: 'calc(28 * var(--classic-ctrl-unit))',
                  }}
                />
              </button>
            </div>

            <button
              type="button"
              onClick={toggleQueueDrawer}
              title={translate("播放队列 ({p0})", { p0: (queueLength) })}
              aria-label={translate("打开播放队列")}
              aria-expanded={queueDrawerOpen}
              className={`flex items-center justify-center rounded-full transition-all duration-150 active:scale-95 ${
                queueDrawerOpen
                  ? 'bg-white/[0.16] text-white'
                  : 'text-white/75 hover:bg-white/[0.1] hover:text-white'
              }`}
              style={{
                width: 'calc(40 * var(--classic-ctrl-unit))',
                height: 'calc(40 * var(--classic-ctrl-unit))',
              }}
            >
              <ListMusic
                className="ft-classic-stroke-icon"
                style={{
                  width: 'calc(23 * var(--classic-ctrl-unit))',
                  height: 'calc(23 * var(--classic-ctrl-unit))',
                }}
              />
            </button>
          </div>
        </div>

        {/* Right Column: Full-Height Lyrics Reading Area + Floating Idle-Fading Tools Bar */}
        <div className="relative flex h-full min-h-0 w-full flex-col">
          <div
            ref={scrollContainerRef}
            onWheel={handleUserScroll}
            onTouchMove={handleUserScroll}
            className="no-scrollbar relative min-h-0 flex-1 overflow-y-auto pl-4 pr-3"
            style={{
              contain: 'layout style',
              maskImage:
                'linear-gradient(to bottom, transparent 0%, black 10%, black 86%, transparent 100%)',
              WebkitMaskImage:
                'linear-gradient(to bottom, transparent 0%, black 10%, black 86%, transparent 100%)',
            }}
          >
            {lyricsLoading ? (
              <div
                className="flex h-full items-center text-sm"
                style={{ color: 'rgba(255, 255, 255, 0.55)' }}
              >
                
                {translate("正在加载歌词...")}
              </div>
            ) : lyricsError ? (
              <div className="flex h-full flex-col items-start justify-center gap-3">
                <div
                  className="text-xl font-medium"
                  style={{ color: 'rgba(255, 255, 255, 0.62)' }}
                >
                  
                  {translate("歌词加载失败")}
                </div>
                <p className="text-sm" style={{ color: 'rgba(255, 255, 255, 0.45)' }}>
                  {describeError(lyricsError, "歌词加载失败")}
                </p>
                <button
                  type="button"
                  onClick={() => {
                    if (lyricsTrackId) void loadLyricsForTrack(lyricsTrackId, true);
                  }}
                  className="rounded-full border border-white/25 px-4 py-1.5 text-sm text-white/85 transition-colors hover:bg-white/10"
                >
                  
                  {translate("重试")}
                </button>
              </div>
            ) : !lyrics || lyrics.status === 'not_needed' ? (
              <div
                className="flex h-full items-center text-xl font-medium"
                style={{ color: 'rgba(255, 255, 255, 0.55)' }}
              >
                {lyrics?.reason === 'instrumental' ? translate("纯音乐，请欣赏") : translate("暂无歌词")}
              </div>
            ) : lyrics.status === 'not_found' || lyrics.lines.length === 0 ? (
              <div
                className="flex h-full items-center text-xl font-medium"
                style={{ color: 'rgba(255, 255, 255, 0.55)' }}
              >
                
                {translate("暂无歌词")}
              </div>
            ) : (
              <div
                className="flex flex-col py-[38vh]"
                style={{ rowGap: 'calc(22 * var(--classic-unit))' }}
              >
                {(() => {
                  const isIntroInterlude =
                    showLyricInterludes &&
                    !isUserScrolling &&
                    snap.lineIndex < 0 &&
                    snap.isInterlude &&
                    snap.interludeWindow !== null;
                  const focusIndex =
                    snap.lineIndex >= 0 ? snap.lineIndex : isIntroInterlude ? 0 : -1;

                  return lyrics.lines.map((line, index) => {
                    const isIntroHost = index === 0 && isIntroInterlude;
                    const isLineActive = index === snap.lineIndex;
                    const isInterludeHostLine =
                      showLyricInterludes &&
                      !isUserScrolling &&
                      snap.isInterlude &&
                      snap.interludeWindow !== null &&
                      (isLineActive || isIntroHost);
                    const diff = focusIndex >= 0 ? index - focusIndex : 0;
                  const distance = Math.abs(diff);
                  const isPast = diff < 0;
                  const sign = diff < 0 ? -1 : 1;
                  const translation = showTranslation ? getLineTranslation(lyrics, index) : null;
                  const canSeek = line.time != null && Number.isFinite(line.time);
                  const wordSynced =
                    isLineActive && hasReliableWordSync(lyrics.syncMode, line);

                  // Android ClassicLyricsMotion 4-tier depth presentation (opacity, scale, verticalOffset)
                  let opacity = 0.72;
                  let scale = 1;
                  let offsetY = 0;

                  if (focusIndex >= 0) {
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
                    : computeStaggerDelayMs(index, focusIndex);

                  const lineButton = (
                    <button
                      type="button"
                      disabled={!canSeek}
                      onClick={() => {
                        if (line.time != null) {
                          setIsUserScrolling(false);
                          void seek(line.time);
                        }
                      }}
                      className={`group block w-full text-left transition-[transform,opacity] duration-[460ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
                        distance <= 3 ? 'will-change-[transform,opacity]' : ''
                      } ${canSeek ? 'cursor-pointer' : 'cursor-default'}`}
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
                        {wordSynced && line.words ? (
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
                              return (
                                <span
                                  key={wIdx}
                                  ref={(el) => {
                                    wordSpanRefs.current[wIdx] = el;
                                  }}
                                  className="lyric-word-fill inline-block whitespace-pre"
                                  style={{
                                    backgroundImage: buildWordSweepGradient(initPct, 0.34, 10),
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
                  );

                  const isInterludeCandidate = isLineActive || index === 0;
                  return (
                    <div
                      key={index}
                      ref={(el) => {
                        lineRefs.current[index] = el;
                      }}
                    >
                      {isInterludeCandidate ? (
                        <StageInterludeHost
                          active={isInterludeHostLine}
                          stageActive={isActive}
                          playing={status === 'playing'}
                          interludeWindow={isInterludeHostLine ? snap.interludeWindow : null}
                          isUserScrolling={isUserScrolling}
                          onSeekDot={handleInterludeSeek}
                        >
                          {lineButton}
                        </StageInterludeHost>
                      ) : (
                        lineButton
                      )}
                    </div>
                  );
                });
                })()}
              </div>
            )}
          </div>
        </div>
      </div>
    </div>
  );
});
