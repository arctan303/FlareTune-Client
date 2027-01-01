import { AlertCircle, CheckCircle2, Download, ExternalLink, Loader2, RefreshCw } from 'lucide-react';
import { pickAssetForInstallKind, selectReleaseNotesForLocale } from '../../core/clientUpdate';
import { clientDownloadUrlForLocale } from '../../core/versionCompat';
import { useLocale, useT } from '../../i18n';
import { openExternalUrl } from '../../lib/ipc';
import { isUpdaterBusyPhase, useUpdateStore } from '../../stores/updateStore';
import { Modal } from './Modal';

function formatBytesMb(bytes: number): string {
  const mb = bytes / (1024 * 1024);
  return `${mb.toFixed(mb >= 100 ? 0 : 1)} MB`;
}

/**
 * Unified Windows Tier-2 update modal.
 * Shows version transition, locale-matched release notes (zh -> zh, non-zh -> en fallback),
 * detected edition (NSIS installer vs portable ZIP), verified download progress,
 * and one-click install / restart-and-replace with browser download page fallback.
 */
export function ClientUpdateModal() {
  const locale = useLocale();
  const translate = useT();
  const open = useUpdateStore((s) => s.modalOpen);
  const result = useUpdateStore((s) => s.result);
  const installKind = useUpdateStore((s) => s.installKind);
  const downloadPhase = useUpdateStore((s) => s.downloadPhase);
  const progress = useUpdateStore((s) => s.progress);
  const errorMessage = useUpdateStore((s) => s.errorMessage);
  const closeModal = useUpdateStore((s) => s.closeModal);
  const startDownload = useUpdateStore((s) => s.startDownload);
  const installUpdate = useUpdateStore((s) => s.installUpdate);

  const latest = result?.latest ?? null;
  const currentVersion =
    result?.currentVersion ?? (typeof __APP_VERSION__ === 'string' ? __APP_VERSION__ : '0.0.0');
  const busy = isUpdaterBusyPhase(downloadPhase);
  const asset = pickAssetForInstallKind(latest, installKind);
  const notes = selectReleaseNotesForLocale(latest, locale);
  const downloadPageUrl = clientDownloadUrlForLocale(locale);

  const editionLabel =
    installKind === 'portable' ? translate('便携版（ZIP）') : translate('安装版（NSIS）');

  const totalBytes = progress?.total && progress.total > 0 ? progress.total : asset?.size || null;
  const loadedBytes = progress?.loaded ?? 0;
  const percent =
    totalBytes && totalBytes > 0
      ? Math.min(100, Math.max(0, Math.round((loadedBytes / totalBytes) * 100)))
      : null;

  const stageLabel =
    downloadPhase === 'downloading'
      ? translate('正在下载更新包…')
      : downloadPhase === 'verifying'
        ? translate('正在校验文件完整性…')
        : downloadPhase === 'extracting'
          ? translate('正在解压更新包…')
          : downloadPhase === 'ready'
            ? translate('校验通过，可立即更新')
            : downloadPhase === 'installing'
              ? installKind === 'portable'
                ? translate('正在准备重启更新…')
                : translate('正在启动安装程序…')
              : null;

  return (
    <Modal
      open={open && Boolean(latest)}
      onClose={closeModal}
      title={
        latest ? translate('发现新版本 {version}', { version: latest.version }) : undefined
      }
      maxWidthClassName="max-w-lg"
      busy={busy}
      footer={
        <div className="flex w-full flex-wrap items-center justify-between gap-2">
          <button
            type="button"
            onClick={() => void openExternalUrl(downloadPageUrl)}
            className="inline-flex items-center gap-1.5 rounded-lg px-2 py-1.5 text-ft-meta text-ft-secondary transition-colors hover:bg-ft-hover hover:text-ft-primary"
          >
            <span>{translate('在浏览器中打开下载页')}</span>
            <ExternalLink className="h-3.5 w-3.5" aria-hidden="true" />
          </button>

          <div className="flex items-center gap-2">
            <button
              type="button"
              disabled={busy}
              onClick={closeModal}
              className="rounded-xl bg-ft-elevated px-4 py-2 text-ft-nav font-medium text-ft-primary transition-colors hover:bg-ft-active disabled:opacity-50"
            >
              {translate('取消')}
            </button>

            {asset ? (
              downloadPhase === 'ready' ? (
                <button
                  type="button"
                  onClick={() => void installUpdate()}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-ft-accent px-4 py-2 text-ft-nav font-medium text-ft-accent-fg transition-colors hover:bg-ft-accent-hover"
                >
                  <RefreshCw className="h-3.5 w-3.5" aria-hidden="true" />
                  <span>
                    {installKind === 'portable'
                      ? translate('重启并更新')
                      : translate('立即安装')}
                  </span>
                </button>
              ) : (
                <button
                  type="button"
                  disabled={busy}
                  onClick={() => void startDownload()}
                  className="inline-flex items-center gap-1.5 rounded-xl bg-ft-accent px-4 py-2 text-ft-nav font-medium text-ft-accent-fg transition-colors hover:bg-ft-accent-hover disabled:opacity-60"
                >
                  {busy ? (
                    <Loader2 className="h-3.5 w-3.5 animate-spin" aria-hidden="true" />
                  ) : (
                    <Download className="h-3.5 w-3.5" aria-hidden="true" />
                  )}
                  <span>
                    {downloadPhase === 'error' ? translate('重试') : translate('下载并校验')}
                  </span>
                </button>
              )
            ) : null}
          </div>
        </div>
      }
    >
      {latest && (
        <div className="space-y-3.5">
          <div className="flex flex-wrap items-center justify-between gap-2 rounded-xl border border-ft-border bg-ft-surface px-3.5 py-2.5 text-ft-meta">
            <div className="flex items-center gap-2 font-medium text-ft-primary tabular-nums">
              <span className="text-ft-secondary">{currentVersion}</span>
              <span aria-hidden="true" className="text-ft-muted">
                →
              </span>
              <span>{latest.version}</span>
            </div>
            <div className="flex items-center gap-1.5 text-ft-secondary">
              <span className="text-ft-muted">{translate('当前运行形态')}</span>
              <span className="rounded-md bg-ft-elevated px-2 py-0.5 font-medium text-ft-primary">
                {editionLabel}
              </span>
            </div>
          </div>

          <div className="max-h-56 overflow-y-auto rounded-xl border border-ft-border bg-ft-surface/60 px-3.5 py-3 text-ft-body leading-relaxed text-ft-secondary whitespace-pre-wrap break-words">
            {notes || translate('暂无更新日志')}
          </div>

          {!asset && (
            <div
              role="status"
              className="flex items-start gap-2 rounded-xl border border-ft-border bg-ft-surface px-3 py-2.5 text-ft-meta text-ft-secondary"
            >
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0 text-ft-primary" aria-hidden="true" />
              <span className="min-w-0 break-words">
                {translate('此版本暂不支持应用内自动更新，请前往下载页手动获取。')}
              </span>
            </div>
          )}

          {stageLabel && (
            <div className="space-y-2 rounded-xl border border-ft-border bg-ft-surface px-3.5 py-2.5">
              <div className="flex items-center justify-between gap-2 text-ft-meta">
                <span className="inline-flex items-center gap-1.5 font-medium text-ft-primary">
                  {downloadPhase === 'ready' ? (
                    <CheckCircle2 className="h-3.5 w-3.5 text-emerald-500" aria-hidden="true" />
                  ) : (
                    <Loader2 className="h-3.5 w-3.5 animate-spin text-ft-primary" aria-hidden="true" />
                  )}
                  <span>{stageLabel}</span>
                </span>
                {downloadPhase === 'downloading' && totalBytes && totalBytes > 0 ? (
                  <span className="tabular-nums text-ft-muted">
                    {formatBytesMb(loadedBytes)} / {formatBytesMb(totalBytes)}
                    {percent !== null ? ` (${percent}%)` : ''}
                  </span>
                ) : null}
              </div>

              {(downloadPhase === 'downloading' ||
                downloadPhase === 'verifying' ||
                downloadPhase === 'extracting' ||
                downloadPhase === 'ready') && (
                <div className="h-1.5 w-full overflow-hidden rounded-full bg-ft-elevated">
                  <div
                    className={`h-full rounded-full transition-all duration-150 ${
                      downloadPhase === 'ready' ? 'bg-emerald-500' : 'bg-ft-accent'
                    }`}
                    style={{
                      width:
                        downloadPhase === 'ready' || downloadPhase === 'verifying'
                          ? '100%'
                          : percent !== null
                            ? `${percent}%`
                            : '35%',
                    }}
                  />
                </div>
              )}
            </div>
          )}

          {downloadPhase === 'error' && errorMessage && (
            <div
              role="alert"
              className="flex items-start gap-2 rounded-xl border border-ft-danger/30 bg-ft-danger-bg px-3 py-2.5 text-ft-meta text-ft-danger"
            >
              <AlertCircle className="mt-0.5 h-3.5 w-3.5 shrink-0" aria-hidden="true" />
              <span className="min-w-0 break-words">{errorMessage}</span>
            </div>
          )}
        </div>
      )}
    </Modal>
  );
}
