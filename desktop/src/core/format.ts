/** Clipboard text formats shared across menus and info dialogs (aligned with Web). */

interface CopyableTrack {
  displayTitle?: string | null;
  title: string;
  artist?: string | null;
}

export function formatTrackInfoForCopy(track: CopyableTrack): string {
  const title = (track.displayTitle || track.title || '').trim() || '未知歌曲';
  const artist = (track.artist || '').trim() || '未知歌手';
  return `${title} - ${artist}`;
}

export function formatTrackIdForCopy(trackId: string): string {
  return `id:${trackId}`;
}
