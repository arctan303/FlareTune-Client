import { create } from 'zustand';
import {
  checkWindowsClientUpdate,
  pickAssetForInstallKind,
  type ClientUpdateResult,
} from '../core/clientUpdate';
import { t as translate } from '../i18n';
import {
  listenUpdaterProgress,
  normalizeIpcError,
  updaterDownloadUpdate,
  updaterGetInfo,
  updaterInstallUpdate,
  type InstallKind,
  type UpdaterProgressEvent,
} from '../lib/ipc';

export type UpdateDownloadPhase =
  | 'idle'
  | 'downloading'
  | 'verifying'
  | 'extracting'
  | 'ready'
  | 'installing'
  | 'error';

interface UpdateStoreState {
  checking: boolean;
  result: ClientUpdateResult | null;
  modalOpen: boolean;
  installKind: InstallKind;
  installKindLoaded: boolean;
  downloadPhase: UpdateDownloadPhase;
  progress: UpdaterProgressEvent | null;
  errorMessage: string | null;
  downloadedVersion: string | null;
  ensureInstallKind: () => Promise<InstallKind>;
  checkForUpdates: (options?: { openDialogOnUpdate?: boolean }) => Promise<ClientUpdateResult>;
  openModal: () => void;
  closeModal: () => void;
  startDownload: () => Promise<void>;
  installUpdate: () => Promise<void>;
}

const BUSY_PHASES: ReadonlySet<UpdateDownloadPhase> = new Set([
  'downloading',
  'verifying',
  'extracting',
  'installing',
]);

export function isUpdaterBusyPhase(phase: UpdateDownloadPhase): boolean {
  return BUSY_PHASES.has(phase);
}

export const useUpdateStore = create<UpdateStoreState>((set, get) => ({
  checking: false,
  result: null,
  modalOpen: false,
  installKind: 'installer',
  installKindLoaded: false,
  downloadPhase: 'idle',
  progress: null,
  errorMessage: null,
  downloadedVersion: null,

  ensureInstallKind: async () => {
    if (get().installKindLoaded) return get().installKind;
    try {
      const info = await updaterGetInfo();
      const kind: InstallKind = info.installKind === 'portable' ? 'portable' : 'installer';
      set({ installKind: kind, installKindLoaded: true });
      return kind;
    } catch {
      set({ installKindLoaded: true });
      return get().installKind;
    }
  },

  checkForUpdates: async (options) => {
    const currentVersion = typeof __APP_VERSION__ === 'string' ? __APP_VERSION__ : '0.0.0';
    if (get().checking) {
      return get().result ?? { currentVersion, status: 'failed', latest: null };
    }
    set({ checking: true });
    try {
      const [, result] = await Promise.all([
        get().ensureInstallKind(),
        checkWindowsClientUpdate(currentVersion),
      ]);
      const latestVersion = result.latest?.version ?? null;
      const versionChanged = latestVersion !== get().downloadedVersion;
      set((state) => ({
        checking: false,
        result,
        modalOpen:
          options?.openDialogOnUpdate && result.status === 'update_available'
            ? true
            : state.modalOpen,
        ...(versionChanged && !isUpdaterBusyPhase(state.downloadPhase)
          ? {
              downloadPhase: 'idle' as UpdateDownloadPhase,
              progress: null,
              errorMessage: null,
              downloadedVersion: null,
            }
          : {}),
      }));
      return result;
    } catch {
      const failed: ClientUpdateResult = { currentVersion, status: 'failed', latest: null };
      set({ checking: false, result: failed });
      return failed;
    }
  },

  openModal: () => {
    void get().ensureInstallKind();
    set({ modalOpen: true });
  },

  closeModal: () => {
    if (isUpdaterBusyPhase(get().downloadPhase)) return;
    set({ modalOpen: false });
  },

  startDownload: async () => {
    const state = get();
    if (isUpdaterBusyPhase(state.downloadPhase)) return;
    const latest = state.result?.latest ?? null;
    const installKind = await state.ensureInstallKind();
    const asset = pickAssetForInstallKind(latest, installKind);
    if (!latest || !asset) {
      set({
        downloadPhase: 'error',
        errorMessage: translate('此版本暂不支持应用内自动更新，请前往下载页手动获取。'),
      });
      return;
    }

    set({
      downloadPhase: 'downloading',
      progress: { stage: 'downloading', loaded: 0, total: asset.size > 0 ? asset.size : null },
      errorMessage: null,
    });

    let unlisten: (() => void) | null = null;
    try {
      unlisten = await listenUpdaterProgress((ev) => {
        set((prev) => {
          const nextPhase: UpdateDownloadPhase =
            ev.stage === 'verifying'
              ? 'verifying'
              : ev.stage === 'extracting'
                ? 'extracting'
                : ev.stage === 'ready'
                  ? 'ready'
                  : ev.stage === 'installing'
                    ? 'installing'
                    : ev.stage === 'failed'
                      ? 'error'
                      : 'downloading';
          return {
            downloadPhase: nextPhase,
            progress: ev,
            errorMessage: prev.errorMessage,
          };
        });
      });

      const res = await updaterDownloadUpdate({
        version: latest.version,
        kind: installKind,
        fileName: asset.fileName,
        sha256: asset.sha256,
        url: asset.url || undefined,
        sourceUrl: asset.sourceUrl || undefined,
      });

      set({
        downloadPhase: 'ready',
        downloadedVersion: res.version,
        progress: { stage: 'ready', loaded: res.size, total: res.size },
        errorMessage: null,
      });
    } catch (err) {
      const normalized = normalizeIpcError(err);
      set({
        downloadPhase: 'error',
        errorMessage: normalized.message,
      });
    } finally {
      unlisten?.();
    }
  },

  installUpdate: async () => {
    const state = get();
    if (isUpdaterBusyPhase(state.downloadPhase)) return;

    set({
      downloadPhase: state.installKind === 'portable' ? 'extracting' : 'installing',
      errorMessage: null,
    });

    let unlisten: (() => void) | null = null;
    try {
      unlisten = await listenUpdaterProgress((ev) => {
        if (ev.stage === 'extracting' || ev.stage === 'installing') {
          set({ downloadPhase: ev.stage, progress: ev });
        }
      });
      await updaterInstallUpdate();
    } catch (err) {
      const normalized = normalizeIpcError(err);
      set({
        downloadPhase: 'error',
        errorMessage: normalized.message,
      });
    } finally {
      unlisten?.();
    }
  },
}));
