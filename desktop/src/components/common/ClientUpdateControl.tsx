import { ExternalLink, Loader2 } from 'lucide-react';
import { t as translate, useLocale } from '../../i18n';
import { clientDownloadUrlForLocale } from '../../core/versionCompat';
import { openExternalUrl } from '../../lib/ipc';
import { useUpdateStore } from '../../stores/updateStore';

interface Props {
  /** `settings` aligns as a standard settings row; `footer` sits quietly outside the login card. */
  variant?: 'settings' | 'footer';
}

/**
 * Manual "Check for updates" control backed by the official mirror (with GitHub
 * windows-v* fallback inside clientUpdate). Works without signing in or reaching
 * the user's self-hosted server. Opens the unified update modal when a newer
 * release is found.
 */
export function ClientUpdateControl({ variant = 'settings' }: Props) {
  const locale = useLocale();
  const checking = useUpdateStore((s) => s.checking);
  const result = useUpdateStore((s) => s.result);
  const checkForUpdates = useUpdateStore((s) => s.checkForUpdates);
  const openModal = useUpdateStore((s) => s.openModal);

  const currentVersion = typeof __APP_VERSION__ === 'string' ? __APP_VERSION__ : '0.0.0';
  const downloadUrl = clientDownloadUrlForLocale(locale);

  const hasUpdate = Boolean(result && !checking && result.status === 'update_available' && result.latest);
  const hasFailed = Boolean(result && !checking && result.status === 'failed');

  const statusText =
    result && !checking
      ? result.status === 'update_available' && result.latest
        ? translate('发现新版本 {version}', { version: result.latest.version })
        : result.status === 'up_to_date'
          ? translate('当前已是最新版本')
          : translate('检查更新失败，请检查网络后重试')
      : null;

  if (variant === 'footer') {
    return (
      <div className="mt-4 space-y-2 px-1">
        <div className="flex items-center justify-between gap-3 text-ft-meta text-ft-muted">
          <span className="tabular-nums">FlareTune {currentVersion}</span>
          <button
            type="button"
            onClick={() => void checkForUpdates({ openDialogOnUpdate: true })}
            disabled={checking}
            className="inline-flex items-center gap-1.5 rounded-md px-2 py-1 text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary disabled:opacity-60"
          >
            {checking && <Loader2 className="h-3 w-3 animate-spin" aria-hidden="true" />}
            <span>{checking ? translate('正在检查更新…') : translate('检查更新')}</span>
          </button>
        </div>

        {statusText && (
          <div className="flex flex-wrap items-center justify-between gap-2 text-ft-meta">
            <span className="text-ft-secondary">{statusText}</span>
            {hasUpdate && (
              <button
                type="button"
                onClick={openModal}
                className="inline-flex items-center gap-1 font-medium text-ft-primary underline decoration-ft-border-strong underline-offset-2 hover:bg-ft-hover"
              >
                <span>{translate('查看更新')}</span>
              </button>
            )}
            {hasFailed && (
              <button
                type="button"
                onClick={() => void openExternalUrl(downloadUrl)}
                className="inline-flex items-center gap-1 text-ft-primary underline decoration-ft-border-strong underline-offset-2 hover:bg-ft-hover"
              >
                <span>{translate('前往下载页')}</span>
                <ExternalLink className="h-3 w-3" aria-hidden="true" />
              </button>
            )}
          </div>
        )}
      </div>
    );
  }

  return (
    <div className="space-y-2">
      <div className="flex items-center justify-between gap-4">
        <span className="text-ft-nav text-ft-secondary">
          {statusText ?? translate('检查更新')}
        </span>
        <div className="flex shrink-0 items-center gap-2">
          {hasUpdate && (
            <button
              type="button"
              onClick={openModal}
              className="inline-flex items-center gap-1 rounded-lg bg-ft-accent px-3 py-1.5 text-ft-meta font-medium text-ft-accent-fg transition-colors hover:bg-ft-accent-hover"
            >
              <span>{translate('查看更新')}</span>
            </button>
          )}
          {hasFailed && (
            <button
              type="button"
              onClick={() => void openExternalUrl(downloadUrl)}
              className="inline-flex items-center gap-1 rounded-md px-2 py-1 text-ft-meta text-ft-primary underline decoration-ft-border-strong underline-offset-2 transition-colors hover:bg-ft-hover"
            >
              <span>{translate('前往下载页')}</span>
              <ExternalLink className="h-3 w-3" aria-hidden="true" />
            </button>
          )}
          <button
            type="button"
            onClick={() => void checkForUpdates({ openDialogOnUpdate: true })}
            disabled={checking}
            className="inline-flex items-center gap-1.5 rounded-lg border border-ft-border-strong bg-ft-surface px-3 py-1.5 text-ft-meta font-medium text-ft-primary transition-colors hover:bg-ft-hover disabled:opacity-60"
          >
            {checking && <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />}
            <span>{checking ? translate('正在检查更新…') : translate('检查更新')}</span>
          </button>
        </div>
      </div>
    </div>
  );
}
