import { AlertCircle, CheckCircle2, Info, X } from 'lucide-react';
import { useToastStore, type ToastKind } from '../../stores/toastStore';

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

export function ToastViewport() {
  const toasts = useToastStore((s) => s.toasts);
  const dismiss = useToastStore((s) => s.dismiss);

  if (toasts.length === 0) return null;

  return (
    <div className="pointer-events-none fixed bottom-[92px] left-1/2 z-[130] flex w-full max-w-[min(560px,92vw)] -translate-x-1/2 flex-col items-center gap-2">
      {toasts.map((toast) => {
        const Icon = KIND_ICON[toast.kind];
        return (
          <div
            key={toast.id}
            role={toast.kind === 'error' ? 'alert' : 'status'}
            className={`ft-bar-enter pointer-events-auto flex max-w-full items-center gap-2.5 rounded-full border bg-ft-popover px-4 py-2 text-ft-nav text-ft-primary shadow-ft-popover backdrop-blur-xl ${KIND_BORDER_CLASS[toast.kind]}`}
          >
            <Icon className={`h-4 w-4 shrink-0 ${KIND_ICON_CLASS[toast.kind]}`} />
            <span className="truncate">
              {toast.message}
              {toast.code ? (
                <span className="ml-1.5 text-ft-meta text-ft-muted">({toast.code})</span>
              ) : null}
            </span>
            <button
              type="button"
              aria-label="关闭提示"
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
