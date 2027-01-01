import { describe, expect, it, vi } from 'vitest';
import {
  CLIENT_GITHUB_RELEASES_URL,
  CLIENT_MIRROR_LATEST_URL,
  checkWindowsClientUpdate,
  parseGithubWindowsLatest,
} from './clientUpdate';

const jsonResponse = (body: unknown, status = 200) =>
  new Response(JSON.stringify(body), { status, headers: { 'Content-Type': 'application/json' } });

describe('clientUpdate official mirror + GitHub fallback', () => {
  it('reads platforms.windows from mirror and detects newer version without touching GitHub', async () => {
    const fetchMock = vi.fn(async (_url: unknown) =>
      jsonResponse({
        platforms: {
          android: { version: '9.9.9', tag: 'android-v9.9.9', notes: {} },
          windows: { version: '1.1.3', tag: 'windows-v1.1.3', notes: { zh: '更新', en: 'Notes' } },
        },
      })
    );
    const result = await checkWindowsClientUpdate('1.1.2', {
      fetchImpl: fetchMock as unknown as typeof fetch,
    });
    expect(result.status).toBe('update_available');
    expect(result.latest?.version).toBe('1.1.3');
    expect(result.latest?.tag).toBe('windows-v1.1.3');
    expect(fetchMock).toHaveBeenCalledTimes(1);
    expect(fetchMock.mock.calls[0][0]).toBe(CLIENT_MIRROR_LATEST_URL);
  });

  it('does NOT fall back to GitHub when mirror answers normally with up_to_date or null windows', async () => {
    const fetchMock = vi.fn(async () =>
      jsonResponse({ platforms: { android: null, windows: null } })
    );
    const result = await checkWindowsClientUpdate('1.1.2', {
      fetchImpl: fetchMock as unknown as typeof fetch,
    });
    expect(result.status).toBe('up_to_date');
    expect(fetchMock).toHaveBeenCalledTimes(1);
  });

  it('falls back to GitHub on mirror HTTP failure and only picks windows-v* tags', async () => {
    const fetchMock = vi.fn(async (url: string) => {
      if (String(url).startsWith(CLIENT_MIRROR_LATEST_URL)) return jsonResponse({}, 404);
      expect(String(url)).toBe(CLIENT_GITHUB_RELEASES_URL);
      return jsonResponse([
        { tag_name: 'android-v1.1.8', draft: false, prerelease: false, body: 'a' },
        { tag_name: 'desktop-v9.9.9', draft: false, prerelease: false, body: 'wrong prefix' },
        { tag_name: 'windows-v1.1.4', draft: false, prerelease: true, body: 'pre' },
        { tag_name: 'windows-v1.1.3', draft: false, prerelease: false, body: 'Win notes' },
        { tag_name: 'v1.1.2', draft: false, prerelease: false, body: 'legacy ignored' },
      ]);
    });
    const result = await checkWindowsClientUpdate('1.1.2', {
      fetchImpl: fetchMock as unknown as typeof fetch,
    });
    expect(fetchMock).toHaveBeenCalledTimes(2);
    expect(result.status).toBe('update_available');
    expect(result.latest?.version).toBe('1.1.3');
    expect(result.latest?.tag).toBe('windows-v1.1.3');
  });

  it('falls back to GitHub on invalid mirror shape and reports failed only when both fail', async () => {
    const invalidMirror = vi.fn(async (url: string) => {
      if (String(url).startsWith(CLIENT_MIRROR_LATEST_URL)) return jsonResponse({ latest: 'x' });
      return jsonResponse([]);
    });
    const r1 = await checkWindowsClientUpdate('1.1.2', {
      fetchImpl: invalidMirror as unknown as typeof fetch,
    });
    expect(r1.status).toBe('up_to_date');
    expect(invalidMirror).toHaveBeenCalledTimes(2);

    const failing = vi.fn(async () => {
      throw new Error('network down');
    });
    const r2 = await checkWindowsClientUpdate('1.1.2', {
      fetchImpl: failing as unknown as typeof fetch,
    });
    expect(r2.status).toBe('failed');
  });

  it('parseGithubWindowsLatest ignores legacy v* and non-windows tags', () => {
    expect(
      parseGithubWindowsLatest([
        { tag_name: 'v9.9.9', draft: false, prerelease: false },
        { tag_name: 'windows-v1.2.0-rc1', draft: false, prerelease: true },
      ])
    ).toBeNull();
  });
});

describe('parseMirrorWindowsLatest missing key vs explicit null', () => {
  it('throws on missing windows key (triggers GitHub fallback) but allows explicit null', async () => {
    const { parseMirrorWindowsLatest } = await import('./clientUpdate');
    expect(() => parseMirrorWindowsLatest({ platforms: { android: null } })).toThrow();
    expect(parseMirrorWindowsLatest({ platforms: { windows: null } })).toBeNull();
  });
});

describe('Tier-2 asset selection and locale notes', () => {
  it('parses mirror assets, enforces 64-hex sha256, and selects notes by locale', async () => {
    const {
      parseMirrorWindowsLatest,
      pickAssetForInstallKind,
      selectReleaseNotesForLocale,
    } = await import('./clientUpdate');
    const validSha = 'a'.repeat(64);
    const parsed = parseMirrorWindowsLatest({
      platforms: {
        windows: {
          version: '1.2.0',
          tag: 'windows-v1.2.0',
          notes: { zh: '中文说明', en: 'English notes' },
          assets: [
            {
              platform: 'windows',
              kind: 'installer',
              fileName: 'FlareTune-Windows-1.2.0-setup.exe',
              size: 12345,
              sha256: validSha,
              url: 'https://file.arcinks.com/flaretune/client/windows-v1.2.0/FlareTune-Windows-1.2.0-setup.exe',
              sourceUrl: 'https://github.com/arctan303/FlareTune-Client/releases/download/windows-v1.2.0/FlareTune-Windows-1.2.0-setup.exe',
            },
            {
              platform: 'windows',
              kind: 'portable',
              fileName: 'FlareTune-Windows-1.2.0-portable.zip',
              size: 12000,
              sha256: 'bad-sha',
              url: 'https://file.arcinks.com/flaretune/client/windows-v1.2.0/FlareTune-Windows-1.2.0-portable.zip',
              sourceUrl: '',
            },
          ],
        },
      },
    });
    expect(parsed?.assets).toHaveLength(2);
    expect(pickAssetForInstallKind(parsed, 'installer')?.fileName).toBe(
      'FlareTune-Windows-1.2.0-setup.exe'
    );
    expect(pickAssetForInstallKind(parsed, 'portable')).toBeNull();
    expect(selectReleaseNotesForLocale(parsed, 'zh')).toBe('中文说明');
    expect(selectReleaseNotesForLocale(parsed, 'zh-Hant')).toBe('中文说明');
    expect(selectReleaseNotesForLocale(parsed, 'en')).toBe('English notes');
    expect(selectReleaseNotesForLocale(parsed, 'ja')).toBe('English notes');
    expect(selectReleaseNotesForLocale(parsed, 'ko')).toBe('English notes');
  });

  it('splits bilingual sections and extracts sha256 digest from GitHub fallback', () => {
    const validSha = 'b'.repeat(64);
    const parsed = parseGithubWindowsLatest([
      {
        tag_name: 'windows-v1.2.1',
        draft: false,
        prerelease: false,
        body: 'Header\n\n## 中文更新日志\n- 修复问题\n\n## English release notes\n- Bug fix\n',
        assets: [
          {
            name: 'FlareTune-Windows-1.2.1-portable.zip',
            size: 999,
            browser_download_url:
              'https://github.com/arctan303/FlareTune-Client/releases/download/windows-v1.2.1/FlareTune-Windows-1.2.1-portable.zip',
            digest: `sha256:${validSha}`,
          },
        ],
      },
    ]);
    expect(parsed?.notesZh).toBe('- 修复问题');
    expect(parsed?.notesEn).toBe('- Bug fix');
    expect(parsed?.assets[0]?.kind).toBe('portable');
    expect(parsed?.assets[0]?.sha256).toBe(validSha);
  });
});
