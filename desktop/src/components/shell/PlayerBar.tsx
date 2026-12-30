import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import { createPortal } from 'react-dom';
import {
  ListMusic,
  Loader2,
  Maximize2,
  MoreVertical,
  Music,
  Pause,
  Play,
  Repeat,
  Repeat1,
  Shuffle,
  SkipBack,
  SkipForward,
  SlidersHorizontal,
  Subtitles,
  X,
} from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
import { apiGetLyricsWorkspace, apiRescrapeLyrics } from '../../lib/ipc';
import { computeLyricsFrame, getLineTranslation } from '../../lib/lyricsEngine';
import { formatTime, resolveMediaUrl } from '../../lib/media';
import { buildPlayerStageMenuItems } from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { subscribePlaybackClock, usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { CascadeMenu } from '../common/CascadeMenu';
import { CrossfadeCover } from '../common/CrossfadeCover';
import { ScrubBar } from '../common/ScrubBar';
import { VolumePopover } from '../common/VolumePopover';
import { AudioSettingsPopover } from './AudioSettingsPopover';

function usePlayerBarProgress(active: boolean) {
  const status = usePlayerStore((s) => s.status);
  const trackId = usePlayerStore((s) => s.track?.id ?? null);
  const stageOpen = usePlayerStore((s) => s.stageOpen);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const [displayPos, setDisplayPos] = useState(() => getInterpolatedPositionSec());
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

    if (!active || stageOpen || status !== 'playing') {
      return () => {
        unsubClock();
      };
    }

    let rafId = 0;
    let alive = true;
    const tick = () => {
      if (!alive) return;
      if (!document.hidden) {
        syncOnce();
      }
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);

    return () => {
      alive = false;
      cancelAnimationFrame(rafId);
      unsubClock();
    };
  }, [active, stageOpen, status, trackId, getInterpolatedPositionSec]);

  useEffect(() => {
    pendingSeekRef.current = null;
  }, [trackId]);

  return { displayPos, setDisplayPos, pendingSeekRef };
}

const PlayerBarEdgeScrub = React.memo(function PlayerBarEdgeScrub({
  disabled,
  maxDuration,
}: {
  disabled: boolean;
  maxDuration: number;
}) {
  const seek = usePlayerStore((s) => s.seek);
  const [draggingPos, setDraggingPos] = useState<number | null>(null);
  const { displayPos, setDisplayPos, pendingSeekRef } = usePlayerBarProgress(true);
  const effectivePos = draggingPos ?? displayPos;

  const handleCommitSeek = (v: number) => {
    const clamped = Math.max(0, Math.min(maxDuration || 0, v));
    pendingSeekRef.current = { value: clamped, expiresAt: performance.now() + 260 };
    setDisplayPos(clamped);
    setDraggingPos(null);
    void seek(clamped);
  };

  return (
    <div
      data-no-stage-open
      onClick={(e) => e.stopPropagation()}
      className="absolute inset-x-0 -top-[5px] z-20 cursor-default"
    >
      <ScrubBar
        variant="edge"
        value={effectivePos}
        max={maxDuration || 100}
        disabled={disabled}
        ariaLabel="播放进度"
        formatTooltip={formatTime}
        onChange={(v) => setDraggingPos(v)}
        onCommit={handleCommitSeek}
        className="w-full"
      />
    </div>
  );
});

const PlayerBarTimeText = React.memo(function PlayerBarTimeText({
  maxDuration,
  syncedSourceLabel,
}: {
  maxDuration: number;
  syncedSourceLabel: string | null;
}) {
  const status = usePlayerStore((s) => s.status);
  const trackId = usePlayerStore((s) => s.track?.id ?? null);
  const stageOpen = usePlayerStore((s) => s.stageOpen);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);
  const [wholeSec, setWholeSec] = useState(() => Math.floor(getInterpolatedPositionSec()));

  useEffect(() => {
    const syncOnce = () => {
      const next = Math.floor(getInterpolatedPositionSec());
      setWholeSec((prev) => (prev === next ? prev : next));
    };
    syncOnce();
    const unsubClock = subscribePlaybackClock(syncOnce);

    if (stageOpen || status !== 'playing') {
      return () => {
        unsubClock();
      };
    }

    const timer = window.setInterval(() => {
      if (!document.hidden) syncOnce();
    }, 250);

    return () => {
      window.clearInterval(timer);
      unsubClock();
    };
  }, [stageOpen, status, trackId, getInterpolatedPositionSec]);

  return (
    <span
      className="shrink-0 tabular-nums text-ft-meta text-ft-muted"
      title={syncedSourceLabel ? `来自你的 ${syncedSourceLabel} 队列` : undefined}
    >
      {formatTime(wholeSec)} / {formatTime(maxDuration)}
    </span>
  );
});

const BAR_ROW_SINGLE_H = 20;
const BAR_ROW_BILINGUAL_H = 40;
const BAR_WINDOW_BEFORE = 6;
const BAR_WINDOW_AFTER = 8;

function buildThemeWordSweepGradient(pct: number): string {
  const filled = 'var(--ft-text-primary)';
  const dim = 'color-mix(in srgb, var(--ft-text-primary) 36%, transparent)';
  if (pct <= 0) return `linear-gradient(90deg, ${dim} 0%, ${dim} 100%)`;
  if (pct >= 100) return `linear-gradient(90deg, ${filled} 0%, ${filled} 100%)`;
  const end = Math.min(100, pct + 12);
  return `linear-gradient(90deg, ${filled} 0%, ${filled} ${pct.toFixed(1)}%, ${dim} ${end.toFixed(1)}%, ${dim} 100%)`;
}

const PlayerBarLyricPreview = React.memo(function PlayerBarLyricPreview({
  displayTitle,
  artistText,
  syncedSourceLabel,
  hasTrack,
  trackId,
  hoveringMeta,
}: {
  displayTitle: string;
  artistText: string;
  syncedSourceLabel: string | null;
  hasTrack: boolean;
  trackId: string | null;
  hoveringMeta: boolean;
}) {
  const lyrics = usePlayerStore((s) => s.lyrics);
  const showTranslation = usePlayerStore((s) => s.showTranslation);
  const status = usePlayerStore((s) => s.status);
  const stageOpen = usePlayerStore((s) => s.stageOpen);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const hasSyncedLyrics = Boolean(
    lyrics &&
      lyrics.status === 'ready' &&
      lyrics.lines.length > 0 &&
      lyrics.syncMode !== 'none'
  );

  const [activeIndex, setActiveIndex] = useState<number>(() =>
    hasSyncedLyrics ? computeLyricsFrame(lyrics, getInterpolatedPositionSec()).lineIndex : -1
  );
  const activeIndexRef = useRef(activeIndex);
  activeIndexRef.current = activeIndex;

  const activeLineWordsRef = useRef<HTMLSpanElement | null>(null);
  const lastWordPctsRef = useRef<number[]>([]);

  useEffect(() => {
    lastWordPctsRef.current = [];
  }, [trackId, activeIndex]);

  useEffect(() => {
    activeIndexRef.current = -1;
    setActiveIndex(-1);
  }, [trackId, hasSyncedLyrics]);

  const layout = useMemo(() => {
    if (!hasSyncedLyrics || !lyrics) {
      return { offsets: [] as number[], translations: [] as Array<string | null>, lastHasTranslation: false };
    }
    const offsets: number[] = [];
    const translations: Array<string | null> = [];
    let acc = 0;
    for (let i = 0; i < lyrics.lines.length; i += 1) {
      offsets.push(acc);
      const tr = showTranslation ? getLineTranslation(lyrics, i) : null;
      translations.push(tr);
      acc += tr ? BAR_ROW_BILINGUAL_H : BAR_ROW_SINGLE_H;
    }
    const lastHasTranslation = translations.length > 0 && Boolean(translations[translations.length - 1]);
    return { offsets, translations, lastHasTranslation };
  }, [hasSyncedLyrics, lyrics, showTranslation]);

  useEffect(() => {
    if (!hasTrack || !hasSyncedLyrics || !lyrics || stageOpen || syncedSourceLabel) {
      return;
    }

    let rafId: number | null = null;
    let cancelled = false;

    const tick = () => {
      if (cancelled) return;
      if (!document.hidden) {
        const pos = getInterpolatedPositionSec();
        const frame = computeLyricsFrame(lyrics, pos);

        if (frame.lineIndex !== activeIndexRef.current) {
          activeIndexRef.current = frame.lineIndex;
          setActiveIndex(frame.lineIndex);
        } else if (frame.lineIndex >= 0) {
          const line = lyrics.lines[frame.lineIndex];
          const words = line?.words;
          const container = activeLineWordsRef.current;
          if (words && words.length > 0 && container) {
            for (let wIdx = 0; wIdx < words.length; wIdx += 1) {
              const el = container.children[wIdx] as HTMLElement | undefined;
              if (!el) continue;
              const pct =
                wIdx < frame.activeWordIndex
                  ? 100
                  : wIdx === frame.activeWordIndex
                    ? Math.round(frame.wordProgress * 100)
                    : 0;
              if (lastWordPctsRef.current[wIdx] !== pct) {
                lastWordPctsRef.current[wIdx] = pct;
                el.style.backgroundImage = buildThemeWordSweepGradient(pct);
              }
            }
          }
        }
      }

      if (status === 'playing') {
        rafId = requestAnimationFrame(tick);
      }
    };

    tick();
    const unsubClock = subscribePlaybackClock(() => {
      if (status !== 'playing') {
        tick();
      }
    });

    return () => {
      cancelled = true;
      unsubClock();
      if (rafId !== null) cancelAnimationFrame(rafId);
    };
  }, [hasTrack, hasSyncedLyrics, lyrics, stageOpen, syncedSourceLabel, status, trackId, getInterpolatedPositionSec]);

  const showLyrics =
    hasTrack &&
    !syncedSourceLabel &&
    !hoveringMeta &&
    status === 'playing' &&
    hasSyncedLyrics &&
    activeIndex >= 0 &&
    Boolean(lyrics?.lines[activeIndex]);

  if (!showLyrics || !lyrics) {
    return (
      <div className="min-w-0 flex-1">
        <div
          key={trackId ?? 'idle-title'}
          className="ft-text-enter truncate text-ft-body font-medium text-ft-primary"
        >
          {displayTitle}
        </div>
        <div
          key={`${trackId ?? 'idle-artist'}:${syncedSourceLabel ?? ''}`}
          className="ft-text-enter mt-0.5 truncate text-ft-nav text-ft-secondary"
        >
          {hasTrack ? (
            syncedSourceLabel ? (
              <span
                className="truncate text-ft-secondary"
                title={`${artistText} · 来自你的 ${syncedSourceLabel} 队列`}
              >
                来自你的 {syncedSourceLabel} 队列
              </span>
            ) : (
              artistText
            )
          ) : (
            '从曲库选择一首开始播放'
          )}
        </div>
      </div>
    );
  }

  const lines = lyrics.lines;
  const windowStart = Math.max(0, activeIndex - BAR_WINDOW_BEFORE);
  const windowEnd = Math.min(lines.length - 1, activeIndex + BAR_WINDOW_AFTER);
  const spacerHeight = layout.offsets[windowStart] ?? 0;
  const translateY = layout.offsets[activeIndex] ?? 0;
  const fallbackMeta = [displayTitle, artistText].filter(Boolean).join(' · ');
  const initialFrame = computeLyricsFrame(lyrics, getInterpolatedPositionSec());

  const rows: React.ReactNode[] = [];
  for (let i = windowStart; i <= windowEnd; i += 1) {
    const line = lines[i];
    const isActive = i === activeIndex;
    const primaryText = line.text || '';
    const tr = layout.translations[i];
    const hasWords = isActive && Array.isArray(line.words) && line.words.length > 0;

    const primaryContent = hasWords ? (
      <span ref={activeLineWordsRef}>
        {line.words!.map((w, wIdx) => {
          const initPct =
            initialFrame.lineIndex === i
              ? wIdx < initialFrame.activeWordIndex
                ? 100
                : wIdx === initialFrame.activeWordIndex
                  ? Math.round(initialFrame.wordProgress * 100)
                  : 0
              : 0;
          return (
            <span
              key={wIdx}
              className="lyric-word-fill"
              style={{ backgroundImage: buildThemeWordSweepGradient(initPct) }}
            >
              {w.text}
            </span>
          );
        })}
      </span>
    ) : (
      primaryText
    );

    if (tr) {
      rows.push(
        <div key={i} className="flex h-[40px] flex-col justify-center overflow-hidden">
          <div
            className={`h-[20px] truncate text-ft-body font-medium leading-[20px] transition-opacity duration-200 ${
              isActive ? 'text-ft-primary opacity-100' : 'text-ft-muted opacity-70'
            }`}
          >
            {primaryContent}
          </div>
          <div
            className={`h-[20px] truncate text-ft-meta leading-[20px] transition-opacity duration-200 ${
              isActive ? 'text-ft-secondary opacity-90' : 'text-ft-muted opacity-60'
            }`}
          >
            {tr}
          </div>
        </div>
      );
    } else {
      rows.push(
        <div
          key={i}
          className={`h-[20px] truncate text-ft-body font-medium leading-[20px] transition-opacity duration-200 ${
            isActive ? 'text-ft-primary opacity-100' : 'text-ft-muted opacity-70'
          }`}
        >
          {primaryContent}
        </div>
      );
    }
  }

  if (windowEnd === lines.length - 1 && !layout.lastHasTranslation && fallbackMeta) {
    rows.push(
      <div
        key="trailing-meta"
        className="h-[20px] truncate text-ft-meta leading-[20px] text-ft-muted opacity-75"
      >
        {fallbackMeta}
      </div>
    );
  }

  return (
    <div className="relative h-[40px] min-w-0 flex-1 overflow-hidden">
      <div
        key={trackId ?? 'none'}
        className="flex w-full flex-col transition-transform duration-300 ease-[cubic-bezier(0.22,1,0.36,1)] will-change-transform"
        style={{ transform: `translate3d(0, -${translateY}px, 0)` }}
      >
        {windowStart > 0 && spacerHeight > 0 && (
          <div aria-hidden="true" style={{ height: spacerHeight }} />
        )}
        {rows}
      </div>
    </div>
  );
});

export const PlayerBar = React.memo(function PlayerBar() {
  const track = usePlayerStore((s) => s.track);
  const status = usePlayerStore((s) => s.status);
  const durationSec = usePlayerStore((s) => s.durationSec);
  const volume = usePlayerStore((s) => s.volume);
  const muted = usePlayerStore((s) => s.muted);
  const crossfadeMs = usePlayerStore((s) => s.crossfadeMs);
  const quality = usePlayerStore((s) => s.quality);
  const replayGainEnabled = usePlayerStore((s) => s.replayGainEnabled);
  const showTranslation = usePlayerStore((s) => s.showTranslation);
  const playMode = usePlayerStore((s) => s.playMode);
  const queueLength = usePlayerStore((s) => s.queue.length);
  const syncedSourceLabel = usePlayerStore(
    (s) => s.syncedSourceLabel ?? s.checkpointHint?.deviceLabel ?? null
  );
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);

  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const playNext = usePlayerStore((s) => s.playNext);
  const playPrev = usePlayerStore((s) => s.playPrev);
  const cyclePlayMode = usePlayerStore((s) => s.cyclePlayMode);
  const setVolume = usePlayerStore((s) => s.setVolume);
  const toggleMute = usePlayerStore((s) => s.toggleMute);
  const setStageOpen = usePlayerStore((s) => s.setStageOpen);
  const toggleLyricsWindow = usePlayerStore((s) => s.toggleLyricsWindow);
  const loadLyricsForTrack = usePlayerStore((s) => s.loadLyricsForTrack);
  const applyLyricsUpdate = usePlayerStore((s) => s.applyLyricsUpdate);

  const queueDrawerOpen = useNavStore((s) => s.queueDrawerOpen);
  const toggleQueueDrawer = useNavStore((s) => s.toggleQueueDrawer);

  const isFav = usePlaylistStore((s) => (track ? s.favoriteIds.has(track.id) : false));
  const playlists = usePlaylistStore((s) => s.playlists);

  const [audioSettingsOpen, setAudioSettingsOpen] = useState(false);
  const [hoveringLeft, setHoveringLeft] = useState(false);
  const [lyricBusy, setLyricBusy] = useState(false);
  const [rescrapeConfirmOpen, setRescrapeConfirmOpen] = useState(false);
  const { mounted: confirmMounted, exiting: confirmExiting } = usePresence(
    rescrapeConfirmOpen,
    145
  );

  useEffect(() => {
    if (!rescrapeConfirmOpen) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape' && !lyricBusy) {
        setRescrapeConfirmOpen(false);
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => window.removeEventListener('keydown', onKeyDown);
  }, [rescrapeConfirmOpen, lyricBusy]);

  const handleRefreshLyrics = useCallback(async () => {
    if (!track || lyricBusy) return;
    setLyricBusy(true);
    try {
      await loadLyricsForTrack(track.id, true);
    } finally {
      setLyricBusy(false);
    }
  }, [loadLyricsForTrack, lyricBusy, track]);

  const handleConfirmRescrape = useCallback(async () => {
    if (!track || lyricBusy) return;
    setLyricBusy(true);
    try {
      const ws = await apiGetLyricsWorkspace({ trackId: track.id });
      const updated = await apiRescrapeLyrics({
        trackId: track.id,
        expectedRevision: ws.revision ?? 0,
        recordingVersion: ws.recordingVersion ?? '',
        etag: ws.etag ?? null,
      });
      applyLyricsUpdate(track.id, updated);
      setRescrapeConfirmOpen(false);
    } catch {
      setRescrapeConfirmOpen(false);
    } finally {
      setLyricBusy(false);
    }
  }, [applyLyricsUpdate, lyricBusy, track]);

  const moreMenuItems = useMemo(
    () =>
      buildPlayerStageMenuItems(track, {
        lyricBusy,
        onRefreshLyrics: () => {
          void handleRefreshLyrics();
        },
        onOpenRescrape: () => {
          setRescrapeConfirmOpen(true);
        },
      }),
    [
      track,
      isFav,
      playlists,
      showTranslation,
      lyricsWindowVisible,
      quality,
      replayGainEnabled,
      lyricBusy,
      handleRefreshLyrics,
    ]
  );

  const maxDuration = durationSec > 0 ? durationSec : track?.duration ?? 0;
  const coverUrl = resolveMediaUrl(track?.coverUrl);
  const displayTitle = track ? track.displayTitle || track.title : '未在播放';
  const artistText = track?.artist || '未知歌手';

  const effectsActive = crossfadeMs > 0 || replayGainEnabled;
  const playModeTitle =
    playMode === 'loop'
      ? '单曲循环'
      : playMode === 'shuffle'
        ? '随机播放'
        : '列表循环';

  const handleFooterClick = (e: React.MouseEvent<HTMLElement>) => {
    if (!track) return;
    const target = e.target as HTMLElement | null;
    if (
      target?.closest(
        'button, input, a, [role="slider"], [role="dialog"], [role="menu"], [data-no-stage-open]'
      )
    ) {
      return;
    }
    setStageOpen(true);
  };

  return (
    <footer
      onClick={handleFooterClick}
      className={`relative z-20 shrink-0 border-t border-ft-border bg-ft-bar backdrop-blur-xl transition-colors duration-200 ${
        track ? 'cursor-pointer' : ''
      }`}
    >
      {/* Full-width top boundary scrub bar */}
      <PlayerBarEdgeScrub
        disabled={!track || maxDuration <= 0}
        maxDuration={maxDuration}
      />

      <div className="grid h-[76px] w-full grid-cols-[minmax(0,1fr)_auto_minmax(0,1fr)] items-center gap-4 px-5">
      {/* Left: Cover + Dual-line synced lyric preview (title/artist fallback & on hover) */}
      <div
        onMouseEnter={() => setHoveringLeft(true)}
        onMouseLeave={() => setHoveringLeft(false)}
        className="flex min-w-0 items-center gap-3"
      >
        <button
          type="button"
          onClick={(e) => {
            e.stopPropagation();
            setStageOpen(true);
          }}
          disabled={!track}
          title={track ? '进入全屏播放器' : undefined}
          className="group relative h-12 w-12 shrink-0 overflow-hidden rounded-lg bg-ft-elevated disabled:cursor-default"
        >
          <CrossfadeCover
            src={coverUrl}
            alt={displayTitle}
            imgClassName="h-full w-full object-cover transition-transform duration-200 group-hover:scale-105"
            fallback={
              <div className="flex h-full w-full items-center justify-center text-ft-muted">
                <Music className="h-5 w-5" />
              </div>
            }
          />
          {track && (
            <div className="absolute inset-0 flex items-center justify-center bg-black/50 opacity-0 transition-opacity duration-160 group-hover:opacity-100">
              <Maximize2 className="h-4 w-4 text-white" />
            </div>
          )}
        </button>

        <PlayerBarLyricPreview
          displayTitle={displayTitle}
          artistText={artistText}
          syncedSourceLabel={syncedSourceLabel}
          hasTrack={Boolean(track)}
          trackId={track?.id ?? null}
          hoveringMeta={hoveringLeft}
        />
      </div>

      {/* Center: Symmetric 5-control group [PlayMode | Prev | Play/Pause | Next | More] */}
      <div
        data-no-stage-open
        onClick={(e) => e.stopPropagation()}
        className="flex cursor-default items-center justify-center gap-4 px-4"
      >
        <button
          type="button"
          onClick={cyclePlayMode}
          title={playModeTitle}
          aria-label={playModeTitle}
          className={`relative flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 ${
            playMode !== 'sequence'
              ? 'text-ft-primary'
              : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          {playMode === 'loop' ? (
            <Repeat1 className="h-4 w-4" />
          ) : playMode === 'shuffle' ? (
            <Shuffle className="h-4 w-4" />
          ) : (
            <Repeat className="h-4 w-4" />
          )}
          {playMode !== 'sequence' && (
            <span className="absolute bottom-0.5 h-1 w-1 rounded-full bg-ft-primary" />
          )}
        </button>

        <button
          type="button"
          onClick={() => void playPrev()}
          disabled={!track}
          aria-label="上一首"
          title="上一首"
          className="flex h-8 w-8 items-center justify-center rounded-lg text-ft-primary/85 transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary disabled:opacity-35 disabled:hover:bg-transparent"
        >
          <SkipBack className="h-[18px] w-[18px] fill-current" />
        </button>

        <button
          type="button"
          onClick={() => void togglePlayPause()}
          disabled={!track}
          aria-label={status === 'playing' ? '暂停' : '播放'}
          title={status === 'playing' ? '暂停' : '播放'}
          className="flex h-10 w-10 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-sm transition-all duration-150 hover:scale-105 hover:bg-ft-accent-hover active:scale-[0.94] disabled:opacity-35 disabled:hover:scale-100 disabled:active:scale-100"
        >
          {status === 'loading' ? (
            <Loader2 className="h-4 w-4 animate-spin" />
          ) : status === 'playing' ? (
            <Pause className="h-4 w-4 fill-current" />
          ) : (
            <Play className="h-4 w-4 translate-x-[1px] fill-current" />
          )}
        </button>

        <button
          type="button"
          onClick={() => void playNext(true)}
          disabled={!track}
          aria-label="下一首"
          title="下一首"
          className="flex h-8 w-8 items-center justify-center rounded-lg text-ft-primary/85 transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary disabled:opacity-35 disabled:hover:bg-transparent"
        >
          <SkipForward className="h-[18px] w-[18px] fill-current" />
        </button>

        {track ? (
          <CascadeMenu
            items={moreMenuItems}
            ariaLabel="更多歌曲操作"
            align="right"
            trigger={<MoreVertical className="h-4 w-4" />}
            triggerClassName="flex h-8 w-8 items-center justify-center rounded-lg text-ft-secondary transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary"
          />
        ) : (
          <button
            type="button"
            disabled
            aria-label="更多歌曲操作"
            title="更多歌曲操作"
            className="flex h-8 w-8 items-center justify-center rounded-lg text-ft-secondary opacity-35"
          >
            <MoreVertical className="h-4 w-4" />
          </button>
        )}
      </div>

      {/* Right: Playback time + 4 minimalist icons (VolumePopover, Desktop Lyrics, Quality+Effects, Queue) */}
      <div className="flex min-w-0 items-center justify-end">
        {track && maxDuration > 0 && (
          <div className="mr-3 flex items-center">
            <PlayerBarTimeText
              maxDuration={maxDuration}
              syncedSourceLabel={syncedSourceLabel}
            />
          </div>
        )}
        <div
          data-no-stage-open
          onClick={(e) => e.stopPropagation()}
          className="relative inline-flex cursor-default items-center gap-1.5"
        >
        {/* 1. Volume Popover */}
        <VolumePopover
          volume={volume}
          muted={muted}
          onChangeVolume={(v) => void setVolume(v)}
          onToggleMute={() => void toggleMute()}
        />

        {/* 2. Desktop Lyrics */}
        <button
          type="button"
          onClick={() => void toggleLyricsWindow()}
          title="桌面歌词"
          aria-label="桌面歌词"
          aria-pressed={lyricsWindowVisible}
          className={`relative flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.94] ${
            lyricsWindowVisible
              ? 'bg-ft-active text-ft-primary'
              : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          <Subtitles className="h-[18px] w-[18px]" />
          {lyricsWindowVisible && (
            <span className="absolute bottom-0.5 h-1 w-1 rounded-full bg-ft-primary" />
          )}
        </button>

        {/* 3. Audio Quality & Effects */}
        <button
          type="button"
          onClick={() => setAudioSettingsOpen((v) => !v)}
          title="音质与音效设置"
          aria-label="音质与音效设置"
          aria-expanded={audioSettingsOpen}
          className={`relative flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.94] ${
            audioSettingsOpen
              ? 'bg-ft-active text-ft-primary'
              : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          <SlidersHorizontal className="h-[17px] w-[17px]" />
          {effectsActive && (
            <span className="absolute bottom-0.5 h-1 w-1 rounded-full bg-emerald-500" />
          )}
        </button>

        {/* 4. Queue Drawer */}
        <button
          type="button"
          onClick={toggleQueueDrawer}
          title={queueLength > 0 ? `播放队列 (${queueLength})` : '播放队列'}
          aria-label="播放队列"
          aria-expanded={queueDrawerOpen}
          className={`relative flex h-8 w-8 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.94] ${
            queueDrawerOpen
              ? 'bg-ft-active text-ft-primary'
              : 'text-ft-secondary hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          <ListMusic className="h-[18px] w-[18px]" />
        </button>

        <AudioSettingsPopover
          open={audioSettingsOpen}
          onClose={() => setAudioSettingsOpen(false)}
        />
        </div>
      </div>
      </div>

      {confirmMounted &&
        createPortal(
          <div
            data-no-stage-open
            className={`fixed inset-0 z-[110] flex items-center justify-center bg-black/60 backdrop-blur-sm ${
              confirmExiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
            }`}
            onClick={(e) => {
              e.stopPropagation();
              if (!lyricBusy) setRescrapeConfirmOpen(false);
            }}
          >
            <div
              role="dialog"
              aria-modal="true"
              aria-labelledby="playerbar-rescrape-confirm-title"
              onClick={(e) => e.stopPropagation()}
              className={`w-full max-w-sm rounded-[20px] border border-ft-border-strong bg-ft-popover p-5 shadow-ft-popover backdrop-blur-xl ${
                confirmExiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
              }`}
            >
              <div className="mb-2 flex items-center justify-between">
                <h3
                  id="playerbar-rescrape-confirm-title"
                  className="text-ft-body font-semibold text-ft-primary"
                >
                  重新刮削歌词
                </h3>
                <button
                  type="button"
                  disabled={lyricBusy}
                  onClick={() => setRescrapeConfirmOpen(false)}
                  aria-label="关闭"
                  className="rounded-lg p-1 text-ft-secondary hover:bg-ft-hover hover:text-ft-primary disabled:opacity-40"
                >
                  <X className="h-4 w-4" />
                </button>
              </div>
              <p className="text-ft-nav leading-relaxed text-ft-secondary">
                找到合适的歌词后，将替换本站共用的歌词。确定要重新刮削吗？
              </p>
              <div className="mt-5 flex items-center justify-end gap-2">
                <button
                  type="button"
                  disabled={lyricBusy}
                  onClick={() => setRescrapeConfirmOpen(false)}
                  className="rounded-xl px-3.5 py-1.5 text-ft-nav font-medium text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-40"
                >
                  取消
                </button>
                <button
                  type="button"
                  disabled={lyricBusy}
                  onClick={() => void handleConfirmRescrape()}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-ft-accent px-4 py-1.5 text-ft-nav font-medium text-ft-accent-fg transition-opacity hover:bg-ft-accent-hover disabled:opacity-50"
                >
                  {lyricBusy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
                  <span>确认重新刮削</span>
                </button>
              </div>
            </div>
          </div>,
          document.body
        )}
    </footer>
  );
});
