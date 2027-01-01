// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { invoke } from '@tauri-apps/api/core';
import {
  apiChangePassword,
  apiListFavorites,
  apiLogin,
  isSessionUnauthorizedError,
  setSessionUnauthorizedHandler,
} from './ipc';

vi.mock('@tauri-apps/api/core', () => ({
  invoke: vi.fn(),
}));

describe('Desktop session-expiry (HTTP 401) handling in ipc layer', () => {
  beforeEach(() => {
    (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__ = {};
    vi.mocked(invoke).mockReset();
  });

  afterEach(() => {
    setSessionUnauthorizedHandler(null);
    delete (window as unknown as Record<string, unknown>).__TAURI_INTERNALS__;
  });

  it('recognizes HTTP status 401 only on authenticated business commands', () => {
    const http401 = { code: 'UNAUTHORIZED', message: 'Session expired', status: 401 };
    expect(isSessionUnauthorizedError('api_list_favorites', http401)).toBe(true);
    // Login page 401 (wrong password / Google exchange / change password) must NOT trigger global logout.
    expect(isSessionUnauthorizedError('api_login', http401)).toBe(false);
    expect(isSessionUnauthorizedError('api_change_password', http401)).toBe(false);
    expect(isSessionUnauthorizedError('api_google_exchange', http401)).toBe(false);
    // Local "not signed in" errors have code UNAUTHORIZED without HTTP status 401.
    expect(
      isSessionUnauthorizedError('api_list_favorites', {
        code: 'UNAUTHORIZED',
        message: 'Not connected to a FlareTune server',
      })
    ).toBe(false);
  });

  it('notifies session handler on business API 401 but not on login 401', async () => {
    const handler = vi.fn();
    setSessionUnauthorizedHandler(handler);
    vi.mocked(invoke).mockRejectedValue({ code: 'UNAUTHORIZED', message: 'Unauthorized', status: 401 });

    await expect(apiListFavorites()).rejects.toMatchObject({ status: 401 });
    expect(handler).toHaveBeenCalledTimes(1);

    await expect(apiLogin({ baseUrl: 'https://music.example.com', username: 'u', password: 'wrong' })).rejects.toMatchObject(
      { status: 401 }
    );
    expect(handler).toHaveBeenCalledTimes(1);

    await expect(apiChangePassword({ currentPassword: 'bad', newPassword: 'newpass123' })).rejects.toMatchObject({
      status: 401,
    });
    expect(handler).toHaveBeenCalledTimes(1);
  });
});
