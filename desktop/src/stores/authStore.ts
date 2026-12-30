import { create } from 'zustand';
import {
  buildGoogleStartUrl,
  deriveCodeChallenge,
  generateCodeVerifier,
  googleCallbackErrorMessage,
  googleExchangeErrorMessage,
  normalizeInstanceOrigin,
  parseGoogleCallbackUrl,
  type PendingGoogleAuth,
} from '../core/googleAuth';
import {
  apiChangePassword,
  apiCheckInstance,
  apiGetCachedSession,
  apiGetSession,
  apiGoogleExchange,
  apiGoogleStatus,
  apiLogin,
  apiLogout,
  cancelGoogleLoopbackListener,
  normalizeIpcError,
  openExternalUrl,
  startGoogleLoopbackListener,
  type GoogleLoginStatus,
} from '../lib/ipc';
import { t, type MessageKey } from '../i18n';
import type { LocalizedError } from '../i18n/errorMessages';
import { GENERIC_ERROR_KEY } from '../i18n/keys';
import { clearBrowsingSnapshot } from '../lib/browsingSnapshot';
import type { SessionUser } from '../types/ipc';
import { useEntityCacheStore } from './entityCacheStore';
import { showToast } from './toastStore';

function authError(
  code: string,
  messageKey: MessageKey,
  params?: Record<string, string | number>
): LocalizedError {
  return { code, messageKey, params, message: t(messageKey, params) };
}

/** Remembered instance address; empty until the user signs in once (no hardcoded default). */
const LAST_BASE_URL_KEY = 'flaretune.desktop.lastBaseUrl';
const PENDING_GOOGLE_KEY = 'flaretune.desktop.googleAuth';

function readLastBaseUrl(): string {
  if (typeof window === 'undefined') return '';
  try {
    return window.localStorage.getItem(LAST_BASE_URL_KEY) ?? '';
  } catch {
    return '';
  }
}

function writeLastBaseUrl(url: string): void {
  if (typeof window === 'undefined') return;
  try {
    if (url) window.localStorage.setItem(LAST_BASE_URL_KEY, url);
  } catch {
    // ignore storage errors
  }
}

function readPendingGoogleAuth(): PendingGoogleAuth | null {
  if (typeof window === 'undefined') return null;
  try {
    const raw = window.localStorage.getItem(PENDING_GOOGLE_KEY);
    if (!raw) return null;
    const parsed = JSON.parse(raw) as Partial<PendingGoogleAuth>;
    if (
      typeof parsed.origin !== 'string' ||
      !parsed.origin ||
      typeof parsed.verifier !== 'string' ||
      !parsed.verifier ||
      typeof parsed.startedAt !== 'number'
    ) {
      return null;
    }
    // Server-side OAuth transactions expire after 10 minutes; drop stale local state too.
    if (Date.now() - parsed.startedAt > 10 * 60_000) {
      window.localStorage.removeItem(PENDING_GOOGLE_KEY);
      return null;
    }
    return {
      origin: parsed.origin,
      verifier: parsed.verifier,
      port: typeof parsed.port === 'number' && Number.isInteger(parsed.port) ? parsed.port : 0,
      startedAt: parsed.startedAt,
    };
  } catch {
    return null;
  }
}

function writePendingGoogleAuth(pending: PendingGoogleAuth | null): void {
  if (typeof window === 'undefined') return;
  try {
    if (pending) {
      window.localStorage.setItem(PENDING_GOOGLE_KEY, JSON.stringify(pending));
    } else {
      window.localStorage.removeItem(PENDING_GOOGLE_KEY);
    }
  } catch {
    // ignore storage errors
  }
}

let googleProbeSeq = 0;
let googleLoginSeq = 0;
let activeGoogleCallbackUrl: string | null = null;
/** Bumped on explicit sign-in/sign-out so a slower `initSession` cannot overwrite it. */
let authGeneration = 0;

interface AuthStoreState {
  baseUrl: string;
  authenticated: boolean;
  mustChangePassword: boolean;
  sessionVerified: boolean;
  user: SessionUser | null;
  initializing: boolean;
  loading: boolean;
  error: LocalizedError | null;
  googleStatus: GoogleLoginStatus | null;
  googleProbeFailed: boolean;
  googleLoading: boolean;
  googleAwaiting: boolean;
  pendingGoogleOrigin: string;
  initSession: () => Promise<void>;
  handleSessionExpired: () => void;
  checkInstance: (baseUrl: string) => Promise<LocalizedError | null>;
  login: (baseUrl: string, username: string, password: string) => Promise<boolean>;
  changePassword: (currentPassword: string, newPassword: string) => Promise<boolean>;
  logout: () => Promise<void>;
  clearError: () => void;
  probeGoogleStatus: (baseUrl: string) => Promise<void>;
  startGoogleLogin: (baseUrl: string) => Promise<boolean>;
  reopenGoogleLogin: () => Promise<void>;
  cancelGoogleLogin: () => void;
  completeGoogleLogin: (callbackUrl: string) => Promise<boolean>;
  resetGoogleState: () => void;
}

const initialPendingGoogle = readPendingGoogleAuth();

export const useAuthStore = create<AuthStoreState>((set, get) => ({
  baseUrl: readLastBaseUrl(),
  authenticated: false,
  mustChangePassword: false,
  sessionVerified: false,
  user: null,
  initializing: true,
  loading: false,
  error: null,
  googleStatus: null,
  googleProbeFailed: false,
  googleLoading: false,
  googleAwaiting: Boolean(initialPendingGoogle),
  pendingGoogleOrigin: initialPendingGoogle?.origin ?? '',

  handleSessionExpired: () => {
    const prev = get();
    if (prev.baseUrl && prev.user?.accountId) {
      clearBrowsingSnapshot(prev.baseUrl, prev.user.accountId);
    }
    useEntityCacheStore.getState().clearAll();
    set({
      authenticated: false,
      mustChangePassword: false,
      sessionVerified: true,
      user: null,
      initializing: false,
      error: null,
    });
    showToast('info', '登录已过期，请重新登录');
  },

  initSession: async () => {
    const generation = authGeneration;
    set({ initializing: true, error: null });
    const maxAttempts = 15;
    let optimisticApplied = false;

    for (let attempt = 0; attempt < maxAttempts; attempt += 1) {
      try {
        const cached = await apiGetCachedSession();
        if (generation !== authGeneration) {
          set({ initializing: false });
          return;
        }
        if (cached.authenticated && !cached.mustChangePassword && cached.user) {
          const baseUrl = cached.baseUrl || readLastBaseUrl();
          if (baseUrl) writeLastBaseUrl(baseUrl);
          optimisticApplied = true;
          set({
            baseUrl,
            authenticated: true,
            mustChangePassword: false,
            sessionVerified: false,
            user: cached.user,
            initializing: false,
          });
        }
        break;
      } catch (err) {
        const normalized = normalizeIpcError(err);
        const isUnmanagedRace = normalized.message.includes('state not managed');
        if (isUnmanagedRace && attempt < maxAttempts - 1) {
          await new Promise((resolve) => window.setTimeout(resolve, 100));
          continue;
        }
        break;
      }
    }

    for (let attempt = 0; attempt < maxAttempts; attempt += 1) {
      try {
        const session = await apiGetSession();
        if (generation !== authGeneration) {
          set({ initializing: false });
          return;
        }
        const baseUrl = session.baseUrl || readLastBaseUrl();
        if (baseUrl) writeLastBaseUrl(baseUrl);
        if (!session.authenticated && optimisticApplied) {
          get().handleSessionExpired();
          return;
        }
        set({
          baseUrl,
          authenticated: session.authenticated,
          mustChangePassword: session.mustChangePassword,
          sessionVerified: true,
          user: session.user,
          initializing: false,
        });
        return;
      } catch (err) {
        const normalized = normalizeIpcError(err);
        const isUnmanagedRace = normalized.detail?.includes('state not managed') ?? false;
        if (isUnmanagedRace && attempt < maxAttempts - 1) {
          await new Promise((resolve) => window.setTimeout(resolve, 100));
          continue;
        }
        if (generation !== authGeneration) {
          set({ initializing: false });
          return;
        }
        if (optimisticApplied) {
          // Offline or transient failure: stay in the shell with cached snapshot.
          set({ sessionVerified: false, initializing: false });
          return;
        }
        set({
          authenticated: false,
          sessionVerified: false,
          user: null,
          initializing: false,
          error: normalized,
        });
        return;
      }
    }
  },

  checkInstance: async (baseUrl) => {
    const cleanedUrl = normalizeInstanceOrigin(baseUrl);
    if (!cleanedUrl) return authError('INVALID_REQUEST', '请输入实例地址');
    try {
      const status = await apiCheckInstance(cleanedUrl);
      if (status.state === 'ready') return null;
      if (status.state === 'recovery_required') {
        return authError('RECOVERY_REQUIRED', '实例处于恢复模式，请先完成升级或恢复');
      }
      if (status.state === 'upgrade_required') {
        return authError('UPGRADE_REQUIRED', '实例需要先完成数据库升级');
      }
      return authError('INSTANCE_UNAVAILABLE', '实例暂不可用（{p0}）', { p0: status.state });
    } catch (err) {
      const normalized = normalizeIpcError(err);
      return normalized.messageKey === GENERIC_ERROR_KEY && normalized.code === 'UNKNOWN_ERROR'
        ? authError('CONNECTION_FAILED', '无法连接实例')
        : normalized;
    }
  },

  login: async (baseUrl, username, password) => {
    const cleanedUrl = normalizeInstanceOrigin(baseUrl);
    if (!cleanedUrl) {
      set({ loading: false, error: authError('INVALID_REQUEST', '请输入实例地址') });
      return false;
    }
    set({ loading: true, error: null, baseUrl: cleanedUrl });
    try {
      const session = await apiLogin({
        baseUrl: cleanedUrl,
        username: username.trim(),
        password,
      });
      authGeneration += 1;
      const resolvedBase = session.baseUrl || cleanedUrl;
      writeLastBaseUrl(resolvedBase);
      set({
        baseUrl: resolvedBase,
        authenticated: session.authenticated,
        mustChangePassword: session.mustChangePassword,
        sessionVerified: true,
        user: session.user,
        loading: false,
        error: null,
      });
      return session.authenticated;
    } catch (err) {
      set({
        loading: false,
        error: normalizeIpcError(err),
      });
      return false;
    }
  },

  changePassword: async (currentPassword, newPassword) => {
    set({ loading: true, error: null });
    try {
      await apiChangePassword({ currentPassword, newPassword });
      // The server clears the session cookie after a password change; return to login.
      set({
        authenticated: false,
        mustChangePassword: false,
        user: null,
        loading: false,
        error: null,
      });
      return true;
    } catch (err) {
      set({ loading: false, error: normalizeIpcError(err) });
      return false;
    }
  },

  logout: async () => {
    authGeneration += 1;
    const prev = get();
    if (prev.baseUrl && prev.user?.accountId) {
      clearBrowsingSnapshot(prev.baseUrl, prev.user.accountId);
    }
    set({ loading: true });
    try {
      await apiLogout();
    } finally {
      writePendingGoogleAuth(null);
      useEntityCacheStore.getState().clearAll();
      set({
        authenticated: false,
        mustChangePassword: false,
        sessionVerified: false,
        user: null,
        loading: false,
        error: null,
        googleAwaiting: false,
        googleLoading: false,
        pendingGoogleOrigin: '',
      });
    }
  },

  clearError: () => set({ error: null }),

  probeGoogleStatus: async (baseUrl) => {
    const origin = normalizeInstanceOrigin(baseUrl);
    if (!origin) return;
    const seq = ++googleProbeSeq;
    set({ googleProbeFailed: false });
    try {
      const status = await apiGoogleStatus(origin);
      if (seq !== googleProbeSeq) return;
      set({ googleStatus: status, googleProbeFailed: false });
    } catch {
      if (seq !== googleProbeSeq) return;
      // Optional capability: a slow/failed probe must never block password sign-in.
      set({ googleStatus: null, googleProbeFailed: true });
    }
  },

  startGoogleLogin: async (baseUrl) => {
    const origin = normalizeInstanceOrigin(baseUrl);
    if (!origin) return false;
    if (get().googleLoading) return false;
    const seq = ++googleLoginSeq;
    set({ googleLoading: true, error: null });
    try {
      const port = await startGoogleLoopbackListener();
      if (seq !== googleLoginSeq) {
        void cancelGoogleLoopbackListener();
        return false;
      }
      const verifier = generateCodeVerifier();
      const challenge = await deriveCodeChallenge(verifier);
      if (seq !== googleLoginSeq) {
        void cancelGoogleLoopbackListener();
        return false;
      }
      const pending: PendingGoogleAuth = { origin, verifier, port, startedAt: Date.now() };
      writePendingGoogleAuth(pending);
      await openExternalUrl(buildGoogleStartUrl(origin, challenge, port));
      if (seq !== googleLoginSeq) return false;
      set({
        baseUrl: origin,
        googleLoading: false,
        googleAwaiting: true,
        pendingGoogleOrigin: origin,
        error: null,
      });
      return true;
    } catch (err) {
      if (seq !== googleLoginSeq) return false;
      void cancelGoogleLoopbackListener();
      writePendingGoogleAuth(null);
      set({
        googleLoading: false,
        googleAwaiting: false,
        pendingGoogleOrigin: '',
        error: normalizeIpcError(err),
      });
      return false;
    }
  },

  reopenGoogleLogin: async () => {
    const pending = readPendingGoogleAuth();
    if (!pending) {
      set({
        googleAwaiting: false,
        pendingGoogleOrigin: '',
        error: authError('GOOGLE_SESSION_MISSING', '登录会话已失效，请重新发起 Google 登录'),
      });
      return;
    }
    const seq = ++googleLoginSeq;
    try {
      const port = await startGoogleLoopbackListener();
      if (seq !== googleLoginSeq) {
        void cancelGoogleLoopbackListener();
        return;
      }
      writePendingGoogleAuth({ ...pending, port });
      const challenge = await deriveCodeChallenge(pending.verifier);
      if (seq !== googleLoginSeq) {
        void cancelGoogleLoopbackListener();
        return;
      }
      await openExternalUrl(buildGoogleStartUrl(pending.origin, challenge, port));
    } catch (err) {
      if (seq !== googleLoginSeq) return;
      void cancelGoogleLoopbackListener();
      set({ error: normalizeIpcError(err) });
    }
  },

  cancelGoogleLogin: () => {
    googleLoginSeq += 1;
    activeGoogleCallbackUrl = null;
    void cancelGoogleLoopbackListener();
    writePendingGoogleAuth(null);
    set({ googleAwaiting: false, googleLoading: false, pendingGoogleOrigin: '' });
  },

  completeGoogleLogin: async (callbackUrl) => {
    if (get().authenticated || activeGoogleCallbackUrl === callbackUrl || get().googleLoading) {
      return false;
    }
    const parsed = parseGoogleCallbackUrl(callbackUrl);
    if (!parsed) {
      writePendingGoogleAuth(null);
      set({
        googleAwaiting: false,
        googleLoading: false,
        pendingGoogleOrigin: '',
        error: authError('GOOGLE_LOGIN_FAILED', 'Google 登录回调参数无效，请重试'),
      });
      return false;
    }
    if (parsed.error) {
      writePendingGoogleAuth(null);
      set({
        googleAwaiting: false,
        googleLoading: false,
        pendingGoogleOrigin: '',
        error: authError('GOOGLE_LOGIN_FAILED', googleCallbackErrorMessage(parsed.error)),
      });
      return false;
    }
    const pending = readPendingGoogleAuth();
    if (!pending || !parsed.code || (pending.port > 0 && parsed.port !== pending.port)) {
      writePendingGoogleAuth(null);
      set({
        googleAwaiting: false,
        googleLoading: false,
        pendingGoogleOrigin: '',
        error: authError('GOOGLE_SESSION_MISSING', '登录会话已失效，请重新发起 Google 登录'),
      });
      return false;
    }
    activeGoogleCallbackUrl = callbackUrl;
    set({
      googleLoading: true,
      googleAwaiting: true,
      pendingGoogleOrigin: pending.origin,
      error: null,
      baseUrl: pending.origin,
    });
    try {
      const session = await apiGoogleExchange({
        baseUrl: pending.origin,
        code: parsed.code,
        codeVerifier: pending.verifier,
      });
      authGeneration += 1;
      const resolvedBase = session.baseUrl || pending.origin;
      writeLastBaseUrl(resolvedBase);
      writePendingGoogleAuth(null);
      set({
        baseUrl: resolvedBase,
        authenticated: session.authenticated,
        mustChangePassword: session.mustChangePassword,
        sessionVerified: true,
        user: session.user,
        initializing: false,
        googleLoading: false,
        googleAwaiting: false,
        pendingGoogleOrigin: '',
        googleStatus: null,
        googleProbeFailed: false,
        error: null,
      });
      return session.authenticated;
    } catch (err) {
      const normalized = normalizeIpcError(err);
      writePendingGoogleAuth(null);
      set({
        googleLoading: false,
        googleAwaiting: false,
        pendingGoogleOrigin: '',
        error: authError(
          normalized.code,
          googleExchangeErrorMessage(normalized.code, normalized.messageKey),
          normalized.params
        ),
      });
      return false;
    } finally {
      activeGoogleCallbackUrl = null;
      void cancelGoogleLoopbackListener();
    }
  },

  resetGoogleState: () => {
    googleProbeSeq += 1;
    googleLoginSeq += 1;
    activeGoogleCallbackUrl = null;
    void cancelGoogleLoopbackListener();
    writePendingGoogleAuth(null);
    set({
      googleStatus: null,
      googleProbeFailed: false,
      googleLoading: false,
      googleAwaiting: false,
      pendingGoogleOrigin: '',
    });
  },
}));
