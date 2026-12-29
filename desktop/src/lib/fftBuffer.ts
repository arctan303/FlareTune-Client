import type { AudioFftEvent } from '../types/ipc';

export interface FftState {
  bins: Float32Array;
  bass: number;
  mid: number;
  treble: number;
  rms: number;
  beat: number;
  timestampMs: number;
  active: boolean;
}

/**
 * High-frequency mutable FFT buffer updated at 60fps by `audio://fft`.
 * Visualizers read directly inside `requestAnimationFrame` without causing React re-renders.
 */
export const fftBuffer: FftState = {
  bins: new Float32Array(64),
  bass: 0,
  mid: 0,
  treble: 0,
  rms: 0,
  beat: 0,
  timestampMs: 0,
  active: false,
};

export function updateFftBuffer(event: AudioFftEvent): void {
  const len = Math.min(64, event.bins.length);
  for (let i = 0; i < len; i++) {
    fftBuffer.bins[i] = Number.isFinite(event.bins[i]) ? event.bins[i] : 0;
  }
  for (let i = len; i < 64; i++) {
    fftBuffer.bins[i] = 0;
  }
  fftBuffer.bass = Number.isFinite(event.bass) ? event.bass : 0;
  fftBuffer.mid = Number.isFinite(event.mid) ? event.mid : 0;
  fftBuffer.treble = Number.isFinite(event.treble) ? event.treble : 0;
  fftBuffer.rms = Number.isFinite(event.rms) ? event.rms : 0;
  fftBuffer.beat = Number.isFinite(event.beat) ? event.beat : 0;
  fftBuffer.timestampMs = event.timestampMs;
  fftBuffer.active = true;
}

export function resetFftBuffer(): void {
  fftBuffer.bins.fill(0);
  fftBuffer.bass = 0;
  fftBuffer.mid = 0;
  fftBuffer.treble = 0;
  fftBuffer.rms = 0;
  fftBuffer.beat = 0;
  fftBuffer.active = false;
}
