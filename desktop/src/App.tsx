import { t as translate, useLocale } from './i18n';
import { localizeError } from './i18n/errorMessages';
import { useEffect, useRef, useState } from 'react';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { Loader2 } from 'lucide-react';
import { ClientUpdateModal } from './components/common/ClientUpdateModal';
import { ContextMenuHost, openContextMenu } from './components/common/ContextMenuHost';
import { ErrorBoundary } from './components/common/ErrorBoundary';
import { ShortcutsHelpDialog } from './components/common/ShortcutsHelpDialog';
import { ToastViewport } from './components/common/ToastViewport';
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
import { useWindowMaximized } from './hooks/useWindowMaximized';
import { updateFftBuffer } from './lib/fftBuffer';
import { pushNativeUiStrings } from './lib/nativeStrings';
import { routeGlobalShortcut, SEEK_STEP_SECONDS, VOLUME_STEP } from './core/shortcuts';
import {
  audioGetState,
  isTauriRuntime,
  listenAudioFft,
  listenAudioState,
  listenGoogleCallback,
  listenLyricsWindowState,
  listenMediaKey,
  listenMediaSeek,
  listenMediaSeekBy,
  listenMediaVolume,
  listenMiniWindowState,
  listenOpenLyricsSettings,
  listenShortcutStatus,
  lyricsWindowGetState,
  miniWindowGetState,
  takeFailedShortcuts,
  takeGoogleCallback,
  windowShowMain,
  windowStartResizeDragging,
} from './lib/ipc';
import { loadBrowsingSnapshot } from './lib/browsingSnapshot';
import { persistCurrentBrowsingSnapshot } from './lib/refreshCoordinator';
import { useAuthStore } from './stores/authStore';
import { useLanguageStore } from './stores/languageStore';
import { useLibraryStore } from './stores/libraryStore';
import { useNavStore } from './stores/navStore';
import { usePlayerStore } from './stores/playerStore';
import { usePlaylistStore } from './stores/playlistStore';
import { useSleepTimerStore } from './stores/sleepTimerStore';
import { useThemeStore } from './stores/themeStore';
import { showToast } from './stores/toastStore';

type WindowKind = 'main' | 'lyrics' | 'mini';

function LyricsSyncBridge() {
  useLyricsSyncBroadcaster();
  return null;
}

function PlaybackErrorBridge() {
  const status = usePlayerStore((s) => s.status);
  const error = usePlayerStore((s) => s.error);
  const lastKeyRef = useRef<string | null>(null);

  useEffect(() => {
    const key = status === 'error' && error ? `${error.code ?? ''}:${error.message ?? ''}` : null;
    if (!key) {
      lastKeyRef.current = null;
      return;
    }
    if (lastKeyRef.current === key) return;
    lastKeyRef.current = key;
    const localized = localizeError({
      code: error?.code ?? undefined,
      message: error?.message ?? undefined,
    });
    showToast('error', localized.messageKey, {
      code: localized.code,
      params: localized.params,
    });
  }, [status, error]);

  return null;
}

function WindowResizeGrip() {
  const [maximized] = useWindowMaximized();

  if (maximized) return null;

  return (
    <div
      data-no-stage-open
      aria-hidden="true"
      title={translate("拖动调整窗口大小")}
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
        <line
          x1="9"
          y1="1"
          x2="1"
          y2="9"
          stroke="currentColor"
          strokeWidth="1.2"
          strokeLinecap="round"
        />
        <line
          x1="9"
          y1="4.5"
          x2="4.5"
          y2="9"
          stroke="currentColor"
          strokeWidth="1.2"
          strokeLinecap="round"
        />
        <line
          x1="9"
          y1="8"
          x2="8"
          y2="9"
          stroke="currentColor"
          strokeWidth="1.2"
          strokeLinecap="round"
        />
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
  const mustChangePassword = useAuthStore((s) => s.mustChangePassword);
  const initSession = useAuthStore((s) => s.initSession);
  const sessionReady = authenticated && !mustChangePassword;

  const stageOpen = usePlayerStore((s) => s.stageOpen);
  const applyAudioState = usePlayerStore((s) => s.applyAudioState);
  const hydrateSessionPlayback = usePlayerStore((s) => s.hydrateSessionPlayback);
  const loadAllPlaylists = usePlaylistStore((s) => s.loadAll);
  const fetchSources = useLibraryStore((s) => s.fetchSources);

  const micaApplied = useThemeStore((s) => s.micaApplied);
  const initTheme = useThemeStore((s) => s.initTheme);
  const stagePresence = usePresence(sessionReady && stageOpen, 320);
  const shellRef = useRef<HTMLDivElement | null>(null);
  const [shortcutsHelpOpen, setShortcutsHelpOpen] = useState(false);

  // Prevent keyboard Tab focus penetration into the background shell while full-screen stage is open
  useEffect(() => {
    const el = shellRef.current as (HTMLDivElement & { inert?: boolean }) | null;
    if (el) {
      el.inert = stagePresence.mounted && !stagePresence.exiting;
    }
  }, [stagePresence.mounted, stagePresence.exiting]);

  // GPU/CPU power-saving hook (stops FFT + rAF when hidden/minimized/stage closed)
  const isStageActive = useGpuPowerSave();

  // Global playback & app keyboard shortcuts (browser contextmenu / F5 / F12 / Ctrl+R
  // suppression lives at the App root so all 3 windows are covered).
  useEffect(() => {
    const onKeyDown = (e: KeyboardEvent) => {
      const hasOpenModal = Boolean(document.querySelector('[data-ft-modal="true"]'));
      const action = routeGlobalShortcut(e, { hasOpenModal });
      if (!action) return;
      if (action === 'open-search') return; // TitleBar owns search focus
      // The full-screen stage has its own Space handler (it also reveals controls).
      if (action === 'toggle-play' && usePlayerStore.getState().stageOpen) return;
      const auth = useAuthStore.getState();
      if (!auth.authenticated || auth.mustChangePassword) return;
      if (action === 'toggle-shortcuts-help') {
        e.preventDefault();
        setShortcutsHelpOpen((open) => !open);
        return;
      }
      const player = usePlayerStore.getState();
      switch (action) {
        // Playback transport actions have obvious on-screen landing (player bar, lyrics,
        // now-playing state), so they stay silent; only feedback without a visual anchor
        // (volume percentage, favorite toggle) raises a toast.
        case 'toggle-play': {
          e.preventDefault();
          void player.togglePlayPause();
          break;
        }
        case 'next':
          e.preventDefault();
          void player.playNext(true);
          break;
        case 'prev':
          e.preventDefault();
          void player.playPrev();
          break;
        case 'seek-backward': {
          e.preventDefault();
          const target = Math.max(0, player.getInterpolatedPositionSec() - SEEK_STEP_SECONDS);
          void player.seek(target);
          break;
        }
        case 'seek-forward': {
          e.preventDefault();
          const target = player.getInterpolatedPositionSec() + SEEK_STEP_SECONDS;
          void player.seek(target);
          break;
        }
        case 'volume-up': {
          e.preventDefault();
          const next = Math.min(1, Math.round((player.volume + VOLUME_STEP) * 10) / 10);
          void player.setVolume(next);
          showToast('info', "音量：{p0}%", {
            params: { p0: Math.round(next * 100) },
            durationMs: 1200,
          });
          break;
        }
        case 'volume-down': {
          e.preventDefault();
          const next = Math.max(0, Math.round((player.volume - VOLUME_STEP) * 10) / 10);
          void player.setVolume(next);
          showToast('info', "音量：{p0}%", {
            params: { p0: Math.round(next * 100) },
            durationMs: 1200,
          });
          break;
        }
        case 'toggle-stage':
          e.preventDefault();
          player.setStageOpen(!player.stageOpen);
          break;
        case 'toggle-favorite': {
          e.preventDefault();
          const current = player.track;
          if (!current) break;
          void usePlaylistStore
            .getState()
            .toggleFavorite(current.id)
            .then((fav) => {
              showToast('success', fav ? '已收藏' : '已取消收藏', { durationMs: 1500 });
            });
          break;
        }
        default:
          break;
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => {
      window.removeEventListener('keydown', onKeyDown, true);
    };
  }, []);

  // Initialize tri-state theme (system/light/dark) + Windows 11 Mica sync
  useEffect(() => {
    return initTheme();
  }, [initTheme]);

  // Restore auth session, audio engine & companion window states
  useEffect(() => {
    // Main window starts hidden to avoid a first-frame flash; reveal once React is mounted.
    void windowShowMain();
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

  // Google OAuth deep-link callback (`flaretune://auth/google/callback?...`)
  useEffect(() => {
    let active = true;
    let unlisten: (() => void) | null = null;
    const checkPending = () => {
      if (!active) return;
      void takeGoogleCallback().then((url) => {
        if (url && active) {
          void useAuthStore.getState().completeGoogleLogin(url);
        }
      });
    };
    const onFocus = () => {
      if (useAuthStore.getState().googleAwaiting) {
        checkPending();
      }
    };
    void listenGoogleCallback(checkPending).then((fn) => {
      if (active) unlisten = fn;
      else fn();
    });
    // A cold start launched by the deep link carries the callback URL in argv.
    checkPending();
    window.addEventListener('focus', onFocus);
    return () => {
      active = false;
      window.removeEventListener('focus', onFocus);
      unlisten?.();
    };
  }, []);

  // Cross-window jump: desktop lyrics gear button opens Settings -> Desktop Lyrics
  useEffect(() => {
    if (!sessionReady) return;
    let active = true;
    let unlisten: (() => void) | null = null;
    void listenOpenLyricsSettings(() => {
      if (!active) return;
      useNavStore.getState().setPrimaryTab('settings');
      requestAnimationFrame(() => {
        window.setTimeout(() => {
          document
            .getElementById('settings-desktop-lyrics')
            ?.scrollIntoView({ behavior: 'smooth', block: 'start' });
        }, 80);
      });
    }).then((fn) => {
      if (active) unlisten = fn;
      else fn();
    });
    return () => {
      active = false;
      unlisten?.();
    };
  }, [sessionReady]);

  const authBaseUrl = useAuthStore((s) => s.baseUrl);
  const authAccountId = useAuthStore((s) => s.user?.accountId ?? null);

  // Synchronously hydrate local browsing snapshot before fetching live data,
  // and persist updated snapshot on a debounced schedule while signed in.
  useEffect(() => {
    if (!sessionReady) return;
    if (authBaseUrl && authAccountId) {
      const snapshot = loadBrowsingSnapshot(authBaseUrl, authAccountId);
      if (snapshot) {
        useLibraryStore.getState().hydrateFromSnapshot(snapshot);
        usePlaylistStore.getState().hydrateFromSnapshot(snapshot);
      }
    }
    void Promise.allSettled([fetchSources(), loadAllPlaylists(), hydrateSessionPlayback()]);

    let timer: number | null = null;
    const schedulePersist = () => {
      if (timer !== null) window.clearTimeout(timer);
      timer = window.setTimeout(() => {
        timer = null;
        persistCurrentBrowsingSnapshot();
      }, 500);
    };
    const unsubLib = useLibraryStore.subscribe(schedulePersist);
    const unsubPl = usePlaylistStore.subscribe(schedulePersist);
    return () => {
      if (timer !== null) window.clearTimeout(timer);
      unsubLib();
      unsubPl();
    };
  }, [sessionReady, authBaseUrl, authAccountId, fetchSources, loadAllPlaylists, hydrateSessionPlayback]);

  // Reset dependent stores if an optimistically-started session expires in background.
  const prevSessionReadyRef = useRef(false);
  useEffect(() => {
    if (prevSessionReadyRef.current && !sessionReady) {
      usePlayerStore.getState().resetSessionState();
      useLibraryStore.getState().reset();
      useNavStore.getState().reset();
      usePlaylistStore.getState().reset();
    }
    prevSessionReadyRef.current = sessionReady;
  }, [sessionReady]);

  // Periodic 1s ticker for 10s auto-admit & 30s valid-listen tracking while playing
  useEffect(() => {
    if (!sessionReady) return;
    const timer = window.setInterval(() => {
      const st = usePlayerStore.getState();
      if (st.status === 'playing') {
        st.tickPlaybackTracking();
      }
      if (useSleepTimerStore.getState().tick()) {
        const player = usePlayerStore.getState();
        if (player.status === 'playing') {
          void player.togglePlayPause();
          showToast('info', "定时关闭已暂停播放");
        }
      }
    }, 1000);
    return () => window.clearInterval(timer);
  }, [sessionReady]);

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

      const u6 = await listenMediaSeek((positionSec) => {
        if (active) void usePlayerStore.getState().seek(positionSec);
      });
      if (!active) {
        u6();
        return;
      }
      unlisteners.push(u6);

      const u7 = await listenMediaSeekBy((deltaSec) => {
        if (!active) return;
        const player = usePlayerStore.getState();
        const target = player.getInterpolatedPositionSec() + deltaSec;
        void player.seek(Math.max(0, target));
      });
      if (!active) {
        u7();
        return;
      }
      unlisteners.push(u7);

      const u8 = await listenMediaVolume((volume) => {
        if (active) void usePlayerStore.getState().setVolume(volume);
      });
      if (!active) {
        u8();
        return;
      }
      unlisteners.push(u8);

      const u9 = await listenShortcutStatus((failed) => {
        if (!active || failed.length === 0) return;
        showToast('error', "全局快捷键被占用：{p0}", {
          paramLists: { p0: failed },
          durationMs: 8000,
        });
      });
      if (!active) {
        u9();
        return;
      }
      unlisteners.push(u9);

      void takeFailedShortcuts().then((failed) => {
        if (!active || failed.length === 0) return;
        showToast('error', "全局快捷键被占用：{p0}", {
          paramLists: { p0: failed },
          durationMs: 8000,
        });
      });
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
      data-mica={micaApplied ? 'true' : undefined}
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
        ) : !sessionReady ? (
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
      {sessionReady && stagePresence.mounted && (
        <div
          aria-hidden="true"
          className={`pointer-events-none fixed inset-0 z-[39] bg-black/35 will-change-[opacity] ${
            stagePresence.exiting ? 'ft-scrim-exit' : 'ft-scrim-enter'
          }`}
        />
      )}

      {sessionReady && stagePresence.mounted && (
        <ImmersiveStage
          isActive={isStageActive || stagePresence.exiting}
          exiting={stagePresence.exiting}
        />
      )}

      {sessionReady && <LyricsSyncBridge />}

      <PlaybackErrorBridge />

      <ToastViewport />

      {sessionReady && <QueueDrawer />}

      {!stageOpen && <WindowResizeGrip />}

      <ContextMenuHost />

      <ShortcutsHelpDialog open={shortcutsHelpOpen} onClose={() => setShortcutsHelpOpen(false)} />
      <ClientUpdateModal />
    </div>
  );
}

export default function App() {
  const kind = getWindowKind();
  const locale = useLocale();
  const initLanguage = useLanguageStore((s) => s.initLanguage);
  useEffect(() => initLanguage(), [initLanguage]);
  useEffect(() => {
    if (kind === 'main') void pushNativeUiStrings();
  }, [kind, locale]);

  // Suppress the WebView2 browser context menu and browser accelerators across all windows
  // (main, mini, lyrics). Editable fields in the main window get a compact edit menu.
  useEffect(() => {
    const onContextMenu = (e: MouseEvent) => {
      const target = e.target as HTMLElement | null;
      const editable = target instanceof HTMLInputElement || target instanceof HTMLTextAreaElement;
      if (editable && kind === 'main') {
        e.preventDefault();
        const input = target as HTMLInputElement | HTMLTextAreaElement;
        const hasSelection =
          input.selectionStart !== null &&
          input.selectionEnd !== null &&
          input.selectionStart !== input.selectionEnd;
        openContextMenu(
          e.clientX,
          e.clientY,
          [
            {
              id: 'cut',
              label: translate("剪切"),
              disabled: !hasSelection || input.readOnly || input.disabled,
              onSelect: () => document.execCommand('cut'),
            },
            {
              id: 'copy',
              label: translate("复制"),
              disabled: !hasSelection,
              onSelect: () => document.execCommand('copy'),
            },
            {
              id: 'paste',
              label: translate("粘贴"),
              disabled: input.readOnly || input.disabled,
              onSelect: () => document.execCommand('paste'),
            },
            {
              id: 'select-all',
              label: translate("全选"),
              onSelect: () => input.select(),
            },
          ],
          { ariaLabelKey: "编辑菜单" }
        );
        return;
      }
      e.preventDefault();
    };
    const onKeyDown = (e: KeyboardEvent) => {
      const key = e.key.toLowerCase();
      if (key === 'f5' || key === 'f12') {
        e.preventDefault();
        return;
      }
      if (e.ctrlKey && e.shiftKey && (key === 'i' || key === 'j' || key === 'c')) {
        e.preventDefault();
        return;
      }
      if (e.ctrlKey && !e.altKey && (key === 'r' || key === 'p' || key === 's' || key === 'u')) {
        e.preventDefault();
      }
    };
    document.addEventListener('contextmenu', onContextMenu);
    window.addEventListener('keydown', onKeyDown, true);
    return () => {
      document.removeEventListener('contextmenu', onContextMenu);
      window.removeEventListener('keydown', onKeyDown, true);
    };
  }, [kind]);

  return (
    <ErrorBoundary>
      {kind === 'lyrics' ? (
        <>
          <DesktopLyricsView />
          <ToastViewport />
        </>
      ) : kind === 'mini' ? (
        <>
          <MiniPlayerView />
          <ToastViewport />
        </>
      ) : (
        <MainWindowApp />
      )}
    </ErrorBoundary>
  );
}
