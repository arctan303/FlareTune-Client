import React, { useEffect } from 'react';
import { Loader2, X } from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';

export interface ModalProps {
  open: boolean;
  onClose: () => void;
  title: string;
  subtitle?: React.ReactNode;
  maxWidthClassName?: string;
  zIndexClassName?: string;
  busy?: boolean;
  children?: React.ReactNode;
  footer?: React.ReactNode;
}

/**
 * Shared FlareTune Desktop modal dialog primitive.
 * Enforces `Design-Principles.md §4`:
 * - Bidirectional enter/exit transition (`usePresence`)
 * - Accessible `role="dialog"` / `aria-modal="true"` + Escape key (disabled when busy)
 * - Fixed top-right close button (`X`) in title row
 * - Consistent backdrop, radius, and surface elevation tokens
 */
export function Modal({
  open,
  onClose,
  title,
  subtitle,
  maxWidthClassName = 'max-w-md',
  zIndexClassName = 'z-[110]',
  busy = false,
  children,
  footer,
}: ModalProps) {
  const { mounted, exiting } = usePresence(open, 145);

  useEffect(() => {
    if (!open || busy) return;
    const onKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        e.stopPropagation();
        onClose();
      }
    };
    window.addEventListener('keydown', onKeyDown, true);
    return () => window.removeEventListener('keydown', onKeyDown, true);
  }, [open, busy, onClose]);

  if (!mounted) return null;

  return (
    <div
      className={`fixed inset-0 flex items-center justify-center bg-black/65 p-4 backdrop-blur-sm ${zIndexClassName} ${
        exiting ? 'ft-backdrop-exit pointer-events-none' : 'ft-backdrop-enter'
      }`}
      onClick={() => {
        if (!busy) onClose();
      }}
    >
      <div
        role="dialog"
        aria-modal="true"
        aria-label={title}
        onClick={(e) => e.stopPropagation()}
        className={`w-full ${maxWidthClassName} overflow-hidden rounded-2xl border border-ft-border-strong bg-ft-popover shadow-ft-popover backdrop-blur-2xl ${
          exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'
        }`}
      >
        <div className="flex items-start justify-between gap-3 border-b border-ft-border px-5 py-4">
          <div className="min-w-0">
            <h2 className="truncate text-ft-body font-semibold text-ft-primary">{title}</h2>
            {subtitle && (
              <div className="mt-1 text-ft-nav leading-relaxed text-ft-secondary">{subtitle}</div>
            )}
          </div>
          <button
            type="button"
            disabled={busy}
            onClick={onClose}
            aria-label="关闭"
            className="flex h-8 w-8 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-40"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {children && <div className="px-5 py-4">{children}</div>}

        {footer && (
          <div className="flex items-center justify-end gap-2.5 border-t border-ft-border px-5 py-3.5">
            {footer}
          </div>
        )}
      </div>
    </div>
  );
}

export interface ConfirmDialogProps {
  open: boolean;
  onClose: () => void;
  onConfirm: () => void;
  title: string;
  description: React.ReactNode;
  confirmLabel: string;
  cancelLabel?: string;
  danger?: boolean;
  busy?: boolean;
  error?: string | null;
}

/**
 * Shared confirmation dialog built on `Modal`.
 * Enforces Cancel-left / Confirm-right button order (`Design-Principles.md §4`).
 */
export function ConfirmDialog({
  open,
  onClose,
  onConfirm,
  title,
  description,
  confirmLabel,
  cancelLabel = '取消',
  danger = false,
  busy = false,
  error = null,
}: ConfirmDialogProps) {
  return (
    <Modal
      open={open}
      onClose={onClose}
      title={title}
      maxWidthClassName="max-w-sm"
      busy={busy}
      footer={
        <>
          <button
            type="button"
            disabled={busy}
            onClick={onClose}
            className="rounded-xl bg-ft-elevated px-4 py-2 text-ft-nav font-medium text-ft-primary transition-colors hover:bg-ft-active disabled:opacity-50"
          >
            {cancelLabel}
          </button>
          <button
            type="button"
            disabled={busy}
            onClick={onConfirm}
            className={`inline-flex items-center gap-1.5 rounded-xl px-4 py-2 text-ft-nav font-medium transition-colors disabled:opacity-50 ${
              danger
                ? 'bg-rose-500 text-white hover:bg-rose-600'
                : 'bg-ft-accent text-ft-accent-fg hover:bg-ft-accent-hover'
            }`}
          >
            {busy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
            <span>{confirmLabel}</span>
          </button>
        </>
      }
    >
      <div className="text-ft-nav leading-relaxed text-ft-secondary">{description}</div>
      {error && <p className="mt-2.5 text-ft-meta text-rose-400">{error}</p>}
    </Modal>
  );
}
