/** Clipboard text formats shared across menus and info dialogs (aligned with Web). */
import type { MessageKey } from '../i18n';

interface CopyableTrack {
  displayTitle?: string | null;
  title: string;
  artist?: string | null;
}

export function formatTrackInfoForCopy(
  track: CopyableTrack,
  translate?: (key: MessageKey) => string
): string {
  const t = translate ?? ((key: MessageKey) => key);
  const title = (track.displayTitle || track.title || '').trim() || t('未知歌曲');
  const artist = (track.artist || '').trim() || t('未知歌手');
  return `${title} - ${artist}`;
}

export function formatTrackIdForCopy(trackId: string): string {
  return `id:${trackId}`;
}
