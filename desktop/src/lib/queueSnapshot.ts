import type { UnifiedTrack } from '../types/ipc';
import { isTrackPlayable } from './media';

export interface LocalQueueSnapshot {
  id: string;
  savedAt: number;
  tracks: UnifiedTrack[];
  currentTrackId?: string | null;
  currentQueueIndex?: number | null;
}

export interface QueueSnapshotRestorePlan {
  playable: UnifiedTrack[];
  target: UnifiedTrack;
  /** Index of `target` inside `playable` (the filtered queue passed to `playTrack`). */
  startIndex: number;
}

/**
 * Resolves the exact playable occurrence to restore from a saved queue snapshot.
 * Prefers a valid `currentQueueIndex` (mapped through the playable filter so duplicate
 * ids and preceding unplayable rows don't shift the position); legacy snapshots without
 * a valid `currentQueueIndex` fall back to the first playable match of `currentTrackId`.
 */
export function resolveQueueSnapshotRestore(
  snap: Pick<LocalQueueSnapshot, 'tracks' | 'currentTrackId' | 'currentQueueIndex'>
): QueueSnapshotRestorePlan | null {
  const tracks = Array.isArray(snap.tracks) ? snap.tracks : [];
  const playable: UnifiedTrack[] = [];
  // Maps an original index in `tracks` to its index in `playable` (-1 if unplayable).
  const playableIndexByOrig = new Int32Array(tracks.length).fill(-1);
  for (let i = 0; i < tracks.length; i++) {
    if (isTrackPlayable(tracks[i])) {
      playableIndexByOrig[i] = playable.length;
      playable.push(tracks[i]);
    }
  }
  if (playable.length === 0) return null;

  const qIdx = snap.currentQueueIndex;
  if (
    typeof qIdx === 'number' &&
    Number.isInteger(qIdx) &&
    qIdx >= 0 &&
    qIdx < tracks.length
  ) {
    const mapped = playableIndexByOrig[qIdx];
    if (mapped >= 0) {
      return { playable, target: playable[mapped], startIndex: mapped };
    }
  }

  const byId = snap.currentTrackId ? playable.findIndex((t) => t.id === snap.currentTrackId) : -1;
  const startIndex = byId >= 0 ? byId : 0;
  return { playable, target: playable[startIndex], startIndex };
}
