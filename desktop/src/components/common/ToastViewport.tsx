import { t as translate, useLocale } from '../../i18n';
import { useEffect, useRef, useState } from 'react';
import { AlertCircle, CheckCircle2, Info, X } from 'lucide-react';
import {
  resolveToastParams,
  useToastStore,
  type ToastItem,
  type ToastKind,
} from '../../stores/toastStore';

const KIND_ICON: Record<ToastKind, typeof Info> = {
  info: Info,
  success: CheckCircle2,
  error: AlertCircle,
};

const KIND_ICON_CLASS: Record<ToastKind, string> = {
  info: 'text-ft-secondary',
  success: 'text-ft-success',
  error: 'text-ft-danger',
};

const KIND_BORDER_CLASS: Record<ToastKind, string> = {
  info: 'border-ft-border',
  success: 'border-ft-success/35',
  error: 'border-ft-danger/35',
};

const TOAST_EXIT_MS = 145;

export function ToastViewport() {
  useLocale(); // Repaint visible toasts when the UI language changes.
  const toasts = useToastStore((s) => s.toasts);
  const dismiss = useToastStore((s) => s.dismiss);

  const [exitingToasts, setExitingToasts] = useState<ToastItem[]>([]);
  const prevToastsRef = useRef<ToastItem[]>(toasts);
  const exitTimersRef = useRef<Map<string, number>>(new Map());

  useEffect(() => {
    const activeIds = new Set(toasts.map((t) => t.id));
    const removed = prevToastsRef.current.filter((t) => !activeIds.has(t.id));
    prevToastsRef.current = toasts;

    if (removed.length === 0) return;

    setExitingToasts((prev) => {
      const existingIds = new Set(prev.map((t) => t.id));
      const additions = removed.filter((t) => !existingIds.has(t.id));
      return additions.length > 0 ? [...prev, ...additions] : prev;
    });

    for (const item of removed) {
      if (exitTimersRef.current.has(item.id)) continue;
      const timerId = window.setTimeout(() => {
        exitTimersRef.current.delete(item.id);
        setExitingToasts((prev) => prev.filter((t) => t.id !== item.id));
      }, TOAST_EXIT_MS);
      exitTimersRef.current.set(item.id, timerId);
    }
  }, [toasts]);

  useEffect(() => {
    const timers = exitTimersRef.current;
    return () => {
      for (const timerId of timers.values()) {
        window.clearTimeout(timerId);
      }
      timers.clear();
    };
  }, []);

  const activeIds = new Set(toasts.map((t) => t.id));
  const rendered: Array<{ toast: ToastItem; exiting: boolean }> = [
    ...exitingToasts
      .filter((t) => !activeIds.has(t.id))
      .map((toast) => ({ toast, exiting: true })),
    ...toasts.map((toast) => ({ toast, exiting: false })),
  ];

  if (rendered.length === 0) return null;

  return (
    <div className="pointer-events-none fixed bottom-[92px] left-1/2 z-[130] flex w-full max-w-[min(560px,92vw)] -translate-x-1/2 flex-col items-center gap-2">
      {rendered.map(({ toast, exiting }) => {
        const Icon = KIND_ICON[toast.kind];
        return (
          <div
            key={toast.id}
            role={exiting ? undefined : toast.kind === 'error' ? 'alert' : 'status'}
            aria-hidden={exiting || undefined}
            className={`flex max-w-full items-center gap-2.5 rounded-full border bg-ft-popover px-4 py-2 text-ft-nav text-ft-primary shadow-ft-popover backdrop-blur-xl ${
              exiting ? 'ft-bar-exit pointer-events-none' : 'ft-bar-enter pointer-events-auto'
            } ${KIND_BORDER_CLASS[toast.kind]}`}
          >
            <Icon className={`h-4 w-4 shrink-0 ${KIND_ICON_CLASS[toast.kind]}`} />
            <span className="truncate" title={toast.code ?? undefined}>
              {toast.messageKey
                ? translate(toast.messageKey, resolveToastParams(toast))
                : toast.message}
            </span>
            <button
              type="button"
              tabIndex={exiting ? -1 : 0}
              aria-label={translate("关闭提示")}
              onClick={() => dismiss(toast.id)}
              className="ml-1 flex h-5 w-5 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
            >
              <X className="h-3.5 w-3.5" />
            </button>
          </div>
        );
      })}
    </div>
  );
}
