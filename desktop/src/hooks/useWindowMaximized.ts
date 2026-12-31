import { useEffect, useState } from 'react';
import { getCurrentWindow } from '@tauri-apps/api/window';
import { isTauriRuntime, windowIsMaximized } from '../lib/ipc';

/**
 * Tracks whether the current window is maximized, keeping in sync with native
 * resize events (Win+Up, Snap, double-click on drag region) as well as buttons.
 */
export function useWindowMaximized(): [boolean, (next: boolean) => void] {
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
    let unlisten: (() => void) | null = null;
    if (isTauriRuntime()) {
      void getCurrentWindow()
        .onResized(() => sync())
        .then((fn) => {
          if (!active) fn();
          else unlisten = fn;
        })
        .catch(() => {
          // window listener is best-effort outside Tauri
        });
    }

    return () => {
      active = false;
      window.removeEventListener('resize', sync);
      unlisten?.();
    };
  }, []);

  return [maximized, setMaximized];
}
