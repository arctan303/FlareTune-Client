import { create } from 'zustand';

export type SleepTimerMode = 'off' | 'duration' | 'end-of-track';

interface SleepTimerState {
  mode: SleepTimerMode;
  /** Epoch ms when the duration timer fires (null for end-of-track / off). */
  endsAt: number | null;
  /** The duration option the user picked (minutes), kept so the select shows the choice, not the remaining time. */
  durationMinutes: number | null;
  /** Remaining seconds for display, refreshed by `tick`. */
  remainingSec: number;
  /** Arms a countdown; 0 cancels. */
  startDuration: (minutes: number) => void;
  /** Pauses after the current track finishes instead of advancing. */
  startEndOfTrack: () => void;
  cancel: () => void;
  /** Called once per second; returns true exactly once when the countdown fires. */
  tick: (now?: number) => boolean;
  /** Consumed by the player when the current track ends; true means stop instead of advancing. */
  consumeEndOfTrack: () => boolean;
}

export const useSleepTimerStore = create<SleepTimerState>((set, get) => ({
  mode: 'off',
  endsAt: null,
  durationMinutes: null,
  remainingSec: 0,

  startDuration: (minutes) => {
    if (!Number.isFinite(minutes) || minutes <= 0) {
      set({ mode: 'off', endsAt: null, durationMinutes: null, remainingSec: 0 });
      return;
    }
    set({
      mode: 'duration',
      endsAt: Date.now() + Math.round(minutes * 60_000),
      durationMinutes: minutes,
      remainingSec: Math.round(minutes * 60),
    });
  },

  startEndOfTrack: () =>
    set({ mode: 'end-of-track', endsAt: null, durationMinutes: null, remainingSec: 0 }),

  cancel: () => set({ mode: 'off', endsAt: null, durationMinutes: null, remainingSec: 0 }),

  tick: (now = Date.now()) => {
    const { mode, endsAt } = get();
    if (mode !== 'duration' || endsAt === null) return false;
    const remainingMs = endsAt - now;
    if (remainingMs <= 0) {
      set({ mode: 'off', endsAt: null, durationMinutes: null, remainingSec: 0 });
      return true;
    }
    const nextSec = Math.ceil(remainingMs / 1000);
    if (nextSec !== get().remainingSec) {
      set({ remainingSec: nextSec });
    }
    return false;
  },

  consumeEndOfTrack: () => {
    if (get().mode !== 'end-of-track') return false;
    set({ mode: 'off', endsAt: null, durationMinutes: null, remainingSec: 0 });
    return true;
  },
}));

export function formatSleepRemaining(totalSec: number): string {
  const safe = Math.max(0, Math.round(totalSec));
  const minutes = Math.floor(safe / 60);
  const seconds = safe % 60;
  return `${minutes}:${seconds.toString().padStart(2, '0')}`;
}
