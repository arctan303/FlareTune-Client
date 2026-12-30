import { describe, expect, it, vi, afterEach } from 'vitest';
import { toastError, useToastStore } from './toastStore';

afterEach(() => {
  useToastStore.getState().clear();
  vi.useRealTimers();
});

describe('toastStore', () => {
  it('pushes toasts and caps the visible stack', () => {
    for (let i = 0; i < 6; i += 1) {
      useToastStore.getState().push('info', `msg ${i}`, { durationMs: 0 });
    }
    const toasts = useToastStore.getState().toasts;
    expect(toasts).toHaveLength(4);
    expect(toasts[0].message).toBe('msg 2');
    expect(toasts[3].message).toBe('msg 5');
  });

  it('auto-dismisses after the configured duration', () => {
    vi.useFakeTimers();
    useToastStore.getState().push('error', 'boom', { durationMs: 1000 });
    expect(useToastStore.getState().toasts).toHaveLength(1);
    vi.advanceTimersByTime(1000);
    expect(useToastStore.getState().toasts).toHaveLength(0);
  });

  it('dismiss removes a single toast and clears its timer', () => {
    vi.useFakeTimers();
    const id = useToastStore.getState().push('success', 'saved', { durationMs: 5000 });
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
