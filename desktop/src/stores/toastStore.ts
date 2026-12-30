import { create } from 'zustand';

export type ToastKind = 'info' | 'success' | 'error';

export interface ToastItem {
  id: string;
  kind: ToastKind;
  message: string;
  code?: string | null;
  durationMs: number;
}

export interface ToastOptions {
  code?: string | null;
  durationMs?: number;
}

interface ToastState {
  toasts: ToastItem[];
  push: (kind: ToastKind, message: string, opts?: ToastOptions) => string;
  dismiss: (id: string) => void;
  clear: () => void;
}

const DEFAULT_DURATION_MS: Record<ToastKind, number> = {
  info: 3200,
  success: 2600,
  error: 6000,
};

const MAX_VISIBLE_TOASTS = 4;
const DEDUPE_WINDOW_MS = 1500;
let toastSeq = 0;
const timers = new Map<string, ReturnType<typeof setTimeout>>();
/** Recently shown toasts keyed by kind + message + code, used to collapse bursts. */
const recentToasts = new Map<string, { id: string; at: number }>();

function dedupeKey(kind: ToastKind, message: string, code: string | null): string {
  return `${kind}\u0000${message}\u0000${code ?? ''}`;
}

function clearTimer(id: string) {
  const timer = timers.get(id);
  if (timer !== undefined) {
    clearTimeout(timer);
    timers.delete(id);
  }
}

export const useToastStore = create<ToastState>((set, get) => ({
  toasts: [],
  push: (kind, message, opts) => {
    const trimmed = message.trim();
    const text = trimmed || (kind === 'error' ? '操作失败，请重试' : '');
    if (!text) return '';
    const code = opts?.code ?? null;
    const now = Date.now();
    for (const [key, entry] of recentToasts) {
      if (now - entry.at >= DEDUPE_WINDOW_MS) recentToasts.delete(key);
    }
    const key = dedupeKey(kind, text, code);
    const recent = recentToasts.get(key);
    if (
      recent &&
      now - recent.at < DEDUPE_WINDOW_MS &&
      get().toasts.some((t) => t.id === recent.id)
    ) {
      return recent.id;
    }
    toastSeq += 1;
    const id = `toast-${now.toString(36)}-${toastSeq}`;
    const item: ToastItem = {
      id,
      kind,
      message: text,
      code,
      durationMs: opts?.durationMs ?? DEFAULT_DURATION_MS[kind],
    };
    recentToasts.set(key, { id, at: now });
    const current = get().toasts;
    const next = [...current, item];
    const overflow = next.slice(0, Math.max(0, next.length - MAX_VISIBLE_TOASTS));
    for (const evicted of overflow) {
      // Evicted toasts are no longer visible: clear their timers so they do not linger.
      clearTimer(evicted.id);
    }
    set({ toasts: next.slice(-MAX_VISIBLE_TOASTS) });
    if (item.durationMs > 0) {
      timers.set(
        id,
        setTimeout(() => {
          timers.delete(id);
          get().dismiss(id);
        }, item.durationMs)
      );
    }
    return id;
  },
  dismiss: (id) => {
    clearTimer(id);
    set((s) => ({ toasts: s.toasts.filter((t) => t.id !== id) }));
  },
  clear: () => {
    for (const id of [...timers.keys()]) clearTimer(id);
    recentToasts.clear();
    set({ toasts: [] });
  },
}));

export function showToast(kind: ToastKind, message: string, opts?: ToastOptions): string {
  return useToastStore.getState().push(kind, message, opts);
}

/** Reports an operation failure through the single error channel. */
export function toastError(err: unknown, fallback = '操作失败，请重试'): string {
  const candidate = err as { message?: unknown; code?: unknown } | null;
  const message =
    candidate && typeof candidate.message === 'string' && candidate.message.trim()
      ? candidate.message
      : fallback;
  const code = candidate && typeof candidate.code === 'string' ? candidate.code : null;
  return showToast('error', message, { code });
}
