// @vitest-environment jsdom
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import { DEFAULT_PALETTE, extractCoverPalette } from './media';

let behavior: 'load' | 'error' = 'load';
let created = 0;

class MockImage {
  onload: (() => void) | null = null;
  onerror: (() => void) | null = null;
  crossOrigin = '';
  private _src = '';
  set src(value: string) {
    this._src = value;
    created += 1;
    const current = behavior;
    queueMicrotask(() => {
      if (current === 'load') this.onload?.();
      else this.onerror?.();
    });
  }
  get src() {
    return this._src;
  }
}

beforeEach(() => {
  created = 0;
  behavior = 'load';
  vi.stubGlobal('Image', MockImage);
  vi.spyOn(HTMLCanvasElement.prototype, 'getContext').mockReturnValue({
    drawImage: () => {},
    getImageData: () => ({
      data: new Uint8ClampedArray(24 * 24 * 4).fill(120),
    }),
  } as unknown as CanvasRenderingContext2D);
});

afterEach(() => {
  vi.unstubAllGlobals();
});

describe('extractCoverPalette caching', () => {
  it('returns the default palette for a null url without touching Image', async () => {
    await expect(extractCoverPalette(null)).resolves.toBe(DEFAULT_PALETTE);
    expect(created).toBe(0);
  });

  it('caches successful extractions per url', async () => {
    const first = await extractCoverPalette('https://cdn.example/ok-1.jpg');
    expect(created).toBe(1);
    const second = await extractCoverPalette('https://cdn.example/ok-1.jpg');
    expect(created).toBe(1);
    expect(second).toEqual(first);
  });

  it('does not cache failures so a later attempt can retry', async () => {
    behavior = 'error';
    const failed = await extractCoverPalette('https://cdn.example/flaky.jpg');
    expect(failed).toBe(DEFAULT_PALETTE);
    expect(created).toBe(1);

    behavior = 'load';
    const retried = await extractCoverPalette('https://cdn.example/flaky.jpg');
    expect(created).toBe(2);
    expect(retried).not.toBe(DEFAULT_PALETTE);

    // Now that it succeeded it is cached.
    await extractCoverPalette('https://cdn.example/flaky.jpg');
    expect(created).toBe(2);
  });

  it('evicts the least-recently-used entry beyond the cache capacity (64)', async () => {
    const urls = Array.from({ length: 65 }, (_, i) => `https://cdn.example/cover-${i}.jpg`);
    for (const url of urls) {
      await extractCoverPalette(url);
    }
    expect(created).toBe(65);

    // Most recent entry is still cached.
    await extractCoverPalette(urls[64]);
    expect(created).toBe(65);

    // The oldest entry was evicted and must be re-fetched.
    await extractCoverPalette(urls[0]);
    expect(created).toBe(66);
  });
});
