// @vitest-environment jsdom
import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { ErrorState } from './ErrorState';

describe('ErrorState', () => {
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('announces itself as an alert and renders title, description and retry action', () => {
    const onRetry = vi.fn();
    render(
      <ErrorState
        title="曲库加载失败"
        description="网络不可用"
        onRetry={onRetry}
      />
    );

    const alert = screen.getByRole('alert');
    expect(alert).toHaveTextContent('曲库加载失败');
    expect(alert).toHaveTextContent('网络不可用');

    const retry = screen.getByRole('button', { name: '重试' });
    fireEvent.click(retry);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it('hides the retry button when no retry handler is provided', () => {
    render(<ErrorState title="加载失败" />);
    expect(screen.getByRole('alert')).toHaveTextContent('加载失败');
    expect(screen.queryByRole('button')).toBeNull();
  });

  it('supports inline banner mode and a custom retry label', () => {
    const onRetry = vi.fn();
    render(
      <ErrorState
        inline
        title="歌单同步失败"
        description="请稍后重试"
        retryLabel="重新同步"
        onRetry={onRetry}
      />
    );

    const alert = screen.getByRole('alert');
    expect(alert.className).toContain('flex-wrap');
    const retry = screen.getByRole('button', { name: '重新同步' });
    fireEvent.click(retry);
    expect(onRetry).toHaveBeenCalledTimes(1);
  });

  it('uses the danger design token for the alert icon', () => {
    const { container } = render(<ErrorState title="加载失败" />);
    expect(container.querySelector('.text-ft-danger')).not.toBeNull();
  });
});
