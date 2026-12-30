import { useLocale, t as translate, useT } from '../../i18n';
import { useCallback, useEffect, useRef, type ReactNode } from 'react';
import { createPortal } from 'react-dom';
import { Loader2, X } from 'lucide-react';
import { usePresence } from '../../hooks/usePresence';

export interface ModalProps {
  open: boolean;
  onClose: () => void;
  title?: ReactNode;
  description?: ReactNode;
  ariaLabel?: string;
  children?: ReactNode;
  footer?: ReactNode;
  maxWidthClassName?: string;
  busy?: boolean;
  hideCloseButton?: boolean;
  /** Replaces the default dialog panel styling (presence animation is still appended). */
  panelClassName?: string;
  /** Stacking order utility class; defaults to z-[90]. */
  zIndexClassName?: string;
  /** Class applied to the children wrapper (e.g. flex layout for full-height dialogs). */
  bodyClassName?: string;
}

const FOCUSABLE_SELECTOR =
  'a[href], button:not([disabled]), textarea:not([disabled]), input:not([disabled]), select:not([disabled]), [tabindex]:not([tabindex="-1"])';

function getFocusable(container: HTMLElement): HTMLElement[] {
  return Array.from(container.querySelectorAll<HTMLElement>(FOCUSABLE_SELECTOR)).filter(
    (el) => !el.hasAttribute('disabled') && el.getAttribute('aria-hidden') !== 'true'
  );
}

/**
 * Shared modal primitive: bidirectional presence, Escape to close, focus trap,
 * initial focus on open and focus restore on close.
 */
export function Modal({
  open,
  onClose,
  title,
  description,
  ariaLabel,
  children,
  footer,
  maxWidthClassName = 'max-w-lg',
  busy = false,
  hideCloseButton = false,
  panelClassName,
  zIndexClassName = 'z-[90]',
  bodyClassName,
}: ModalProps) {
  const translate = useT();
  const { mounted, exiting } = usePresence(open, 145);
  const dialogRef = useRef<HTMLDivElement | null>(null);
  const bodyRef = useRef<HTMLDivElement | null>(null);
  const footerRef = useRef<HTMLDivElement | null>(null);
  const previousFocusRef = useRef<HTMLElement | null>(null);

  useEffect(() => {
    if (!open) return;
    previousFocusRef.current =
      document.activeElement instanceof HTMLElement ? document.activeElement : null;
    return () => {
      const prev = previousFocusRef.current;
      previousFocusRef.current = null;
      if (prev && document.contains(prev)) prev.focus({ preventScroll: true });
    };
  }, [open]);

  useEffect(() => {
    if (!mounted || exiting) return;
    const node = dialogRef.current;
    if (!node) return;
    const bodyItems = bodyRef.current ? getFocusable(bodyRef.current) : [];
    const footerItems = footerRef.current ? getFocusable(footerRef.current) : [];
    const target = bodyItems[0] ?? footerItems[0] ?? getFocusable(node)[0] ?? node;
    target.focus({ preventScroll: true });
  }, [mounted, exiting]);

  const handleKeyDown = useCallback(
    (e: KeyboardEvent) => {
      if (!open) return;
      if (e.key === 'Escape') {
        if (busy) return;
        e.preventDefault();
        e.stopPropagation();
        onClose();
        return;
      }
      if (e.key !== 'Tab') return;
      const node = dialogRef.current;
      if (!node) return;
      const items = getFocusable(node);
      if (items.length === 0) {
        e.preventDefault();
        node.focus();
        return;
      }
      const first = items[0];
      const last = items[items.length - 1];
      const active = document.activeElement;
      if (e.shiftKey) {
        if (active === first || active === node) {
          e.preventDefault();
          last.focus();
        }
      } else if (active === last) {
        e.preventDefault();
        first.focus();
      }
    },
    [open, busy, onClose]
  );

  useEffect(() => {
    if (!open) return;
    window.addEventListener('keydown', handleKeyDown, true);
    return () => window.removeEventListener('keydown', handleKeyDown, true);
  }, [open, handleKeyDown]);

  if (!mounted) return null;

  const content = (
    <div
      className={`fixed inset-0 ${zIndexClassName} flex items-center justify-center p-4 ${
        exiting ? 'pointer-events-none' : 'pointer-events-auto'
      }`}
      role="presentation"
    >
      <div
        aria-hidden="true"
        onClick={() => {
          if (!busy) onClose();
        }}
        className={`absolute inset-0 bg-ft-overlay ${
          exiting ? 'ft-backdrop-exit' : 'ft-backdrop-enter'
        }`}
      />
      <div
        ref={dialogRef}
        role="dialog"
        aria-modal="true"
        data-ft-modal="true"
        aria-label={ariaLabel ?? (typeof title === 'string' ? title : undefined)}
        tabIndex={-1}
        className={`${
          panelClassName ??
          `relative w-full ${maxWidthClassName} rounded-2xl border border-ft-border bg-ft-popover p-5 text-ft-primary shadow-ft-popover outline-none backdrop-blur-xl`
        } ${exiting ? 'ft-dialog-exit' : 'ft-dialog-enter'}`}
      >
        {(title || !hideCloseButton) && (
          <div className="mb-3 flex items-start justify-between gap-3">
            <div className="min-w-0">
              {title ? (
                <h2 className="truncate text-ft-section font-medium text-ft-primary">{title}</h2>
              ) : null}
              {description ? (
                <p className="mt-1 text-ft-body text-ft-secondary">{description}</p>
              ) : null}
            </div>
            {!hideCloseButton && (
              <button
                type="button"
                onClick={onClose}
                disabled={busy}
                aria-label={translate("关闭")}
                className="flex h-7 w-7 shrink-0 items-center justify-center rounded-full text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-40"
              >
                <X className="h-4 w-4" />
              </button>
            )}
          </div>
        )}
        {children ? (
          <div ref={bodyRef} className={bodyClassName}>
            {children}
          </div>
        ) : null}
        {footer ? (
          <div ref={footerRef} className="mt-5 flex items-center justify-end gap-2">
            {footer}
          </div>
        ) : null}
      </div>
    </div>
  );

  return typeof document !== 'undefined' ? createPortal(content, document.body) : content;
}

export interface ConfirmDialogProps {
  open: boolean;
  onClose: () => void;
  onConfirm: () => void;
  title: string;
  description?: ReactNode;
  confirmLabel?: string;
  cancelLabel?: string;
  danger?: boolean;
  busy?: boolean;
}

/** Destructive / explicit confirmation dialog (cancel left, confirm right). */
export function ConfirmDialog({
  open,
  onClose,
  onConfirm,
  title,
  description,
  confirmLabel = translate("确认"),
  cancelLabel = translate("取消"),
  danger = false,
  busy = false,
}: ConfirmDialogProps) {
  useLocale();
  return (
    <Modal
      open={open}
      onClose={onClose}
      title={title}
      description={description}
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
                ? 'bg-ft-danger text-ft-danger-fg hover:bg-ft-danger-hover'
                : 'bg-ft-accent text-ft-accent-fg hover:bg-ft-accent-hover'
            }`}
          >
            {busy && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
            <span>{confirmLabel}</span>
          </button>
        </>
      }
    />
  );
}
