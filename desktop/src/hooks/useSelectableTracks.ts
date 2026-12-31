import { useEffect, useRef } from 'react';
import { useNavStore } from '../stores/navStore';
import type { UnifiedTrack } from '../types/ipc';

/**
 * Registers the current view's selectable list with navStore while multi-select is active,
 * enabling the shared "全选" action in MultiSelectBar without each view owning the toolbar.
 */
export function getTrackIdSignature(tracks: ReadonlyArray<{ id: string }>): string {
  return tracks.map((t) => t.id).join('\u0000');
}

export function useSelectableTracks(tracks: UnifiedTrack[]): void {
  const active = useNavStore((s) => s.multiSelectActive);
  const setSelectableTracks = useNavStore((s) => s.setSelectableTracks);

  // Callers often pass freshly-derived arrays (filter/sort/map) on every render.
  // Compare by id sequence so the effect only re-registers when the selection set
  // actually changes instead of resetting navStore on every render.
  const signature = getTrackIdSignature(tracks);
  const tracksRef = useRef(tracks);
  // Always point the ref at the latest render's objects (fresh metadata) without
  // changing the effect deps, so same-id renders never trigger re-registration.
  tracksRef.current = tracks;

  useEffect(() => {
    if (!active) return;
    setSelectableTracks(tracksRef.current);
    return () => setSelectableTracks([]);
  }, [active, signature, setSelectableTracks]);
}
