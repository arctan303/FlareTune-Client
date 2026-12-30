// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, describe, expect, it } from 'vitest';
import { ToastViewport } from './ToastViewport';
import { showToast, useToastStore } from '../../stores/toastStore';

afterEach(() => {
  useToastStore.getState().clear();
});

describe('ToastViewport', () => {
  it('renders pushed toasts with kind semantics and dismisses on click', async () => {
    render(<ToastViewport />);
    act(() => {
      showToast('error', '播放失败', { code: 'E_AUDIO', durationMs: 0 });
      showToast('success', '已保存', { durationMs: 0 });
    });

    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('播放失败');
    expect(alert).toHaveTextContent('E_AUDIO');
    expect(screen.getByRole('status')).toHaveTextContent('已保存');

    await userEvent.click(screen.getAllByRole('button', { name: '关闭提示' })[0]);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('status')).toBeInTheDocument();
  });
});
