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
  const [stageMounted, setStageMounted] = useState(false);
  const [stageVisible, setStageVisible] = useState(false);
  const stageUnmountTimerRef = useRef<number | null>(null);
  const shellRef = useRef<HTMLDivElement | null>(null);

  // Interruptible Android Pad wide-sheet mount/unmount lifecycle (420ms slide-up / 340ms slide-down, releases GPU when closed)
  useEffect(() => {
    if (stageUnmountTimerRef.current !== null) {
      window.clearTimeout(stageUnmountTimerRef.current);
      stageUnmountTimerRef.current = null;
    }

    if (authenticated && stageOpen) {
      setStageMounted(true);
      let raf2 = 0;
      const raf1 = requestAnimationFrame(() => {
        raf2 = requestAnimationFrame(() => setStageVisible(true));
      });
      return () => {
        cancelAnimationFrame(raf1);
        if (raf2) cancelAnimationFrame(raf2);
      };
    }

    setStageVisible(false);
    stageUnmountTimerRef.current = window.setTimeout(() => {
      setStageMounted(false);
      stageUnmountTimerRef.current = null;
    }, 370);

    return () => {
      if (stageUnmountTimerRef.current !== null) {
        window.clearTimeout(stageUnmountTimerRef.current);
        stageUnmountTimerRef.current = null;
      }
    };
  }, [authenticated, stageOpen]);

  // Prevent keyboard Tab focus penetration into the background shell while full-screen stage is open
  useEffect(() => {
    const el = shellRef.current as (HTMLDivElement & { inert?: boolean }) | null;
    if (el) {
      el.inert = stageVisible;
    }
  }, [stageVisible]);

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
        aria-hidden={stageVisible || undefined}
        className={`flex h-full w-full flex-col overflow-hidden ${
          stageVisible ? 'pointer-events-none' : ''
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
      {authenticated && stageMounted && (
        <div
          aria-hidden="true"
          className={`pointer-events-none fixed inset-0 z-[39] bg-black/35 transition-opacity will-change-[opacity] ${
            stageVisible
              ? 'duration-[420ms] ease-[cubic-bezier(0.22,1,0.36,1)] opacity-100'
              : 'duration-[340ms] ease-[cubic-bezier(0.32,0.72,0,1)] opacity-0'
          }`}
        />
      )}

      {authenticated && stageMounted && (
        <ImmersiveStage isActive={isStageActive} visible={stageVisible} />
      )}

      {authenticated && <LyricsSyncBridge />}

      {authenticated && <PlaybackErrorToast />}

      {authenticated && <QueueDrawer />}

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
