/**
 * Legacy placeholder values written by metadata scrapers and upstream catalogs.
 * These are data sentinels, not UI copy: keep them stable across all UI locales
 * so business decisions do not silently change when the user switches language.
 */
const UNKNOWN_ARTIST_SENTINELS = new Set(['未知歌手', '未知艺术家']);
const UNKNOWN_ALBUM_SENTINELS = new Set(['未知专辑']);

export function isUnknownArtistName(name?: string | null): boolean {
  const trimmed = (name ?? '').trim();
  return !trimmed || UNKNOWN_ARTIST_SENTINELS.has(trimmed);
}

export function isUnknownAlbumName(name?: string | null): boolean {
  const trimmed = (name ?? '').trim();
  return !trimmed || UNKNOWN_ALBUM_SENTINELS.has(trimmed);
}

/** Resolve a display label without leaking legacy Chinese sentinels into other locales. */
export function displayArtistName(name: string | null | undefined, fallback: string): string {
  return isUnknownArtistName(name) ? fallback : name!.trim();
}

export function displayAlbumName(name: string | null | undefined, fallback: string): string {
  return isUnknownAlbumName(name) ? fallback : name!.trim();
}
