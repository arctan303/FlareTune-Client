import { create } from 'zustand';
import { formatList, t } from '../i18n';
import { localizeError } from '../i18n/errorMessages';
import { GENERIC_ERROR_KEY } from '../i18n/keys';
import type { MessageKey } from '../i18n';

export type ToastKind = 'info' | 'success' | 'error';

export interface ToastItem {
  id: string;
  kind: ToastKind;
  message: string;
  messageKey?: MessageKey;
  params?: Record<string, string | number>;
  /** Parameter values that are themselves MessageKeys and must be translated at render time. */
  paramKeys?: Record<string, MessageKey>;
  /** Parameter values formatted as a locale-aware list at render time. */
  paramLists?: Record<string, string[]>;
  code?: string | null;
  durationMs: number;
}

export interface ToastOptions {
  code?: string | null;
  params?: Record<string, string | number>;
  paramKeys?: Record<string, MessageKey>;
  paramLists?: Record<string, string[]>;
  durationMs?: number;
}

/** Resolve literal and message-key parameters for rendering in the active locale. */
export function resolveToastParams(
  toast: Pick<ToastItem, 'params' | 'paramKeys' | 'paramLists'>
): Record<string, string | number> | undefined {
  if (!toast.params && !toast.paramKeys && !toast.paramLists) return undefined;
  const resolved: Record<string, string | number> = { ...toast.params };
  if (toast.paramKeys) {
    for (const [name, key] of Object.entries(toast.paramKeys)) {
      resolved[name] = t(key);
    }
  }
  if (toast.paramLists) {
    for (const [name, items] of Object.entries(toast.paramLists)) {
      resolved[name] = formatList(items);
    }
  }
  return resolved;
}

interface ToastState {
  toasts: ToastItem[];
  push: (kind: ToastKind, message: MessageKey, opts?: ToastOptions) => string;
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
/** Recently shown toasts keyed by kind + messageKey + code, used to collapse bursts. */
const recentToasts = new Map<string, { id: string; at: number }>();

function dedupeKey(
  kind: ToastKind,
  message: MessageKey,
  code: string | null,
  params?: Record<string, string | number>,
  paramKeys?: Record<string, MessageKey>,
  paramLists?: Record<string, string[]>
): string {
  return `${kind}\u0000${message}\u0000${code ?? ''}\u0000${JSON.stringify(params ?? null)}\u0000${JSON.stringify(paramKeys ?? null)}\u0000${JSON.stringify(paramLists ?? null)}`;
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
    const messageKey = (trimmed || (kind === 'error' ? GENERIC_ERROR_KEY : '')) as MessageKey | '';
    if (!messageKey) return '';
    const params = opts?.params;
    const paramKeys = opts?.paramKeys;
    const paramLists = opts?.paramLists;
    const text = t(messageKey, resolveToastParams({ params, paramKeys, paramLists }));
    const code = opts?.code ?? null;
    const now = Date.now();
    for (const [key, entry] of recentToasts) {
      if (now - entry.at >= DEDUPE_WINDOW_MS) recentToasts.delete(key);
    }
    const key = dedupeKey(kind, messageKey, code, params, paramKeys, paramLists);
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
      messageKey,
      params,
      paramKeys,
      paramLists,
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

export function showToast(kind: ToastKind, message: MessageKey, opts?: ToastOptions): string {
  return useToastStore.getState().push(kind, message, opts);
}

/** Reports an operation failure through the single localized error channel. */
export function toastError(err: unknown, fallback: MessageKey = GENERIC_ERROR_KEY): string {
  const candidate = err as { message?: unknown; code?: unknown; status?: unknown } | null;
  const localized = localizeError({
    code: typeof candidate?.code === 'string' ? candidate.code : undefined,
    message: typeof candidate?.message === 'string' ? candidate.message : undefined,
    status: typeof candidate?.status === 'number' ? candidate.status : undefined,
  });
  const useFallback = localized.messageKey === GENERIC_ERROR_KEY;
  return showToast('error', useFallback ? fallback : localized.messageKey, {
    code: localized.code,
    params: localized.params,
  });
}
