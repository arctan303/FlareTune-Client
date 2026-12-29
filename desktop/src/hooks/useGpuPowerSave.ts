import { useEffect } from 'react';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { isTauriRuntime } from '../lib/ipc';
import { usePlayerStore } from '../stores/playerStore';

/**
 * Strict GPU & CPU Power-Saving Hook:
 * - Monitors `document.visibilitychange`, browser focus/blur, and Tauri window focus/minimize state.
 * - Immediately disables Rust FFT emission (`audio_set_fft_enabled({ enabled: false })`)
 *   and pauses all stage `requestAnimationFrame` loops whenever the window is hidden,
 *   minimized, unfocused, or the immersive stage is closed.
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
      if (!document.hasFocus()) {
        setWindowActive(false);
        return;
      }
      if (isTauriRuntime()) {
        try {
          const minimized = await getCurrentWindow().isMinimized();
          if (disposed) return;
          if (minimized) {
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
    const onBlur = () => {
      setWindowActive(false);
    };

    document.addEventListener('visibilitychange', onVisibilityChange);
    window.addEventListener('focus', onFocus);
    window.addEventListener('blur', onBlur);

    let unlistenFocus: (() => void) | null = null;
    let unlistenResize: (() => void) | null = null;

    if (isTauriRuntime()) {
      const win = getCurrentWindow();
      void win
        .onFocusChanged(({ payload: focused }) => {
          if (disposed) return;
          if (!focused) {
            setWindowActive(false);
          } else {
            void evaluateActivity();
          }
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
      window.removeEventListener('blur', onBlur);
      unlistenFocus?.();
      unlistenResize?.();
      // Ensure FFT is turned off on unmount
      setWindowActive(false);
      void syncFftPowerState();
    };
  }, [setWindowActive, syncFftPowerState]);

  return windowActive && stageOpen;
}
