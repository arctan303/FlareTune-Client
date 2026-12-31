// @vitest-environment jsdom
import { useState } from 'react';
import { fireEvent, render, screen } from '@testing-library/react';
import { afterEach, describe, expect, it, vi } from 'vitest';
import { SlidingTabs, type SlidingTabItem } from './SlidingTabs';

type TabId = 'songs' | 'artists' | 'albums';

const ITEMS: ReadonlyArray<SlidingTabItem<TabId>> = [
  { id: 'songs', label: '歌曲' },
  { id: 'artists', label: '歌手' },
  { id: 'albums', label: '专辑' },
];

function Harness({
  initial = 'songs',
  onChangeSpy,
}: {
  initial?: TabId;
  onChangeSpy?: (id: TabId) => void;
}) {
  const [value, setValue] = useState<TabId>(initial);
  return (
    <SlidingTabs
      items={ITEMS}
      value={value}
      onChange={(id) => {
        onChangeSpy?.(id);
        setValue(id);
      }}
      ariaLabel="分类"
    />
  );
}

describe('SlidingTabs keyboard navigation', () => {
  afterEach(() => {
    vi.clearAllMocks();
  });

  it('exposes a tablist with roving tabindex on the active tab only', () => {
    render(<Harness initial="artists" />);

    expect(screen.getByRole('tablist', { name: '分类' })).toBeInTheDocument();
    const tabs = screen.getAllByRole('tab');
    expect(tabs).toHaveLength(3);
    expect(tabs[0]).toHaveAttribute('aria-selected', 'false');
    expect(tabs[1]).toHaveAttribute('aria-selected', 'true');
    expect(tabs[0]).toHaveAttribute('tabindex', '-1');
    expect(tabs[1]).toHaveAttribute('tabindex', '0');
    expect(tabs[2]).toHaveAttribute('tabindex', '-1');
  });

  it('moves selection and focus with ArrowRight / ArrowLeft and wraps around', () => {
    const onChangeSpy = vi.fn();
    render(<Harness initial="songs" onChangeSpy={onChangeSpy} />);

    const tabs = screen.getAllByRole('tab');
    tabs[0].focus();

    fireEvent.keyDown(tabs[0], { key: 'ArrowRight' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('artists');
    expect(document.activeElement).toBe(tabs[1]);
    expect(tabs[1]).toHaveAttribute('aria-selected', 'true');
    expect(tabs[1]).toHaveAttribute('tabindex', '0');
    expect(tabs[0]).toHaveAttribute('tabindex', '-1');

    fireEvent.keyDown(tabs[1], { key: 'ArrowLeft' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('songs');
    expect(document.activeElement).toBe(tabs[0]);

    // Wrap from first to last backwards
    fireEvent.keyDown(tabs[0], { key: 'ArrowLeft' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('albums');
    expect(document.activeElement).toBe(tabs[2]);

    // Wrap from last to first forwards
    fireEvent.keyDown(tabs[2], { key: 'ArrowRight' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('songs');
    expect(document.activeElement).toBe(tabs[0]);
  });

  it('supports Home / End and vertical arrow keys', () => {
    const onChangeSpy = vi.fn();
    render(<Harness initial="artists" onChangeSpy={onChangeSpy} />);

    const tabs = screen.getAllByRole('tab');
    tabs[1].focus();

    fireEvent.keyDown(tabs[1], { key: 'End' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('albums');
    expect(document.activeElement).toBe(tabs[2]);

    fireEvent.keyDown(tabs[2], { key: 'Home' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('songs');
    expect(document.activeElement).toBe(tabs[0]);

    fireEvent.keyDown(tabs[0], { key: 'ArrowDown' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('artists');
    expect(document.activeElement).toBe(tabs[1]);

    fireEvent.keyDown(tabs[1], { key: 'ArrowUp' });
    expect(onChangeSpy).toHaveBeenLastCalledWith('songs');
    expect(document.activeElement).toBe(tabs[0]);
  });

  it('does not trigger selection changes for unrelated keys', () => {
    const onChangeSpy = vi.fn();
    render(<Harness initial="songs" onChangeSpy={onChangeSpy} />);

    fireEvent.keyDown(screen.getAllByRole('tab')[0], { key: 'a' });
    expect(onChangeSpy).not.toHaveBeenCalled();
  });
});
