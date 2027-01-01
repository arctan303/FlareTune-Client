import { useLocale, t as translate } from '../../i18n';
import { displayArtistName } from '../../core/unknownValues';
import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ListMusic,
  Loader2,
  Maximize2,
  MoreVertical,
  Music,
  SlidersHorizontal,
  Subtitles,
} from 'lucide-react';
import { PLAY_MODE_LABELS } from '../../core/playbackModes';
import { DEFAULT_DEVICE_LABEL } from '../../i18n/keys';
import { PlayModeIcon } from '../common/PlayModeIcon';
import { rescrapeTrackLyrics } from '../../lib/lyricsActions';
import {
  computeLyricsFrame,
  getLineTranslation,
  hasReliableWordSync,
} from '../../lib/lyricsEngine';
import { formatTime, resolveMediaUrl } from '../../lib/media';
import { buildPlayerStageMenuItems } from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { subscribePlaybackClock, usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { CascadeMenu } from '../common/CascadeMenu';
import { CrossfadeCover } from '../common/CrossfadeCover';
import { ConfirmDialog } from '../common/Modal';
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
  useLocale();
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
        ariaLabel={translate("播放进度")}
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
  useLocale();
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
      title={syncedSourceLabel ? translate("来自你的 {p0} 队列", { p0: (syncedSourceLabel) }) : undefined}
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
  useLocale();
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
          const words = hasReliableWordSync(lyrics.syncMode, line) ? line.words : undefined;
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

  const canShowLyrics =
    hasTrack &&
    !syncedSourceLabel &&
    status === 'playing' &&
    hasSyncedLyrics &&
    activeIndex >= 0 &&
    Boolean(lyrics?.lines[activeIndex]);
  const showLyrics = canShowLyrics && !hoveringMeta;

  const metadataBlock = (
    <div className="flex h-[40px] min-w-0 flex-col justify-center">
      <div
        key={trackId ?? 'idle-title'}
        className="ft-text-enter truncate text-ft-body font-medium leading-[20px] text-ft-primary"
      >
        {displayTitle}
      </div>
      <div
        key={`${trackId ?? 'idle-artist'}:${syncedSourceLabel ?? ''}`}
        className="ft-text-enter truncate text-ft-nav leading-[20px] text-ft-secondary"
      >
        {hasTrack ? (
          syncedSourceLabel ? (
            <span
              className="truncate text-ft-secondary"
              title={translate("{p0} · 来自你的 {p1} 队列", { p0: (artistText), p1: (syncedSourceLabel) })}
            >
              
              {translate("来自你的 {p0} 队列", { p0: syncedSourceLabel })}
            </span>
          ) : (
            artistText
          )
        ) : (
          translate("从曲库选择一首开始播放")
        )}
      </div>
    </div>
  );

  if (!canShowLyrics || !lyrics) {
    return <div className="min-w-0 flex-1">{metadataBlock}</div>;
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
    const hasWords = isActive && hasReliableWordSync(lyrics.syncMode, line);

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
      {/* Lyrics roller layer */}
      <div
        aria-hidden={!showLyrics}
        className={`absolute inset-0 transition-[opacity,transform] duration-200 ease-[cubic-bezier(0.22,1,0.36,1)] ${
          showLyrics ? 'translate-y-0 opacity-100' : 'pointer-events-none -translate-y-1 opacity-0'
        }`}
      >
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

      {/* Hovered metadata crossfade layer (no unmount flicker) */}
      <div
        aria-hidden={showLyrics}
        className={`absolute inset-0 transition-[opacity,transform] duration-200 ease-[cubic-bezier(0.22,1,0.36,1)] ${
          showLyrics ? 'pointer-events-none translate-y-1 opacity-0' : 'translate-y-0 opacity-100'
        }`}
      >
        {metadataBlock}
      </div>
    </div>
  );
});

function TransportPlayIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <path d="M8 5.85c0-1.2 1.3-1.95 2.35-1.33l9.1 6.15c1 .6 1 2.06 0 2.66l-9.1 6.15C9.3 20.1 8 19.35 8 18.15V5.85Z" />
    </svg>
  );
}

function TransportPauseIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <rect x="6" y="4.5" width="4.4" height="15" rx="1.6" />
      <rect x="13.6" y="4.5" width="4.4" height="15" rx="1.6" />
    </svg>
  );
}

function TransportPrevIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <rect x="5" y="5" width="2.8" height="14" rx="1.4" />
      <path d="M18.6 6.2c0-1.08-1.18-1.74-2.1-1.16l-7.2 4.6a1.37 1.37 0 0 0 0 2.32l7.2 4.6c.92.58 2.1-.08 2.1-1.16V6.2Z" />
    </svg>
  );
}

function TransportNextIcon({ className }: { className?: string }) {
  return (
    <svg viewBox="0 0 24 24" fill="currentColor" className={className} aria-hidden="true">
      <rect x="16.2" y="5" width="2.8" height="14" rx="1.4" />
      <path d="M5.4 6.2c0-1.08 1.18-1.74 2.1-1.16l7.2 4.6a1.37 1.37 0 0 1 0 2.32l-7.2 4.6c-.92.58-2.1-.08-2.1-1.16V6.2Z" />
    </svg>
  );
}

export const PlayerBar = React.memo(function PlayerBar() {
  const locale = useLocale();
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
  const rawSyncedSourceLabel = usePlayerStore(
    (s) => s.syncedSourceLabel ?? s.checkpointHint?.deviceLabel ?? null
  );
  const syncedSourceLabel =
    rawSyncedSourceLabel === DEFAULT_DEVICE_LABEL
      ? translate(DEFAULT_DEVICE_LABEL)
      : rawSyncedSourceLabel;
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

  const queueDrawerOpen = useNavStore((s) => s.queueDrawerOpen);
  const toggleQueueDrawer = useNavStore((s) => s.toggleQueueDrawer);

  const isFav = usePlaylistStore((s) => (track ? s.favoriteIds.has(track.id) : false));
  const playlists = usePlaylistStore((s) => s.playlists);

  const [audioSettingsOpen, setAudioSettingsOpen] = useState(false);
  const [hoveringLeft, setHoveringLeft] = useState(false);
  const [lyricBusy, setLyricBusy] = useState(false);
  const [rescrapeConfirmOpen, setRescrapeConfirmOpen] = useState(false);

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
      await rescrapeTrackLyrics(track.id);
      setRescrapeConfirmOpen(false);
    } finally {
      setLyricBusy(false);
    }
  }, [lyricBusy, track]);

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
      locale,
    ]
  );

  const maxDuration = durationSec > 0 ? durationSec : track?.duration ?? 0;
  const coverUrl = resolveMediaUrl(track?.coverUrl);
  const displayTitle = track ? track.displayTitle || track.title : translate("未在播放");
  const artistText = displayArtistName(track?.artist, translate("未知歌手"));

  const effectsActive = crossfadeMs > 0 || replayGainEnabled;
  const playModeTitle = translate(PLAY_MODE_LABELS[playMode]);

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
      className={`relative z-20 shrink-0 border-t border-ft-border bg-ft-bar shadow-[var(--ft-shadow-card)] backdrop-blur-xl transition-colors duration-200 ${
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
          title={track ? translate("进入全屏播放器") : undefined}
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
          className={`relative flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 ${
            playMode !== 'sequence'
              ? 'text-ft-primary'
              : 'text-ft-primary/75 hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          <PlayModeIcon mode={playMode} className="h-[18px] w-[18px]" strokeWidth={2.2} />
          {playMode !== 'sequence' && (
            <span className="absolute bottom-0.5 h-1 w-1 rounded-full bg-ft-primary" />
          )}
        </button>

        <button
          type="button"
          onClick={() => void playPrev()}
          disabled={!track}
          aria-label={translate("上一首")}
          title={translate("上一首")}
          className="flex h-9 w-9 items-center justify-center rounded-lg text-ft-primary/90 transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary disabled:opacity-35 disabled:hover:bg-transparent"
        >
          <TransportPrevIcon className="h-5 w-5" />
        </button>

        <button
          type="button"
          onClick={() => void togglePlayPause()}
          disabled={!track}
          aria-label={status === 'playing' ? translate("暂停") : translate("播放")}
          title={status === 'playing' ? translate("暂停") : translate("播放")}
          className="flex h-10 w-10 items-center justify-center rounded-full bg-ft-accent text-ft-accent-fg shadow-sm transition-all duration-150 hover:scale-105 hover:bg-ft-accent-hover active:scale-[0.94] disabled:opacity-35 disabled:hover:scale-100 disabled:active:scale-100"
        >
          {status === 'loading' ? (
            <Loader2 className="h-5 w-5 animate-spin" strokeWidth={2.4} />
          ) : status === 'playing' ? (
            <TransportPauseIcon className="h-5 w-5" />
          ) : (
            <TransportPlayIcon className="h-5 w-5" />
          )}
        </button>

        <button
          type="button"
          onClick={() => void playNext(true)}
          disabled={!track}
          aria-label={translate("下一首")}
          title={translate("下一首")}
          className="flex h-9 w-9 items-center justify-center rounded-lg text-ft-primary/90 transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary disabled:opacity-35 disabled:hover:bg-transparent"
        >
          <TransportNextIcon className="h-5 w-5" />
        </button>

        {track ? (
          <CascadeMenu
            items={moreMenuItems}
            ariaLabel={translate("更多歌曲操作")}
            align="right"
            trigger={<MoreVertical className="h-[18px] w-[18px]" strokeWidth={2.2} />}
            triggerClassName="flex h-9 w-9 items-center justify-center rounded-lg text-ft-primary/75 transition-colors duration-150 hover:bg-ft-hover hover:text-ft-primary"
          />
        ) : (
          <button
            type="button"
            disabled
            aria-label={translate("更多歌曲操作")}
            title={translate("更多歌曲操作")}
            className="flex h-9 w-9 items-center justify-center rounded-lg text-ft-primary/75 opacity-35"
          >
            <MoreVertical className="h-[18px] w-[18px]" strokeWidth={2.2} />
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
          title={translate("桌面歌词")}
          aria-label={translate("桌面歌词")}
          aria-pressed={lyricsWindowVisible}
          className={`relative flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.94] ${
            lyricsWindowVisible
              ? 'bg-ft-active text-ft-primary'
              : 'text-ft-primary/75 hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          <Subtitles className="h-[19px] w-[19px]" strokeWidth={2.2} />
          {lyricsWindowVisible && (
            <span className="absolute bottom-0.5 h-1 w-1 rounded-full bg-ft-primary" />
          )}
        </button>

        {/* 3. Audio Quality & Effects */}
        <button
          type="button"
          onClick={() => setAudioSettingsOpen((v) => !v)}
          title={translate("音质与音效设置")}
          aria-label={translate("音质与音效设置")}
          aria-expanded={audioSettingsOpen}
          className={`relative flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.94] ${
            audioSettingsOpen
              ? 'bg-ft-active text-ft-primary'
              : 'text-ft-primary/75 hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          <SlidersHorizontal className="h-[18px] w-[18px]" strokeWidth={2.2} />
          {effectsActive && (
            <span className="absolute bottom-0.5 h-1 w-1 rounded-full bg-emerald-500" />
          )}
        </button>

        {/* 4. Queue Drawer */}
        <button
          type="button"
          onClick={toggleQueueDrawer}
          title={queueLength > 0 ? translate("播放队列 ({p0})", { p0: (queueLength) }) : translate("播放队列")}
          aria-label={translate("播放队列")}
          aria-expanded={queueDrawerOpen}
          className={`relative flex h-9 w-9 items-center justify-center rounded-lg transition-colors duration-150 active:scale-[0.94] ${
            queueDrawerOpen
              ? 'bg-ft-active text-ft-primary'
              : 'text-ft-primary/75 hover:bg-ft-hover hover:text-ft-primary'
          }`}
        >
          <ListMusic className="h-[19px] w-[19px]" strokeWidth={2.2} />
        </button>

        <AudioSettingsPopover
          open={audioSettingsOpen}
          onClose={() => setAudioSettingsOpen(false)}
        />
        </div>
      </div>
      </div>

      <ConfirmDialog
        open={rescrapeConfirmOpen}
        onClose={() => setRescrapeConfirmOpen(false)}
        onConfirm={() => void handleConfirmRescrape()}
        title={translate("重新刮削歌词")}
        description={translate("找到合适的歌词后，将替换本站共用的歌词。确定要重新刮削吗？")}
        confirmLabel={translate("确认重新刮削")}
        busy={lyricBusy}
      />
    </footer>
  );
});
