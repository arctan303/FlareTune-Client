import { formatColon, useLocale, t as translate } from '../../i18n';
import type { ReactNode } from 'react';
import { AlertCircle, RefreshCw } from 'lucide-react';

export interface ErrorStateProps {
  /** Short headline, e.g. "推荐加载失败" */
  title?: string;
  /** Optional explanation / underlying message */
  description?: ReactNode;
  /** Retry callback; the retry button is hidden when omitted */
  onRetry?: () => void;
  retryLabel?: string;
  /** Compact single-row banner for section-level errors instead of a centered block */
  inline?: boolean;
  className?: string;
}

/**
 * Shared first-load failure state: announces via role="alert", explains what failed
 * and offers a retry action. Uses the ft design tokens for both dark/light themes.
 */
export function ErrorState({
  title = translate("加载失败"),
  description,
  onRetry,
  retryLabel = translate("重试"),
  inline = false,
  className = '',
}: ErrorStateProps) {
  useLocale();
  const retryButton = onRetry ? (
    <button
      type="button"
      onClick={onRetry}
      className="inline-flex shrink-0 items-center gap-1.5 rounded-full border border-ft-border-strong bg-ft-elevated px-3.5 py-1.5 text-ft-meta font-medium text-ft-primary transition-colors hover:bg-ft-active focus-visible:outline-none focus-visible:ring-2 focus-visible:ring-ft-focus"
    >
      <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
      <span>{retryLabel}</span>
    </button>
  ) : null;

  if (inline) {
    return (
      <div
        role="alert"
        className={`flex flex-wrap items-center justify-between gap-3 rounded-xl border border-ft-border bg-ft-surface px-4 py-2.5 text-ft-nav ${className}`}
      >
        <span className="flex min-w-0 items-center gap-2">
          <AlertCircle className="h-4 w-4 shrink-0 text-ft-danger" aria-hidden="true" />
          <span className="min-w-0">
            <span className="font-medium text-ft-primary">{title}</span>
            {description ? (
              <span className="text-ft-secondary">{formatColon()}{description}</span>
            ) : null}
          </span>
        </span>
        {retryButton}
      </div>
    );
  }

  return (
    <div
      role="alert"
      className={`flex flex-col items-center justify-center gap-2 rounded-xl border border-ft-border bg-ft-surface px-6 py-10 text-center ${className}`}
    >
      <AlertCircle className="h-7 w-7 text-ft-danger" aria-hidden="true" />
      <p className="text-ft-body font-medium text-ft-primary">{title}</p>
      {description ? (
        <p className="max-w-[420px] text-ft-meta text-ft-secondary">{description}</p>
      ) : null}
      {retryButton ? <div className="mt-2">{retryButton}</div> : null}
    </div>
  );
}

export default ErrorState;
