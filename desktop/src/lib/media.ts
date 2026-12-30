import { t as translate, getLocale, languageTag, type MessageKey } from '../i18n';
import { formatTrackInfoForCopy as formatTrackInfoCore } from '../core/format';
import type { UnifiedTrack } from '../types/ipc';

export type RGB = [number, number, number];
export type CoverPalette = [RGB, RGB, RGB];

export const DEFAULT_PALETTE: CoverPalette = [
  [54, 66, 92],
  [36, 42, 58],
  [22, 24, 32],
];

/**
 * Convert FlareTune relative `/media/...` paths to the authenticated Tauri custom protocol URL
 * `http://ftmedia.localhost/media/...`. External URLs pass through unchanged.
 */
export function resolveMediaUrl(path?: string | null): string | null {
  if (!path) return null;
  const trimmed = path.trim();
  if (!trimmed) return null;
  if (
    trimmed.startsWith('http://') ||
    trimmed.startsWith('https://') ||
    trimmed.startsWith('data:') ||
    trimmed.startsWith('blob:')
  ) {
    return trimmed;
  }
  const normalized = trimmed.startsWith('/') ? trimmed : `/${trimmed}`;
  if (normalized.startsWith('/media/') || normalized.startsWith('/api/account/images/')) {
    return `http://ftmedia.localhost${normalized}`;
  }
  return normalized;
}

/**
 * Resolve a playlist's display cover URL, falling back to `previewCovers[0]` (or legacy `coverUrls[0]`).
 * Returns `null` for the built-in Favorites playlist (which renders `<FavoriteCoverArt />`).
 */
export function resolvePlaylistCoverUrl(playlist: {
  kind?: string;
  coverUrl?: string | null;
  previewCovers?: string[] | null;
  coverUrls?: string[] | null;
}): string | null {
  if (playlist.kind === 'favorite') return null;
  return resolveMediaUrl(
    playlist.coverUrl || playlist.previewCovers?.[0] || playlist.coverUrls?.[0]
  );
}

export function formatTime(seconds: number | null | undefined): string {
  if (seconds == null || !Number.isFinite(seconds) || seconds < 0) {
    return '0:00';
  }
  const totalSec = Math.floor(seconds);
  const hrs = Math.floor(totalSec / 3600);
  const mins = Math.floor((totalSec % 3600) / 60);
  const secs = totalSec % 60;
  if (hrs > 0) {
    return `${hrs}:${String(mins).padStart(2, '0')}:${String(secs).padStart(2, '0')}`;
  }
  return `${mins}:${String(secs).padStart(2, '0')}`;
}

/**
 * Short source badge for dense multi-source lists per Design-Principles.md.
 */
export function getSourceBadge(source: string | null | undefined): string | null {
  if (!source) return null;
  switch (source.toLowerCase()) {
    case 'local':
    case 'r2':
      return 'R2';
    case 'youtube':
    case 'yt':
      return 'YT';
    case 'kugou':
    case 'kg':
      return 'KG';
    default:
      return source.slice(0, 2).toUpperCase();
  }
}

/**
 * Returns true iff the given list contains at least 2 distinct normalized sources.
 */
export function listHasMixedSources(
  items: ReadonlyArray<{ source?: string | null }> | null | undefined
): boolean {
  if (!items || items.length < 2) return false;
  const seen = new Set<string>();
  for (const item of items) {
    const src = item?.source?.trim().toLowerCase();
    if (!src) continue;
    seen.add(src);
    if (seen.size >= 2) return true;
  }
  return false;
}

/**
 * Returns true for aggregated/merged artist groups (which display only the artist name).
 */
export function isMergedArtist(
  artist:
    | {
        id?: string | null;
        isGroup?: boolean | null;
        merged?: boolean | null;
        sources?: string[] | null;
      }
    | null
    | undefined
): boolean {
  if (!artist) return false;
  return Boolean(
    artist.id?.startsWith('art_grp_') ||
      artist.isGroup ||
      artist.merged ||
      (Array.isArray(artist.sources) && artist.sources.length > 1)
  );
}

/**
 * Full localized source name for menus, filters, and track info panels.
 */
export function getSourceFullName(source: string | null | undefined): string {
  if (!source) return translate('未知来源');
  switch (source.toLowerCase()) {
    case 'local':
    case 'r2':
      return translate('曲库 (R2)');
    case 'youtube':
    case 'yt':
      return 'YouTube';
    case 'kugou':
    case 'kg':
      return translate('酷狗音乐');
    default:
      return source;
  }
}

export function getQualityLabel(quality: 'standard' | 'high' | 'lossless'): MessageKey {
  switch (quality) {
    case 'lossless':
      return '无损';
    case 'high':
      return '高音质';
    case 'standard':
      return '标准';
  }
}

export function getQualityShortBadge(quality: 'standard' | 'high' | 'lossless'): string {
  switch (quality) {
    case 'lossless':
      return 'SQ';
    case 'high':
      return 'HQ';
    case 'standard':
      return 'STD';
  }
}

export function isTrackPlayable(track: { availability?: { status?: string } | null }): boolean {
  const status = track.availability?.status;
  return !status || status === 'available';
}

export function getTrackUnavailableReason(track: {
  availability?: { status?: string; reason?: string | null } | null;
}): string {
  switch (track.availability?.status) {
    case 'source_disabled':
      return translate('音源已停用');
    case 'auth_expired':
      return translate('音源授权已过期');
    case 'temporarily_unavailable':
      return translate('曲目暂时不可用');
    case 'deleted':
      return translate('曲目已被删除');
    default:
      return translate('该曲目当前不可播放');
  }
}

export function formatFileSize(bytes: number | null | undefined): string {
  if (bytes == null || !Number.isFinite(bytes) || bytes <= 0) return '—';
  const numberFormat = new Intl.NumberFormat(languageTag(getLocale()), {
    maximumFractionDigits: 1,
  });
  if (bytes < 1024) return `${numberFormat.format(bytes)} B`;
  if (bytes < 1024 * 1024) return `${numberFormat.format(bytes / 1024)} KB`;
  return `${numberFormat.format(bytes / (1024 * 1024))} MB`;
}

/** `label` is a MessageKey (Chinese source text); translate at render time. */
export const LANGUAGE_PILLS: Array<{ value: string; label: MessageKey }> = [
  { value: '', label: '全部' },
  { value: 'zh', label: '中文' },
  { value: 'en', label: '英语' },
  { value: 'ja', label: '日语' },
  { value: 'ko', label: '韩语' },
  { value: 'instrumental', label: '纯音乐' },
  { value: 'other', label: '其他语言' },
];

/**
 * Soften & desaturate an RGB color so ambient backgrounds remain tasteful and never neon.
 */
function restrainColor(r: number, g: number, b: number, maxSat = 0.42, targetLuma = 0.34): RGB {
  const rn = r / 255;
  const gn = g / 255;
  const bn = b / 255;
  const max = Math.max(rn, gn, bn);
  const min = Math.min(rn, gn, bn);
  let h = 0;
  let s = 0;
  let l = (max + min) / 2;

  if (max !== min) {
    const d = max - min;
    s = l > 0.5 ? d / (2 - max - min) : d / (max + min);
    switch (max) {
      case rn:
        h = (gn - bn) / d + (gn < bn ? 6 : 0);
        break;
      case gn:
        h = (bn - rn) / d + 2;
        break;
      case bn:
        h = (rn - gn) / d + 4;
        break;
    }
    h /= 6;
  }

  s = Math.min(s, maxSat);
  l = Math.max(0.14, Math.min(0.46, l * 0.55 + targetLuma * 0.45));

  const hue2rgb = (p: number, q: number, t: number): number => {
    let tt = t;
    if (tt < 0) tt += 1;
    if (tt > 1) tt -= 1;
    if (tt < 1 / 6) return p + (q - p) * 6 * tt;
    if (tt < 1 / 2) return q;
    if (tt < 2 / 3) return p + (q - p) * (2 / 3 - tt) * 6;
    return p;
  };

  if (s === 0) {
    const v = Math.round(l * 255);
    return [v, v, v];
  }
  const q = l < 0.5 ? l * (1 + s) : l + s - l * s;
  const p = 2 * l - q;
  return [
    Math.round(hue2rgb(p, q, h + 1 / 3) * 255),
    Math.round(hue2rgb(p, q, h) * 255),
    Math.round(hue2rgb(p, q, h - 1 / 3) * 255),
  ];
}

const paletteCache = new Map<string, CoverPalette>();
const PALETTE_CACHE_LIMIT = 64;

function cachePalette(imageUrl: string, palette: CoverPalette) {
  paletteCache.delete(imageUrl);
  paletteCache.set(imageUrl, palette);
  while (paletteCache.size > PALETTE_CACHE_LIMIT) {
    const oldest = paletteCache.keys().next().value;
    if (oldest === undefined) break;
    paletteCache.delete(oldest);
  }
}

/**
 * Extract 3 harmonious low-saturation ambient colors from an album cover URL.
 * Only successful extractions are cached so a transient failure/timeout can retry later.
 */
export async function extractCoverPalette(imageUrl: string | null): Promise<CoverPalette> {
  if (!imageUrl) return DEFAULT_PALETTE;
  const cached = paletteCache.get(imageUrl);
  if (cached) return cached;

  return new Promise<CoverPalette>((resolve) => {
    const img = new Image();
    img.crossOrigin = 'anonymous';
    let settled = false;

    const finish = (palette: CoverPalette, cacheResult = false) => {
      if (settled) return;
      settled = true;
      if (cacheResult) cachePalette(imageUrl, palette);
      resolve(palette);
    };

    const timer = window.setTimeout(() => finish(DEFAULT_PALETTE), 3000);

    img.onload = () => {
      window.clearTimeout(timer);
      try {
        const canvas = document.createElement('canvas');
        const size = 24;
        canvas.width = size;
        canvas.height = size;
        const ctx = canvas.getContext('2d');
        if (!ctx) {
          finish(DEFAULT_PALETTE);
          return;
        }
        ctx.drawImage(img, 0, 0, size, size);
        const { data } = ctx.getImageData(0, 0, size, size);

        // Divide image into 3 tonal buckets (vibrant-ish, mid, deep)
        const buckets: Array<{ r: number; g: number; b: number; count: number }> = [
          { r: 0, g: 0, b: 0, count: 0 },
          { r: 0, g: 0, b: 0, count: 0 },
          { r: 0, g: 0, b: 0, count: 0 },
        ];

        for (let i = 0; i < data.length; i += 4) {
          const a = data[i + 3];
          if (a < 128) continue;
          const r = data[i];
          const g = data[i + 1];
          const b = data[i + 2];
          const luma = 0.299 * r + 0.587 * g + 0.114 * b;
          const idx = luma > 140 ? 0 : luma > 65 ? 1 : 2;
          buckets[idx].r += r;
          buckets[idx].g += g;
          buckets[idx].b += b;
          buckets[idx].count += 1;
        }

        const avg = (b: { r: number; g: number; b: number; count: number }, fallback: RGB): RGB => {
          if (b.count === 0) return fallback;
          return [b.r / b.count, b.g / b.count, b.b / b.count];
        };

        const c0 = avg(buckets[0], avg(buckets[1], DEFAULT_PALETTE[0]));
        const c1 = avg(buckets[1], avg(buckets[0], DEFAULT_PALETTE[1]));
        const c2 = avg(buckets[2], DEFAULT_PALETTE[2]);

        const palette: CoverPalette = [
          restrainColor(c0[0], c0[1], c0[2], 0.44, 0.36),
          restrainColor(c1[0], c1[1], c1[2], 0.38, 0.26),
          restrainColor(c2[0], c2[1], c2[2], 0.32, 0.15),
        ];
        finish(palette, true);
      } catch {
        finish(DEFAULT_PALETTE);
      }
    };

    img.onerror = () => {
      window.clearTimeout(timer);
      finish(DEFAULT_PALETTE);
    };

    img.src = imageUrl;
  });
}

/**
 * Shared clipboard formatter for song info across `TrackInfoDialog` and context/⋮ menus.
 * Format follows the cross-client contract (`标题 - 歌手`).
 */
export function formatTrackInfoForCopy(
  track: UnifiedTrack,
  translate?: (key: MessageKey) => string
): string {
  return formatTrackInfoCore(
    {
      displayTitle: track.displayTitle,
      title: track.title,
      artist: track.artist,
    },
    translate
  );
}
