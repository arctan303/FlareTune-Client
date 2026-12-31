// @vitest-environment jsdom
import type { ComponentProps } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { VOLUME_STEP } from '../../core/shortcuts';
import { VolumePopover } from './VolumePopover';

function renderPopover(
  overrides: Partial<Omit<ComponentProps<typeof VolumePopover>, 'onChangeVolume' | 'onToggleMute'>> = {}
) {
  const onChangeVolume = vi.fn<(value: number) => void>();
  const onToggleMute = vi.fn<() => void>();
  const utils = render(
    <VolumePopover
      volume={0.5}
      muted={false}
      onChangeVolume={onChangeVolume}
      onToggleMute={onToggleMute}
      {...overrides}
    />
  );
  return { ...utils, onChangeVolume, onToggleMute };
}

describe('VolumePopover', () => {
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('toggles mute immediately on the first click and still opens the slider panel', () => {
    const { onToggleMute } = renderPopover();
    const trigger = screen.getByRole('button', { name: '静音' });
    expect(trigger).toHaveAttribute('aria-expanded', 'false');

    fireEvent.click(trigger);

    expect(onToggleMute).toHaveBeenCalledTimes(1);
    expect(trigger).toHaveAttribute('aria-expanded', 'true');
    expect(screen.getByRole('slider', { name: '音量' })).toBeInTheDocument();
  });

  it('steps the volume by VOLUME_STEP with arrow keys on the slider', () => {
    const { onChangeVolume } = renderPopover({ volume: 0.5 });
    fireEvent.click(screen.getByRole('button', { name: '静音' }));
    const slider = screen.getByRole('slider', { name: '音量' });

    fireEvent.keyDown(slider, { key: 'ArrowUp' });
    expect(onChangeVolume).toHaveBeenLastCalledWith(0.5 + VOLUME_STEP);

    fireEvent.keyDown(slider, { key: 'ArrowRight' });
    expect(onChangeVolume).toHaveBeenLastCalledWith(0.5 + VOLUME_STEP);

    fireEvent.keyDown(slider, { key: 'ArrowDown' });
    expect(onChangeVolume).toHaveBeenLastCalledWith(0.5 - VOLUME_STEP);

    fireEvent.keyDown(slider, { key: 'ArrowLeft' });
    expect(onChangeVolume).toHaveBeenLastCalledWith(0.5 - VOLUME_STEP);
  });

  it('clamps arrow-key volume changes to the 0..1 range', () => {
    const { onChangeVolume } = renderPopover({ volume: 0.95 });
    fireEvent.click(screen.getByRole('button', { name: '静音' }));
    const slider = screen.getByRole('slider', { name: '音量' });

    fireEvent.keyDown(slider, { key: 'ArrowUp' });
    expect(onChangeVolume).toHaveBeenLastCalledWith(1);

    onChangeVolume.mockClear();
    fireEvent.keyDown(slider, { key: 'ArrowDown' });
    expect(onChangeVolume).toHaveBeenLastCalledWith(0.85);
  });

  it('steps the volume by VOLUME_STEP on mouse wheel over the trigger', () => {
    const { onChangeVolume } = renderPopover({ volume: 0.5 });
    const trigger = screen.getByRole('button', { name: '静音' });

    fireEvent.wheel(trigger, { deltaY: -100 });
    expect(onChangeVolume).toHaveBeenLastCalledWith(0.5 + VOLUME_STEP);

    fireEvent.wheel(trigger, { deltaY: 100 });
    expect(onChangeVolume).toHaveBeenLastCalledWith(0.5 - VOLUME_STEP);
  });

  it('shows the unmute label when muted', () => {
    renderPopover({ muted: true });
    expect(screen.getByRole('button', { name: '取消静音' })).toBeInTheDocument();
  });
});
