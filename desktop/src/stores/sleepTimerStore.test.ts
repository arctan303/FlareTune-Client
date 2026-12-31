import { beforeEach, describe, expect, it, vi, afterEach } from 'vitest';
import { formatSleepRemaining, useSleepTimerStore } from './sleepTimerStore';

afterEach(() => {
  useSleepTimerStore.getState().cancel();
  vi.useRealTimers();
});

beforeEach(() => {
  useSleepTimerStore.getState().cancel();
});

describe('sleepTimerStore', () => {
  it('fires once when the duration elapses', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-30T00:00:00Z'));
    const store = useSleepTimerStore.getState();
    store.startDuration(10);
    expect(useSleepTimerStore.getState().remainingSec).toBe(600);

    const base = Date.now();
    expect(useSleepTimerStore.getState().tick(base + 60_000)).toBe(false);
    expect(useSleepTimerStore.getState().remainingSec).toBe(540);
    expect(useSleepTimerStore.getState().tick(base + 600_000)).toBe(true);
    expect(useSleepTimerStore.getState().mode).toBe('off');
    expect(useSleepTimerStore.getState().tick(base + 601_000)).toBe(false);
  });

  it('keeps the chosen duration while the countdown drains', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-30T00:00:00Z'));
    useSleepTimerStore.getState().startDuration(60);
    const base = Date.now();
    useSleepTimerStore.getState().tick(base + 5000);
    // The select must keep showing the 60-minute option instead of deriving it from remainingSec.
    expect(useSleepTimerStore.getState().durationMinutes).toBe(60);
    expect(useSleepTimerStore.getState().remainingSec).toBe(3595);
    expect(useSleepTimerStore.getState().tick(base + 3600_000)).toBe(true);
    expect(useSleepTimerStore.getState().durationMinutes).toBeNull();
  });

  it('end-of-track is consumed exactly once', () => {
    useSleepTimerStore.getState().startEndOfTrack();
    expect(useSleepTimerStore.getState().consumeEndOfTrack()).toBe(true);
    expect(useSleepTimerStore.getState().consumeEndOfTrack()).toBe(false);
  });

  it('cancel clears any armed timer', () => {
    useSleepTimerStore.getState().startDuration(5);
    useSleepTimerStore.getState().cancel();
    expect(useSleepTimerStore.getState()).toMatchObject({
      mode: 'off',
      endsAt: null,
      remainingSec: 0,
    });
  });

  it('formats remaining time', () => {
    expect(formatSleepRemaining(0)).toBe('0:00');
    expect(formatSleepRemaining(75)).toBe('1:15');
  });
});
