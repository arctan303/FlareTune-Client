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
let toastSeq = 0;
const timers = new Map<string, ReturnType<typeof setTimeout>>();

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
    toastSeq += 1;
    const id = `toast-${Date.now().toString(36)}-${toastSeq}`;
    const item: ToastItem = {
      id,
      kind,
      message: text,
      code: opts?.code ?? null,
      durationMs: opts?.durationMs ?? DEFAULT_DURATION_MS[kind],
    };
    set((s) => ({ toasts: [...s.toasts, item].slice(-MAX_VISIBLE_TOASTS) }));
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
