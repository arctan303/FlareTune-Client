import { useState } from 'react';
import { Info, Loader2, X } from 'lucide-react';
import { t as translate, useLocale } from '../../i18n';
import {
  compatComboKey,
  evaluateServerCompatibility,
  serverVersionsUrlForLocale,
} from '../../core/versionCompat';
import { openExternalUrl } from '../../lib/ipc';
import { useAuthStore } from '../../stores/authStore';
import { useUpdateStore } from '../../stores/updateStore';

interface Props {
  /** `banner` sits above main content in the shell; `inline` sits above the login card. */
  variant?: 'banner' | 'inline';
}

/**
 * Non-modal, dismissible info notice when the server's `clientApiVersion` differs from
 * this client's `ADAPTED_CLIENT_API_VERSION`. Never blocks login, playback or queue actions.
 */
export function ServerCompatNotice({ variant = 'banner' }: Props) {
  const locale = useLocale();
  const serverVersion = useAuthStore((s) => s.serverVersion);
  const serverApiVersion = useAuthStore((s) => s.serverApiVersion);
  const dismissedCombo = useAuthStore((s) => s.dismissedCompatCombo);
  const dismiss = useAuthStore((s) => s.dismissCompatBanner);

  const checking = useUpdateStore((s) => s.checking);
  const updateResult = useUpdateStore((s) => s.result);
  const checkForUpdates = useUpdateStore((s) => s.checkForUpdates);
  const openModal = useUpdateStore((s) => s.openModal);
  const [checkedHere, setCheckedHere] = useState(false);

  const info = evaluateServerCompatibility(serverApiVersion);
  if (!info) return null;
  if (dismissedCombo === compatComboKey(info.serverApiVersion, info.adaptedApiVersion)) {
    return null;
  }

  const isNewer = info.direction === 'server_newer';
  const serverGuideUrl = serverVersionsUrlForLocale(locale);
  const versionLabel = serverVersion ?? `API v${info.serverApiVersion}`;

  const handleCheckUpdate = async () => {
    setCheckedHere(true);
    await checkForUpdates({ openDialogOnUpdate: true });
  };

  const inlineFeedback =
    isNewer && checkedHere && !checking && updateResult
      ? updateResult.status === 'update_available' && updateResult.latest
        ? translate('发现新版本 {version}', { version: updateResult.latest.version })
        : updateResult.status === 'up_to_date'
          ? translate('当前已是最新版本')
          : translate('检查更新失败，请检查网络后重试')
      : null;

  return (
    <div
      role="status"
      className={
        variant === 'banner'
          ? 'flex items-start gap-2.5 border-b border-ft-border bg-ft-surface px-4 py-2.5 text-ft-meta text-ft-secondary'
          : 'mb-4 flex items-start gap-2.5 rounded-xl border border-ft-border bg-ft-surface px-3.5 py-2.5 text-ft-meta text-ft-secondary'
      }
    >
      <Info className="mt-0.5 h-3.5 w-3.5 shrink-0 text-ft-primary" aria-hidden="true" />
      <div className="min-w-0 flex-1 space-y-1.5">
        <p className="leading-relaxed break-words">
          {isNewer
            ? translate('服务端版本较新（{version}），当前仍可继续使用；如遇到异常可升级客户端。', {
                version: versionLabel,
              })
            : translate('服务端版本低于本客户端适配版本（{version}），部分新功能可能暂不可用，仍可继续使用。', {
                version: versionLabel,
              })}
        </p>
        <div className="flex flex-wrap items-center gap-2">
          {isNewer ? (
            <>
              <button
                type="button"
                disabled={checking}
                onClick={() => void handleCheckUpdate()}
                className="inline-flex items-center gap-1.5 rounded-md px-2 py-0.5 font-medium text-ft-primary underline decoration-ft-border-strong underline-offset-2 transition-colors hover:bg-ft-hover disabled:opacity-60"
              >
                {checking && <Loader2 className="h-3 w-3 animate-spin" aria-hidden="true" />}
                <span>{checking ? translate('正在检查更新…') : translate('检查更新')}</span>
              </button>
              {inlineFeedback && (
                <span className="text-ft-muted">{inlineFeedback}</span>
              )}
              {checkedHere &&
                !checking &&
                updateResult?.status === 'update_available' &&
                updateResult.latest && (
                  <button
                    type="button"
                    onClick={openModal}
                    className="inline-flex items-center rounded-md px-2 py-0.5 font-medium text-ft-primary underline decoration-ft-border-strong underline-offset-2 transition-colors hover:bg-ft-hover"
                  >
                    {translate('查看更新')}
                  </button>
                )}
            </>
          ) : (
            <button
              type="button"
              onClick={() => void openExternalUrl(serverGuideUrl)}
              className="inline-flex items-center rounded-md px-2 py-0.5 font-medium text-ft-primary underline decoration-ft-border-strong underline-offset-2 transition-colors hover:bg-ft-hover"
            >
              {translate('升级服务端指引')}
            </button>
          )}
        </div>
      </div>
      <button
        type="button"
        onClick={dismiss}
        aria-label={translate('关闭')}
        title={translate('关闭')}
        className="flex h-6 w-6 shrink-0 items-center justify-center rounded-md text-ft-muted transition-colors hover:bg-ft-hover hover:text-ft-primary"
      >
        <X className="h-3.5 w-3.5" aria-hidden="true" />
      </button>
    </div>
  );
}
