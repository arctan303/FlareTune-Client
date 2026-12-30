import { create } from 'zustand';
import { windowApplyMica } from '../lib/ipc';

export type ThemeMode = 'system' | 'light' | 'dark';
export type ResolvedTheme = 'light' | 'dark';

const STORAGE_KEY = 'flaretune.desktop.themeMode';

function readStoredMode(): ThemeMode {
  if (typeof window === 'undefined') return 'system';
  try {
    const raw = window.localStorage.getItem(STORAGE_KEY);
    if (raw === 'light' || raw === 'dark' || raw === 'system') {
      return raw;
    }
  } catch {
    // ignore storage errors
  }
  return 'system';
}

function getSystemTheme(): ResolvedTheme {
  if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
    return 'dark';
  }
  return window.matchMedia('(prefers-color-scheme: dark)').matches ? 'dark' : 'light';
}

export function resolveTheme(mode: ThemeMode): ResolvedTheme {
  return mode === 'system' ? getSystemTheme() : mode;
}

export function applyThemeToDom(resolved: ResolvedTheme): void {
  if (typeof document === 'undefined') return;
  const root = document.documentElement;
  root.setAttribute('data-theme', resolved);
  root.classList.toggle('dark', resolved === 'dark');
  root.style.colorScheme = resolved;
}

interface ThemeStoreState {
  mode: ThemeMode;
  resolved: ResolvedTheme;
  micaApplied: boolean;
  setMode: (mode: ThemeMode) => void;
  cycleMode: () => void;
  initTheme: () => () => void;
}

const initialMode = readStoredMode();
const initialResolved = resolveTheme(initialMode);

/** Prefer Mica on Windows 11; fall back to Acrylic when Mica is unavailable (e.g. Windows 10). */
function applyWindowVibrancy(
  resolved: ResolvedTheme,
  onResult: (applied: boolean) => void
): void {
  void windowApplyMica({ mode: 'mica', dark: resolved === 'dark' })
    .then((res) => {
      if (res.applied) {
        onResult(true);
        return;
      }
      return windowApplyMica({ mode: 'acrylic', dark: resolved === 'dark' }).then((fallback) =>
        onResult(fallback.applied)
      );
    })
    .catch(() => {
      onResult(false);
    });
}

export const useThemeStore = create<ThemeStoreState>((set, get) => ({
  mode: initialMode,
  resolved: initialResolved,
  micaApplied: false,

  setMode: (mode) => {
    try {
      window.localStorage.setItem(STORAGE_KEY, mode);
    } catch {
      // ignore storage errors
    }
    const resolved = resolveTheme(mode);
    applyThemeToDom(resolved);
    set({ mode, resolved });
    applyWindowVibrancy(resolved, (applied) => set({ micaApplied: applied }));
  },

  cycleMode: () => {
    const order: ThemeMode[] = ['system', 'light', 'dark'];
    const current = get().mode;
    const next = order[(order.indexOf(current) + 1) % order.length];
    get().setMode(next);
  },

  initTheme: () => {
    const mode = readStoredMode();
    const resolved = resolveTheme(mode);
    applyThemeToDom(resolved);
    set({ mode, resolved });

    applyWindowVibrancy(resolved, (applied) => set({ micaApplied: applied }));

    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') {
      return () => {};
    }

    const mql = window.matchMedia('(prefers-color-scheme: dark)');
    const handleChange = () => {
      const currentMode = get().mode;
      if (currentMode !== 'system') return;
      const nextResolved: ResolvedTheme = mql.matches ? 'dark' : 'light';
      applyThemeToDom(nextResolved);
      set({ resolved: nextResolved });
      applyWindowVibrancy(nextResolved, (applied) => set({ micaApplied: applied }));
    };

    mql.addEventListener('change', handleChange);
    return () => {
      mql.removeEventListener('change', handleChange);
    };
  },
}));
