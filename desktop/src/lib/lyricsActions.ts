import { apiGetLyricsWorkspace, apiRescrapeLyrics } from './ipc';
import { usePlayerStore } from '../stores/playerStore';
import { showToast, toastError } from '../stores/toastStore';

/**
 * Shared lyric rescrape action used by both PlayerBar and ImmersiveStage.
 * Fetches current workspace revision/etag, calls the rescrape endpoint,
 * updates the active player store, and surfaces real success/error toasts.
 */
export async function rescrapeTrackLyrics(trackId: string): Promise<boolean> {
  try {
    const ws = await apiGetLyricsWorkspace({ trackId });
    const updated = await apiRescrapeLyrics({
      trackId,
      expectedRevision: ws.revision ?? 0,
      recordingVersion: ws.recordingVersion ?? '',
      etag: ws.etag ?? null,
    });
    usePlayerStore.getState().applyLyricsUpdate(trackId, updated);
    showToast('success', '已重新刮削歌词');
    return true;
  } catch (err) {
    toastError(err, '重新刮削歌词失败');
    return false;
  }
}
