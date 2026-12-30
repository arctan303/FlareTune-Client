// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';
import { renderHook } from '@testing-library/react';
import type { UnifiedTrack } from '../types/ipc';
import { useNavStore } from '../stores/navStore';
import { getTrackIdSignature, useSelectableTracks } from './useSelectableTracks';

const makeTracks = (...ids: string[]) =>
  ids.map((id) => ({ id, title: id }) as unknown as UnifiedTrack);

beforeEach(() => {
  useNavStore.getState().reset();
});

describe('useSelectableTracks', () => {
  it('builds a stable id signature', () => {
    expect(getTrackIdSignature(makeTracks('a', 'b'))).toBe('a\u0000b');
    expect(getTrackIdSignature([])).toBe('');
  });

  it('does not re-register when a new array has the same id sequence', () => {
    const original = useNavStore.getState();
    const setSelectableTracks = vi.fn((tracks: UnifiedTrack[]) =>
      original.setSelectableTracks(tracks)
    );
    useNavStore.setState({ multiSelectActive: true, setSelectableTracks });

    const { rerender } = renderHook(({ tracks }) => useSelectableTracks(tracks), {
      initialProps: { tracks: makeTracks('a', 'b') },
    });
    expect(setSelectableTracks).toHaveBeenCalledTimes(1);
    expect(useNavStore.getState().selectableTracks.map((t) => t.id)).toEqual(['a', 'b']);

    // Fresh derived array with the same ids: no re-registration.
    rerender({ tracks: makeTracks('a', 'b') });
    expect(setSelectableTracks).toHaveBeenCalledTimes(1);

    // Actual selection-set change: cleanup clears then re-registers with the new list.
    rerender({ tracks: makeTracks('a', 'c') });
    expect(setSelectableTracks).toHaveBeenCalledTimes(3);
    const lastArg = setSelectableTracks.mock.calls[2][0];
    expect(lastArg.map((t) => t.id)).toEqual(['a', 'c']);
    expect(useNavStore.getState().selectableTracks.map((t) => t.id)).toEqual(['a', 'c']);
  });

  it('registers the latest Song objects after metadata-only updates', () => {
    const original = useNavStore.getState();
    const setSelectableTracks = vi.fn((tracks: UnifiedTrack[]) =>
      original.setSelectableTracks(tracks)
    );
    useNavStore.setState({ multiSelectActive: true, setSelectableTracks });

    const first = [{ id: 'a', title: 'Old Title' } as unknown as UnifiedTrack];
    const { rerender } = renderHook(({ tracks }) => useSelectableTracks(tracks), {
      initialProps: { tracks: first },
    });

    // Same id sequence with updated metadata: no redundant re-registration.
    const updated = [{ id: 'a', title: 'New Title' } as unknown as UnifiedTrack];
    rerender({ tracks: updated });
    expect(setSelectableTracks).toHaveBeenCalledTimes(1);

    // When selection set later changes, the effect must read the fresh Song object.
    const next = [
      { id: 'a', title: 'New Title' } as unknown as UnifiedTrack,
      { id: 'b', title: 'B' } as unknown as UnifiedTrack,
    ];
    rerender({ tracks: next });
    expect(setSelectableTracks).toHaveBeenCalledTimes(3);
    expect(useNavStore.getState().selectableTracks[0].title).toBe('New Title');
  });
});
