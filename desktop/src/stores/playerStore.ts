import { create } from 'zustand';
import { DEFAULT_DEVICE_LABEL } from '../i18n/keys';
import { resetFftBuffer } from '../lib/fftBuffer';
import {
  apiAdmitTrack,
  apiFetchLyrics,
  apiGetCheckpoint,
  apiGetPreferences,
  apiRecordListen,
  apiSaveCheckpoint,
  apiSavePreferences,
  audioPause,
  audioPlay,
  audioResume,
  audioSeek,
  audioSetCrossfade,
  audioSetFftEnabled,
  audioSetQuality,
  audioSetReplayGain,
  audioSetVolume,
  lyricsWindowSetClickThrough,
  lyricsWindowToggle,
  normalizeIpcError,
  playbackStateLoad,
  playbackStateSave,
} from '../lib/ipc';
import {
  DEFAULT_PALETTE,
  extractCoverPalette,
  isTrackPlayable,
  resolveMediaUrl,
  type CoverPalette,
} from '../lib/media';
import type {
  AudioQuality,
  AudioStateEvent,
  IpcError,
  ListeningPreferences,
  LyricsResponse,
  PersistedAccountPlayback,
  PersistedPlaybackStore,
  PlaybackCheckpoint,
  PlaybackCheckpointSummary,
  PlaybackStatus,
  PlayEventMode,
  PlayOriginKind,
  SongClickAction,
  UnifiedTrack,
} from '../types/ipc';
import { useAuthStore } from './authStore';
import { showToast, toastError } from './toastStore';
import { useSleepTimerStore } from './sleepTimerStore';
import { useLyricsSettingsStore } from './lyricsSettingsStore';
import {
  PLAY_MODE_LABELS,
  nextPlayMode,
  normalizePlayMode,
  resolveAutoAdvance,
  resolveManualNext,
  resolvePrevIndex,
  type PlayMode,
} from '../core/playbackModes';

export type { PlayMode };

export interface PlayContextOrigin {
  kind?: PlayOriginKind;
  id?: string;
}

const DEVICE_ID_STORAGE_KEY = 'flaretune_desktop_device_id';
const LOCAL_PLAYBACK_STORAGE_PREFIX = 'flaretune:desktop:playback:v1:';
const APPLIED_CHECKPOINT_STORAGE_PREFIX = 'flaretune:desktop:checkpoint-applied:v1:';

const MAX_LOCAL_PERSISTED_QUEUE = 500;
const MAX_CHECKPOINT_QUEUE_TRACKS = 50;
const MAX_CHECKPOINT_POSITION_SEC = 86_400;
const CHECKPOINT_SYNC_DEBOUNCE_MS = 1800;
const LOCAL_PLAYBACK_TICK_SAVE_INTERVAL_MS = 5000;
const LOCAL_PERSIST_DEBOUNCE_MS = 250;
const REMOTE_SUMMARY_POLL_MIN_INTERVAL_MS = 5000;

/* --------------------------------------------------------------------------
 * Externalized high-frequency playback clock (zero React re-renders on tick)
 * -------------------------------------------------------------------------- */
const playbackClock = {
  positionSec: 0,
  bufferedSec: 0,
  localPerfTimestampMs: typeof performance !== 'undefined' ? performance.now() : 0,
};
let lastStateTimestampMs = 0;
const seekGuard = {
  targetSec: 0,
  expiresAtPerfMs: 0,
};
const clockListeners = new Set<() => void>();

export function subscribePlaybackClock(fn: () => void): () => void {
  clockListeners.add(fn);
  return () => {
    clockListeners.delete(fn);
  };
}

function notifyPlaybackClock(): void {
  for (const fn of clockListeners) {
    fn();
  }
}

function writePlaybackClock(posSec: number, bufferedSec?: number): void {
  playbackClock.positionSec = Math.max(0, posSec);
  if (bufferedSec !== undefined) {
    playbackClock.bufferedSec = Math.max(0, bufferedSec);
  }
  playbackClock.localPerfTimestampMs = performance.now();
  notifyPlaybackClock();
}

interface LocalPlaybackSnapshot {
  version: 2;
  queue: UnifiedTrack[];
  queueIndex: number;
  trackId: string | null;
  positionSec: number;
  playMode: PlayMode;
  updatedAt: number;
}

interface AppliedCheckpointReceipt {
  revision: number;
  fingerprint: string | null;
  locallyClaimed: boolean;
}

interface CheckpointPayload {
  trackId: string;
  positionSec: number;
  queueTrackIds: string[];
  queueIndex: number;
  deviceId: string;
  deviceLabel: string;
}

// Module-level native playback store cache & serialized writer
let persistedStoreCache: PersistedPlaybackStore | null = null;
let persistedStoreLoaded = false;
let prefsHydrated = false;
let persistSaveTimer: number | null = null;
let persistWriteInFlight = false;
let persistDirty = false;

function cloneStoreForSave(store: PersistedPlaybackStore): PersistedPlaybackStore {
  return {
    version: store.version || 1,
    deviceId: store.deviceId ?? null,
    activeAccountKey: store.activeAccountKey ?? null,
    prefs: { ...store.prefs },
    accounts: { ...store.accounts },
  };
}

function ensurePersistedStoreCache(): PersistedPlaybackStore {
  if (!persistedStoreCache) {
    persistedStoreCache = {
      version: 1,
      deviceId: null,
      activeAccountKey: null,
      prefs: {},
      accounts: {},
    };
  }
  return persistedStoreCache;
}

function flushPersistedStoreSave(immediate = false): void {
  if (!persistedStoreLoaded) return;
  persistDirty = true;

  const execute = () => {
    if (persistWriteInFlight || !persistDirty || !persistedStoreCache) return;
    persistDirty = false;
    persistWriteInFlight = true;
    const payload = cloneStoreForSave(persistedStoreCache);
    void playbackStateSave(payload)
      .catch(() => {
        // Non-blocking: retry on next mutation/tick
      })
      .finally(() => {
        persistWriteInFlight = false;
        if (persistDirty && persistSaveTimer === null) {
          persistSaveTimer = window.setTimeout(() => {
            persistSaveTimer = null;
            execute();
          }, LOCAL_PERSIST_DEBOUNCE_MS);
        }
      });
  };

  if (persistSaveTimer !== null) {
    window.clearTimeout(persistSaveTimer);
    persistSaveTimer = null;
  }

  if (immediate) {
    execute();
  } else {
    persistSaveTimer = window.setTimeout(() => {
      persistSaveTimer = null;
      execute();
    }, LOCAL_PERSIST_DEBOUNCE_MS);
  }
}

function isValidAudioQuality(raw: unknown): raw is AudioQuality {
  return raw === 'standard' || raw === 'high' || raw === 'lossless';
}

function generateWinDeviceId(): string {
  if (typeof globalThis.crypto?.randomUUID === 'function') {
    return `win-${globalThis.crypto.randomUUID()}`;
  }
  return `win-${Date.now().toString(36)}-${Math.random().toString(36).slice(2, 10)}`;
}

function getOrCreateDeviceId(): string {
  const store = ensurePersistedStoreCache();
  if (store.deviceId && store.deviceId.trim().length > 0 && store.deviceId.length <= 128) {
    return store.deviceId;
  }
  try {
    const existing = localStorage.getItem(DEVICE_ID_STORAGE_KEY)?.trim();
    if (existing && existing.length <= 128) {
      store.deviceId = existing;
      return existing;
    }
    const created = generateWinDeviceId();
    store.deviceId = created;
    localStorage.setItem(DEVICE_ID_STORAGE_KEY, created);
    return created;
  } catch {
    const fallback = generateWinDeviceId();
    store.deviceId = fallback;
    return fallback;
  }
}

function getDeviceLabel(): string {
  return 'Windows';
}

function getAccountStorageSuffix(): string | null {
  const { authenticated, baseUrl, user } = useAuthStore.getState();
  if (!authenticated || !user?.accountId) return null;
  const origin = (baseUrl || '').trim().replace(/\/+$/, '');
  return `${origin}|${user.accountId}`;
}

function readLegacyLocalPlaybackSnapshot(accountSuffix: string): LocalPlaybackSnapshot | null {
  try {
    const raw = localStorage.getItem(`${LOCAL_PLAYBACK_STORAGE_PREFIX}${accountSuffix}`);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<
      Omit<LocalPlaybackSnapshot, 'version' | 'playMode'> & {
        version: 1 | 2;
        playMode: unknown;
      }
    >;
    if ((parsed?.version !== 1 && parsed?.version !== 2) || !Array.isArray(parsed.queue)) {
      return null;
    }
    const validQueue = parsed.queue.filter(
      (t): t is UnifiedTrack => Boolean(t && typeof t.id === 'string' && t.id.trim().length > 0)
    );
    const rawPlayMode =
      parsed.version === 1
        ? parsed.playMode === 'loop'
          ? 'single'
          : parsed.playMode === 'sequence'
            ? 'loop'
            : parsed.playMode
        : parsed.playMode;
    const playMode = normalizePlayMode(rawPlayMode);
    const positionSec =
      typeof parsed.positionSec === 'number' && Number.isFinite(parsed.positionSec)
        ? Math.max(0, parsed.positionSec)
        : 0;
    const queueIndex =
      typeof parsed.queueIndex === 'number' && Number.isInteger(parsed.queueIndex)
        ? parsed.queueIndex
        : -1;
    return {
      version: 2,
      queue: validQueue.slice(0, MAX_LOCAL_PERSISTED_QUEUE),
      queueIndex,
      trackId: typeof parsed.trackId === 'string' ? parsed.trackId : null,
      positionSec,
      playMode,
      updatedAt: typeof parsed.updatedAt === 'number' ? parsed.updatedAt : Date.now(),
    };
  } catch {
    return null;
  }
}

function readLegacyAppliedCheckpoint(accountSuffix: string): AppliedCheckpointReceipt | null {
  try {
    const raw = localStorage.getItem(`${APPLIED_CHECKPOINT_STORAGE_PREFIX}${accountSuffix}`);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<AppliedCheckpointReceipt>;
    if (
      typeof parsed?.revision !== 'number' ||
      !Number.isSafeInteger(parsed.revision) ||
      parsed.revision <= 0
    ) {
      return null;
    }
    return {
      revision: parsed.revision,
      fingerprint: typeof parsed.fingerprint === 'string' ? parsed.fingerprint : null,
      locallyClaimed: Boolean(parsed.locallyClaimed),
    };
  } catch {
    return null;
  }
}

function readAppliedCheckpoint(accountSuffix: string): AppliedCheckpointReceipt | null {
  const store = persistedStoreCache;
  const nativeReceipt = store?.accounts?.[accountSuffix]?.appliedCheckpoint;
  if (
    nativeReceipt &&
    typeof nativeReceipt.revision === 'number' &&
    Number.isSafeInteger(nativeReceipt.revision) &&
    nativeReceipt.revision > 0
  ) {
    return {
      revision: nativeReceipt.revision,
      fingerprint: typeof nativeReceipt.fingerprint === 'string' ? nativeReceipt.fingerprint : null,
      locallyClaimed: Boolean(nativeReceipt.locallyClaimed),
    };
  }
  return readLegacyAppliedCheckpoint(accountSuffix);
}

function writeAppliedCheckpoint(
  accountSuffix: string,
  receipt: AppliedCheckpointReceipt
): void {
  const store = ensurePersistedStoreCache();
  const prevAccount: PersistedAccountPlayback = store.accounts[accountSuffix] ?? {
    queue: [],
    queueIndex: -1,
    trackId: null,
    positionSec: 0,
    updatedAt: Date.now(),
  };
  store.activeAccountKey = accountSuffix;
  store.accounts[accountSuffix] = {
    ...prevAccount,
    appliedCheckpoint: {
      revision: receipt.revision,
      fingerprint: receipt.fingerprint ?? null,
      locallyClaimed: Boolean(receipt.locallyClaimed),
    },
  };
  flushPersistedStoreSave(false);
}

function selectionFingerprint(trackId: string | null, queue: UnifiedTrack[]): string {
  return JSON.stringify([trackId ?? null, queue.map((t) => t.id)]);
}

function checkpointPayloadFingerprint(payload: CheckpointPayload): string {
  return `${payload.trackId}|${payload.queueIndex}|${payload.queueTrackIds.join(',')}`;
}

/**
 * Builds a bounded (max 50), deduplicated checkpoint payload centered around `queueIndex`,
 * guaranteeing the active track is always included (matching Android/Web semantics).
 */
export function buildCenteredCheckpointPayload(
  track: UnifiedTrack,
  queue: UnifiedTrack[],
  queueIndex: number,
  positionSec: number
): CheckpointPayload {
  const trackId = track.id.trim();
  const safePos = Number.isFinite(positionSec)
    ? Math.floor(Math.max(0, Math.min(MAX_CHECKPOINT_POSITION_SEC, positionSec)))
    : 0;

  const anchor =
    queueIndex >= 0 && queueIndex < queue.length
      ? queueIndex
      : Math.max(
          0,
          queue.findIndex((t) => t.id === trackId)
        );
  const start =
    queue.length <= MAX_CHECKPOINT_QUEUE_TRACKS
      ? 0
      : Math.max(
          0,
          Math.min(
            anchor - Math.floor(MAX_CHECKPOINT_QUEUE_TRACKS / 2),
            queue.length - MAX_CHECKPOINT_QUEUE_TRACKS
          )
        );

  const seen = new Set<string>();
  const orderedIds: string[] = [];
  for (let i = start; i < queue.length; i++) {
    const id = queue[i]?.id?.trim();
    if (!id || seen.has(id)) continue;
    seen.add(id);
    orderedIds.push(id);
    if (orderedIds.length >= MAX_CHECKPOINT_QUEUE_TRACKS) break;
  }

  if (!seen.has(trackId)) {
    if (orderedIds.length >= MAX_CHECKPOINT_QUEUE_TRACKS) {
      orderedIds.pop();
    }
    orderedIds.unshift(trackId);
  }

  const resolvedIndex = Math.max(0, orderedIds.indexOf(trackId));
  return {
    trackId,
    positionSec: safePos,
    queueTrackIds: orderedIds,
    queueIndex: resolvedIndex,
    deviceId: getOrCreateDeviceId(),
    deviceLabel: getDeviceLabel(),
  };
}

function canCheckRemoteCheckpoint(
  summary: PlaybackCheckpointSummary | null | undefined,
  localDeviceId: string,
  receipt: AppliedCheckpointReceipt | null
): summary is PlaybackCheckpointSummary {
  if (!summary || !summary.trackId) return false;
  if (!Number.isSafeInteger(summary.revision) || summary.revision <= 0) return false;
  if (localDeviceId && summary.deviceId && summary.deviceId === localDeviceId) return false;
  if (receipt) {
    if (summary.revision < receipt.revision) return false;
    if (summary.revision === receipt.revision && receipt.locallyClaimed) return false;
  }
  return true;
}

function resolveRemoteCheckpointPlan(checkpoint: PlaybackCheckpoint): {
  playableQueue: UnifiedTrack[];
  targetTrack: UnifiedTrack;
  targetIndex: number;
} | null {
  const unavailableSet = new Set(checkpoint.unavailableTrackIds ?? []);
  const byId = new Map<string, UnifiedTrack>();

  for (const item of checkpoint.queueTracks ?? []) {
    if (item?.id && !byId.has(item.id)) {
      byId.set(item.id, item);
    }
  }
  if (checkpoint.track?.id && !byId.has(checkpoint.track.id)) {
    byId.set(checkpoint.track.id, checkpoint.track);
  }

  const orderedIds =
    checkpoint.queueTrackIds && checkpoint.queueTrackIds.length > 0
      ? checkpoint.queueTrackIds
      : [checkpoint.trackId];

  const playableIndexed: Array<{ origIndex: number; track: UnifiedTrack }> = [];
  const seen = new Set<string>();
  orderedIds.forEach((id, origIndex) => {
    const candidate = byId.get(id);
    if (
      candidate &&
      isTrackPlayable(candidate) &&
      !unavailableSet.has(id) &&
      !seen.has(id)
    ) {
      seen.add(id);
      playableIndexed.push({ origIndex, track: candidate });
    }
  });

  if (playableIndexed.length === 0) {
    const fallback = checkpoint.track;
    if (fallback && isTrackPlayable(fallback) && !unavailableSet.has(fallback.id)) {
      return { playableQueue: [fallback], targetTrack: fallback, targetIndex: 0 };
    }
    return null;
  }

  const playableQueue = playableIndexed.map((entry) => entry.track);
  const exactIndex = playableQueue.findIndex((t) => t.id === checkpoint.trackId);
  const targetIndex =
    exactIndex >= 0
      ? exactIndex
      : Math.max(
          0,
          playableIndexed.findIndex((entry) => entry.origIndex >= (checkpoint.queueIndex ?? 0))
        );
  const resolvedIndex = targetIndex >= 0 && targetIndex < playableQueue.length ? targetIndex : 0;
  return {
    playableQueue,
    targetTrack: playableQueue[resolvedIndex],
    targetIndex: resolvedIndex,
  };
}

interface ListenTracker {
  trackId: string | null;
  accumulatedSec: number;
  lastTickMs: number | null;
  admittedSent: boolean;
  listenSent: boolean;
  mode: PlayEventMode;
  origin?: PlayContextOrigin;
}

const listenTracker: ListenTracker = {
  trackId: null,
  accumulatedSec: 0,
  lastTickMs: null,
  admittedSent: false,
  listenSent: false,
  mode: 'manual',
};

// Module-level coordination for cross-device sync & local persistence
let checkpointSaveTimer: number | null = null;
let applyingRemote = false;
let localMutationVersion = 0;
let savedMutationVersion = 0;
let lastSyncedFingerprint = '';
let checkpointWriteInFlight = false;
let remoteCheckInFlight = false;
let lastRemoteSummaryCheckMs = 0;
let lastLocalTickPersistMs = 0;
let lifecycleListenersBound = false;
let playRequestSeq = 0;

function cancelCheckpointTimer() {
  if (checkpointSaveTimer !== null) {
    window.clearTimeout(checkpointSaveTimer);
    checkpointSaveTimer = null;
  }
}

interface PlayerStoreState {
  // Audio state synced from Rust `audio://state`
  status: PlaybackStatus;
  track: UnifiedTrack | null;
  positionSec: number;
  durationSec: number;
  bufferedSec: number;
  volume: number;
  muted: boolean;
  prevVolume: number;
  crossfadeMs: number;
  replayGainEnabled: boolean;
  appliedGainDb: number;
  quality: AudioQuality;
  error: IpcError | null;
  stateTimestampMs: number;
  localPerfTimestampMs: number;

  // Queue
  queue: UnifiedTrack[];
  queueIndex: number;
  playMode: PlayMode;
  /** True when restored locally or passively from a remote checkpoint before first `audioPlay`. */
  needsAudioLoad: boolean;

  // Cross-device checkpoint & preferences
  /** Non-null after passive handoff from another device (e.g. "Web" / "Android"); cleared on any local control. */
  syncedSourceLabel: string | null;
  checkpointHint: { deviceLabel: string; updatedAt: string | null } | null;
  pendingCheckpoint: PlaybackCheckpoint | null;
  preferences: ListeningPreferences;

  // Stage & Desktop Lyrics & Mini Player & Power Saving
  stageOpen: boolean;
  lyricsWindowVisible: boolean;
  lyricsClickThrough: boolean;
  miniWindowVisible: boolean;
  miniWindowExpanded: boolean;
  fftEnabled: boolean;
  windowActive: boolean;

  // Lyrics & Palette
  lyrics: LyricsResponse | null;
  lyricsPreview: { trackId: string; lyrics: LyricsResponse } | null;
  lyricsLoading: boolean;
  lyricsError: IpcError | null;
  lyricsTrackId: string | null;
  showTranslation: boolean;
  palette: CoverPalette;

  // Actions
  applyAudioState: (ev: AudioStateEvent) => void;
  getInterpolatedPositionSec: () => number;
  tickPlaybackTracking: () => void;
  playTrack: (
    track: UnifiedTrack,
    queue?: UnifiedTrack[],
    opts?: {
      startPositionSec?: number;
      mode?: PlayEventMode;
      origin?: PlayContextOrigin;
      /** Exact index in the passed queue to play (required when duplicate track ids are allowed). */
      startIndex?: number;
    }
  ) => Promise<void>;
  handleTrackClick: (
    track: UnifiedTrack,
    contextQueue?: UnifiedTrack[],
    origin?: PlayContextOrigin,
    opts?: { collection?: boolean }
  ) => Promise<void>;
  playNextInQueue: (tracks: UnifiedTrack | UnifiedTrack[]) => void;
  addToQueue: (tracks: UnifiedTrack | UnifiedTrack[]) => void;
  removeFromQueue: (index: number) => void;
  moveQueueItem: (from: number, to: number) => void;
  clearQueue: () => void;
  togglePlayPause: () => Promise<void>;
  playNext: (manual?: boolean) => Promise<void>;
  playPrev: () => Promise<void>;
  seek: (positionSec: number) => Promise<void>;
  setVolume: (volume: number) => Promise<void>;
  toggleMute: () => Promise<void>;
  setQuality: (quality: AudioQuality) => Promise<void>;
  setCrossfade: (durationMs: number) => Promise<void>;
  setReplayGain: (enabled: boolean) => Promise<void>;
  cyclePlayMode: () => void;
  setStageOpen: (open: boolean) => void;
  toggleShowTranslation: () => void;
  toggleLyricsWindow: (visible?: boolean) => Promise<void>;
  setLyricsWindowVisible: (visible: boolean, clickThrough?: boolean) => void;
  setLyricsClickThrough: (enabled: boolean) => Promise<void>;
  setMiniWindowState: (visible: boolean, expanded: boolean) => void;
  setWindowActive: (active: boolean) => void;
  loadLyricsForTrack: (trackId: string, force?: boolean) => Promise<void>;
  applyLyricsUpdate: (trackId: string, lyrics: LyricsResponse) => void;
  setLyricsPreview: (trackId: string, lyrics: LyricsResponse) => void;
  clearLyricsPreview: () => void;
  syncTrackMetadata: (updated: UnifiedTrack) => void;

  // Checkpoint & Preferences & Local Persistence
  hydrateSessionPlayback: () => Promise<void>;
  checkRemoteCheckpoint: (opts?: { force?: boolean }) => Promise<void>;
  saveCheckpointNow: (opts?: { immediate?: boolean; force?: boolean }) => Promise<void>;
  persistLocalPlaybackNow: (immediate?: boolean) => void;
  updatePreference: <K extends keyof ListeningPreferences>(
    key: K,
    value: ListeningPreferences[K]
  ) => Promise<void>;

  resetSessionState: () => void;
}

function resetListenTracker(
  trackId: string | null,
  mode: PlayEventMode = 'manual',
  origin?: PlayContextOrigin
) {
  listenTracker.trackId = trackId;
  listenTracker.accumulatedSec = 0;
  listenTracker.lastTickMs = trackId ? performance.now() : null;
  listenTracker.admittedSent = false;
  listenTracker.listenSent = false;
  listenTracker.mode = mode;
  listenTracker.origin = origin;
}

export const usePlayerStore = create<PlayerStoreState>((set, get) => {
  const claimLocalControl = (opts?: { syncNow?: boolean; skipSync?: boolean }) => {
    if (applyingRemote) return;

    const suffix = getAccountStorageSuffix();
    if (suffix) {
      const existing = readAppliedCheckpoint(suffix);
      if (existing && !existing.locallyClaimed) {
        writeAppliedCheckpoint(suffix, { ...existing, locallyClaimed: true });
      }
    }

    localMutationVersion += 1;
    if (get().syncedSourceLabel !== null || get().checkpointHint !== null || get().pendingCheckpoint !== null) {
      set({
        syncedSourceLabel: null,
        checkpointHint: null,
        pendingCheckpoint: null,
      });
    }

    get().persistLocalPlaybackNow();

    if (!opts?.skipSync) {
      void get().saveCheckpointNow({ immediate: Boolean(opts?.syncNow) });
    }
  };

  const ensureLifecycleListeners = () => {
    if (lifecycleListenersBound || typeof window === 'undefined' || typeof document === 'undefined') {
      return;
    }
    lifecycleListenersBound = true;

    const onBecomeVisible = () => {
      if (document.visibilityState === 'hidden') return;
      void get().checkRemoteCheckpoint();
    };

    const onHideOrUnload = () => {
      get().persistLocalPlaybackNow(true);
      if (localMutationVersion !== savedMutationVersion) {
        void get().saveCheckpointNow({ immediate: true });
      }
    };

    document.addEventListener('visibilitychange', () => {
      if (document.visibilityState === 'hidden') {
        onHideOrUnload();
      } else {
        onBecomeVisible();
      }
    });
    window.addEventListener('focus', onBecomeVisible);
    window.addEventListener('online', onBecomeVisible);
    window.addEventListener('beforeunload', onHideOrUnload);
    window.addEventListener('pagehide', onHideOrUnload);
  };

  return {
    status: 'idle',
    track: null,
    positionSec: 0,
    durationSec: 0,
    bufferedSec: 0,
    volume: 0.85,
    muted: false,
    prevVolume: 0.85,
    crossfadeMs: 0,
    replayGainEnabled: true,
    appliedGainDb: 0,
    quality: 'high',
    error: null,
    stateTimestampMs: 0,
    localPerfTimestampMs: typeof performance !== 'undefined' ? performance.now() : 0,

    queue: [],
    queueIndex: -1,
    playMode: 'sequence',
    needsAudioLoad: false,

    syncedSourceLabel: null,
    checkpointHint: null,
    pendingCheckpoint: null,
    preferences: {
      // `songClickAction` is retired (no desktop consumer; clicking a song always uses
      // the shared queue insertion flow). Kept only to stay wire-compatible with the
      // persisted preference structure returned by `/api` preferences.
      songClickAction: 'insert',
      showLyricInterludes: true,
    },

    stageOpen: false,
    lyricsWindowVisible: false,
    lyricsClickThrough: false,
    miniWindowVisible: false,
    miniWindowExpanded: false,
    fftEnabled: false,
    windowActive: true,

    lyrics: null,
    lyricsPreview: null,
    lyricsLoading: false,
    lyricsError: null,
    lyricsTrackId: null,
    showTranslation: useLyricsSettingsStore.getState().showTranslation,
    palette: DEFAULT_PALETTE,

    applyAudioState: (ev) => {
      const prev = get();
      if (
        ev.timestampMs > 0 &&
        lastStateTimestampMs > 0 &&
        ev.timestampMs < lastStateTimestampMs &&
        lastStateTimestampMs - ev.timestampMs < 60000
      ) {
        return;
      }

      const nowPerf = performance.now();

      // Preserve locally/remotely restored paused track before first `audioPlay`
      if (ev.status === 'idle' && !ev.track && prev.needsAudioLoad && prev.track) {
        lastStateTimestampMs = ev.timestampMs;
        const patch: Partial<PlayerStoreState> = {};
        if (prefsHydrated) {
          if (prev.volume !== ev.volume) patch.volume = ev.volume;
          const nextMuted = ev.volume === 0;
          if (prev.muted !== nextMuted) patch.muted = nextMuted;
          if (ev.volume > 0 && prev.prevVolume !== ev.volume) patch.prevVolume = ev.volume;
          if (prev.crossfadeMs !== ev.crossfadeMs) patch.crossfadeMs = ev.crossfadeMs;
          if (prev.replayGainEnabled !== ev.replayGainEnabled) {
            patch.replayGainEnabled = ev.replayGainEnabled;
          }
          if (prev.quality !== ev.quality) patch.quality = ev.quality;
        }
        if (prev.appliedGainDb !== ev.appliedGainDb) patch.appliedGainDb = ev.appliedGainDb;
        if (Object.keys(patch).length > 0) {
          set(patch);
        }
        return;
      }

      const trackChanged = ev.track?.id !== prev.track?.id;
      const statusChanged = ev.status !== prev.status;
      const endedNow = ev.status === 'ended' && prev.status !== 'ended';
      const nextTrack = trackChanged ? ev.track : prev.track;
      const nextDuration = ev.durationSec > 0 ? ev.durationSec : ev.track?.duration ?? 0;
      const nextError = ev.error ?? null;
      const nextMuted = ev.volume === 0;

      // Ignore stale pre-seek audio://state positions during optimistic seek guard window
      let nextPos = ev.positionSec;
      if (
        !trackChanged &&
        !statusChanged &&
        nowPerf < seekGuard.expiresAtPerfMs &&
        Math.abs(ev.positionSec - seekGuard.targetSec) > 0.4
      ) {
        nextPos = seekGuard.targetSec;
      } else if (nowPerf >= seekGuard.expiresAtPerfMs || trackChanged) {
        seekGuard.expiresAtPerfMs = 0;
      }

      lastStateTimestampMs = ev.timestampMs;
      writePlaybackClock(nextPos, ev.bufferedSec);

      // Only commit discrete reactive fields to Zustand (avoid 10Hz full-app re-renders)
      const patch: Partial<PlayerStoreState> = {};
      if (statusChanged) patch.status = ev.status;
      if (trackChanged) patch.track = nextTrack;
      if (prev.durationSec !== nextDuration) patch.durationSec = nextDuration;
      if (prefsHydrated) {
        if (prev.volume !== ev.volume) patch.volume = ev.volume;
        if (prev.muted !== nextMuted) patch.muted = nextMuted;
        if (ev.volume > 0 && prev.prevVolume !== ev.volume) patch.prevVolume = ev.volume;
        if (prev.crossfadeMs !== ev.crossfadeMs) patch.crossfadeMs = ev.crossfadeMs;
        if (prev.replayGainEnabled !== ev.replayGainEnabled) {
          patch.replayGainEnabled = ev.replayGainEnabled;
        }
        if (prev.quality !== ev.quality) patch.quality = ev.quality;
      }
      if (prev.appliedGainDb !== ev.appliedGainDb) patch.appliedGainDb = ev.appliedGainDb;
      if (prev.error !== nextError) patch.error = nextError;
      if (ev.track && prev.needsAudioLoad) patch.needsAudioLoad = false;
      if (ev.track && prev.queue.length === 0 && prefsHydrated) {
        patch.queue = [ev.track];
        patch.queueIndex = 0;
      }

      // Keep reactive positionSec accurate on discrete transitions without churning on ticks
      if (trackChanged || (statusChanged && ev.status !== 'playing')) {
        patch.positionSec = nextPos;
        patch.bufferedSec = ev.bufferedSec;
        patch.stateTimestampMs = ev.timestampMs;
        patch.localPerfTimestampMs = nowPerf;
      }

      if (Object.keys(patch).length > 0) {
        set(patch);
      }

      if (ev.status === 'error' && statusChanged && nextError) {
        console.error('[FlareTune audio error]', nextError);
      }

      if (trackChanged && ev.track) {
        resetListenTracker(ev.track.id, listenTracker.mode, listenTracker.origin);
        void get().loadLyricsForTrack(ev.track.id);
        const coverUrl = resolveMediaUrl(ev.track.coverUrl);
        void extractCoverPalette(coverUrl).then((palette) => {
          if (get().track?.id === ev.track?.id) {
            set({ palette });
          }
        });
      }

      get().tickPlaybackTracking();

      if (endedNow) {
        void get().playNext(false);
      }
    },

    getInterpolatedPositionSec: () => {
      const { status, durationSec } = get();
      if (status !== 'playing') {
        return Math.max(0, playbackClock.positionSec);
      }
      const elapsedSec = Math.max(
        0,
        (performance.now() - playbackClock.localPerfTimestampMs) / 1000
      );
      const interpolated = playbackClock.positionSec + elapsedSec;
      return durationSec > 0 ? Math.min(durationSec, interpolated) : interpolated;
    },

    tickPlaybackTracking: () => {
      const { status, track, durationSec } = get();
      const now = performance.now();

      if (!track || status !== 'playing') {
        listenTracker.lastTickMs = null;
        return;
      }

      if (now - lastLocalTickPersistMs >= LOCAL_PLAYBACK_TICK_SAVE_INTERVAL_MS) {
        lastLocalTickPersistMs = now;
        get().persistLocalPlaybackNow();
      }

      if (listenTracker.trackId !== track.id) {
        resetListenTracker(track.id, 'manual');
      }

      if (listenTracker.lastTickMs !== null) {
        const dt = Math.max(0, Math.min(5, (now - listenTracker.lastTickMs) / 1000));
        listenTracker.accumulatedSec += dt;
      }
      listenTracker.lastTickMs = now;

      // 10s real playback: auto-admit external uncataloged tracks
      if (
        !listenTracker.admittedSent &&
        listenTracker.accumulatedSec >= 10 &&
        track.source !== 'local' &&
        !track.cataloged
      ) {
        listenTracker.admittedSent = true;
        void apiAdmitTrack({ trackId: track.id }).catch(() => {
          // non-blocking
        });
      }

      // 30s real playback (or half of short tracks < 60s): report valid listen event
      const effectiveDur = durationSec > 0 ? durationSec : track.duration ?? 0;
      const listenThreshold =
        effectiveDur > 0 && effectiveDur < 60 ? Math.max(5, effectiveDur / 2) : 30;
      if (!listenTracker.listenSent && listenTracker.accumulatedSec >= listenThreshold) {
        listenTracker.listenSent = true;
        const eventId = `ev_${Date.now().toString(36)}_${Math.random().toString(36).slice(2, 8)}`;
        void apiRecordListen({
          events: [
            {
              eventId,
              trackId: track.id,
              playedAt: Date.now(),
              mode: listenTracker.mode,
              ...(listenTracker.origin?.kind ? { originKind: listenTracker.origin.kind } : {}),
              ...(listenTracker.origin?.id ? { originId: listenTracker.origin.id } : {}),
            },
          ],
        }).catch(() => {
          // non-blocking
        });
      }
    },

    playTrack: async (track, queue, opts) => {
      if (!isTrackPlayable(track)) {
        return;
      }
      const state = get();
      const rawQueue =
        queue && queue.length > 0 ? queue : state.queue.length > 0 ? state.queue : [track];
      const requestSeq = ++playRequestSeq;
      const requestedIdx = opts?.startIndex;
      let resolvedQueue: UnifiedTrack[];
      let resolvedIdx: number;
      if (requestedIdx !== undefined && Number.isInteger(requestedIdx) && rawQueue.length > 0) {
        const clampedIdx = Math.max(0, Math.min(rawQueue.length - 1, requestedIdx));
        resolvedQueue = rawQueue.filter((t, i) => i === clampedIdx || isTrackPlayable(t));
        resolvedIdx = Math.max(
          0,
          Math.min(
            resolvedQueue.length - 1,
            rawQueue.slice(0, clampedIdx).filter((t) => isTrackPlayable(t)).length
          )
        );
      } else {
        const playableQueue = rawQueue.filter((t) => isTrackPlayable(t) || t.id === track.id);
        const idx = playableQueue.findIndex((t) => t.id === track.id);
        resolvedQueue = idx >= 0 ? playableQueue : [track, ...playableQueue];
        resolvedIdx = idx >= 0 ? idx : 0;
      }

      resetListenTracker(track.id, opts?.mode ?? 'manual', opts?.origin);
      const startPos = opts?.startPositionSec ?? 0;
      seekGuard.expiresAtPerfMs = 0;
      writePlaybackClock(startPos, 0);

      set({
        queue: resolvedQueue,
        queueIndex: resolvedIdx,
        track,
        status: 'loading',
        positionSec: startPos,
        durationSec: track.duration ?? 0,
        bufferedSec: 0,
        error: null,
        needsAudioLoad: false,
        syncedSourceLabel: null,
        checkpointHint: null,
        pendingCheckpoint: null,
        localPerfTimestampMs: playbackClock.localPerfTimestampMs,
      });

      claimLocalControl();

      void get().loadLyricsForTrack(track.id);
      const coverUrl = resolveMediaUrl(track.coverUrl);
      void extractCoverPalette(coverUrl).then((palette) => {
        if (get().track?.id === track.id) {
          set({ palette });
        }
      });

      try {
        await audioPlay({
          track,
          quality: get().quality,
          ...(opts?.startPositionSec ? { startPositionSec: opts.startPositionSec } : {}),
        });
      } catch (err) {
        // Ignore late rejections from superseded playback requests.
        if (requestSeq !== playRequestSeq) return;
        set({
          status: 'error',
          error: normalizeIpcError(err),
        });
      }
    },

    handleTrackClick: async (track, contextQueue, origin, opts) => {
      if (!isTrackPlayable(track)) return;
      const { queue, queueIndex, track: currentTrack } = get();
      const isCollection =
        Boolean(opts?.collection) ||
        origin?.kind === 'album' ||
        origin?.kind === 'playlist' ||
        origin?.kind === 'artist';

      if (isCollection && contextQueue && contextQueue.length > 0) {
        const playableContext = contextQueue.filter(isTrackPlayable);
        const refIdx = playableContext.indexOf(track);
        const collectionIdx =
          refIdx >= 0 ? refIdx : playableContext.findIndex((t) => t.id === track.id);
        const targetIdx = collectionIdx >= 0 ? collectionIdx : 0;

        // Kugou-style toggle play/pause: same collection context & same active index.
        const isSameCollection =
          currentTrack?.id === track.id &&
          queueIndex === targetIdx &&
          queue.length === playableContext.length &&
          queue.every((t, i) => t.id === playableContext[i].id);
        if (isSameCollection) {
          await get().togglePlayPause();
          return;
        }

        await get().playTrack(track, playableContext, {
          mode: 'manual',
          origin,
          startIndex: targetIdx,
        });
        return;
      }

      if (queue.length === 0) {
        // A2 on an empty queue plays ONLY the clicked track.
        await get().playTrack(track, [track], {
          mode: 'manual',
          origin,
          startIndex: 0,
        });
        return;
      }

      // A2 Kugou-style toggle play/pause: clicking the currently playing track never inserts a duplicate or restarts.
      const sameRecording =
        !currentTrack?.recordingVersion ||
        !track.recordingVersion ||
        currentTrack.recordingVersion === track.recordingVersion;
      if (currentTrack?.id === track.id && sameRecording) {
        await get().togglePlayPause();
        return;
      }

      // A2: insert a fresh copy right after the current item and play that exact occurrence.
      const insertAt = Math.min(queue.length, Math.max(0, queueIndex + 1));
      const nextQueue = [...queue.slice(0, insertAt), track, ...queue.slice(insertAt)];
      await get().playTrack(track, nextQueue, {
        mode: 'manual',
        origin,
        startIndex: insertAt,
      });
    },

    playNextInQueue: (input) => {
      // A3: pure insertion at queueIndex + 1; never dedupe, exclude current, or switch playback.
      const items = (Array.isArray(input) ? input : [input]).filter(isTrackPlayable);
      if (items.length === 0) return;
      const { queue, queueIndex } = get();
      if (queue.length === 0) {
        void get().playTrack(items[0], items, { startIndex: 0 });
        return;
      }
      const insertAt = Math.min(queue.length, Math.max(0, queueIndex + 1));
      const nextQueue = [...queue.slice(0, insertAt), ...items, ...queue.slice(insertAt)];
      set({ queue: nextQueue, queueIndex });
      claimLocalControl();
    },

    addToQueue: (input) => {
      const items = (Array.isArray(input) ? input : [input]).filter(isTrackPlayable);
      if (items.length === 0) return;
      const { queue } = get();
      if (queue.length === 0) {
        void get().playTrack(items[0], items, { startIndex: 0 });
        return;
      }
      set({ queue: [...queue, ...items] });
      claimLocalControl();
    },

    removeFromQueue: (index) => {
      const { queue, queueIndex } = get();
      if (index < 0 || index >= queue.length) return;
      // The current playing track cannot be removed from the queue (Product-Spec §4).
      if (index === queueIndex) return;
      const nextQueue = queue.filter((_, i) => i !== index);
      let nextIndex = queueIndex;
      if (index < queueIndex) {
        nextIndex = queueIndex - 1;
      }
      set({ queue: nextQueue, queueIndex: nextIndex });
      claimLocalControl();
    },

    moveQueueItem: (from, to) => {
      const { queue, queueIndex } = get();
      if (from === to || from < 0 || to < 0 || from >= queue.length || to >= queue.length) return;
      const nextQueue = [...queue];
      const [moved] = nextQueue.splice(from, 1);
      nextQueue.splice(to, 0, moved);
      let nextIndex = queueIndex;
      if (from === queueIndex) {
        nextIndex = to;
      } else if (from < queueIndex && to >= queueIndex) {
        nextIndex = queueIndex - 1;
      } else if (from > queueIndex && to <= queueIndex) {
        nextIndex = queueIndex + 1;
      }
      set({ queue: nextQueue, queueIndex: nextIndex });
      claimLocalControl();
    },

    clearQueue: () => {
      const current = get().track;
      if (current) {
        set({ queue: [current], queueIndex: 0 });
        claimLocalControl();
      } else {
        set({ queue: [], queueIndex: -1, needsAudioLoad: false });
        claimLocalControl({ skipSync: true });
        void apiSaveCheckpoint({ clear: true }).catch(() => {
          // non-blocking
        });
      }
    },

    togglePlayPause: async () => {
      const { status, track, queue, queueIndex, needsAudioLoad, positionSec } = get();
      if (status === 'playing') {
        const pos = get().getInterpolatedPositionSec();
        try {
          await audioPause();
        } catch (err) {
          toastError(err, '暂停播放失败');
          return;
        }
        writePlaybackClock(pos);
        set({
          status: 'paused',
          positionSec: pos,
          localPerfTimestampMs: playbackClock.localPerfTimestampMs,
        });
        listenTracker.lastTickMs = null;
        claimLocalControl({ syncNow: true });
      } else if (status === 'paused') {
        if (needsAudioLoad && track) {
          await get().playTrack(track, queue, {
            startPositionSec: positionSec,
            mode: 'manual',
            ...(queueIndex >= 0 ? { startIndex: queueIndex } : {}),
          });
          return;
        }
        try {
          await audioResume();
        } catch (err) {
          toastError(err, '继续播放失败');
          return;
        }
        writePlaybackClock(playbackClock.positionSec);
        set({ status: 'playing', localPerfTimestampMs: playbackClock.localPerfTimestampMs });
        listenTracker.lastTickMs = playbackClock.localPerfTimestampMs;
        claimLocalControl();
      } else if (track) {
        await get().playTrack(track, queue, {
          startPositionSec: needsAudioLoad ? positionSec : undefined,
          mode: 'manual',
          ...(queueIndex >= 0 ? { startIndex: queueIndex } : {}),
        });
      }
    },

    playNext: async (manual = true) => {
      const { queue, queueIndex, playMode, track } = get();
      if (queue.length === 0) return;
      // Sleep timer "end of track": stop instead of auto-advancing once.
      if (!manual && useSleepTimerStore.getState().consumeEndOfTrack()) return;

      const decision = manual
        ? resolveManualNext(queue, queueIndex, playMode, Math.random, isTrackPlayable)
        : resolveAutoAdvance(queue, queueIndex, playMode, Math.random, isTrackPlayable);

      if (decision.type === 'stop') return;

      if (decision.type === 'repeat') {
        if (track) {
          await get().playTrack(track, queue, {
            mode: 'repeat',
            ...(queueIndex >= 0 ? { startIndex: queueIndex } : {}),
          });
        }
        return;
      }

      const candidate = queue[decision.index];
      if (candidate) {
        await get().playTrack(candidate, queue, {
          mode: manual ? 'manual' : 'auto',
          startIndex: decision.index,
        });
      }
    },

    playPrev: async () => {
      const { queue, queueIndex } = get();
      if (queue.length === 0) return;
      const prevIdx = resolvePrevIndex(queue, queueIndex, isTrackPlayable);
      const candidate = prevIdx >= 0 ? queue[prevIdx] : undefined;
      if (candidate) {
        await get().playTrack(candidate, queue, { mode: 'manual', startIndex: prevIdx });
      }
    },

    seek: async (positionSec) => {
      const prevState = get();
      const prevPositionSec =
        prevState.status === 'playing'
          ? prevState.getInterpolatedPositionSec()
          : Math.max(0, prevState.positionSec);
      const clamped = Math.max(0, Math.min(prevState.durationSec || positionSec, positionSec));
      const nowPerf = performance.now();
      seekGuard.targetSec = clamped;
      seekGuard.expiresAtPerfMs = nowPerf + 300;
      writePlaybackClock(clamped);
      set({
        positionSec: clamped,
        localPerfTimestampMs: nowPerf,
      });
      // Seeking does not add to accumulated listen time
      listenTracker.lastTickMs = prevState.status === 'playing' ? nowPerf : null;
      claimLocalControl();

      if (get().needsAudioLoad) {
        // Track is restored in paused state and not yet loaded in Rust; `playTrack` will pass `positionSec`
        return;
      }
      try {
        await audioSeek({ positionSec: clamped });
      } catch (err) {
        // Roll back the optimistic position so paused/playing UI never sticks at a
        // target the engine rejected, and drop the stale-position guard window.
        seekGuard.expiresAtPerfMs = 0;
        writePlaybackClock(prevPositionSec);
        set({
          positionSec: prevPositionSec,
          localPerfTimestampMs: performance.now(),
        });
        if (get().status === 'playing') {
          listenTracker.lastTickMs = performance.now();
        }
        toastError(err, '跳转播放进度失败');
      }
    },

    setVolume: async (volume) => {
      const prev = get();
      const prevVolumeState = {
        volume: prev.volume,
        muted: prev.muted,
        prevVolume: prev.prevVolume,
      };
      const clamped = Math.max(0, Math.min(1, volume));
      set({
        volume: clamped,
        muted: clamped === 0,
        ...(clamped > 0 ? { prevVolume: clamped } : {}),
      });
      get().persistLocalPlaybackNow();
      try {
        await audioSetVolume({ volume: clamped });
      } catch (err) {
        set(prevVolumeState);
        get().persistLocalPlaybackNow();
        toastError(err, '设置音量失败');
      }
    },

    toggleMute: async () => {
      const { muted, volume, prevVolume } = get();
      if (muted || volume === 0) {
        const target = prevVolume > 0.02 ? prevVolume : 0.7;
        await get().setVolume(target);
      } else {
        const prevVolumeState = { volume, muted, prevVolume };
        set({ prevVolume: volume, muted: true, volume: 0 });
        get().persistLocalPlaybackNow();
        try {
          await audioSetVolume({ volume: 0 });
        } catch (err) {
          set(prevVolumeState);
          get().persistLocalPlaybackNow();
          toastError(err, '设置音量失败');
        }
      }
    },

    setQuality: async (quality) => {
      set({ quality });
      get().persistLocalPlaybackNow();
      try {
        await audioSetQuality({ quality });
      } catch {
        // Some builds apply quality on next play
      }
    },

    setCrossfade: async (durationMs) => {
      const prevCrossfadeMs = get().crossfadeMs;
      const clamped = Math.max(0, Math.min(12000, Math.round(durationMs)));
      set({ crossfadeMs: clamped });
      get().persistLocalPlaybackNow();
      try {
        await audioSetCrossfade({ durationMs: clamped });
      } catch (err) {
        set({ crossfadeMs: prevCrossfadeMs });
        get().persistLocalPlaybackNow();
        toastError(err, '设置交叉淡入淡出失败');
      }
    },

    setReplayGain: async (enabled) => {
      const prevEnabled = get().replayGainEnabled;
      set({ replayGainEnabled: enabled });
      get().persistLocalPlaybackNow();
      try {
        await audioSetReplayGain({ enabled, preampDb: 0 });
      } catch (err) {
        set({ replayGainEnabled: prevEnabled });
        get().persistLocalPlaybackNow();
        toastError(err, '设置音量均衡失败');
      }
    },

    cyclePlayMode: () => {
      const next = nextPlayMode(get().playMode);
      set({ playMode: next });
      get().persistLocalPlaybackNow(true);
      showToast('info', '已切换为：{p0}', {
        paramKeys: { p0: PLAY_MODE_LABELS[next] },
        durationMs: 1800,
      });
    },

    setStageOpen: (open) => {
      set({ stageOpen: open });
    },

    toggleShowTranslation: () => {
      const next = !get().showTranslation;
      set({ showTranslation: next });
      useLyricsSettingsStore.getState().setShowTranslation(next);
    },

    toggleLyricsWindow: async (visible) => {
      try {
        const res = await lyricsWindowToggle(visible === undefined ? {} : { visible });
        set({
          lyricsWindowVisible: res.visible,
          lyricsClickThrough: res.clickThrough,
        });
      } catch {
        // ignore in preview
      }
    },

    setLyricsWindowVisible: (visible, clickThrough) => {
      set((s) => ({
        lyricsWindowVisible: visible,
        lyricsClickThrough: clickThrough !== undefined ? clickThrough : s.lyricsClickThrough,
      }));
    },

    setLyricsClickThrough: async (enabled) => {
      try {
        const res = await lyricsWindowSetClickThrough({ enabled });
        set({
          lyricsWindowVisible: res.visible,
          lyricsClickThrough: res.clickThrough,
        });
      } catch {
        // ignore
      }
    },

    setMiniWindowState: (visible, expanded) => {
      set({
        miniWindowVisible: visible,
        miniWindowExpanded: expanded,
      });
    },

    setWindowActive: (active) => {
      if (get().windowActive === active) return;
      set({ windowActive: active });
    },

    loadLyricsForTrack: async (trackId, force = false) => {
      if (!force && get().lyricsTrackId === trackId && get().lyrics) return;
      set({
        lyricsLoading: true,
        lyricsTrackId: trackId,
        lyrics: null,
        lyricsPreview: null,
        lyricsError: null,
      });
      try {
        const res = await apiFetchLyrics({ trackId });
        if (get().lyricsTrackId === trackId) {
          set({ lyrics: res, lyricsLoading: false, lyricsError: null });
        }
      } catch (err) {
        if (get().lyricsTrackId === trackId) {
          set({ lyrics: null, lyricsLoading: false, lyricsError: normalizeIpcError(err) });
        }
      }
    },

    applyLyricsUpdate: (trackId, lyrics) => {
      if (get().track?.id === trackId || get().lyricsTrackId === trackId) {
        set({
          lyrics,
          lyricsPreview: null,
          lyricsTrackId: trackId,
          lyricsLoading: false,
          lyricsError: null,
        });
      }
    },

    setLyricsPreview: (trackId, lyrics) => {
      set({ lyricsPreview: { trackId, lyrics } });
    },

    clearLyricsPreview: () => {
      if (get().lyricsPreview !== null) {
        set({ lyricsPreview: null });
      }
    },

    syncTrackMetadata: (updated) => {
      set((s) => ({
        track: s.track?.id === updated.id ? { ...s.track, ...updated } : s.track,
        queue: s.queue.map((t) => (t.id === updated.id ? { ...t, ...updated } : t)),
      }));
      get().persistLocalPlaybackNow();
    },

    persistLocalPlaybackNow: (immediate = false) => {
      const suffix = getAccountStorageSuffix();
      const st = get();
      const store = ensurePersistedStoreCache();

      // Preferences are always persisted independently of queue emptiness.
      store.prefs = {
        playMode: st.playMode,
        volume: st.volume,
        muted: st.muted,
        prevVolume: st.prevVolume,
        quality: st.quality,
        crossfadeMs: st.crossfadeMs,
        replayGainEnabled: st.replayGainEnabled,
      };

      if (suffix) {
        store.activeAccountKey = suffix;
        const prevAccount = store.accounts[suffix];
        if (st.queue.length === 0 && !st.track) {
          store.accounts[suffix] = {
            queue: [],
            queueIndex: -1,
            trackId: null,
            positionSec: 0,
            updatedAt: Date.now(),
            appliedCheckpoint: prevAccount?.appliedCheckpoint ?? null,
          };
        } else {
          const pos = Math.floor(Math.max(0, st.getInterpolatedPositionSec()));
          const sourceQueue = st.queue.length > 0 ? st.queue : st.track ? [st.track] : [];
          const rawIndex =
            st.queueIndex >= 0 && st.queueIndex < sourceQueue.length
              ? st.queueIndex
              : st.track
                ? sourceQueue.findIndex((t) => t.id === st.track?.id)
                : -1;
          let boundedQueue = sourceQueue;
          let boundedIndex = rawIndex;
          if (sourceQueue.length > MAX_LOCAL_PERSISTED_QUEUE) {
            // Keep the window centered on the current track so restoring never jumps to the wrong row.
            const anchor = rawIndex >= 0 ? rawIndex : 0;
            const start = Math.max(
              0,
              Math.min(
                sourceQueue.length - MAX_LOCAL_PERSISTED_QUEUE,
                anchor - Math.floor(MAX_LOCAL_PERSISTED_QUEUE / 2)
              )
            );
            boundedQueue = sourceQueue.slice(start, start + MAX_LOCAL_PERSISTED_QUEUE);
            boundedIndex = rawIndex >= 0 ? rawIndex - start : -1;
          }
          const safeIndex = boundedIndex >= 0 && boundedIndex < boundedQueue.length ? boundedIndex : -1;
          store.accounts[suffix] = {
            queue: boundedQueue,
            queueIndex: safeIndex,
            trackId: safeIndex >= 0 ? st.track?.id ?? null : null,
            positionSec: safeIndex >= 0 ? pos : 0,
            updatedAt: Date.now(),
            appliedCheckpoint: prevAccount?.appliedCheckpoint ?? null,
          };
        }
      }

      flushPersistedStoreSave(immediate);
    },

    hydrateSessionPlayback: async () => {
      ensureLifecycleListeners();
      const sessionSuffix = getAccountStorageSuffix();

      // 1. Load listening preferences
      try {
        const prefRes = await apiGetPreferences();
        if (getAccountStorageSuffix() !== sessionSuffix) return;
        if (prefRes?.preferences) {
          set({ preferences: prefRes.preferences });
        }
      } catch {
        // keep defaults
      }

      // 2. Load native persisted store (`playback_state.json`) & migrate legacy localStorage once
      const suffix = sessionSuffix;
      let loadedStore: PersistedPlaybackStore = {
        version: 1,
        deviceId: null,
        activeAccountKey: null,
        prefs: {},
        accounts: {},
      };
      try {
        loadedStore = await playbackStateLoad();
      } catch {
        // fall back to empty store
      }
      if (getAccountStorageSuffix() !== sessionSuffix) return;

      persistedStoreCache = {
        version: loadedStore.version || 1,
        deviceId: loadedStore.deviceId ?? null,
        activeAccountKey: loadedStore.activeAccountKey ?? null,
        prefs: loadedStore.prefs ? { ...loadedStore.prefs } : {},
        accounts: loadedStore.accounts ? { ...loadedStore.accounts } : {},
      };
      persistedStoreLoaded = true;

      let migrated = false;
      if (!persistedStoreCache.deviceId) {
        getOrCreateDeviceId();
        migrated = true;
      }

      const legacySnapshot = suffix ? readLegacyLocalPlaybackSnapshot(suffix) : null;
      const legacyReceipt = suffix ? readLegacyAppliedCheckpoint(suffix) : null;
      if (suffix) {
        persistedStoreCache.activeAccountKey = suffix;
        const existingAccount = persistedStoreCache.accounts[suffix];
        // Migrate the legacy snapshot only once: an existing account entry (even an
        // intentionally emptied queue) means the native store is already authoritative.
        if (!existingAccount && legacySnapshot) {
          persistedStoreCache.accounts[suffix] = {
            queue: legacySnapshot.queue,
            queueIndex: legacySnapshot.queueIndex,
            trackId: legacySnapshot.trackId,
            positionSec: legacySnapshot.positionSec,
            updatedAt: legacySnapshot.updatedAt,
            appliedCheckpoint: legacyReceipt ?? null,
          };
          migrated = true;
        } else if (existingAccount && !existingAccount.appliedCheckpoint && legacyReceipt) {
          existingAccount.appliedCheckpoint = legacyReceipt;
          migrated = true;
        }
        if (!persistedStoreCache.prefs.playMode && legacySnapshot?.playMode) {
          persistedStoreCache.prefs.playMode = legacySnapshot.playMode;
          migrated = true;
        }
      }

      // 3. Restore playback preferences independently of queue state & push to Rust audio engine
      const p = persistedStoreCache.prefs;
      const prefPatch: Partial<PlayerStoreState> = {};
      if (p.playMode) {
        prefPatch.playMode = normalizePlayMode(p.playMode);
      }
      if (typeof p.volume === 'number' && Number.isFinite(p.volume)) {
        prefPatch.volume = Math.max(0, Math.min(1, p.volume));
      }
      if (typeof p.muted === 'boolean') {
        prefPatch.muted = p.muted;
      }
      if (typeof p.prevVolume === 'number' && Number.isFinite(p.prevVolume) && p.prevVolume > 0) {
        prefPatch.prevVolume = Math.max(0, Math.min(1, p.prevVolume));
      }
      if (isValidAudioQuality(p.quality)) {
        prefPatch.quality = p.quality;
      }
      if (typeof p.crossfadeMs === 'number' && Number.isFinite(p.crossfadeMs)) {
        prefPatch.crossfadeMs = Math.max(0, Math.min(12000, Math.round(p.crossfadeMs)));
      }
      if (typeof p.replayGainEnabled === 'boolean') {
        prefPatch.replayGainEnabled = p.replayGainEnabled;
      }

      if (Object.keys(prefPatch).length > 0) {
        applyingRemote = true;
        set(prefPatch);
        applyingRemote = false;

        const targetVol = prefPatch.muted ? 0 : prefPatch.volume;
        const syncTasks: Array<Promise<unknown>> = [];
        if (targetVol !== undefined) {
          syncTasks.push(audioSetVolume({ volume: targetVol }).catch(() => {}));
        }
        if (prefPatch.quality !== undefined) {
          syncTasks.push(audioSetQuality({ quality: prefPatch.quality }).catch(() => {}));
        }
        if (prefPatch.crossfadeMs !== undefined) {
          syncTasks.push(audioSetCrossfade({ durationMs: prefPatch.crossfadeMs }).catch(() => {}));
        }
        if (prefPatch.replayGainEnabled !== undefined) {
          syncTasks.push(
            audioSetReplayGain({ enabled: prefPatch.replayGainEnabled, preampDb: 0 }).catch(() => {})
          );
        }
        if (syncTasks.length > 0) {
          await Promise.allSettled(syncTasks);
        }
      }
      if (getAccountStorageSuffix() !== sessionSuffix) return;
      prefsHydrated = true;

      // 4. Restore local per-account queue & progress in PAUSED state (never auto-play),
      //    and also reconcile when Rust already returned a live track before hydrate ran (e.g. HMR).
      if (suffix && (!get().track || get().queue.length === 0)) {
        const currentTrack = get().track;
        const accountSaved = persistedStoreCache.accounts[suffix];
        const validQueue =
          accountSaved && Array.isArray(accountSaved.queue)
            ? accountSaved.queue.filter(
                (t): t is UnifiedTrack => Boolean(t && typeof t.id === 'string' && t.id.trim().length > 0)
              )
            : [];

        if (!currentTrack) {
          if (validQueue.length > 0 && accountSaved) {
            const savedIdx = accountSaved.queueIndex;
            const targetIdx =
              Number.isInteger(savedIdx) && savedIdx >= 0 && savedIdx < validQueue.length
                ? savedIdx
                : accountSaved.trackId
                  ? validQueue.findIndex((t) => t.id === accountSaved.trackId)
                  : savedIdx;
            const resolvedIdx =
              targetIdx >= 0 && targetIdx < validQueue.length
                ? targetIdx
                : Math.max(0, Math.min(validQueue.length - 1, accountSaved.queueIndex));
            const restoredTrack = validQueue[resolvedIdx];
            const restoredPos =
              typeof accountSaved.positionSec === 'number' && Number.isFinite(accountSaved.positionSec)
                ? Math.max(0, accountSaved.positionSec)
                : 0;

            if (restoredTrack) {
              applyingRemote = true;
              writePlaybackClock(restoredPos, 0);
              set({
                queue: validQueue,
                queueIndex: resolvedIdx,
                track: restoredTrack,
                positionSec: restoredPos,
                durationSec: restoredTrack.duration ?? 0,
                status: 'paused',
                needsAudioLoad: true,
                localPerfTimestampMs: playbackClock.localPerfTimestampMs,
              });
              applyingRemote = false;

              void get().loadLyricsForTrack(restoredTrack.id);
              const coverUrl = resolveMediaUrl(restoredTrack.coverUrl);
              void extractCoverPalette(coverUrl).then((palette) => {
                if (get().track?.id === restoredTrack.id) {
                  set({ palette });
                }
              });
            }
          }
        } else if (get().queue.length === 0) {
          if (validQueue.length > 0) {
            const existingIdx = validQueue.findIndex((t) => t.id === currentTrack.id);
            const nextQueue = existingIdx >= 0 ? validQueue : [currentTrack, ...validQueue];
            const nextIndex = existingIdx >= 0 ? existingIdx : 0;
            applyingRemote = true;
            set({ queue: nextQueue, queueIndex: nextIndex });
            applyingRemote = false;
          } else {
            applyingRemote = true;
            set({ queue: [currentTrack], queueIndex: 0 });
            applyingRemote = false;
          }
        }
      }

      if (migrated) {
        flushPersistedStoreSave(true);
      }

      // 5. Check remote cross-device checkpoint summary (lightweight `?summary=1`)
      await get().checkRemoteCheckpoint({ force: true });
    },

    checkRemoteCheckpoint: async (opts) => {
      const suffix = getAccountStorageSuffix();
      if (!suffix || remoteCheckInFlight) return;

      const now = Date.now();
      if (!opts?.force && now - lastRemoteSummaryCheckMs < REMOTE_SUMMARY_POLL_MIN_INTERVAL_MS) {
        return;
      }

      const initialState = get();
      if (initialState.status === 'playing' || initialState.status === 'loading') {
        return;
      }

      remoteCheckInFlight = true;
      lastRemoteSummaryCheckMs = now;
      const reqMutationVersion = localMutationVersion;
      const localDeviceId = getOrCreateDeviceId();

      try {
        const summaryRes = await apiGetCheckpoint({ summary: true });
        if (getAccountStorageSuffix() !== suffix || localMutationVersion !== reqMutationVersion) {
          return;
        }

        const summary = summaryRes?.checkpoint;
        const receipt = readAppliedCheckpoint(suffix);
        if (!canCheckRemoteCheckpoint(summary, localDeviceId, receipt)) {
          return;
        }

        const currentState = get();
        if (currentState.status === 'playing' || currentState.status === 'loading') {
          return;
        }

        // Already applied this exact revision & queue selection on a previous load: restore label only
        if (
          receipt &&
          summary.revision === receipt.revision &&
          !receipt.locallyClaimed &&
          receipt.fingerprint === selectionFingerprint(currentState.track?.id ?? null, currentState.queue)
        ) {
          const label = summary.deviceLabel?.trim() || DEFAULT_DEVICE_LABEL;
          set({
            syncedSourceLabel: label,
            checkpointHint: {
              deviceLabel: label,
              updatedAt: summary.updatedAt != null ? String(summary.updatedAt) : null,
            },
          });
          return;
        }

        // Fetch full checkpoint with resolved `track` and `queueTracks` inside `res.checkpoint`
        const fullRes = await apiGetCheckpoint({ summary: false });
        if (getAccountStorageSuffix() !== suffix || localMutationVersion !== reqMutationVersion) {
          return;
        }

        const checkpoint = fullRes?.checkpoint;
        if (
          !checkpoint ||
          checkpoint.revision < summary.revision ||
          !canCheckRemoteCheckpoint(checkpoint, localDeviceId, readAppliedCheckpoint(suffix))
        ) {
          return;
        }

        const latestState = get();
        if (latestState.status === 'playing' || latestState.status === 'loading') {
          return;
        }

        const plan = resolveRemoteCheckpointPlan(checkpoint);
        if (!plan) return;

        const isSameTrack = Boolean(
          latestState.track?.id && latestState.track.id === plan.targetTrack.id
        );
        // Aligned with Web & Android: preserve local progress on same track; reset to 0s on track switch
        const nextPositionSec =
          isSameTrack && latestState.positionSec > 0 ? latestState.positionSec : 0;
        const label =
          checkpoint.deviceLabel?.trim() || summary.deviceLabel?.trim() || DEFAULT_DEVICE_LABEL;

        const restoredPayload = buildCenteredCheckpointPayload(
          plan.targetTrack,
          plan.playableQueue,
          plan.targetIndex,
          nextPositionSec
        );
        lastSyncedFingerprint = checkpointPayloadFingerprint(restoredPayload);

        applyingRemote = true;
        writePlaybackClock(nextPositionSec, 0);
        set({
          track: plan.targetTrack,
          queue: plan.playableQueue,
          queueIndex: plan.targetIndex,
          positionSec: nextPositionSec,
          durationSec: plan.targetTrack.duration ?? 0,
          status: 'paused',
          needsAudioLoad: true,
          pendingCheckpoint: checkpoint,
          syncedSourceLabel: label,
          checkpointHint: {
            deviceLabel: label,
            updatedAt: checkpoint.updatedAt != null ? String(checkpoint.updatedAt) : null,
          },
          localPerfTimestampMs: playbackClock.localPerfTimestampMs,
        });
        applyingRemote = false;

        writeAppliedCheckpoint(suffix, {
          revision: checkpoint.revision,
          fingerprint: selectionFingerprint(plan.targetTrack.id, plan.playableQueue),
          locallyClaimed: false,
        });
        get().persistLocalPlaybackNow();

        void get().loadLyricsForTrack(plan.targetTrack.id);
        const coverUrl = resolveMediaUrl(plan.targetTrack.coverUrl);
        void extractCoverPalette(coverUrl).then((palette) => {
          if (get().track?.id === plan.targetTrack.id) {
            set({ palette });
          }
        });
      } catch {
        // Silent auto-sync: never surface network/offline errors to the user
      } finally {
        applyingRemote = false;
        remoteCheckInFlight = false;
      }
    },

    saveCheckpointNow: async (opts) => {
      if (applyingRemote) return;
      const suffix = getAccountStorageSuffix();
      if (!suffix) return;

      const executeWrite = async () => {
        if (applyingRemote || checkpointWriteInFlight) return;
        const currentSuffix = getAccountStorageSuffix();
        if (!currentSuffix || currentSuffix !== suffix) return;

        const st = get();
        if (!st.track) return;

        const attemptMutationVersion = localMutationVersion;
        if (!opts?.force && attemptMutationVersion === savedMutationVersion) {
          return;
        }

        const payload = buildCenteredCheckpointPayload(
          st.track,
          st.queue,
          st.queueIndex,
          st.getInterpolatedPositionSec()
        );
        const fp = checkpointPayloadFingerprint(payload);
        if (!opts?.force && fp === lastSyncedFingerprint && st.status === 'playing') {
          savedMutationVersion = attemptMutationVersion;
          return;
        }

        checkpointWriteInFlight = true;
        try {
          const res = await apiSaveCheckpoint(payload);
          if (getAccountStorageSuffix() !== currentSuffix) return;
          lastSyncedFingerprint = fp;
          savedMutationVersion = attemptMutationVersion;
          if (res?.checkpoint?.revision) {
            const existing = readAppliedCheckpoint(currentSuffix);
            const nextRev = Math.max(existing?.revision ?? 0, res.checkpoint.revision);
            writeAppliedCheckpoint(currentSuffix, {
              revision: nextRev,
              fingerprint: null,
              locallyClaimed: true,
            });
          }
        } catch {
          // Non-blocking; retry will occur on next pause / hide / control action
        } finally {
          checkpointWriteInFlight = false;
          if (localMutationVersion !== attemptMutationVersion && checkpointSaveTimer === null) {
            void get().saveCheckpointNow();
          }
        }
      };

      cancelCheckpointTimer();
      if (opts?.immediate) {
        await executeWrite();
        return;
      }

      checkpointSaveTimer = window.setTimeout(() => {
        checkpointSaveTimer = null;
        void executeWrite();
      }, CHECKPOINT_SYNC_DEBOUNCE_MS);
    },

    updatePreference: async (key, value) => {
      const prev = get().preferences;
      set({ preferences: { ...prev, [key]: value } });
      try {
        // `songClickAction` has no UI consumer anymore; keep forwarding it so existing
        // persisted preferences round-trip without changing the storage shape.
        const payload =
          key === 'songClickAction'
            ? { songClickAction: value as SongClickAction }
            : { showLyricInterludes: value as boolean };
        await apiSavePreferences(payload);
      } catch {
        set({ preferences: prev });
      }
    },

    resetSessionState: () => {
      playRequestSeq += 1;
      cancelCheckpointTimer();
      useSleepTimerStore.getState().cancel();
      applyingRemote = false;
      prefsHydrated = false;
      localMutationVersion = 0;
      savedMutationVersion = 0;
      lastSyncedFingerprint = '';
      lastRemoteSummaryCheckMs = 0;
      resetFftBuffer();
      resetListenTracker(null);
      seekGuard.expiresAtPerfMs = 0;
      lastStateTimestampMs = 0;
      writePlaybackClock(0, 0);
      void audioPause().catch(() => {});
      void audioSetFftEnabled({ enabled: false }).catch(() => {});
      set({
        status: 'idle',
        track: null,
        positionSec: 0,
        durationSec: 0,
        bufferedSec: 0,
        queue: [],
        queueIndex: -1,
        needsAudioLoad: false,
        syncedSourceLabel: null,
        checkpointHint: null,
        pendingCheckpoint: null,
        stageOpen: false,
        fftEnabled: false,
        lyrics: null,
        lyricsPreview: null,
        lyricsTrackId: null,
        palette: DEFAULT_PALETTE,
        error: null,
      });
    },
  };
});

export function selectStageLyrics(s: PlayerStoreState): LyricsResponse | null {
  return s.lyricsPreview && s.lyricsPreview.trackId === s.track?.id
    ? s.lyricsPreview.lyrics
    : s.lyrics;
}

// Persist `playMode` even when mutated directly via `usePlayerStore.setState({ playMode })` (e.g., PlayerBar)
usePlayerStore.subscribe((state, prev) => {
  if (!applyingRemote && state.playMode !== prev.playMode) {
    state.persistLocalPlaybackNow();
  }
});

// Translation visibility has one owner (lyricsSettingsStore, persisted); keep the main
// window's player state in sync when the desktop lyrics window toggles it.
useLyricsSettingsStore.subscribe((state, prev) => {
  if (state.showTranslation !== prev.showTranslation) {
    const current = usePlayerStore.getState();
    if (current.showTranslation !== state.showTranslation) {
      usePlayerStore.setState({ showTranslation: state.showTranslation });
    }
  }
});

// Expose the cover palette as CSS custom properties so shell surfaces (player bar,
// sidebar, mini window, desktop lyrics) can share the active track's color mood.
usePlayerStore.subscribe((state, prev) => {
  if (state.palette === prev.palette || typeof document === 'undefined') return;
  const root = document.documentElement;
  state.palette.forEach((rgb, index) => {
    root.style.setProperty(
      `--ft-cover-${index + 1}`,
      `rgb(${Math.round(rgb[0])}, ${Math.round(rgb[1])}, ${Math.round(rgb[2])})`
    );
  });
});
