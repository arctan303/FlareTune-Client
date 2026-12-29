import { useCallback, useEffect, useMemo, useRef, useState } from 'react';
import {
  ChevronDown,
  Disc3,
  FileText,
  Info,
  ListMusic,
  ListPlus,
  Loader2,
  Minimize2,
  Minus,
  Pause,
  Play,
  RefreshCw,
  Repeat,
  Repeat1,
  Shuffle,
  SkipBack,
  SkipForward,
  Sparkles,
  Square,
  Star,
  Subtitles,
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
import { useNavStore } from '../../stores/navStore';
import { usePlayerStore } from '../../stores/playerStore';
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

export function ImmersiveStage({ isActive, visible = true }: ImmersiveStageProps) {
  const stageMode = usePlayerStore((s) => s.stageMode);
  const setStageMode = usePlayerStore((s) => s.setStageMode);
  const setStageOpen = usePlayerStore((s) => s.setStageOpen);
  const status = usePlayerStore((s) => s.status);
  const durationSec = usePlayerStore((s) => s.durationSec);
  const track = usePlayerStore((s) => s.track);
  const volume = usePlayerStore((s) => s.volume);
  const muted = usePlayerStore((s) => s.muted);
  const playMode = usePlayerStore((s) => s.playMode);
  const queueLength = usePlayerStore((s) => s.queue.length);
  const lyricsWindowVisible = usePlayerStore((s) => s.lyricsWindowVisible);
  const toggleLyricsWindow = usePlayerStore((s) => s.toggleLyricsWindow);
  const togglePlayPause = usePlayerStore((s) => s.togglePlayPause);
  const playNext = usePlayerStore((s) => s.playNext);
  const playPrev = usePlayerStore((s) => s.playPrev);
  const seek = usePlayerStore((s) => s.seek);
  const setVolume = usePlayerStore((s) => s.setVolume);
  const toggleMute = usePlayerStore((s) => s.toggleMute);
  const cyclePlayMode = usePlayerStore((s) => s.cyclePlayMode);
  const loadLyricsForTrack = usePlayerStore((s) => s.loadLyricsForTrack);
  const applyLyricsUpdate = usePlayerStore((s) => s.applyLyricsUpdate);
  const getInterpolatedPositionSec = usePlayerStore((s) => s.getInterpolatedPositionSec);

  const queueDrawerOpen = useNavStore((s) => s.queueDrawerOpen);
  const toggleQueueDrawer = useNavStore((s) => s.toggleQueueDrawer);
  const openLyricsWorkbench = useNavStore((s) => s.openLyricsWorkbench);
  const openTrackInfo = useNavStore((s) => s.openTrackInfo);
  const openAddToPlaylist = useNavStore((s) => s.openAddToPlaylist);

  const isFav = usePlaylistStore((s) => (track ? s.favoriteIds.has(track.id) : false));
  const toggleFavorite = usePlaylistStore((s) => s.toggleFavorite);

  const isClassic = stageMode === 'fluid';
  const { mounted: vinylMounted } = usePresence(stageMode === 'vinyl', 220);

  const [controlsVisible, setControlsVisible] = useState(true);
  const [maximized, setMaximized] = useState(false);
  const [moreMenuOpen, setMoreMenuOpen] = useState(false);
  const [rescrapeConfirmOpen, setRescrapeConfirmOpen] = useState(false);
  const [lyricBusy, setLyricBusy] = useState(false);
  const [displayPos, setDisplayPos] = useState(0);
  const [draggingPos, setDraggingPos] = useState<number | null>(null);
  const [starPopNonce, setStarPopNonce] = useState(0);
  const hideTimerRef = useRef<number | null>(null);
  const keepControlsVisibleRef = useRef(false);
  keepControlsVisibleRef.current =
    isClassic || moreMenuOpen || draggingPos !== null || queueDrawerOpen || rescrapeConfirmOpen;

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
    if (isClassic || moreMenuOpen || queueDrawerOpen || rescrapeConfirmOpen) {
      setControlsVisible(true);
      if (hideTimerRef.current !== null) {
        window.clearTimeout(hideTimerRef.current);
        hideTimerRef.current = null;
      }
    } else {
      revealControls();
    }
  }, [isClassic, moreMenuOpen, queueDrawerOpen, rescrapeConfirmOpen, revealControls]);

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

  // Progress readout only needed here for Vinyl3D mode's bottom bar (FluidLyricsStage drives its own)
  useEffect(() => {
    if (isClassic) return;
    setDisplayPos(getInterpolatedPositionSec());
    if (!isActive || status !== 'playing') return;

    let rafId: number | null = null;
    const tick = () => {
      setDisplayPos(getInterpolatedPositionSec());
      rafId = requestAnimationFrame(tick);
    };
    rafId = requestAnimationFrame(tick);
    return () => {
      if (rafId !== null) cancelAnimationFrame(rafId);
    };
  }, [isActive, isClassic, status, track?.id, getInterpolatedPositionSec]);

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

  const moreMenuItems = useMemo<CascadeMenuItem[]>(() => {
    return [
      {
        id: 'add-to-playlist',
        label: '加入歌单',
        icon: <ListPlus className="h-4 w-4" />,
        disabled: !track,
        onSelect: () => {
          if (track) openAddToPlaylist([track]);
        },
      },
      {
        id: 'track-info',
        label: '歌曲信息',
        icon: <Info className="h-4 w-4" />,
        disabled: !track,
        onSelect: () => {
          if (track) openTrackInfo(track);
        },
      },
      {
        id: 'lyrics-tools',
        label: '歌词工具',
        icon: <FileText className="h-4 w-4" />,
        dividerBefore: true,
        disabled: !track,
        children: [
          {
            id: 'lyrics-refresh',
            label: '刷新歌词',
            icon: <RefreshCw className="h-4 w-4" />,
            disabled: !track || lyricBusy,
            onSelect: () => {
              void handleRefreshLyrics();
            },
          },
          {
            id: 'lyrics-rescrape',
            label: '重新刮削',
            icon: <Sparkles className="h-4 w-4" />,
            disabled: !track || lyricBusy,
            onSelect: () => {
              setRescrapeConfirmOpen(true);
            },
          },
          {
            id: 'lyrics-workbench',
            label: '歌词工作台',
            icon: <FileText className="h-4 w-4" />,
            dividerBefore: true,
            disabled: !track,
            onSelect: () => {
              if (track) openLyricsWorkbench(track);
            },
          },
        ],
      },
      {
        id: 'desktop-lyrics',
        label: lyricsWindowVisible ? '关闭桌面歌词' : '开启桌面歌词',
        icon: <Subtitles className="h-4 w-4" />,
        dividerBefore: true,
        checked: lyricsWindowVisible,
        onSelect: () => {
          void toggleLyricsWindow();
        },
      },
    ];
  }, [
    handleRefreshLyrics,
    lyricBusy,
    lyricsWindowVisible,
    openAddToPlaylist,
    openLyricsWorkbench,
    openTrackInfo,
    toggleLyricsWindow,
    track,
  ]);

  const effectivePos = draggingPos ?? displayPos;
  const maxDuration = durationSec > 0 ? durationSec : track?.duration ?? 0;

  return (
    <div
      onMouseMove={!isClassic ? revealControls : undefined}
      onMouseDown={!isClassic ? revealControls : undefined}
      className={`fixed inset-0 z-40 flex flex-col bg-zinc-950 transition-[opacity,transform] will-change-[opacity,transform] ${
        visible
          ? 'pointer-events-auto duration-[280ms] ease-[cubic-bezier(0.22,1,0.36,1)] translate-y-0 scale-100 opacity-100'
          : 'pointer-events-none duration-[220ms] ease-[cubic-bezier(0.4,0,1,1)] translate-y-12 scale-[0.98] opacity-0'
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

      {/* Top Bar: Always visible & minimalist in Classic mode; auto-fading in 3D Vinyl mode */}
      <div
        data-tauri-drag-region
        onDoubleClick={(e) => {
          if (e.target === e.currentTarget) {
            void handleToggleMaximize();
          }
        }}
        className={`absolute left-0 right-0 top-0 z-20 flex h-14 items-center justify-between pl-6 pr-0 transition-[opacity,transform] duration-[220ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
          isClassic || controlsVisible
            ? 'translate-y-0 opacity-100'
            : 'pointer-events-none -translate-y-2 opacity-0'
        }`}
      >
        <button
          type="button"
          onClick={() => setStageOpen(false)}
          title="退出全屏播放器"
          aria-label="退出全屏播放器"
          className="flex h-9 w-9 items-center justify-center rounded-full bg-white/[0.08] text-white/80 backdrop-blur-xl ring-1 ring-white/[0.1] transition-colors duration-160 hover:bg-white/[0.16] hover:text-white"
        >
          <ChevronDown className="h-5 w-5" />
        </button>

        {/* Dual Mode Switcher (soft frosted glass pill with sliding backdrop, centered) */}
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

        {/* Right: Single Desktop Lyrics Toggle + Native Windows Controls (no duplicate buttons) */}
        <div className="flex h-full items-center">
          <div className="flex items-center pr-2">
            <button
              type="button"
              onClick={() => void toggleLyricsWindow()}
              title={lyricsWindowVisible ? '关闭桌面歌词' : '开启桌面歌词'}
              aria-label="桌面歌词开关"
              aria-pressed={lyricsWindowVisible}
              className={`flex h-8 w-8 items-center justify-center rounded-full backdrop-blur-xl ring-1 transition-colors duration-160 ${
                lyricsWindowVisible
                  ? 'bg-white/[0.22] text-white ring-white/[0.18]'
                  : 'bg-white/[0.08] text-white/75 ring-white/[0.1] hover:bg-white/[0.16] hover:text-white'
              }`}
            >
              <Subtitles className="h-4 w-4" />
            </button>
          </div>

          <div className="mx-1 h-4 w-px bg-white/15" aria-hidden="true" />

          <div className="flex h-full items-center">
            <button
              type="button"
              onClick={() => void windowMinimize()}
              aria-label="最小化"
              className="flex h-full w-11 items-center justify-center text-white/70 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
            >
              <Minus className="h-3.5 w-3.5" />
            </button>
            <button
              type="button"
              onClick={() => void handleToggleMaximize()}
              aria-label={maximized ? '还原窗口' : '最大化'}
              className="flex h-full w-11 items-center justify-center text-white/70 transition-colors duration-160 hover:bg-white/[0.1] hover:text-white"
            >
              {maximized ? <Minimize2 className="h-3 w-3" /> : <Square className="h-3 w-3" />}
            </button>
            <button
              type="button"
              onClick={() => void windowClose()}
              aria-label="关闭窗口"
              className="flex h-full w-11 items-center justify-center text-white/70 transition-colors duration-160 hover:bg-red-600/90 hover:text-white"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        </div>
      </div>

      {/* Bottom Auto-Fading Controls: Reserved ONLY for 3D Vinyl mode (Classic mode integrates controls in left column) */}
      {!isClassic && (
        <div
          className={`absolute bottom-0 left-0 right-0 z-20 flex flex-col items-center gap-3 bg-gradient-to-t from-black/75 via-black/35 to-transparent px-10 pb-6 pt-10 transition-[opacity,transform] duration-[240ms] ease-[cubic-bezier(0.22,1,0.36,1)] ${
            controlsVisible
              ? 'translate-y-0 opacity-100'
              : 'pointer-events-none translate-y-3 opacity-0'
          }`}
        >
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
              onChange={(v) => setDraggingPos(v)}
              onCommit={(v) => {
                setDraggingPos(null);
                void seek(v);
              }}
              className="flex-1"
              trackBgClassName="bg-white/20"
              fillClassName="bg-white/95"
            />
            <span className="w-10 tabular-nums text-xs text-white/70">
              {formatTime(maxDuration)}
            </span>
          </div>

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
