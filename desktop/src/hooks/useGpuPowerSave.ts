import { useEffect } from 'react';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { isTauriRuntime } from '../lib/ipc';
import { usePlayerStore } from '../stores/playerStore';

/**
 * GPU & CPU Power-Saving Hook:
 * - Monitors `document.visibilitychange` and Tauri window minimize/visibility state.
 * - Immediately disables Rust FFT emission (`audio_set_fft_enabled({ enabled: false })`)
 *   and pauses all stage `requestAnimationFrame` loops ONLY when the window is hidden,
 *   minimized, or the immersive stage is closed — NOT when unfocused while still visible.
 */
export function useGpuPowerSave(): boolean {
  const windowActive = usePlayerStore((s) => s.windowActive);
  const stageOpen = usePlayerStore((s) => s.stageOpen);
  const setWindowActive = usePlayerStore((s) => s.setWindowActive);
  const syncFftPowerState = usePlayerStore((s) => s.syncFftPowerState);

  useEffect(() => {
    let disposed = false;

    const evaluateActivity = async () => {
      if (disposed) return;
      if (document.hidden) {
        setWindowActive(false);
        return;
      }
      if (isTauriRuntime()) {
        try {
          const win = getCurrentWindow();
          const [minimized, visible] = await Promise.all([
            win.isMinimized(),
            win.isVisible(),
          ]);
          if (disposed) return;
          if (minimized || !visible) {
            setWindowActive(false);
            return;
          }
        } catch {
          // ignore
        }
      }
      setWindowActive(true);
    };

    const onVisibilityChange = () => {
      void evaluateActivity();
    };
    const onFocus = () => {
      void evaluateActivity();
    };

    document.addEventListener('visibilitychange', onVisibilityChange);
    window.addEventListener('focus', onFocus);

    let unlistenFocus: (() => void) | null = null;
    let unlistenResize: (() => void) | null = null;

    if (isTauriRuntime()) {
      const win = getCurrentWindow();
      void win
        .onFocusChanged(() => {
          if (disposed) return;
          void evaluateActivity();
        })
        .then((fn) => {
          if (disposed) fn();
          else unlistenFocus = fn;
        })
        .catch(() => {});

      void win
        .onResized(() => {
          void evaluateActivity();
        })
        .then((fn) => {
          if (disposed) fn();
          else unlistenResize = fn;
        })
        .catch(() => {});
    }

    void evaluateActivity();

    return () => {
      disposed = true;
      document.removeEventListener('visibilitychange', onVisibilityChange);
      window.removeEventListener('focus', onFocus);
      unlistenFocus?.();
      unlistenResize?.();
      // Ensure FFT is turned off on unmount
      setWindowActive(false);
      void syncFftPowerState();
    };
  }, [setWindowActive, syncFftPowerState]);

  return windowActive && stageOpen;
}
