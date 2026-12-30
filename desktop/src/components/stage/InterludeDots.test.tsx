// @vitest-environment jsdom
import { render, screen } from '@testing-library/react';
import userEvent from '@testing-library/user-event';
import { describe, expect, it, vi } from 'vitest';
import { InterludeDots } from './InterludeDots';

describe('InterludeDots', () => {
  it('does not attach ft-content-fade (which previously killed the breathing animation)', () => {
    render(
      <InterludeDots
        interludeWindow={{
          kind: 'between-lines',
          basis: 'exact',
          startSec: 10,
          endSec: 20,
          durationSec: 10,
        }}
        getCurrentTimeSec={() => 15}
        playing
        active
      />
    );

    const status = screen.getByRole('status', { name: '间奏中' });
    expect(status.className).toContain('ft-interlude-dots');
    expect(status.className).not.toContain('ft-content-fade');
    expect(status.getAttribute('data-playing')).toBe('true');
  });

  it('pauses breathing when playback is paused and holds all dots complete on natural exit', () => {
    const { container, rerender } = render(
      <InterludeDots
        interludeWindow={{
          kind: 'intro',
          basis: 'exact',
          startSec: 0,
          endSec: 10,
          durationSec: 10,
        }}
        getCurrentTimeSec={() => 1}
        playing={false}
        active
      />
    );

    const status = screen.getByRole('status', { name: '间奏中' });
    expect(status.getAttribute('data-playing')).toBe('false');

    rerender(
      <InterludeDots
        interludeWindow={{
          kind: 'intro',
          basis: 'exact',
          startSec: 0,
          endSec: 10,
          durationSec: 10,
        }}
        getCurrentTimeSec={() => 10}
        holdComplete
        playing
        active={false}
      />
    );

    const dots = container.querySelectorAll('.ft-interlude-dot');
    expect(dots).toHaveLength(3);
    dots.forEach((dot) => {
      expect(dot.getAttribute('data-fill-state')).toBe('complete');
      expect((dot as HTMLElement).style.getPropertyValue('--ft-dot-fill')).toBe('1.0000');
    });
  });

  it('seeks to canonical stage targets when clicking interlude dots', async () => {
    const onSeekDot = vi.fn();
    render(
      <InterludeDots
        interludeWindow={{
          kind: 'between-lines',
          basis: 'exact',
          startSec: 10,
          endSec: 20,
          durationSec: 10,
        }}
        getCurrentTimeSec={() => 12}
        onSeekDot={onSeekDot}
        playing
        active
      />
    );

    const buttons = screen.getAllByRole('button');
    expect(buttons).toHaveLength(3);
    await userEvent.click(buttons[0]);
    await userEvent.click(buttons[2]);
    expect(onSeekDot).toHaveBeenCalledTimes(2);
    expect(onSeekDot.mock.calls[0][0]).toBeGreaterThan(13.3);
    expect(onSeekDot.mock.calls[1][0]).toBeGreaterThan(19.4);
  });
});
