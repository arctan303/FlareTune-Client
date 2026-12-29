import { create } from 'zustand';
import { apiGetSession, apiLogin, apiLogout, normalizeIpcError } from '../lib/ipc';
import type { IpcError, SessionUser } from '../types/ipc';

const DEFAULT_BASE_URL = 'https://tune-dev.arcinks.com';

interface AuthStoreState {
  baseUrl: string;
  authenticated: boolean;
  mustChangePassword: boolean;
  user: SessionUser | null;
  initializing: boolean;
  loading: boolean;
  error: IpcError | null;
  initSession: () => Promise<void>;
  login: (baseUrl: string, username: string, password: string) => Promise<boolean>;
  logout: () => Promise<void>;
  clearError: () => void;
}

export const useAuthStore = create<AuthStoreState>((set) => ({
  baseUrl: DEFAULT_BASE_URL,
  authenticated: false,
  mustChangePassword: false,
  user: null,
  initializing: true,
  loading: false,
  error: null,

  initSession: async () => {
    set({ initializing: true, error: null });
    try {
      const session = await apiGetSession();
      set({
        baseUrl: session.baseUrl || DEFAULT_BASE_URL,
        authenticated: session.authenticated,
        mustChangePassword: session.mustChangePassword,
        user: session.user,
        initializing: false,
      });
    } catch (err) {
      set({
        authenticated: false,
        user: null,
        initializing: false,
        error: normalizeIpcError(err),
      });
    }
  },

  login: async (baseUrl, username, password) => {
    const cleanedUrl = baseUrl.trim().replace(/\/+$/, '') || DEFAULT_BASE_URL;
    set({ loading: true, error: null, baseUrl: cleanedUrl });
    try {
      const session = await apiLogin({
        baseUrl: cleanedUrl,
        username: username.trim(),
        password,
      });
      set({
        baseUrl: session.baseUrl || cleanedUrl,
        authenticated: session.authenticated,
        mustChangePassword: session.mustChangePassword,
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

  logout: async () => {
    set({ loading: true });
    try {
      await apiLogout();
    } finally {
      set({
        authenticated: false,
        mustChangePassword: false,
        user: null,
        loading: false,
        error: null,
      });
    }
  },

  clearError: () => set({ error: null }),
}));
