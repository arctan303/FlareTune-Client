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

const track = { id: 't1', title: 'Track', displayTitle: 'Track', artist: 'A', source: 'local' } as unknown as UnifiedTrack;

function errorToasts() {
  return useToastStore.getState().toasts.filter((t) => t.kind === 'error');
}

beforeEach(() => {
  vi.clearAllMocks();
  useToastStore.getState().clear();
  ipc.audioPause.mockResolvedValue(undefined);
  ipc.audioResume.mockResolvedValue(undefined);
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
    expect(toasts[0].messageKey).toBe('跳转播放进度失败');
    expect(toasts[0].message).toBe('跳转播放进度失败');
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
    expect(errorToasts()[0].messageKey).toBe('设置音量失败');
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
    expect(errorToasts()[0]?.messageKey).toBe('设置音量失败');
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
    expect(errorToasts()[0]?.messageKey).toBe('暂停播放失败');
  });

  it('never rejects and keeps paused state when resume fails', async () => {
    usePlayerStore.setState({ status: 'paused', track, positionSec: 10, needsAudioLoad: false });
    ipc.audioResume.mockRejectedValueOnce({ code: 'E_RESUME', message: '继续失败' });

    await expect(usePlayerStore.getState().togglePlayPause()).resolves.toBeUndefined();

    expect(usePlayerStore.getState().status).toBe('paused');
    expect(errorToasts()[0]?.messageKey).toBe('继续播放失败');
  });
});
