/**
 * Desktop Google sign-in helpers (PKCE + RFC 8252 loopback handoff).
 *
 * 1. `GET /api/auth/google/status?client=desktop` tells whether the instance supports `desktopLoopback`.
 * 2. Desktop binds an ephemeral `127.0.0.1:<port>` listener inside Rust.
 * 3. Open `<origin>/auth/google/native/start?client=desktop&challenge=<S256>&port=<port>` in the system browser.
 * 4. The server redirects back to `http://127.0.0.1:<port>/auth/google/callback?code=...` (or `?error=...`).
 * 5. POST `/api/auth/google/exchange` with `{ code, codeVerifier }` to obtain a normal session.
 */

import type { MessageKey } from '../i18n';

export const GOOGLE_NATIVE_CLIENT = 'desktop';
export const GOOGLE_LOOPBACK_HOST = '127.0.0.1';
export const GOOGLE_CALLBACK_PATH = '/auth/google/callback';

export interface GoogleCallbackPayload {
  code: string | null;
  error: string | null;
  /** Loopback port the callback arrived on; matches the listener created for this login attempt. */
  port: number;
}

export interface PendingGoogleAuth {
  origin: string;
  verifier: string;
  port: number;
  startedAt: number;
}

export function normalizeInstanceOrigin(raw: string): string {
  return raw.trim().replace(/\/+$/, '');
}

function base64UrlEncode(bytes: Uint8Array): string {
  let binary = '';
  for (const byte of bytes) binary += String.fromCharCode(byte);
  return btoa(binary).replace(/\+/g, '-').replace(/\//g, '_').replace(/=+$/g, '');
}

/** 32 random bytes -> 43-character base64url verifier (RFC 7636). */
export function generateCodeVerifier(): string {
  const bytes = new Uint8Array(32);
  crypto.getRandomValues(bytes);
  return base64UrlEncode(bytes);
}

export async function deriveCodeChallenge(verifier: string): Promise<string> {
  const digest = await crypto.subtle.digest('SHA-256', new TextEncoder().encode(verifier));
  return base64UrlEncode(new Uint8Array(digest));
}

export function buildGoogleStartUrl(origin: string, challenge: string, port: number): string {
  const base = normalizeInstanceOrigin(origin);
  const params = new URLSearchParams({
    client: GOOGLE_NATIVE_CLIENT,
    challenge,
    port: String(port),
  });
  return `${base}/auth/google/native/start?${params.toString()}`;
}

/** Returns null when `raw` is not a valid loopback FlareTune Google callback URL. */
export function parseGoogleCallbackUrl(raw: string): GoogleCallbackPayload | null {
  let url: URL;
  try {
    const cleaned = raw.trim().replace(/^["']|["']$/g, '').trim();
    url = new URL(cleaned);
  } catch {
    return null;
  }
  const port = Number(url.port);
  const normalizedPath = url.pathname.replace(/\/+$/, '');
  if (
    url.protocol !== 'http:' ||
    url.hostname !== GOOGLE_LOOPBACK_HOST ||
    !Number.isInteger(port) ||
    port < 1024 ||
    port > 65535 ||
    normalizedPath !== GOOGLE_CALLBACK_PATH
  ) {
    return null;
  }
  const code = url.searchParams.get('code');
  const error = url.searchParams.get('error');
  if (code) return { code, error: null, port };
  if (error) return { code: null, error, port };
  return null;
}

export function googleCallbackErrorMessage(error: string): MessageKey {
  switch (error) {
    case 'cancelled':
      return '已取消 Google 登录';
    case 'unbound':
      return '该 Google 账号尚未绑定任何 FlareTune 账号';
    case 'rate_limited':
      return '尝试次数过多，请稍后再试';
    case 'google_unavailable':
      return '实例的 Google 登录暂不可用，请检查服务端配置';
    default:
      return 'Google 登录失败，请重试';
  }
}

export function googleExchangeErrorMessage(
  code: string | undefined,
  fallback: MessageKey
): MessageKey {
  switch (code) {
    case 'GOOGLE_UNAVAILABLE':
      return '实例的 Google 登录暂不可用，请检查服务端配置';
    case 'GOOGLE_FAILED':
      return 'Google 登录校验失败，请重新发起登录';
    case 'RATE_LIMITED':
      return '尝试次数过多，请稍后再试';
    default:
      return fallback || 'Google 登录失败，请重试';
  }
}
