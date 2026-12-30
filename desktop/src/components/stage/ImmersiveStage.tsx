import React, { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ChevronDown,
  Disc3,
  Languages,
  ListMusic,
  Loader2,
  Minimize2,
  Minus,
  Pause,
  Play,
  Repeat,
  Repeat1,
  Shuffle,
  SkipBack,
  SkipForward,
  Sparkles,
  Square,
  Star,
  Subtitles,
  Volume1,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';
import {
  apiGetLyricsWorkspace,
  apiRescrapeLyrics,
  windowClose,
  windowIsMaximized,
  windowMinimize,
  windowToggleMaximize,
} from '../../lib/ipc';
import { formatTime } from '../../lib/media';
import { buildPlayerStageMenuItems } from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { subscribePlaybackClock, usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import { CascadeMenu, type CascadeMenuItem } from '../common/CascadeMenu';
import { ScrubBar } from '../common/ScrubBar';
import { SlidingTabs } from '../common/SlidingTabs';
import { FluidLyricsStage } from './FluidLyricsStage';
import { Vinyl3DStage } from './Vinyl3DStage';

interface ImmersiveStageProps {
  isActive: boolean;
  visible?: boolean;
}

const VinylPlaybackTimeline = React.memo(function VinylPlaybackTimeline({
  isActive,
  onDraggingChange,
}: {
  isActive: boolean;
  onDraggingChange: (dragging: boolean) => void;
}) {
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

    let rafId = 0;
    const tick = () => {
      if (!document.hidden) syncOnce();
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);
    return () => {
      cancelAnimationFrame(rafId);
      unsubClock();
    };
  }, [isActive, status, track?.id, getInterpolatedPositionSec]);

  useEffect(() => {
    pendingSeekRef.current = null;
  }, [track?.id]);

  useEffect(() => {
    return () => {
      onDraggingChange(false);
    };
  }, [onDraggingChange]);

  const effectivePos = draggingPos ?? displayPos;
  const maxDuration = durationSec > 0 ? durationSec : track?.duration ?? 0;

  return (
    <div className="flex w-full max-w-3xl items-center gap-3">
      <span className="w-10 text-right tabular-nums text-xs text-white/70">
        {formatTime(effectivePos)}
      </span>
      <ScrubBar
        value={effectivePos}
        max={maxDuration || 100}
        disabled={!track || maxDuration <= 0}
        ariaLabel="播放进度"
        formatTooltip={formatTime}
        onChange={(v) => {
          if (draggingPos === null) onDraggingChange(true);
          setDraggingPos(v);
        }}
        onCommit={(v) => {
          const clamped = Math.max(0, Math.min(maxDuration || 0, v));
          pendingSeekRef.current = { value: clamped, expiresAt: performance.now() + 260 };
          setDisplayPos(clamped);
          setDraggingPos(null);
          onDraggingChange(false);
          void seek(clamped);
        }}
        className="flex-1"
        trackBgClassName="bg-white/20"
        fillClassName="bg-white/95"
      />
      <span className="w-10 tabular-nums text-xs text-white/70">
        {formatTime(maxDuration)}
      </span>
    </div>
  );
});

export function ImmersiveStage({ isActive, visible = true }: ImmersiveStageProps) {
  const stageMode = usePlayerStore((s) => s.stageMode);
  const setStageMode = usePlayerStore((s) => s.setStageMode);
  const setStageOpen = usePlayerStore((s) => s.setStageOpen);
  const status = usePlayerStore((s) => s.status);
  const track = usePlayerStore((s) => s.track);
  const volume = usePlayerStore((s) => s.volume);
  const muted = usePlayerStore((s) => s.muted);
  const playMode = usePlayerStore((s) => s.playMode);
  const queueLength = usePlayerStore((s) => s.queue.length);
  const quality = usePlayerStore((s) => s.quality);
  const replayGainEnabled = usePlayerStore((s) => s.replayGainEnabled);
  const lyrics = usePlayerStore((s) => s.lyrics);
  const showTranslation = usePlayerStore((s) => s.showTranslation);
  const toggleShowTranslation = usePlayerStore((s) => s.toggleShowTranslation);
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);
  const toggleLyricsWindow = usePlayerStore((s) => s.toggleLyricsWindow);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const playNext = usePlayerStore((s) => s.playNext);
  const playPrev = usePlayerStore((s) => s.playPrev);
  const setVolume = usePlayerStore((s) => s.setVolume);
  const toggleMute = usePlayerStore((s) => s.toggleMute);
  const cyclePlayMode = usePlayerStore((s) => s.cyclePlayMode);
  const loadLyricsForTrack = usePlayerStore((s) => s.loadLyricsForTrack);
  const applyLyricsUpdate = usePlayerStore((s) => s.applyLyricsUpdate);

  const queueDrawerOpen = useNavStore((s) => s.queueDrawerOpen);
  const toggleQueueDrawer = useNavStore((s) => s.toggleQueueDrawer);

  const isFav = usePlaylistStore((s) => (track ? s.favoriteIds.has(track.id) : false));
  const playlists = usePlaylistStore((s) => s.playlists);
  const toggleFavorite = usePlaylistStore((s) => s.toggleFavorite);

  const isClassic = stageMode === 'fluid';
  const { mounted: vinylMounted } = usePresence(stageMode === 'vinyl', 220);
  const { mounted: vinylBarMounted, exiting: vinylBarExiting } = usePresence(!isClassic, 240);

  const [controlsVisible, setControlsVisible] = useState(true);
  const [maximized, setMaximized] = useState(false);
  const [moreMenuOpen, setMoreMenuOpen] = useState(false);
  const [rescrapeConfirmOpen, setRescrapeConfirmOpen] = useState(false);
  const [lyricBusy, setLyricBusy] = useState(false);
  const [isTimelineDragging, setIsTimelineDragging] = useState(false);
  const [volumeOpen, setVolumeOpen] = useState(false);
  const [starPopNonce, setStarPopNonce] = useState(0);
  const hideTimerRef = useRef<number | null>(null);
  const volumeCloseTimerRef = useRef<number | null>(null);
  const volumeDraggingRef = useRef(false);
  const keepControlsVisibleRef = useRef(false);
  keepControlsVisibleRef.current =
    moreMenuOpen || isTimelineDragging || queueDrawerOpen || rescrapeConfirmOpen || volumeOpen;

  const hasTranslation = Boolean(
    lyrics?.translation?.supported &&
      (lyrics.translation.lines?.some((l) => l.trim().length > 0) ||
        lyrics.lines.some((l) => Boolean(l.tlyric?.trim())))
  );
  const effectiveVol = muted ? 0 : volume;

  const openVolumePanel = useCallback(() => {
    if (volumeCloseTimerRef.current !== null) {
      window.clearTimeout(volumeCloseTimerRef.current);
      volumeCloseTimerRef.current = null;
    }
    setVolumeOpen(true);
  }, []);

  const scheduleCloseVolumePanel = useCallback((delay = 1200) => {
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
    if (!isClassic) {
      setVolumeOpen(false);
      volumeDraggingRef.current = false;
    }
  }, [isClassic]);

  useEffect(() => {
    return () => {
      if (volumeCloseTimerRef.current !== null) {
        window.clearTimeout(volumeCloseTimerRef.current);
      }
    };
  }, []);

  const { mounted: confirmMounted, exiting: confirmExiting } = usePresence(
    rescrapeConfirmOpen,
    145
  );

  useEffect(() => {
    void windowIsMaximized().then(setMaximized);
  }, []);

  const handleToggleMaximize = useCallback(async () => {
    const next = await windowToggleMaximize();
    setMaximized(next);
  }, []);

  const revealControls = useCallback(() => {
    setControlsVisible(true);
    if (hideTimerRef.current !== null) {
      window.clearTimeout(hideTimerRef.current);
      hideTimerRef.current = null;
    }
    if (keepControlsVisibleRef.current) return;
    hideTimerRef.current = window.setTimeout(() => {
      if (!keepControlsVisibleRef.current) {
        setControlsVisible(false);
      }
    }, 3000);
  }, []);

  useEffect(() => {
    if (moreMenuOpen || queueDrawerOpen || rescrapeConfirmOpen || volumeOpen) {
      setControlsVisible(true);
      if (hideTimerRef.current !== null) {
        window.clearTimeout(hideTimerRef.current);
        hideTimerRef.current = null;
      }
    } else {
      revealControls();
    }
  }, [moreMenuOpen, queueDrawerOpen, rescrapeConfirmOpen, volumeOpen, revealControls]);

  useEffect(() => {
    revealControls();
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (rescrapeConfirmOpen) {
          if (!lyricBusy) setRescrapeConfirmOpen(false);
          return;
        }
        if (moreMenuOpen || useNavStore.getState().queueDrawerOpen) return;
        setStageOpen(false);
      } else if (
        e.code === 'Space' &&
        (e.target as HTMLElement)?.tagName !== 'INPUT' &&
        !rescrapeConfirmOpen
      ) {
        e.preventDefault();
        void togglePlayPause();
        revealControls();
      }
    };
    window.addEventListener('keydown', onKeyDown);
    return () => {
      window.removeEventListener('keydown', onKeyDown);
      if (hideTimerRef.current !== null) {
        window.clearTimeout(hideTimerRef.current);
      }
    };
  }, [lyricBusy, moreMenuOpen, rescrapeConfirmOpen, revealControls, setStageOpen, togglePlayPause]);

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
      // Keep current lyrics usable on failure
      setRescrapeConfirmOpen(false);
    } finally {
      setLyricBusy(false);
    }
  }, [applyLyricsUpdate, lyricBusy, track]);

  const moreMenuItems = useMemo<CascadeMenuItem[]>(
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
    // Re-evaluate menu items when any displayed label/checkmark changes
    [
      track,
      isFav,
      playlists,
      quality,
      replayGainEnabled,
      showTranslation,
      lyricsWindowVisible,
      lyricBusy,
      handleRefreshLyrics,
    ]
  );

  return (
    <div
      onMouseMove={revealControls}
      onMouseDown={revealControls}
      className={`fixed inset-0 z-40 flex flex-col bg-zinc-950 text-white shadow-[0_-16px_48px_rgba(0,0,0,0.45)] transition-transform will-change-transform ${
        visible
          ? 'pointer-events-auto duration-[420ms] ease-[cubic-bezier(0.22,1,0.36,1)] translate-y-0'
          : 'pointer-events-none duration-[340ms] ease-[cubic-bezier(0.32,0.72,0,1)] translate-y-full'
      }`}
    >
      {/* Persistent Classic Layer + Crossfaded 3D Vinyl Layer (eliminates black flash on mode switch) */}
      <div
        aria-hidden={!isClassic}
        className={`absolute inset-0 flex flex-col transition-opacity duration-[220ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          isClassic ? 'pointer-events-auto opacity-100' : 'pointer-events-none opacity-0'
        }`}
      >
        <FluidLyricsStage
          isActive={isActive && isClassic}
          moreMenuItems={moreMenuItems}
          moreMenuOpen={moreMenuOpen && isClassic}
          onMoreMenuOpenChange={setMoreMenuOpen}
        />
      </div>

      {vinylMounted && (
        <div
          aria-hidden={isClassic}
          className={`absolute inset-0 flex flex-col transition-opacity duration-[220ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
            !isClassic ? 'pointer-events-auto opacity-100' : 'pointer-events-none opacity-0'
          }`}
        >
          <Vinyl3DStage isActive={isActive && !isClassic} />
        </div>
      )}

      {/* Persistent invisible window drag strip so the window stays draggable while top bar is hidden */}
      <div
        data-tauri-drag-region
        onDoubleClick={() => void handleToggleMaximize()}
        className="absolute left-0 right-0 top-0 z-[19] h-10"
        aria-hidden="true"
      />

      {/* Unified Top Bar: entire bar smoothly fades out after 3s idle in both Classic & 3D Vinyl modes */}
      <div
        data-tauri-drag-region
        onDoubleClick={(e) => {
          if (e.target === e.currentTarget) {
            void handleToggleMaximize();
          }
        }}
        className={`absolute left-0 right-0 top-0 z-20 flex h-14 items-center justify-between pl-6 pr-0 transition-[opacity,transform] duration-[220ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          controlsVisible
            ? 'translate-y-0 opacity-100'
            : 'pointer-events-none -translate-y-2 opacity-0'
        }`}
      >
        <button
          type="button"
          onClick={() => setStageOpen(false)}
          title="退出全屏播放器"
          aria-label="退出全屏播放器"
          className="flex h-10 w-10 items-center justify-center rounded-full text-white/85 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
        >
          <ChevronDown className="h-6 w-6" strokeWidth={2.5} />
        </button>

        {/* Dual Mode Switcher */}
        <div className="absolute left-1/2 -translate-x-1/2">
          <SlidingTabs<'fluid' | 'vinyl'>
            items={[
              { id: 'fluid', label: '经典歌词', icon: <Sparkles className="h-3.5 w-3.5" /> },
              { id: 'vinyl', label: '3D 黑胶', icon: <Disc3 className="h-3.5 w-3.5" /> },
            ]}
            value={stageMode}
            onChange={setStageMode}
            ariaLabel="全屏播放器模式切换"
            className="flex items-center gap-1 rounded-full bg-white/[0.08] p-1 backdrop-blur-xl ring-1 ring-white/[0.12]"
            indicatorClassName="rounded-full bg-white/[0.2] shadow-sm"
            tabClassName="rounded-full px-3.5 py-1.5 text-xs font-medium"
            activeTabClassName="text-white"
            inactiveTabClassName="text-white/65 hover:text-white"
          />
        </div>

        {/* Right: Bare Utility Controls + Native Windows Controls */}
        <div className="flex h-full items-center">
          <div className="flex items-center">
            <div className="flex items-center gap-1.5 pr-2">
              {isClassic && (
                <div
                  className="relative flex items-center"
                  onMouseEnter={openVolumePanel}
                  onMouseLeave={() => scheduleCloseVolumePanel(800)}
                  onWheel={(e) => {
                    e.preventDefault();
                    e.stopPropagation();
                    const delta = e.deltaY < 0 ? 0.05 : -0.05;
                    const base = muted ? 0 : volume;
                    const next = Math.max(0, Math.min(1, Math.round((base + delta) * 100) / 100));
                    void setVolume(next);
                    openVolumePanel();
                    scheduleCloseVolumePanel(1800);
                  }}
                >
                  <button
                    type="button"
                    onClick={() => {
                      if (!volumeOpen) {
                        openVolumePanel();
                        scheduleCloseVolumePanel(2400);
                      } else {
                        void toggleMute();
                        openVolumePanel();
                      }
                    }}
                    title={
                      effectiveVol === 0 ? '取消静音' : `音量 ${Math.round(effectiveVol * 100)}%`
                    }
                    aria-label={effectiveVol === 0 ? '取消静音' : '静音'}
                    className="flex h-9 w-9 items-center justify-center rounded-full text-white/80 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
                  >
                    <span
                      key={effectiveVol === 0 ? 'muted' : effectiveVol < 0.5 ? 'low' : 'high'}
                      className="ft-icon-pop inline-flex"
                    >
                      {effectiveVol === 0 ? (
                        <VolumeX className="h-[20px] w-[20px]" strokeWidth={2.4} />
                      ) : effectiveVol < 0.5 ? (
                        <Volume1 className="h-[20px] w-[20px]" strokeWidth={2.4} />
                      ) : (
                        <Volume2 className="h-[20px] w-[20px]" strokeWidth={2.4} />
                      )}
                    </span>
                  </button>

                  {/* Downward-expanding frosted volume pill */}
                  <div
                    aria-hidden={!volumeOpen}
                    className={`absolute right-0 top-full z-30 mt-2 transition-[opacity,transform] duration-200 ease-[cubic-bezier(0.22,1,0.36,1)] ${
                      volumeOpen
                        ? 'pointer-events-auto translate-y-0 opacity-100'
                        : 'pointer-events-none -translate-y-1 opacity-0'
                    }`}
                  >
                    <div
                      className="flex h-8 items-center gap-2 rounded-full bg-black/65 px-3 shadow-xl backdrop-blur-xl ring-1 ring-white/[0.14]"
                      onPointerDown={() => {
                        volumeDraggingRef.current = true;
                        openVolumePanel();
                      }}
                      onPointerUp={() => {
                        volumeDraggingRef.current = false;
                        scheduleCloseVolumePanel(1400);
                      }}
                      onPointerCancel={() => {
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
                        onCommit={() => {
                          volumeDraggingRef.current = false;
                          scheduleCloseVolumePanel(1400);
                        }}
                        className="w-24"
                        trackBgClassName="bg-white/20"
                        fillClassName="bg-white/95"
                      />
                      <span
                        className="w-6 text-right font-mono text-[10px] tabular-nums"
                        style={{ color: 'rgba(255, 255, 255, 0.78)' }}
                      >
                        {Math.round(effectiveVol * 100)}
                      </span>
                    </div>
                  </div>
                </div>
              )}

              {hasTranslation && (
                <button
                  type="button"
                  onClick={toggleShowTranslation}
                  title={showTranslation ? '隐藏歌词译文' : '显示歌词译文'}
                  aria-label={showTranslation ? '隐藏歌词译文' : '显示歌词译文'}
                  aria-pressed={showTranslation}
                  className={`relative flex h-9 w-9 items-center justify-center rounded-full transition-colors duration-160 hover:bg-white/[0.1] ${
                    showTranslation ? 'text-white' : 'text-white/80 hover:text-white'
                  }`}
                >
                  <Languages className="h-[19px] w-[19px]" strokeWidth={2.4} />
                  {showTranslation && (
                    <span
                      aria-hidden="true"
                      className="absolute bottom-0.5 h-1.5 w-1.5 rounded-full bg-white"
                    />
                  )}
                </button>
              )}

              <button
                type="button"
                onClick={() => void toggleLyricsWindow()}
                title={lyricsWindowVisible ? '关闭桌面歌词' : '开启桌面歌词'}
                aria-label="桌面歌词开关"
                aria-pressed={lyricsWindowVisible}
                className={`relative flex h-9 w-9 items-center justify-center rounded-full transition-colors duration-160 hover:bg-white/[0.1] ${
                  lyricsWindowVisible ? 'text-white' : 'text-white/80 hover:text-white'
                }`}
              >
                <Subtitles className="h-[20px] w-[20px]" strokeWidth={2.4} />
                {lyricsWindowVisible && (
                  <span
                    aria-hidden="true"
                    className="absolute bottom-0.5 h-1.5 w-1.5 rounded-full bg-white"
                  />
                )}
              </button>
            </div>

            <div className="mx-1 h-4 w-px bg-white/15" aria-hidden="true" />
          </div>

          <div className="flex h-full items-center">
            <button
              type="button"
              onClick={() => void windowMinimize()}
              aria-label="最小化"
              className="flex h-full w-11 items-center justify-center text-white/80 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
            >
              <Minus className="h-[17px] w-[17px]" strokeWidth={2.2} />
            </button>
            <button
              type="button"
              onClick={() => void handleToggleMaximize()}
              aria-label={maximized ? '还原窗口' : '最大化'}
              className="flex h-full w-11 items-center justify-center text-white/80 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
            >
              {maximized ? (
                <Minimize2 className="h-[15px] w-[15px]" strokeWidth={2.2} />
              ) : (
                <Square className="h-[15px] w-[15px]" strokeWidth={2.2} />
              )}
            </button>
            <button
              type="button"
              onClick={() => void windowClose()}
              aria-label="关闭窗口"
              className="flex h-full w-11 items-center justify-center text-white/80 transition-colors duration-160 hover:bg-red-600/90 hover:text-white"
            >
              <X className="h-[17px] w-[17px]" strokeWidth={2.2} />
            </button>
          </div>
        </div>
      </div>

      {/* Bottom Auto-Fading Controls: Reserved ONLY for 3D Vinyl mode (Classic mode integrates controls in left column) */}
      {vinylBarMounted && (
        <div
          className={`absolute bottom-0 left-0 right-0 z-20 flex flex-col items-center gap-3 bg-gradient-to-t from-black/75 via-black/35 to-transparent px-10 pb-6 pt-10 transition-[opacity,transform] duration-[240ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
            controlsVisible && !vinylBarExiting
              ? 'translate-y-0 opacity-100'
              : 'pointer-events-none translate-y-3 opacity-0'
          }`}
        >
          <VinylPlaybackTimeline
            isActive={isActive && !isClassic}
            onDraggingChange={setIsTimelineDragging}
          />

          <div className="grid w-full max-w-3xl grid-cols-3 items-center">
            <div className="flex items-center justify-start gap-2">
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
                className="flex h-9 w-9 items-center justify-center rounded-full text-white/75 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white disabled:opacity-35"
              >
                <Star
                  key={starPopNonce > 0 && isFav ? `stage-pop-${starPopNonce}` : 'stage-static'}
                  className={`h-4 w-4 transition-colors duration-150 ${
                    isFav
                      ? `fill-rose-500 text-rose-500 ${starPopNonce > 0 ? 'ft-star-pop' : ''}`
                      : ''
                  }`}
                />
              </button>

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
                className="flex h-9 w-9 items-center justify-center rounded-full text-white/75 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
              >
                {playMode === 'loop' ? (
                  <Repeat1 className="h-4 w-4 text-white" />
                ) : playMode === 'shuffle' ? (
                  <Shuffle className="h-4 w-4 text-white" />
                ) : (
                  <Repeat className="h-4 w-4" />
                )}
              </button>
            </div>

            <div className="flex items-center justify-center gap-6">
              <button
                type="button"
                onClick={() => void playPrev()}
                disabled={!track}
                aria-label="上一首"
                className="text-white/80 transition-colors duration-160 hover:text-white disabled:opacity-35"
              >
                <SkipBack className="h-5 w-5 fill-current" />
              </button>

              <button
                type="button"
                onClick={() => void togglePlayPause()}
                disabled={!track}
                aria-label={
                  status === 'loading' ? '加载中' : status === 'playing' ? '暂停' : '播放'
                }
                className="flex h-11 w-11 items-center justify-center rounded-full bg-white text-zinc-950 shadow-lg transition-all duration-150 hover:scale-105 active:scale-[0.94] disabled:opacity-35 disabled:hover:scale-100 disabled:active:scale-100"
              >
                {status === 'loading' ? (
                  <Loader2 className="h-5 w-5 animate-spin" />
                ) : status === 'playing' ? (
                  <Pause className="h-5 w-5 fill-current" />
                ) : (
                  <Play className="h-5 w-5 translate-x-[1px] fill-current" />
                )}
              </button>

              <button
                type="button"
                onClick={() => void playNext(true)}
                disabled={!track}
                aria-label="下一首"
                className="text-white/80 transition-colors duration-160 hover:text-white disabled:opacity-35"
              >
                <SkipForward className="h-5 w-5 fill-current" />
              </button>
            </div>

            <div className="flex items-center justify-end gap-2">
              <div className="flex items-center gap-1.5">
                <button
                  type="button"
                  onClick={() => void toggleMute()}
                  aria-label={muted || volume === 0 ? '取消静音' : '静音'}
                  className="flex h-8 w-8 items-center justify-center rounded-full text-white/75 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
                >
                  <span
                    key={muted || volume === 0 ? 'muted' : 'unmuted'}
                    className="ft-icon-pop inline-flex"
                  >
                    {muted || volume === 0 ? (
                      <VolumeX className="h-4 w-4" />
                    ) : (
                      <Volume2 className="h-4 w-4" />
                    )}
                  </span>
                </button>
                <ScrubBar
                  variant="volume"
                  value={muted ? 0 : volume}
                  max={1}
                  ariaLabel="音量"
                  formatTooltip={(v) => `${Math.round(v * 100)}%`}
                  tooltipOnDragOnly
                  onChange={(v) => void setVolume(v)}
                  className="w-20"
                  trackBgClassName="bg-white/20"
                  fillClassName="bg-white/95"
                />
              </div>

              <button
                type="button"
                onClick={toggleQueueDrawer}
                title={`播放队列 (${queueLength})`}
                aria-label="打开播放队列"
                aria-expanded={queueDrawerOpen}
                className={`flex h-9 w-9 items-center justify-center rounded-full transition-all duration-150 active:scale-[0.94] ${
                  queueDrawerOpen
                    ? 'bg-white/[0.18] text-white'
                    : 'text-white/75 hover:bg-white/[0.1] hover:text-white'
                }`}
              >
                <ListMusic className="h-4 w-4" />
              </button>

              <CascadeMenu
                items={moreMenuItems}
                ariaLabel="更多舞台操作"
                align="right"
                open={moreMenuOpen && !isClassic}
                onOpenChange={setMoreMenuOpen}
                triggerClassName="flex h-9 w-9 items-center justify-center rounded-full text-white/75 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
              />
            </div>
          </div>
        </div>
      )}

      {/* Rescrape Shared Lyrics Confirmation Dialog */}
      {confirmMounted && (
        <div
          className={`fixed inset-0 z-50 flex items-center justify-center bg-black/60 backdrop-blur-sm ${
            confirmExiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
          }`}
          onClick={() => {
            if (!lyricBusy) setRescrapeConfirmOpen(false);
          }}
        >
          <div
            role="dialog"
            aria-modal="true"
            aria-labelledby="rescrape-confirm-title"
            onClick={(e) => e.stopPropagation()}
            className={`w-full max-w-sm rounded-[20px] border border-ft-border-strong bg-ft-popover p-5 shadow-ft-popover backdrop-blur-xl ${
              confirmExiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
            }`}
          >
            <div className="mb-2 flex items-center justify-between">
              <h3
                id="rescrape-confirm-title"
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
        </div>
      )}
    </div>
  );
}
