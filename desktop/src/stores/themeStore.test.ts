// @vitest-environment jsdom
import { beforeEach, describe, expect, it, vi } from 'vitest';

const ipc = vi.hoisted(() => ({
  windowApplyMica: vi.fn(),
}));

vi.mock('../lib/ipc', () => ipc);

import { useThemeStore } from './themeStore';

function deferred<T>() {
  let resolve!: (value: T) => void;
  let reject!: (reason?: unknown) => void;
  const promise = new Promise<T>((res, rej) => {
    resolve = res;
    reject = rej;
  });
  return { promise, resolve, reject };
}

async function flush() {
  for (let i = 0; i < 10; i += 1) {
    await Promise.resolve();
  }
}

beforeEach(() => {
  vi.clearAllMocks();
  window.localStorage.clear();
  useThemeStore.setState({ mode: 'system', resolved: 'dark', micaApplied: false });
});

describe('themeStore window vibrancy', () => {
  it('only adopts the latest concurrent setMode result', async () => {
    const firstMica = deferred<{ applied: boolean; fallback: string }>();
    const secondMica = deferred<{ applied: boolean; fallback: string }>();
    const firstAcrylic = deferred<{ applied: boolean; fallback: string }>();

    ipc.windowApplyMica.mockImplementation((params: { mode: string; dark?: boolean }) => {
      if (params.mode === 'acrylic') return firstAcrylic.promise;
      return params.dark ? secondMica.promise : firstMica.promise;
    });

    useThemeStore.getState().setMode('light');
    useThemeStore.getState().setMode('dark');

    secondMica.resolve({ applied: true, fallback: '' });
    await flush();
    expect(useThemeStore.getState().micaApplied).toBe(true);

    // The older light request resolves late (mica says no, acrylic says yes) and must be ignored.
    firstMica.resolve({ applied: false, fallback: '' });
    await flush();
    firstAcrylic.resolve({ applied: true, fallback: '' });
    await flush();

    expect(useThemeStore.getState().mode).toBe('dark');
    expect(useThemeStore.getState().micaApplied).toBe(true);
  });

  it('falls back to Acrylic when Mica rejects', async () => {
    ipc.windowApplyMica.mockImplementation(async (params: { mode: string }) => {
      if (params.mode === 'mica') throw { code: 'E_MICA', message: 'mica failed' };
      return { applied: true, fallback: '' };
    });

    useThemeStore.getState().setMode('dark');
    await flush();

    expect(ipc.windowApplyMica).toHaveBeenCalledWith(expect.objectContaining({ mode: 'mica', dark: true }));
    expect(ipc.windowApplyMica).toHaveBeenCalledWith(
      expect.objectContaining({ mode: 'acrylic', dark: true })
    );
    expect(useThemeStore.getState().micaApplied).toBe(true);
  });

  it('reports false when both Mica and Acrylic reject', async () => {
    ipc.windowApplyMica.mockRejectedValue({ code: 'E_MICA', message: 'failed' });

    useThemeStore.setState({ micaApplied: true });
    useThemeStore.getState().setMode('light');
    await flush();

    expect(useThemeStore.getState().micaApplied).toBe(false);
  });
});
