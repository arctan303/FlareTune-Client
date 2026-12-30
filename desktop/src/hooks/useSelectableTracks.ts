import { useEffect } from 'react';
import { useNavStore } from '../stores/navStore';
import type { UnifiedTrack } from '../types/ipc';

/**
 * Registers the current view's selectable list with navStore while multi-select is active,
 * enabling the shared "全选" action in MultiSelectBar without each view owning the toolbar.
 */
export function useSelectableTracks(tracks: UnifiedTrack[]): void {
  const active = useNavStore((s) => s.multiSelectActive);
  const setSelectableTracks = useNavStore((s) => s.setSelectableTracks);

  useEffect(() => {
    if (!active) return;
    setSelectableTracks(tracks);
    return () => setSelectableTracks([]);
  }, [active, tracks, setSelectableTracks]);
}
