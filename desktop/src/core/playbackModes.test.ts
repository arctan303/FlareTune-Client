import { describe, expect, it } from 'vitest';
import {
  PLAY_MODES,
  PLAY_MODE_LABELS,
  isPlayMode,
  nextPlayMode,
  normalizePlayMode,
  resolveAutoAdvance,
  resolveManualNext,
  resolvePrevIndex,
} from './playbackModes';

const queue = ['a', 'b', 'c', 'd'];

describe('playbackModes', () => {
  it('defines the four cross-client modes in canonical order', () => {
    expect(PLAY_MODES).toEqual(['sequence', 'loop', 'single', 'random']);
    expect(PLAY_MODE_LABELS).toEqual({
      sequence: '顺序播放',
      loop: '列表循环',
      single: '单曲循环',
      random: '随机播放',
    });
  });

  it('validates and normalizes persisted modes (legacy shuffle maps to random)', () => {
    expect(isPlayMode('single')).toBe(true);
    expect(isPlayMode('shuffle')).toBe(false);
    expect(normalizePlayMode('single')).toBe('single');
    expect(normalizePlayMode('random')).toBe('random');
    expect(normalizePlayMode('shuffle')).toBe('random');
    expect(normalizePlayMode(undefined)).toBe('sequence');
    expect(normalizePlayMode('nonsense')).toBe('sequence');
  });

  it('cycles through the four modes in canonical order', () => {
    expect(nextPlayMode('sequence')).toBe('loop');
    expect(nextPlayMode('loop')).toBe('single');
    expect(nextPlayMode('single')).toBe('random');
    expect(nextPlayMode('random')).toBe('sequence');
  });

  it('auto-advance: sequence stops at the end, loop wraps', () => {
    expect(resolveAutoAdvance(queue, 3, 'sequence')).toEqual({ type: 'stop' });
    expect(resolveAutoAdvance(queue, 1, 'sequence')).toEqual({ type: 'index', index: 2 });
    expect(resolveAutoAdvance(queue, 3, 'loop')).toEqual({ type: 'index', index: 0 });
  });

  it('auto-advance: single repeats the current track', () => {
    expect(resolveAutoAdvance(queue, 2, 'single')).toEqual({ type: 'repeat' });
  });

  it('auto-advance: random never picks the current index when alternatives exist', () => {
    for (const r of [0, 0.3, 0.6, 0.999]) {
      const res = resolveAutoAdvance(queue, 1, 'random', () => r);
      expect(res.type).toBe('index');
      if (res.type === 'index') expect(res.index).not.toBe(1);
    }
    expect(resolveAutoAdvance(['only'], 0, 'random')).toEqual({ type: 'repeat' });
  });

  it('manual next moves forward and wraps in ordered modes', () => {
    for (const mode of ['sequence', 'loop', 'single'] as const) {
      expect(resolveManualNext(queue, 0, mode)).toEqual({ type: 'index', index: 1 });
      expect(resolveManualNext(queue, 3, mode)).toEqual({ type: 'index', index: 0 });
    }
  });

  it('manual next in random mode picks another playable track', () => {
    for (const r of [0, 0.4, 0.99]) {
      const res = resolveManualNext(queue, 1, 'random', () => r);
      expect(res.type).toBe('index');
      if (res.type === 'index') expect(res.index).not.toBe(1);
    }
  });

  it('prev moves backward with wrap-around', () => {
    expect(resolvePrevIndex(queue, 2)).toBe(1);
    expect(resolvePrevIndex(queue, 0)).toBe(3);
    expect(resolvePrevIndex([], 0)).toBe(-1);
  });

  it('skips unplayable entries', () => {
    const playable = (id: string) => id !== 'b' && id !== 'd';
    expect(resolveAutoAdvance(queue, 0, 'sequence', Math.random, playable)).toEqual({
      type: 'index',
      index: 2,
    });
    expect(resolveAutoAdvance(queue, 2, 'sequence', Math.random, playable)).toEqual({ type: 'stop' });
    expect(resolveManualNext(queue, 0, 'loop', Math.random, playable)).toEqual({
      type: 'index',
      index: 2,
    });
    expect(resolvePrevIndex(queue, 2, playable)).toBe(0);
    expect(resolvePrevIndex(queue, 0, playable)).toBe(2);
  });
});
