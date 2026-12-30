import { useLocale, useT } from '../../i18n';
import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ChevronDown,
  Languages,
  Minimize2,
  Minus,
  Square,
  Subtitles,
  Volume1,
  Volume2,
  VolumeX,
  X,
} from 'lucide-react';
import { windowClose, windowMinimize, windowToggleMaximize } from '../../lib/ipc';
import { useWindowMaximized } from '../../hooks/useWindowMaximized';
import {
  isInteractiveShortcutTarget,
  isTypingShortcutTarget,
} from '../../core/shortcuts';
import { buildPlayerStageMenuItems } from '../../lib/menuBuilders';
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
import { usePlaylistStore } from '../../stores/playlistStore';
import type { CascadeMenuItem } from '../common/CascadeMenu';
import { ConfirmDialog } from '../common/Modal';
import { ScrubBar } from '../common/ScrubBar';
import { rescrapeTrackLyrics } from '../../lib/lyricsActions';
import { FluidLyricsStage } from './FluidLyricsStage';
import { LyricsWorkbenchBar } from './LyricsWorkbenchBar';

interface ImmersiveStageProps {
  isActive: boolean;
  exiting?: boolean;
}

export function ImmersiveStage({ isActive, exiting = false }: ImmersiveStageProps) {
  const locale = useLocale();
  const translate = useT();
  const setStageOpen = usePlayerStore((s) => s.setStageOpen);
  const track = usePlayerStore((s) => s.track);
  const volume = usePlayerStore((s) => s.volume);
  const muted = usePlayerStore((s) => s.muted);
  const quality = usePlayerStore((s) => s.quality);
  const replayGainEnabled = usePlayerStore((s) => s.replayGainEnabled);
  const lyrics = usePlayerStore((s) => s.lyrics);
  const showTranslation = usePlayerStore((s) => s.showTranslation);
  const toggleShowTranslation = usePlayerStore((s) => s.toggleShowTranslation);
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);
  const toggleLyricsWindow = usePlayerStore((s) => s.toggleLyricsWindow);
  const setVolume = usePlayerStore((s) => s.setVolume);
  const toggleMute = usePlayerStore((s) => s.toggleMute);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const loadLyricsForTrack = usePlayerStore((s) => s.loadLyricsForTrack);

  const queueDrawerOpen = useNavStore((s) => s.queueDrawerOpen);
  const lyricsWorkbenchTrack = useNavStore((s) => s.lyricsWorkbenchTrack);
  const closeLyricsWorkbench = useNavStore((s) => s.closeLyricsWorkbench);

  const isFav = usePlaylistStore((s) => (track ? s.favoriteIds.has(track.id) : false));
  const playlists = usePlaylistStore((s) => s.playlists);

  const [controlsVisible, setControlsVisible] = useState(true);
  const [maximized, setMaximized] = useWindowMaximized();
  const [moreMenuOpen, setMoreMenuOpen] = useState(false);
  const [rescrapeConfirmOpen, setRescrapeConfirmOpen] = useState(false);
  const [lyricBusy, setLyricBusy] = useState(false);
  const [volumeOpen, setVolumeOpen] = useState(false);
  const hideTimerRef = useRef<number | null>(null);
  const volumeCloseTimerRef = useRef<number | null>(null);
  const volumeDraggingRef = useRef(false);
  const keepControlsVisibleRef = useRef(false);
  keepControlsVisibleRef.current =
    moreMenuOpen ||
    queueDrawerOpen ||
    rescrapeConfirmOpen ||
    volumeOpen ||
    Boolean(lyricsWorkbenchTrack);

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
    return () => {
      if (volumeCloseTimerRef.current !== null) {
        window.clearTimeout(volumeCloseTimerRef.current);
      }
    };
  }, []);

  const handleToggleMaximize = useCallback(async () => {
    const next = await windowToggleMaximize();
    setMaximized(next);
  }, [setMaximized]);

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
    if (!isActive && lyricsWorkbenchTrack) {
      closeLyricsWorkbench();
    }
  }, [isActive, lyricsWorkbenchTrack, closeLyricsWorkbench]);

  useEffect(() => {
    if (
      moreMenuOpen ||
      queueDrawerOpen ||
      rescrapeConfirmOpen ||
      volumeOpen ||
      lyricsWorkbenchTrack
    ) {
      setControlsVisible(true);
      if (hideTimerRef.current !== null) {
        window.clearTimeout(hideTimerRef.current);
        hideTimerRef.current = null;
      }
    } else {
      revealControls();
    }
  }, [
    moreMenuOpen,
    queueDrawerOpen,
    rescrapeConfirmOpen,
    volumeOpen,
    lyricsWorkbenchTrack,
    revealControls,
  ]);

  useEffect(() => {
    revealControls();
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        if (rescrapeConfirmOpen) {
          if (!lyricBusy) setRescrapeConfirmOpen(false);
          return;
        }
        if (lyricsWorkbenchTrack) {
          e.preventDefault();
          e.stopPropagation();
          closeLyricsWorkbench();
          return;
        }
        if (moreMenuOpen || useNavStore.getState().queueDrawerOpen) return;
        setStageOpen(false);
      } else if (
        e.code === 'Space' &&
        !e.defaultPrevented &&
        !rescrapeConfirmOpen &&
        !lyricsWorkbenchTrack &&
        !moreMenuOpen &&
        !useNavStore.getState().queueDrawerOpen &&
        !document.querySelector('[data-ft-modal="true"]') &&
        !isTypingShortcutTarget(e.target) &&
        !isInteractiveShortcutTarget(e.target)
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
  }, [
    lyricBusy,
    moreMenuOpen,
    rescrapeConfirmOpen,
    lyricsWorkbenchTrack,
    closeLyricsWorkbench,
    revealControls,
    setStageOpen,
    togglePlayPause,
  ]);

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
      locale,
    ]
  );

  return (
    <div
      onMouseMove={revealControls}
      onMouseDown={revealControls}
      className={`fixed inset-0 z-40 flex flex-col bg-zinc-950 text-white shadow-[0_-16px_48px_rgba(0,0,0,0.45)] will-change-transform ${
        exiting ? 'ft-stage-exit pointer-events-none' : 'ft-stage-enter pointer-events-auto'
      }`}
    >
      {/* Classic Lyrics Stage */}
      <div className="absolute inset-0 flex flex-col">
        <FluidLyricsStage
          isActive={isActive}
          exiting={exiting}
          moreMenuItems={moreMenuItems}
          moreMenuOpen={moreMenuOpen}
          onMoreMenuOpenChange={setMoreMenuOpen}
        />
      </div>

      {/* Persistent invisible window drag strip so the window stays draggable while top bar is hidden */}
      <div
        data-tauri-drag-region
        className="absolute left-0 right-0 top-0 z-[19] h-10"
        aria-hidden="true"
      />

      {/* Top Bar: smoothly fades out after idle */}
      <div
        data-tauri-drag-region
        className={`absolute left-0 right-0 top-0 z-20 flex h-14 items-center justify-between pl-6 pr-0 transition-[opacity,transform] duration-[220ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          controlsVisible
            ? 'translate-y-0 opacity-100'
            : 'pointer-events-none -translate-y-2 opacity-0'
        }`}
      >
        <button
          type="button"
          onClick={() => setStageOpen(false)}
          title={translate("退出全屏播放器")}
          aria-label={translate("退出全屏播放器")}
          className="flex h-10 w-10 items-center justify-center rounded-full text-white/85 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
        >
          <ChevronDown className="h-6 w-6" strokeWidth={2.5} />
        </button>

        {/* Right: Bare Utility Controls + Native Windows Controls */}
        <div className="flex h-full items-center">
          <div className="flex items-center">
            <div className="flex items-center gap-1.5 pr-2">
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
                      effectiveVol === 0 ? translate("取消静音") : translate("音量 {p0}%", { p0: (Math.round(effectiveVol * 100)) })
                    }
                    aria-label={effectiveVol === 0 ? translate("取消静音") : translate("静音")}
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
                        ariaLabel={translate("音量")}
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

              {hasTranslation && (
                <button
                  type="button"
                  onClick={toggleShowTranslation}
                  title={showTranslation ? translate("隐藏歌词译文") : translate("显示歌词译文")}
                  aria-label={showTranslation ? translate("隐藏歌词译文") : translate("显示歌词译文")}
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
                title={lyricsWindowVisible ? translate("关闭桌面歌词") : translate("开启桌面歌词")}
                aria-label={translate("桌面歌词开关")}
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

          <div className="flex items-center gap-0.5 pr-2">
            <button
              type="button"
              onClick={() => void windowMinimize()}
              aria-label={translate("最小化")}
              className="flex h-8 w-11 items-center justify-center rounded-lg text-white/80 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
            >
              <Minus className="h-[17px] w-[17px]" strokeWidth={2.2} />
            </button>
            <button
              type="button"
              onClick={() => void handleToggleMaximize()}
              aria-label={maximized ? translate("还原窗口") : translate("最大化")}
              className="flex h-8 w-11 items-center justify-center rounded-lg text-white/80 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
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
              aria-label={translate("关闭窗口")}
              className="flex h-8 w-11 items-center justify-center rounded-lg text-white/80 transition-colors duration-160 hover:bg-red-600/90 hover:text-white"
            >
              <X className="h-[17px] w-[17px]" strokeWidth={2.2} />
            </button>
          </div>
        </div>
      </div>

      {/* Bottom Frosted Lyrics Workbench Bar (replaces centered modal) */}
      <LyricsWorkbenchBar
        track={lyricsWorkbenchTrack}
        onClose={closeLyricsWorkbench}
      />

      {/* Rescrape Shared Lyrics Confirmation Dialog */}
      <ConfirmDialog
        open={rescrapeConfirmOpen}
        onClose={() => setRescrapeConfirmOpen(false)}
        onConfirm={() => void handleConfirmRescrape()}
        title={translate("重新刮削歌词")}
        description={translate("找到合适的歌词后，将替换本站共用的歌词。确定要重新刮削吗？")}
        confirmLabel={translate("确认重新刮削")}
        busy={lyricBusy}
      />
    </div>
  );
}
