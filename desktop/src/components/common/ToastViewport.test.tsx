// @vitest-environment jsdom
import { act, render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { afterEach, beforeEach, describe, expect, it } from 'vitest';
import { ToastViewport } from './ToastViewport';
import { getUiLanguage, setUiLanguage } from '../../i18n';
import { showToast, useToastStore } from '../../stores/toastStore';

let previousLanguage: ReturnType<typeof getUiLanguage>;

beforeEach(() => {
  previousLanguage = getUiLanguage();
  setUiLanguage('zh');
});

afterEach(() => {
  useToastStore.getState().clear();
  setUiLanguage(previousLanguage);
});

describe('ToastViewport', () => {
  it('renders pushed toasts with kind semantics and dismisses on click', async () => {
    render(<ToastViewport />);
    act(() => {
      showToast('error', '播放失败', { code: 'E_AUDIO', durationMs: 0 });
      showToast('success', '已收藏', { durationMs: 0 });
    });

    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('播放失败');
    expect(alert.querySelector('[title="E_AUDIO"]')).toBeInTheDocument();
    expect(screen.getByRole('status')).toHaveTextContent('已收藏');

    await userEvent.click(screen.getAllByRole('button', { name: '关闭提示' })[0]);
    expect(screen.queryByRole('alert')).not.toBeInTheDocument();
    expect(screen.getByRole('status')).toBeInTheDocument();
  });
});
