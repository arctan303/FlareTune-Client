import { describe, expect, it, vi, afterEach } from 'vitest';
import type { MessageKey } from '../i18n';
import { toastError, useToastStore } from './toastStore';

const key = (value: string): MessageKey => value as MessageKey;

afterEach(() => {
  useToastStore.getState().clear();
  vi.useRealTimers();
});

describe('toastStore', () => {
  it('pushes toasts and caps the visible stack', () => {
    for (let i = 0; i < 6; i += 1) {
      useToastStore.getState().push('info', key(`msg ${i}`), { durationMs: 0 });
    }
    const toasts = useToastStore.getState().toasts;
    expect(toasts).toHaveLength(4);
    expect(toasts[0].message).toBe('msg 2');
    expect(toasts[3].message).toBe('msg 5');
  });

  it('auto-dismisses after the configured duration', () => {
    vi.useFakeTimers();
    useToastStore.getState().push('error', key('boom'), { durationMs: 1000 });
    expect(useToastStore.getState().toasts).toHaveLength(1);
    vi.advanceTimersByTime(1000);
    expect(useToastStore.getState().toasts).toHaveLength(0);
  });

  it('dismiss removes a single toast and clears its timer', () => {
    vi.useFakeTimers();
    const id = useToastStore.getState().push('success', key('saved'), { durationMs: 5000 });
    useToastStore.getState().dismiss(id);
    expect(useToastStore.getState().toasts).toHaveLength(0);
    vi.advanceTimersByTime(6000);
    expect(useToastStore.getState().toasts).toHaveLength(0);
  });

  it('toastError falls back to a generic message and keeps the code', () => {
    toastError({ code: 'E_NET', message: '' });
    const toast = useToastStore.getState().toasts[0];
    expect(toast.kind).toBe('error');
    expect(toast.message).toBe('操作失败，请重试');
    expect(toast.code).toBe('E_NET');
  });
});

describe('toastStore dedupe and eviction', () => {
  it('collapses identical kind+message+code within 1.5s and allows a new one afterwards', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-30T00:00:00Z'));
    const store = useToastStore.getState();

    const first = store.push('error', key('网络错误'), { code: 'E_NET', durationMs: 0 });
    const second = store.push('error', key('网络错误'), { code: 'E_NET', durationMs: 0 });
    expect(second).toBe(first);
    expect(useToastStore.getState().toasts).toHaveLength(1);

    // Different code or kind is not considered a duplicate.
    store.push('error', key('网络错误'), { code: 'E_OTHER', durationMs: 0 });
    store.push('info', key('网络错误'), { code: 'E_NET', durationMs: 0 });
    expect(useToastStore.getState().toasts).toHaveLength(3);

    vi.advanceTimersByTime(1500);
    store.push('error', key('网络错误'), { code: 'E_NET', durationMs: 0 });
    expect(useToastStore.getState().toasts).toHaveLength(4);
  });

  it('treats different params and paramKeys as distinct toasts', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-30T00:00:00Z'));
    const store = useToastStore.getState();
    const keyWithParam = key('音量：{p0}%');

    store.push('info', keyWithParam, { params: { p0: 30 }, durationMs: 0 });
    store.push('info', keyWithParam, { params: { p0: 40 }, durationMs: 0 });
    store.push('info', key('已切换为：{p0}'), { paramKeys: { p0: key('顺序播放') }, durationMs: 0 });
    store.push('info', key('已切换为：{p0}'), { paramKeys: { p0: key('随机播放') }, durationMs: 0 });
    expect(useToastStore.getState().toasts).toHaveLength(4);
  });

  it('resolves paramKeys as message keys in the active locale', () => {
    const toast = useToastStore.getState().push('info', key('已切换为：{p0}'), {
      paramKeys: { p0: key('随机播放') },
      durationMs: 0,
    });
    expect(useToastStore.getState().toasts.find((t) => t.id === toast)?.message).toBe(
      '已切换为：随机播放'
    );
  });

  it('clears timers of toasts evicted by the visible cap', () => {
    vi.useFakeTimers();
    const store = useToastStore.getState();
    for (let i = 0; i < 5; i += 1) {
      store.push('info', key(`msg ${i}`), { durationMs: 1000 });
    }
    expect(useToastStore.getState().toasts).toHaveLength(4);
    // Only the 4 visible toasts still own a timer; the evicted one was cleared.
    expect(vi.getTimerCount()).toBe(4);
  });

  it('re-pushes a toast within the dedupe window if the original toast is no longer visible', () => {
    vi.useFakeTimers();
    vi.setSystemTime(new Date('2026-12-30T00:00:00Z'));
    const store = useToastStore.getState();

    const first = store.push('error', key('网络错误'), { code: 'E_NET', durationMs: 1000 });
    store.dismiss(first);
    expect(useToastStore.getState().toasts).toHaveLength(0);

    const second = store.push('error', key('网络错误'), { code: 'E_NET', durationMs: 1000 });
    expect(second).not.toBe(first);
    expect(useToastStore.getState().toasts).toHaveLength(1);

    // While the second toast IS still visible, an immediate repeat still dedupes to it.
    const third = store.push('error', key('网络错误'), { code: 'E_NET', durationMs: 1000 });
    expect(third).toBe(second);
    expect(useToastStore.getState().toasts).toHaveLength(1);
  });
});
