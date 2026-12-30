import { describe, expect, it } from 'vitest';
import type { UnifiedTrack } from '../types/ipc';
import { resolveQueueSnapshotRestore } from './queueSnapshot';

function makeTrack(id: string, title = id, playable = true): UnifiedTrack {
  return {
    id,
    title,
    displayTitle: title,
    availability: { status: playable ? 'available' : 'source_disabled' },
  } as unknown as UnifiedTrack;
}

describe('resolveQueueSnapshotRestore', () => {
  it('restores the exact second duplicate occurrence using currentQueueIndex', () => {
    const firstCopy = makeTrack('a', 'first-a');
    const mid = makeTrack('b');
    const secondCopy = makeTrack('a', 'second-a');
    const tracks = [firstCopy, mid, secondCopy];

    const plan = resolveQueueSnapshotRestore({
      tracks,
      currentTrackId: 'a',
      currentQueueIndex: 2,
    });

    expect(plan).not.toBeNull();
    expect(plan?.target).toBe(secondCopy);
    expect(plan?.startIndex).toBe(2);
    expect(plan?.playable[plan.startIndex]).toBe(secondCopy);
  });

  it('maps original queueIndex across unplayable items into the filtered playable index', () => {
    const unplayable0 = makeTrack('u0', 'u0', false);
    const firstA = makeTrack('a', 'a0');
    const unplayable1 = makeTrack('u1', 'u1', false);
    const secondA = makeTrack('a', 'a2');
    const tracks = [unplayable0, firstA, unplayable1, secondA];

    const plan = resolveQueueSnapshotRestore({
      tracks,
      currentTrackId: 'a',
      currentQueueIndex: 3,
    });

    expect(plan?.playable).toEqual([firstA, secondA]);
    expect(plan?.target).toBe(secondA);
    expect(plan?.startIndex).toBe(1);
    expect(plan?.playable[plan.startIndex]).toBe(secondA);
  });

  it('falls back to the first playable match by id for legacy snapshots without currentQueueIndex', () => {
    const firstCopy = makeTrack('a', 'first');
    const b = makeTrack('b');
    const secondCopy = makeTrack('a', 'second');

    const plan = resolveQueueSnapshotRestore({
      tracks: [firstCopy, b, secondCopy],
      currentTrackId: 'a',
    });

    expect(plan?.target).toBe(firstCopy);
    expect(plan?.startIndex).toBe(0);
  });

  it('falls back to id lookup when currentQueueIndex is out of range or not an integer', () => {
    const a0 = makeTrack('a', 'a0');
    const b = makeTrack('b');
    const a2 = makeTrack('a', 'a2');
    const tracks = [a0, b, a2];

    for (const badIdx of [-1, 3, 100, 1.5, Number.NaN]) {
      const plan = resolveQueueSnapshotRestore({
        tracks,
        currentTrackId: 'a',
        currentQueueIndex: badIdx,
      });
      expect(plan?.target).toBe(a0);
      expect(plan?.startIndex).toBe(0);
    }
  });

  it('falls back to id lookup when currentQueueIndex points at an unplayable row', () => {
    const unplayableA = makeTrack('a', 'disabled-a', false);
    const playableA = makeTrack('a', 'playable-a', true);
    const plan = resolveQueueSnapshotRestore({
      tracks: [unplayableA, playableA],
      currentTrackId: 'a',
      currentQueueIndex: 0,
    });
    expect(plan?.target).toBe(playableA);
    expect(plan?.startIndex).toBe(0);
  });

  it('falls back to index 0 when neither currentQueueIndex nor currentTrackId resolves, or returns null when nothing is playable', () => {
    const b = makeTrack('b');
    const plan = resolveQueueSnapshotRestore({ tracks: [b], currentTrackId: 'missing' });
    expect(plan?.startIndex).toBe(0);
    expect(plan?.target).toBe(b);

    expect(
      resolveQueueSnapshotRestore({
        tracks: [makeTrack('u', 'u', false)],
        currentTrackId: 'u',
        currentQueueIndex: 0,
      })
    ).toBeNull();
  });
});
