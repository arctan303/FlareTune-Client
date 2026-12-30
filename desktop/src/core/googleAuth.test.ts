import { describe, expect, it } from 'vitest';
import {
  buildGoogleStartUrl,
  deriveCodeChallenge,
  generateCodeVerifier,
  googleCallbackErrorMessage,
  googleExchangeErrorMessage,
  parseGoogleCallbackUrl,
} from './googleAuth';

describe('googleAuth', () => {
  it('generates RFC 7636-compatible verifier and challenge', async () => {
    const verifier = 'dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk';
    expect(await deriveCodeChallenge(verifier)).toBe('E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM');
    const generated = generateCodeVerifier();
    expect(generated).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(generateCodeVerifier()).not.toBe(generated);
  });

  it('builds the desktop native start URL with the PKCE challenge and loopback port', () => {
    expect(buildGoogleStartUrl('https://music.example.com/', 'abc_DEF-123', 45123)).toBe(
      'https://music.example.com/auth/google/native/start?client=desktop&challenge=abc_DEF-123&port=45123'
    );
  });

  it('parses successful and failed loopback callback URLs and rejects invalid ones', () => {
    expect(
      parseGoogleCallbackUrl('http://127.0.0.1:45123/auth/google/callback?code=one-time-code')
    ).toEqual({ code: 'one-time-code', error: null, port: 45123 });
    expect(
      parseGoogleCallbackUrl('http://127.0.0.1:45123/auth/google/callback/?error=cancelled')
    ).toEqual({ code: null, error: 'cancelled', port: 45123 });
    expect(
      parseGoogleCallbackUrl('http://127.0.0.1:45123/auth/google/callback?error=unbound')
    ).toEqual({ code: null, error: 'unbound', port: 45123 });
    expect(parseGoogleCallbackUrl('http://127.0.0.1:45123/auth/google/callback')).toBeNull();
    expect(parseGoogleCallbackUrl('http://127.0.0.1:80/auth/google/callback?code=x')).toBeNull();
    expect(parseGoogleCallbackUrl('http://localhost:45123/auth/google/callback?code=x')).toBeNull();
    expect(parseGoogleCallbackUrl('https://127.0.0.1:45123/auth/google/callback?code=x')).toBeNull();
    expect(parseGoogleCallbackUrl('flaretune://auth/google/callback?code=x')).toBeNull();
    expect(parseGoogleCallbackUrl('not a url')).toBeNull();
  });

  it('maps server error codes to stable message keys', () => {
    expect(googleCallbackErrorMessage('cancelled')).toBe('已取消 Google 登录');
    expect(googleCallbackErrorMessage('unbound')).toBe('该 Google 账号尚未绑定任何 FlareTune 账号');
    expect(googleCallbackErrorMessage('rate_limited')).toBe('尝试次数过多，请稍后再试');
    expect(googleCallbackErrorMessage('google_unavailable')).toBe(
      '实例的 Google 登录暂不可用，请检查服务端配置'
    );
    expect(googleCallbackErrorMessage('weird')).toBe('Google 登录失败，请重试');
    expect(googleExchangeErrorMessage('GOOGLE_FAILED', '操作失败，请重试')).toBe(
      'Google 登录校验失败，请重新发起登录'
    );
    expect(googleExchangeErrorMessage(undefined, '操作失败，请重试')).toBe('操作失败，请重试');
  });
});
