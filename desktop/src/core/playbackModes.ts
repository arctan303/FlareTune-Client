/**
 * Cross-client playback mode contract (aligned with Web `constants/playbackModes.js`
 * and Android shuffle + repeat 0..2). Pure functions only: no React, no IPC, no DOM.
 *
 * - sequence: 顺序播放 —— auto-advance stops at the end of the queue
 * - loop:     列表循环 —— auto-advance wraps to the first playable track
 * - single:   单曲循环 —— auto-advance repeats the current track
 * - random:   随机播放 —— auto-advance picks a random other playable track
 */

import type { MessageKey } from '../i18n';

export type PlayMode = 'sequence' | 'loop' | 'single' | 'random';

export const PLAY_MODES: readonly PlayMode[] = ['sequence', 'loop', 'single', 'random'];

export const PLAY_MODE_LABELS: Record<PlayMode, MessageKey> = {
  sequence: '顺序播放',
  loop: '列表循环',
  single: '单曲循环',
  random: '随机播放',
};

export function isPlayMode(value: unknown): value is PlayMode {
  return typeof value === 'string' && (PLAY_MODES as readonly string[]).includes(value);
}

/** Normalizes persisted/snapshot values, including the legacy desktop `shuffle` alias. */
export function normalizePlayMode(raw: unknown): PlayMode {
  if (isPlayMode(raw)) return raw;
  if (raw === 'shuffle') return 'random';
  return 'sequence';
}

export function nextPlayMode(mode: PlayMode): PlayMode {
  return PLAY_MODES[(PLAY_MODES.indexOf(mode) + 1) % PLAY_MODES.length];
}

export type AdvanceDecision = { type: 'index'; index: number } | { type: 'repeat' } | { type: 'stop' };

type Predicate<T> = (item: T) => boolean;
type Rng = () => number;

function playableIndices<T>(queue: T[], isPlayable?: Predicate<T>): number[] {
  const indices: number[] = [];
  queue.forEach((item, index) => {
    if (!isPlayable || isPlayable(item)) indices.push(index);
  });
  return indices;
}

function pickRandomOther(playable: number[], currentIndex: number, rng: Rng): number {
  const candidates = playable.filter((index) => index !== currentIndex);
  if (candidates.length === 0) return playable[0];
  const pos = Math.min(candidates.length - 1, Math.max(0, Math.floor(rng() * candidates.length)));
  return candidates[pos];
}

/** Decides what happens when the current track ends naturally. */
export function resolveAutoAdvance<T>(
  queue: T[],
  queueIndex: number,
  mode: PlayMode,
  rng: Rng = Math.random,
  isPlayable?: Predicate<T>
): AdvanceDecision {
  const playable = playableIndices(queue, isPlayable);
  if (playable.length === 0) return { type: 'stop' };

  const currentIndex = queueIndex >= 0 && queueIndex < queue.length ? queueIndex : -1;
  const currentPlayable = currentIndex >= 0 && playable.includes(currentIndex);

  if (mode === 'single' && currentPlayable) return { type: 'repeat' };

  if (mode === 'random') {
    if (playable.length <= 1) return currentPlayable ? { type: 'repeat' } : { type: 'index', index: playable[0] };
    return { type: 'index', index: pickRandomOther(playable, currentIndex, rng) };
  }

  const afterCurrent = playable.find((index) => index > currentIndex);
  if (afterCurrent !== undefined) return { type: 'index', index: afterCurrent };
  if (mode === 'loop') return { type: 'index', index: playable[0] };
  return { type: 'stop' };
}

/** Decides what a manual "next" press does. Random mode picks another playable track; ordered modes move forward and wrap. */
export function resolveManualNext<T>(
  queue: T[],
  queueIndex: number,
  mode: PlayMode,
  rng: Rng = Math.random,
  isPlayable?: Predicate<T>
): AdvanceDecision {
  const playable = playableIndices(queue, isPlayable);
  if (playable.length === 0) return { type: 'stop' };

  const currentIndex = queueIndex >= 0 && queueIndex < queue.length ? queueIndex : -1;

  if (mode === 'random' && playable.length > 1) {
    return { type: 'index', index: pickRandomOther(playable, currentIndex, rng) };
  }

  const afterCurrent = playable.find((index) => index > currentIndex);
  return { type: 'index', index: afterCurrent !== undefined ? afterCurrent : playable[0] };
}

/** Returns the previous playable index, wrapping around; -1 when the queue has no playable track. */
export function resolvePrevIndex<T>(
  queue: T[],
  queueIndex: number,
  isPlayable?: Predicate<T>
): number {
  const playable = playableIndices(queue, isPlayable);
  if (playable.length === 0) return -1;
  const currentIndex = queueIndex >= 0 && queueIndex < queue.length ? queueIndex : 0;
  const before = [...playable].reverse().find((index) => index < currentIndex);
  return before !== undefined ? before : playable[playable.length - 1];
}

/** Fisher-Yates shuffle returning a new array; shared by every "随机播放" entry point. */
export function shuffleTracks<T>(list: T[], rng: Rng = Math.random): T[] {
  const next = [...list];
  for (let i = next.length - 1; i > 0; i -= 1) {
    const j = Math.min(i, Math.floor(rng() * (i + 1)));
    [next[i], next[j]] = [next[j], next[i]];
  }
  return next;
}
