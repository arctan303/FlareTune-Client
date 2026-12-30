import { beforeEach, describe, expect, it, vi } from 'vitest';
import type { UnifiedTrack } from '../types/ipc';

const ipc = vi.hoisted(() => ({
  apiAdmitTrack: vi.fn(),
  apiFetchLyrics: vi.fn(),
  apiGetCheckpoint: vi.fn(),
  apiGetPreferences: vi.fn(),
  apiRecordListen: vi.fn(),
  apiSaveCheckpoint: vi.fn(),
  apiSavePreferences: vi.fn(),
  audioPause: vi.fn(),
  audioPlay: vi.fn(),
  audioResume: vi.fn(),
  audioSeek: vi.fn(),
  audioSetCrossfade: vi.fn(),
  audioSetFftEnabled: vi.fn(),
  audioSetQuality: vi.fn(),
  audioSetReplayGain: vi.fn(),
  audioSetVolume: vi.fn(),
  lyricsWindowSetClickThrough: vi.fn(),
  lyricsWindowToggle: vi.fn(),
  normalizeIpcError: vi.fn((err: unknown) => {
    const e = err as { code?: string; message?: string } | null;
    return { code: e?.code ?? 'E_IPC', message: e?.message ?? 'failed' };
  }),
  playbackStateLoad: vi.fn(),
  playbackStateSave: vi.fn(),
  // authStore imports (not exercised here, but the module imports them at load time)
  apiChangePassword: vi.fn(),
  apiCheckInstance: vi.fn(),
  apiGetSession: vi.fn(),
  apiGoogleExchange: vi.fn(),
  apiGoogleStatus: vi.fn(),
  apiLogin: vi.fn(),
  apiLogout: vi.fn(),
  cancelGoogleLoopbackListener: vi.fn(),
  openExternalUrl: vi.fn(),
  startGoogleLoopbackListener: vi.fn(),
}));

vi.mock('../lib/ipc', () => ipc);

import { usePlayerStore } from './playerStore';
import { useToastStore } from './toastStore';
import { buildQueueItemMenuItems } from '../lib/menuBuilders';

const track = { id: 't1', title: 'Track', displayTitle: 'Track', artist: 'A', source: 'local' } as unknown as UnifiedTrack;

function makeTrack(id: string, title = id): UnifiedTrack {
  return {
    ...track,
    id,
    title,
    displayTitle: title,
  } as UnifiedTrack;
}

function errorToasts() {
  return useToastStore.getState().toasts.filter((t) => t.kind === 'error');
}

beforeEach(() => {
  vi.clearAllMocks();
  useToastStore.getState().clear();
  ipc.audioPlay.mockResolvedValue(undefined);
  ipc.audioPause.mockResolvedValue(undefined);
  ipc.audioResume.mockResolvedValue(undefined);
  ipc.apiFetchLyrics.mockResolvedValue(null);
  ipc.audioSeek.mockResolvedValue(undefined);
  ipc.audioSetVolume.mockResolvedValue(undefined);
  ipc.audioSetCrossfade.mockResolvedValue(undefined);
  ipc.audioSetReplayGain.mockResolvedValue(undefined);
  usePlayerStore.setState({
    status: 'paused',
    track: null,
    positionSec: 30,
    durationSec: 120,
    bufferedSec: 0,
    volume: 0.5,
    muted: false,
    prevVolume: 0.5,
    crossfadeMs: 0,
    replayGainEnabled: true,
    error: null,
    queue: [],
    queueIndex: -1,
    needsAudioLoad: false,
    lyricsTrackId: null,
    lyrics: null,
  });
});

describe('playerStore seek', () => {
  it('rolls back the optimistic position and toasts when audioSeek rejects', async () => {
    ipc.audioSeek.mockRejectedValueOnce({ code: 'E_SEEK', message: '跳转失败' });

    await usePlayerStore.getState().seek(90);

    const s = usePlayerStore.getState();
    expect(s.positionSec).toBe(30);
    expect(s.getInterpolatedPositionSec()).toBe(30);
    const toasts = errorToasts();
    expect(toasts).toHaveLength(1);
    expect(toasts[0].message).toBe('跳转失败');
    expect(toasts[0].code).toBe('E_SEEK');
  });

  it('commits the position when audioSeek succeeds', async () => {
    await usePlayerStore.getState().seek(90);
    const s = usePlayerStore.getState();
    expect(s.positionSec).toBe(90);
    expect(s.getInterpolatedPositionSec()).toBe(90);
    expect(errorToasts()).toHaveLength(0);
  });
});

describe('playerStore volume / crossfade / replay gain rollback', () => {
  it('rolls back volume/mute state when audioSetVolume rejects', async () => {
    ipc.audioSetVolume.mockRejectedValueOnce({ code: 'E_VOL', message: '' });

    await usePlayerStore.getState().setVolume(0.9);

    const s = usePlayerStore.getState();
    expect(s.volume).toBe(0.5);
    expect(s.muted).toBe(false);
    expect(s.prevVolume).toBe(0.5);
    expect(errorToasts()).toHaveLength(1);
    expect(errorToasts()[0].message).toBe('设置音量失败');
  });

  it('rolls back to mute when toggleMute fails to apply mute', async () => {
    ipc.audioSetVolume.mockRejectedValueOnce({ code: 'E_VOL', message: '音量写入失败' });
    usePlayerStore.setState({ volume: 0.8, muted: false, prevVolume: 0.5 });

    await usePlayerStore.getState().toggleMute();

    const s = usePlayerStore.getState();
    expect(s.volume).toBe(0.8);
    expect(s.muted).toBe(false);
    expect(s.prevVolume).toBe(0.5);
    expect(errorToasts()[0]?.message).toBe('音量写入失败');
  });

  it('rolls back crossfade and replay gain when their commands reject', async () => {
    ipc.audioSetCrossfade.mockRejectedValueOnce({ code: 'E_CF', message: '' });
    await usePlayerStore.getState().setCrossfade(4000);
    expect(usePlayerStore.getState().crossfadeMs).toBe(0);

    ipc.audioSetReplayGain.mockRejectedValueOnce({ code: 'E_RG', message: '' });
    await usePlayerStore.getState().setReplayGain(false);
    expect(usePlayerStore.getState().replayGainEnabled).toBe(true);
    expect(errorToasts()).toHaveLength(2);
  });
});

describe('playerStore togglePlayPause failures', () => {
  it('never rejects and keeps playing state when pause fails', async () => {
    usePlayerStore.setState({ status: 'playing', track, positionSec: 10 });
    ipc.audioPause.mockRejectedValueOnce({ code: 'E_PAUSE', message: '暂停失败' });

    await expect(usePlayerStore.getState().togglePlayPause()).resolves.toBeUndefined();

    expect(usePlayerStore.getState().status).toBe('playing');
    expect(errorToasts()[0]?.message).toBe('暂停失败');
  });

  it('never rejects and keeps paused state when resume fails', async () => {
    usePlayerStore.setState({ status: 'paused', track, positionSec: 10, needsAudioLoad: false });
    ipc.audioResume.mockRejectedValueOnce({ code: 'E_RESUME', message: '继续失败' });

    await expect(usePlayerStore.getState().togglePlayPause()).resolves.toBeUndefined();

    expect(usePlayerStore.getState().status).toBe('paused');
    expect(errorToasts()[0]?.message).toBe('继续失败');
  });
});

describe('playerStore unified queue semantics (A1 / A2 / A3, duplicates allowed)', () => {
  it('A3 playNextInQueue inserts pure copies at queueIndex + 1 without dedupe or switching playback', () => {
    const cur = makeTrack('a', 'current-a');
    const beforeA = makeTrack('a', 'earlier-a');
    const b = makeTrack('b');
    const laterA = makeTrack('a', 'later-a');
    const queue = [beforeA, cur, b, laterA];
    usePlayerStore.setState({ queue, queueIndex: 1, track: cur, status: 'playing' });

    // Insert current track itself plus an already-queued track and repeated batch items.
    usePlayerStore.getState().playNextInQueue([cur, beforeA, cur]);

    const s = usePlayerStore.getState();
    expect(s.queue).toEqual([beforeA, cur, cur, beforeA, cur, b, laterA]);
    expect(s.queue[1]).toBe(cur);
    expect(s.queue[2]).toBe(cur);
    expect(s.queueIndex).toBe(1);
    expect(s.track).toBe(cur);
    expect(s.status).toBe('playing');
    expect(ipc.audioPlay).not.toHaveBeenCalled();

    // Also insert after a current track that has another same-id copy before it.
    usePlayerStore.setState({ queue, queueIndex: 3, track: laterA });
    usePlayerStore.getState().playNextInQueue(beforeA);
    expect(usePlayerStore.getState().queue).toEqual([beforeA, cur, b, laterA, beforeA]);
    expect(usePlayerStore.getState().queueIndex).toBe(3);
    expect(usePlayerStore.getState().track).toBe(laterA);
  });

  it('A3 keeps array order for batch insertion and preserves current index after earlier insertions', () => {
    const cur = makeTrack('cur');
    const q = [makeTrack('x'), cur, makeTrack('z')];
    usePlayerStore.setState({ queue: q, queueIndex: 1, track: cur });
    const n1 = makeTrack('n');
    const n2 = makeTrack('n', 'n-second');
    const x = makeTrack('x', 'another-x');

    usePlayerStore.getState().playNextInQueue([n1, n2, x]);
    expect(usePlayerStore.getState().queue).toEqual([q[0], cur, n1, n2, x, q[2]]);
    expect(usePlayerStore.getState().queueIndex).toBe(1);
  });

  it('A3 on an empty queue starts playback of the first inserted item', async () => {
    const a = makeTrack('a');
    const b = makeTrack('b');
    usePlayerStore.getState().playNextInQueue([a, b]);
    await vi.waitFor(() => expect(ipc.audioPlay).toHaveBeenCalledTimes(1));

    const s = usePlayerStore.getState();
    expect(s.queue.map((t) => t.id)).toEqual(['a', 'b']);
    expect(s.queueIndex).toBe(0);
    expect(s.track).toBe(a);
  });

  it('A2 handleTrackClick inserts and plays the new copy at queueIndex + 1, not the existing old copy', async () => {
    const existing = makeTrack('dup', 'existing-first-copy');
    const b = makeTrack('b');
    const c = makeTrack('c');
    const tail = makeTrack('tail');
    const queue = [existing, b, c, tail];
    usePlayerStore.setState({ queue, queueIndex: 1, track: b, status: 'playing' });

    // Click the very same object reference already stored at queue[0].
    await usePlayerStore.getState().handleTrackClick(existing, [existing, b, c, tail], undefined);

    const s = usePlayerStore.getState();
    expect(s.queue).toEqual([existing, b, existing, c, tail]);
    expect(s.queueIndex).toBe(2);
    expect(s.track).toBe(existing);
    expect(s.status).toBe('loading');
    expect(s.positionSec).toBe(0);
    expect(ipc.audioPlay).toHaveBeenCalledTimes(1);
    expect(ipc.audioPlay).toHaveBeenCalledWith(expect.objectContaining({ track: existing }));
  });

  it('A2 handleTrackClick on the currently playing track queues a second copy and plays it', async () => {
    const cur = makeTrack('cur');
    const b = makeTrack('b');
    usePlayerStore.setState({ queue: [cur, b], queueIndex: 0, track: cur, status: 'playing' });

    await usePlayerStore.getState().handleTrackClick(cur, [cur, b], undefined);

    const s = usePlayerStore.getState();
    expect(s.queue).toHaveLength(3);
    expect(s.queue[1]).toBe(cur);
    expect(s.queueIndex).toBe(1);
    expect(ipc.audioPlay).toHaveBeenCalledTimes(1);
  });

  it('A1 handleTrackClick replaces the queue and plays the clicked occurrence for collections', async () => {
    const old = makeTrack('old');
    const firstCopy = makeTrack('dup', 'first');
    const middle = makeTrack('mid');
    const secondCopy = makeTrack('dup', 'second');
    const contextQueue = [firstCopy, middle, secondCopy];
    usePlayerStore.setState({ queue: [old], queueIndex: 0, track: old, status: 'playing' });

    await usePlayerStore
      .getState()
      .handleTrackClick(secondCopy, contextQueue, { kind: 'playlist', id: 'pl1' });

    const s = usePlayerStore.getState();
    expect(s.queue).toEqual(contextQueue);
    expect(s.queue).not.toEqual([old]);
    expect(s.queueIndex).toBe(2);
    expect(s.track).toBe(secondCopy);
    expect(s.positionSec).toBe(0);
    expect(ipc.audioPlay).toHaveBeenCalledWith(expect.objectContaining({ track: secondCopy }));
  });

  it('addToQueue appends duplicates instead of skipping ids already in the queue', () => {
    const cur = makeTrack('a');
    const b = makeTrack('b');
    usePlayerStore.setState({ queue: [cur], queueIndex: 0, track: cur, status: 'playing' });

    usePlayerStore.getState().addToQueue([cur, b, cur]);

    const s = usePlayerStore.getState();
    expect(s.queue).toEqual([cur, cur, b, cur]);
    expect(s.queueIndex).toBe(0);
    expect(s.track).toBe(cur);
    expect(ipc.audioPlay).not.toHaveBeenCalled();
  });

  it('index-based jump, queue menu play, remove, and move target exact rows with duplicate ids', async () => {
    const a0 = makeTrack('a', 'a0');
    const b = makeTrack('b');
    const a2 = makeTrack('a', 'a2');
    const c = makeTrack('c');
    const queue = [a0, b, a2, c];
    usePlayerStore.setState({ queue, queueIndex: 0, track: a0, status: 'playing', positionSec: 0 });

    // Direct jump to second same-id row.
    await usePlayerStore.getState().playTrack(a2, queue, { startIndex: 2 });
    expect(usePlayerStore.getState().queueIndex).toBe(2);
    expect(usePlayerStore.getState().track).toBe(a2);

    // Queue context menu "立即播放" for row index 2.
    const menuItems = buildQueueItemMenuItems(a2, 2, { queue, isCurrent: false });
    menuItems.find((i) => i.id === 'queue-play-now')?.onSelect?.();
    await vi.waitFor(() => expect(usePlayerStore.getState().queueIndex).toBe(2));
    expect(usePlayerStore.getState().track).toBe(a2);

    // Remove first duplicate row (index 0) shifts queueIndex from 2 -> 1 without touching current item.
    usePlayerStore.getState().removeFromQueue(0);
    expect(usePlayerStore.getState().queue).toEqual([b, a2, c]);
    expect(usePlayerStore.getState().queueIndex).toBe(1);
    expect(usePlayerStore.getState().track).toBe(a2);

    // Move another row across the current item; current anchor shifts with it.
    usePlayerStore.getState().moveQueueItem(2, 0); // move c before b -> [c, b, a2]
    expect(usePlayerStore.getState().queue).toEqual([c, b, a2]);
    expect(usePlayerStore.getState().queueIndex).toBe(2);
    expect(usePlayerStore.getState().queue[usePlayerStore.getState().queueIndex]).toBe(a2);
  });

  it('moveQueueItem updates queueIndex to the destination when moving the current duplicate row', () => {
    const a0 = makeTrack('a', 'a0');
    const b = makeTrack('b');
    const a2 = makeTrack('a', 'a2');
    usePlayerStore.setState({ queue: [a0, b, a2], queueIndex: 2, track: a2 });
    usePlayerStore.getState().moveQueueItem(2, 0);
    expect(usePlayerStore.getState().queue).toEqual([a2, a0, b]);
    expect(usePlayerStore.getState().queueIndex).toBe(0);
  });

  it('playNext and playPrev navigate by queueIndex even when adjacent tracks share the same id', async () => {
    const a0 = makeTrack('a', 'a0');
    const a1 = makeTrack('a', 'a1');
    const b = makeTrack('b');
    usePlayerStore.setState({ queue: [a0, a1, b], queueIndex: 0, track: a0, status: 'playing' });

    await usePlayerStore.getState().playNext();
    expect(usePlayerStore.getState().queueIndex).toBe(1);
    expect(usePlayerStore.getState().track).toBe(a1);

    await usePlayerStore.getState().playPrev();
    expect(usePlayerStore.getState().queueIndex).toBe(0);
    expect(usePlayerStore.getState().track).toBe(a0);

    // Auto-advance after A3 insertion reaches the inserted copy.
    usePlayerStore.getState().playNextInQueue(a1);
    await usePlayerStore.getState().playNext(false);
    expect(usePlayerStore.getState().queueIndex).toBe(1);
    expect(usePlayerStore.getState().queue[1]).toBe(a1);
  });
});
