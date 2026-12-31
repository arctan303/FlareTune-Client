// @vitest-environment jsdom
import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SEEK_STEP_SECONDS, VOLUME_STEP } from '../../core/shortcuts';
import { ScrubBar } from './ScrubBar';

describe('ScrubBar keyboard steps', () => {
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('steps progress bars by SEEK_STEP_SECONDS', () => {
    const onChange = vi.fn();
    const onCommit = vi.fn();
    render(
      <ScrubBar value={30} max={200} ariaLabel="播放进度" onChange={onChange} onCommit={onCommit} />
    );
    const slider = screen.getByRole('slider', { name: '播放进度' });

    fireEvent.keyDown(slider, { key: 'ArrowRight' });
    expect(onChange).toHaveBeenLastCalledWith(30 + SEEK_STEP_SECONDS);
    expect(onCommit).toHaveBeenLastCalledWith(30 + SEEK_STEP_SECONDS);

    fireEvent.keyDown(slider, { key: 'ArrowLeft' });
    expect(onChange).toHaveBeenLastCalledWith(30 - SEEK_STEP_SECONDS);

    fireEvent.keyDown(slider, { key: 'End' });
    expect(onChange).toHaveBeenLastCalledWith(200);

    fireEvent.keyDown(slider, { key: 'Home' });
    expect(onChange).toHaveBeenLastCalledWith(0);
  });

  it('steps volume bars by VOLUME_STEP on the 0..1 scale', () => {
    const onChange = vi.fn();
    render(<ScrubBar value={0.5} max={1} variant="volume" ariaLabel="音量" onChange={onChange} />);
    const slider = screen.getByRole('slider', { name: '音量' });

    fireEvent.keyDown(slider, { key: 'ArrowUp' });
    expect(onChange).toHaveBeenLastCalledWith(0.5 + VOLUME_STEP);

    fireEvent.keyDown(slider, { key: 'ArrowDown' });
    expect(onChange).toHaveBeenLastCalledWith(0.5 - VOLUME_STEP);
  });

  it('clamps at the bounds and ignores keys when disabled', () => {
    const onChange = vi.fn();
    const { rerender } = render(
      <ScrubBar value={2} max={100} ariaLabel="播放进度" onChange={onChange} />
    );
    const slider = screen.getByRole('slider', { name: '播放进度' });

    fireEvent.keyDown(slider, { key: 'ArrowLeft' });
    expect(onChange).toHaveBeenLastCalledWith(0);

    onChange.mockClear();
    rerender(<ScrubBar value={2} max={100} disabled ariaLabel="播放进度" onChange={onChange} />);
    fireEvent.keyDown(slider, { key: 'ArrowRight' });
    expect(onChange).not.toHaveBeenCalled();
  });
});
