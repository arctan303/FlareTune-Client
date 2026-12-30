import { useEffect, useRef, useState } from 'react';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { AlertCircle, Loader2, X } from 'lucide-react';
import { ContextMenuHost } from './components/common/ContextMenuHost';
import { DesktopLyricsView } from './components/lyrics/DesktopLyricsView';
import { MiniPlayerView } from './components/mini/MiniPlayerView';
import { LibraryShell } from './components/shell/LibraryShell';
import { LoginView } from './components/shell/LoginView';
import { PlayerBar } from './components/shell/PlayerBar';
import { QueueDrawer } from './components/shell/QueueDrawer';
import { TitleBar } from './components/shell/TitleBar';
import { ImmersiveStage } from './components/stage/ImmersiveStage';
import { useGpuPowerSave } from './hooks/useGpuPowerSave';
import { useLyricsSyncBroadcaster } from './hooks/useLyricsSyncBroadcaster';
import { usePresence } from './hooks/usePresence';
import { updateFftBuffer } from './lib/fftBuffer';
import {
  audioGetState,
  isTauriRuntime,
  listenAudioFft,
  listenAudioState,
  listenLyricsWindowState,
  listenMediaKey,
  listenMiniWindowState,
  lyricsWindowGetState,
  miniWindowGetState,
  windowIsMaximized,
  windowStartResizeDragging,
} from './lib/ipc';
import { useAuthStore } from './stores/authStore';
import { useLibraryStore } from './stores/libraryStore';
import { usePlayerStore } from './stores/playerStore';
import { usePlaylistStore } from './stores/playlistStore';
import { useThemeStore } from './stores/themeStore';

type WindowKind = 'main' | 'lyrics' | 'mini';

function LyricsSyncBridge() {
  useLyricsSyncBroadcaster();
  return null;
}

function PlaybackErrorToast() {
  const status = usePlayerStore((s) => s.status);
  const error = usePlayerStore((s) => s.error);
  const [dismissedKey, setDismissedKey] = useState<string | null>(null);

  const errorKey =
    status === 'error' && error ? `${error.code}:${error.message}` : null;

  useEffect(() => {
    if (!errorKey) {
      setDismissedKey(null);
    }
  }, [errorKey]);

  if (!errorKey || errorKey === dismissedKey || !error) return null;

  return (
    <div
      role="alert"
      className="ft-popover-enter fixed bottom-[90px] left-1/2 z-[60] flex max-w-[min(560px,92vw)] -translate-x-1/2 items-center gap-2.5 rounded-full border border-rose-500/35 bg-ft-popover px-4 py-2 text-ft-nav text-ft-primary shadow-ft-popover backdrop-blur-xl"
    >
      <AlertCircle className="h-4 w-4 shrink-0 text-rose-400" />
      <span className="truncate">
        {error.message || '播放失败'}
        {error.code ? <span className="ml-1.5 text-ft-meta text-ft-muted">({error.code})</span> : null}
      </span>
      <button
        type="button"
        aria-label="关闭错误提示"
        onClick={() => setDismissedKey(errorKey)}
        className="ml-1 flex h-5 w-5 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
      >
        <X className="h-3.5 w-3.5" />
      </button>
    </div>
  );
}

function WindowResizeGrip() {
  const [maximized, setMaximized] = useState(false);

  useEffect(() => {
    let active = true;
    const sync = () => {
      void windowIsMaximized().then((next) => {
        if (active) setMaximized(next);
      });
    };
    sync();

    window.addEventListener('resize', sync);
    let unlistenResize: (() => void) | null = null;
    if (isTauriRuntime()) {
      void getCurrentWindow()
        .onResized(() => sync())
        .then((fn) => {
          if (!active) fn();
          else unlistenResize = fn;
        })
        .catch(() => {});
    }

    return () => {
      active = false;
      window.removeEventListener('resize', sync);
      unlistenResize?.();
    };
  }, []);

  if (maximized) return null;

  return (
    <div
      data-no-stage-open
      aria-hidden="true"
      title="拖动调整窗口大小"
      onClick={(e) => e.stopPropagation()}
      onMouseDown={(e) => {
        if (e.button !== 0) return;
        e.preventDefault();
        e.stopPropagation();
        void windowStartResizeDragging('SouthEast');
      }}
      className="fixed bottom-0 right-0 z-30 flex h-4 w-4 cursor-nwse-resize select-none items-end justify-end p-[3px] text-ft-muted/55 transition-colors hover:text-ft-secondary"
    >
      <svg viewBox="0 0 10 10" className="h-2.5 w-2.5" aria-hidden="true">
        <line x1="9" y1="1" x2="1" y2="9" stroke="currentColor" strokeWidth="1.2" strokeLinecap="round" />
        <line x1="9" y1="4.5" x2="4.5" y2="9" stroke="currentColor" strokeWidth="1.2" strokeLinecap="round" />
        <line x1="9" y1="8" x2="8" y2="9" stroke="currentColor" strokeWidth="1.2" strokeLinecap="round" />
      </svg>
    </div>
  );
}

function getWindowKind(): WindowKind {
  if (typeof window !== 'undefined') {
    if (window.location.hash.startsWith('#/lyrics')) return 'lyrics';
    if (window.location.hash.startsWith('#/mini')) return 'mini';
  }
  if (isTauriRuntime()) {
    try {
      const label = getCurrentWindow().label;
      if (label === 'lyrics') return 'lyrics';
      if (label === 'mini') return 'mini';
    } catch {
      return 'main';
    }
  }
  return 'main';
}

function MainWindowApp() {
  const initializing = useAuthStore((s) => s.initializing);
  const authenticated = useAuthStore((s) => s.authenticated);
  const initSession = useAuthStore((s) => s.initSession);

  const stageOpen = usePlayerStore((s) => s.stageOpen);
  const applyAudioState = usePlayerStore((s) => s.applyAudioState);
  const hydrateSessionPlayback = usePlayerStore((s) => s.hydrateSessionPlayback);
  const loadAllPlaylists = usePlaylistStore((s) => s.loadAll);
  const fetchSources = useLibraryStore((s) => s.fetchSources);

  const micaApplied = useThemeStore((s) => s.micaApplied);
  const initTheme = useThemeStore((s) => s.initTheme);
  const stagePresence = usePresence(authenticated && stageOpen, 320);
  const shellRef = useRef<HTMLDivElement | null>(null);

  // Prevent keyboard Tab focus penetration into the background shell while full-screen stage is open
  useEffect(() => {
    const el = shellRef.current as (HTMLDivElement & { inert?: boolean }) | null;
    if (el) {
      el.inert = stagePresence.mounted && !stagePresence.exiting;
    }
  }, [stagePresence.mounted, stagePresence.exiting]);

  // GPU/CPU power-saving hook (stops FFT + rAF when hidden/minimized/stage closed)
  const isStageActive = useGpuPowerSave();

  // Initialize tri-state theme (system/light/dark) + Windows 11 Mica sync
  useEffect(() => {
    return initTheme();
  }, [initTheme]);

  // Restore auth session, audio engine & companion window states
  useEffect(() => {
    void initSession();
    void audioGetState().then((st) => {
      if (st) applyAudioState(st);
    });
    void lyricsWindowGetState().then((st) => {
      usePlayerStore.getState().setLyricsWindowVisible(st.visible, st.clickThrough);
    });
    void miniWindowGetState().then((st) => {
      usePlayerStore.getState().setMiniWindowState(st.visible, st.expanded);
    });
  }, [initSession, applyAudioState]);

  // Hydrate account data once authenticated
  useEffect(() => {
    if (!authenticated) return;
    void Promise.allSettled([
      fetchSources(),
      loadAllPlaylists(),
      hydrateSessionPlayback(),
    ]);
  }, [authenticated, fetchSources, loadAllPlaylists, hydrateSessionPlayback]);

  // Periodic 1s ticker for 10s auto-admit & 30s valid-listen tracking while playing
  useEffect(() => {
    if (!authenticated) return;
    const timer = window.setInterval(() => {
      const st = usePlayerStore.getState();
      if (st.status === 'playing') {
        st.tickPlaybackTracking();
      }
    }, 1000);
    return () => window.clearInterval(timer);
  }, [authenticated]);

  // Subscribe to Rust Tauri events (`audio://state`, `audio://fft`, `native://media-key`, `lyrics://window-state`)
  useEffect(() => {
    let active = true;
    const unlisteners: Array<() => void> = [];

    const register = async () => {
      const u1 = await listenAudioState((ev) => {
        if (active) usePlayerStore.getState().applyAudioState(ev);
      });
      if (!active) {
        u1();
        return;
      }
      unlisteners.push(u1);

      const u2 = await listenAudioFft((ev) => {
        if (active) updateFftBuffer(ev);
      });
      if (!active) {
        u2();
        return;
      }
      unlisteners.push(u2);

      const u3 = await listenMediaKey((action) => {
        if (!active) return;
        const player = usePlayerStore.getState();
        switch (action) {
          case 'play_pause':
            void player.togglePlayPause();
            break;
          case 'play':
            if (player.status !== 'playing') void player.togglePlayPause();
            break;
          case 'pause':
          case 'stop':
            if (player.status === 'playing') void player.togglePlayPause();
            break;
          case 'next':
            void player.playNext(true);
            break;
          case 'prev':
            void player.playPrev();
            break;
        }
      });
      if (!active) {
        u3();
        return;
      }
      unlisteners.push(u3);

      const u4 = await listenLyricsWindowState((ev) => {
        if (active) {
          usePlayerStore.getState().setLyricsWindowVisible(ev.visible, ev.clickThrough);
        }
      });
      if (!active) {
        u4();
        return;
      }
      unlisteners.push(u4);

      const u5 = await listenMiniWindowState((ev) => {
        if (active) {
          usePlayerStore.getState().setMiniWindowState(ev.visible, ev.expanded);
        }
      });
      if (!active) {
        u5();
        return;
      }
      unlisteners.push(u5);
    };

    void register();

    return () => {
      active = false;
      for (const u of unlisteners) {
        u();
      }
    };
  }, []);

  return (
    <div
      className={`flex h-full w-full flex-col overflow-hidden text-ft-primary transition-colors duration-200 ${
        micaApplied ? 'bg-ft-base-mica' : 'bg-ft-base'
      }`}
    >
      <div
        ref={shellRef}
        aria-hidden={(stagePresence.mounted && !stagePresence.exiting) || undefined}
        className={`flex h-full w-full flex-col overflow-hidden ${
          stagePresence.mounted && !stagePresence.exiting ? 'pointer-events-none' : ''
        }`}
      >
        {initializing ? (
          <>
            <TitleBar />
            <div className="flex flex-1 items-center justify-center">
              <Loader2 className="h-5 w-5 animate-spin text-ft-secondary" />
            </div>
          </>
        ) : !authenticated ? (
          <>
            <TitleBar />
            <LoginView />
          </>
        ) : (
          <>
            <LibraryShell />
            <PlayerBar />
          </>
        )}
      </div>

      {/* Android Pad-style black dim scrim behind the rising full-screen player sheet (alpha 0 -> 0.36) */}
      {authenticated && stagePresence.mounted && (
        <div
          aria-hidden="true"
          className={`pointer-events-none fixed inset-0 z-[39] bg-black/35 will-change-[opacity] ${
            stagePresence.exiting ? 'ft-scrim-exit' : 'ft-scrim-enter'
          }`}
        />
      )}

      {authenticated && stagePresence.mounted && (
        <ImmersiveStage
          isActive={isStageActive || stagePresence.exiting}
          exiting={stagePresence.exiting}
        />
      )}

      {authenticated && <LyricsSyncBridge />}

      {authenticated && <PlaybackErrorToast />}

      {authenticated && <QueueDrawer />}

      {!stageOpen && <WindowResizeGrip />}

      <ContextMenuHost />
    </div>
  );
}

export default function App() {
  const kind = getWindowKind();
  if (kind === 'lyrics') return <DesktopLyricsView />;
  if (kind === 'mini') return <MiniPlayerView />;
  return <MainWindowApp />;
}
