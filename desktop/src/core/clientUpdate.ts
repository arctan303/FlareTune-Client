/**
 * Official-source client update check for Windows Desktop.
 * Reads `platforms.windows` from our mirror API first, and only falls back to
 * GitHub Releases (`windows-vX.Y.Z` tags only) when the mirror itself fails
 * (network/timeout/404/5xx/invalid JSON shape) — never when it says "up to date".
 */
export const CLIENT_MIRROR_LATEST_URL = 'https://flaretune.arcinks.com/api/client/latest';
export const CLIENT_GITHUB_RELEASES_URL =
  'https://api.github.com/repos/arctan303/FlareTune-Client/releases?per_page=50';

export type WindowsAssetKind = 'installer' | 'portable';

export interface WindowsReleaseAsset {
  platform: 'windows';
  kind: WindowsAssetKind;
  fileName: string;
  size: number;
  sha256: string;
  url: string;
  sourceUrl: string;
}

export interface WindowsReleaseInfo {
  version: string;
  tag: string;
  notesZh: string;
  notesEn: string;
  assets: WindowsReleaseAsset[];
}

export interface ClientUpdateResult {
  currentVersion: string;
  status: 'up_to_date' | 'update_available' | 'failed';
  latest: WindowsReleaseInfo | null;
}

type FetchLike = typeof fetch;

export function compareSemver(a: string, b: string): number {
  const pa = a.split('.').map((s) => Number.parseInt(s, 10) || 0);
  const pb = b.split('.').map((s) => Number.parseInt(s, 10) || 0);
  for (let i = 0; i < 3; i += 1) {
    if ((pa[i] ?? 0) !== (pb[i] ?? 0)) return (pa[i] ?? 0) - (pb[i] ?? 0);
  }
  return 0;
}

export function isValidSha256Hex(raw: string): boolean {
  return /^[0-9a-fA-F]{64}$/.test(raw.trim());
}

function normalizeVersion(value: string): string {
  return String(value ?? '').trim().replace(/^v/i, '');
}

function isTriple(value: string): boolean {
  return /^\d+\.\d+\.\d+$/.test(value);
}

function parseMirrorAssets(rawAssets: unknown): WindowsReleaseAsset[] {
  if (!Array.isArray(rawAssets)) return [];
  const out: WindowsReleaseAsset[] = [];
  for (const item of rawAssets) {
    if (!item || typeof item !== 'object') continue;
    const a = item as Record<string, unknown>;
    if (a.platform !== 'windows') continue;
    if (a.kind !== 'installer' && a.kind !== 'portable') continue;
    const fileName = typeof a.fileName === 'string' ? a.fileName.trim() : '';
    const sha256 = typeof a.sha256 === 'string' ? a.sha256.trim().toLowerCase() : '';
    const url = typeof a.url === 'string' ? a.url.trim() : '';
    const sourceUrl = typeof a.sourceUrl === 'string' ? a.sourceUrl.trim() : '';
    const size = typeof a.size === 'number' && Number.isFinite(a.size) && a.size >= 0 ? a.size : 0;
    if (!fileName) continue;
    out.push({
      platform: 'windows',
      kind: a.kind,
      fileName,
      size,
      sha256,
      url,
      sourceUrl,
    });
  }
  return out;
}

function extractBilingualNotes(body: string): { notesZh: string; notesEn: string } {
  const trimmed = body.trim();
  if (!trimmed) return { notesZh: '', notesEn: '' };
  const zhHeading = /^##\s*中文更新日志\s*$/m.exec(trimmed);
  const enHeading = /^##\s*English release notes\s*$/im.exec(trimmed);
  if (zhHeading && enHeading) {
    const zhStart = zhHeading.index + zhHeading[0].length;
    const enStart = enHeading.index + enHeading[0].length;
    if (zhHeading.index < enHeading.index) {
      return {
        notesZh: trimmed.slice(zhStart, enHeading.index).trim(),
        notesEn: trimmed.slice(enStart).trim(),
      };
    }
    return {
      notesEn: trimmed.slice(enStart, zhHeading.index).trim(),
      notesZh: trimmed.slice(zhStart).trim(),
    };
  }
  return { notesZh: trimmed, notesEn: trimmed };
}

function parseGithubAssets(rawAssets: unknown): WindowsReleaseAsset[] {
  if (!Array.isArray(rawAssets)) return [];
  const out: WindowsReleaseAsset[] = [];
  for (const item of rawAssets) {
    if (!item || typeof item !== 'object') continue;
    const a = item as Record<string, unknown>;
    const fileName = typeof a.name === 'string' ? a.name.trim() : '';
    const sourceUrl =
      typeof a.browser_download_url === 'string' ? a.browser_download_url.trim() : '';
    if (!fileName || !sourceUrl) continue;
    const lower = fileName.toLowerCase();
    let kind: WindowsAssetKind | null = null;
    if (lower.endsWith('.exe')) kind = 'installer';
    else if (lower.endsWith('.zip')) kind = 'portable';
    if (!kind) continue;

    const digestRaw = typeof a.digest === 'string' ? a.digest.trim() : '';
    const sha256 = digestRaw.toLowerCase().startsWith('sha256:')
      ? digestRaw.slice('sha256:'.length).trim().toLowerCase()
      : '';
    const size = typeof a.size === 'number' && Number.isFinite(a.size) && a.size >= 0 ? a.size : 0;
    out.push({
      platform: 'windows',
      kind,
      fileName,
      size,
      sha256,
      url: '',
      sourceUrl,
    });
  }
  return out;
}

export function pickAssetForInstallKind(
  release: WindowsReleaseInfo | null,
  kind: WindowsAssetKind
): WindowsReleaseAsset | null {
  if (!release) return null;
  const matched = release.assets.find((a) => a.kind === kind);
  if (!matched) return null;
  if (!isValidSha256Hex(matched.sha256)) return null;
  if (!matched.url && !matched.sourceUrl) return null;
  return matched;
}

export function selectReleaseNotesForLocale(
  release: WindowsReleaseInfo | null,
  locale: string
): string {
  if (!release) return '';
  const isChinese = locale === 'zh' || locale === 'zh-Hant';
  if (isChinese) {
    return release.notesZh.trim() || release.notesEn.trim();
  }
  return release.notesEn.trim() || release.notesZh.trim();
}

function entryFromMirrorRecord(record: unknown): WindowsReleaseInfo | null {
  if (!record || typeof record !== 'object') return null;
  const r = record as Record<string, unknown>;
  const version = typeof r.version === 'string' ? r.version.trim() : '';
  const tag = typeof r.tag === 'string' ? r.tag.trim() : '';
  if (!isTriple(version)) return null;
  if (tag && tag !== `windows-v${version}`) return null;
  const notes = (r.notes ?? {}) as Record<string, unknown>;
  return {
    version,
    tag: tag || `windows-v${version}`,
    notesZh: typeof notes.zh === 'string' ? notes.zh : '',
    notesEn: typeof notes.en === 'string' ? notes.en : '',
    assets: parseMirrorAssets(r.assets),
  };
}

/** Returns Windows info (or null when mirror explicitly has no windows release); throws on bad shape. */
export function parseMirrorWindowsLatest(payload: unknown): WindowsReleaseInfo | null {
  if (!payload || typeof payload !== 'object') throw new Error('invalid mirror payload');
  const platforms = (payload as Record<string, unknown>).platforms;
  if (!platforms || typeof platforms !== 'object' || Array.isArray(platforms)) {
    throw new Error('mirror payload missing platforms object');
  }
  if (!('windows' in (platforms as Record<string, unknown>))) {
    throw new Error('mirror payload missing windows platform key');
  }
  const winRecord = (platforms as Record<string, unknown>).windows;
  if (winRecord === null) return null;
  const parsed = entryFromMirrorRecord(winRecord);
  if (!parsed) throw new Error('mirror windows entry invalid');
  return parsed;
}

export function parseGithubWindowsLatest(payload: unknown): WindowsReleaseInfo | null {
  if (!Array.isArray(payload)) throw new Error('github releases payload must be array');
  let best: WindowsReleaseInfo | null = null;
  for (const item of payload) {
    if (!item || typeof item !== 'object') continue;
    const r = item as Record<string, unknown>;
    if (r.draft || r.prerelease) continue;
    const tag = typeof r.tag_name === 'string' ? r.tag_name.trim() : '';
    const match = /^windows-v(\d+\.\d+\.\d+)$/.exec(tag);
    if (!match) continue;
    const version = match[1];
    if (best && compareSemver(version, best.version) <= 0) continue;
    const body = typeof r.body === 'string' ? r.body : '';
    const { notesZh, notesEn } = extractBilingualNotes(body);
    best = {
      version,
      tag,
      notesZh,
      notesEn,
      assets: parseGithubAssets(r.assets),
    };
  }
  return best;
}

async function fetchJsonWithTimeout(
  fetchImpl: FetchLike,
  url: string,
  timeoutMs: number,
  headers: Record<string, string>
): Promise<unknown> {
  const controller = new AbortController();
  const timer = setTimeout(() => controller.abort(), timeoutMs);
  try {
    const response = await fetchImpl(url, {
      headers: { Accept: 'application/json', ...headers },
      signal: controller.signal,
    });
    if (!response.ok) throw new Error(`HTTP ${response.status} for ${url}`);
    return await response.json();
  } finally {
    clearTimeout(timer);
  }
}

export async function checkWindowsClientUpdate(
  currentVersionRaw: string,
  options: { fetchImpl?: FetchLike; timeoutMs?: number } = {}
): Promise<ClientUpdateResult> {
  const fetchImpl = options.fetchImpl ?? fetch;
  const timeoutMs = options.timeoutMs ?? 10_000;
  const currentVersion = normalizeVersion(currentVersionRaw);

  try {
    const payload = await fetchJsonWithTimeout(fetchImpl, CLIENT_MIRROR_LATEST_URL, timeoutMs, {});
    const latest = parseMirrorWindowsLatest(payload);
    // Mirror answered normally: never spend GitHub rate limit on fallback.
    if (!latest || compareSemver(latest.version, currentVersion) <= 0) {
      return { currentVersion, status: 'up_to_date', latest };
    }
    return { currentVersion, status: 'update_available', latest };
  } catch {
    // Mirror unreachable or returned an invalid payload: try GitHub windows-v* only.
  }

  try {
    const payload = await fetchJsonWithTimeout(fetchImpl, CLIENT_GITHUB_RELEASES_URL, timeoutMs, {
      Accept: 'application/vnd.github+json',
    });
    const latest = parseGithubWindowsLatest(payload);
    if (!latest || compareSemver(latest.version, currentVersion) <= 0) {
      return { currentVersion, status: 'up_to_date', latest };
    }
    return { currentVersion, status: 'update_available', latest };
  } catch {
    return { currentVersion, status: 'failed', latest: null };
  }
}
