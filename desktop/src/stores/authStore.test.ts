// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { normalizeIpcError } from '../lib/ipc';
import { useAuthStore } from './authStore';

const apiGetCachedSessionMock = vi.fn();
const apiGetSessionMock = vi.fn();
const apiChangePasswordMock = vi.fn();
const apiCheckInstanceMock = vi.fn();

vi.mock('../lib/ipc', async (importOriginal) => {
  const actual = await importOriginal<typeof import('../lib/ipc')>();
  return {
    ...actual,
    apiGetCachedSession: (...args: unknown[]) => apiGetCachedSessionMock(...args),
    apiGetSession: (...args: unknown[]) => apiGetSessionMock(...args),
    apiChangePassword: (...args: unknown[]) => apiChangePasswordMock(...args),
    apiCheckInstance: (...args: unknown[]) => apiCheckInstanceMock(...args),
  };
});

describe('authStore unmanaged state race retry & error detail preservation', () => {
  beforeEach(() => {
    vi.clearAllMocks();
    window.localStorage.clear();
    useAuthStore.setState({
      baseUrl: 'https://music.example.com',
      authenticated: false,
      mustChangePassword: false,
      sessionVerified: false,
      user: null,
      initializing: false,
      loading: false,
      error: null,
      serverVersion: null,
      serverApiVersion: null,
    });
  });

  it('preserves raw detail on IPC_ERROR and UNKNOWN_ERROR so state-not-managed detection works', () => {
    const fromString = normalizeIpcError('state not managed for field `api_state`');
    expect(fromString.code).toBe('IPC_ERROR');
    expect(fromString.detail).toContain('state not managed');

    const fromError = normalizeIpcError(new Error('state not managed for field `api_state`'));
    expect(fromError.code).toBe('UNKNOWN_ERROR');
    expect(fromError.detail).toContain('state not managed');
  });

  it('retries initSession when Tauri throws plain-string state not managed race error', async () => {
    apiGetCachedSessionMock
      .mockRejectedValueOnce('state not managed for field `api_state`')
      .mockResolvedValueOnce({
        baseUrl: 'https://music.example.com',
        authenticated: false,
        mustChangePassword: false,
        user: null,
      });

    apiGetSessionMock
      .mockRejectedValueOnce(new Error('state not managed for field `api_state`'))
      .mockResolvedValueOnce({
        baseUrl: 'https://music.example.com',
        authenticated: true,
        mustChangePassword: false,
        user: {
          accountId: 'acc-1',
          username: 'tester',
          displayName: 'Tester',
          role: 'member',
        },
      });

    apiCheckInstanceMock.mockResolvedValue({
      state: 'ready',
      serverVersion: '1.1.3',
      clientApiVersion: 1,
    });

    await useAuthStore.getState().initSession();

    expect(apiGetCachedSessionMock).toHaveBeenCalledTimes(2);
    expect(apiGetSessionMock).toHaveBeenCalledTimes(2);
    expect(useAuthStore.getState().authenticated).toBe(true);
    expect(useAuthStore.getState().user?.username).toBe('tester');
  });

  it('clears serverApiVersion alongside serverVersion on changePassword', async () => {
    useAuthStore.setState({
      authenticated: true,
      serverVersion: '1.1.3',
      serverApiVersion: 2,
    });
    apiChangePasswordMock.mockResolvedValue(undefined);

    const ok = await useAuthStore.getState().changePassword('oldpass', 'newpass123');
    expect(ok).toBe(true);
    expect(useAuthStore.getState().serverVersion).toBeNull();
    expect(useAuthStore.getState().serverApiVersion).toBeNull();
  });
});
